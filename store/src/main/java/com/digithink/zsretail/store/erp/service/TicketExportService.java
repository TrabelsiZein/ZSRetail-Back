package com.digithink.zsretail.store.erp.service;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.erp.enumeration.ErpCommunicationStatus;
import com.digithink.zsretail.core.erp.enumeration.ErpSyncJobType;
import com.digithink.zsretail.core.erp.enumeration.ErpSyncOperation;
import com.digithink.zsretail.core.erp.service.ErpAmountConflict;
import com.digithink.zsretail.core.erp.service.ErpCommunicationService;
import com.digithink.zsretail.core.erp.service.ErpExportJob;
import com.digithink.zsretail.core.erp.service.ErpSynchronizationManager;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.enumeration.SynchronizationStatus;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.PaymentRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.erp.api.ErpAbilities;
import com.digithink.zsretail.erp.api.ErpAbility;
import com.digithink.zsretail.erp.api.ErpQuickCalls;
import com.digithink.zsretail.erp.api.dto.ErpFailure;
import com.digithink.zsretail.erp.api.dto.ErpInvoiceResult;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.erp.api.dto.ErpTicketDTO;
import com.digithink.zsretail.erp.api.dto.ErpTicketLineDTO;
import com.digithink.zsretail.erp.api.dto.ErpTicketPaymentDTO;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class TicketExportService implements ErpExportJob {

	private static final Logger LOGGER = LoggerFactory.getLogger(TicketExportService.class);

	private final ErpSynchronizationManager synchronizationManager;
	private final SalesHeaderRepository salesHeaderRepository;
	private final SalesLineRepository salesLineRepository;
	private final GeneralSetupService generalSetupService;
	/** 3.1.1: the connector in effect's abilities are read from it (ErpAbilities). */
	private final Environment environment;
	/** 3.1.1: the warnings of a run (a connector posting tickets whole), once each. */
	private final ErpCommunicationService communicationService;
	/** 3.1.1 (step 7): the ERP's invoices of the tickets, as PDF files. */
	private final ErpInvoicePdfFiles invoicePdfFiles;
	/**
	 * 3.6.0: each ticket of the whole-ticket branch in its own transaction (TransactionTemplate, REQUIRES_NEW); null in
	 * unit tests (the work done at once, on the ticket given).
	 */
	private final PlatformTransactionManager transactionManager;
	/** 3.13.1: the code of a ticket's convention (set by Spring, not final; null in unit tests: none). */
	@Autowired(required = false)
	private ConventionRepository conventionRepository;
	/** 3.13.1: the payments of a ticket posted whole (set by Spring, not final; null in unit tests: none). */
	@Autowired(required = false)
	private PaymentRepository paymentRepository;

	@Override
	public ErpSyncJobType jobType() {
		return ErpSyncJobType.EXPORT_TICKETS;
	}

	@Override
	public long waiting() {
		return salesHeaderRepository.countWaitingForErp();
	}

	/** Through the proxy, in the same transaction the export method had when the runner called it. */
	@Override
	@Transactional
	public void export() {
		exportTickets();
	}

	/**
	 * Export tickets to Dynamics NAV
	 */
	@Transactional
	public void exportTickets() {
		LOGGER.info("Starting ticket export to ERP");

		// Find all completed tickets that are not totally synched
		List<SalesHeader> ticketsToSync = salesHeaderRepository.findByStatusAndSynchronizationStatusNot(
				TransactionStatus.COMPLETED, SynchronizationStatus.TOTALLY_SYNCHED);

		if (ticketsToSync.isEmpty()) {
			LOGGER.info("No tickets to export");
			return;
		}

		LOGGER.info("Found {} tickets to export", ticketsToSync.size());

		int successCount = 0;
		int errorCount = 0;

		// 3.1.1: the connector's warnings of this run, each written once at its end
		runWarnings.set(new LinkedHashMap<>());
		try {
			for (SalesHeader ticket : ticketsToSync) {
				try {
					exportTicket(ticket);
					successCount++;
				} catch (Exception ex) {
					LOGGER.error("Failed to export ticket {}: {}", ticket.getSalesNumber(), ex.getMessage(), ex);
					errorCount++;
				}
			}
		} finally {
			Map<String, ErpSyncOperation> warnings = runWarnings.get();
			runWarnings.remove();
			writeWarnings(warnings);
		}

		LOGGER.info("Ticket export completed. Success: {}, Errors: {}", successCount, errorCount);
	}

	/**
	 * 3.1.1: the connector's warnings of the current export run (exportTickets), each with the operation it came from;
	 * none outside a run.
	 */
	private final ThreadLocal<Map<String, ErpSyncOperation>> runWarnings = new ThreadLocal<>();

	/** 3.1.1: a result's warnings kept for the end of the run, or written now when the ticket is exported alone. */
	private void keepWarnings(ErpOperationResult result, ErpSyncOperation operation) {
		if (result.getWarnings().isEmpty()) {
			return;
		}
		Map<String, ErpSyncOperation> run = runWarnings.get();
		Map<String, ErpSyncOperation> these = run != null ? run : new LinkedHashMap<>();
		result.getWarnings().forEach(warning -> these.putIfAbsent(warning, operation));
		if (run == null) {
			writeWarnings(these);
		}
	}

	/**
	 * 3.1.1: each warning once, a WARN line and a WARNING row of the communications log (its operation: EXPORT_TICKET,
	 * REQUEST_INVOICE).
	 */
	private void writeWarnings(Map<String, ErpSyncOperation> warnings) {
		if (warnings == null) {
			return;
		}
		warnings.forEach((warning, operation) -> {
			LOGGER.warn("Ticket export: {}", warning);
			LocalDateTime now = LocalDateTime.now();
			communicationService.logOperation(operation, null, null, ErpCommunicationStatus.WARNING, null, warning, now,
					now);
		});
	}

	/**
	 * Export a single ticket to ERP
	 */
	@Transactional
	public void exportTicket(SalesHeader ticket) {
		LOGGER.info("Exporting ticket: {}", ticket.getSalesNumber());

		// 3.1.1: a connector that posts a ticket whole (ErpAbility.WHOLE_TICKET_EXPORT) gets it in one call
		if (ErpAbilities.has(environment, ErpAbility.WHOLE_TICKET_EXPORT)) {
			exportWholeTicket(ticket);
			return;
		}

		// If not synched at all, create header first
		if (ticket.getSynchronizationStatus() == SynchronizationStatus.NOT_SYNCHED) {
			exportTicketHeader(ticket);
		}

		// Export lines that are not synched
		exportTicketLines(ticket);

		// Check if all lines are synched, then update header status
		List<SalesLine> allLines = salesLineRepository.findBySalesHeader(ticket);
		boolean allLinesSynched = allLines.stream().allMatch(SalesLine::getSynched);

		if (allLinesSynched && !allLines.isEmpty()) {
			// Update POS_Order (and POS_Invoice, Fiscal_Registration when invoiced) in ERP
			if (ticket.getErpNo() != null) {
				try {
					Boolean posInvoice = Boolean.TRUE.equals(ticket.getInvoiced()) ? true : null;
					String fiscalRegistration = (ticket.getFiscalRegistration() != null
							&& !ticket.getFiscalRegistration().trim().isEmpty()) ? ticket.getFiscalRegistration().trim()
									: null;
					String billToName2 = (ticket.getInvoiceCustomerName() != null
							&& !ticket.getInvoiceCustomerName().trim().isEmpty())
									? ticket.getInvoiceCustomerName().trim()
									: null;
					ErpOperationResult result = synchronizationManager.updateTicketStatus(ticket.getErpNo(), true,
							posInvoice, fiscalRegistration, billToName2);
					if (result.isSuccess()) {
						// After POS_Order update succeeds, mark ticket as totally synchronized
						ticket.setSynchronizationStatus(SynchronizationStatus.TOTALLY_SYNCHED);
						salesHeaderRepository.save(ticket);
						LOGGER.info("Ticket {} fully synchronized", ticket.getSalesNumber());
					} else {
						LOGGER.error("Failed to update POS_Order for ticket {}: {}", ticket.getSalesNumber(),
								result.getMessage());
						// Don't update status - we'll try again next time
					}
				} catch (Exception ex) {
					LOGGER.error("Failed to update POS_Order for ticket {}: {}", ticket.getSalesNumber(),
							ex.getMessage(), ex);
					// Don't update status - we'll try again next time
				}
			} else {
				// No ERP document number, can't update status
				LOGGER.warn("Cannot update POS_Order for ticket {} - no ERP document number", ticket.getSalesNumber());
			}
		}
	}

	/**
	 * A sales line's discount % for the ERP: the stored % when there is one; otherwise derived from lineTotal vs the
	 * gross HT, unitPrice × quantity (fixed-amount promotions store discount_amount only, % stays null); none when
	 * neither gives a % in (0, 100]. 3.6.0: also the % of a returned line (ReturnExportService, its original sales line).
	 */
	static BigDecimal lineDiscountPercent(SalesLine line) {
		if (line == null) {
			return null;
		}
		if (line.getDiscountPercentage() != null) {
			return BigDecimal.valueOf(line.getDiscountPercentage());
		}
		if (line.getDiscountAmount() != null && line.getDiscountAmount() > 0 && line.getUnitPrice() != null
				&& line.getUnitPrice() > 0 && line.getQuantity() != null && line.getQuantity().signum() > 0
				&& line.getLineTotal() != null) {
			double grossHT = line.getUnitPrice() * line.getQuantity().doubleValue();
			double pct = (1.0 - line.getLineTotal() / grossHT) * 100.0;
			if (pct > 0 && pct <= 100) {
				return BigDecimal.valueOf(pct);
			}
		}
		return null;
	}

	/**
	 * 3.1.1 (ErpAbility.WHOLE_TICKET_EXPORT): the ticket with all its lines in one call (pushTicket), all or nothing. A
	 * success gives the ERP's document number: the ticket and every line are synchronized at once. A failure leaves the
	 * ticket as it was (nothing partial, no status update afterwards), retried at the next run; it is counted as an error
	 * like a failed header. The connector makes sure a ticket is never posted twice (it looks it up first).
	 * <p>
	 * Step 7, the invoice: a ticket with its ERP number is never posted again. Prepared for an invoice (invoiced, no
	 * invoice number yet, no local invoice), its invoice is asked from the ERP ({@link #requestInvoice}); prepared before
	 * it went, it is asked right after the post, the ticket PARTIALLY_SYNCHED until the invoice is there. A ticket with
	 * its ERP number and nothing due (back to PARTIALLY_SYNCHED with no invoice to ask) is TOTALLY_SYNCHED again.
	 */
	private void exportWholeTicket(SalesHeader ticket) {
		WholeTicketOutcome outcome = sendWhole(ticket, null, null);
		if (outcome.getKind() == WholeTicketOutcome.Kind.BUSY) {
			// 3.6.0: the "invoice now" click is sending it: this run leaves it (not an error), the next one sees its state
			LOGGER.info("Ticket {} is being sent by an \"invoice now\" click: left to the next run",
					ticket.getSalesNumber());
			return;
		}
		if (outcome.isError()) {
			throw new RuntimeException(outcome.getMessage());
		}
	}

	// ─── 3.6.0: one ticket at a time, each in its own transaction; the "invoice now" click ────────────

	/**
	 * 3.6.0: the tickets being sent whole now (their numbers), by the job or by the "invoice now" click: one at a time per
	 * ticket. One store is one application (one JVM), so a lock in memory is enough.
	 */
	private final Set<String> sending = ConcurrentHashMap.newKeySet();

	/**
	 * 3.6.0 (the "invoice now" click, ErpAbility.WHOLE_TICKET_EXPORT only, checked by its caller): the ticket prepared
	 * for an invoice with this fiscal registration and name (a ticket already prepared but not invoiced takes them
	 * instead of its saved ones), then sent as the job sends it, with the short timeouts of ErpQuickCalls; the outcome
	 * said at once. A ticket with its invoice number is answered already invoiced, nothing changed. A ticket the job is
	 * sending answers busy, nothing changed. The preparation is saved first, in its own transaction: whatever the outcome,
	 * the job asks the invoice later.
	 */
	public WholeTicketOutcome invoiceNow(Long ticketId, String fiscalRegistration, String invoiceCustomerName) {
		SalesHeader ticket = ticketId == null ? null : salesHeaderRepository.findById(ticketId).orElse(null);
		if (ticket == null) {
			return new WholeTicketOutcome(WholeTicketOutcome.Kind.NOT_FOUND, null, null, null,
					"Ticket not found: " + ticketId, false);
		}
		return sendWhole(ticket, fiscalRegistration, invoiceCustomerName == null ? "" : invoiceCustomerName);
	}

	/**
	 * 3.6.0: the ticket sent whole under its lock, in its own transaction(s): read again from the database once the lock
	 * is taken (its erpNo and invoiceNumber as saved by the other one), saved before the lock is let go. From the click
	 * (invoiceCustomerName not null): prepared first (its own transaction), then sent with the quick timeouts.
	 */
	private WholeTicketOutcome sendWhole(SalesHeader given, String fiscalRegistration, String invoiceCustomerName) {
		String key = given.getSalesNumber() != null ? given.getSalesNumber() : "id:" + given.getId();
		if (!sending.add(key)) {
			return new WholeTicketOutcome(WholeTicketOutcome.Kind.BUSY, given.getSalesNumber(), null, null,
					"Ticket " + given.getSalesNumber() + " is already being sent to the ERP", false);
		}
		try {
			if (invoiceCustomerName == null) {
				return inOwnTransaction(given, this::sendWholeNow);
			}
			WholeTicketOutcome notPrepared = inOwnTransaction(given,
					ticket -> prepareForInvoice(ticket, fiscalRegistration, invoiceCustomerName));
			if (notPrepared != null) {
				return notPrepared;
			}
			return ErpQuickCalls.run(() -> inOwnTransaction(given, this::sendWholeNow));
		} finally {
			sending.remove(key);
		}
	}

	/**
	 * 3.6.0: the work on the ticket read again, in a new transaction committed at its end (the job's run is one
	 * transaction: without this the click would not see what the job sent, nor the job what the click sent). Without a
	 * transaction manager (unit tests): on the ticket given, at once.
	 */
	private WholeTicketOutcome inOwnTransaction(SalesHeader given, Function<SalesHeader, WholeTicketOutcome> work) {
		if (transactionManager == null) {
			return work.apply(given);
		}
		TransactionTemplate template = new TransactionTemplate(transactionManager);
		template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		return template.execute(status -> {
			SalesHeader ticket = given.getId() == null ? given
					: salesHeaderRepository.findById(given.getId()).orElse(given);
			return work.apply(ticket);
		});
	}

	/**
	 * 3.6.0, the click's preparation: null when prepared (saved) and to send; else why not: already invoiced (its
	 * number, nothing changed), not completed or with a local invoice (invalid). The fiscal registration and the name
	 * replace the saved ones while the ticket has no invoice number (an empty name clears it).
	 */
	private WholeTicketOutcome prepareForInvoice(SalesHeader ticket, String fiscalRegistration,
			String invoiceCustomerName) {
		if (notBlank(ticket.getInvoiceNumber())) {
			return new WholeTicketOutcome(WholeTicketOutcome.Kind.ALREADY_INVOICED, ticket.getSalesNumber(),
					ticket.getErpNo(), ticket.getInvoiceNumber().trim(), "Ticket " + ticket.getSalesNumber()
							+ " is already invoiced: " + ticket.getInvoiceNumber().trim(),
					false);
		}
		if (ticket.getErpConflictAmount() != null) {
			// 3.6.0: the ERP's ticket under this number is not ours: nothing prepared, nothing sent
			return erpConflict(ticket);
		}
		if (ticket.getStatus() != TransactionStatus.COMPLETED) {
			return new WholeTicketOutcome(WholeTicketOutcome.Kind.INVALID, ticket.getSalesNumber(), null, null,
					"Only completed tickets can be invoiced", false);
		}
		if (ticket.getInvoice() != null) {
			return new WholeTicketOutcome(WholeTicketOutcome.Kind.INVALID, ticket.getSalesNumber(), null, null,
					"Ticket " + ticket.getSalesNumber() + " already has a local invoice", false);
		}
		ticket.setInvoiced(true);
		ticket.setFiscalRegistration(fiscalRegistration.trim());
		ticket.setInvoiceCustomerName(notBlank(invoiceCustomerName) ? invoiceCustomerName.trim() : null);
		if (ticket.getSynchronizationStatus() == SynchronizationStatus.TOTALLY_SYNCHED) {
			ticket.setSynchronizationStatus(SynchronizationStatus.PARTIALLY_SYNCHED);
		}
		salesHeaderRepository.save(ticket);
		return null;
	}

	/**
	 * The whole-ticket branch's work (3.1.1, its outcome since 3.6.0), on a ticket read under its lock. In the ERP
	 * already: nothing due, synchronized; an invoice due, asked (a failure counted as an error of the run). Else posted
	 * whole (a failure counted as an error); then its invoice when due (a failure keeps the post: not an error).
	 */
	private WholeTicketOutcome sendWholeNow(SalesHeader ticket) {
		if (notBlank(ticket.getErpNo())) {
			if (ticket.getErpConflictAmount() != null) {
				// 3.6.0: the ERP's ticket under this number is not ours: never invoiced, never asked again (no log row:
				// the WARNING was written once, when it was found)
				return erpConflict(ticket);
			}
			if (!invoiceDue(ticket)) {
				ticket.setSynchronizationStatus(SynchronizationStatus.TOTALLY_SYNCHED);
				salesHeaderRepository.save(ticket);
				LOGGER.info("Ticket {} already in the ERP as {}, nothing due: synchronized", ticket.getSalesNumber(),
						ticket.getErpNo());
				return notBlank(ticket.getInvoiceNumber())
						? new WholeTicketOutcome(WholeTicketOutcome.Kind.ALREADY_INVOICED, ticket.getSalesNumber(),
								ticket.getErpNo(), ticket.getInvoiceNumber().trim(), null, false)
						: new WholeTicketOutcome(WholeTicketOutcome.Kind.SYNCHRONIZED, ticket.getSalesNumber(),
								ticket.getErpNo(), null, null, false);
			}
			// Counted as an error of the run when it fails; the ticket stays PARTIALLY_SYNCHED, asked again next run
			return requestInvoice(ticket).countedAsError(true);
		}
		ErpTicketDTO sent = toErpTicketDTO(ticket);
		sent.setPayments(payments(ticket));
		ErpOperationResult result = synchronizationManager.pushTicket(sent);
		keepWarnings(result, ErpSyncOperation.EXPORT_TICKET);
		if (!result.isSuccess() || result.getExternalReference() == null) {
			String errorMsg = result.getMessage() != null ? result.getMessage()
					: "Failed to get document number from ERP response";
			LOGGER.error("Failed to export ticket {}: {}", ticket.getSalesNumber(), errorMsg);
			return failed(ticket, result, errorMsg, "its sales order").countedAsError(true);
		}
		for (SalesLine line : salesLineRepository.findBySalesHeader(ticket)) {
			if (!Boolean.TRUE.equals(line.getSynched())) {
				line.setSynched(true);
				salesLineRepository.save(line);
			}
		}
		ticket.setErpNo(result.getExternalReference());
		// 3.6.0: already in the ERP with another total (the rule of core, ErpAmountConflict): kept, TOTALLY_SYNCHED, never
		// invoiced (the WARNING row is written by the synchronization manager, once)
		BigDecimal conflict = ErpAmountConflict.ofTicket(sent, result);
		ticket.setErpConflictAmount(conflict == null ? null : conflict.doubleValue());
		boolean invoiceDue = conflict == null && invoiceDue(ticket);
		ticket.setSynchronizationStatus(
				invoiceDue ? SynchronizationStatus.PARTIALLY_SYNCHED : SynchronizationStatus.TOTALLY_SYNCHED);
		salesHeaderRepository.save(ticket);
		LOGGER.info("Ticket {} exported whole to ERP with document number: {}", ticket.getSalesNumber(),
				result.getExternalReference());
		if (conflict != null) {
			return erpConflict(ticket);
		}
		if (invoiceDue) {
			// Prepared for an invoice before it went: asked now; a failure keeps the post (not an error), asked next run
			return requestInvoice(ticket).countedAsError(false);
		}
		return new WholeTicketOutcome(WholeTicketOutcome.Kind.SYNCHRONIZED, ticket.getSalesNumber(), ticket.getErpNo(),
				null, null, false);
	}

	/**
	 * 3.6.0: a ticket whose number the ERP already held with another total (erp_conflict_amount): TOTALLY_SYNCHED (an
	 * invoice prepared for it is never asked: the job does not pick it again), answered ERP_CONFLICT with both totals; one
	 * WARN line, no row of the communications log (written once, when it was found).
	 */
	private WholeTicketOutcome erpConflict(SalesHeader ticket) {
		if (ticket.getSynchronizationStatus() != SynchronizationStatus.TOTALLY_SYNCHED) {
			ticket.setSynchronizationStatus(SynchronizationStatus.TOTALLY_SYNCHED);
			salesHeaderRepository.save(ticket);
		}
		WholeTicketOutcome outcome = WholeTicketOutcome.erpConflict(ticket.getSalesNumber(), ticket.getErpNo(),
				ticket.getErpConflictAmount(), ticket.getTotalAmount());
		LOGGER.warn("{}", outcome.getMessage());
		return outcome;
	}

	/**
	 * 3.6.0: a failed call as an outcome, by the connector's reason: the ERP not reached, queued (nothing sent, the job
	 * does it later); no answer in time after sending, uncertain (it may be in the ERP: one WARN naming the ticket, to
	 * find these tickets later); else refused, with the ERP's text.
	 */
	private WholeTicketOutcome failed(SalesHeader ticket, ErpOperationResult result, String message, String what) {
		ErpFailure failure = result.getFailure();
		if (failure == ErpFailure.NOT_REACHABLE) {
			return new WholeTicketOutcome(WholeTicketOutcome.Kind.QUEUED, ticket.getSalesNumber(), ticket.getErpNo(),
					null, message, false);
		}
		if (failure == ErpFailure.NO_ANSWER) {
			LOGGER.warn("Ticket {}: UNCERTAIN, the ERP got {} but did not answer in time: it may be in the ERP, check"
					+ " it there ({})", ticket.getSalesNumber(), what, message);
			return new WholeTicketOutcome(WholeTicketOutcome.Kind.UNCERTAIN, ticket.getSalesNumber(), ticket.getErpNo(),
					null, message, false);
		}
		return new WholeTicketOutcome(WholeTicketOutcome.Kind.REFUSED, ticket.getSalesNumber(), ticket.getErpNo(), null,
				message, false);
	}

	/**
	 * 3.1.1 (step 7): an invoice to ask from the ERP: the ticket prepared for one (prepareInvoice: invoiced, its fiscal
	 * registration) and none made yet, neither by the ERP (no invoice number) nor here (no local invoice).
	 */
	static boolean invoiceDue(SalesHeader ticket) {
		return Boolean.TRUE.equals(ticket.getInvoiced()) && !notBlank(ticket.getInvoiceNumber())
				&& ticket.getInvoice() == null;
	}

	/**
	 * 3.1.1 (step 7): the invoice of a ticket in the ERP asked (requestInvoice, its fiscal registration and invoice name
	 * given). A success: the PDF written ({@link ErpInvoicePdfFiles}, its place derived from the number), then the
	 * ticket's invoice number and TOTALLY_SYNCHED. Anything else (a refusal, no answer, the PDF not written) leaves the
	 * ticket PARTIALLY_SYNCHED, asked again next run (the connector answers an invoice already made without making
	 * another). 3.6.0: its outcome, invoiced with the number, or why not (queued, uncertain, refused).
	 */
	private WholeTicketOutcome requestInvoice(SalesHeader ticket) {
		ErpInvoiceResult result;
		try {
			result = synchronizationManager.requestInvoice(ticket.getErpNo(),
					trimmedOrNull(ticket.getFiscalRegistration()), trimmedOrNull(ticket.getInvoiceCustomerName()));
		} catch (Exception ex) {
			LOGGER.error("Failed to request the invoice of ticket {} ({}): {}", ticket.getSalesNumber(),
					ticket.getErpNo(), ex.getMessage(), ex);
			return new WholeTicketOutcome(WholeTicketOutcome.Kind.REFUSED, ticket.getSalesNumber(), ticket.getErpNo(),
					null, "The invoice of ticket " + ticket.getSalesNumber() + " was not made: " + ex.getMessage(),
					false);
		}
		keepWarnings(result, ErpSyncOperation.REQUEST_INVOICE);
		if (!result.isSuccess() || !notBlank(result.getInvoiceNo())) {
			String message = result.getMessage() != null ? result.getMessage() : "no invoice number in the ERP's answer";
			LOGGER.error("Failed to request the invoice of ticket {} ({}): {}", ticket.getSalesNumber(),
					ticket.getErpNo(), message);
			return failed(ticket, result, "The invoice of ticket " + ticket.getSalesNumber() + " (" + ticket.getErpNo()
					+ " in the ERP) was not made: " + message, "the invoice request");
		}
		String invoiceNo = result.getInvoiceNo().trim();
		String pdfNote = null;
		if (result.getPdf() != null && result.getPdf().length > 0) {
			try {
				Path file = invoicePdfFiles.write(invoiceNo, result.getPdf());
				LOGGER.info("Ticket {}: invoice {} written to {}", ticket.getSalesNumber(), invoiceNo, file);
			} catch (IOException | RuntimeException ex) {
				// 3.6.0: the invoice is in the ERP: its number kept (INVOICED); the PDF is fetched again when it is
				// opened (ErpInvoicePdfService: the ERP answers the same invoice, never a second one)
				LOGGER.error("Ticket {}: the PDF of invoice {} could not be written ({}): fetched again when opened",
						ticket.getSalesNumber(), invoiceNo, ex.getMessage(), ex);
				pdfNote = "Invoice " + invoiceNo + " made; its PDF could not be written here (" + ex.getMessage()
						+ "): fetched again from the ERP when it is opened";
			}
		} else {
			LOGGER.warn("Ticket {}: the ERP made invoice {} without its PDF", ticket.getSalesNumber(), invoiceNo);
		}
		ticket.setInvoiceNumber(invoiceNo);
		ticket.setSynchronizationStatus(SynchronizationStatus.TOTALLY_SYNCHED);
		salesHeaderRepository.save(ticket);
		LOGGER.info("Ticket {} ({} in the ERP) invoiced by the ERP: {}", ticket.getSalesNumber(), ticket.getErpNo(),
				invoiceNo);
		return new WholeTicketOutcome(WholeTicketOutcome.Kind.INVOICED, ticket.getSalesNumber(), ticket.getErpNo(),
				invoiceNo, pdfNote, false);
	}

	private static boolean notBlank(String value) {
		return value != null && !value.trim().isEmpty();
	}

	private static String trimmedOrNull(String value) {
		return notBlank(value) ? value.trim() : null;
	}

	/**
	 * Export ticket header to ERP
	 */
	private void exportTicketHeader(SalesHeader ticket) {
		// Convert to ErpTicketDTO
		ErpTicketDTO ticketDTO = toErpTicketDTO(ticket);

		// Push header to ERP
		ErpOperationResult result = synchronizationManager.pushTicketHeader(ticketDTO);

		if (result.isSuccess() && result.getExternalReference() != null) {
			// Save external reference (document number) to ticket
			ticket.setErpNo(result.getExternalReference());
			ticket.setSynchronizationStatus(SynchronizationStatus.PARTIALLY_SYNCHED);
			salesHeaderRepository.save(ticket);

			LOGGER.info("Ticket header {} exported to ERP with document number: {}", ticket.getSalesNumber(),
					result.getExternalReference());
		} else {
			String errorMsg = result.getMessage() != null ? result.getMessage()
					: "Failed to get document number from ERP response";
			LOGGER.error("Failed to export ticket header {}: {}", ticket.getSalesNumber(), errorMsg);
			throw new RuntimeException(errorMsg);
		}
	}

	/**
	 * Export ticket lines to ERP
	 */
	private void exportTicketLines(SalesHeader ticket) {
		if (ticket.getErpNo() == null) {
			LOGGER.warn("Cannot export lines for ticket {} - no ERP document number", ticket.getSalesNumber());
			return;
		}

		List<SalesLine> lines = salesLineRepository.findBySalesHeader(ticket);
		List<SalesLine> unsynchedLines = lines.stream().filter(line -> !Boolean.TRUE.equals(line.getSynched()))
				.toList();

		if (unsynchedLines.isEmpty()) {
			LOGGER.info("All lines for ticket {} are already synched", ticket.getSalesNumber());
			return;
		}

		LOGGER.info("Exporting {} lines for ticket {}", unsynchedLines.size(), ticket.getSalesNumber());

		// Convert ticket to ErpTicketDTO (needed for pushTicketLine)
		ErpTicketDTO ticketDTO = toErpTicketDTO(ticket);

		for (SalesLine line : unsynchedLines) {
			try {
				// Convert line to ErpTicketLineDTO
				ErpTicketLineDTO lineDTO = toErpTicketLineDTO(line);

				// Push line to ERP
				ErpOperationResult result = synchronizationManager.pushTicketLine(ticketDTO, ticket.getErpNo(),
						lineDTO);

				if (result.isSuccess()) {
					// Mark line as synched
					line.setSynched(true);
					salesLineRepository.save(line);

					LOGGER.info("Exported line {} for ticket {}", line.getId(), ticket.getSalesNumber());
				} else {
					LOGGER.error("Failed to export line {} for ticket {}: {}", line.getId(), ticket.getSalesNumber(),
							result.getMessage());
					// Continue with next line
				}
			} catch (Exception ex) {
				LOGGER.error("Failed to export line {} for ticket {}: {}", line.getId(), ticket.getSalesNumber(),
						ex.getMessage(), ex);
				// Continue with next line
			}
		}
	}

	/**
	 * Convert SalesHeader to ErpTicketDTO
	 */
	private ErpTicketDTO toErpTicketDTO(SalesHeader ticket) {
		ErpTicketDTO dto = new ErpTicketDTO();
		dto.setTicketNumber(ticket.getSalesNumber());
		dto.setSaleDate(ticket.getSalesDate());
		dto.setExternalId(ticket.getErpNo());

		// Set customer external ID
		if (ticket.getCustomer() != null) {
			dto.setCustomerExternalId(ticket.getCustomer().getCustomerCode());
		}

		// Set responsibility center and location from GeneralSetup
		String responsibilityCenter = generalSetupService.findValueByCode("RESPONSIBILITY_CENTER");
		if (responsibilityCenter != null) {
			dto.setResponsibilityCenter(responsibilityCenter);
		}

		String locationCode = generalSetupService.findValueByCode("DEFAULT_LOCATION");
		if (locationCode != null) {
			dto.setLocationExternalId(locationCode);
		}

		// Set cashier session ID
		if (ticket.getCashierSession() != null) {
			dto.setCashierSessionId(ticket.getCashierSession().getSessionNumber());
		}

		List<SalesLine> salesLines = salesLineRepository.findBySalesHeader(ticket);

		// Set discount percentage — combines header discount + loyalty deduction into
		// a single Discount_Percent so NAV can reconcile: gross × (1 − pct/100) =
		// Ticket_Amount. I-48: gross = the lines' TTC (stamp included), what the till's
		// subtotal + VAT were; since 3.1.0 those carry the reduction on a reduced ticket
		double gross = salesLines.stream()
				.mapToDouble(l -> l.getLineTotalIncludingVat() != null ? l.getLineTotalIncludingVat() : 0.0).sum();
		double totalDeduction = (ticket.getDiscountAmount() != null ? ticket.getDiscountAmount() : 0.0)
				+ (ticket.getLoyaltyDeductionAmount() != null ? ticket.getLoyaltyDeductionAmount() : 0.0);
		if (totalDeduction > 0 && gross > 0) {
			dto.setDiscountPercentage(Math.min(100.0, totalDeduction / gross * 100.0)); // 3.11.0: a ticket paid with points
		}
		// 3.1.1 (a ticket posted whole): the same reduction as an amount including VAT
		if (totalDeduction > 0) {
			dto.setTicketDiscountAmount(BigDecimal.valueOf(totalDeduction));
		}

		// Set total amount
		if (ticket.getTotalAmount() != null) {
			dto.setTotalAmount(BigDecimal.valueOf(ticket.getTotalAmount()));
		}
		// 3.1.1 (a ticket posted whole): the total excluding VAT, after the ticket-wide reduction (I-48)
		if (ticket.getSubtotal() != null) {
			dto.setTotalAmountExcludingVat(BigDecimal.valueOf(ticket.getSubtotal()));
		}

		// 3.13.1 (ParaFendri, ZEN): the promotion on the whole ticket and its convention; EMTOP does not read them
		dto.setPromotionCode(promotionCode(ticket));
		dto.setConventionCode(conventionCode(ticket, conventionRepository));

		// Invoice fields for NAV (POS_Invoice, Fiscal_Registration)
		dto.setPosInvoice(Boolean.TRUE.equals(ticket.getInvoiced()));
		if (ticket.getFiscalRegistration() != null && !ticket.getFiscalRegistration().trim().isEmpty()) {
			dto.setFiscalRegistration(ticket.getFiscalRegistration().trim());
		}

		// Optional invoice customer name (sent to NAV Bill_to_Name_2)
		if (ticket.getInvoiceCustomerName() != null && !ticket.getInvoiceCustomerName().trim().isEmpty()) {
			dto.setInvoiceCustomerName(ticket.getInvoiceCustomerName().trim());
		}

		// Convert lines (3.1.1: each its position from 1, for a ticket posted whole)
		for (SalesLine salesLine : salesLines) {
			ErpTicketLineDTO lineDTO = toErpTicketLineDTO(salesLine);
			lineDTO.setLineNumber(dto.getLines().size() + 1);
			dto.getLines().add(lineDTO);
		}

		return dto;
	}

	/**
	 * 3.13.1: the payments of a ticket posted whole, in the order they were recorded: the method's code, the amount and the
	 * N° titre. ParaFendri reads them for its B2C fields; ZEN does not.
	 */
	private List<ErpTicketPaymentDTO> payments(SalesHeader ticket) {
		if (paymentRepository == null) {
			return Collections.emptyList();
		}
		return paymentRepository.findBySalesHeader(ticket).stream()
				.sorted(Comparator.comparing(Payment::getId, Comparator.nullsLast(Comparator.naturalOrder())))
				.map(payment -> {
					ErpTicketPaymentDTO dto = new ErpTicketPaymentDTO();
					dto.setPaymentMethodExternalId(
							payment.getPaymentMethod() == null ? null : payment.getPaymentMethod().getCode());
					dto.setAmount(payment.getTotalAmount() == null ? null : BigDecimal.valueOf(payment.getTotalAmount()));
					dto.setTitleNumber(payment.getTitleNumber());
					return dto;
				}).toList();
	}

	/** 3.13.1: the code of the promotion on the whole ticket; null without one. */
	static String promotionCode(SalesHeader ticket) {
		return ticket.getPromotion() == null ? null : ticket.getPromotion().getCode();
	}

	/** 3.13.1: the code of the convention whose card is on the ticket; null without one, or when it is no longer here. */
	static String conventionCode(SalesHeader ticket, ConventionRepository conventions) {
		if (ticket.getConventionId() == null || conventions == null) {
			return null;
		}
		List<Object[]> codes = conventions.findCodes(Collections.singletonList(ticket.getConventionId()));
		return codes.isEmpty() ? null : (String) codes.get(0)[1];
	}

	void setConventionRepository(ConventionRepository conventionRepository) {
		this.conventionRepository = conventionRepository;
	}

	void setPaymentRepository(PaymentRepository paymentRepository) {
		this.paymentRepository = paymentRepository;
	}

	/**
	 * Convert SalesLine to ErpTicketLineDTO
	 */
	private ErpTicketLineDTO toErpTicketLineDTO(SalesLine line) {
		ErpTicketLineDTO dto = new ErpTicketLineDTO();

		if (line.getItem() != null) {
			// Tax stamp item: export using ERP code from GeneralSetup so ERP recognizes the
			// line
			if ("TAX_STAMP".equals(line.getItem().getItemCode())) {
				dto.setTaxStamp(true); // 3.6.0: the ticket-wide reduction's base leaves it out (parafendri)
				String erpCode = generalSetupService.findValueByCode("TAX_STAMP_ERP_ITEM_CODE");
				dto.setItemExternalId(erpCode != null && !erpCode.isEmpty() ? erpCode : "TAX_STAMP");
			} else {
				dto.setItemExternalId(line.getItem().getItemCode());
			}
		}

		dto.setQuantity(line.getQuantity()); // 2.2.1: normalized, 2 stays 2 (scale 0) as with BigDecimal.valueOf(int)
		dto.setUnitPrice(BigDecimal.valueOf(line.getUnitPrice()));

		dto.setDiscountPercentage(lineDiscountPercent(line));

		if (line.getDiscountAmount() != null) {
			dto.setDiscountAmount(BigDecimal.valueOf(line.getDiscountAmount()));
		}

		if (line.getLineTotal() != null) {
			dto.setTotalAmount(BigDecimal.valueOf(line.getLineTotal()));
		}
		// 3.1.1 (a ticket posted whole): the line's TTC and its promotion's code
		if (line.getLineTotalIncludingVat() != null) {
			dto.setTotalAmountIncludingVat(BigDecimal.valueOf(line.getLineTotalIncludingVat()));
		}
		if (line.getPromotion() != null) {
			dto.setPromotionCode(line.getPromotion().getCode());
		}

		String locationCode = generalSetupService.findValueByCode("DEFAULT_LOCATION");
		if (locationCode != null) {
			dto.setLocationCode(locationCode);
		}

		return dto;
	}

}
