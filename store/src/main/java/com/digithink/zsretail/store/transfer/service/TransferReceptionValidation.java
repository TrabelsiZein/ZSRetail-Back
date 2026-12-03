package com.digithink.zsretail.store.transfer.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.erp.api.ErpQuickCalls;
import com.digithink.zsretail.erp.api.dto.ErpFailure;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.erp.api.dto.ErpTransferOrderDTO;
import com.digithink.zsretail.erp.api.dto.ErpTransferOrderLineDTO;
import com.digithink.zsretail.erp.api.dto.ErpTransferReceiptResult;
import com.digithink.zsretail.store.transfer.TransferReceptionException;
import com.digithink.zsretail.store.transfer.dto.TransferReceptionDTO;
import com.digithink.zsretail.store.transfer.model.TransferReception;
import com.digithink.zsretail.store.transfer.model.TransferReceptionLine;
import com.digithink.zsretail.store.transfer.model.TransferReceptionStatus;

/**
 * 3.6.0, Réception transfert, step B4 (docs/modules/transfer-reception.md): a reception received in the ERP, and a
 * reception TO_VERIFY verified by reading the ERP.
 * <p>
 * The validation, in this order:
 * <ol>
 * <li>the reception taken: one conditional UPDATE IN_PROGRESS to TO_VERIFY, committed (a second validation, a scan, a
 * reset or a cancel is refused from here on: the counts no longer change);</li>
 * <li>the transfer read again from the ERP; when it differs from the reception (a line added, a quantity in transit
 * changed, a count above what is in transit), the reception's lines are brought to the ERP's (new lines at 0, counts
 * kept) and 409 TRANSFER_CHANGED names the lines to look at and those to reset;</li>
 * <li>each line's quantityReceived of now kept (bc_qty_received_before), the posting date set to the store's date of
 * today (never the client's);</li>
 * <li>every ERP line whose quantity to receive differs from the count set to it (0 on every line not counted), one call
 * each, in order; a failure stops before the receipt;</li>
 * <li>the receipt sent (the connector's own long timeout). Received: VALIDATED with the ERP's receipt number. Refused or
 * not reached: back to IN_PROGRESS with the ERP's text in last_error. No answer: stays TO_VERIFY.</li>
 * </ol>
 * Any failure before the receipt puts the reception back to IN_PROGRESS (last_error) and forgets the snapshots. The
 * verification compares each line's quantityReceived of now with its snapshot: the transfer gone from the ERP, or every
 * line received by its count: VALIDATED (verified_by_reading, no receipt number); nothing received: back to
 * IN_PROGRESS; anything else: stays TO_VERIFY with what differs. A reception is validated or verified by one call at a
 * time in this application ({@link #RUNNING}; one Tomcat per store): a verification never runs into a validation still
 * sending.
 */
@Service
public class TransferReceptionValidation {

	private static final Logger LOGGER = LoggerFactory.getLogger(TransferReceptionValidation.class);

	/** The receptions being validated or verified now in this application. */
	private static final Set<Long> RUNNING = ConcurrentHashMap.newKeySet();

	private final TransferReceptionService service;

	public TransferReceptionValidation(TransferReceptionService service) {
		this.service = service;
	}

	// --- the validation ---------------------------------------------------------------------------------------------

	/**
	 * Receives the counted quantities in the ERP. 409 TO_VERIFY, RECEPTION_NOT_OPEN, VALIDATION_RUNNING, NOTHING_COUNTED,
	 * TRANSFER_CHANGED, TRANSFER_NOT_FOUND; 502 ERP_REFUSED; 503 ERP_UNREACHABLE. A receipt without an answer returns the
	 * reception TO_VERIFY (its last_error says so).
	 */
	public TransferReceptionDTO validate(Long id, String user) {
		TransferReception reception = service.reception(id);
		TransferReceptionService.requireInProgress(reception);
		if (!anyCounted(service.lines.findByReception_IdOrderByLineNoAscIdAsc(id))) {
			throw nothingCounted(reception);
		}
		if (!RUNNING.add(id)) {
			throw running(id);
		}
		try {
			LocalDateTime now = now();
			Integer taken = service.tx.execute(status -> service.receptions.changeStatus(id,
					TransferReceptionStatus.IN_PROGRESS, TransferReceptionStatus.TO_VERIFY, user, now));
			if (taken == null || taken == 0) {
				TransferReceptionService.requireInProgress(service.reception(id));
				throw running(id);
			}
			LOGGER.info("Reception {} (transfer {}): validation by {} started (TO_VERIFY)", id,
					reception.getTransferNo(), user);
			ErpTransferOrderDTO fresh;
			LocalDate postingDate = LocalDate.now(service.clock);
			try {
				fresh = prepare(service.reception(id), user, postingDate);
			} catch (RuntimeException e) {
				backToInProgress(id, user, codeOf(e), textOf(e));
				throw e;
			}
			return receive(service.reception(id), fresh, user, postingDate);
		} finally {
			RUNNING.remove(id);
		}
	}

	/** Steps 2 to 4: read again, compare, keep the snapshots and the date, set the quantities to receive. */
	private ErpTransferOrderDTO prepare(TransferReception reception, String user, LocalDate postingDate) {
		Long id = reception.getId();
		String number = reception.getTransferNo();
		List<TransferReceptionLine> local = service.lines.findByReception_IdOrderByLineNoAscIdAsc(id);
		if (!anyCounted(local)) {
			throw nothingCounted(reception);
		}
		ErpTransferOrderDTO fresh = TransferReceptionService
				.readErp(() -> service.erp.pullTransferInTransit(number), "transfer " + number);
		if (fresh == null) {
			throw TransferReceptionException.conflict(TransferReceptionException.TRANSFER_NOT_FOUND, "Transfer " + number
					+ " is no longer in transit to this store in the ERP (received or deleted there): cancel this reception",
					"transferNo", number);
		}
		compare(reception, local, fresh, user);

		Map<String, ErpTransferOrderLineDTO> erpLines = byId(fresh);
		LocalDateTime now = now();
		service.tx.execute(status -> {
			for (TransferReceptionLine line : local) {
				ErpTransferOrderLineDTO erpLine = erpLines.get(line.getBcLineId());
				service.lines.setReceivedBefore(line.getId(), received(erpLine));
			}
			TransferReception row = service.reception(id);
			row.setPostingDate(postingDate);
			row.setValidatedBy(user);
			row.setValidatedAt(null);
			row.setBcReceiptNo(null);
			row.setCompletelyReceived(null);
			row.setVerifiedByReading(null);
			row.setLastError(null);
			row.setLastErrorCode(null);
			row.setUpdatedBy(user);
			row.setUpdatedAt(now);
			service.receptions.save(row);
			return null;
		});

		Map<String, BigDecimal> counted = new LinkedHashMap<>();
		for (TransferReceptionLine line : local) {
			counted.put(line.getBcLineId(), line.getQtyCounted());
		}
		String transferId = TransferReceptionService.blankToNull(fresh.getId()) != null ? fresh.getId()
				: reception.getBcTransferId();
		for (ErpTransferOrderLineDTO erpLine : fresh.getLines()) {
			BigDecimal wanted = counted.getOrDefault(erpLine.getId(), BigDecimal.ZERO);
			if (erpLine.getQtyToReceive() != null && erpLine.getQtyToReceive().compareTo(wanted) == 0) {
				continue;
			}
			setQuantityToReceive(number, transferId, erpLine, wanted);
		}
		return fresh;
	}

	/**
	 * e4: the reception's lines against the ERP's of now. Anything different: the local lines brought to the ERP's (new
	 * lines in transit added at 0, quantities in transit replaced, counts kept), then 409 TRANSFER_CHANGED with the new,
	 * changed and to-reset line numbers.
	 */
	private void compare(TransferReception reception, List<TransferReceptionLine> local, ErpTransferOrderDTO fresh,
			String user) {
		Map<String, ErpTransferOrderLineDTO> erpLines = byId(fresh);
		Map<String, TransferReceptionLine> localLines = new LinkedHashMap<>();
		for (TransferReceptionLine line : local) {
			localLines.put(line.getBcLineId(), line);
		}
		List<ErpTransferOrderLineDTO> added = new ArrayList<>();
		for (ErpTransferOrderLineDTO erpLine : TransferReceptionService.inTransit(fresh)) {
			if (!localLines.containsKey(erpLine.getId())) {
				added.add(erpLine);
			}
		}
		Map<Long, BigDecimal> changed = new LinkedHashMap<>();
		List<Integer> changedNos = new ArrayList<>();
		List<Integer> toReset = new ArrayList<>();
		for (TransferReceptionLine line : local) {
			ErpTransferOrderLineDTO erpLine = erpLines.get(line.getBcLineId());
			BigDecimal inTransit = erpLine == null || erpLine.getQtyInTransit() == null
					|| erpLine.getQtyInTransit().signum() < 0 ? BigDecimal.ZERO : erpLine.getQtyInTransit();
			if (inTransit.compareTo(line.getQtyInTransit()) != 0) {
				changed.put(line.getId(), inTransit);
				changedNos.add(line.getLineNo());
			}
			if (line.getQtyCounted().compareTo(inTransit) > 0) {
				toReset.add(line.getLineNo());
			}
		}
		if (added.isEmpty() && changed.isEmpty() && toReset.isEmpty()) {
			return;
		}
		Map<ErpTransferOrderLineDTO, Item> itemsOfAdded = service.localItems(added);
		LocalDateTime now = now();
		service.tx.execute(status -> {
			changed.forEach((lineId, inTransit) -> service.lines.setInTransit(lineId, inTransit, user, now));
			if (!added.isEmpty()) {
				TransferReception row = service.reception(reception.getId());
				for (ErpTransferOrderLineDTO erpLine : added) {
					service.lines.save(TransferReceptionService.newLine(row, erpLine, itemsOfAdded.get(erpLine), user, now));
				}
				service.lines.flush();
			}
			return null;
		});
		List<Integer> addedNos = new ArrayList<>();
		added.forEach(erpLine -> addedNos.add(erpLine.getLineNo()));
		LOGGER.info("Reception {} (transfer {}): changed in the ERP: new lines {}, changed {}, to reset {}",
				reception.getId(), reception.getTransferNo(), addedNos, changedNos, toReset);
		throw TransferReceptionException.conflict(TransferReceptionException.TRANSFER_CHANGED,
				"Transfer " + reception.getTransferNo() + " changed in the ERP since it was opened: the lines were updated"
						+ (addedNos.isEmpty() ? "" : ", new lines " + addedNos)
						+ (changedNos.isEmpty() ? "" : ", quantities in transit changed on lines " + changedNos)
						+ (toReset.isEmpty() ? "" : ", counted above what is in transit on lines " + toReset + " (reset them)")
						+ ". Check the count and validate again.",
				"transferNo", reception.getTransferNo(), "newLines", addedNos, "changedLines", changedNos, "linesToReset",
				toReset);
	}

	/** One line's quantity to receive in the ERP (quick timeouts); a failure stops the validation before the receipt. */
	private void setQuantityToReceive(String number, String transferId, ErpTransferOrderLineDTO erpLine,
			BigDecimal wanted) {
		ErpOperationResult result;
		try {
			result = ErpQuickCalls.run(() -> service.erp.setTransferLineQuantityToReceive(transferId, erpLine.getId(), wanted));
		} catch (RuntimeException e) {
			throw new TransferReceptionException(HttpStatus.SERVICE_UNAVAILABLE, TransferReceptionException.ERP_UNREACHABLE,
					"Transfer " + number + ", line " + erpLine.getLineNo()
							+ ": the quantity to receive could not be set in the ERP (nothing received): " + e.getMessage(),
					"lineNo", erpLine.getLineNo(), "detail", e.getMessage());
		}
		if (result != null && result.isSuccess()) {
			return;
		}
		String text = result == null ? "no result" : result.getMessage();
		if (result != null && result.getFailure() == ErpFailure.REFUSED) {
			throw new TransferReceptionException(HttpStatus.BAD_GATEWAY, TransferReceptionException.ERP_REFUSED,
					"Transfer " + number + ", line " + erpLine.getLineNo()
							+ ": the ERP refused the quantity to receive (nothing received): " + text,
					"lineNo", erpLine.getLineNo(), "message", text);
		}
		throw new TransferReceptionException(HttpStatus.SERVICE_UNAVAILABLE, TransferReceptionException.ERP_UNREACHABLE,
				"Transfer " + number + ", line " + erpLine.getLineNo()
						+ ": the quantity to receive could not be set in the ERP (nothing received): " + text,
				"lineNo", erpLine.getLineNo(), "detail", text);
	}

	/** Step 5: the receipt, and what its answer makes of the reception. */
	private TransferReceptionDTO receive(TransferReception reception, ErpTransferOrderDTO fresh, String user,
			LocalDate postingDate) {
		Long id = reception.getId();
		String number = reception.getTransferNo();
		ErpTransferReceiptResult result;
		try {
			result = service.erp.receiveTransfer(number, postingDate);
		} catch (RuntimeException e) {
			return unknown(id, user, TransferReceptionException.TO_VERIFY, "The ERP did not answer the receipt of transfer "
					+ number + " (" + e.getMessage() + "): it may have received it. Verify before anything else.");
		}
		if (result != null && result.isSuccess()) {
			LocalDateTime now = now();
			service.tx.execute(status -> {
				TransferReception row = service.reception(id);
				row.setStatus(TransferReceptionStatus.VALIDATED);
				row.setBcReceiptNo(TransferReceptionService.cut(
						result.getReceiptNo() != null ? result.getReceiptNo() : result.getExternalReference(),
						TransferReception.NUMBER_LENGTH));
				row.setCompletelyReceived(result.getCompletelyReceived());
				row.setVerifiedByReading(Boolean.FALSE);
				row.setValidatedAt(now);
				row.setLastError(null);
				row.setLastErrorCode(null);
				row.setUpdatedBy(user);
				row.setUpdatedAt(now);
				service.receptions.save(row);
				return null;
			});
			LOGGER.info("Reception {} (transfer {}): received in the ERP, receipt {}, posted {}, by {}", id, number,
					result.getReceiptNo(), postingDate, user);
			return service.toDto(service.reception(id), null);
		}
		ErpFailure failure = result == null ? null : result.getFailure();
		String text = result == null || result.getMessage() == null ? "no answer" : result.getMessage();
		if (failure == ErpFailure.REFUSED) {
			backToInProgress(id, user, TransferReceptionException.ERP_REFUSED, text);
			throw new TransferReceptionException(HttpStatus.BAD_GATEWAY, TransferReceptionException.ERP_REFUSED,
					"The ERP refused the receipt of transfer " + number + ": " + text, "message", text);
		}
		if (failure == ErpFailure.NOT_REACHABLE) {
			backToInProgress(id, user, TransferReceptionException.ERP_UNREACHABLE,
					"The ERP could not be reached (nothing received): " + text);
			throw new TransferReceptionException(HttpStatus.SERVICE_UNAVAILABLE, TransferReceptionException.ERP_UNREACHABLE,
					"The ERP could not be reached for the receipt of transfer " + number + " (nothing received): " + text,
					"detail", text);
		}
		return unknown(id, user, TransferReceptionException.TO_VERIFY, "The ERP did not answer the receipt of transfer "
				+ number + " (" + text + "): it may have received it. Verify before anything else.");
	}

	// --- the verification -------------------------------------------------------------------------------------------

	/**
	 * h3: a reception TO_VERIFY compared with the ERP of now. 409 NOT_TO_VERIFY {status}, VALIDATION_RUNNING; 503
	 * ERP_UNREACHABLE (nothing changed).
	 */
	public TransferReceptionDTO verify(Long id, String user) {
		requireToVerify(service.reception(id));
		if (!RUNNING.add(id)) {
			throw running(id);
		}
		try {
			TransferReception reception = service.reception(id);
			requireToVerify(reception);
			String number = reception.getTransferNo();
			List<TransferReceptionLine> local = service.lines.findByReception_IdOrderByLineNoAscIdAsc(id);
			if (local.stream().anyMatch(line -> line.getBcQtyReceivedBefore() == null)) {
				// the validation stopped before its snapshots: no receipt was sent
				backToInProgress(id, user, TransferReceptionException.NOT_RECEIVED,
						"Verified: no receipt was sent to the ERP. Validate again.");
				LOGGER.info("Reception {} (transfer {}) verified by {}: nothing sent, back to IN_PROGRESS", id, number, user);
				return service.toDto(service.reception(id), null);
			}
			ErpTransferOrderDTO fresh = TransferReceptionService
					.readErp(() -> service.erp.pullTransferInTransit(number), "transfer " + number);
			if (fresh == null) {
				LOGGER.info("Reception {} (transfer {}) verified by {}: gone from the ERP, received", id, number, user);
				return validatedByReading(id, user, true);
			}
			Map<String, ErpTransferOrderLineDTO> erpLines = byId(fresh);
			boolean asCounted = true;
			boolean nothing = true;
			List<String> differences = new ArrayList<>();
			for (TransferReceptionLine line : local) {
				ErpTransferOrderLineDTO erpLine = erpLines.get(line.getBcLineId());
				if (erpLine == null) {
					asCounted = false;
					nothing = false;
					differences.add("line " + line.getLineNo() + ": no longer in the ERP");
					continue;
				}
				BigDecimal rise = received(erpLine).subtract(line.getBcQtyReceivedBefore());
				if (rise.signum() != 0) {
					nothing = false;
				}
				if (rise.compareTo(line.getQtyCounted()) != 0) {
					asCounted = false;
					differences.add("line " + line.getLineNo() + ": counted " + plain(line.getQtyCounted())
							+ ", received " + plain(rise));
				}
			}
			if (asCounted) {
				LOGGER.info("Reception {} (transfer {}) verified by {}: received as counted", id, number, user);
				return validatedByReading(id, user, TransferReceptionService.inTransit(fresh).isEmpty());
			}
			if (nothing) {
				backToInProgress(id, user, TransferReceptionException.NOT_RECEIVED,
						"Verified: the ERP did not receive transfer " + number + ". Validate again.");
				LOGGER.info("Reception {} (transfer {}) verified by {}: not received, back to IN_PROGRESS", id, number, user);
				return service.toDto(service.reception(id), null);
			}
			String text = "Verified: the ERP's received quantities differ from the count (" + String.join("; ", differences)
					+ "). Check transfer " + number + " in the ERP.";
			LocalDateTime now = now();
			service.tx.execute(status -> {
				TransferReception row = service.reception(id);
				row.setLastError(TransferReceptionService.cut(text, TransferReception.LAST_ERROR_LENGTH));
				row.setLastErrorCode(TransferReceptionException.RECEIVED_DIFFERENTLY);
				row.setUpdatedBy(user);
				row.setUpdatedAt(now);
				service.receptions.save(row);
				return null;
			});
			LOGGER.warn("Reception {} (transfer {}) verified by {}: {}", id, number, user, text);
			return service.toDto(service.reception(id), null);
		} finally {
			RUNNING.remove(id);
		}
	}

	// --- the reception's outcomes -----------------------------------------------------------------------------------

	/**
	 * TO_VERIFY back to IN_PROGRESS: the text in last_error and its code in last_error_code (null: an unexpected
	 * failure), no posting date, the snapshots forgotten.
	 */
	private void backToInProgress(Long id, String user, String code, String text) {
		LocalDateTime now = now();
		service.tx.execute(status -> {
			TransferReception row = service.reception(id);
			if (row.getStatus() != TransferReceptionStatus.TO_VERIFY) {
				return null;
			}
			row.setStatus(TransferReceptionStatus.IN_PROGRESS);
			row.setLastError(TransferReceptionService.cut(text, TransferReception.LAST_ERROR_LENGTH));
			row.setLastErrorCode(code);
			row.setPostingDate(null);
			row.setValidatedBy(null);
			row.setUpdatedBy(user);
			row.setUpdatedAt(now);
			service.receptions.save(row);
			service.receptions.flush();
			service.lines.clearReceivedBefore(id);
			return null;
		});
		LOGGER.info("Reception {}: back to IN_PROGRESS ({})", id, text);
	}

	/** The receipt's answer is not known: stays TO_VERIFY, the text in last_error, its code in last_error_code. */
	private TransferReceptionDTO unknown(Long id, String user, String code, String text) {
		LocalDateTime now = now();
		service.tx.execute(status -> {
			TransferReception row = service.reception(id);
			row.setLastError(TransferReceptionService.cut(text, TransferReception.LAST_ERROR_LENGTH));
			row.setLastErrorCode(code);
			row.setUpdatedBy(user);
			row.setUpdatedAt(now);
			service.receptions.save(row);
			return null;
		});
		LOGGER.warn("Reception {}: {}", id, text);
		return service.toDto(service.reception(id), null);
	}

	/** VALIDATED by reading the ERP: no receipt number known (bc_receipt_no empty), verified_by_reading. */
	private TransferReceptionDTO validatedByReading(Long id, String user, boolean completely) {
		LocalDateTime now = now();
		service.tx.execute(status -> {
			TransferReception row = service.reception(id);
			row.setStatus(TransferReceptionStatus.VALIDATED);
			row.setBcReceiptNo(null);
			row.setVerifiedByReading(Boolean.TRUE);
			row.setCompletelyReceived(completely);
			row.setValidatedAt(now);
			row.setLastError(null);
			row.setLastErrorCode(null);
			row.setUpdatedBy(user);
			row.setUpdatedAt(now);
			service.receptions.save(row);
			return null;
		});
		return service.toDto(service.reception(id), null);
	}

	// --- helpers ----------------------------------------------------------------------------------------------------

	/** The code a failure leaves in last_error_code: its refusal's, else none (an unexpected failure). */
	static String codeOf(RuntimeException e) {
		return e instanceof TransferReceptionException ? ((TransferReceptionException) e).getCode() : null;
	}

	/** The text a failure leaves in last_error: with ERP_REFUSED the ERP's own message as it came, else the message. */
	static String textOf(RuntimeException e) {
		if (e instanceof TransferReceptionException
				&& TransferReceptionException.ERP_REFUSED.equals(((TransferReceptionException) e).getCode())) {
			Object message = ((TransferReceptionException) e).getParams().get("message");
			if (message != null && !String.valueOf(message).trim().isEmpty()) {
				return String.valueOf(message);
			}
		}
		return e.getMessage();
	}

	private static void requireToVerify(TransferReception reception) {
		if (reception.getStatus() != TransferReceptionStatus.TO_VERIFY) {
			throw TransferReceptionException.conflict(TransferReceptionException.NOT_TO_VERIFY,
					"Reception " + reception.getId() + " is " + reception.getStatus() + ": nothing to verify", "id",
					reception.getId(), "status", reception.getStatus().name());
		}
	}

	private static TransferReceptionException running(Long id) {
		return TransferReceptionException.conflict(TransferReceptionException.VALIDATION_RUNNING,
				"Reception " + id + " is being validated or verified right now", "id", id);
	}

	private static TransferReceptionException nothingCounted(TransferReception reception) {
		return TransferReceptionException.conflict(TransferReceptionException.NOTHING_COUNTED,
				"Nothing is counted on transfer " + reception.getTransferNo() + ": nothing to receive", "id",
				reception.getId());
	}

	private static boolean anyCounted(List<TransferReceptionLine> lines) {
		return lines.stream().anyMatch(line -> line.getQtyCounted() != null && line.getQtyCounted().signum() > 0);
	}

	private static Map<String, ErpTransferOrderLineDTO> byId(ErpTransferOrderDTO transfer) {
		Map<String, ErpTransferOrderLineDTO> answer = new LinkedHashMap<>();
		for (ErpTransferOrderLineDTO line : transfer.getLines()) {
			answer.putIfAbsent(line.getId(), line);
		}
		return answer;
	}

	private static BigDecimal received(ErpTransferOrderLineDTO line) {
		return line == null || line.getQuantityReceived() == null ? BigDecimal.ZERO : line.getQuantityReceived();
	}

	private static String plain(BigDecimal value) {
		return value.stripTrailingZeros().toPlainString();
	}

	private LocalDateTime now() {
		return LocalDateTime.now(service.clock);
	}
}
