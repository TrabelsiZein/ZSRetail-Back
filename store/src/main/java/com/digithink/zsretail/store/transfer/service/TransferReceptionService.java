package com.digithink.zsretail.store.transfer.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.erp.service.ErpSynchronizationManager;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemBarcode;
import com.digithink.zsretail.core.repository.ItemBarcodeRepository;
import com.digithink.zsretail.erp.api.ErpQuickCalls;
import com.digithink.zsretail.erp.api.ErpStoreLocation;
import com.digithink.zsretail.erp.api.ErpStoreLocationMissingException;
import com.digithink.zsretail.erp.api.dto.ErpTransferOrderDTO;
import com.digithink.zsretail.erp.api.dto.ErpTransferOrderLineDTO;
import com.digithink.zsretail.store.transfer.TransferReceptionException;
import com.digithink.zsretail.store.transfer.dto.TransferInTransitDTO;
import com.digithink.zsretail.store.transfer.dto.TransferReceptionCountDTO;
import com.digithink.zsretail.store.transfer.dto.TransferReceptionDTO;
import com.digithink.zsretail.store.transfer.dto.TransferReceptionLineDTO;
import com.digithink.zsretail.store.transfer.model.TransferReception;
import com.digithink.zsretail.store.transfer.model.TransferReceptionLine;
import com.digithink.zsretail.store.transfer.model.TransferReceptionStatus;
import com.digithink.zsretail.store.transfer.repository.TransferItemLookup;
import com.digithink.zsretail.store.transfer.repository.TransferReceptionLineRepository;
import com.digithink.zsretail.store.transfer.repository.TransferReceptionRepository;

/**
 * 3.6.0, Réception transfert, steps B3 and B5 (docs/modules/transfer-reception.md): the transfers the ERP shipped to
 * this store, a reception opened on one, counted by scan, a line reset, a reception cancelled; the history. The validation and the verification
 * are TransferReceptionValidation (step B4).
 * <ul>
 * <li>Every ERP call goes through ErpSynchronizationManager (the communications log), with the quick timeouts (someone
 * waits). An ERP that cannot be read: ERP_UNREACHABLE, nothing changed here; the store's location not chosen (General
 * Setup DEFAULT_LOCATION, 3.7.0): ERP_LOCATION_NOT_SET, nothing read.</li>
 * <li>A count changes only by a scan (+1) or a reset (0), each one conditional statement
 * (TransferReceptionLineRepository): no count is typed or sent.</li>
 * <li>The reception copies the ERP lines in transit (quantity above 0) when it is opened, each with its local item found
 * once (item code, else ERP id; NAV item number and variant for a variant). A line without a local item, or in another
 * unit than the item's, or with a quantity that is not whole, is never counted: it stays in transit in the ERP.</li>
 * <li>No stock and no cost are written here: the ERP keeps this store's stock and posts the receipt.</li>
 * </ul>
 */
@Service
public class TransferReceptionService {

	private static final Logger LOGGER = LoggerFactory.getLogger(TransferReceptionService.class);

	/** The statuses of an open reception: at most one per transfer (ux_transfer_reception_open). */
	public static final Set<TransferReceptionStatus> OPEN = Collections
			.unmodifiableSet(EnumSet.of(TransferReceptionStatus.IN_PROGRESS, TransferReceptionStatus.TO_VERIFY));

	final TransferReceptionRepository receptions;
	final TransferReceptionLineRepository lines;
	final TransferItemLookup items;
	final ItemBarcodeRepository barcodes;
	final ErpSynchronizationManager erp;
	final ErpStoreLocation storeLocation;
	final TransactionOperations tx;
	Clock clock = Clock.systemDefaultZone();

	@Autowired
	public TransferReceptionService(TransferReceptionRepository receptions, TransferReceptionLineRepository lines,
			TransferItemLookup items, ItemBarcodeRepository barcodes, ErpSynchronizationManager erp,
			ErpStoreLocation storeLocation, PlatformTransactionManager transactionManager) {
		this(receptions, lines, items, barcodes, erp, storeLocation, new TransactionTemplate(transactionManager));
	}

	/** Tests: the transactions given (a test bed's session). */
	TransferReceptionService(TransferReceptionRepository receptions, TransferReceptionLineRepository lines,
			TransferItemLookup items, ItemBarcodeRepository barcodes, ErpSynchronizationManager erp,
			ErpStoreLocation storeLocation, TransactionOperations tx) {
		this.receptions = receptions;
		this.lines = lines;
		this.items = items;
		this.barcodes = barcodes;
		this.erp = erp;
		this.storeLocation = storeLocation;
		this.tx = tx;
	}

	// --- the transfers to receive ---------------------------------------------------------------------------------

	/**
	 * The transfers the ERP shipped to this store, read now, each with the reception open on it here (if any) and the
	 * number of its receptions this store validated (validatedReceptions: a transfer still in transit after one was
	 * received in part). The ERP once; this store's table twice for the whole list, never once per transfer.
	 */
	public List<TransferInTransitDTO> transfersInTransit() {
		List<ErpTransferOrderDTO> transfers = readErp(() -> erp.pullTransfersInTransit(), "the transfers to receive");
		if (transfers == null) {
			transfers = Collections.emptyList();
		}
		Map<String, TransferReception> open = new HashMap<>();
		Map<String, Long> validated = new HashMap<>();
		String location = location();
		if (location != null) {
			for (TransferReception reception : receptions.findByTransferToCodeAndStatusIn(location, OPEN)) {
				open.put(reception.getTransferNo(), reception);
			}
			validated = validatedCounts(location, transfers);
		}
		List<TransferInTransitDTO> answer = new ArrayList<>();
		for (ErpTransferOrderDTO transfer : transfers) {
			TransferInTransitDTO dto = new TransferInTransitDTO();
			dto.setNumber(transfer.getNumber());
			dto.setTransferFromCode(transfer.getTransferFromCode());
			dto.setTransferFromName(transfer.getTransferFromName());
			dto.setShipmentDate(transfer.getShipmentDate());
			dto.setReceiptDate(transfer.getReceiptDate());
			TransferReception reception = open.get(transfer.getNumber());
			if (reception != null) {
				dto.setOpenReceptionId(reception.getId());
				dto.setOpenReceptionStatus(reception.getStatus().name());
			}
			dto.setValidatedReceptions(validated.getOrDefault(transfer.getNumber(), 0L));
			answer.add(dto);
		}
		return answer;
	}

	/** At most this many numbers in one IN list (SQL Server takes up to 2,100 parameters in a statement). */
	static final int COUNT_CHUNK = 1000;

	/** The validated receptions of these transfers at this location, by transfer number (none: absent). */
	Map<String, Long> validatedCounts(String location, List<ErpTransferOrderDTO> transfers) {
		List<String> numbers = transfers.stream().map(ErpTransferOrderDTO::getNumber).filter(Objects::nonNull).distinct()
				.collect(Collectors.toList());
		Map<String, Long> counts = new HashMap<>();
		for (int from = 0; from < numbers.size(); from += COUNT_CHUNK) {
			List<String> chunk = numbers.subList(from, Math.min(from + COUNT_CHUNK, numbers.size()));
			for (Object[] row : receptions.countByTransfer(location, TransferReceptionStatus.VALIDATED, chunk)) {
				counts.put((String) row[0], ((Number) row[1]).longValue());
			}
		}
		return counts;
	}

	// --- open, get ------------------------------------------------------------------------------------------------

	/**
	 * Opens a reception on this store's transfer: read now from the ERP with its lines, the lines in transit copied at
	 * 0. 409 RECEPTION_ALREADY_OPEN {id} when one is open on it (also when two users open it at the same time: the
	 * unique index refuses the second).
	 */
	public TransferReceptionDTO open(String transferNo, String user) {
		String number = transferNo == null ? null : transferNo.trim();
		if (number == null || number.isEmpty()) {
			throw TransferReceptionException.scan(TransferReceptionException.TRANSFER_NUMBER_REQUIRED,
					"The transfer's number is required");
		}
		String location = location();
		alreadyOpen(location, number).ifPresent(id -> {
			throw alreadyOpenRefusal(number, id);
		});
		ErpTransferOrderDTO transfer = readErp(() -> erp.pullTransferInTransit(number), "transfer " + number);
		if (transfer == null) {
			throw TransferReceptionException.notFound(TransferReceptionException.TRANSFER_NOT_FOUND,
					"Transfer " + number + " is not in transit to this store in the ERP", "transferNo", number);
		}
		List<ErpTransferOrderLineDTO> inTransit = inTransit(transfer);
		if (inTransit.isEmpty()) {
			throw TransferReceptionException.conflict(TransferReceptionException.NOTHING_IN_TRANSIT,
					"Transfer " + number + " has nothing in transit any more", "transferNo", number);
		}
		Map<ErpTransferOrderLineDTO, Item> itemsOfLines = localItems(inTransit);
		String to = blankToNull(transfer.getTransferToCode()) != null ? transfer.getTransferToCode().trim() : location;
		LocalDateTime now = LocalDateTime.now(clock);
		Long id;
		try {
			id = tx.execute(status -> {
				TransferReception reception = new TransferReception();
				reception.setBcTransferId(transfer.getId());
				reception.setTransferNo(number);
				reception.setTransferFromCode(cut(transfer.getTransferFromCode(), TransferReception.LOCATION_CODE_LENGTH));
				reception.setTransferFromName(cut(transfer.getTransferFromName(), TransferReception.LOCATION_NAME_LENGTH));
				reception.setTransferToCode(to);
				reception.setShipmentDate(transfer.getShipmentDate());
				reception.setReceiptDate(transfer.getReceiptDate());
				reception.setStatus(TransferReceptionStatus.IN_PROGRESS);
				stamp(reception, user, now);
				TransferReception saved = receptions.saveAndFlush(reception);
				for (ErpTransferOrderLineDTO erpLine : inTransit) {
					lines.save(newLine(saved, erpLine, itemsOfLines.get(erpLine), user, now));
				}
				lines.flush();
				return saved.getId();
			});
		} catch (DataIntegrityViolationException twice) {
			// ux_transfer_reception_open: opened by someone else meanwhile
			Long other = alreadyOpen(location, number).orElse(null);
			LOGGER.info("Transfer {}: a reception was opened meanwhile ({}): not opened twice", number, other);
			throw alreadyOpenRefusal(number, other);
		}
		LOGGER.info("Transfer {}: reception {} opened by {} ({} lines in transit)", number, id, user, inTransit.size());
		return get(id);
	}

	/** A reception with its lines. 404 RECEPTION_NOT_FOUND. */
	public TransferReceptionDTO get(Long id) {
		return toDto(reception(id));
	}

	// --- the history ---------------------------------------------------------------------------------------------

	/** The history's widest dates (no date filter): SQL Server cannot type a null date. */
	static final LocalDate HISTORY_FIRST_DAY = LocalDate.of(2000, 1, 1);
	static final LocalDate HISTORY_LAST_DAY = LocalDate.of(9998, 12, 31);
	static final int HISTORY_MAX_SIZE = 100;

	/**
	 * Step B5: the receptions of this store, newest opened first, a page of them without their lines (their totals
	 * only). Filters, each optional: a status (IN_PROGRESS, TO_VERIFY, VALIDATED, CANCELLED, any case), the day opened
	 * from and to (both included). Read here only: no ERP call. 400 INVALID_FILTER for an unknown status or from after to.
	 */
	public Page<TransferReceptionDTO> history(String status, LocalDate from, LocalDate to, int page, int size) {
		Collection<TransferReceptionStatus> statuses = EnumSet.allOf(TransferReceptionStatus.class);
		String wanted = blankToNull(status);
		if (wanted != null) {
			try {
				statuses = EnumSet.of(TransferReceptionStatus.valueOf(wanted.trim().toUpperCase(Locale.ROOT)));
			} catch (IllegalArgumentException e) {
				throw TransferReceptionException.scan(TransferReceptionException.INVALID_FILTER,
						"Unknown status " + wanted + " (IN_PROGRESS, TO_VERIFY, VALIDATED, CANCELLED)", "status", wanted);
			}
		}
		LocalDate first = from == null ? HISTORY_FIRST_DAY : from;
		LocalDate last = to == null ? HISTORY_LAST_DAY : to;
		if (first.isAfter(last)) {
			throw TransferReceptionException.scan(TransferReceptionException.INVALID_FILTER,
					"The first day " + first + " is after the last day " + last, "from", first.toString(), "to",
					last.toString());
		}
		PageRequest request = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), HISTORY_MAX_SIZE),
				Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
		Page<TransferReception> found = receptions.history(statuses, first.atStartOfDay(),
				last.plusDays(1).atStartOfDay(), request);
		Map<Long, Object[]> totals = new HashMap<>();
		List<Long> ids = found.getContent().stream().map(TransferReception::getId).collect(Collectors.toList());
		if (!ids.isEmpty()) {
			for (Object[] row : lines.totals(ids)) {
				totals.put((Long) row[0], row);
			}
		}
		return found.map(reception -> summary(reception, totals.get(reception.getId())));
	}

	/** A reception of the history: its header, its line count and totals, no lines. */
	private TransferReceptionDTO summary(TransferReception reception, Object[] totals) {
		TransferReceptionDTO dto = header(reception);
		if (totals != null) {
			dto.setLineCount(((Number) totals[1]).intValue());
			dto.setTotalInTransit(totals[2] == null ? BigDecimal.ZERO : (BigDecimal) totals[2]);
			dto.setTotalCounted(totals[3] == null ? BigDecimal.ZERO : (BigDecimal) totals[3]);
		}
		return dto;
	}

	// --- scan, reset, cancel --------------------------------------------------------------------------------------

	/**
	 * One scan: the item of the code (an active barcode, else an item code) counts +1 on its first line of the reception
	 * (ERP order) not full and scannable. Refused 400 with BARCODE_UNKNOWN, ITEM_NOT_ON_TRANSFER, UNIT_NOT_SCANNABLE or
	 * LINE_FULL; 409 when the reception is not IN_PROGRESS. Always exactly one: no quantity is read from the request.
	 * The answer: the line counted and the totals only (countAnswer), not the whole reception.
	 */
	public TransferReceptionCountDTO scan(Long id, String code, String user) {
		TransferReception reception = reception(id);
		requireInProgress(reception);
		String scanned = code == null ? "" : code.trim();
		Item item = scanned.isEmpty() ? null : itemOfCode(scanned);
		if (item == null) {
			throw TransferReceptionException.scan(TransferReceptionException.BARCODE_UNKNOWN,
					"No item has the code " + scanned, "code", scanned);
		}
		List<TransferReceptionLine> ofItem = lines.findByReception_IdAndItemIdOrderByLineNoAscIdAsc(id, item.getId());
		if (ofItem.isEmpty()) {
			throw TransferReceptionException.scan(TransferReceptionException.ITEM_NOT_ON_TRANSFER,
					"Item " + item.getItemCode() + " is not on transfer " + reception.getTransferNo(), "code", scanned,
					"itemCode", item.getItemCode(), "itemName", item.getName());
		}
		List<TransferReceptionLine> scannable = ofItem.stream().filter(line -> scannable(line, item))
				.collect(Collectors.toList());
		if (scannable.isEmpty()) {
			TransferReceptionLine first = ofItem.get(0);
			throw TransferReceptionException.scan(TransferReceptionException.UNIT_NOT_SCANNABLE,
					"Item " + item.getItemCode() + " is in transit in " + first.getUnitOfMeasureCode() + " ("
							+ first.getQtyInTransit().stripTrailingZeros().toPlainString()
							+ "): it cannot be counted by scan here, it stays in transit",
					"itemCode", item.getItemCode(), "unit", first.getUnitOfMeasureCode(), "itemUnit",
					item.getUnitOfMeasure());
		}
		LocalDateTime now = LocalDateTime.now(clock);
		for (TransferReceptionLine line : scannable) {
			Integer counted = tx.execute(status -> lines.countOne(id, line.getId(), TransferReceptionStatus.IN_PROGRESS,
					user, now));
			if (counted != null && counted == 1) {
				return countAnswer(reception, line.getId(), item);
			}
		}
		// Nothing counted: every line full, or the reception no longer open (the validation took it meanwhile)
		requireInProgress(reception(id));
		throw TransferReceptionException.scan(TransferReceptionException.LINE_FULL,
				"Item " + item.getItemCode() + " is already counted up to its quantity in transit", "itemCode",
				item.getItemCode(), "itemName", item.getName());
	}

	/**
	 * A line of the reception back to 0. 404 LINE_NOT_FOUND; 409 when the reception is not IN_PROGRESS. The answer: the
	 * line reset and the totals only (countAnswer).
	 */
	public TransferReceptionCountDTO reset(Long id, Long lineId, String user) {
		TransferReception reception = reception(id);
		requireInProgress(reception);
		TransferReceptionLine line = lineId == null ? null : lines.findById(lineId).orElse(null);
		if (line == null || !id.equals(line.getReception().getId())) {
			throw TransferReceptionException.notFound(TransferReceptionException.LINE_NOT_FOUND,
					"Line " + lineId + " is not a line of reception " + id, "lineId", lineId);
		}
		LocalDateTime now = LocalDateTime.now(clock);
		Integer reset = tx.execute(status -> lines.resetCount(id, lineId, TransferReceptionStatus.IN_PROGRESS,
				BigDecimal.ZERO, user, now));
		if (reset == null || reset == 0) {
			requireInProgress(reception(id));
		}
		LOGGER.info("Reception {} (transfer {}): line {} ({}) reset to 0 by {}", id, reception.getTransferNo(),
				line.getLineNo(), line.getItemNo(), user);
		Item item = line.getItemId() == null ? null
				: items.findByIdIn(Collections.singleton(line.getItemId())).stream().findFirst().orElse(null);
		return countAnswer(reception, lineId, item);
	}

	/**
	 * Cancels an IN_PROGRESS reception: CANCELLED, kept in the history, its transfer free to be opened again. Nothing is
	 * sent to the ERP. 409 TO_VERIFY (to verify first) or RECEPTION_NOT_OPEN.
	 */
	public TransferReceptionDTO cancel(Long id, String user) {
		TransferReception reception = reception(id);
		LocalDateTime now = LocalDateTime.now(clock);
		Integer changed = tx.execute(status -> receptions.changeStatus(id, TransferReceptionStatus.IN_PROGRESS,
				TransferReceptionStatus.CANCELLED, user, now));
		if (changed == null || changed == 0) {
			requireInProgress(reception(id));
		}
		LOGGER.info("Reception {} (transfer {}) cancelled by {}", id, reception.getTransferNo(), user);
		return toDto(reception(id));
	}

	// --- shared with the validation ---------------------------------------------------------------------------------

	TransferReception reception(Long id) {
		Optional<TransferReception> found = id == null ? Optional.empty() : receptions.findById(id);
		return found.orElseThrow(() -> TransferReceptionException.notFound(TransferReceptionException.RECEPTION_NOT_FOUND,
				"Reception " + id + " not found", "id", id));
	}

	/** 409 TO_VERIFY or RECEPTION_NOT_OPEN {status} unless the reception is IN_PROGRESS. */
	static void requireInProgress(TransferReception reception) {
		if (reception.getStatus() == TransferReceptionStatus.IN_PROGRESS) {
			return;
		}
		if (reception.getStatus() == TransferReceptionStatus.TO_VERIFY) {
			throw TransferReceptionException.conflict(TransferReceptionException.TO_VERIFY, "Reception "
					+ reception.getId() + " was sent to the ERP without a known answer: verify it first", "id",
					reception.getId());
		}
		throw TransferReceptionException.conflict(TransferReceptionException.RECEPTION_NOT_OPEN,
				"Reception " + reception.getId() + " is " + reception.getStatus(), "id", reception.getId(), "status",
				reception.getStatus().name());
	}

	/**
	 * An ERP read (the quick timeouts); a failure: 503 ERP_UNREACHABLE, nothing changed. 3.7.0: the store's location not
	 * chosen (the connector refused before any call): 409 ERP_LOCATION_NOT_SET, no log line here (the manager wrote its
	 * WARN line).
	 */
	static <T> T readErp(java.util.function.Supplier<T> read, String what) {
		try {
			return ErpQuickCalls.run(read);
		} catch (ErpStoreLocationMissingException e) {
			throw TransferReceptionException.conflict(TransferReceptionException.ERP_LOCATION_NOT_SET,
					"The store's location is not set (General setup, DEFAULT_LOCATION): " + what
							+ " cannot be read from the ERP",
					"detail", e.getMessage());
		} catch (RuntimeException e) {
			LOGGER.warn("Réception transfert: {} could not be read from the ERP: {}", what, e.getMessage());
			throw new TransferReceptionException(HttpStatus.SERVICE_UNAVAILABLE,
					TransferReceptionException.ERP_UNREACHABLE,
					"The ERP could not be read (" + what + "): " + e.getMessage(), "detail", e.getMessage());
		}
	}

	/** The ERP lines with a quantity in transit above 0 (the others have nothing to receive). */
	static List<ErpTransferOrderLineDTO> inTransit(ErpTransferOrderDTO transfer) {
		List<ErpTransferOrderLineDTO> answer = new ArrayList<>();
		for (ErpTransferOrderLineDTO line : transfer.getLines()) {
			if (line.getQtyInTransit() != null && line.getQtyInTransit().signum() > 0) {
				answer.add(line);
			}
		}
		return answer;
	}

	/** The local item of each ERP line (absent: none), read in a few queries for the whole transfer. */
	Map<ErpTransferOrderLineDTO, Item> localItems(Collection<ErpTransferOrderLineDTO> erpLines) {
		Set<String> numbers = new LinkedHashSet<>();
		for (ErpTransferOrderLineDTO line : erpLines) {
			String number = blankToNull(line.getItemNo());
			if (number != null) {
				numbers.add(number.trim());
			}
		}
		Map<ErpTransferOrderLineDTO, Item> answer = new HashMap<>();
		if (numbers.isEmpty()) {
			return answer;
		}
		Map<String, Item> byCode = firstBy(items.findByItemCodeIn(numbers), Item::getItemCode);
		Map<String, Item> byErpId = firstBy(items.findByErpExternalIdIn(numbers), Item::getErpExternalId);
		Map<String, Item> byNavVariant = firstBy(items.findByNavItemNoIn(numbers),
				item -> variantKey(item.getNavItemNo(), item.getVariantCode()));
		for (ErpTransferOrderLineDTO line : erpLines) {
			String number = blankToNull(line.getItemNo());
			if (number == null) {
				continue;
			}
			number = number.trim();
			String variant = blankToNull(line.getVariantCode());
			Item item;
			if (variant != null) {
				item = byNavVariant.get(variantKey(number, variant));
			} else {
				item = byCode.get(number);
				if (item == null) {
					item = byErpId.get(number);
				}
				if (item == null) {
					item = byNavVariant.get(variantKey(number, null));
				}
			}
			if (item != null) {
				answer.put(line, item);
			}
		}
		return answer;
	}

	/** Scannable: a local item, a whole quantity in transit, and the item's unit (when both are known). */
	static boolean scannable(TransferReceptionLine line, Item item) {
		return item != null && whole(line.getQtyInTransit()) && sameUnit(line.getUnitOfMeasureCode(), item.getUnitOfMeasure());
	}

	static boolean whole(BigDecimal quantity) {
		return quantity != null && quantity.signum() > 0 && quantity.stripTrailingZeros().scale() <= 0;
	}

	/** The same unit, case and spaces aside; unknown on either side (blank): not a different unit. */
	static boolean sameUnit(String lineUnit, String itemUnit) {
		String a = blankToNull(lineUnit);
		String b = blankToNull(itemUnit);
		return a == null || b == null || a.trim().equalsIgnoreCase(b.trim());
	}

	/** A reception's header fields (no lines, no totals). */
	static TransferReceptionDTO header(TransferReception reception) {
		TransferReceptionDTO dto = new TransferReceptionDTO();
		dto.setId(reception.getId());
		dto.setTransferNo(reception.getTransferNo());
		dto.setTransferFromCode(reception.getTransferFromCode());
		dto.setTransferFromName(reception.getTransferFromName());
		dto.setTransferToCode(reception.getTransferToCode());
		dto.setShipmentDate(reception.getShipmentDate());
		dto.setReceiptDate(reception.getReceiptDate());
		dto.setStatus(reception.getStatus().name());
		dto.setPostingDate(reception.getPostingDate());
		dto.setValidatedBy(reception.getValidatedBy());
		dto.setValidatedAt(reception.getValidatedAt());
		dto.setBcReceiptNo(reception.getBcReceiptNo());
		dto.setCompletelyReceived(reception.getCompletelyReceived());
		dto.setVerifiedByReading(reception.getVerifiedByReading());
		dto.setLastError(reception.getLastError());
		dto.setLastErrorCode(reception.getLastErrorCode());
		dto.setCreatedAt(reception.getCreatedAt());
		dto.setCreatedBy(reception.getCreatedBy());
				return dto;
	}

	/**
	 * The answer of a scan or a reset: the reception's id and status, the one line read again (the count's UPDATE cleared
	 * the persistence context: its value of now) with its item, and the totals of all the lines in one query.
	 */
	TransferReceptionCountDTO countAnswer(TransferReception reception, Long lineId, Item item) {
		TransferReceptionCountDTO dto = new TransferReceptionCountDTO();
		dto.setId(reception.getId());
		dto.setStatus(reception.getStatus().name());
		lines.findById(lineId).ifPresent(row -> dto.setLine(lineDto(row, item)));
		for (Object[] totals : lines.totals(Collections.singletonList(reception.getId()))) {
			dto.setLineCount(((Number) totals[1]).intValue());
			dto.setTotalInTransit(totals[2] == null ? BigDecimal.ZERO : (BigDecimal) totals[2]);
			dto.setTotalCounted(totals[3] == null ? BigDecimal.ZERO : (BigDecimal) totals[3]);
		}
		return dto;
	}

	/** One line as the page shows it: its local item's code and name, its state, full. */
	static TransferReceptionLineDTO lineDto(TransferReceptionLine row, Item item) {
		TransferReceptionLineDTO line = new TransferReceptionLineDTO();
		line.setId(row.getId());
		line.setLineNo(row.getLineNo());
		line.setItemNo(row.getItemNo());
		line.setVariantCode(row.getVariantCode());
		line.setDescription(row.getDescription());
		line.setUnitOfMeasureCode(row.getUnitOfMeasureCode());
		line.setItemId(row.getItemId());
		line.setItemCode(item == null ? null : item.getItemCode());
		line.setItemName(item == null ? null : item.getName());
		line.setVariantDescription(item == null ? null : item.getVariantDescription());
		line.setQtyInTransit(row.getQtyInTransit());
		line.setQtyCounted(row.getQtyCounted());
		line.setState(item == null ? TransferReceptionLineDTO.ABSENT_ITEM
				: scannable(row, item) ? TransferReceptionLineDTO.SCANNABLE : TransferReceptionLineDTO.UNIT_NOT_SCANNABLE);
		line.setFull(row.getQtyCounted() != null && row.getQtyCounted().compareTo(row.getQtyInTransit()) >= 0);
		return line;
	}

	TransferReceptionDTO toDto(TransferReception reception) {
		TransferReceptionDTO dto = header(reception);
		List<TransferReceptionLine> rows = lines.findByReception_IdOrderByLineNoAscIdAsc(reception.getId());
		Set<Long> itemIds = rows.stream().map(TransferReceptionLine::getItemId).filter(java.util.Objects::nonNull)
				.collect(Collectors.toSet());
		Map<Long, Item> itemsById = itemIds.isEmpty() ? Collections.emptyMap()
				: items.findByIdIn(itemIds).stream().collect(Collectors.toMap(Item::getId, item -> item, (a, b) -> a));
		BigDecimal inTransit = BigDecimal.ZERO;
		BigDecimal counted = BigDecimal.ZERO;
		for (TransferReceptionLine row : rows) {
			Item item = row.getItemId() == null ? null : itemsById.get(row.getItemId());
			dto.getLines().add(lineDto(row, item));
			inTransit = inTransit.add(row.getQtyInTransit());
			counted = counted.add(row.getQtyCounted() == null ? BigDecimal.ZERO : row.getQtyCounted());
		}
		dto.setLineCount(rows.size());
		dto.setTotalInTransit(inTransit);
		dto.setTotalCounted(counted);
		return dto;
	}

	/** General Setup DEFAULT_LOCATION, trimmed; null when not set (the connector then refuses to read). */
	String location() {
		return blankToNull(storeLocation.defaultLocationCode()) == null ? null : storeLocation.defaultLocationCode().trim();
	}

	static TransferReceptionLine newLine(TransferReception reception, ErpTransferOrderLineDTO erpLine, Item item,
			String user, LocalDateTime now) {
		TransferReceptionLine line = new TransferReceptionLine();
		line.setReception(reception);
		line.setBcLineId(erpLine.getId());
		line.setLineNo(erpLine.getLineNo());
		line.setItemNo(erpLine.getItemNo() == null ? "" : erpLine.getItemNo().trim());
		line.setVariantCode(erpLine.getVariantCode() == null ? "" : erpLine.getVariantCode().trim());
		line.setDescription(cut(erpLine.getDescription(), TransferReceptionLine.DESCRIPTION_LENGTH));
		line.setUnitOfMeasureCode(cut(erpLine.getUnitOfMeasureCode(), TransferReceptionLine.UNIT_LENGTH));
		line.setItemId(item == null ? null : item.getId());
		line.setQtyInTransit(erpLine.getQtyInTransit());
		line.setQtyCounted(BigDecimal.ZERO);
		stamp(line, user, now);
		return line;
	}

	static void stamp(com.digithink.zsretail.core.model._BaseEntity row, String user, LocalDateTime now) {
		row.setCreatedBy(user);
		row.setUpdatedBy(user);
		row.setCreatedAt(now);
		row.setUpdatedAt(now);
	}

	// --- helpers ----------------------------------------------------------------------------------------------------

	private Optional<Long> alreadyOpen(String location, String number) {
		if (location == null) {
			return Optional.empty();
		}
		return receptions.findFirstByTransferToCodeAndTransferNoAndStatusIn(location, number, OPEN)
				.map(TransferReception::getId);
	}

	private static TransferReceptionException alreadyOpenRefusal(String number, Long id) {
		return TransferReceptionException.conflict(TransferReceptionException.RECEPTION_ALREADY_OPEN,
				"A reception of transfer " + number + " is already open (" + id + ")", "transferNo", number, "id", id);
	}

	/** An active barcode's item, else the item of that code. */
	private Item itemOfCode(String code) {
		Optional<Item> byBarcode = barcodes.findByBarcode(code)
				.filter(barcode -> barcode.getActive() == null || Boolean.TRUE.equals(barcode.getActive()))
				.map(ItemBarcode::getItem);
		return byBarcode.isPresent() ? byBarcode.get() : items.findFirstByItemCode(code).orElse(null);
	}

	private static <K> Map<K, Item> firstBy(List<Item> found, Function<Item, K> key) {
		Map<K, Item> answer = new HashMap<>();
		for (Item item : found) {
			K k = key.apply(item);
			if (k != null) {
				answer.putIfAbsent(k, item);
			}
		}
		return answer;
	}

	private static String variantKey(String navItemNo, String variant) {
		return (navItemNo == null ? "" : navItemNo.trim()) + "|"
				+ (variant == null ? "" : variant.trim().toUpperCase(Locale.ROOT));
	}

	static String blankToNull(String value) {
		return value == null || value.trim().isEmpty() ? null : value;
	}

	static String cut(String value, int max) {
		if (value == null) {
			return null;
		}
		String trimmed = value.trim();
		return trimmed.length() > max ? trimmed.substring(0, max) : trimmed;
	}
}
