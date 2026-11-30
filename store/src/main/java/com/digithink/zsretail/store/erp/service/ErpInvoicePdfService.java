package com.digithink.zsretail.store.erp.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.erp.service.ErpSynchronizationManager;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.erp.api.ErpAbilities;
import com.digithink.zsretail.erp.api.ErpAbility;
import com.digithink.zsretail.erp.api.ErpQuickCalls;
import com.digithink.zsretail.erp.api.dto.ErpFailure;
import com.digithink.zsretail.erp.api.dto.ErpInvoiceResult;

/**
 * 3.6.0, ParaFendri step 3 part 2: the ERP's invoice of a ticket as a PDF (GET /sales-header/{id}/erp-invoice-pdf).
 * The right read:prepare-invoice (403); a connector making the tickets' invoices (WHOLE_TICKET_EXPORT), else 409
 * NOT_SUPPORTED; a ticket with an ERP invoice number and no local invoice, else 404. The file of
 * <app.upload.dir>/erp-invoices; missing, asked again from the ERP with the short timeouts (requestInvoice: the ERP
 * answers the invoice it made, never a second one), written, then answered. The ERP not reachable or silent: 503 "the
 * invoice exists, its PDF is not available now"; the ERP refusing, or answering another number or no PDF: 502. Nothing
 * on the ticket is changed. No lock: the file is written through a .part file beside it.
 */
@Service
public class ErpInvoicePdfService {

	private static final Logger LOGGER = LoggerFactory.getLogger(ErpInvoicePdfService.class);

	private final SalesHeaderRepository salesHeaderRepository;
	private final ErpSynchronizationManager synchronizationManager;
	private final ErpInvoicePdfFiles files;
	private final CurrentUserProvider currentUserProvider;
	private final Environment environment;

	public ErpInvoicePdfService(SalesHeaderRepository salesHeaderRepository,
			ErpSynchronizationManager synchronizationManager, ErpInvoicePdfFiles files,
			CurrentUserProvider currentUserProvider, Environment environment) {
		this.salesHeaderRepository = salesHeaderRepository;
		this.synchronizationManager = synchronizationManager;
		this.files = files;
		this.currentUserProvider = currentUserProvider;
		this.environment = environment;
	}

	/** The answer: the PDF and its file name, or the HTTP status, a code and a message. */
	public static final class Answer {
		private final HttpStatus status;
		private final String code;
		private final String message;
		private final byte[] pdf;
		private final String fileName;

		Answer(HttpStatus status, String code, String message, byte[] pdf, String fileName) {
			this.status = status;
			this.code = code;
			this.message = message;
			this.pdf = pdf;
			this.fileName = fileName;
		}

		static Answer pdf(byte[] pdf, String invoiceNo) {
			return new Answer(HttpStatus.OK, "OK", null, pdf, invoiceNo + ".pdf");
		}

		static Answer error(HttpStatus status, String code, String message) {
			return new Answer(status, code, message, null, null);
		}

		public HttpStatus getStatus() {
			return status;
		}

		public String getCode() {
			return code;
		}

		public String getMessage() {
			return message;
		}

		public byte[] getPdf() {
			return pdf;
		}

		public String getFileName() {
			return fileName;
		}
	}

	public Answer pdfOf(Long ticketId) {
		if (currentUserProvider == null || !currentUserProvider.currentUserHasPermission(InvoiceNowService.PERMISSION)) {
			return Answer.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "The right " + InvoiceNowService.PERMISSION
					+ " is required");
		}
		if (!ErpAbilities.has(environment, ErpAbility.WHOLE_TICKET_EXPORT)) {
			return Answer.error(HttpStatus.CONFLICT, "NOT_SUPPORTED",
					"The ERP connector in effect does not make the tickets' invoices");
		}
		SalesHeader ticket = ticketId == null ? null : salesHeaderRepository.findById(ticketId).orElse(null);
		if (ticket == null) {
			return Answer.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Ticket not found: " + ticketId);
		}
		String invoiceNo = trimmed(ticket.getInvoiceNumber());
		if (invoiceNo == null || ticket.getInvoice() != null) {
			return Answer.error(HttpStatus.NOT_FOUND, "NO_ERP_INVOICE",
					"Ticket " + ticket.getSalesNumber() + " has no invoice from the ERP");
		}
		Path path = files.pathOf(invoiceNo);
		try {
			if (Files.isRegularFile(path) && Files.size(path) > 0) {
				return Answer.pdf(Files.readAllBytes(path), invoiceNo);
			}
		} catch (IOException e) {
			LOGGER.warn("Ticket {}: the PDF of invoice {} could not be read ({}): asked again from the ERP",
					ticket.getSalesNumber(), invoiceNo, e.getMessage());
		}
		return fetchAgain(ticket, invoiceNo);
	}

	/** The file missing: the ERP's invoice asked again (the short timeouts), its PDF written, then answered. */
	private Answer fetchAgain(SalesHeader ticket, String invoiceNo) {
		String erpNo = trimmed(ticket.getErpNo());
		if (erpNo == null) {
			return Answer.error(HttpStatus.BAD_GATEWAY, "NO_ERP_ORDER", "Invoice " + invoiceNo
					+ " exists but ticket " + ticket.getSalesNumber() + " has no ERP order number to ask its PDF");
		}
		ErpInvoiceResult result;
		try {
			result = ErpQuickCalls.run(() -> synchronizationManager.requestInvoice(erpNo,
					trimmed(ticket.getFiscalRegistration()), trimmed(ticket.getInvoiceCustomerName())));
		} catch (RuntimeException e) {
			return Answer.error(HttpStatus.BAD_GATEWAY, "REFUSED", "Invoice " + invoiceNo
					+ ": its PDF could not be asked from the ERP (" + e.getMessage() + ")");
		}
		if (!result.isSuccess()) {
			if (result.getFailure() == ErpFailure.NOT_REACHABLE || result.getFailure() == ErpFailure.NO_ANSWER) {
				return Answer.error(HttpStatus.SERVICE_UNAVAILABLE, "ERP_NOT_REACHABLE", "Invoice " + invoiceNo
						+ " exists but its PDF is not available now (the ERP did not answer): try again later");
			}
			return Answer.error(HttpStatus.BAD_GATEWAY, "REFUSED", "Invoice " + invoiceNo
					+ ": the ERP refused to give its PDF: " + result.getMessage());
		}
		String answered = trimmed(result.getInvoiceNo());
		if (answered == null || !answered.equals(invoiceNo)) {
			LOGGER.error("Ticket {}: the ERP answered invoice {} for {} ({}): PDF not kept", ticket.getSalesNumber(),
					answered, invoiceNo, erpNo);
			return Answer.error(HttpStatus.BAD_GATEWAY, "OTHER_INVOICE", "The ERP answered invoice " + answered
					+ " for this ticket, not " + invoiceNo + ": check it in the ERP");
		}
		if (result.getPdf() == null || result.getPdf().length == 0) {
			return Answer.error(HttpStatus.BAD_GATEWAY, "NO_PDF", "The ERP gave invoice " + invoiceNo + " without its PDF");
		}
		try {
			Path written = files.write(invoiceNo, result.getPdf());
			LOGGER.info("Ticket {}: the PDF of invoice {} fetched again from the ERP, written to {}",
					ticket.getSalesNumber(), invoiceNo, written);
		} catch (IOException | RuntimeException e) {
			// Answered all the same: the PDF is here, only its copy failed
			LOGGER.error("Ticket {}: the PDF of invoice {} fetched again could not be written ({})",
					ticket.getSalesNumber(), invoiceNo, e.getMessage(), e);
		}
		return Answer.pdf(result.getPdf(), invoiceNo);
	}

	private static String trimmed(String value) {
		return value == null || value.trim().isEmpty() ? null : value.trim();
	}
}
