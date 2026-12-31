package com.digithink.zsretail.store.erp.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.erp.enumeration.ErpCommunicationStatus;
import com.digithink.zsretail.core.erp.enumeration.ErpSyncJobType;
import com.digithink.zsretail.core.erp.enumeration.ErpSyncOperation;
import com.digithink.zsretail.core.erp.service.ErpAmountConflict;
import com.digithink.zsretail.core.erp.service.ErpCommunicationService;
import com.digithink.zsretail.core.erp.service.ErpExportJob;
import com.digithink.zsretail.core.erp.service.ErpSynchronizationManager;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.model.enumeration.ReturnType;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.erp.api.ErpAbilities;
import com.digithink.zsretail.erp.api.ErpAbility;
import com.digithink.zsretail.erp.api.dto.ErpClosingPaymentDTO;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.model.enumeration.SynchronizationStatus;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.PaymentRepository;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.erp.api.dto.ErpPaymentHeaderDTO;
import com.digithink.zsretail.erp.api.dto.ErpPaymentLineDTO;
import com.digithink.zsretail.erp.api.dto.ErpSessionDTO;
import com.digithink.zsretail.store.erp.model.PaymentHeader;
import com.digithink.zsretail.store.erp.model.PaymentLine;
import com.digithink.zsretail.store.erp.repository.PaymentHeaderRepository;
import com.digithink.zsretail.store.erp.repository.PaymentLineRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class SessionExportService implements ErpExportJob {

	private static final Logger LOGGER = LoggerFactory.getLogger(SessionExportService.class);

	private final ErpSynchronizationManager synchronizationManager;
	private final CashierSessionRepository cashierSessionRepository;
	private final GeneralSetupService generalSetupService;
	private final SalesHeaderRepository salesHeaderRepository;
	private final ReturnHeaderRepository returnHeaderRepository;
	private final PaymentRepository paymentRepository;
private final PaymentHeaderRepository paymentHeaderRepository;
	private final PaymentLineRepository paymentLineRepository;
	/** 3.6.0: the connector in effect's abilities are read from it (ErpAbilities); null in some tests (today's path). */
	private final Environment environment;
	/** 3.6.0: the warnings of a run (a connector posting sessions whole), once each. */
	private final ErpCommunicationService communicationService;

	@Override
	public ErpSyncJobType jobType() {
		return ErpSyncJobType.EXPORT_SESSIONS;
	}

	@Override
	public long waiting() {
		return cashierSessionRepository.countWaitingForErp();
	}

	/** Through the proxy, in the same transaction the export method had when the runner called it. */
	@Override
	@Transactional
	public void export() {
		exportSessions();
	}

	/**
	 * Export sessions to Dynamics NAV
	 */
	@Transactional
	public void exportSessions() {
		LOGGER.info("Starting session export to ERP");

		// Find all CLOSED or TERMINATED sessions that are not totally synched
		List<CashierSession> sessionsToSync = cashierSessionRepository.findByStatusInAndSynchronizationStatusNot(
				Arrays.asList(SessionStatus.TERMINATED), SynchronizationStatus.TOTALLY_SYNCHED);

		if (sessionsToSync.isEmpty()) {
			LOGGER.info("No sessions to export");
			return;
		}

		LOGGER.info("Found {} sessions to export", sessionsToSync.size());

		int successCount = 0;
		int errorCount = 0;

		// 3.6.0: the warnings of this run, each written once at its end
		runWarnings.set(new LinkedHashSet<>());
		try {
			for (CashierSession session : sessionsToSync) {
				try {
					exportSession(session);
					successCount++;
				} catch (Exception ex) {
					LOGGER.error("Failed to export session {}: {}", session.getSessionNumber(), ex.getMessage(), ex);
					errorCount++;
				}
			}
		} finally {
			Set<String> warnings = runWarnings.get();
			runWarnings.remove();
			writeWarnings(warnings);
		}

		LOGGER.info("Session export completed. Success: {}, Errors: {}", successCount, errorCount);
	}

	/** 3.6.0: the warnings of the current export run (exportSessions); none outside a run. */
	private final ThreadLocal<Set<String>> runWarnings = new ThreadLocal<>();

	/** 3.6.0: warnings kept for the end of the run, or written now when the session is exported alone. */
	private void keepWarnings(List<String> warnings) {
		if (warnings == null || warnings.isEmpty()) {
			return;
		}
		Set<String> run = runWarnings.get();
		Set<String> these = run != null ? run : new LinkedHashSet<>();
		these.addAll(warnings);
		if (run == null) {
			writeWarnings(these);
		}
	}

	/** 3.6.0: each warning once, a WARN line and a WARNING row of the communications log (operation EXPORT_SESSION). */
	private void writeWarnings(Set<String> warnings) {
		if (warnings == null) {
			return;
		}
		warnings.forEach(warning -> {
			LOGGER.warn("Session export: {}", warning);
			if (communicationService != null) {
				LocalDateTime now = LocalDateTime.now();
				communicationService.logOperation(ErpSyncOperation.EXPORT_SESSION, null, null,
						ErpCommunicationStatus.WARNING, null, warning, now, now);
			}
		});
	}

	/**
	 * Export a single session to ERP
	 */
	@Transactional
	public void exportSession(CashierSession session) {
		LOGGER.info("Exporting session: {}", session.getSessionNumber());

		// 3.6.0: a connector that posts a ticket whole (ErpAbility.WHOLE_TICKET_EXPORT) posts a session whole too, its
		// payments inside (ParaFendri's posClosings)
		if (environment != null && ErpAbilities.has(environment, ErpAbility.WHOLE_TICKET_EXPORT)) {
			exportWholeSession(session);
			return;
		}

		// Check if session is already partially synched - if so, skip session sync and
		// go directly to payments
		if (session.getSynchronizationStatus() == SynchronizationStatus.PARTIALLY_SYNCHED) {
			LOGGER.info(
					"Session {} is already partially synched (already saved in ERP). Skipping session sync and proceeding to payment sync.",
					session.getSessionNumber());
			// Go directly to payment sync
			exportSessionPayments(session);
			return;
		}

		// Convert to ErpSessionDTO
		ErpSessionDTO sessionDTO = toErpSessionDTO(session);

		// Push session to ERP
		ErpOperationResult result = synchronizationManager.pushSession(sessionDTO);

		if (result.isSuccess()) {
			// NAV returns just a number (1) for success, not a document number
			// Use session number as external reference (or the returned value if available)
			String externalRef = result.getExternalReference() != null ? result.getExternalReference()
					: session.getSessionNumber();
			session.setErpNo(externalRef);
			session.setSynchronizationStatus(SynchronizationStatus.PARTIALLY_SYNCHED);
			cashierSessionRepository.save(session);

			LOGGER.info("Session {} exported to ERP successfully. External reference: {}", session.getSessionNumber(),
					externalRef);

			// Now export payments for this session
			exportSessionPayments(session);
		} else {
			String errorMsg = result.getMessage() != null ? result.getMessage() : "Failed to export session to ERP";
			LOGGER.error("Failed to export session {}: {}", session.getSessionNumber(), errorMsg);
			throw new RuntimeException(errorMsg);
		}
	}

	/**
	 * 3.6.0 (ErpAbility.WHOLE_TICKET_EXPORT, ParaFendri's posClosings): the session and its payments in one call
	 * (pushClosing), all or nothing. A session with its ERP reference is never posted again. Success: the reference as
	 * erpNo, the session TOTALLY_SYNCHED and every payment sent marked synchronized (a payment method change is then
	 * refused, as after EMTOP's export). Failure: nothing changed, counted as an error, retried next run. The
	 * payment_header / payment_line rows (EMTOP's, built after each sale) are not read here.
	 */
	private void exportWholeSession(CashierSession session) {
		if (notBlank(session.getErpNo())) {
			session.setSynchronizationStatus(SynchronizationStatus.TOTALLY_SYNCHED);
			cashierSessionRepository.save(session);
			LOGGER.info("Session {} already in the ERP as {}: synchronized", session.getSessionNumber(),
					session.getErpNo());
			return;
		}
		WholeClosing closing = wholeClosing(session);
		keepWarnings(closing.warnings);
		ErpOperationResult result = synchronizationManager.pushClosing(closing.dto);
		keepWarnings(result.getWarnings());
		if (!result.isSuccess() || !notBlank(result.getExternalReference())) {
			String errorMsg = result.getMessage() != null ? result.getMessage()
					: "Failed to get a reference from the ERP response";
			LOGGER.error("Failed to export session {}: {}", session.getSessionNumber(), errorMsg);
			throw new RuntimeException(errorMsg);
		}
		for (Payment payment : closing.sent) {
			if (!Boolean.TRUE.equals(payment.getSynched())) {
				payment.setSynched(true);
				paymentRepository.save(payment);
			}
		}
		session.setErpNo(result.getExternalReference().trim());
		// 3.6.0: already in the ERP with other receipts or another number of payment lines (core's rule,
		// ErpAmountConflict): the ERP's receipts kept, the session still TOTALLY_SYNCHED (never posted again; the WARNING
		// row is written once by the synchronization manager)
		java.math.BigDecimal conflict = ErpAmountConflict.ofClosing(closing.dto, result);
		session.setErpConflictAmount(conflict == null ? null : conflict.doubleValue());
		session.setSynchronizationStatus(SynchronizationStatus.TOTALLY_SYNCHED);
		cashierSessionRepository.save(session);
		LOGGER.info("Session {} exported whole to ERP with its {} payments: {}", session.getSessionNumber(),
				closing.sent.size(), session.getErpNo());
	}

	/** 3.6.0: a session as a whole closing: what is sent, the payments it carries, the warnings of its lines. */
	static final class WholeClosing {
		final ErpSessionDTO dto = new ErpSessionDTO();
		final List<Payment> sent = new ArrayList<>();
		final List<String> warnings = new ArrayList<>();
	}

	/**
	 * 3.6.0, "already in the ERP with a different amount": our receipts of the session's closing, the sum of the payment
	 * lines it sends ({@link #wholeClosing}), the figure ErpAmountConflict compared with the ERP's. Read only for a session
	 * in conflict (the Sessions list and the session window show it next to the ERP's).
	 */
	@Transactional(readOnly = true)
	public java.math.BigDecimal closingPaymentsSum(CashierSession session) {
		return ErpAmountConflict.paymentsSum(wholeClosing(session).dto.getPayments());
	}

	/**
	 * 3.6.0: the session as one closing with its payments. The tickets: those of the session but the pending and
	 * cancelled ones (ticketCount, as EMTOP's nber_ticket); the returns: every return of the session (returnCount). One
	 * payment line per Payment of those tickets, in the tickets' order, with its ticket number, but a split-bill ticket's
	 * (never in the ERP's payment export: {@link #isSplitTicket}), a return voucher's and a method's whose "send to the
	 * ERP" is off ({@link #sentToErp}). Cash (CLIENT_ESPECES): received minus the ticket's change (taken off its cash
	 * payments in order); a line of 0 or less is left out, one warning naming the ticket. Title number, due date and
	 * drawer's name when stored. The cashier and the responsible, their names and counted amounts. The totals:
	 * {@link #closingAmounts}.
	 */
	WholeClosing wholeClosing(CashierSession session) {
		WholeClosing closing = new WholeClosing();
		ErpSessionDTO dto = closing.dto;
		dto.setSessionNumber(session.getSessionNumber());
		dto.setLocationCode(generalSetupService.findValueByCode("DEFAULT_LOCATION"));
		dto.setPostingDate(session.getClosedAt() == null ? null : session.getClosedAt().toLocalDate());
		dto.setCashierName(nameOf(session.getCashier()));
		dto.setCashierClosingAmount(session.getPosUserClosureCash());
		dto.setResponsibleName(nameOf(session.getVerifiedBy()));
		dto.setResponsibleClosingAmount(session.getResponsibleClosureCash());

		List<SalesHeader> sales = salesHeaderRepository.findByCashierSession(session).stream()
				.filter(sale -> sale.getStatus() != TransactionStatus.PENDING
						&& sale.getStatus() != TransactionStatus.CANCELLED)
				.collect(Collectors.toList());
		dto.setTicketCount(sales.size());
		List<ReturnHeader> returns = returnHeaderRepository.findByCashierSession(session);
		dto.setReturnCount(returns.size());

		for (SalesHeader sale : sales) {
			if (isSplitTicket(sale)) {
				continue;
			}
			double change = sale.getChangeAmount() == null ? 0.0 : sale.getChangeAmount();
			for (Payment payment : paymentRepository.findBySalesHeader(sale)) {
				PaymentMethod method = payment.getPaymentMethod();
				if (!sentToErp(method)) {
					continue;
				}
				double amount = payment.getTotalAmount() == null ? 0.0 : payment.getTotalAmount();
				if (method.getType() == PaymentMethodType.CLIENT_ESPECES && change > 0) {
					double received = amount;
					amount = received - change;
					change = Math.max(0.0, change - received);
				}
				amount = Quantities.roundAmount(amount);
				if (amount <= 0) {
					closing.warnings.add("closing " + session.getSessionNumber() + ": the " + method.getCode()
							+ " payment of ticket " + sale.getSalesNumber() + " is left out, its amount after the change is "
							+ BigDecimal.valueOf(amount).setScale(3, java.math.RoundingMode.HALF_UP).toPlainString()
							+ " (the ERP takes only amounts above 0)");
					continue;
				}
				ErpClosingPaymentDTO line = new ErpClosingPaymentDTO();
				line.setPaymentClass(method.getCode());
				line.setAmount(BigDecimal.valueOf(amount));
				line.setTicketNo(sale.getSalesNumber());
				line.setTitleNo(blankToNull(payment.getTitleNumber()));
				line.setDueDate(payment.getDueDate());
				line.setDrawerName(blankToNull(payment.getDrawerName()));
				dto.getPayments().add(line);
				closing.sent.add(payment);
			}
		}
		closingAmounts(dto, returns);
		return closing;
	}

	/**
	 * 3.6.0, the closing's totals, in one place (the rule is to confirm with ParaFendri's BC contact): closingAmount the
	 * sum of the payments sent; cashedReturnCount and cashedReturnAmount the session's returns refunded in cash
	 * (ReturnType.SIMPLE_RETURN) and the sum of their refunds. Business Central justifies closingAmount −
	 * cashedReturnAmount against the payments received.
	 */
	static void closingAmounts(ErpSessionDTO dto, List<ReturnHeader> returns) {
		BigDecimal paid = BigDecimal.ZERO;
		for (ErpClosingPaymentDTO payment : dto.getPayments()) {
			paid = paid.add(payment.getAmount());
		}
		dto.setClosingAmount(Quantities.roundAmount(paid.doubleValue()));
		List<ReturnHeader> cashed = returns.stream().filter(ret -> ret.getReturnType() == ReturnType.SIMPLE_RETURN)
				.collect(Collectors.toList());
		dto.setReturnCashedCount(cashed.size());
		dto.setReturnCashedAmount(Quantities.roundAmount(cashed.stream()
				.mapToDouble(ret -> ret.getTotalReturnAmount() == null ? 0.0 : ret.getTotalReturnAmount()).sum()));
	}

	private static String nameOf(UserAccount user) {
		if (user == null) {
			return null;
		}
		return notBlank(user.getFullName()) ? user.getFullName().trim() : blankToNull(user.getUsername());
	}

	private static boolean notBlank(String value) {
		return value != null && !value.trim().isEmpty();
	}

	private static String blankToNull(String value) {
		return notBlank(value) ? value.trim() : null;
	}

	/**
	 * Export session payments to ERP. PaymentHeader and PaymentLine records are
	 * already created by the async method after each ticket creation, so this
	 * method just syncs the existing records to ERP.
	 */
	@Transactional
	private void exportSessionPayments(CashierSession session) {
		LOGGER.info("Exporting payments for session: {}", session.getSessionNumber());

		// Get existing PaymentHeader records for this session
		// These should already exist from the async method that runs after ticket
		// creation
		List<PaymentHeader> existingHeaders = paymentHeaderRepository.findByCashierSession(session);

		if (existingHeaders.isEmpty()) {
			LOGGER.info("No payment headers found for session {} - nothing to sync", session.getSessionNumber());
			session.setSynchronizationStatus(SynchronizationStatus.TOTALLY_SYNCHED);
			cashierSessionRepository.save(session);
			return;
		}

		LOGGER.info("Found {} payment headers to sync for session {}", existingHeaders.size(),
				session.getSessionNumber());

		// Export payment headers
		for (PaymentHeader paymentHeader : existingHeaders) {
			// Skip if header is TOTALLY_SYNCHED - both header and lines are already synced
			if (paymentHeader.getSynchronizationStatus() == SynchronizationStatus.TOTALLY_SYNCHED) {
				LOGGER.info("Payment header {} is totally synched. Skipping header and line sync.",
						paymentHeader.getId());
				continue;
			}

			// Skip header sync if PARTIALLY_SYNCHED (header already synced, only lines need
			// checking)
			if (paymentHeader.getSynchronizationStatus() == SynchronizationStatus.PARTIALLY_SYNCHED) {
				LOGGER.info(
						"Payment header {} is partially synched (document number: {}). Skipping header sync, will check lines.",
						paymentHeader.getId(), paymentHeader.getErpNo());
				continue;
			}

			// Sync header if NOT_SYNCHED
			if (paymentHeader.getSynchronizationStatus() == SynchronizationStatus.NOT_SYNCHED) {
				try {
					ErpPaymentHeaderDTO headerDTO = new ErpPaymentHeaderDTO();
					headerDTO.setPaymentClass(paymentHeader.getPaymentClass());
					headerDTO.setPostDate(paymentHeader.getPostDate());

					ErpOperationResult result = synchronizationManager.pushPaymentHeader(headerDTO);

					if (result.isSuccess() && result.getExternalReference() != null) {
						paymentHeader.setErpNo(result.getExternalReference());
						paymentHeader.setSynchronizationStatus(SynchronizationStatus.PARTIALLY_SYNCHED);
						paymentHeaderRepository.save(paymentHeader);
						LOGGER.info(
								"Payment header {} exported to ERP with document number: {}. Status set to PARTIALLY_SYNCHED.",
								paymentHeader.getId(), result.getExternalReference());
					} else {
						LOGGER.error("Failed to export payment header {}: {}", paymentHeader.getId(),
								result.getMessage());
						// Continue with next header
					}
				} catch (Exception ex) {
					LOGGER.error("Failed to export payment header {}: {}", paymentHeader.getId(), ex.getMessage(), ex);
					// Continue with next header
				}
			}
		}

		// Export payment lines for synched headers (skip TOTALLY_SYNCHED headers)
		for (PaymentHeader paymentHeader : existingHeaders) {
			// Skip if header is TOTALLY_SYNCHED
			if (paymentHeader.getSynchronizationStatus() == SynchronizationStatus.TOTALLY_SYNCHED) {
				continue;
			}

			// Process lines for PARTIALLY_SYNCHED headers
			if (paymentHeader.getSynchronizationStatus() == SynchronizationStatus.PARTIALLY_SYNCHED) {
				List<PaymentLine> paymentLines = paymentLineRepository.findByPaymentHeader(paymentHeader);
				List<PaymentLine> unsynchedLines = paymentLines.stream()
						.filter(line -> !Boolean.TRUE.equals(line.getSynched())).collect(Collectors.toList());

				// Sync unsynched lines
				for (PaymentLine paymentLine : unsynchedLines) {
					try {
						ErpPaymentLineDTO lineDTO = new ErpPaymentLineDTO();
						lineDTO.setDocNo(paymentHeader.getErpNo());
						lineDTO.setCustNo(paymentLine.getCustNo());
						lineDTO.setAmount(BigDecimal.valueOf(paymentLine.getAmount()));
						lineDTO.setFenceNo(paymentLine.getFenceNo());
						lineDTO.setTicketNo(paymentLine.getTicketNo());
						lineDTO.setTitleNo(paymentLine.getTitleNumber());
						lineDTO.setDueDate(paymentLine.getDueDate());
						lineDTO.setDrawerName(paymentLine.getDrawerName());

						ErpOperationResult result = synchronizationManager.pushPaymentLine(paymentHeader.getErpNo(),
								lineDTO);

						if (result.isSuccess()) {
							paymentLine.setSynched(true);
							paymentLineRepository.save(paymentLine);

							// Mark all grouped payments synced; fall back to legacy single ref
						List<Payment> linkedPayments = paymentLine.getPayments();
						if (!linkedPayments.isEmpty()) {
							for (Payment p : linkedPayments) {
								p.setSynched(true);
								paymentRepository.save(p);
							}
						} else if (paymentLine.getPayment() != null) {
							paymentLine.getPayment().setSynched(true);
							paymentRepository.save(paymentLine.getPayment());
						}

							LOGGER.info("Payment line {} exported to ERP", paymentLine.getId());
						} else {
							LOGGER.error("Failed to export payment line {}: {}", paymentLine.getId(),
									result.getMessage());
							// Continue with next line
						}
					} catch (Exception ex) {
						LOGGER.error("Failed to export payment line {}: {}", paymentLine.getId(), ex.getMessage(), ex);
						// Continue with next line
					}
				}

				// After syncing lines, check if all lines are synched
				// If yes, update header status to TOTALLY_SYNCHED
				List<PaymentLine> allLines = paymentLineRepository.findByPaymentHeader(paymentHeader);
				boolean allLinesSynched = !allLines.isEmpty() && allLines.stream().allMatch(PaymentLine::getSynched);

				if (allLinesSynched
						&& paymentHeader.getSynchronizationStatus() != SynchronizationStatus.TOTALLY_SYNCHED) {
					paymentHeader.setSynchronizationStatus(SynchronizationStatus.TOTALLY_SYNCHED);
					paymentHeaderRepository.save(paymentHeader);
					LOGGER.info("Payment header {} is now TOTALLY_SYNCHED (all lines synced)", paymentHeader.getId());
				}
			}
		}

		// Check if all payment headers are TOTALLY_SYNCHED
		List<PaymentHeader> allHeaders = paymentHeaderRepository.findByCashierSession(session);
		boolean allHeadersTotallySynched = !allHeaders.isEmpty() && allHeaders.stream()
				.allMatch(header -> header.getSynchronizationStatus() == SynchronizationStatus.TOTALLY_SYNCHED);

		// If all payment headers are totally synced, mark session as totally synched
		if (allHeadersTotallySynched) {
			session.setSynchronizationStatus(SynchronizationStatus.TOTALLY_SYNCHED);
			cashierSessionRepository.save(session);
			LOGGER.info("Session {} fully synchronized (all payment headers are TOTALLY_SYNCHED)",
					session.getSessionNumber());
		} else {
			// Check if at least one header is synched (partially or totally)
			boolean hasSynchedHeaders = allHeaders.stream()
					.anyMatch(header -> header.getSynchronizationStatus() == SynchronizationStatus.PARTIALLY_SYNCHED
							|| header.getSynchronizationStatus() == SynchronizationStatus.TOTALLY_SYNCHED);

			if (hasSynchedHeaders) {
				session.setSynchronizationStatus(SynchronizationStatus.PARTIALLY_SYNCHED);
				cashierSessionRepository.save(session);
			}
			LOGGER.info("Session {} partially synchronized - some payment headers not yet totally synced",
					session.getSessionNumber());
		}
	}

	/**
	 * Async post-sale entry point: creates PaymentHeader/PaymentLine records for new
	 * payments after ticket creation. Non-fatal on failure (logs only). Delegates to
	 * {@link #createPaymentHeadersAndLines}.
	 */
	@Async("asyncExecutor")
	@Transactional
	public void createPaymentHeadersAndLinesAsync(List<Payment> payments, SalesHeader salesHeader) {
		try {
			createPaymentHeadersAndLines(payments, salesHeader);
		} catch (Exception ex) {
			LOGGER.error("Error creating payment headers and lines asynchronously: {}", ex.getMessage(), ex);
		}
	}

	/**
	 * Core creation logic shared by the async post-sale path and the rebuild path.
	 * Throws on failure so callers can roll back. The caller MUST hold a write lock
	 * on the cashier session (acquired here via {@link #lockSession}).
	 */
	private void createPaymentHeadersAndLines(List<Payment> payments, SalesHeader salesHeader) {
		if (payments == null || payments.isEmpty()) {
			LOGGER.debug("No payments provided to createPaymentHeadersAndLines");
			return;
		}

		// Get session from first payment
		CashierSession session = payments.get(0).getSalesHeader().getCashierSession();
		if (session == null) {
			LOGGER.warn("Cannot create payment headers/lines: session is null");
			return;
		}
		lockSession(session.getId());

			// 3.2.0, step 3b: only the methods sent to the ERP (PaymentMethod.sendToErp, which replaced the return
			// voucher's type test and ERP_SKIP_CHEQUE_PAYMENTS)
			List<Payment> paymentsToProcess = payments.stream()
					.filter(payment -> sentToErp(payment.getPaymentMethod()))
					.collect(Collectors.toList());

			if (paymentsToProcess.isEmpty()) {
				LOGGER.debug("No payments to process after filtering payments");
				return;
			}

			// Group payments by payment class
			Map<String, List<Payment>> paymentsByClass = paymentsToProcess.stream()
					.collect(Collectors.groupingBy(p -> p.getPaymentMethod().getCode()));

			LOGGER.info("Creating payment headers and lines asynchronously for {} payment classes in session {}",
					paymentsByClass.size(), session.getSessionNumber());

			// Process each payment class
			for (Map.Entry<String, List<Payment>> entry : paymentsByClass.entrySet()) {
				String paymentClass = entry.getKey();
				List<Payment> paymentGroup = entry.getValue();

				if (paymentGroup.isEmpty()) {
					continue;
				}

				// Check if PaymentHeader already exists for this payment class and session
				List<PaymentHeader> existingHeaders = paymentHeaderRepository.findByCashierSession(session);
				PaymentHeader paymentHeader = existingHeaders.stream()
						.filter(header -> paymentClass.equals(header.getPaymentClass())).findFirst().orElse(null);

				// Use first payment's date as postDate
				LocalDate postDate = paymentGroup.get(0).getPaymentDate().toLocalDate();

				// Determine payment type from first payment
				PaymentMethodType paymentType = paymentGroup.get(0).getPaymentMethod().getType();

				// Create PaymentHeader if it doesn't exist
				if (paymentHeader == null) {
					paymentHeader = new PaymentHeader();
					paymentHeader.setCashierSession(session);
					paymentHeader.setPaymentClass(paymentClass);
					paymentHeader.setPostDate(postDate);
					paymentHeader.setSynchronizationStatus(SynchronizationStatus.NOT_SYNCHED);
					paymentHeader = paymentHeaderRepository.save(paymentHeader);
					LOGGER.info("Created new payment header {} for payment class {}", paymentHeader.getId(),
							paymentClass);
				} else {
					// Update postDate if needed (use the latest date)
					if (postDate.isAfter(paymentHeader.getPostDate())) {
						paymentHeader.setPostDate(postDate);
						paymentHeaderRepository.save(paymentHeader);
					}
				}

				// Get existing payment lines for this header
				List<PaymentLine> existingLines = paymentLineRepository.findByPaymentHeader(paymentHeader);
				List<Long> existingPaymentIds = existingLines.stream().filter(line -> line.getPayment() != null)
						.map(line -> line.getPayment().getId()).collect(Collectors.toList());

				// Create PaymentLines for payments that don't have lines yet
				if (paymentType == PaymentMethodType.CLIENT_ESPECES) {
					// CLIENT_ESPECES: one line per customer, summed per customer
					List<Payment> newCashPayments = paymentGroup.stream()
							.filter(p -> !existingPaymentIds.contains(p.getId()))
							.collect(Collectors.toList());

					// Group new payments by customer code
					Map<String, List<Payment>> byCustomer = newCashPayments.stream()
							.filter(p -> p.getSalesHeader().getCustomer() != null)
							.collect(Collectors.groupingBy(
									p -> p.getSalesHeader().getCustomer().getCustomerCode()));

					for (Map.Entry<String, List<Payment>> custEntry : byCustomer.entrySet()) {
						String custNo = custEntry.getKey();
						List<Payment> custPayments = custEntry.getValue();

						double newAmount = custPayments.stream()
								.mapToDouble(p -> p.getTotalAmount() != null ? p.getTotalAmount() : 0.0).sum();
						double change = salesHeader.getChangeAmount() != null ? salesHeader.getChangeAmount() : 0.0;
						double adjustedAmount = (newAmount - change) > 0 ? (newAmount - change) : newAmount;

						// Look for an existing line for this customer in this header
						PaymentLine existingLine = existingLines.stream()
								.filter(line -> custNo.equals(line.getCustNo()))
								.findFirst().orElse(null);

						if (existingLine == null) {
							PaymentLine paymentLine = new PaymentLine();
							paymentLine.setPaymentHeader(paymentHeader);
							paymentLine.setPayment(custPayments.get(0));
							paymentLine.setCustNo(custNo);
							paymentLine.setAmount(adjustedAmount);
							paymentLine.setFenceNo(session.getSessionNumber());
							paymentLine.setTicketNo(custPayments.get(0).getSalesHeader().getSalesNumber());
							paymentLine.setTitleNumber(null);
							paymentLine.setDueDate(null);
							paymentLine.setDrawerName(null);
							paymentLine.setSynched(false);
							paymentLine.setPayments(new ArrayList<>(custPayments));
							paymentLineRepository.save(paymentLine);
							LOGGER.info("Created CLIENT_ESPECES line for customer {} amount {}", custNo, adjustedAmount);
						} else {
							existingLine.setAmount(existingLine.getAmount() + adjustedAmount);
							existingLine.setTicketNo(custPayments.get(custPayments.size() - 1).getSalesHeader().getSalesNumber());
							List<Long> alreadyLinked = existingLine.getPayments().stream()
									.map(Payment::getId).collect(Collectors.toList());
							custPayments.stream()
									.filter(p -> !alreadyLinked.contains(p.getId()))
									.forEach(existingLine.getPayments()::add);
							paymentLineRepository.save(existingLine);
							LOGGER.info("Updated CLIENT_ESPECES line for customer {} new total {}", custNo, existingLine.getAmount());
						}
					}

				} else {
					// Other payment classes: create one line per payment that doesn't have a line
					// yet
					for (Payment payment : paymentGroup) {
						// Skip if this payment already has a line
						if (existingPaymentIds.contains(payment.getId())) {
							continue;
						}

						SalesHeader ticket = payment.getSalesHeader();
						String custNo = ticket.getCustomer() != null ? ticket.getCustomer().getCustomerCode() : null;
						String fenceNo = session.getSessionNumber();
						String ticketNo = ticket.getSalesNumber();

						if (custNo != null) {
							PaymentLine paymentLine = new PaymentLine();
							paymentLine.setPaymentHeader(paymentHeader);
							paymentLine.setPayment(payment);
							paymentLine.setCustNo(custNo);
							paymentLine.setAmount(payment.getTotalAmount() != null ? payment.getTotalAmount() : 0.0);
							paymentLine.setFenceNo(fenceNo);
							paymentLine.setTicketNo(ticketNo);
							paymentLine.setTitleNumber(payment.getTitleNumber());
							paymentLine.setDueDate(payment.getDueDate());
							paymentLine.setDrawerName(payment.getDrawerName());
							paymentLine.setSynched(false);
							paymentLineRepository.save(paymentLine);
							LOGGER.info("Created payment line for payment {} (amount: {})", payment.getId(),
									payment.getTotalAmount());
						}
					}
				}
			}

		LOGGER.info("Successfully created payment headers and lines for session {}",
				session.getSessionNumber());
	}

	/**
	 * Acquire a pessimistic write lock on the session row to serialize all
	 * PaymentHeader/PaymentLine mutations for that session.
	 */
	private void lockSession(Long sessionId) {
		if (sessionId != null) {
			cashierSessionRepository.findByIdForUpdate(sessionId);
		}
	}

	/**
	 * Rebuild ALL PaymentHeader/PaymentLine rows for a session from the current
	 * Payment rows. Allowed only when nothing in the session has been synced to NAV
	 * (every header NOT_SYNCHED). Used after an admin changes a ticket's payment
	 * method, so the eventual NAV export reflects the new method exactly.
	 */
	@Transactional
	public void rebuildSessionPaymentRows(CashierSession session) {
		rebuildSessionPaymentRows(session, null);
	}

	/**
	 * 3.2.0, step 3b: a method's payments go to the ERP's payment export unless its "send to the ERP" is off; the return
	 * voucher never (also when its row says otherwise). Null is on.
	 */
	static boolean sentToErp(PaymentMethod method) {
		return method != null && method.getType() != PaymentMethodType.RETURN_VOUCHER
				&& !Boolean.FALSE.equals(method.getSendToErp());
	}

	/** 3.2.0, step 3b: a ticket paid apart from a table (splitAndPay) never gets export rows (open point). */
	static boolean isSplitTicket(SalesHeader sale) {
		return sale.getNotes() != null && sale.getNotes().startsWith("Split from ");
	}

	/**
	 * As {@link #rebuildSessionPaymentRows(CashierSession)}, the ticket whose payment method changed rebuilt too even when
	 * it had no rows before (3.2.0, step 3b: a ticket paid only with a method not sent to the ERP, changed to one that
	 * is, was lost before), unless it is a split ticket.
	 */
	@Transactional
	public void rebuildSessionPaymentRows(CashierSession session, SalesHeader changedTicket) {
		if (session == null) {
			return;
		}
		lockSession(session.getId());

		List<PaymentHeader> headers = paymentHeaderRepository.findByCashierSession(session);
		boolean anySynced = headers.stream()
				.anyMatch(h -> h.getSynchronizationStatus() != SynchronizationStatus.NOT_SYNCHED);
		if (anySynced) {
			throw new IllegalStateException("Cannot rebuild payment rows: session " + session.getSessionNumber()
					+ " already has payment headers synchronized with the ERP");
		}

		// Capture which sales currently HAVE export rows, BEFORE deleting. The rebuild must
		// reproduce EXACTLY this set — only the sales the normal post-sale creator processed.
		// In particular split-bill tickets (splitAndPay) never get export rows, so they must
		// NOT be synthesized here or the NAV payment export would be inflated.
		Set<Long> exportedSaleIds = new HashSet<>();
		for (PaymentHeader header : headers) {
			List<PaymentLine> lines = paymentLineRepository.findByPaymentHeader(header);
			for (PaymentLine line : lines) {
				for (Payment p : line.getPayments()) {
					if (p.getSalesHeader() != null) {
						exportedSaleIds.add(p.getSalesHeader().getId());
					}
				}
				if (line.getPayment() != null && line.getPayment().getSalesHeader() != null) {
					exportedSaleIds.add(line.getPayment().getSalesHeader().getId());
				}
			}
			if (!lines.isEmpty()) {
				paymentLineRepository.deleteAll(lines);
			}
		}
		if (changedTicket != null && changedTicket.getId() != null && !isSplitTicket(changedTicket)) {
			exportedSaleIds.add(changedTicket.getId());
		}
		paymentLineRepository.flush();
		if (!headers.isEmpty()) {
			paymentHeaderRepository.deleteAll(headers);
			paymentHeaderRepository.flush();
		}

		// Regenerate from current payments, sale by sale (reuses the exact creation logic),
		// restricted to the sales that previously had export rows.
		List<SalesHeader> sales = salesHeaderRepository.findByCashierSession(session).stream()
				.filter(s -> s.getStatus() == TransactionStatus.COMPLETED)
				.filter(s -> exportedSaleIds.contains(s.getId()))
				.collect(Collectors.toList());
		for (SalesHeader sale : sales) {
			List<Payment> salePayments = paymentRepository.findBySalesHeader(sale);
			if (!salePayments.isEmpty()) {
				createPaymentHeadersAndLines(salePayments, sale);
			}
		}
		LOGGER.info("Rebuilt payment headers/lines for session {} ({} completed sales)",
				session.getSessionNumber(), sales.size());
	}

	/**
	 * The payment method change of one ticket (3.6.0 test round of 2026-12-05; it called the full rebuild above, 16 s
	 * on a session of 148 sales: each sale a pass through the database). The same result as
	 * {@link #rebuildSessionPaymentRows(CashierSession, SalesHeader)}, row by row, written only where it differs:
	 * <ul>
	 * <li>the same rule: refused (IllegalStateException) once a header of the session is synchronised, nothing written;
	 * the same sales: the completed ones that had rows, and the changed ticket unless it is a split ticket;</li>
	 * <li>the rows of the whole session computed in memory, in one pass ({@link PaymentRowsPlan}): a cash class
	 * (CLIENT_ESPECES) is one line per customer, the session's total, so a ticket's change moves a total; the other
	 * classes are one line per payment;</li>
	 * <li>a class whose rows in the database are already these rows is left as it is; the others (in practice the classes
	 * the ticket's payments were and are in) are deleted and written again, as the full rebuild writes them.</li>
	 * </ul>
	 * The reads: the session's sales, its payments and the lines of its headers, each in one query per header at most.
	 */
	@Transactional
	public void rebuildPaymentRowsForTicket(CashierSession session, SalesHeader changedTicket) {
		if (session == null) {
			return;
		}
		lockSession(session.getId());

		List<PaymentHeader> headers = paymentHeaderRepository.findByCashierSession(session);
		boolean anySynced = headers.stream()
				.anyMatch(h -> h.getSynchronizationStatus() != SynchronizationStatus.NOT_SYNCHED);
		if (anySynced) {
			throw new IllegalStateException("Cannot rebuild payment rows: session " + session.getSessionNumber()
					+ " already has payment headers synchronized with the ERP");
		}

		// The sales and their payments first, in one query each (the lines' payments then come from memory)
		List<SalesHeader> sessionSales = salesHeaderRepository.findByCashierSession(session);
		List<TransactionStatus> notCompleted = java.util.Arrays.stream(TransactionStatus.values())
				.filter(status -> status != TransactionStatus.COMPLETED).collect(Collectors.toList());
		Map<Long, List<Payment>> paymentsBySale = paymentRepository.findByCashierSession(session, notCompleted).stream()
				.filter(p -> p.getSalesHeader() != null && p.getSalesHeader().getId() != null)
				.sorted(java.util.Comparator.comparing(Payment::getId))
				.collect(Collectors.groupingBy(p -> p.getSalesHeader().getId(), java.util.LinkedHashMap::new,
						Collectors.toList()));

		// The sales that have rows now (the full rebuild's set), from the lines of every header
		Map<PaymentHeader, List<PaymentLine>> linesOf = new java.util.HashMap<>();
		Set<Long> exportedSaleIds = new HashSet<>();
		for (PaymentHeader header : headers) {
			List<PaymentLine> lines = paymentLineRepository.findByPaymentHeader(header);
			linesOf.put(header, lines);
			for (PaymentLine line : lines) {
				for (Payment p : line.getPayments()) {
					if (p.getSalesHeader() != null) {
						exportedSaleIds.add(p.getSalesHeader().getId());
					}
				}
				if (line.getPayment() != null && line.getPayment().getSalesHeader() != null) {
					exportedSaleIds.add(line.getPayment().getSalesHeader().getId());
				}
			}
		}
		if (changedTicket != null && changedTicket.getId() != null && !isSplitTicket(changedTicket)) {
			exportedSaleIds.add(changedTicket.getId());
		}
		List<SalesHeader> sales = sessionSales.stream()
				.filter(s -> s.getStatus() == TransactionStatus.COMPLETED)
				.filter(s -> exportedSaleIds.contains(s.getId()))
				.collect(Collectors.toList());
		Map<String, PaymentRowsPlan.Header> plan = PaymentRowsPlan.of(sales, paymentsBySale, session.getSessionNumber());

		// Only the classes whose rows differ: deleted first, then written as planned
		Map<String, List<PaymentHeader>> existingByClass = headers.stream().collect(Collectors.groupingBy(
				h -> String.valueOf(h.getPaymentClass()), java.util.LinkedHashMap::new, Collectors.toList()));
		Set<String> classes = new LinkedHashSet<>(existingByClass.keySet());
		classes.addAll(plan.keySet());
		List<String> rewritten = new ArrayList<>();
		for (String paymentClass : classes) {
			List<PaymentHeader> existing = existingByClass.getOrDefault(paymentClass, new ArrayList<>());
			if (!PaymentRowsPlan.same(existing, linesOf, plan.get(paymentClass))) {
				rewritten.add(paymentClass);
			}
		}
		for (String paymentClass : rewritten) {
			for (PaymentHeader header : existingByClass.getOrDefault(paymentClass, new ArrayList<>())) {
				List<PaymentLine> lines = linesOf.getOrDefault(header, new ArrayList<>());
				if (!lines.isEmpty()) {
					paymentLineRepository.deleteAll(lines);
				}
			}
		}
		paymentLineRepository.flush();
		List<PaymentHeader> oldHeaders = rewritten.stream()
				.flatMap(c -> existingByClass.getOrDefault(c, new ArrayList<>()).stream()).collect(Collectors.toList());
		if (!oldHeaders.isEmpty()) {
			paymentHeaderRepository.deleteAll(oldHeaders);
			paymentHeaderRepository.flush();
		}
		for (String paymentClass : rewritten) {
			PaymentRowsPlan.Header planned = plan.get(paymentClass);
			if (planned == null) {
				continue;
			}
			PaymentHeader header = paymentHeaderRepository.save(PaymentRowsPlan.newHeader(planned, session));
			for (PaymentRowsPlan.Line line : planned.lines) {
				paymentLineRepository.save(PaymentRowsPlan.newLine(line, header));
			}
		}
		LOGGER.info("Payment rows of session {} after the change of ticket {}: {} completed sales computed, classes "
				+ "written again {} (of {})", session.getSessionNumber(),
				changedTicket != null ? changedTicket.getSalesNumber() : null, sales.size(), rewritten, classes.size());
	}

	/**
	 * Convert CashierSession to ErpSessionDTO
	 */
	private ErpSessionDTO toErpSessionDTO(CashierSession session) {
		ErpSessionDTO dto = new ErpSessionDTO();
		dto.setSessionNumber(session.getSessionNumber());

		// Set location from GeneralSetup (for NAV export)
		String locationCode = generalSetupService.findValueByCode("DEFAULT_LOCATION");
		if (locationCode != null) {
			dto.setLocationCode(locationCode);
		}

		// Calculate ticket count (excluding PENDING and CANCELLED)
		List<SalesHeader> allSales = salesHeaderRepository.findByCashierSession(session);
		List<SalesHeader> sales = allSales.stream().filter(sale -> sale.getStatus() != TransactionStatus.PENDING
				&& sale.getStatus() != TransactionStatus.CANCELLED).toList();
		dto.setTicketCount(sales.size());
		dto.setClosingAmount(sales.stream().mapToDouble(s -> s.getTotalAmount()).sum());

		// Calculate return count (simple returns only - cash refunds)
		List<ReturnHeader> returns = returnHeaderRepository.findByCashierSession(session);
//		List<ReturnHeader> simpleReturns = returns.stream()
//				.filter(ret -> ret.getReturnType() == ReturnType.SIMPLE_RETURN).toList();
		dto.setReturnCount(returns.size());

		// Calculate voucher redemptions (payments of type RETURN_VOUCHER)
		List<Payment> voucherPayments = sales.stream()
				.flatMap(sale -> paymentRepository.findBySalesHeader(sale).stream())
				.filter(payment -> payment.getPaymentMethod() != null
						&& payment.getPaymentMethod().getType() == PaymentMethodType.RETURN_VOUCHER)
				.toList();

		dto.setReturnCashedCount(voucherPayments.size());

		Double returnCashedAmount = voucherPayments.stream()
				.mapToDouble(p -> p.getTotalAmount() != null ? p.getTotalAmount() : 0.0).sum();
		dto.setReturnCashedAmount(returnCashedAmount);

		return dto;

	}

}
