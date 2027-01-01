package com.digithink.zsretail.store.controller;

import java.util.HashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.controller._BaseController;
import com.digithink.zsretail.core.exception.LoyaltyRedeemRefusal;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.repository.PaymentRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.store.dto.ChangePaymentMethodRequestDTO;
import com.digithink.zsretail.store.dto.ConventionPriceInfoDTO;
import com.digithink.zsretail.store.dto.PrepareInvoiceRequestDTO;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.dto.SplitBillRequestDTO;
import com.digithink.zsretail.store.exception.ConventionSaleRefusal;
import com.digithink.zsretail.store.exception.ExchangeRefusal;
import com.digithink.zsretail.store.exception.ItemDiscountChangedRefusal;
import com.digithink.zsretail.store.exception.MemberSaleRefusal;
import com.digithink.zsretail.store.exception.TillRightRequiredException;
import com.digithink.zsretail.store.service.SalesHeaderService;
import com.digithink.zsretail.store.service.SessionReportService;
import com.digithink.zsretail.store.service.TicketsHistoryExport;
import com.digithink.zsretail.core.security.ApiRightsGuard;
import com.digithink.zsretail.core.utils.ExportLimit;
import com.digithink.zsretail.store.posmachine.service.SessionPosMachineService;

import lombok.extern.log4j.Log4j2;

@RestController
@RequestMapping("sales-header")
@Log4j2
public class SalesHeaderAPI extends _BaseController<SalesHeader, Long, SalesHeaderService> {

	/** 3.1.2: the right to see the unit costs of the ticket lines (the admin ticket detail). */
	public static final String MARGINS_PERMISSION = "read:admin-margins";

	/** The right of the Tickets history page. */
	static final String HISTORY_PERMISSION = "read:tickets-history";

	/** 3.4.0, event log step 3: a request refused 403 TILL_RIGHT_REQUIRED writes TILL_RIGHT_REFUSED. */
	@Autowired(required = false)
	private com.digithink.zsretail.store.eventlog.TillEvents tillEvents;

	@Autowired
	private CurrentUserProvider currentUserProvider;

	/** 3.6.0: "invoice now" (ParaFendri step 3). */
	@Autowired
	private com.digithink.zsretail.store.erp.service.InvoiceNowService invoiceNowService;

	/** 3.6.0: the ERP's invoice as a PDF (ParaFendri step 3 part 2). */
	@Autowired
	private com.digithink.zsretail.store.erp.service.ErpInvoicePdfService erpInvoicePdfService;

	@Autowired
	private SalesLineRepository salesLineRepository;

	@Autowired
	private PaymentRepository paymentRepository;

	/** 3.7.0, exchange part 1d: the receipt's block of an exchange's new ticket (absent in tests built by hand). */
	@Autowired(required = false)
	private com.digithink.zsretail.store.service.ExchangeTicketInfo exchangeTicketInfo;

	@Autowired
	private TicketsHistoryExport ticketsHistoryExport;

	/** 3.2.0, POS machines step 2: the POS machine of each ticket's session (the history's column). */
	@Autowired
	private SessionPosMachineService sessionPosMachineService;

	/** 3.7.0, sellers B5: the sellers' code and name on the lines read back (absent only in tests built by hand). */
	@Autowired(required = false)
	private com.digithink.zsretail.store.seller.service.SellerNames sellerNames;

	/** A ticket's lines as stored, each with its seller's code and name (3.7.0, sellers B5). */
	private java.util.List<SalesLine> linesOf(SalesHeader ticket) {
		java.util.List<SalesLine> lines = salesLineRepository.findBySalesHeader(ticket);
		return sellerNames == null ? lines : sellerNames.fill(lines);
	}

	/** 3.7.0, exchange part 3g: the vouchers of a ticket for its prints (the issuing store, the "reste" slip). */
	@Autowired(required = false)
	private com.digithink.zsretail.store.service.SaleVouchers saleVouchers;

	/** 3.6.0, conventions step 3, part C1: the held tickets' cards, put back by the till on recall. */
	@Autowired
	private com.digithink.zsretail.store.service.ConventionResolver conventionResolver;

	/**
	 * Change the payment method of a single payment on a completed ticket, without
	 * changing amounts. Admin only; allowed while the ticket's session is not yet
	 * synchronized with NAV. See {@link SalesHeaderService#changePaymentMethod}.
	 */
	@PostMapping("/{id}/change-payment-method")
	public ResponseEntity<?> changePaymentMethod(@PathVariable Long id,
			@RequestBody ChangePaymentMethodRequestDTO request) {
		try {
			log.info("SalesHeaderAPI::changePaymentMethod: " + id);
			UserAccount currentUser = currentUserProvider.getCurrentUser();
			Payment updated = service.changePaymentMethod(id, request, currentUser);
			Map<String, Object> response = new HashMap<>();
			response.put("paymentId", updated.getId());
			response.put("paymentMethodId",
					updated.getPaymentMethod() != null ? updated.getPaymentMethod().getId() : null);
			response.put("paymentMethodName",
					updated.getPaymentMethod() != null ? updated.getPaymentMethod().getName() : null);
			response.put("totalAmount", updated.getTotalAmount());
			return ResponseEntity.ok(response);
		} catch (ConventionSaleRefusal e) { // 3.6.0 (ZEN): a method the ticket's convention does not accept; nothing written
			log.warn("SalesHeaderAPI::changePaymentMethod: convention refusal {}: {}", e.getCode(), e.getMessage());
			return ResponseEntity.status(e.status()).body(e.body());
		} catch (ExchangeRefusal e) { // 3.7.0, exchange part 1d: the credit row stays the credit
			log.warn("SalesHeaderAPI::changePaymentMethod: exchange refusal {}: {}", e.getCode(), e.getMessage());
			return ResponseEntity.status(e.getStatus()).body(e.body());
		} catch (IllegalArgumentException e) {
			log.error("SalesHeaderAPI::changePaymentMethod: " + e.getMessage(), e);
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (IllegalStateException e) {
			log.error("SalesHeaderAPI::changePaymentMethod (conflict): " + e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.CONFLICT).body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			log.error("SalesHeaderAPI::changePaymentMethod:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * Process complete sale (header + lines + payment + ticket)
	 */
	@PostMapping("/process-sale")
	public ResponseEntity<?> processSale(@RequestBody ProcessSaleRequestDTO request) {
		try {
			log.info("SalesHeaderAPI::processSale");
			UserAccount currentUser = currentUserProvider.getCurrentUser();

			// Validate request
			if (request.getLines() == null || request.getLines().isEmpty()) {
				return ResponseEntity.badRequest().body(createErrorResponse("Sale must have at least one item"));
			}

			// 3.11.0: none only for a ticket paid with loyalty points
			if (request.getPayments() == null
					|| request.getPayments().isEmpty() && !SalesHeaderService.paidWithPointsOnly(request)) {
				return ResponseEntity.badRequest().body(createErrorResponse("At least one payment method is required"));
			}

			// Validate each payment entry
			for (ProcessSaleRequestDTO.PaymentDTO payment : request.getPayments()) {
				if (payment.getPaymentMethodId() == null) {
					return ResponseEntity.badRequest()
							.body(createErrorResponse("Payment method is required for all payments"));
				}
				// 3.2.0, step 4: scanned tickets come with their barcodes and no amount (the service counts them)
				boolean scannedTickets = payment.getBarcodes() != null && !payment.getBarcodes().isEmpty();
				if (!scannedTickets && (payment.getAmount() == null || payment.getAmount() <= 0)) {
					return ResponseEntity.badRequest()
							.body(createErrorResponse("Payment amount must be greater than 0"));
				}
			}

			SalesHeader salesHeader = service.processCompleteSale(request, currentUser);
			return ResponseEntity.ok(saleAnswer(salesHeader));

		} catch (ExchangeRefusal e) { // 3.7.0, exchange 3d + 3e: a voucher refused by the head office, nothing written
			log.warn("SalesHeaderAPI::processSale: voucher refusal {}: {}", e.getCode(), e.getMessage());
			return ResponseEntity.status(e.getStatus()).body(e.body());
		} catch (com.digithink.zsretail.core.seller.SellerRefusal e) { // 3.7.0, sellers B4: {error, code, params}, nothing written
			log.warn("SalesHeaderAPI: seller refusal {}: {}", e.getCode(), e.getMessage());
			return ResponseEntity.status(e.getStatus()).body(e.body());
		} catch (ConventionSaleRefusal e) { // 3.6.0, B3: {error, code, params}, nothing written
			log.warn("SalesHeaderAPI: convention refusal {}: {}", e.getCode(), e.getMessage());
			return ResponseEntity.status(e.status()).body(e.body());
		} catch (MemberSaleRefusal e) { // 3.10.0, B4: {error, code, params}, nothing written
			log.warn("SalesHeaderAPI::processSale: member price refusal {}: {}", e.getCode(), e.getMessage());
			if (tillEvents != null) tillEvents.memberPriceRefused(e, "Vente", request.getCartId());
			return ResponseEntity.status(MemberSaleRefusal.STATUS).body(e.body());
		} catch (ItemDiscountChangedRefusal e) { // 3.12.0: {error, code, params}, nothing written
			log.warn("SalesHeaderAPI::processSale: item discount refusal: {} {}", e.getMessage(), e.getParams());
			if (tillEvents != null) tillEvents.itemDiscountRefused(e, "Vente", request.getCartId());
			return ResponseEntity.status(ItemDiscountChangedRefusal.STATUS).body(e.body());
		} catch (TillRightRequiredException e) {
			log.warn("SalesHeaderAPI::processSale:till right required: " + e.getMessage());
			if (tillEvents != null) tillEvents.tillRightRefused(e, "Vente");
			return e.response();
		} catch (LoyaltyRedeemRefusal e) { // 3.6.0, loyalty rule D: {error, code, params}, nothing written
			log.warn("SalesHeaderAPI::processSale: loyalty refusal {}: {}", e.getCode(), e.getMessage());
			return ResponseEntity.badRequest().body(e.body());
		} catch (IllegalArgumentException e) {
			log.error("SalesHeaderAPI::processSale:validation error: " + e.getMessage(), e);
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (com.digithink.zsretail.core.exception.InsufficientStockException e) {
			log.warn("SalesHeaderAPI::processSale:insufficient stock: itemId={}", e.getItemId());
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (IllegalStateException e) {
			log.error("SalesHeaderAPI::processSale:state error: " + e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.CONFLICT).body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			log.error("SalesHeaderAPI::processSale:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * The answer of process-sale: the ticket as saved, its lines (with their sellers), its payments, the loyalty points,
	 * the convention, the VAT by rate. 3.7.0, exchange part 1b: also the new ticket of POST /exchange (ExchangeAPI).
	 */
	public Map<String, Object> saleAnswer(SalesHeader salesHeader) {
		// Fetch full sale data including lines and payments for receipt printing
		java.util.List<SalesLine> salesLines = linesOf(salesHeader);
		java.util.List<Payment> payments = paymentRepository.findBySalesHeader(salesHeader);

		// Create response map with all sale data
		Map<String, Object> saleResponse = new HashMap<>();
		saleResponse.put("id", salesHeader.getId());
		saleResponse.put("salesNumber", salesHeader.getSalesNumber());
		saleResponse.put("salesDate", salesHeader.getSalesDate());
		saleResponse.put("subtotal", salesHeader.getSubtotal());
		saleResponse.put("taxAmount", salesHeader.getTaxAmount());
		saleResponse.put("discountAmount", salesHeader.getDiscountAmount());
		saleResponse.put("discountPercentage", salesHeader.getDiscountPercentage());
		saleResponse.put("totalAmount", salesHeader.getTotalAmount());
		saleResponse.put("paidAmount", salesHeader.getPaidAmount());
		saleResponse.put("changeAmount", salesHeader.getChangeAmount());
		saleResponse.put("notes", salesHeader.getNotes());
		saleResponse.put("status", salesHeader.getStatus());
		saleResponse.put("createdByUser", salesHeader.getCreatedByUser());
		saleResponse.put("cashierSession", salesHeader.getCashierSession());
		saleResponse.put("customer", salesHeader.getCustomer());
		saleResponse.put("salesLines", salesLines);
		saleResponse.put("paymentHeaders", payments);
		if (saleVouchers != null) saleVouchers.put(saleResponse, salesHeader, payments, true); // 3.7.0, part 3g
		saleResponse.put("loyaltyMember", salesHeader.getLoyaltyMember());
		saleResponse.put("loyaltyPointsEarned", salesHeader.getLoyaltyPointsEarned());
		saleResponse.put("loyaltyPointsRedeemed", salesHeader.getLoyaltyPointsRedeemed());
		saleResponse.put("loyaltyDeductionAmount", salesHeader.getLoyaltyDeductionAmount());
		putConvention(saleResponse, salesHeader); // 3.6.0 C5: the receipt's convention (absent without a card)
		putExchange(saleResponse, salesHeader); // 3.7.0, exchange part 1d: the block "Articles retournés"
		// 3.5.0, ticket templates step 2: the VAT by rate, for the block "TVA par taux"
		saleResponse.put("vatLines", SessionReportService.ticketVatLines(salesHeader, salesLines));
		return saleResponse;
	}

	/**
	 * Save a pending sale (without payments)
	 */
	@PostMapping("/save-pending")
	public ResponseEntity<?> savePendingSale(@RequestBody ProcessSaleRequestDTO request) {
		try {
			log.info("SalesHeaderAPI::savePendingSale");
			UserAccount currentUser = currentUserProvider.getCurrentUser();

			// Validate request
			if (request.getLines() == null || request.getLines().isEmpty()) {
				return ResponseEntity.badRequest().body(createErrorResponse("Sale must have at least one item"));
			}

			SalesHeader salesHeader = service.savePendingSale(request, currentUser);

			// Fetch sales lines for response
			java.util.List<SalesLine> salesLines = linesOf(salesHeader);

			// Create response map
			Map<String, Object> saleResponse = new HashMap<>();
			saleResponse.put("id", salesHeader.getId());
			saleResponse.put("salesNumber", salesHeader.getSalesNumber());
			saleResponse.put("salesDate", salesHeader.getSalesDate());
			saleResponse.put("subtotal", salesHeader.getSubtotal());
			saleResponse.put("taxAmount", salesHeader.getTaxAmount());
			saleResponse.put("discountAmount", salesHeader.getDiscountAmount());
			saleResponse.put("discountPercentage", salesHeader.getDiscountPercentage());
			saleResponse.put("totalAmount", salesHeader.getTotalAmount());
			saleResponse.put("status", salesHeader.getStatus());
			saleResponse.put("notes", salesHeader.getNotes());
			saleResponse.put("createdByUser", salesHeader.getCreatedByUser());
			saleResponse.put("cashierSession", salesHeader.getCashierSession());
			saleResponse.put("customer", salesHeader.getCustomer());
			saleResponse.put("salesLines", salesLines);

			return ResponseEntity.ok(saleResponse);

		} catch (com.digithink.zsretail.store.pendingticket.PendingTicketsRefusal e) { // 3.9.1: {error, code, params}, nothing written
			log.warn("SalesHeaderAPI::savePendingSale: refused {}: {}", e.getCode(), e.getMessage());
			return ResponseEntity.status(HttpStatus.CONFLICT).body(e.body());
		} catch (com.digithink.zsretail.core.seller.SellerRefusal e) { // 3.7.0, sellers B4: {error, code, params}, nothing written
			log.warn("SalesHeaderAPI: seller refusal {}: {}", e.getCode(), e.getMessage());
			return ResponseEntity.status(e.getStatus()).body(e.body());
		} catch (ConventionSaleRefusal e) { // 3.6.0, B3: {error, code, params}, nothing written
			log.warn("SalesHeaderAPI: convention refusal {}: {}", e.getCode(), e.getMessage());
			return ResponseEntity.status(e.status()).body(e.body());
		} catch (MemberSaleRefusal e) { // 3.10.0, B4: {error, code, params}, nothing written
			log.warn("SalesHeaderAPI::savePendingSale: member price refusal {}: {}", e.getCode(), e.getMessage());
			if (tillEvents != null) tillEvents.memberPriceRefused(e, "Mise en attente", request.getCartId());
			return ResponseEntity.status(MemberSaleRefusal.STATUS).body(e.body());
		} catch (ItemDiscountChangedRefusal e) { // 3.12.0: {error, code, params}, nothing written
			log.warn("SalesHeaderAPI::savePendingSale: item discount refusal: {} {}", e.getMessage(), e.getParams());
			if (tillEvents != null) tillEvents.itemDiscountRefused(e, "Mise en attente", request.getCartId());
			return ResponseEntity.status(ItemDiscountChangedRefusal.STATUS).body(e.body());
		} catch (TillRightRequiredException e) {
			log.warn("SalesHeaderAPI::savePendingSale:till right required: " + e.getMessage());
			if (tillEvents != null) tillEvents.tillRightRefused(e, "Mise en attente");
			return e.response();
		} catch (IllegalArgumentException e) {
			log.error("SalesHeaderAPI::savePendingSale:validation error: " + e.getMessage(), e);
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (IllegalStateException e) {
			log.error("SalesHeaderAPI::savePendingSale:state error: " + e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.CONFLICT).body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			log.error("SalesHeaderAPI::savePendingSale:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * Get pending sales for current session
	 */
	@GetMapping("/pending-sales")
	public ResponseEntity<?> getPendingSales() {
		try {
			log.info("SalesHeaderAPI::getPendingSales");
			UserAccount currentUser = currentUserProvider.getCurrentUser();

			// Get current session - if no session, return empty list (session might be
			// closed)
			java.util.Optional<com.digithink.zsretail.core.model.CashierSession> currentSessionOpt = service
					.getCurrentCashierSession(currentUser);

			if (!currentSessionOpt.isPresent()) {
				// No open session - return empty list (this is normal after closing a session)
				log.info("SalesHeaderAPI::getPendingSales: No open session found, returning empty list");
				return ResponseEntity.ok(new java.util.ArrayList<>());
			}

			com.digithink.zsretail.core.model.CashierSession currentSession = currentSessionOpt.get();

			// Get pending sales
			java.util.List<SalesHeader> pendingSales = service.getPendingSalesForSession(currentSession);

			// Sort by sales date descending (newest first)
			pendingSales.sort((s1, s2) -> {
				if (s1.getSalesDate() == null && s2.getSalesDate() == null)
					return 0;
				if (s1.getSalesDate() == null)
					return 1;
				if (s2.getSalesDate() == null)
					return -1;
				return s2.getSalesDate().compareTo(s1.getSalesDate()); // Descending order
			});

			// Fetch sales lines for each pending sale
			Map<Long, ConventionPriceInfoDTO> heldCards = heldCards(pendingSales);
			java.util.List<Map<String, Object>> result = new java.util.ArrayList<>();
			for (SalesHeader sale : pendingSales) {
				java.util.List<SalesLine> salesLines = linesOf(sale);

				Map<String, Object> saleMap = new HashMap<>();
				saleMap.put("id", sale.getId());
				saleMap.put("salesNumber", sale.getSalesNumber());
				saleMap.put("salesDate", sale.getSalesDate());
				saleMap.put("subtotal", sale.getSubtotal());
				saleMap.put("taxAmount", sale.getTaxAmount());
				saleMap.put("discountAmount", sale.getDiscountAmount());
				// 3.1.1: MANUAL or PROMOTION; a header discount from the cart's offer is not shown again as a "Remise"
				// when the till takes the ticket back (the cart pass works the offer out again)
				saleMap.put("discountSource", sale.getDiscountSource());
				saleMap.put("totalAmount", sale.getTotalAmount());
				saleMap.put("status", sale.getStatus());
				saleMap.put("notes", sale.getNotes());
				saleMap.put("createdByUser", sale.getCreatedByUser());
				saleMap.put("customer", sale.getCustomer());
				saleMap.put("salesLines", salesLines);
				putHeldCard(saleMap, sale, heldCards);
				putHeldMember(saleMap, sale);
				putHeldCodes(saleMap, sale);

				result.add(saleMap);
			}

			return ResponseEntity.ok(result);
		} catch (Exception e) {
			log.error("SalesHeaderAPI::getPendingSales:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * Get full table ticket data for current session (table management mode).
	 * Returns all PENDING tickets that have a tableNumber set, with their sales
	 * lines. Used by the table grid to restore cart when clicking an occupied
	 * table.
	 */
	@GetMapping("/table-tickets")
	public ResponseEntity<?> getTableTickets() {
		try {
			log.info("SalesHeaderAPI::getTableTickets");
			UserAccount currentUser = currentUserProvider.getCurrentUser();

			java.util.Optional<com.digithink.zsretail.core.model.CashierSession> currentSessionOpt = service
					.getCurrentCashierSession(currentUser);
			if (!currentSessionOpt.isPresent()) {
				return ResponseEntity.ok(new java.util.ArrayList<>());
			}

			java.util.List<SalesHeader> tableTickets = service.getTableTicketsForSession(currentSessionOpt.get());

			Map<Long, ConventionPriceInfoDTO> heldCards = heldCards(tableTickets);
			java.util.List<Map<String, Object>> result = new java.util.ArrayList<>();
			for (SalesHeader sale : tableTickets) {
				java.util.List<SalesLine> salesLines = linesOf(sale);

				Map<String, Object> saleMap = new HashMap<>();
				saleMap.put("id", sale.getId());
				saleMap.put("salesNumber", sale.getSalesNumber());
				saleMap.put("salesDate", sale.getSalesDate());
				saleMap.put("tableNumber", sale.getTableNumber());
				saleMap.put("subtotal", sale.getSubtotal());
				saleMap.put("taxAmount", sale.getTaxAmount());
				saleMap.put("discountAmount", sale.getDiscountAmount());
				saleMap.put("discountPercentage", sale.getDiscountPercentage());
				saleMap.put("totalAmount", sale.getTotalAmount());
				saleMap.put("customer", sale.getCustomer());
				saleMap.put("salesLines", salesLines);
				putHeldCard(saleMap, sale, heldCards);
				putHeldMember(saleMap, sale);
				putHeldCodes(saleMap, sale);
				// 3.6.0, conventions C4: a table ticket with a card tells its parts already paid apart (the till locks its card)
				if (saleMap.containsKey("conventionCardNumber")) {
					saleMap.put("splitPartsPaid", service.splitPartsPaid(sale));
				}
				result.add(saleMap);
			}
			return ResponseEntity.ok(result);
		} catch (Exception e) {
			log.error("SalesHeaderAPI::getTableTickets:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * 3.6.0, conventions step 3, part C1: the cards of the held tickets listed (pending-sales, table-tickets), read in
	 * one query; none, and no query, with the module off or when no ticket has a card.
	 */
	private Map<Long, ConventionPriceInfoDTO> heldCards(java.util.List<SalesHeader> tickets) {
		java.util.List<Long> ids = new java.util.ArrayList<>();
		for (SalesHeader ticket : tickets) {
			if (ticket.getConventionCardId() != null) {
				ids.add(ticket.getConventionCardId());
			}
		}
		return ids.isEmpty() ? java.util.Collections.emptyMap() : conventionResolver.heldCards(ids);
	}

	/** 3.7.0, exchange part 1d: an exchange's new ticket carries its block "Articles retournés" (nothing else). */
	private void putExchange(Map<String, Object> answer, SalesHeader ticket) {
		if (exchangeTicketInfo != null) {
			exchangeTicketInfo.put(answer, ticket);
		}
	}

	/**
	 * 3.6.0, conventions C5: a sold ticket's convention for its receipt, its reprint and the history: conventionName and
	 * conventionCardMasked (the card number partly hidden, never the whole number). Nothing, and no query, for a ticket
	 * without a card: its answer as before. Read whatever the module's switch (a ticket sold with a card keeps it).
	 */
	private void putConvention(Map<String, Object> answer, SalesHeader ticket) {
		if (ticket == null || ticket.getConventionCardId() == null || conventionResolver == null) {
			return;
		}
		conventionResolver.putTicketConvention(answer, ticket.getConventionCardId());
	}

	/**
	 * C1: a held ticket's card for the till to put back on recall (it checks the card again then):
	 * conventionCardNumber, conventionCode, conventionName; nothing without a card (or with the module off).
	 */
	static void putHeldCard(Map<String, Object> saleMap, SalesHeader sale, Map<Long, ConventionPriceInfoDTO> heldCards) {
		ConventionPriceInfoDTO card = sale.getConventionCardId() == null ? null : heldCards.get(sale.getConventionCardId());
		if (card != null) {
			saleMap.put("conventionCardNumber", card.getCardNumber());
			saleMap.put("conventionCode", card.getCode());
			saleMap.put("conventionName", card.getName());
		}
	}

	/** 3.12.0: the promo codes typed on a held ticket, for the till to apply again on recall; nothing without one. */
	static void putHeldCodes(Map<String, Object> saleMap, SalesHeader sale) {
		if (!sale.getAppliedCodes().isEmpty()) {
			saleMap.put("appliedCodes", sale.getAppliedCodes());
		}
	}

	/**
	 * 3.9.1: a held ticket's loyalty member for the till to put back on recall (it reads the member again then); nothing
	 * without one. 3.10.0, F2: memberOffer when the ticket discount it was held with is for members (a line says it by its
	 * promotion), so the till says when it is lost.
	 */
	static void putHeldMember(Map<String, Object> saleMap, SalesHeader sale) {
		if (sale.getPromotion() != null && com.digithink.zsretail.core.model.Promotion.isForMembers(sale.getPromotion())) {
			saleMap.put("memberOffer", true);
		}
		com.digithink.zsretail.core.model.LoyaltyMember member = sale.getLoyaltyMember();
		if (member == null) {
			return;
		}
		Map<String, Object> held = new HashMap<>();
		held.put("id", member.getId());
		held.put("cardNumber", member.getCardNumber());
		held.put("firstName", member.getFirstName());
		held.put("lastName", member.getLastName());
		held.put("loyaltyPoints", member.getLoyaltyPoints());
		saleMap.put("loyaltyMember", held);
	}

	/**
	 * Update a pending sale's lines and totals (used in table management when
	 * returning to the table grid).
	 */
	@PostMapping("/update-pending/{id}")
	public ResponseEntity<?> updatePendingSale(@PathVariable Long id, @RequestBody ProcessSaleRequestDTO request) {
		try {
			log.info("SalesHeaderAPI::updatePendingSale: " + id);
			UserAccount currentUser = currentUserProvider.getCurrentUser();
			SalesHeader updatedSale = service.updatePendingSale(id, request, currentUser);
			return ResponseEntity.ok(updatedSale);
		} catch (com.digithink.zsretail.store.pendingticket.PendingTicketsRefusal e) { // 3.9.1: {error, code, params}, nothing written
			log.warn("SalesHeaderAPI::updatePendingSale: refused {}: {}", e.getCode(), e.getMessage());
			return ResponseEntity.status(HttpStatus.CONFLICT).body(e.body());
		} catch (com.digithink.zsretail.core.seller.SellerRefusal e) { // 3.7.0, sellers B4: {error, code, params}, nothing written
			log.warn("SalesHeaderAPI: seller refusal {}: {}", e.getCode(), e.getMessage());
			return ResponseEntity.status(e.getStatus()).body(e.body());
		} catch (ConventionSaleRefusal e) { // 3.6.0, B3: {error, code, params}, nothing written
			log.warn("SalesHeaderAPI: convention refusal {}: {}", e.getCode(), e.getMessage());
			return ResponseEntity.status(e.status()).body(e.body());
		} catch (MemberSaleRefusal e) { // 3.10.0, B4: {error, code, params}, nothing written
			log.warn("SalesHeaderAPI::updatePendingSale: member price refusal {}: {}", e.getCode(), e.getMessage());
			if (tillEvents != null) tillEvents.memberPriceRefused(e, "Ticket en attente mis à jour", request.getCartId());
			return ResponseEntity.status(MemberSaleRefusal.STATUS).body(e.body());
		} catch (ItemDiscountChangedRefusal e) { // 3.12.0: {error, code, params}, nothing written
			log.warn("SalesHeaderAPI::updatePendingSale: item discount refusal: {} {}", e.getMessage(), e.getParams());
			if (tillEvents != null) tillEvents.itemDiscountRefused(e, "Ticket en attente mis à jour", request.getCartId());
			return ResponseEntity.status(ItemDiscountChangedRefusal.STATUS).body(e.body());
		} catch (TillRightRequiredException e) {
			log.warn("SalesHeaderAPI::updatePendingSale:till right required: " + e.getMessage());
			if (tillEvents != null) tillEvents.tillRightRefused(e, "Ticket en attente mis à jour");
			return e.response();
		} catch (IllegalStateException e) {
			log.warn("SalesHeaderAPI::updatePendingSale:conflict: " + e.getMessage());
			return ResponseEntity.status(HttpStatus.CONFLICT).body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			log.error("SalesHeaderAPI::updatePendingSale:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * Complete a pending sale (add payments)
	 */
	@PostMapping("/complete-pending/{id}")
	public ResponseEntity<?> completePendingSale(@PathVariable Long id, @RequestBody ProcessSaleRequestDTO request) {
		try {
			log.info("SalesHeaderAPI::completePendingSale: " + id);
			UserAccount currentUser = currentUserProvider.getCurrentUser();

			// Validate request
			// 3.11.0: none only for a ticket paid with loyalty points
			if (request.getPayments() == null
					|| request.getPayments().isEmpty() && !SalesHeaderService.paidWithPointsOnly(request)) {
				return ResponseEntity.badRequest().body(createErrorResponse("At least one payment method is required"));
			}

			// Validate each payment entry
			for (ProcessSaleRequestDTO.PaymentDTO payment : request.getPayments()) {
				if (payment.getPaymentMethodId() == null) {
					return ResponseEntity.badRequest()
							.body(createErrorResponse("Payment method is required for all payments"));
				}
				// 3.2.0, step 4: scanned tickets come with their barcodes and no amount (the service counts them)
				boolean scannedTickets = payment.getBarcodes() != null && !payment.getBarcodes().isEmpty();
				if (!scannedTickets && (payment.getAmount() == null || payment.getAmount() <= 0)) {
					return ResponseEntity.badRequest()
							.body(createErrorResponse("Payment amount must be greater than 0"));
				}
			}

			SalesHeader salesHeader = service.completePendingSale(id, request, currentUser);

			// Fetch full sale data including lines and payments for receipt printing
			java.util.List<SalesLine> salesLines = linesOf(salesHeader);
			java.util.List<Payment> payments = paymentRepository.findBySalesHeader(salesHeader);

			// Create response map with all sale data
			Map<String, Object> saleResponse = new HashMap<>();
			saleResponse.put("id", salesHeader.getId());
			saleResponse.put("salesNumber", salesHeader.getSalesNumber());
			saleResponse.put("salesDate", salesHeader.getSalesDate());
			saleResponse.put("subtotal", salesHeader.getSubtotal());
			saleResponse.put("taxAmount", salesHeader.getTaxAmount());
			saleResponse.put("discountAmount", salesHeader.getDiscountAmount());
			saleResponse.put("discountPercentage", salesHeader.getDiscountPercentage());
			saleResponse.put("totalAmount", salesHeader.getTotalAmount());
			saleResponse.put("paidAmount", salesHeader.getPaidAmount());
			saleResponse.put("changeAmount", salesHeader.getChangeAmount());
			saleResponse.put("notes", salesHeader.getNotes());
			saleResponse.put("status", salesHeader.getStatus());
			saleResponse.put("createdByUser", salesHeader.getCreatedByUser());
			saleResponse.put("cashierSession", salesHeader.getCashierSession());
			saleResponse.put("customer", salesHeader.getCustomer());
			saleResponse.put("salesLines", salesLines);
			saleResponse.put("paymentHeaders", payments);
			if (saleVouchers != null) saleVouchers.put(saleResponse, salesHeader, payments, true); // 3.7.0, part 3g
			// Same loyalty fields as process-sale, so the receipt prints points and the new balance
			saleResponse.put("loyaltyMember", salesHeader.getLoyaltyMember());
			saleResponse.put("loyaltyPointsEarned", salesHeader.getLoyaltyPointsEarned());
			saleResponse.put("loyaltyPointsRedeemed", salesHeader.getLoyaltyPointsRedeemed());
			saleResponse.put("loyaltyDeductionAmount", salesHeader.getLoyaltyDeductionAmount());
			putConvention(saleResponse, salesHeader); // 3.6.0 C5: the receipt's convention (absent without a card)
			putExchange(saleResponse, salesHeader); // 3.7.0, exchange part 1d
			// 3.5.0, ticket templates step 2: the VAT by rate, for the block "TVA par taux"
			saleResponse.put("vatLines", SessionReportService.ticketVatLines(salesHeader, salesLines));

			return ResponseEntity.ok(saleResponse);

		} catch (ExchangeRefusal e) { // 3.7.0, exchange 3d + 3e: a voucher refused by the head office, nothing written
			log.warn("SalesHeaderAPI::completePendingSale: voucher refusal {}: {}", e.getCode(), e.getMessage());
			return ResponseEntity.status(e.getStatus()).body(e.body());
		} catch (com.digithink.zsretail.core.seller.SellerRefusal e) { // 3.7.0, sellers B4: {error, code, params}, nothing written
			log.warn("SalesHeaderAPI: seller refusal {}: {}", e.getCode(), e.getMessage());
			return ResponseEntity.status(e.getStatus()).body(e.body());
		} catch (ConventionSaleRefusal e) { // 3.6.0, B3: {error, code, params}, nothing written
			log.warn("SalesHeaderAPI: convention refusal {}: {}", e.getCode(), e.getMessage());
			return ResponseEntity.status(e.status()).body(e.body());
		} catch (MemberSaleRefusal e) { // 3.10.0, B4: {error, code, params}, nothing written
			log.warn("SalesHeaderAPI::completePendingSale: member price refusal {}: {}", e.getCode(), e.getMessage());
			if (tillEvents != null) tillEvents.memberPriceRefused(e, "Ticket en attente encaissé", request.getCartId());
			return ResponseEntity.status(MemberSaleRefusal.STATUS).body(e.body());
		} catch (ItemDiscountChangedRefusal e) { // 3.12.0: {error, code, params}, nothing written
			log.warn("SalesHeaderAPI::completePendingSale: item discount refusal: {} {}", e.getMessage(), e.getParams());
			if (tillEvents != null) tillEvents.itemDiscountRefused(e, "Ticket en attente encaissé", request.getCartId());
			return ResponseEntity.status(ItemDiscountChangedRefusal.STATUS).body(e.body());
		} catch (TillRightRequiredException e) {
			log.warn("SalesHeaderAPI::completePendingSale:till right required: " + e.getMessage());
			if (tillEvents != null) tillEvents.tillRightRefused(e, "Ticket en attente encaissé");
			return e.response();
		} catch (LoyaltyRedeemRefusal e) { // 3.6.0, loyalty rule D: {error, code, params}, nothing written
			log.warn("SalesHeaderAPI::completePendingSale: loyalty refusal {}: {}", e.getCode(), e.getMessage());
			return ResponseEntity.badRequest().body(e.body());
		} catch (IllegalArgumentException e) {
			log.error("SalesHeaderAPI::completePendingSale:validation error: " + e.getMessage(), e);
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (com.digithink.zsretail.core.exception.InsufficientStockException e) {
			log.warn("SalesHeaderAPI::completePendingSale:insufficient stock: itemId={}", e.getItemId());
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (IllegalStateException e) {
			log.error("SalesHeaderAPI::completePendingSale:state error: " + e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.CONFLICT).body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			log.error("SalesHeaderAPI::completePendingSale:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * Cancel/Delete a pending sale. 3.6.0: it needs the till right EMPTY_CART (the ticket's lines go with it): the
	 * user's role, else the grant of a badge scan in the optional body {tillGrant}; neither: 403 TILL_RIGHT_REQUIRED
	 * and the ticket stays.
	 */
	@PostMapping("/cancel-pending/{id}")
	public ResponseEntity<?> cancelPendingSale(@PathVariable Long id,
			@RequestBody(required = false) Map<String, Object> body) {
		try {
			log.info("SalesHeaderAPI::cancelPendingSale: " + id);
			UserAccount currentUser = currentUserProvider.getCurrentUser();
			Object tillGrant = body == null ? null : body.get("tillGrant");

			service.cancelPendingSale(id, currentUser, tillGrant == null ? null : tillGrant.toString());

			Map<String, Object> response = new HashMap<>();
			response.put("message", "Pending ticket cancelled successfully");
			return ResponseEntity.ok(response);

		} catch (TillRightRequiredException e) {
			log.warn("SalesHeaderAPI::cancelPendingSale:till right required: " + e.getMessage());
			if (tillEvents != null) tillEvents.tillRightRefused(e, "Ticket en attente supprimé");
			return e.response();
		} catch (IllegalArgumentException e) {
			log.error("SalesHeaderAPI::cancelPendingSale:validation error: " + e.getMessage(), e);
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (IllegalStateException e) {
			log.error("SalesHeaderAPI::cancelPendingSale:state error: " + e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.CONFLICT).body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			log.error("SalesHeaderAPI::cancelPendingSale:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * 3.6.0, S1: the split window's preview of a part, before it is paid: {linesTotal, discount (its share of the ticket
	 * discount, the marginal share), total (what it pays), tableDiscount, promotionName}. Reads only; the split itself
	 * computes the same and refuses (409) a total that changed since.
	 */
	@PostMapping("/split-preview/{id}")
	public ResponseEntity<?> splitPreview(@PathVariable Long id, @RequestBody SplitBillRequestDTO request) {
		try {
			if (request.getSelectedLineIds() == null || request.getSelectedLineIds().isEmpty()) {
				return ResponseEntity.badRequest().body(createErrorResponse("At least one line must be selected"));
			}
			com.digithink.zsretail.store.service.SplitTicketDiscount.Share share = service.splitPreview(id,
					request.getSelectedLineIds(), request.getAppliedCodes());
			Map<String, Object> body = new java.util.LinkedHashMap<>();
			body.put("linesTotal", share.linesTotal);
			body.put("discount", share.discount);
			body.put("total", share.total);
			body.put("tableDiscount", share.tableDiscount);
			body.put("promotionName", share.promotionName);
			return ResponseEntity.ok(body);
		} catch (MemberSaleRefusal e) { // 3.10.0, B4: {error, code, params}, as the split itself
			log.warn("SalesHeaderAPI::splitPreview: member price refusal {}: {}", e.getCode(), e.getMessage());
			return ResponseEntity.status(MemberSaleRefusal.STATUS).body(e.body());
		} catch (IllegalStateException e) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body(createErrorResponse(e.getMessage()));
		} catch (IllegalArgumentException e) {
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			log.error("SalesHeaderAPI::splitPreview:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * Split-bill: pay for a subset of lines on a pending table ticket. Creates a
	 * new completed sale for the selected lines, removes them from the original.
	 * Returns the new completed SalesHeader for receipt printing.
	 */
	@PostMapping("/split-and-pay/{id}")
	public ResponseEntity<?> splitAndPay(@PathVariable Long id, @RequestBody SplitBillRequestDTO request) {
		try {
			log.info("SalesHeaderAPI::splitAndPay: originalId={}", id);
			UserAccount currentUser = currentUserProvider.getCurrentUser();
			SalesHeader splitSale = service.splitAndPay(id, request, currentUser);
			// Return minimal response for receipt printing
			Map<String, Object> response = new HashMap<>();
			response.put("id", splitSale.getId());
			response.put("salesNumber", splitSale.getSalesNumber());
			response.put("totalAmount", splitSale.getTotalAmount());
			response.put("paidAmount", splitSale.getPaidAmount());
			response.put("changeAmount", splitSale.getChangeAmount());
			response.put("completedDate", splitSale.getCompletedDate());
			response.put("customer", splitSale.getCustomer());
			java.util.List<SalesLine> lines = linesOf(splitSale);
			response.put("salesLines", lines);
			putConvention(response, splitSale); // 3.6.0 C5: the part's receipt
			// 3.5.0, ticket templates step 2: the VAT by rate, for the block "TVA par taux" of the split bill
			response.put("vatLines", SessionReportService.ticketVatLines(splitSale, lines));
			return ResponseEntity.ok(response);
		} catch (com.digithink.zsretail.core.seller.SellerRefusal e) { // 3.7.0, sellers B4: {error, code, params}, nothing written
			log.warn("SalesHeaderAPI: seller refusal {}: {}", e.getCode(), e.getMessage());
			return ResponseEntity.status(e.getStatus()).body(e.body());
		} catch (ConventionSaleRefusal e) { // 3.6.0, B3: the held ticket's card at the split
			log.warn("SalesHeaderAPI::splitAndPay: convention refusal {}: {}", e.getCode(), e.getMessage());
			return ResponseEntity.status(e.status()).body(e.body());
		} catch (MemberSaleRefusal e) { // 3.10.0, B4: {error, code, params}, nothing written
			log.warn("SalesHeaderAPI::splitAndPay: member price refusal {}: {}", e.getCode(), e.getMessage());
			return ResponseEntity.status(MemberSaleRefusal.STATUS).body(e.body());
		} catch (IllegalStateException e) {
			log.warn("SalesHeaderAPI::splitAndPay:conflict: " + e.getMessage());
			return ResponseEntity.status(HttpStatus.CONFLICT).body(createErrorResponse(e.getMessage()));
		} catch (IllegalArgumentException e) {
			log.warn("SalesHeaderAPI::splitAndPay:badRequest: " + e.getMessage());
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			log.error("SalesHeaderAPI::splitAndPay:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * Transfer a pending table ticket to a different table number.
	 */
	@org.springframework.web.bind.annotation.PatchMapping("/{id}/table-number")
	public ResponseEntity<?> transferTable(@PathVariable Long id, @RequestBody Map<String, Integer> body) {
		try {
			Integer targetTableNumber = body.get("tableNumber");
			if (targetTableNumber == null) {
				return ResponseEntity.badRequest().body(createErrorResponse("tableNumber is required"));
			}
			log.info("SalesHeaderAPI::transferTable: ticket {} → table {}", id, targetTableNumber);
			service.transferTable(id, targetTableNumber);
			Map<String, Object> response = new HashMap<>();
			response.put("message", "Table transferred successfully");
			return ResponseEntity.ok(response);
		} catch (IllegalStateException e) {
			log.warn("SalesHeaderAPI::transferTable:conflict: " + e.getMessage());
			return ResponseEntity.status(HttpStatus.CONFLICT).body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			log.error("SalesHeaderAPI::transferTable:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * Get tickets/sales with filters (for admin)
	 */
	@GetMapping("/history")
	public ResponseEntity<?> getTicketsHistory(
			@org.springframework.web.bind.annotation.RequestParam(required = false) String dateFrom,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String dateTo,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String status,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String syncStatus,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String paymentMethodId,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String search,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String minPrice,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String maxPrice,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String familyId,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String subFamilyId,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String cashierId,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String sessionNumber,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String posMachineId,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String conventionId,
			@org.springframework.web.bind.annotation.RequestParam(defaultValue = "0") int page,
			@org.springframework.web.bind.annotation.RequestParam(defaultValue = "10") int size) {
		try {
			org.springframework.data.domain.Page<SalesHeader> ticketPage = service.getTicketsHistory(
					dateFrom, dateTo, status, syncStatus, paymentMethodId, search,
					minPrice, maxPrice, familyId, subFamilyId, cashierId, sessionNumber, posMachineId, conventionId, page,
					size);
			// 3.2.0, POS machines step 2: the POS machine of each ticket's session, one query for the page
			Map<Long, String> machineNames = sessionPosMachineService.namesBySession(ticketPage.getContent().stream()
					.filter(t -> t.getCashierSession() != null).map(t -> t.getCashierSession().getId())
					.collect(java.util.stream.Collectors.toSet()));

			java.util.List<Map<String, Object>> content = new java.util.ArrayList<>();
			for (SalesHeader ticket : ticketPage.getContent()) {
				java.util.List<SalesLine> salesLines = salesLineRepository.findBySalesHeader(ticket); // counted only
				java.util.List<Payment> payments = paymentRepository.findBySalesHeader(ticket);

				Map<String, Object> ticketMap = new HashMap<>();
				ticketMap.put("id", ticket.getId());
				ticketMap.put("salesNumber", ticket.getSalesNumber());
				ticketMap.put("salesDate", ticket.getSalesDate());
				ticketMap.put("subtotal", ticket.getSubtotal());
				ticketMap.put("taxAmount", ticket.getTaxAmount());
				ticketMap.put("discountAmount", ticket.getDiscountAmount());
				ticketMap.put("discountPercentage", ticket.getDiscountPercentage());
				ticketMap.put("totalAmount", ticket.getTotalAmount());
				ticketMap.put("paidAmount", ticket.getPaidAmount());
				ticketMap.put("changeAmount", ticket.getChangeAmount());
				ticketMap.put("status", ticket.getStatus());
				ticketMap.put("notes", ticket.getNotes());
				ticketMap.put("createdByUser", ticket.getCreatedByUser());
				ticketMap.put("cashierSession", ticket.getCashierSession());
				ticketMap.put("posMachineName", ticket.getCashierSession() == null ? null
						: machineNames.get(ticket.getCashierSession().getId()));
				ticketMap.put("customer", ticket.getCustomer());
				if (exchangeTicketInfo != null) { // 3.7.0, exchange part 1d: the history's mark (nothing on other tickets)
					exchangeTicketInfo.putLink(ticketMap, ticket);
				}
				// I-54: the loyalty card of the sale, for the list's column
				ticketMap.put("loyaltyCardNumber",
						ticket.getLoyaltyMember() == null ? null : ticket.getLoyaltyMember().getCardNumber());
				ticketMap.put("salesLinesCount", salesLines.size());
				ticketMap.put("paymentsCount", payments.size());
				ticketMap.put("synchronizationStatus", ticket.getSynchronizationStatus());
				ticketMap.put("erpNo", ticket.getErpNo());
				ticketMap.put("erpConflictAmount", ticket.getErpConflictAmount()); // 3.6.0: the ERP's total when its ticket is not ours
				ticketMap.put("invoiced", ticket.getInvoiced());
				ticketMap.put("fiscalRegistration", ticket.getFiscalRegistration());

				content.add(ticketMap);
			}

			Map<String, Object> response = new HashMap<>();
			response.put("content", content);
			response.put("totalElements", ticketPage.getTotalElements());
			response.put("totalPages", ticketPage.getTotalPages());
			response.put("number", ticketPage.getNumber());
			response.put("size", ticketPage.getSize());

			return ResponseEntity.ok(response);
		} catch (Exception e) {
			log.error("SalesHeaderAPI::getTicketsHistory:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * 3.6.0, conventions step 5, B5: the tickets history's "Convention" filter, [{id, code, name}] of the store's
	 * conventions by code; empty with the module off (the page hides the filter). The history's access (a logged user),
	 * not the Conventions page's right: a name and a code to filter on.
	 */
	@GetMapping("/history/conventions")
	public java.util.List<Map<String, Object>> historyConventions() {
		return conventionResolver.historyOptions();
	}

	/**
	 * 3.1.2, the Excel export of the tickets history: GET /sales-header/history/export with the list's filters (no page):
	 * {totalTickets, truncated, limit, withCost, paymentMethods, tickets, lines}, the newest
	 * {@link TicketsHistoryExport#MAX_TICKETS} tickets at most, the lines' unit cost only with read:admin-margins.
	 */
	@GetMapping("/history/export")
	public ResponseEntity<?> exportTicketsHistory(
			@org.springframework.web.bind.annotation.RequestParam(required = false) String dateFrom,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String dateTo,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String status,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String syncStatus,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String paymentMethodId,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String search,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String minPrice,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String maxPrice,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String familyId,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String subFamilyId,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String cashierId,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String sessionNumber,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String posMachineId,
			@org.springframework.web.bind.annotation.RequestParam(required = false) String conventionId) {
		try {
			boolean withCost = currentUserProvider != null
					&& currentUserProvider.currentUserHasPermission(MARGINS_PERMISSION);
			// 3.2.0, POS machines step 2: the list's POS machine filter too
			return ResponseEntity.ok(ticketsHistoryExport.export(SalesHeaderService.ticketsHistorySpec(dateFrom, dateTo,
					status, syncStatus, paymentMethodId, search, minPrice, maxPrice, familyId, subFamilyId, cashierId,
					sessionNumber).and(SessionPosMachineService.ofSessionOn(posMachineId))
					.and(SalesHeaderService.ofConvention(conventionId)), withCost, // 3.6.0 B5: the convention filter too
					TicketsHistoryExport.MAX_TICKETS));
		} catch (Exception e) {
			log.error("SalesHeaderAPI::exportTicketsHistory:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * 3.14.0, the Excel file "Tickets avec lignes" (docs/modules/list-exports.md): GET /sales-header/history/lines/export with
	 * the list's filters (the parameters of {@link #exportTicketsHistory}): {rows, withCost}, one row per line, the unit cost
	 * only with read:admin-margins. 403 without the page's right; 409 EXPORT_TOO_MANY_ROWS above 50,000 rows, no file then.
	 */
	@GetMapping("/history/lines/export")
	public ResponseEntity<?> exportTicketLines(
			@org.springframework.web.bind.annotation.RequestParam Map<String, String> f) {
		if (!currentUserProvider.currentUserHasPermission(HISTORY_PERMISSION)) {
			Map<String, Object> body = new HashMap<>();
			body.put("error", "Missing right " + HISTORY_PERMISSION);
			body.put("code", ApiRightsGuard.RIGHT_MISSING);
			return ResponseEntity.status(HttpStatus.FORBIDDEN).body(body);
		}
		try {
			boolean withCost = currentUserProvider.currentUserHasPermission(MARGINS_PERMISSION);
			Map<String, Object> answer = new HashMap<>();
			answer.put("withCost", withCost);
			answer.put("rows", ticketsHistoryExport.lines(SalesHeaderService
					.ticketsHistorySpec(f.get("dateFrom"), f.get("dateTo"), f.get("status"), f.get("syncStatus"),
							f.get("paymentMethodId"), f.get("search"), f.get("minPrice"), f.get("maxPrice"),
							f.get("familyId"), f.get("subFamilyId"), f.get("cashierId"), f.get("sessionNumber"))
					.and(SessionPosMachineService.ofSessionOn(f.get("posMachineId")))
					.and(SalesHeaderService.ofConvention(f.get("conventionId"))), withCost, ExportLimit.MAX_ROWS));
			return ResponseEntity.ok(answer);
		} catch (ExportLimit.TooManyRows e) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body(e.body());
		} catch (Exception e) {
			log.error("SalesHeaderAPI::exportTicketLines:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * Prepare invoice for a completed ticket (set invoiced=true and fiscal
	 * registration). Sync to ERP happens via existing sync tasks when ERP is
	 * available.
	 */
	@PostMapping("/{id}/prepare-invoice")
	public ResponseEntity<?> prepareInvoice(@PathVariable Long id, @RequestBody PrepareInvoiceRequestDTO request) {
		try {
			log.info("SalesHeaderAPI::prepareInvoice: " + id);
			if (request == null || request.getFiscalRegistration() == null
					|| request.getFiscalRegistration().trim().isEmpty()) {
				return ResponseEntity.badRequest().body(createErrorResponse("Fiscal Registration is mandatory"));
			}
			SalesHeader updated = service.prepareInvoice(id, request.getFiscalRegistration().trim(),
					request.getInvoiceCustomerName() != null ? request.getInvoiceCustomerName().trim() : null);
			Map<String, Object> response = new HashMap<>();
			response.put("id", updated.getId());
			response.put("invoiced", updated.getInvoiced());
			response.put("fiscalRegistration", updated.getFiscalRegistration());
			response.put("invoiceCustomerName", updated.getInvoiceCustomerName());
			response.put("synchronizationStatus", updated.getSynchronizationStatus());
			return ResponseEntity.ok(response);
		} catch (IllegalArgumentException e) {
			log.error("SalesHeaderAPI::prepareInvoice: " + e.getMessage(), e);
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			log.error("SalesHeaderAPI::prepareInvoice:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * 3.6.0, ParaFendri step 3: prepare the ticket's invoice and send it to the ERP at once (a connector posting tickets
	 * whole and making their invoices; else 409, nothing changed). The right read:prepare-invoice is checked here. The
	 * body says the outcome: INVOICED, ALREADY_INVOICED, QUEUED (the ERP not reachable: the job sends it later),
	 * UNCERTAIN (no answer in time: it may be in the ERP), REFUSED (the ERP's text); 409 BUSY while it is being sent.
	 * InvoiceNowService.
	 */
	@PostMapping("/{id}/invoice-now")
	public ResponseEntity<?> invoiceNow(@PathVariable Long id, @RequestBody PrepareInvoiceRequestDTO request) {
		log.info("SalesHeaderAPI::invoiceNow: " + id);
		try {
			com.digithink.zsretail.store.erp.service.InvoiceNowService.Answer answer = invoiceNowService.invoiceNow(id,
					request == null ? null : request.getFiscalRegistration(),
					request == null ? null : request.getInvoiceCustomerName());
			return ResponseEntity.status(answer.getStatus()).body(answer.getBody());
		} catch (Exception e) {
			log.error("SalesHeaderAPI::invoiceNow:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * 3.6.0, ParaFendri step 3 part 2: the ERP's invoice of the ticket as a PDF, inline, named after its number; the file
	 * missing, asked again from the ERP. 403 without read:prepare-invoice, 409 NOT_SUPPORTED for another connector, 404
	 * without an ERP invoice, 503 the ERP not reachable, 502 the ERP refusing (JSON {code, message}).
	 * ErpInvoicePdfService.
	 */
	@GetMapping("/{id}/erp-invoice-pdf")
	public ResponseEntity<?> erpInvoicePdf(@PathVariable Long id) {
		try {
			com.digithink.zsretail.store.erp.service.ErpInvoicePdfService.Answer answer = erpInvoicePdfService.pdfOf(id);
			if (answer.getPdf() == null) {
				Map<String, Object> body = new HashMap<>();
				body.put("code", answer.getCode());
				body.put("message", answer.getMessage());
				return ResponseEntity.status(answer.getStatus()).body(body);
			}
			return ResponseEntity.ok().contentType(org.springframework.http.MediaType.APPLICATION_PDF)
					.header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,
							org.springframework.http.ContentDisposition.builder("inline").filename(answer.getFileName()).build()
									.toString())
					.body(answer.getPdf());
		} catch (Exception e) {
			log.error("SalesHeaderAPI::erpInvoicePdf:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * Get ticket details by ID (for admin)
	 */
	@GetMapping("/{id}/details")
	public ResponseEntity<?> getTicketDetails(@PathVariable Long id) {
		try {
			log.info("SalesHeaderAPI::getTicketDetails: " + id);

			java.util.Optional<SalesHeader> ticketOpt = service.findById(id);
			if (!ticketOpt.isPresent()) {
				return ResponseEntity.notFound().build();
			}

			SalesHeader ticket = ticketOpt.get();
			java.util.List<SalesLine> salesLines = linesOf(ticket);
			java.util.List<Payment> payments = paymentRepository.findBySalesHeader(ticket);

			Map<String, Object> ticketMap = new HashMap<>();
			ticketMap.put("id", ticket.getId());
			ticketMap.put("salesNumber", ticket.getSalesNumber());
			ticketMap.put("salesDate", ticket.getSalesDate());
			ticketMap.put("subtotal", ticket.getSubtotal());
			ticketMap.put("taxAmount", ticket.getTaxAmount());
			ticketMap.put("discountAmount", ticket.getDiscountAmount());
			ticketMap.put("discountPercentage", ticket.getDiscountPercentage());
			ticketMap.put("totalAmount", ticket.getTotalAmount());
			ticketMap.put("paidAmount", ticket.getPaidAmount());
			ticketMap.put("changeAmount", ticket.getChangeAmount());
			ticketMap.put("status", ticket.getStatus());
			ticketMap.put("notes", ticket.getNotes());
			ticketMap.put("completedDate", ticket.getCompletedDate());
			ticketMap.put("createdByUser", ticket.getCreatedByUser());
			ticketMap.put("cashierSession", ticket.getCashierSession());
			ticketMap.put("customer", ticket.getCustomer());
			ticketMap.put("synchronizationStatus", ticket.getSynchronizationStatus());
			ticketMap.put("erpNo", ticket.getErpNo());
			ticketMap.put("erpConflictAmount", ticket.getErpConflictAmount()); // 3.6.0: the ERP's total when its ticket is not ours
			ticketMap.put("invoiced", ticket.getInvoiced());
			ticketMap.put("fiscalRegistration", ticket.getFiscalRegistration());
			// 3.6.0, ParaFendri step 3: the invoice the ticket window shows (an ERP invoice: a number, no local invoice)
			ticketMap.put("invoiceCustomerName", ticket.getInvoiceCustomerName());
			ticketMap.put("invoiceNumber", ticket.getInvoiceNumber());
			ticketMap.put("localInvoice", ticket.getInvoice() != null);
			ticketMap.put("salesLines", salesLines);
			ticketMap.put("payments", payments);
			if (saleVouchers != null) saleVouchers.put(ticketMap, ticket, payments, false); // 3.7.0, part 3g: the reprint
			ticketMap.put("loyaltyDeductionAmount", ticket.getLoyaltyDeductionAmount());
			ticketMap.put("loyaltyPointsRedeemed", ticket.getLoyaltyPointsRedeemed());
			ticketMap.put("loyaltyPointsEarned", ticket.getLoyaltyPointsEarned());
			ticketMap.put("loyaltyMember", ticket.getLoyaltyMember());
			putConvention(ticketMap, ticket); // 3.6.0 C5: the history's detail and its reprint
			putExchange(ticketMap, ticket); // 3.7.0, exchange part 1d: the reprint's block, the history's mark
			// 3.5.0, ticket templates step 2: the VAT by rate, for the block "TVA par taux" of the duplicate
			ticketMap.put("vatLines", SessionReportService.ticketVatLines(ticket, salesLines));
			// 3.1.2: the unit cost frozen on each line, by line id, only for a user with the margins right
			if (currentUserProvider != null && currentUserProvider.currentUserHasPermission(MARGINS_PERMISSION)) {
				ticketMap.put("lineCosts", lineCosts(salesLines));
			}

			return ResponseEntity.ok(ticketMap);
		} catch (Exception e) {
			log.error("SalesHeaderAPI::getTicketDetails:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/** Line id → unit cost (null when unknown at the sale), in the lines' order. */
	static Map<Long, java.math.BigDecimal> lineCosts(java.util.List<SalesLine> salesLines) {
		Map<Long, java.math.BigDecimal> costs = new java.util.LinkedHashMap<>();
		for (SalesLine line : salesLines) {
			costs.put(line.getId(), line.getUnitCost());
		}
		return costs;
	}
}
