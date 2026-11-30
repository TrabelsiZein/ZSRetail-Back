package com.digithink.zsretail.store.erp.service;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.erp.api.ErpAbilities;
import com.digithink.zsretail.erp.api.ErpAbility;
import com.digithink.zsretail.erp.api.dto.ErpTicketDTO;

/**
 * 3.6.0, ParaFendri step 3: "invoice now" (POST /sales-header/{id}/invoice-now). The right read:prepare-invoice,
 * checked here (this call only); a connector posting tickets whole and making their invoices
 * (ErpAbility.WHOLE_TICKET_EXPORT) else 409, nothing changed (EMTOP, no ERP); the fiscal registration required and the
 * name at most 50 characters, as prepare-invoice; then TicketExportService.invoiceNow. The answer: the HTTP status and
 * the body {outcome, ticketNumber, erpNo, invoiceNumber, message}; with an invoice number, pdfAvailable: its PDF is here
 * (ErpInvoicePdfFiles), so the screen opens it, else shows the invoice made without asking the PDF.
 */
@Service
public class InvoiceNowService {

	/** The right of the call (the "Préparer facture" right of the roles page). */
	public static final String PERMISSION = "read:prepare-invoice";
	/** As prepare-invoice: NAV's Bill_to_Name_2 length, kept for every connector. */
	static final int NAME_MAX = 50;

	private final TicketExportService tickets;
	private final CurrentUserProvider currentUserProvider;
	private final Environment environment;
	/** 3.6.0: the ERP invoices' PDFs (pdfAvailable); null: never said. */
	private final ErpInvoicePdfFiles pdfFiles;

	public InvoiceNowService(TicketExportService tickets, CurrentUserProvider currentUserProvider,
			Environment environment, ErpInvoicePdfFiles pdfFiles) {
		this.tickets = tickets;
		this.currentUserProvider = currentUserProvider;
		this.environment = environment;
		this.pdfFiles = pdfFiles;
	}

	/** The call's answer: its HTTP status and body. */
	public static final class Answer {
		private final HttpStatus status;
		private final Map<String, Object> body;

		Answer(HttpStatus status, Map<String, Object> body) {
			this.status = status;
			this.body = body;
		}

		public HttpStatus getStatus() {
			return status;
		}

		public Map<String, Object> getBody() {
			return body;
		}
	}

	public Answer invoiceNow(Long ticketId, String fiscalRegistration, String invoiceCustomerName) {
		if (currentUserProvider == null || !currentUserProvider.currentUserHasPermission(PERMISSION)) {
			return answer(HttpStatus.FORBIDDEN, "FORBIDDEN", "The right " + PERMISSION + " is required");
		}
		if (!ErpAbilities.has(environment, ErpAbility.WHOLE_TICKET_EXPORT)) {
			return answer(HttpStatus.CONFLICT, "NOT_SUPPORTED",
					"The ERP connector in effect does not make the tickets' invoices at once: use prepare-invoice");
		}
		if (fiscalRegistration == null || fiscalRegistration.trim().isEmpty()) {
			return answer(HttpStatus.BAD_REQUEST, "INVALID", "Fiscal Registration is mandatory");
		}
		String tooLong = fiscalRegistrationRefusal(environment, fiscalRegistration);
		if (tooLong != null) {
			return answer(HttpStatus.BAD_REQUEST, "INVALID", tooLong);
		}
		if (invoiceCustomerName != null && invoiceCustomerName.trim().length() > NAME_MAX) {
			return answer(HttpStatus.BAD_REQUEST, "INVALID", "Invoice customer name must not exceed " + NAME_MAX
					+ " characters (ERP limit). Current length: " + invoiceCustomerName.trim().length());
		}
		WholeTicketOutcome outcome = tickets.invoiceNow(ticketId, fiscalRegistration, invoiceCustomerName);
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("outcome", outcome.getKind().name());
		body.put("ticketNumber", outcome.getTicketNumber());
		body.put("erpNo", outcome.getErpNo());
		body.put("invoiceNumber", outcome.getInvoiceNumber());
		body.put("message", outcome.getMessage());
		if (outcome.getKind() == WholeTicketOutcome.Kind.ERP_CONFLICT) {
			// 3.6.0: the ERP already holds another ticket under this number: its total and ours, for the front's sentence
			body.put("erpAmount", outcome.getErpAmount());
			body.put("ourAmount", outcome.getOurAmount());
		}
		if (outcome.getInvoiceNumber() != null && pdfFiles != null) {
			body.put("pdfAvailable", pdfFiles.has(outcome.getInvoiceNumber()));
		}
		return new Answer(statusOf(outcome.getKind()), body);
	}

	/**
	 * 3.6.0: the matricule limit the connector in effect declares: a connector making the tickets' invoices
	 * (ErpAbility.WHOLE_TICKET_EXPORT, ParaFendri) takes ErpTicketDTO.INVOICE_FISCAL_REGISTRATION_MAX; another (EMTOP, no
	 * ERP) declares none. Used by invoice-now and prepare-invoice alike, so both refuse with the same message.
	 */
	public static Integer fiscalRegistrationMax(Environment environment) {
		return environment != null && ErpAbilities.has(environment, ErpAbility.WHOLE_TICKET_EXPORT)
				? ErpTicketDTO.INVOICE_FISCAL_REGISTRATION_MAX
				: null;
	}

	/** The refusal of a matricule longer than the connector's limit; null: within it, or no limit declared. */
	public static String fiscalRegistrationRefusal(Environment environment, String fiscalRegistration) {
		Integer max = fiscalRegistrationMax(environment);
		int length = fiscalRegistration == null ? 0 : fiscalRegistration.trim().length();
		if (max == null || length <= max) {
			return null;
		}
		return "Fiscal Registration must not exceed " + max + " characters (ERP limit). Current length: " + length;
	}

	/**
	 * 200 for every answer of the ERP side (invoiced, already invoiced, queued, uncertain, refused: the body says which);
	 * 409 when the ticket is being sent; 404 not found; 400 a ticket that cannot be invoiced.
	 */
	static HttpStatus statusOf(WholeTicketOutcome.Kind kind) {
		switch (kind) {
		case BUSY:
			return HttpStatus.CONFLICT;
		case NOT_FOUND:
			return HttpStatus.NOT_FOUND;
		case INVALID:
			return HttpStatus.BAD_REQUEST;
		default:
			return HttpStatus.OK;
		}
	}

	private static Answer answer(HttpStatus status, String outcome, String message) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("outcome", outcome);
		body.put("message", message);
		return new Answer(status, body);
	}
}
