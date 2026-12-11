package com.digithink.zsretail.connector.zen.sync;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Conditional;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;

import com.digithink.zsretail.connector.zen.ZenConnectorDescriptor;
import com.digithink.zsretail.connector.zen.client.ZenReadException;
import com.digithink.zsretail.connector.zen.client.ZenRestClient;
import com.digithink.zsretail.connector.zen.config.ZenStoreCondition;
import com.digithink.zsretail.connector.zen.dto.ZenReceiveTransferRow;
import com.digithink.zsretail.connector.zen.dto.ZenTransferOrderRow;
import com.digithink.zsretail.connector.zen.mapper.ZenTransferMapper;
import com.digithink.zsretail.erp.api.ConditionalOnErpConnector;
import com.digithink.zsretail.erp.api.ErpStoreLocation;
import com.digithink.zsretail.erp.api.ErpStoreLocationMissingException;
import com.digithink.zsretail.erp.api.dto.PullOperationResult;
import com.digithink.zsretail.erp.api.dto.ErpFailure;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.erp.api.dto.ErpTransferOrderDTO;
import com.digithink.zsretail.erp.api.dto.ErpTransferReceiptResult;

import lombok.extern.log4j.Log4j2;

/**
 * 3.7.0, ZEN own stores (step Z9): a ZEN own store's transfer reception (ErpAbility.TRANSFER_RECEPTION), as a
 * ParaFendri store's (copied from ParafendriConnector, 3.6.0 Réception transfert, adapted): the transfers shipped to the
 * store's location (transferOrders), one with all its lines, the quantity to receive of one line (PATCH by the line's
 * own id) and the receipt (POST receiveTransfer). The store's local count and scans, its checks and its screens are the
 * store's (TransferReceptionService), unchanged. Exists only on a ZEN own store ({@link ZenStoreCondition}).
 */
@Component
@ConditionalOnErpConnector(ZenConnectorDescriptor.NAME)
@Conditional(ZenStoreCondition.class)
@Log4j2
public class ZenStoreTransfers {

	private final ZenRestClient client;
	private final ErpStoreLocation storeLocation;
	private final ZenTransferMapper transferMapper = new ZenTransferMapper();

	@Autowired
	public ZenStoreTransfers(ZenRestClient client, ErpStoreLocation storeLocation) {
		this.client = client;
		this.storeLocation = storeLocation;
	}

	/**
	 * The transfers shipped to the store's location (General Setup DEFAULT_LOCATION) and not fully received,
	 * transferOrders?$filter=transferToCode eq 'L', their headers only (no $expand). A row of another location (Business
	 * Central not filtering) is left out with a WARN line. No DEFAULT_LOCATION: refused, nothing read. A failed read
	 * throws {@link ZenReadException} naming the page.
	 */
	public List<ErpTransferOrderDTO> transfersInTransit(Consumer<PullOperationResult<?>> report) {
		String location = transferLocation();
		String address = client.transferOrdersUri(location).toString();
		report.accept(new PullOperationResult<>(null, address, null));
		List<ErpTransferOrderDTO> transfers = new ArrayList<>();
		for (ZenTransferOrderRow row : ofLocation(client.readTransferOrders(location), location)) {
			transfers.add(transferMapper.transfer(row, false));
		}
		Map<String, Object> summary = new LinkedHashMap<>();
		summary.put("location", location);
		summary.put("transfers", transfers.size());
		report.accept(new PullOperationResult<>(transfers, address, summary));
		return transfers;
	}

	/**
	 * One transfer of the store's location by its number, with its lines (transferOrders?$filter=number eq 'N' and
	 * transferToCode eq 'L'&$expand=transferOrderLines); every line Business Central gives. None listed: null (never
	 * shipped here, or fully received). Two rows of that number: refused (never a guess). Lines in several pages: every
	 * page read; one that cannot be read: refused, never in part. No DEFAULT_LOCATION or no number: refused, nothing read.
	 * Each line keeps its itemNo and variantCode apart ({@link ZenTransferMapper}).
	 */
	public ErpTransferOrderDTO transferInTransit(String transferNo, Consumer<PullOperationResult<?>> report) {
		String location = transferLocation();
		String number = transferNo == null ? "" : transferNo.trim();
		if (number.isEmpty()) {
			throw new IllegalArgumentException("zen: no transfer read: its number is missing");
		}
		String address = client.transferOrderUri(location, number).toString();
		report.accept(new PullOperationResult<>(null, address, null));
		List<ZenTransferOrderRow> rows = new ArrayList<>();
		for (ZenTransferOrderRow row : ofLocation(client.readTransferOrder(location, number), location)) {
			if (row.getNumber() != null && row.getNumber().trim().equalsIgnoreCase(number)) {
				rows.add(row);
			}
		}
		if (rows.size() > 1) {
			throw new ZenReadException(ZenRestClient.TRANSFER_ORDERS, null, "zen: reading the transfer " + number
					+ " failed: Business Central listed it " + rows.size() + " times for " + location, null);
		}
		ErpTransferOrderDTO transfer = rows.isEmpty() ? null : transferMapper.transfer(rows.get(0), true);
		Map<String, Object> summary = new LinkedHashMap<>();
		summary.put("location", location);
		summary.put("number", number);
		summary.put("found", transfer != null);
		summary.put("lines", transfer == null ? 0 : transfer.getLines().size());
		report.accept(new PullOperationResult<>(
				transfer == null ? Collections.emptyList() : Collections.singletonList(transfer), address, summary));
		return transfer;
	}

	/**
	 * The quantity the next receipt receives on one line, PATCH transferOrders(id)/transferOrderLines(lineId) {
	 * qtyToReceive } (If-Match: *), by the line's own id. Success: the line id as the external reference. A missing or
	 * negative quantity is refused before anything is sent (REFUSED); ids that are not GUIDs too. Business Central's
	 * refusal (above the quantity in transit): REFUSED with its text; no connection: NOT_REACHABLE; no answer after
	 * sending: NO_ANSWER (safe: the line is read again and set again).
	 */
	public ErpOperationResult setTransferLineQuantityToReceive(String transferId, String lineId, BigDecimal quantity) {
		String address = transferId == null || lineId == null ? client.transferOrdersAddress()
				: client.transferOrderLineAddress(transferId, lineId);
		Map<String, Object> request = ZenRestClient.quantityToReceiveRequest(quantity);
		if (quantity == null || quantity.signum() < 0) {
			return ErpOperationResult.failure("zen: no quantity to receive set on line " + lineId + " of transfer "
					+ transferId + ": the quantity " + (quantity == null ? "is missing" : quantity.toPlainString()
							+ " is below 0") + "; nothing was sent", request, null, address)
					.withFailure(ErpFailure.REFUSED);
		}
		try {
			client.patchTransferOrderLine(transferId, lineId, quantity);
			return ErpOperationResult.success(lineId.trim(), request, null, address);
		} catch (ZenReadException e) {
			return ErpOperationResult.failure(e.getMessage(), request, errorBody(e), address).withFailure(e.getFailure());
		}
	}

	/**
	 * The transfer received in Business Central, POST receiveTransfer { transferOrderNo, postingDate } (each line for
	 * its qtyToReceive, all or nothing). Success: the receipt number (the external reference) and completelyReceived. No
	 * number: refused, nothing sent. A 201 without a receipt number: NO_ANSWER (it may be received: read the transfer
	 * again). Business Central's refusal: REFUSED; no connection: NOT_REACHABLE (nothing sent); no answer after sending:
	 * NO_ANSWER. Never sent twice here.
	 */
	public ErpTransferReceiptResult receiveTransfer(String transferNo, LocalDate postingDate) {
		String address = client.receiveTransferAddress();
		String number = transferNo == null ? "" : transferNo.trim();
		Map<String, String> request = ZenRestClient.receiveTransferRequest(number, postingDate);
		if (number.isEmpty()) {
			return ErpTransferReceiptResult.of(ErpOperationResult.failure(
					"zen: no transfer received: its number is missing; nothing was sent", request, null, address)
					.withFailure(ErpFailure.REFUSED));
		}
		try {
			ZenReceiveTransferRow answer = client.postReceiveTransfer(number, postingDate);
			if (answer == null || answer.getReceiptNo() == null || answer.getReceiptNo().trim().isEmpty()) {
				return ErpTransferReceiptResult.of(ErpOperationResult.failure("zen: Business Central answered the"
						+ " receipt of transfer " + number + " without a receipt number: it may be received, the transfer"
						+ " is read again before anything else", request, answer, address)
						.withFailure(ErpFailure.NO_ANSWER));
			}
			ErpTransferReceiptResult result = ErpTransferReceiptResult.received(number, postingDate,
					answer.getReceiptNo().trim(), answer.getCompletelyReceived(), request, answer, address);
			result.setMessage("zen: transfer " + number + " received in Business Central as "
					+ answer.getReceiptNo().trim() + (Boolean.TRUE.equals(answer.getCompletelyReceived())
							? ", completely" : Boolean.FALSE.equals(answer.getCompletelyReceived())
									? ", some still in transit" : ""));
			return result;
		} catch (ZenReadException e) {
			return ErpTransferReceiptResult.of(ErpOperationResult.failure(e.getMessage(), request, errorBody(e), address)
					.withFailure(e.getFailure()));
		}
	}

	/** The store's location, trimmed; none: refused (ErpStoreLocationMissingException, a warning), nothing read or sent. */
	private String transferLocation() {
		String location = storeLocation.defaultLocationCode();
		location = location == null ? "" : location.trim();
		if (location.isEmpty()) {
			throw new ErpStoreLocationMissingException("zen: no transfer read or received: DEFAULT_LOCATION is not configured");
		}
		return location;
	}

	/** The rows whose transferToCode is this location (trimmed, case ignored); another one left out with a WARN line. */
	private static List<ZenTransferOrderRow> ofLocation(List<ZenTransferOrderRow> rows, String location) {
		List<ZenTransferOrderRow> kept = new ArrayList<>();
		for (ZenTransferOrderRow row : rows) {
			String to = row.getTransferToCode() == null ? "" : row.getTransferToCode().trim();
			if (to.equalsIgnoreCase(location)) {
				kept.add(row);
			} else {
				log.warn("ERP connector zen: transfer {} left out: shipped to '{}', not to this store ({})",
						row.getNumber(), to, location);
			}
		}
		return kept;
	}

	/** Business Central's error body of a refused call (UTF-8 when it names no charset), for the log; null without one. */
	private static String errorBody(ZenReadException e) {
		return e.getCause() instanceof HttpStatusCodeException
				? ((HttpStatusCodeException) e.getCause()).getResponseBodyAsString(java.nio.charset.StandardCharsets.UTF_8)
				: null;
	}
}
