package com.digithink.zsretail.connector.zen.sync;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Conditional;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;

import com.digithink.zsretail.connector.zen.ZenConnectorDescriptor;
import com.digithink.zsretail.connector.zen.client.ZenReadException;
import com.digithink.zsretail.connector.zen.client.ZenRestClient;
import com.digithink.zsretail.connector.zen.config.ZenProperties;
import com.digithink.zsretail.connector.zen.config.ZenStoreCondition;
import com.digithink.zsretail.connector.zen.dto.ZenClosing;
import com.digithink.zsretail.connector.zen.dto.ZenClosingRow;
import com.digithink.zsretail.connector.zen.dto.ZenInvoiceAnswerRow;
import com.digithink.zsretail.connector.zen.dto.ZenSalesOrder;
import com.digithink.zsretail.connector.zen.dto.ZenSalesOrderRow;
import com.digithink.zsretail.connector.zen.dto.ZenSalesReturnOrder;
import com.digithink.zsretail.connector.zen.mapper.ZenMapper;
import com.digithink.zsretail.erp.api.ConditionalOnErpConnector;
import com.digithink.zsretail.erp.api.ErpStoreLocation;
import com.digithink.zsretail.erp.api.dto.ErpFailure;
import com.digithink.zsretail.erp.api.dto.ErpInvoiceResult;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.erp.api.dto.ErpReturnDTO;
import com.digithink.zsretail.erp.api.dto.ErpSessionDTO;
import com.digithink.zsretail.erp.api.dto.ErpTicketDTO;

import lombok.extern.log4j.Log4j2;

/**
 * 3.7.0, ZEN own stores (steps Z4 and Z5): a ZEN own store's tickets and their invoices in Business Central, as a
 * ParaFendri store's (copied from ParafendriConnector, adapted). A ticket is one POST salesOrders, header and lines,
 * looked up first by its ticketNo so never posted twice ({@link #pushTicket}); its invoice one POST shipAndInvoice,
 * looked up first in salesInvoices by its order number (Business Central does not keep the shipAndInvoice request),
 * the invoice fields set on the order first when it lacks them ({@link #requestInvoice}). Steps Z6 and Z7: a return is
 * one POST salesReturnOrders ({@link #pushReturn}), a session's closing one POST posClosings with its payments
 * ({@link #pushClosing}), each looked up first. Exists only on a ZEN own store ({@link ZenStoreCondition}).
 */
@Component
@ConditionalOnErpConnector(ZenConnectorDescriptor.NAME)
@Conditional(ZenStoreCondition.class)
@Log4j2
public class ZenStoreSales {

	/** Said once per export run when Business Central does not let the lookup filter on ticketNo. */
	public static final String NO_DOUBLE_GUARD = "no-double guard unavailable: ticketNo is not filterable in BC — ask the"
			+ " BC contact to make ticketNo a stored, filterable field";

	private final ZenRestClient client;
	private final ErpStoreLocation storeLocation;
	private final ZenMapper mapper;
	/** { location, customerNo } once read (customerNo(location)). */
	private volatile String[] customerOfLocation;

	@Autowired
	public ZenStoreSales(ZenRestClient client, ErpStoreLocation storeLocation, ZenProperties properties) {
		this(client, storeLocation, new ZenMapper(properties.getDefaultVat()));
	}

	/** With a given mapper: used by the tests. */
	public ZenStoreSales(ZenRestClient client, ErpStoreLocation storeLocation, ZenMapper mapper) {
		this.client = client;
		this.storeLocation = storeLocation;
		this.mapper = mapper;
	}

	/**
	 * One ticket posted whole as a sales order, as ParaFendri's: never twice (salesOrders?$filter=ticketNo eq 'X' first:
	 * found, its number answers and core compares the amounts, ErpAmountConflict; the filter refused, posted anyway, the
	 * run warned once); the store's customer is its location's customerNo (locations); the body {@link
	 * ZenMapper#salesOrder}. A failure says why (not reached, no answer after the POST, refused) for the "invoice now"
	 * click.
	 */
	public ErpOperationResult pushTicket(ErpTicketDTO ticket) {
		String address = client.salesOrdersAddress();
		String ticketNo = ticket == null || ticket.getTicketNumber() == null ? "" : ticket.getTicketNumber().trim();
		String location = location();
		if (ticketNo.isEmpty() || location.isEmpty()) {
			return ErpOperationResult.failure("zen: the ticket was not sent: "
					+ (ticketNo.isEmpty() ? "it has no number" : "DEFAULT_LOCATION is not configured"), ticket, null,
					address);
		}
		if (Boolean.TRUE.equals(ticket.getPosInvoice()) && ticket.getFiscalRegistration() != null
				&& ticket.getFiscalRegistration().trim().length() > ErpTicketDTO.INVOICE_FISCAL_REGISTRATION_MAX) {
			return ErpOperationResult.failure("zen: the ticket " + ticketNo + " was not sent: its fiscal registration "
					+ ticket.getFiscalRegistration().trim() + " has " + ticket.getFiscalRegistration().trim().length()
					+ " characters, the ERP takes " + ErpTicketDTO.INVOICE_FISCAL_REGISTRATION_MAX, ticket, null, address)
					.withFailure(ErpFailure.REFUSED);
		}
		ZenSalesOrder order = null;
		List<String> warnings = new ArrayList<>();
		try {
			ZenSalesOrderRow known = null;
			try {
				known = client.readSalesOrdersOfTicket(ticketNo).stream().filter(row -> notBlank(row.getNumber()))
						.findFirst().orElse(null);
			} catch (ZenReadException e) {
				if (!ZenStoreReads.notFilterable(e)) {
					throw e;
				}
				warnings.add(NO_DOUBLE_GUARD);
			}
			if (known != null) {
				ErpOperationResult result = ErpOperationResult.success(known.getNumber().trim(), ticket, known, address);
				result.setMessage("zen: ticket " + ticketNo + " is already in Business Central as sales order "
						+ known.getNumber().trim() + " (orderStatus " + known.getOrderStatus() + amounts(known, ticket)
						+ "): not posted again");
				return result.alreadyInErp(known.getAmountIncludingVAT(), null);
			}
			String customerNo = customerNo(location);
			if (customerNo == null) {
				return warned(ErpOperationResult.failure("zen: the ticket " + ticketNo + " was not sent: location "
						+ location + " has no customerNo in locations", ticket, null, address), warnings);
			}
			order = mapper.salesOrder(ticket, customerNo, location, warnings);
			ZenSalesOrderRow created = client.postSalesOrder(order);
			if (created == null || !notBlank(created.getNumber())) {
				return warned(ErpOperationResult.failure("zen: Business Central answered the ticket " + ticketNo
						+ " without a sales order number", order, created, address), warnings);
			}
			ErpOperationResult result = ErpOperationResult.success(created.getNumber().trim(), order, created, address);
			result.setMessage("zen: ticket " + ticketNo + " posted as sales order " + created.getNumber().trim()
					+ " (orderStatus " + created.getOrderStatus() + amounts(created, ticket) + ")");
			return warned(result, warnings);
		} catch (ZenReadException e) {
			return warned(ErpOperationResult.failure(e.getMessage(), order != null ? order : ticket, null, address)
					.withFailure(e.getFailure()), warnings);
		}
	}

	/** Business Central's total TTC next to ours: ", BC amountIncludingVAT 22.5, our total TTC 22.500". */
	static String amounts(ZenSalesOrderRow row, ErpTicketDTO ticket) {
		return ", BC amountIncludingVAT " + (row.getAmountIncludingVAT() == null ? "-"
				: row.getAmountIncludingVAT().toPlainString()) + ", our total TTC "
				+ (ticket.getTotalAmount() == null ? "-" : ticket.getTotalAmount().toPlainString());
	}

	/**
	 * The invoice of a ticket already in Business Central (externalReference: its sales order number), as ParaFendri's
	 * but for the lookup: Business Central does not keep the shipAndInvoice request, so the invoice is looked up in
	 * salesInvoices?$filter=orderNo eq 'X': found, it answers with its PDF, nothing posted. Else the order's invoice
	 * fields set first when it lacks them ({@link #ensureOrderInvoiceFields}), then one POST shipAndInvoice { orderNo }.
	 * No answer in time after that POST: looked up once more in salesInvoices (found: invoiced; else the failure, and the
	 * next run looks it up before asking again). A posted invoice whose PDF failed (201, pdfError) is a success without
	 * its PDF, said in the message. A failed lookup posts nothing.
	 */
	public ErpInvoiceResult requestInvoice(String externalReference, String fiscalRegistration,
			String invoiceCustomerName) {
		String address = client.shipAndInvoiceAddress();
		String orderNo = externalReference == null ? "" : externalReference.trim();
		if (orderNo.isEmpty()) {
			return ErpInvoiceResult.of(ErpOperationResult.failure(
					"zen: no invoice asked: the ticket has no sales order number", null, null, address));
		}
		Map<String, String> request = ZenRestClient.shipAndInvoiceRequest(orderNo);
		try {
			ZenInvoiceAnswerRow known = invoiceOf(orderNo);
			if (known != null) {
				return invoiced(known, request, client.salesInvoicesUri(orderNo).toString(), "zen: sales order " + orderNo
						+ " is already invoiced in Business Central as " + known.invoiceNumber() + ": not asked again");
			}
			InvoiceFields fields = ensureOrderInvoiceFields(orderNo, fiscalRegistration, invoiceCustomerName);
			if (fields.refusal != null) {
				return ErpInvoiceResult.of(ErpOperationResult.failure(fields.refusal, request, null, address)
						.withFailure(ErpFailure.REFUSED));
			}
			ZenInvoiceAnswerRow made;
			try {
				made = client.postShipAndInvoice(orderNo);
			} catch (ZenReadException e) {
				ZenInvoiceAnswerRow found = e.getFailure() == ErpFailure.NO_ANSWER ? invoiceAfterNoAnswer(orderNo) : null;
				if (found == null) {
					throw e;
				}
				return invoiced(found, request, client.salesInvoicesUri(orderNo).toString(), "zen: sales order "
						+ orderNo + " invoiced as " + found.invoiceNumber() + " (shipAndInvoice gave no answer in time;"
						+ " the invoice found in " + ZenRestClient.SALES_INVOICES + ")");
			}
			if (made == null || made.invoiceNumber() == null) {
				return ErpInvoiceResult.of(ErpOperationResult.failure("zen: Business Central answered the invoice of"
						+ " sales order " + orderNo + " without an invoice number", request,
						made == null ? null : withoutPdf(made), address));
			}
			return invoiced(made, request, address, "zen: sales order " + orderNo + " shipped and invoiced as "
					+ made.invoiceNumber() + (fields.modified
							? " (its invoice name and matricule set on the order first: " + fields.modifiedTo + ")"
							: ""));
		} catch (ZenReadException e) {
			return ErpInvoiceResult.of(ErpOperationResult.failure(e.getMessage(), request, null, address)
					.withFailure(e.getFailure()));
		}
	}

	/** The first posted invoice of the order with a number (salesInvoices), or null. */
	private ZenInvoiceAnswerRow invoiceOf(String orderNo) {
		return client.readSalesInvoicesOfOrder(orderNo).stream().filter(row -> row.invoiceNumber() != null).findFirst()
				.orElse(null);
	}

	/** The lookup after a POST without an answer: a failed lookup is no answer either (null, the POST's failure kept). */
	private ZenInvoiceAnswerRow invoiceAfterNoAnswer(String orderNo) {
		try {
			return invoiceOf(orderNo);
		} catch (ZenReadException e) {
			log.warn("ERP connector zen: sales order {}: shipAndInvoice gave no answer and the lookup in {} failed: {}",
					orderNo, ZenRestClient.SALES_INVOICES, e.getMessage());
			return null;
		}
	}

	/** What became of the order's invoice fields before shipAndInvoice. */
	static final class InvoiceFields {
		/** Why the invoice is refused (no shipAndInvoice); null: go on. */
		String refusal;
		/** True when the order was changed here first. */
		boolean modified;
		String modifiedTo;
	}

	/**
	 * As ParaFendri's: the order read by its number (salesOrders?$filter=number eq 'X'); carrying the fiscal registration
	 * (vatRegistrationNo) and, when one is asked, the name (billToName), compared trimmed, case ignored: go on. Else they
	 * are set (PATCH salesOrders(id), If-Match its etag) and the order read again to confirm: kept, go on; not kept,
	 * refused. Nothing asked: go on, nothing read. The order not found: refused.
	 */
	InvoiceFields ensureOrderInvoiceFields(String orderNo, String fiscalRegistration, String invoiceCustomerName) {
		InvoiceFields fields = new InvoiceFields();
		if (!notBlank(fiscalRegistration) && !notBlank(invoiceCustomerName)) {
			return fields;
		}
		ZenSalesOrderRow order = readOrder(orderNo);
		if (order == null) {
			fields.refusal = "zen: sales order " + orderNo + " was not found in Business Central (already invoiced"
					+ " there, or deleted): its invoice cannot be asked or read through the API";
			return fields;
		}
		if (carries(order, fiscalRegistration, invoiceCustomerName)) {
			return fields;
		}
		if (!notBlank(order.getId())) {
			fields.refusal = "zen: not invoiced: sales order " + orderNo + " has no id in Business Central's answer"
					+ " (its invoice name and matricule cannot be set)";
			return fields;
		}
		String before = invoiceFieldsOf(order);
		client.patchSalesOrderInvoiceFields(order.getId(), order.getEtag(), trimmedOrNull(invoiceCustomerName),
				trimmedOrNull(fiscalRegistration));
		ZenSalesOrderRow after = readOrder(orderNo);
		if (after == null || !carries(after, fiscalRegistration, invoiceCustomerName)) {
			fields.refusal = "zen: not invoiced: Business Central did not keep the invoice name and matricule on"
					+ " sales order " + orderNo + " (now " + (after == null ? "not found" : invoiceFieldsOf(after)) + ")";
			return fields;
		}
		fields.modified = true;
		fields.modifiedTo = invoiceFieldsOf(after) + ", before " + before;
		log.info("ERP connector zen: sales order {}: invoice name and matricule set ({})", orderNo, fields.modifiedTo);
		return fields;
	}

	private ZenSalesOrderRow readOrder(String orderNo) {
		return client.readSalesOrdersByNumber(orderNo).stream().filter(row -> notBlank(row.getNumber())).findFirst()
				.orElse(null);
	}

	private static boolean carries(ZenSalesOrderRow order, String fiscalRegistration, String invoiceCustomerName) {
		return (!notBlank(fiscalRegistration) || same(order.getVatRegistrationNo(), fiscalRegistration))
				&& (!notBlank(invoiceCustomerName) || same(order.getBillToName(), invoiceCustomerName));
	}

	private static String invoiceFieldsOf(ZenSalesOrderRow order) {
		return "matricule " + (notBlank(order.getVatRegistrationNo()) ? order.getVatRegistrationNo().trim() : "none")
				+ ", name " + (notBlank(order.getBillToName()) ? order.getBillToName().trim() : "none");
	}

	/**
	 * A row with its invoice number as a success, the PDF decoded; none (Business Central's pdfError, or no PDF), or not
	 * readable: the invoice is done, its PDF missing, said in the message (the store asks it again later).
	 */
	static ErpInvoiceResult invoiced(ZenInvoiceAnswerRow row, Object request, String address, String message) {
		byte[] pdf = null;
		String unreadable = null;
		if (notBlank(row.getInvoicePdfBase64())) {
			try {
				pdf = Base64.getMimeDecoder().decode(row.getInvoicePdfBase64().trim());
			} catch (IllegalArgumentException e) {
				unreadable = e.getMessage();
			}
		}
		ErpInvoiceResult result = ErpInvoiceResult.invoiced(row.invoiceNumber(), pdf, request, withoutPdf(row), address);
		String missing = pdf != null && pdf.length > 0 ? ""
				: unreadable != null ? "; its PDF could not be read (" + unreadable + ")"
						: notBlank(row.getPdfError())
								? "; invoice done but its PDF is missing: Business Central could not make it ("
										+ row.getPdfError().trim() + ")"
								: "; no PDF in the answer";
		result.setMessage(message + missing);
		return result;
	}

	/** The row for the communications log, the PDF's base64 replaced by its length. */
	static Map<String, Object> withoutPdf(ZenInvoiceAnswerRow row) {
		Map<String, Object> logged = new LinkedHashMap<>();
		logged.put("orderNo", row.getOrderNo());
		logged.put("invoiceNo", row.invoiceNumber());
		logged.put("lastModifiedDateTime", row.getLastModifiedDateTime());
		logged.put("invoicePdfBase64", notBlank(row.getInvoicePdfBase64())
				? row.getInvoicePdfBase64().trim().length() + " characters, not logged"
				: null);
		logged.put("pdfError", notBlank(row.getPdfError()) ? row.getPdfError().trim() : null);
		return logged;
	}

	// ─── 3.7.0, step Z6: a return, as a sales return order ─

	/** Business Central's status of a return (or ticket) number received a second time. */
	static final String DOUBLE = "Double";

	/** The length of ticketNo in Business Central (Code 30). */
	static final int TICKET_NO_MAX = 30;

	/** Said once per export run when Business Central does not let the lookup filter on ticketNo. */
	public static final String NO_RETURN_DOUBLE_GUARD = "no-double guard unavailable for returns: ticketNo is not"
			+ " filterable on salesReturnOrders in BC — ask the BC contact to make ticketNo a stored, filterable field";

	/**
	 * One return and its lines posted in one call as a sales return order, as ParaFendri's (ParafendriConnector
	 * .pushReturn). Its ticketNo in Business Central is the store's code, "-" and the return number ({@link
	 * #returnTicketNo}); longer than 30, nothing is sent. Never twice: looked up first by that ticketNo
	 * (salesReturnOrders?$filter=ticketNo eq 'X'); found, its first number answers (a row not in Double first, never a
	 * row of another location), core compares the amounts (ErpAmountConflict), nothing is posted. Business Central
	 * refusing the filter: posted anyway, the run warned ({@link #NO_RETURN_DOUBLE_GUARD}); any other failure of the
	 * lookup: not posted. A return answered Double is a success with that number (never posted again) with a warning
	 * ({@link #doubleWarning}). The body: {@link ZenMapper#salesReturnOrder}.
	 */
	public ErpOperationResult pushReturn(ErpReturnDTO returnDTO) {
		String address = client.salesReturnOrdersAddress();
		String returnNo = returnDTO == null || returnDTO.getReturnNumber() == null ? ""
				: returnDTO.getReturnNumber().trim();
		String location = location();
		if (returnNo.isEmpty() || location.isEmpty()) {
			return ErpOperationResult.failure("zen: the return was not sent: "
					+ (returnNo.isEmpty() ? "it has no number" : "DEFAULT_LOCATION is not configured"), returnDTO, null,
					address);
		}
		String ticketNo = returnTicketNo(location, returnNo);
		if (ticketNo.length() > TICKET_NO_MAX) {
			return ErpOperationResult.failure("zen: the return " + returnNo + " was not sent: its ticketNo " + ticketNo
					+ " has " + ticketNo.length() + " characters, Business Central takes " + TICKET_NO_MAX, returnDTO,
					null, address);
		}
		ZenSalesReturnOrder order = null;
		List<String> warnings = new ArrayList<>();
		try {
			ZenSalesOrderRow known = null;
			try {
				known = firstReturnOrder(client.readSalesReturnOrdersOfTicket(ticketNo), location);
			} catch (ZenReadException e) {
				if (!ZenStoreReads.notFilterable(e)) {
					throw e;
				}
				warnings.add(NO_RETURN_DOUBLE_GUARD);
			}
			if (known != null) {
				ErpOperationResult result = ErpOperationResult.success(known.getNumber().trim(), returnDTO, known,
						address);
				result.setMessage("zen: return " + ticketNo + " is already in Business Central as sales return order "
						+ known.getNumber().trim() + " (orderStatus " + known.getOrderStatus()
						+ returnAmounts(known, returnDTO) + "): not posted again");
				return warned(result.alreadyInErp(known.getAmountIncludingVAT(), null), warnings);
			}
			String customerNo = customerNo(location);
			if (customerNo == null) {
				return warned(ErpOperationResult.failure("zen: the return " + ticketNo + " was not sent: location "
						+ location + " has no customerNo in locations", returnDTO, null, address), warnings);
			}
			order = mapper.salesReturnOrder(returnDTO, ticketNo, customerNo, location, warnings);
			ZenSalesOrderRow created = client.postSalesReturnOrder(order);
			if (created == null || !notBlank(created.getNumber())) {
				return warned(ErpOperationResult.failure("zen: Business Central answered the return " + ticketNo
						+ " without a sales return order number", order, created, address), warnings);
			}
			String number = created.getNumber().trim();
			ErpOperationResult result = ErpOperationResult.success(number, order, created, address);
			result.setMessage("zen: return " + ticketNo + " posted as sales return order " + number + " (orderStatus "
					+ created.getOrderStatus() + returnAmounts(created, returnDTO) + ")");
			if (isDouble(created)) {
				warnings.add(doubleWarning(ticketNo, number));
			}
			return warned(result, warnings);
		} catch (ZenReadException e) {
			return warned(ErpOperationResult.failure(e.getMessage(), order != null ? order : returnDTO, null, address)
					.withFailure(e.getFailure()), warnings);
		}
	}

	/** The ticketNo of a return in Business Central: the store's code (DEFAULT_LOCATION), "-", the return number. */
	public static String returnTicketNo(String location, String returnNumber) {
		return location.trim() + "-" + returnNumber.trim();
	}

	/** The warning of a return Business Central created in status Double. */
	public static String doubleWarning(String returnNo, String number) {
		return "return " + returnNo + " answered Double by Business Central (sales return order " + number
				+ ", not received in stock): kept as synchronized with that number, never posted again — check it in BC";
	}

	private static boolean isDouble(ZenSalesOrderRow row) {
		return row.getOrderStatus() != null && DOUBLE.equalsIgnoreCase(row.getOrderStatus().trim());
	}

	/**
	 * Of the rows found for a return number, those of this store (a row of another location is never this store's
	 * return), the first with a number not in Double, else the first numbered.
	 */
	static ZenSalesOrderRow firstReturnOrder(List<ZenSalesOrderRow> rows, String location) {
		List<ZenSalesOrderRow> numbered = rows.stream().filter(row -> notBlank(row.getNumber()))
				.filter(row -> !notBlank(row.getLocationCode()) || row.getLocationCode().trim().equalsIgnoreCase(location))
				.collect(Collectors.toList());
		return numbered.stream().filter(row -> !isDouble(row)).findFirst()
				.orElse(numbered.isEmpty() ? null : numbered.get(0));
	}

	/** Business Central's total TTC of the return next to ours (the amount refunded). */
	static String returnAmounts(ZenSalesOrderRow row, ErpReturnDTO returnDTO) {
		return ", BC amountIncludingVAT " + (row.getAmountIncludingVAT() == null ? "-"
				: row.getAmountIncludingVAT().toPlainString()) + ", our total TTC "
				+ (returnDTO.getTotalReturnAmount() == null ? "-" : returnDTO.getTotalReturnAmount().toPlainString());
	}

	// ─── 3.7.0, step Z7: a session's closing and its payments ─

	/** Said once per export run when Business Central does not let the lookup filter on the closing. */
	public static final String NO_CLOSING_DOUBLE_GUARD = "no-double guard unavailable for closings: locationCode or"
			+ " fenceNo is not filterable on posClosings in BC — the closing is posted, BC refuses a second one";

	/**
	 * A cash session and its payments posted in one call (posClosings with its list payments, all or nothing), as
	 * ParaFendri's (ParafendriConnector.pushClosing). Never twice: looked up first by the store and the session number
	 * (posClosings?$filter=locationCode eq 'L' and fenceNo eq 'F'); found, a success, core compares its receipts and
	 * their count with the payments sent, nothing posted. Business Central refusing a second closing ("déjà été reçue",
	 * HTTP 400, e.g. after a timeout whose closing went in) is a success too: the call is all or nothing, so its payments
	 * went in with it. The reference kept is the session number. Every payment's customer: the store's (customerNo of
	 * its row of locations), as the tickets'. A refusal (an unknown payment class, an amount of 0...) answers Business
	 * Central's own error text, nothing kept.
	 */
	public ErpOperationResult pushClosing(ErpSessionDTO sessionDTO) {
		String address = client.posClosingsAddress();
		String fenceNo = sessionDTO == null || sessionDTO.getSessionNumber() == null ? ""
				: sessionDTO.getSessionNumber().trim();
		String location = location();
		if (fenceNo.isEmpty() || location.isEmpty()) {
			return ErpOperationResult.failure("zen: the closing was not sent: "
					+ (fenceNo.isEmpty() ? "the session has no number" : "DEFAULT_LOCATION is not configured"),
					sessionDTO, null, address);
		}
		ZenClosing closing = null;
		List<String> warnings = new ArrayList<>();
		try {
			ZenClosingRow known = null;
			try {
				known = client.readClosings(location, fenceNo).stream().findFirst().orElse(null);
			} catch (ZenReadException e) {
				if (!ZenStoreReads.notFilterable(e)) {
					throw e;
				}
				warnings.add(NO_CLOSING_DOUBLE_GUARD);
			}
			if (known != null) {
				ErpOperationResult result = ErpOperationResult.success(fenceNo, sessionDTO, known, address);
				result.setMessage("zen: closing " + fenceNo + " of " + location + " is already in Business Central ("
						+ closingState(known) + "): not posted again");
				return warned(result.alreadyInErp(known.getReceiptsAmount(), known.getReceiptCount()), warnings);
			}
			String customerNo = customerNo(location);
			if (customerNo == null) {
				return warned(ErpOperationResult.failure("zen: the closing " + fenceNo + " was not sent: location "
						+ location + " has no customerNo in locations", sessionDTO, null, address), warnings);
			}
			closing = mapper.closing(sessionDTO, customerNo, location);
			ZenClosingRow created;
			try {
				created = client.postClosing(closing);
			} catch (ZenReadException e) {
				if (!alreadyReceived(e)) {
					throw e;
				}
				ErpOperationResult result = ErpOperationResult.success(fenceNo, closing, errorBody(e), address);
				result.setMessage("zen: closing " + fenceNo + " of " + location + " already received by Business Central"
						+ " (HTTP 400 \"déjà reçue\"): kept as sent, with its payments");
				return warned(result, warnings);
			}
			ErpOperationResult result = ErpOperationResult.success(fenceNo, closing, created, address);
			result.setMessage("zen: closing " + fenceNo + " of " + location + " posted with " + closing.getPayments().size()
					+ " payments (" + closingState(created) + ")");
			return warned(result, warnings);
		} catch (ZenReadException e) {
			return warned(ErpOperationResult.failure(e.getMessage(), closing != null ? closing : sessionDTO,
					errorBody(e), address).withFailure(e.getFailure()), warnings);
		}
	}

	/** Business Central's answer to a closing already received: HTTP 400 "… a déjà été reçue". */
	static boolean alreadyReceived(ZenReadException e) {
		if (!Integer.valueOf(400).equals(e.getStatus())) {
			return false;
		}
		String text = String.valueOf(e.getMessage()) + " " + errorBody(e);
		return text.contains("déjà été reçue") || text.contains("deja ete recue");
	}

	/** Business Central's error body of a refused call (UTF-8 when it names no charset), for the log; null without one. */
	private static String errorBody(ZenReadException e) {
		return e.getCause() instanceof HttpStatusCodeException
				? ((HttpStatusCodeException) e.getCause()).getResponseBodyAsString(java.nio.charset.StandardCharsets.UTF_8)
				: null;
	}

	/** What Business Central says of a closing: its id, justification, receipts (an empty answer: said so). */
	static String closingState(ZenClosingRow row) {
		if (row == null) {
			return "no closing row in the answer";
		}
		return "id " + row.getId() + ", justification " + row.getJustification() + ", receipts "
				+ (row.getReceiptsAmount() == null ? "-" : row.getReceiptsAmount().toPlainString()) + " in "
				+ (row.getReceiptCount() == null ? "-" : row.getReceiptCount()) + " payments, net to justify "
				+ (row.getNetClosingAmount() == null ? "-" : row.getNetClosingAmount().toPlainString());
	}

	/** DEFAULT_LOCATION, trimmed; "" when none. */
	private String location() {
		String location = storeLocation.defaultLocationCode();
		return location == null ? "" : location.trim();
	}

	/** The store's customer (customerNo of its row of locations), read once per location; null when none (not kept). */
	private String customerNo(String location) {
		String[] known = customerOfLocation;
		if (known != null && known[0].equals(location)) {
			return known[1];
		}
		String customerNo = client.readCustomerNo(location);
		if (customerNo != null) {
			customerOfLocation = new String[] { location, customerNo };
		}
		return customerNo;
	}

	private static ErpOperationResult warned(ErpOperationResult result, List<String> warnings) {
		warnings.forEach(result::addWarning);
		return result;
	}

	private static String trimmedOrNull(String value) {
		return notBlank(value) ? value.trim() : null;
	}

	private static boolean same(String a, String b) {
		return notBlank(a) && notBlank(b) && a.trim().equalsIgnoreCase(b.trim());
	}

	private static boolean notBlank(String value) {
		return value != null && !value.trim().isEmpty();
	}
}
