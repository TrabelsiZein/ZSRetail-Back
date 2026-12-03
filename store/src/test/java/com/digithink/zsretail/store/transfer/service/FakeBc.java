package com.digithink.zsretail.store.transfer.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.digithink.zsretail.erp.api.ErpQuickCalls;
import com.digithink.zsretail.erp.api.dto.ErpFailure;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.erp.api.dto.ErpTransferOrderDTO;
import com.digithink.zsretail.erp.api.dto.ErpTransferOrderLineDTO;
import com.digithink.zsretail.erp.api.dto.ErpTransferReceiptResult;

/**
 * 3.6.0, Réception transfert tests: a Business Central of transfers in memory, behaving as BC 28's transfer pages do
 * for the store's calls (no network). A line's quantity to receive is all in transit by default (BC's default, so a line
 * not counted must be set to 0), a receipt receives each line's quantity to receive, adds it to quantityReceived and
 * sets the quantity to receive back to what is left in transit; a transfer with nothing left in transit is no longer
 * listed (gone). Each call is written in {@link #calls} ("GET n", "PATCH line qty", "POST n date"), with whether it ran
 * under ErpQuickCalls ({@link #quick}).
 */
public final class FakeBc {

	/** What the next receipts do. */
	public enum Receipt {
		/** Received, answered. */
		POSTED,
		/** Refused (an HTTP 400 and BC's French text): nothing received. */
		REFUSED,
		/** Not reached (a connection refused): NOT_REACHABLE, nothing received. */
		NOT_REACHABLE,
		/** Received, but the answer was lost (a read timeout): NO_ANSWER. */
		NO_ANSWER_POSTED,
		/** Not received, and no answer: NO_ANSWER. */
		NO_ANSWER_NOT_POSTED,
		/** Received, then the connector threw (no result). */
		THROWN_POSTED,
		/** Part of the lines received (BC posted some, then failed): NO_ANSWER; for "anything else". */
		NO_ANSWER_PARTLY_POSTED
	}

	public static final String REFUSAL_TEXT = "Il n'y a rien à réceptionner.";

	public final Map<String, Transfer> transfers = new LinkedHashMap<>();
	public final List<String> calls = Collections.synchronizedList(new ArrayList<>());
	public final List<Boolean> quick = Collections.synchronizedList(new ArrayList<>());
	/** Thrown by every read while set. */
	public volatile RuntimeException readFailure;
	/** A PATCH of this line id fails (REFUSED). */
	public volatile String patchRefusedLine;
	/** A PATCH of this line id throws (a timeout). */
	public volatile String patchThrownLine;
	public volatile Receipt receipt = Receipt.POSTED;
	/** Run once, at the start of the next GET of one transfer (another user changes BC meanwhile). */
	public volatile Runnable beforeNextRead;
	private int receipts;

	/** A transfer shipped to the location. */
	public synchronized Transfer add(String number, String to) {
		Transfer transfer = new Transfer();
		transfer.id = "guid-" + number;
		transfer.number = number;
		transfer.to = to;
		transfers.put(number, transfer);
		return transfer;
	}

	public synchronized Line line(String number, int lineNo) {
		for (Line line : transfers.get(number).lines) {
			if (line.lineNo == lineNo) {
				return line;
			}
		}
		throw new IllegalArgumentException("no line " + lineNo);
	}

	synchronized List<ErpTransferOrderDTO> headers(String location) {
		record("GET list");
		if (readFailure != null) {
			throw readFailure;
		}
		List<ErpTransferOrderDTO> answer = new ArrayList<>();
		for (Transfer transfer : transfers.values()) {
			if (transfer.to.equals(location) && transfer.inTransit()) {
				ErpTransferOrderDTO dto = transfer.header();
				answer.add(dto);
			}
		}
		return answer;
	}

	ErpTransferOrderDTO transfer(String location, String number) {
		Runnable before = beforeNextRead;
		if (before != null) {
			beforeNextRead = null;
			before.run();
		}
		synchronized (this) {
			record("GET " + number);
			if (readFailure != null) {
				throw readFailure;
			}
			Transfer transfer = transfers.get(number);
			if (transfer == null || !transfer.to.equals(location) || !transfer.inTransit()) {
				return null;
			}
			ErpTransferOrderDTO dto = transfer.header();
			for (Line line : transfer.lines) {
				dto.getLines().add(line.dto());
			}
			return dto;
		}
	}

	synchronized ErpOperationResult patch(String transferId, String lineId, BigDecimal quantity) {
		record("PATCH " + lineId + " " + quantity.stripTrailingZeros().toPlainString());
		if (lineId.equals(patchThrownLine)) {
			throw new IllegalStateException("I/O error on PATCH: Read timed out");
		}
		if (lineId.equals(patchRefusedLine)) {
			return ErpOperationResult.failure("La quantité à recevoir ne doit pas dépasser la quantité en transit.")
					.withFailure(ErpFailure.REFUSED);
		}
		for (Transfer transfer : transfers.values()) {
			if (!transfer.id.equals(transferId)) {
				continue;
			}
			for (Line line : transfer.lines) {
				if (line.id.equals(lineId)) {
					if (quantity.signum() < 0 || quantity.compareTo(line.inTransit()) > 0) {
						return ErpOperationResult.failure("Qty. to Receive out of range").withFailure(ErpFailure.REFUSED);
					}
					line.toReceive = quantity;
					return ErpOperationResult.success(lineId);
				}
			}
		}
		return ErpOperationResult.failure("Line not found").withFailure(ErpFailure.REFUSED);
	}

	synchronized ErpTransferReceiptResult receive(String location, String number, LocalDate postingDate) {
		record("POST " + number + " " + postingDate);
		Transfer transfer = transfers.get(number);
		switch (receipt) {
		case REFUSED:
			return ErpTransferReceiptResult
					.of(ErpOperationResult.failure(REFUSAL_TEXT, null, "{\"error\":{\"code\":\"BadRequest\"}}")
							.withFailure(ErpFailure.REFUSED));
		case NOT_REACHABLE:
			return ErpTransferReceiptResult.of(ErpOperationResult.failure("I/O error on POST: Connection refused")
					.withFailure(ErpFailure.NOT_REACHABLE));
		case NO_ANSWER_NOT_POSTED:
			return noAnswer();
		case NO_ANSWER_POSTED:
			post(transfer, false);
			return noAnswer();
		case NO_ANSWER_PARTLY_POSTED:
			post(transfer, true);
			return noAnswer();
		case THROWN_POSTED:
			post(transfer, false);
			throw new IllegalStateException("I/O error on POST: Read timed out");
		default:
			post(transfer, false);
			receipts++;
			return ErpTransferReceiptResult.received(number, postingDate, "RCPT-" + receipts, !transfer.inTransit(),
					null, null, "https://bc.test/transferOrders(" + transfer.id + ")/Microsoft.NAV.receive");
		}
	}

	private static ErpTransferReceiptResult noAnswer() {
		return ErpTransferReceiptResult
				.of(ErpOperationResult.failure("I/O error on POST: Read timed out").withFailure(ErpFailure.NO_ANSWER));
	}

	/** Each line received for its quantity to receive (only the first counted line when partly). */
	private static void post(Transfer transfer, boolean partly) {
		boolean first = true;
		for (Line line : transfer.lines) {
			if (line.toReceive.signum() > 0 && (!partly || first)) {
				line.received = line.received.add(line.toReceive);
				first = false;
			}
			line.toReceive = line.inTransit();
		}
	}

	/** The GET and PATCH calls in the order made (the POSTs too). */
	public List<String> calls() {
		synchronized (calls) {
			return new ArrayList<>(calls);
		}
	}

	private void record(String call) {
		calls.add(call);
		quick.add(ErpQuickCalls.active());
	}

	/** A transfer of BC. */
	public static final class Transfer {
		public String id;
		public String number;
		public String from = "CENTRAL";
		public String fromName = "Dépôt central";
		public String to;
		public LocalDate shipment = LocalDate.of(2026, 12, 2);
		public LocalDate receipt = LocalDate.of(2026, 12, 4);
		public final List<Line> lines = new ArrayList<>();

		/** A line shipped (and not received). */
		public Transfer line(int lineNo, String itemNo, String unit, String shipped) {
			return line(lineNo, itemNo, "", unit, shipped);
		}

		public Transfer line(int lineNo, String itemNo, String variant, String unit, String shipped) {
			Line line = new Line();
			line.id = "line-" + number + "-" + lineNo;
			line.lineNo = lineNo;
			line.itemNo = itemNo;
			line.variant = variant;
			line.unit = unit;
			line.description = "Désignation " + itemNo;
			line.quantity = new BigDecimal(shipped);
			line.shipped = new BigDecimal(shipped);
			line.toReceive = line.inTransit();
			lines.add(line);
			return this;
		}

		boolean inTransit() {
			return lines.stream().anyMatch(line -> line.inTransit().signum() > 0);
		}

		ErpTransferOrderDTO header() {
			ErpTransferOrderDTO dto = new ErpTransferOrderDTO();
			dto.setId(id);
			dto.setNumber(number);
			dto.setTransferFromCode(from);
			dto.setTransferFromName(fromName);
			dto.setTransferToCode(to);
			dto.setShipmentDate(shipment);
			dto.setReceiptDate(receipt);
			return dto;
		}
	}

	/** A line of a BC transfer. */
	public static final class Line {
		public String id;
		public int lineNo;
		public String itemNo;
		public String variant = "";
		public String unit;
		public String description;
		public BigDecimal quantity;
		public BigDecimal shipped;
		public BigDecimal received = BigDecimal.ZERO;
		public BigDecimal toReceive;

		public BigDecimal inTransit() {
			return shipped.subtract(received);
		}

		/** More shipped on this line (BC: a second shipment). */
		public void ship(String more) {
			quantity = quantity.add(new BigDecimal(more));
			shipped = shipped.add(new BigDecimal(more));
			toReceive = inTransit();
		}

		ErpTransferOrderLineDTO dto() {
			ErpTransferOrderLineDTO dto = new ErpTransferOrderLineDTO();
			dto.setId(id);
			dto.setLineNo(lineNo);
			dto.setItemNo(itemNo);
			dto.setVariantCode(variant);
			dto.setDescription(description);
			dto.setUnitOfMeasureCode(unit);
			dto.setQuantity(quantity);
			dto.setQuantityShipped(shipped);
			dto.setQuantityReceived(received);
			dto.setQtyInTransit(inTransit());
			dto.setQtyToReceive(toReceive);
			return dto;
		}
	}
}
