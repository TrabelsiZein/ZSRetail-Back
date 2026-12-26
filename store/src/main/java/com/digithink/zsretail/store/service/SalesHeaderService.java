package com.digithink.zsretail.store.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationAdapter;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.digithink.zsretail.core.dto.PricingResult;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.ItemType;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodBehaviour;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.model.enumeration.SynchronizationStatus;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.CustomerRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.LoyaltyMemberRepository;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.repository.PaymentRepository;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.repository._BaseRepository;
import com.digithink.zsretail.core.service.LoyaltyService;
import com.digithink.zsretail.core.service.PricingService;
import com.digithink.zsretail.core.service.QuantityPolicy;
import com.digithink.zsretail.core.service.StockMovementService;
import com.digithink.zsretail.core.service.StockService;
import com.digithink.zsretail.core.service.TaxStampRule;
import com.digithink.zsretail.core.service._BaseService;
import com.digithink.zsretail.core.utils.LineDiscounts;
import com.digithink.zsretail.core.utils.PromotionExtra;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.cashierchange.CashierChangeMode;
import com.digithink.zsretail.store.cashierchange.service.CashierChangeSetting;
import com.digithink.zsretail.store.dto.ChangePaymentMethodRequestDTO;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.dto.SplitBillRequestDTO;
import com.digithink.zsretail.store.exception.ExchangeRefusal;
import com.digithink.zsretail.store.erp.service.InvoiceNowService;
import com.digithink.zsretail.store.model.PaymentChangeLog;
import com.digithink.zsretail.store.repository.PaymentChangeLogRepository;
import com.digithink.zsretail.store.posmachine.service.SessionPosMachineService;

import lombok.extern.log4j.Log4j2;

@Service
@Log4j2
public class SalesHeaderService extends _BaseService<SalesHeader, Long> {

	/** The notes of a part of a table ticket paid apart (splitAndPay), followed by the table ticket's number. */
	public static final String SPLIT_FROM = "Split from ";

	@Autowired
	private SalesHeaderRepository salesHeaderRepository;

	@Autowired
	private TaxStampRule taxStampRule; // 3.12.0: the stamp a till counted before a change

	@Autowired
	private SalesLineService salesLineService;

	@Autowired
	private SalesLineRepository salesLineRepository;

	@Autowired
	private PaymentService paymentService;

	@Autowired
	private ScannedTicketService scannedTicketService;

	@Autowired
	private ItemRepository itemRepository;

	@Autowired
	private CustomerRepository customerRepository;

	@Autowired
	private PaymentMethodRepository paymentMethodRepository;

	@Autowired
	private CashierSessionRepository cashierSessionRepository;

	@Autowired
	private GeneralSetupRepository generalSetupRepository;

	@Autowired
	private CashierSessionService cashierSessionService;

	@Autowired
	private com.digithink.zsretail.store.service.ReturnVoucherService returnVoucherService;

	@Autowired
	private com.digithink.zsretail.store.erp.service.SessionExportService sessionExportService;

	@Autowired
	private PricingService pricingService;

	/** Step D (3.1.0): the till rights of the manual discounts, checked on the request. */
	@Autowired
	private TillRightsGuard tillRightsGuard;

	/**
	 * 3.6.0, conventions step 2, part B3: the convention rules of the ticket, right after the till rights, at each save
	 * (sale, held ticket saved and updated, its payment, the split payment). Always a bean on a store; absent only in
	 * the tests that build this service by hand (then no ticket carries a card).
	 */
	@Autowired(required = false)
	private ConventionSaleCheck conventionSaleCheck;

	/**
	 * 3.6.0 (ZEN): the card's convention's accepted payment methods, at the completing saves (the sale, the held ticket
	 * paid, the split payment), right after the convention check. Absent only in tests built by hand.
	 */
	@Autowired(required = false)
	private ConventionPaymentMethodCheck conventionPaymentMethodCheck;

	/**
	 * 3.10.0, promotions for loyalty members, B4: the member prices of a ticket, priced again by the server at each save,
	 * before the till rights (a promotion that ended asks for new prices, not for a badge). Absent only in tests by hand.
	 */
	@Autowired(required = false)
	private MemberSaleCheck memberSaleCheck;

	/** 3.6.0, S1: the ticket discount of a part of a table ticket paid apart (the marginal share). */
	@Autowired(required = false)
	private SplitTicketDiscount splitTicketDiscount;

	/** 3.6.0, conventions limits L1: what a completed ticket with a card counts (absent in the tests built by hand). */
	@Autowired(required = false)
	private ConventionUsage conventionUsage;

	/**
	 * 3.6.0, conventions step 6, U2: a sale counting toward a limited convention asks for an early sales push after its
	 * commit. Only on a store whose promotions are the head office's; absent elsewhere (store B) and in tests by hand.
	 */
	@Autowired(required = false)
	private com.digithink.zsretail.store.holink.service.ConventionEarlyPush conventionEarlyPush;

	/** 3.6.0, conventions limits L3: the card locked and counted again at a completing save (absent in tests by hand). */
	@Autowired(required = false)
	private ConventionSaleLimit conventionSaleLimit;

	/** 3.6.0: the connector in effect, for its matricule limit at prepare-invoice (absent in tests built by hand). */
	@Autowired(required = false)
	private Environment environment;

	/**
	 * 3.6.0: pos.customer-selection.enabled, read at each save ({@link #tillCustomerWhenSelectionOff}). Always a bean;
	 * absent only in the tests that build this service by hand (then the cashier picks the customer, as before 3.6.0).
	 */
	@Autowired(required = false)
	private com.digithink.zsretail.core.config.ApplicationModeService applicationModeService;

	/**
	 * 3.7.0, sellers B4: the sellers of the lines (an unknown id refused; SELLER_MODE MANDATORY, one on each line at
	 * payment). Only with seller.enabled=true on a store; absent when off (no seller stored) and in tests built by hand.
	 */
	@Autowired(required = false)
	private com.digithink.zsretail.store.seller.service.SellerLines sellerLines;

	/** 3.7.0, sellers B4: the line's seller, none when the module is off. */
	private Long sellerOf(ProcessSaleRequestDTO.SaleLineDTO line) {
		return sellerLines == null ? null : line.getSellerId();
	}

	private void checkSellers(ProcessSaleRequestDTO request, boolean completing) {
		if (sellerLines != null) {
			sellerLines.check(request.getLines(), completing);
		}
	}
	/** 3.6.0: the refusal of a ticket with another customer than the default one while the till picks none. */
	static final String CUSTOMER_SELECTION_OFF = "Le choix du client est désactivé sur ce magasin : la vente doit être"
			+ " faite au client par défaut. Rechargez la caisse puis validez de nouveau.";

	/**
	 * 3.6.0: true when the cashier may not pick the ticket's customer (pos.customer-selection.enabled is not true): every
	 * ticket of the till is the default customer's.
	 */
	boolean customerSelectionOff() {
		return applicationModeService != null && !applicationModeService.isPosCustomerSelectionEnabled();
	}

	/**
	 * 3.6.0, the customer selection off: the customer the ticket ends with, the default one. The request's customer when
	 * it names one, else the one the ticket holds (a held ticket, the table split): another one than the default is
	 * refused (409 {error}), before anything is written.
	 */
	Customer tillCustomerWhenSelectionOff(Long requestedId, Customer held) {
		Customer byDefault = defaultCustomer();
		Long defaultId = byDefault.getId();
		Long endsWith = requestedId != null ? requestedId : held == null ? null : held.getId();
		if (endsWith != null && !endsWith.equals(defaultId)) {
			log.warn("Customer selection off: ticket with customer {} refused (default {})", endsWith, defaultId);
			throw new IllegalStateException(CUSTOMER_SELECTION_OFF);
		}
		return byDefault;
	}

	/** The customer of a new ticket with the selection on: the request's when it exists, else the default one. */
	private Customer requestedOrDefaultCustomer(Long requestedId) {
		Customer requested = requestedId == null ? null : customerRepository.findById(requestedId).orElse(null);
		return requested != null ? requested : defaultCustomer();
	}

	/**
	 * The default customer, General setup PASSENGER_CUSTOMER (its customer code), never null. 3.6.0: a missing row, a
	 * blank value or an unknown code is a clear refusal (409 {error}), no longer a NoSuchElementException (500) or
	 * "Deafult customer not found".
	 */
	Customer defaultCustomer() {
		GeneralSetup row = generalSetupRepository.findByCode("PASSENGER_CUSTOMER").orElseThrow(
				() -> new IllegalStateException("Client par défaut introuvable : le paramètre PASSENGER_CUSTOMER n'existe"
						+ " pas (Paramètres généraux › Comportement POS › Code client passager)."));
		String code = row.getValeur() == null ? "" : row.getValeur().trim();
		if (code.isEmpty()) {
			throw new IllegalStateException("Client par défaut non renseigné : le paramètre PASSENGER_CUSTOMER est vide"
					+ " (Paramètres généraux › Comportement POS › Code client passager).");
		}
		Customer customer = customerRepository.findByCustomerCode(row.getValeur()).orElseThrow(
				() -> new IllegalStateException("Client par défaut introuvable : aucun client n'a le code '" + code
						+ "' (Paramètres généraux › Comportement POS › Code client passager)."));
		log.info("Using passenger customer: " + customer.getCustomerCode() + " - " + customer.getName());
		return customer;
	}

	@Autowired
	private StockService stockService;

	@Autowired
	private StockMovementService stockMovementService;

	@Autowired
	private LoyaltyService loyaltyService;

	@Autowired
	private LoyaltyMemberRepository loyaltyMemberRepository;

	@Autowired
	private PromotionRepository promotionRepository;

	@Autowired
	private PaymentRepository paymentRepository;

	@Autowired
	private PaymentChangeLogRepository paymentChangeLogRepository;

	@Autowired
	private QuantityPolicy quantityPolicy;

	/** 3.9.1: whether a ticket may be put on hold (PENDING_TICKETS_ENABLED); absent only in tests built by hand. */
	@Autowired(required = false)
	private com.digithink.zsretail.store.pendingticket.PendingTickets pendingTickets;

	/** 3.4.0, event log step 2: the events of the sales, the pending tickets and the payment changes. */
	@Autowired
	private com.digithink.zsretail.store.eventlog.TillEvents tillEvents;

	/** 3.9.0, "passation de caisse": whether a held ticket becomes the one of who pays or cancels it; none in the tests. */
	@Autowired(required = false)
	private CashierChangeSetting cashierChangeSetting;

	/**
	 * 3.7.0, exchange step 3, parts 3d + 3e: the vouchers between stores (another store's voucher taken, this store's own
	 * held at the head office), while the store takes part; absent off a linked store.
	 */
	@Autowired(required = false)
	private NetworkVouchers networkVouchers;

	/** What follows the tagged pieces of the tickets (RFID); none by default. */
	@Autowired(required = false)
	private ObjectProvider<SaleTagHooks> saleTagHooks;

	@Override
	protected _BaseRepository<SalesHeader, Long> getRepository() {
		return salesHeaderRepository;
	}

	/**
	 * Get current cashier session for a user (helper method)
	 */
	public Optional<CashierSession> getCurrentCashierSession(UserAccount user) {
		return cashierSessionService.getCurrentOpenSession(user);
	}

	/**
	 * Process complete sale transactionally (header + lines + payment + ticket)
	 */
	@Transactional(rollbackFor = Exception.class)
	public SalesHeader processCompleteSale(ProcessSaleRequestDTO request, UserAccount currentUser) throws Exception {
		return completeSale(request, currentUser, null);
	}

	/**
	 * 3.7.0, exchange part 1b: the new ticket of an exchange (ExchangeService), in the exchange's transaction, after its
	 * return. The same sale as {@link #processCompleteSale} (checks, rights, lines, payments, loyalty, stock), with three
	 * differences: the ticket names the return (exchangeReturnId); the payment made with the return's voucher is marked
	 * exchangeCredit (it always earns loyalty points); the payments' export to the ERP starts after the commit, never
	 * before (nothing to export if the exchange rolls back).
	 */
	@Transactional(rollbackFor = Exception.class)
	public SalesHeader processExchangeSale(ProcessSaleRequestDTO request, UserAccount currentUser, ReturnHeader exchangeReturn)
			throws Exception {
		if (exchangeReturn == null || exchangeReturn.getId() == null || exchangeReturn.getReturnVoucher() == null) {
			throw new IllegalArgumentException("An exchange sale needs its saved return and the return's voucher");
		}
		return completeSale(request, currentUser, exchangeReturn);
	}

	private SalesHeader completeSale(ProcessSaleRequestDTO request, UserAccount currentUser, ReturnHeader exchangeReturn)
			throws Exception {
		log.info("Processing complete sale for user: " + currentUser.getUsername());
		checkQuantities(request);

		// Get current cashier session
		CashierSession currentSession = cashierSessionRepository
				.findByCashierAndStatus(currentUser, com.digithink.zsretail.core.model.enumeration.SessionStatus.OPENED)
				.orElseThrow(() -> new IllegalStateException("No open cashier session found"));

		// Generate sales number
		String salesNumber = generateSalesNumber();

		// Step D: the manual discounts need the role's right or a badge's grant (403 otherwise, nothing written)
		// 3.6.0: the customer selection off, another customer than the default one is refused first
		// 3.7.0, exchange part 1c: an exchange's ticket takes the original ticket's customer (the request's is not read)
		Customer tillCustomer = exchangeReturn != null ? exchangeCustomer(exchangeReturn)
				: customerSelectionOff() ? tillCustomerWhenSelectionOff(request.getCustomerId(), null) : null;
		if (memberSaleCheck != null) { // 3.10.0, B4: the member prices, before the till rights
			memberSaleCheck.check(request, true, tillCustomer != null ? tillCustomer.getId() : request.getCustomerId(), null);
		}
		tillRightsGuard.checkSale(request, currentUser, currentSession, null, "SALE " + salesNumber);
		ConventionSaleCheck.Result convention = checkConvention(request); // 3.6.0, B3: refused before anything is written
		// 3.6.0 (ZEN): the convention's accepted methods; 3.7.0, exchange part 1c: the customer's payments only, never
		// the exchange's credit
		checkConventionPayments(convention, exchangeReturn == null ? request.getPayments()
				: withoutExchangeCredit(request.getPayments(), exchangeReturn.getReturnVoucher().getVoucherNumber()));
		boolean limitAmountsSent = checkLimits(convention, request, null); // 3.6.0, limits L3: locked, counted again
		checkSellers(request, true); // 3.7.0, sellers B4: before anything is written

		// Create sales header
		SalesHeader salesHeader = new SalesHeader();
		salesHeader.setSalesNumber(salesNumber);
		salesHeader.setSalesDate(LocalDateTime.now());
		salesHeader.setCreatedByUser(currentUser);
		salesHeader.setCashierSession(currentSession);
		salesHeader.setStatus(TransactionStatus.COMPLETED);
		salesHeader.setSubtotal(request.getSubtotal());
		salesHeader.setTaxAmount(request.getTaxAmount());
		salesHeader.setDiscountAmount(request.getDiscountAmount() != null ? request.getDiscountAmount() : 0.0);
		salesHeader.setDiscountPercentage(request.getDiscountPercentage());
		salesHeader.setTotalAmount(request.getTotalAmount());
		salesHeader.setPaidAmount(request.getPaidAmount());
		salesHeader.setChangeAmount(request.getChangeAmount());
		salesHeader.setNotes(request.getNotes());
		salesHeader.setCompletedDate(LocalDateTime.now());
		stampConvention(salesHeader, convention);
		if (exchangeReturn != null) { // 3.7.0, exchange part 1b
			salesHeader.setExchangeReturnId(exchangeReturn.getId());
		}

		// Discount source tracking (header level)
		if (request.getDiscountSource() != null) {
			salesHeader.setDiscountSource(request.getDiscountSource());
			if ("PROMOTION".equals(request.getDiscountSource()) && request.getPromotionId() != null) {
				promotionRepository.findById(request.getPromotionId())
						.ifPresent(salesHeader::setPromotion);
			}
		}

		// The request's customer, else the default one (PASSENGER_CUSTOMER); 3.6.0: the selection off, the default one
		// (checked before the till rights)
		Customer customer = tillCustomer != null ? tillCustomer : requestedOrDefaultCustomer(request.getCustomerId());
		salesHeader.setCustomer(customer);

		// Save sales header
		salesHeader = save(salesHeader);
		log.info("Sales header created: " + salesHeader.getId());

		// Create sales lines
		List<SalesLine> salesLines = new ArrayList<>();
		List<SaleTagHooks.LineTags> lineTags = new ArrayList<>();
		for (ProcessSaleRequestDTO.SaleLineDTO lineDTO : request.getLines()) {
			Item item = itemRepository.findById(lineDTO.getItemId())
					.orElseThrow(() -> new IllegalArgumentException("Item not found: " + lineDTO.getItemId()));

			SalesLine salesLine = new SalesLine();
			salesLine.setSalesHeader(salesHeader);
			salesLine.setItem(item);
			salesLine.setUnitCost(frozenCost(item));
			salesLine.setQuantity(lineDTO.getQuantity());
			salesLine.setSellerId(sellerOf(lineDTO)); // 3.7.0, sellers B4
			salesLine.setUnitPrice(lineDTO.getUnitPrice());

			// Set discount fields
			if (lineDTO.getDiscountPercentage() != null) {
				salesLine.setDiscountPercentage(lineDTO.getDiscountPercentage());
			}
			if (lineDTO.getDiscountAmount() != null) {
				salesLine.setDiscountAmount(lineDTO.getDiscountAmount());
			}

			// Discount source tracking (line level)
			if (lineDTO.getDiscountSource() != null) {
				salesLine.setDiscountSource(lineDTO.getDiscountSource());
				if ("PROMOTION".equals(lineDTO.getDiscountSource()) && lineDTO.getPromotionId() != null) {
					promotionRepository.findById(lineDTO.getPromotionId())
							.ifPresent(salesLine::setPromotion);
				}
			}

			storeLineAmounts(salesLine, item, lineDTO, lineDTO.getLineTotal());

			// 2.2.1: a decimal quantity's amounts are computed here, never taken from the till
			if (!Quantities.isWhole(salesLine.getQuantity())) {
				applyDecimalLineAmounts(salesLine, lineDTO.getUnitPrice(), salesLine.getVatPercent(),
						lineDTO.getDiscountPercentage(), lineDTO.getDiscountAmount());
			}

			if (limitAmountsSent) { // 3.6.0, limits L3: the till's amount, checked under the card's lock
				salesLine.setConventionAmount(lineDTO.getConventionAmount());
			}
			stampConvention(salesLine, lineDTO); // 3.6.0, B3: the convention of its promotion
			stampPromotionExtra(salesLine, lineDTO, salesLine.getQuantity()); // 3.11.0
			salesLine = salesLineService.save(salesLine);
			salesLines.add(salesLine);
			addLineTags(lineTags, salesLine, lineDTO);
			log.info("Sales line created: " + salesLine.getId());

			// FREE_QUANTITY promotion: create a second line for the free items (qty=freeQuantity, total=0)
			if (lineDTO.getFreeQuantity() != null && lineDTO.getFreeQuantity() > 0) {
				SalesLine freeLine = new SalesLine();
				freeLine.setSalesHeader(salesHeader);
				freeLine.setItem(item);
				freeLine.setUnitCost(frozenCost(item));
				freeLine.setQuantity(Quantities.of(lineDTO.getFreeQuantity()));
				freeLine.setSellerId(sellerOf(lineDTO)); // 3.7.0, sellers B4: its paid line's
				freeLine.setUnitPrice(lineDTO.getUnitPrice());
				freeLine.setLineTotal(0.0);
				freeLine.setDiscountPercentage(100.0);
				freeLine.setDiscountAmount(freeLineDiscountAmount(lineDTO)); // 3.1.0: TTC, as every other line
				freeLine.setDiscountSource("PROMOTION");
				freeLine.setVatPercent(lineDTO.getVatPercent() != null ? lineDTO.getVatPercent() : item.getDefaultVAT());
				freeLine.setVatAmount(0.0);
				freeLine.setUnitPriceIncludingVat(lineDTO.getUnitPriceIncludingVat());
				freeLine.setLineTotalIncludingVat(0.0);
				if (lineDTO.promotionOfFreeLine() != null) { // 3.12.0: the offer that gives them, not the paid pieces' promotion
					promotionRepository.findById(lineDTO.promotionOfFreeLine())
							.ifPresent(freeLine::setPromotion);
				}
				stampConvention(freeLine);
				freeLine = salesLineService.save(freeLine);
				salesLines.add(freeLine);
				log.info("Free line created for FREE_QUANTITY promotion: item={}, freeQty={}", item.getId(), lineDTO.getFreeQuantity());
			}
		}

		// Tax stamp (timbre fiscal) - add one line per receipt when enabled (e.g. Tunisia 100 millimes)
		double taxStampAmount = addTaxStampLineIfEnabled(salesHeader, salesLines, request.getTaxStampAmount());
		warnIfDecimalLinesDifferFromTotals(salesHeader, salesLines);
		stampConventionUse(salesHeader, salesLines); // 3.6.0, limits L1 (the header saved below)

		// Attach loyalty member if provided
		LoyaltyMember loyaltyMember = attachLoyaltyMember(salesHeader, request);

		// Create payments and update header paid/change (shared with completePendingSale)
		List<Payment> payments = createAndSavePaymentsForSale(salesHeader, request, currentUser);
		if (exchangeReturn != null) { // 3.7.0, exchange part 1b: before the points are counted
			markExchangeCredit(payments, exchangeReturn.getReturnVoucher().getVoucherNumber());
		}
		salesHeader = save(salesHeader);

		// Process loyalty points (earn and/or redeem) after sale is committed
		salesHeader = processLoyaltyPoints(salesHeader, loyaltyMember, request, currentSession, taxStampAmount, salesLines);

		// I-48: HT and VAT after a ticket-wide reduction, once the points deduction is known
		if (applyTicketReductionToTotals(salesHeader, salesLines)) {
			salesHeader = save(salesHeader);
		}

		// Update stock (standalone only; shared helper)
		decrementStockForSalesLines(salesLines, salesHeader);

		SaleTagHooks tagHook = saleTagHook();
		if (tagHook != null) {
			tagHook.ticketCompleted(salesHeader, lineTags);
		}

		// 3.7.0, exchange 3d + 3e: the vouchers held at the head office, the last step of the sale (in an exchange before
		// step 2's call 2); the exchange's own credit voucher never sent. Switch off or no voucher: nothing
		if (networkVouchers != null) {
			networkVouchers.holdForSale(salesHeader, payments,
					exchangeReturn == null ? null : exchangeReturn.getReturnVoucher().getVoucherNumber());
		}

		if (exchangeReturn == null) {
			triggerSessionExportForPayments(payments, salesHeader);
		} else {
			triggerSessionExportAfterCommit(payments, salesHeader); // 3.7.0, exchange part 1b
		}

		// Note: Printing is now handled by the frontend (each POS terminal)
		// This allows multiple POS terminals to print independently
		log.info("Sale completed successfully: " + salesNumber + ". Printing handled by frontend.");

		if (tillEvents != null) tillEvents.saleValidated(salesHeader, salesLines.size(), payments, request.getCartId(), false, null);
		return salesHeader;
	}

	/**
	 * Save a pending sale (without payments) - customer can continue later
	 */
	@Transactional(rollbackFor = Exception.class)
	public SalesHeader savePendingSale(ProcessSaleRequestDTO request, UserAccount currentUser) throws Exception {
		log.info("Saving pending sale for user: " + currentUser.getUsername());
		if (pendingTickets != null) pendingTickets.requireOn(); // 3.9.1
		checkQuantities(request);

		// Get current cashier session
		CashierSession currentSession = cashierSessionRepository
				.findByCashierAndStatus(currentUser, com.digithink.zsretail.core.model.enumeration.SessionStatus.OPENED)
				.orElseThrow(() -> new IllegalStateException("No open cashier session found"));

		// Generate sales number
		String salesNumber = generateSalesNumber();

		// Step D: the manual discounts need the role's right or a badge's grant (403 otherwise, nothing written)
		// 3.6.0: the customer selection off, another customer than the default one is refused first
		Customer tillCustomer = customerSelectionOff() ? tillCustomerWhenSelectionOff(request.getCustomerId(), null) : null;
		if (memberSaleCheck != null) { // 3.10.0, B4: the member prices, before the till rights
			memberSaleCheck.check(request, false, tillCustomer != null ? tillCustomer.getId() : request.getCustomerId(), null);
		}
		tillRightsGuard.checkSale(request, currentUser, currentSession, null, "PENDING " + salesNumber);
		ConventionSaleCheck.Result convention = checkConvention(request); // 3.6.0, B3: refused before anything is written

		checkSellers(request, false); // 3.7.0, sellers B4: a hold needs no seller, an unknown one is refused

		// Create sales header with PENDING status
		SalesHeader salesHeader = new SalesHeader();
		salesHeader.setSalesNumber(salesNumber);
		salesHeader.setSalesDate(LocalDateTime.now());
		salesHeader.setCreatedByUser(currentUser);
		salesHeader.setCashierSession(currentSession);
		salesHeader.setStatus(TransactionStatus.PENDING);
		salesHeader.setSubtotal(request.getSubtotal());
		salesHeader.setTaxAmount(request.getTaxAmount());
		salesHeader.setDiscountAmount(request.getDiscountAmount() != null ? request.getDiscountAmount() : 0.0);
		salesHeader.setDiscountPercentage(request.getDiscountPercentage());
		salesHeader.setTotalAmount(request.getTotalAmount());
		salesHeader.setPaidAmount(0.0); // No payment yet
		salesHeader.setChangeAmount(0.0);
		salesHeader.setNotes(request.getNotes());
		salesHeader.setTableNumber(request.getTableNumber());
		keepDiscountSource(salesHeader, request); // the till's rights: a recalled ticket keeps its sources
		stampConvention(salesHeader, convention);
		attachLoyaltyMember(salesHeader, request); // 3.9.1: the held ticket keeps its loyalty card (no point moves)
		salesHeader.setAppliedCodes(request.getAppliedCodes()); // 3.12.0: and its promo codes
		// completedDate is null for pending sales

		// The request's customer, else the default one (PASSENGER_CUSTOMER); 3.6.0: the selection off, the default one
		// (checked before the till rights)
		Customer customer = tillCustomer != null ? tillCustomer : requestedOrDefaultCustomer(request.getCustomerId());
		salesHeader.setCustomer(customer);

		// Save sales header
		salesHeader = save(salesHeader);
		log.info("Pending sales header created: " + salesHeader.getId());

		// Create sales lines
		List<SalesLine> salesLines = new ArrayList<>();
		List<SaleTagHooks.LineTags> lineTags = new ArrayList<>();
		for (ProcessSaleRequestDTO.SaleLineDTO lineDTO : request.getLines()) {
			Item item = itemRepository.findById(lineDTO.getItemId())
					.orElseThrow(() -> new IllegalArgumentException("Item not found: " + lineDTO.getItemId()));

			SalesLine salesLine = new SalesLine();
			salesLine.setSalesHeader(salesHeader);
			salesLine.setItem(item);
			salesLine.setQuantity(lineDTO.getQuantity());
			salesLine.setSellerId(sellerOf(lineDTO)); // 3.7.0, sellers B4

			// Apply pricing from PricingService (SalesPrice/SalesDiscount)
			applyPricingToSalesLine(salesLine, item, customer, lineDTO);
			keepDiscountSource(salesLine, lineDTO);

			stampConvention(salesLine, lineDTO); // 3.6.0, B3: the convention of its promotion
			salesLine = salesLineService.save(salesLine);
			salesLines.add(salesLine);
			addLineTags(lineTags, salesLine, lineDTO);
			log.info("Pending sales line created: " + salesLine.getId());
		}

		SaleTagHooks tagHook = saleTagHook();
		if (tagHook != null) {
			tagHook.ticketHeld(salesHeader, lineTags);
		}

		// Note: No payments are created for pending sales
		// Payments will be added when the sale is completed
		log.info("Pending sale saved successfully: " + salesNumber);

		if (tillEvents != null) tillEvents.pendingSaved(salesHeader, salesLines.size(), request.getCartId(), false);
		return salesHeader;
	}

	/**
	 * Update an existing pending sale's lines and totals (used when returning to table grid).
	 * Replaces all existing lines with the new ones from the request.
	 */
	@Transactional(rollbackFor = Exception.class)
	public SalesHeader updatePendingSale(Long salesHeaderId, ProcessSaleRequestDTO request, UserAccount currentUser)
			throws Exception {
		log.info("Updating pending sale: " + salesHeaderId + " for user: " + currentUser.getUsername());
		if (pendingTickets != null) pendingTickets.requireOn(); // 3.9.1
		checkQuantities(request);

		SalesHeader salesHeader = findById(salesHeaderId)
				.orElseThrow(() -> new IllegalArgumentException("Pending sale not found: " + salesHeaderId));

		if (salesHeader.getStatus() != TransactionStatus.PENDING) {
			throw new IllegalStateException(
					"Sale is not in PENDING status. Current status: " + salesHeader.getStatus());
		}

		// Step D: a manual discount the ticket did not hold needs the role's right or a badge's grant; read before the
		// header and the lines are replaced (what the ticket held passes). The grants are of the user's open session.
		CashierSession openSession = cashierSessionRepository
				.findByCashierAndStatus(currentUser, com.digithink.zsretail.core.model.enumeration.SessionStatus.OPENED)
				.orElse(null);
		// 3.6.0: the customer selection off, the ticket ends with the default customer or is refused first (a ticket held
		// with a customer before the switch: the till sends the default one, the ticket takes it)
		Customer tillCustomer = customerSelectionOff()
				? tillCustomerWhenSelectionOff(request.getCustomerId(), salesHeader.getCustomer()) : null;
		if (memberSaleCheck != null) { // 3.10.0, B4: the member prices, before the till rights
			memberSaleCheck.check(request, false, pricedFor(tillCustomer, request, salesHeader), salesHeader);
		}
		tillRightsGuard.checkSale(request, currentUser, openSession, salesHeader, "PENDING " + salesHeader.getSalesNumber());
		ConventionSaleCheck.Result convention = checkConvention(request); // 3.6.0, B3: refused before anything is written
		checkSellers(request, false); // 3.7.0, sellers B4: a hold needs no seller, an unknown one is refused
		MemberSaleCheck.Removed memberPrice = memberSaleCheck == null ? null : memberSaleCheck.removedFrom(salesHeader, request);

		// Update header totals
		salesHeader.setSubtotal(request.getSubtotal());
		salesHeader.setTaxAmount(request.getTaxAmount());
		salesHeader.setDiscountAmount(request.getDiscountAmount() != null ? request.getDiscountAmount() : 0.0);
		salesHeader.setDiscountPercentage(request.getDiscountPercentage());
		salesHeader.setTotalAmount(request.getTotalAmount());
		salesHeader.setNotes(request.getNotes());
		if (request.getTableNumber() != null) {
			salesHeader.setTableNumber(request.getTableNumber());
		}
		if (tillCustomer != null) {
			salesHeader.setCustomer(tillCustomer);
		} else if (request.getCustomerId() != null) {
			customerRepository.findById(request.getCustomerId()).ifPresent(salesHeader::setCustomer);
		}
		keepDiscountSource(salesHeader, request); // the till's rights: a recalled ticket keeps its sources
		stampConvention(salesHeader, convention);
		attachLoyaltyMember(salesHeader, request); // 3.9.1: the card it is held with now (none: taken off)
		salesHeader.setAppliedCodes(request.getAppliedCodes()); // 3.12.0: the promo codes of now

		salesHeader = save(salesHeader);

		// Replace all existing lines with the new ones
		salesLineRepository.deleteBySalesHeader(salesHeader);

		Customer customer = salesHeader.getCustomer();
		List<SaleTagHooks.LineTags> lineTags = new ArrayList<>();
		for (ProcessSaleRequestDTO.SaleLineDTO lineDTO : request.getLines()) {
			Item item = itemRepository.findById(lineDTO.getItemId())
					.orElseThrow(() -> new IllegalArgumentException("Item not found: " + lineDTO.getItemId()));

			SalesLine salesLine = new SalesLine();
			salesLine.setSalesHeader(salesHeader);
			salesLine.setItem(item);
			salesLine.setQuantity(lineDTO.getQuantity());
			salesLine.setSellerId(sellerOf(lineDTO)); // 3.7.0, sellers B4
			applyPricingToSalesLine(salesLine, item, customer, lineDTO);
			keepDiscountSource(salesLine, lineDTO);
			stampConvention(salesLine, lineDTO); // 3.6.0, B3: the convention of its promotion
			salesLineService.save(salesLine);
			addLineTags(lineTags, salesLine, lineDTO);
		}

		SaleTagHooks tagHook = saleTagHook();
		if (tagHook != null) {
			tagHook.ticketHeld(salesHeader, lineTags);
		}

		log.info("Pending sale updated successfully: " + salesHeader.getSalesNumber());
		if (tillEvents != null) tillEvents.pendingSaved(salesHeader, request.getLines().size(), request.getCartId(), true);
		if (tillEvents != null && memberPrice != null) tillEvents.memberPriceRemoved(salesHeader, memberPrice, request.getCartId());
		return salesHeader;
	}

	/**
	 * Complete a pending sale by adding payments
	 */
	@Transactional(rollbackFor = Exception.class)
	public SalesHeader completePendingSale(Long salesHeaderId, ProcessSaleRequestDTO request, UserAccount currentUser)
			throws Exception {
		log.info("Completing pending sale: " + salesHeaderId + " for user: " + currentUser.getUsername());
		checkQuantities(request);

		// Get the pending sale
		SalesHeader salesHeader = findById(salesHeaderId)
				.orElseThrow(() -> new IllegalArgumentException("Pending sale not found: " + salesHeaderId));

		// Verify it's actually pending
		if (salesHeader.getStatus() != TransactionStatus.PENDING) {
			throw new IllegalStateException(
					"Sale is not in PENDING status. Current status: " + salesHeader.getStatus());
		}

		// Verify session is still open
		CashierSession currentSession = cashierSessionRepository
				.findByCashierAndStatus(currentUser, com.digithink.zsretail.core.model.enumeration.SessionStatus.OPENED)
				.orElseThrow(() -> new IllegalStateException("No open cashier session found"));

		if (!salesHeader.getCashierSession().getId().equals(currentSession.getId())) {
			throw new IllegalStateException("Pending sale does not belong to current session");
		}

		// Step D: a manual discount the ticket did not hold needs the role's right or a badge's grant; read before the
		// header and the lines are replaced (what the ticket held passes)
		// 3.6.0: the customer selection off, the ticket ends with the default customer or is refused first (the selection
		// on: the held ticket's customer, as before)
		Customer tillCustomer = customerSelectionOff()
				? tillCustomerWhenSelectionOff(request.getCustomerId(), salesHeader.getCustomer()) : null;
		if (memberSaleCheck != null) { // 3.10.0, B4: the member prices, before the till rights
			memberSaleCheck.check(request, true, pricedFor(tillCustomer, request, salesHeader), salesHeader);
		}
		tillRightsGuard.checkSale(request, currentUser, currentSession, salesHeader, "SALE " + salesHeader.getSalesNumber());
		ConventionSaleCheck.Result convention = checkConvention(request); // 3.6.0, B3: refused before anything is written
		checkConventionPayments(convention, request.getPayments()); // 3.6.0 (ZEN): the convention's accepted methods
		// 3.6.0, limits L3: the card locked and counted again, before anything is written (a later part of a split
		// table is not a use)
		boolean limitAmountsSent = checkLimits(convention, request, salesHeader);
		checkSellers(request, true); // 3.7.0, sellers B4: before anything is written
		MemberSaleCheck.Removed memberPrice = memberSaleCheck == null ? null : memberSaleCheck.removedFrom(salesHeader, request);

		// Update totals (in case they changed)
		stampConvention(salesHeader, convention);
		salesHeader.setSubtotal(request.getSubtotal());
		salesHeader.setTaxAmount(request.getTaxAmount());
		salesHeader.setDiscountAmount(request.getDiscountAmount() != null ? request.getDiscountAmount() : 0.0);
		salesHeader.setDiscountPercentage(request.getDiscountPercentage());
		salesHeader.setTotalAmount(request.getTotalAmount());
		if (request.getNotes() != null) {
			salesHeader.setNotes(request.getNotes());
		} else if (PENDING_SALE_NOTE.equals(salesHeader.getNotes())) {
			// 3.2.0: the till's automatic text of a parked sale does not stay on the paid one (the till sent the
			// automatic "Payment via N method(s)" over it until 3.2.0)
			salesHeader.setNotes(null);
		}

		// Discount source tracking (header level)
		if (request.getDiscountSource() != null) {
			salesHeader.setDiscountSource(request.getDiscountSource());
			if ("PROMOTION".equals(request.getDiscountSource()) && request.getPromotionId() != null) {
				promotionRepository.findById(request.getPromotionId())
						.ifPresent(salesHeader::setPromotion);
			}
		}

		// Delete existing sales lines (in case items were added/removed/modified)
		salesLineRepository.deleteBySalesHeader(salesHeader);
		log.info("Deleted all old sales lines for pending sale: " + salesHeader.getId());

		// Get customer from existing sales header (3.6.0: the selection off, the default one)
		if (tillCustomer != null) {
			salesHeader.setCustomer(tillCustomer);
		}
		Customer customer = salesHeader.getCustomer();

		// Create new sales lines based on current cart (may have changed)
		List<SalesLine> salesLines = new ArrayList<>();
		List<SaleTagHooks.LineTags> lineTags = new ArrayList<>();
		for (ProcessSaleRequestDTO.SaleLineDTO lineDTO : request.getLines()) {
			Item item = itemRepository.findById(lineDTO.getItemId())
					.orElseThrow(() -> new IllegalArgumentException("Item not found: " + lineDTO.getItemId()));

			SalesLine salesLine = new SalesLine();
			salesLine.setSalesHeader(salesHeader);
			salesLine.setItem(item);
			salesLine.setUnitCost(frozenCost(item)); // the ticket is completed now
			salesLine.setQuantity(lineDTO.getQuantity());
			salesLine.setSellerId(sellerOf(lineDTO)); // 3.7.0, sellers B4

			// Apply pricing from PricingService (SalesPrice/SalesDiscount)
			applyPricingToSalesLine(salesLine, item, customer, lineDTO);

			// 2.2.1: a decimal quantity's amounts were computed by applyPricingToSalesLine, never taken from the till
			if (Quantities.isWhole(salesLine.getQuantity())) {
				if (lineDTO.getLineTotalIncludingVat() != null) {
					salesLine.setLineTotalIncludingVat(lineDTO.getLineTotalIncludingVat());
				} else {
					salesLine.setLineTotalIncludingVat(
							lineDTO.getLineTotal() + (salesLine.getVatAmount() != null ? salesLine.getVatAmount() : 0.0));
				}
			}

			// Discount source tracking (line level)
			if (lineDTO.getDiscountSource() != null) {
				salesLine.setDiscountSource(lineDTO.getDiscountSource());
				if ("PROMOTION".equals(lineDTO.getDiscountSource()) && lineDTO.getPromotionId() != null) {
					promotionRepository.findById(lineDTO.getPromotionId())
							.ifPresent(salesLine::setPromotion);
				}
			}

			if (limitAmountsSent) { // 3.6.0, limits L3: the till's amount, checked under the card's lock
				salesLine.setConventionAmount(lineDTO.getConventionAmount());
			}
			stampConvention(salesLine, lineDTO); // 3.6.0, B3: the convention of its promotion
			stampPromotionExtra(salesLine, lineDTO, salesLine.getQuantity()); // 3.11.0
			salesLine = salesLineService.save(salesLine);
			salesLines.add(salesLine);
			addLineTags(lineTags, salesLine, lineDTO);
			log.info("Created new sales line: " + salesLine.getId() + " for pending sale completion");

			// Create free line for FREE_QUANTITY promotions
			if (lineDTO.getFreeQuantity() != null && lineDTO.getFreeQuantity() > 0) {
				SalesLine freeLine = new SalesLine();
				freeLine.setSalesHeader(salesHeader);
				freeLine.setItem(item);
				freeLine.setUnitCost(frozenCost(item));
				freeLine.setQuantity(Quantities.of(lineDTO.getFreeQuantity()));
				freeLine.setSellerId(sellerOf(lineDTO)); // 3.7.0, sellers B4: its paid line's
				freeLine.setUnitPrice(lineDTO.getUnitPrice());
				freeLine.setLineTotal(0.0);
				freeLine.setDiscountPercentage(100.0);
				freeLine.setDiscountAmount(freeLineDiscountAmount(lineDTO)); // 3.1.0: TTC, as every other line
				freeLine.setDiscountSource("PROMOTION");
				freeLine.setVatPercent(lineDTO.getVatPercent() != null ? lineDTO.getVatPercent() : item.getDefaultVAT());
				freeLine.setVatAmount(0.0);
				freeLine.setUnitPriceIncludingVat(lineDTO.getUnitPriceIncludingVat());
				freeLine.setLineTotalIncludingVat(0.0);
				if (lineDTO.promotionOfFreeLine() != null) { // 3.12.0: the offer that gives them, not the paid pieces' promotion
					promotionRepository.findById(lineDTO.promotionOfFreeLine())
							.ifPresent(freeLine::setPromotion);
				}
				stampConvention(freeLine);
				freeLine = salesLineService.save(freeLine);
				salesLines.add(freeLine);
				log.info("Created free line (qty={}) for pending sale completion, item={}", lineDTO.getFreeQuantity(), item.getId());
			}
		}

		// Tax stamp line, as for a direct sale (the ticket's previous lines were deleted above)
		double taxStampAmount = addTaxStampLineIfEnabled(salesHeader, salesLines, request.getTaxStampAmount());
		warnIfDecimalLinesDifferFromTotals(salesHeader, salesLines);
		stampConventionUse(salesHeader, salesLines); // 3.6.0, limits L1 (the header saved below)

		// Attach the loyalty card sent at payment, as for a direct sale
		LoyaltyMember loyaltyMember = attachLoyaltyMember(salesHeader, request);

		// Create payments and update header paid/change (shared with processCompleteSale)
		List<Payment> payments = createAndSavePaymentsForSale(salesHeader, request, currentUser);

		// Update stock (standalone only; shared helper)
		decrementStockForSalesLines(salesLines, salesHeader);

		// Mark header completed and persist
		UserAccount heldBy = takeHeldTicket(salesHeader, currentUser); // 3.9.0: the ticket is who pays it's
		salesHeader.setAppliedCodes(null); // 3.12.0: of a held ticket only
		salesHeader.setStatus(TransactionStatus.COMPLETED);
		salesHeader.setCompletedDate(LocalDateTime.now());
		salesHeader = save(salesHeader);

		// Loyalty points, as for a direct sale; before the export so the deduction is included
		salesHeader = processLoyaltyPoints(salesHeader, loyaltyMember, request, currentSession, taxStampAmount, salesLines);

		// I-48: HT and VAT after a ticket-wide reduction, as for a direct sale
		if (applyTicketReductionToTotals(salesHeader, salesLines)) {
			salesHeader = save(salesHeader);
		}

		SaleTagHooks tagHook = saleTagHook();
		if (tagHook != null) {
			tagHook.ticketCompleted(salesHeader, lineTags);
		}

		// 3.7.0, exchange 3d + 3e: the vouchers held at the head office, the last step of the sale
		if (networkVouchers != null) {
			networkVouchers.holdForSale(salesHeader, payments, null);
		}

		log.info("Pending sale completed successfully: " + salesHeader.getSalesNumber());

		triggerSessionExportForPayments(payments, salesHeader);

		if (tillEvents != null) tillEvents.saleValidated(salesHeader, salesLines.size(), payments, request.getCartId(), true, null, heldBy);
		if (tillEvents != null && memberPrice != null) tillEvents.memberPriceRemoved(salesHeader, memberPrice, request.getCartId());
		return salesHeader;
	}

	/**
	 * 3.9.0, "passation de caisse" step 4b: while the change of cashier is on, a held ticket becomes the one of who pays it
	 * or cancels it (the reports per cashier count it for them); off, it keeps who put it on hold, as before.
	 * @return who put it on hold when it is another user, for the event; null when nothing changed hands
	 */
	private UserAccount takeHeldTicket(SalesHeader ticket, UserAccount user) {
		if (cashierChangeSetting == null || cashierChangeSetting.mode() == CashierChangeMode.OFF) {
			return null;
		}
		UserAccount first = ticket.getCreatedByUser();
		ticket.setCreatedByUser(user);
		return first == null || first.getId().equals(user.getId()) ? null : first;
	}

	/**
	 * Get regular pending sales for current session (excludes table-linked tickets).
	 * Used for the pending tickets panel in ItemSelection — table tickets are managed separately.
	 */
	public List<SalesHeader> getPendingSalesForSession(CashierSession session) {
		return salesHeaderRepository.findByCashierSessionAndStatusAndTableNumberIsNull(session, TransactionStatus.PENDING);
	}

	/**
	 * Get table-linked pending tickets for current session (tableNumber IS NOT NULL).
	 * Used by the table selection grid to show occupied tables and their totals.
	 */
	/**
	 * 3.6.0, conventions C4: the parts of a table ticket already paid apart (split-and-pay), counted in its session:
	 * the till locks the ticket's convention card once one is paid (those parts were paid with it).
	 */
	public long splitPartsPaid(SalesHeader tableTicket) {
		return salesHeaderRepository.countByCashierSessionAndStatusAndNotes(tableTicket.getCashierSession(),
				TransactionStatus.COMPLETED, SPLIT_FROM + tableTicket.getSalesNumber());
	}

	public List<SalesHeader> getTableTicketsForSession(CashierSession session) {
		return salesHeaderRepository.findByCashierSessionAndStatusAndTableNumberIsNotNull(session, TransactionStatus.PENDING);
	}

	/**
	 * Split-bill: pay for a subset of lines from a pending table ticket.
	 * 1. Creates a new COMPLETED SalesHeader with only the selected lines (their discount source and promotion kept),
	 *    and decrements their stock with their SALE movements, as every completed sale (3.1.2: before, never).
	 * 2. Removes those lines from the original pending ticket and recalculates its totals.
	 * 3. If the original ticket has no remaining lines, cancels it (table becomes free).
	 * Returns the new completed SalesHeader for receipt printing.
	 */
	@Transactional(rollbackFor = Exception.class)
	public SalesHeader splitAndPay(Long originalId, SplitBillRequestDTO request, UserAccount currentUser)
			throws Exception {

		// 1. Load and validate the original pending ticket
		SalesHeader original = findById(originalId)
				.orElseThrow(() -> new IllegalArgumentException("Ticket not found: " + originalId));
		if (original.getStatus() != TransactionStatus.PENDING) {
			throw new IllegalStateException("Only PENDING tickets can be split");
		}
		if (request.getSelectedLineIds() == null || request.getSelectedLineIds().isEmpty()) {
			throw new IllegalArgumentException("At least one line must be selected for split payment");
		}
		// 3.6.0: the customer selection off, the part paid ends with the default customer or is refused first
		Customer tillCustomer = customerSelectionOff()
				? tillCustomerWhenSelectionOff(request.getCustomerId(), original.getCustomer()) : null;

		List<SalesLine> allLines = salesLineRepository.findBySalesHeader(original);
		List<SalesLine> selectedLines = allLines.stream()
				.filter(l -> request.getSelectedLineIds().contains(l.getId()))
				.collect(java.util.stream.Collectors.toList());
		if (selectedLines.isEmpty()) {
			throw new IllegalArgumentException("None of the selected line IDs found on this ticket");
		}
		// 3.6.0, S1: the part's share of the ticket discount (the cart pass on the table before and after the part leaves);
		// the total the split window showed must be the one saved (the offer may have changed since: refused, nothing written)
		SplitTicketDiscount.Share share = splitShare(original, allLines, request.getSelectedLineIds(),
				request.getAppliedCodes());
		if (memberSaleCheck != null) { // 3.10.0, B4: a table with a member price is not paid in parts
			memberSaleCheck.checkSplit(original, allLines, share);
		}
		// (only with a share: a table without a ticket discount is split exactly as before, its totals as sent)
		if (share.any() && (request.getTotalAmount() == null || Math.abs(request.getTotalAmount() - share.total) > 0.0005)) {
			throw new IllegalStateException("Le montant de cette partie a changé (" + String.format(java.util.Locale.ROOT, "%.3f", share.total)
					+ " TND au lieu de " + (request.getTotalAmount() == null ? "—" : String.format(java.util.Locale.ROOT, "%.3f", request.getTotalAmount())) + ") : rouvrez le partage et confirmez"
					+ " le nouveau montant.");
		}
		// 3.6.0, B3: the lines paid now against the held ticket's card, at the split (refused before anything is written);
		// S1: and the ticket discount's promotion when it is reserved to a convention, as a sale's
		ConventionSaleCheck.Result convention = conventionSaleCheck == null ? ConventionSaleCheck.Result.NONE
				: conventionSaleCheck.checkSplit(original, selectedLines, share.any() ? share.conventionId : null);
		if (conventionPaymentMethodCheck != null && request.getPayments() != null) { // 3.6.0 (ZEN): the accepted methods
			List<Long> methodIds = new ArrayList<>();
			for (SplitBillRequestDTO.PaymentDTO payment : request.getPayments()) {
				if (payment != null) {
					methodIds.add(payment.getPaymentMethodId());
				}
			}
			conventionPaymentMethodCheck.check(convention.conventionId, methodIds);
		}
		checkSplitLimits(convention, original, selectedLines, share); // 3.6.0, limits L3: before anything is written
		if (sellerLines != null) { // 3.7.0, sellers B4: the lines paid now, each with its stored seller
			sellerLines.checkSplit(selectedLines);
		}

		// 2. Resolve customer
		Customer customer = original.getCustomer();
		if (tillCustomer != null) {
			customer = tillCustomer;
		} else if (request.getCustomerId() != null) {
			customer = customerRepository.findById(request.getCustomerId()).orElse(customer);
		}

		// 3. Create the new completed SalesHeader for the split portion
		String salesNumber = generateSalesNumber();
		SalesHeader splitHeader = new SalesHeader();
		splitHeader.setSalesNumber(salesNumber);
		splitHeader.setSalesDate(LocalDateTime.now());
		splitHeader.setCreatedByUser(currentUser);
		splitHeader.setCashierSession(original.getCashierSession());
		splitHeader.setStatus(TransactionStatus.COMPLETED);
		splitHeader.setCustomer(customer);
		splitHeader.setSubtotal(request.getSubtotal());
		splitHeader.setTaxAmount(request.getTaxAmount());
		splitHeader.setDiscountAmount(0.0);
		splitHeader.setTotalAmount(request.getTotalAmount());
		if (share.any()) { // 3.6.0, S1: its share of the ticket discount, stored as a sale's (HT and VAT below, I-48)
			splitHeader.setDiscountAmount(share.discount);
			splitHeader.setDiscountPercentage(share.discountPercentage);
			splitHeader.setDiscountSource("PROMOTION");
			splitHeader.setPromotion(share.promotionId == null ? null : promotionRepository.findById(share.promotionId).orElse(null));
			splitHeader.setTotalAmount(share.total);
		}
		splitHeader.setPaidAmount(request.getPaidAmount());
		boolean splitHasCash = request.getPayments() != null && request.getPayments().stream().anyMatch(p -> {
			PaymentMethod pm = paymentMethodRepository.findById(p.getPaymentMethodId()).orElse(null);
			return pm != null && pm.getType() == PaymentMethodType.CLIENT_ESPECES;
		});
		double splitChange = request.getChangeAmount() != null ? request.getChangeAmount() : 0.0;
		splitHeader.setChangeAmount((splitChange > 0 && splitHasCash) ? splitChange : 0.0);
		splitHeader.setCompletedDate(LocalDateTime.now());
		splitHeader.setNotes(SPLIT_FROM + original.getSalesNumber());
		splitHeader.setTableNumber(original.getTableNumber());
		stampConvention(splitHeader, convention); // 3.6.0, B3: the held ticket's card, checked above
		splitHeader = save(splitHeader);

		// 4. Copy selected lines to the new header
		List<SalesLine> splitLines = new ArrayList<>();
		for (SalesLine origLine : selectedLines) {
			SalesLine newLine = new SalesLine();
			newLine.setSalesHeader(splitHeader);
			newLine.setItem(origLine.getItem());
			newLine.setUnitCost(frozenCost(origLine.getItem())); // the split ticket is completed here
			newLine.setQuantity(origLine.getQuantity());
			newLine.setUnitPrice(origLine.getUnitPrice());
			newLine.setLineTotal(origLine.getLineTotal());
			newLine.setDiscountPercentage(origLine.getDiscountPercentage());
			newLine.setDiscountAmount(origLine.getDiscountAmount());
			newLine.setVatPercent(origLine.getVatPercent());
			newLine.setVatAmount(origLine.getVatAmount());
			newLine.setUnitPriceIncludingVat(origLine.getUnitPriceIncludingVat());
			newLine.setLineTotalIncludingVat(origLine.getLineTotalIncludingVat());
			newLine.setDiscountSource(origLine.getDiscountSource());
			newLine.setPromotion(origLine.getPromotion());
			newLine.setPromotionExtraPercentage(origLine.getPromotionExtraPercentage()); // 3.11.0: as stored at the hold
			newLine.setPromotionExtraAmount(origLine.getPromotionExtraAmount());
			newLine.setConventionId(origLine.getConventionId()); // 3.6.0, B3: as stored at the hold
			newLine.setSellerId(origLine.getSellerId()); // 3.7.0, sellers B4: as stored at the hold
			splitLines.add(salesLineService.save(newLine));
		}
		if (stampConventionUse(splitHeader, splitLines)) { // 3.6.0, limits L1: the part's amounts and its use
			splitHeader = save(splitHeader);
		}

		// 3.6.0, S1: a part with a share of the ticket discount gets its HT and VAT from what it pays, as a sale (I-48)
		if (share.any() && applyTicketReductionToTotals(splitHeader, splitLines)) {
			splitHeader = save(splitHeader);
		}

		// The stock of the lines paid now, with their SALE movements (the lines left go out when they are paid)
		decrementStockForSalesLines(splitLines, splitHeader);

		// 5. Create payments for the split header
		if (request.getPayments() != null) {
			for (SplitBillRequestDTO.PaymentDTO payDTO : request.getPayments()) {
				PaymentMethod method = paymentMethodRepository.findById(payDTO.getPaymentMethodId())
						.orElseThrow(() -> new IllegalArgumentException("Payment method not found: " + payDTO.getPaymentMethodId()));
				refuseScannedTickets(method);
				Payment payment = new Payment();
				payment.setSalesHeader(splitHeader);
				payment.setPaymentMethod(method);
				payment.setTotalAmount(payDTO.getAmount());
				payment.setTitleNumber(payDTO.getTitleNumber());
				payment.setDueDate(payDTO.getDueDate());
				payment.setDrawerName(payDTO.getDrawerName());
				payment.setIssuingBank(payDTO.getIssuingBank());
				paymentService.save(payment);
			}
		}

		// 6. Remove selected lines from original and recalculate totals
		java.util.Set<Long> selectedIds = new java.util.HashSet<>(request.getSelectedLineIds());
		List<SalesLine> remainingLines = allLines.stream()
				.filter(l -> !selectedIds.contains(l.getId()))
				.collect(java.util.stream.Collectors.toList());

		for (SalesLine toRemove : selectedLines) {
			salesLineRepository.delete(toRemove);
		}

		if (remainingLines.isEmpty()) {
			// Table is now empty — cancel the original ticket
			original.setStatus(TransactionStatus.CANCELLED);
			save(original);
			log.info("Split-bill: original ticket {} cancelled (all lines paid)", original.getSalesNumber());
		} else {
			// Recalculate totals from remaining lines
			double newSubtotal = remainingLines.stream().mapToDouble(l -> l.getLineTotal() != null ? l.getLineTotal() : 0.0).sum();
			double newTax = remainingLines.stream().mapToDouble(l -> l.getVatAmount() != null ? l.getVatAmount() : 0.0).sum();
			double newTotal = remainingLines.stream().mapToDouble(l -> l.getLineTotalIncludingVat() != null ? l.getLineTotalIncludingVat() : 0.0).sum();
			original.setSubtotal(newSubtotal);
			original.setTaxAmount(newTax);
			original.setTotalAmount(newTotal);
			original.setDiscountAmount(0.0);
			save(original);
			log.info("Split-bill: original ticket {} updated, {} lines remaining", original.getSalesNumber(), remainingLines.size());
		}

		log.info("Split-bill completed: new ticket {}, original {}", splitHeader.getSalesNumber(), original.getSalesNumber());
		if (tillEvents != null) tillEvents.saleValidated(splitHeader, selectedLines.size(), null, null, false, original.getSalesNumber());
		return splitHeader;
	}

	/**
	 * 3.6.0, S1: the split window's preview of a part: its lines' TTC, its share of the ticket discount, what it pays.
	 * Reads only. The same computation as the split itself.
	 * @param appliedCodes 3.12.0: the promo codes typed at the till (null: none, a till of before)
	 */
	public SplitTicketDiscount.Share splitPreview(Long originalId, List<Long> selectedLineIds, List<String> appliedCodes) {
		SalesHeader original = findById(originalId)
				.orElseThrow(() -> new IllegalArgumentException("Ticket not found: " + originalId));
		if (original.getStatus() != TransactionStatus.PENDING) {
			throw new IllegalStateException("Only PENDING tickets can be split");
		}
		List<SalesLine> allLines = salesLineRepository.findBySalesHeader(original);
		SplitTicketDiscount.Share share = splitShare(original, allLines, selectedLineIds, appliedCodes);
		if (memberSaleCheck != null) { // 3.10.0, B4: as the split itself, said before the cashier takes the money
			memberSaleCheck.checkSplit(original, allLines, share);
		}
		return share;
	}

	/** S1: the share, or none (no ticket discount computed: the split as before 3.6.0). */
	private SplitTicketDiscount.Share splitShare(SalesHeader original, List<SalesLine> allLines, List<Long> selectedLineIds,
			List<String> appliedCodes) {
		if (splitTicketDiscount != null) {
			return splitTicketDiscount.of(original, allLines, selectedLineIds, appliedCodes);
		}
		java.util.Set<Long> ids = new java.util.HashSet<>(selectedLineIds);
		List<SalesLine> part = allLines.stream().filter(l -> ids.contains(l.getId())).collect(java.util.stream.Collectors.toList());
		return SplitTicketDiscount.none(SplitTicketDiscount.ttc(part));
	}

	/**
	 * Transfer a pending table ticket to a different table number.
	 * Target table must not already have a pending ticket.
	 */
	@Transactional(rollbackFor = Exception.class)
	public void transferTable(Long salesHeaderId, Integer targetTableNumber) throws Exception {
		SalesHeader salesHeader = findById(salesHeaderId)
				.orElseThrow(() -> new IllegalArgumentException("Ticket not found: " + salesHeaderId));
		if (salesHeader.getStatus() != TransactionStatus.PENDING) {
			throw new IllegalStateException("Only PENDING tickets can be transferred");
		}
		// Check target table is free
		boolean targetOccupied = salesHeaderRepository
				.findByCashierSessionAndStatusAndTableNumberIsNotNull(salesHeader.getCashierSession(), TransactionStatus.PENDING)
				.stream()
				.anyMatch(h -> targetTableNumber.equals(h.getTableNumber()));
		if (targetOccupied) {
			throw new IllegalStateException("Target table " + targetTableNumber + " is already occupied");
		}
		salesHeader.setTableNumber(targetTableNumber);
		save(salesHeader);
		log.info("Table ticket {} transferred to table {}", salesHeaderId, targetTableNumber);
	}

	/**
	 * I-48 (3.1.0): a ticket with a ticket-wide reduction (ticket discount, cart promotion, loyalty points) gets its HT
	 * and VAT from what was paid: the goods total after the reduction, spread over the VAT rates in proportion to the
	 * lines' TTC exactly as the ticket X / Z spread it ({@link SessionReportService#addTicketTtcByRate},
	 * {@link SessionReportService#vatLines}), so subtotal + VAT = total to the millime and the receipt, the ticket, the
	 * head office copy and the X / Z give one VAT. The subtotal keeps the fiscal stamp, as the till sends it. The lines
	 * keep their amounts before the reduction (the returns, the ERP export and the sales report apply it).
	 *
	 * @return false, and nothing changed, for a ticket without a ticket-wide reduction: the till's values stay
	 */
	static boolean applyTicketReductionToTotals(SalesHeader salesHeader, List<SalesLine> salesLines) {
		double discount = salesHeader.getDiscountAmount() != null ? salesHeader.getDiscountAmount() : 0.0;
		double points = salesHeader.getLoyaltyDeductionAmount() != null ? salesHeader.getLoyaltyDeductionAmount() : 0.0;
		if ((discount <= 0 && points <= 0) || salesHeader.getTotalAmount() == null) {
			return false;
		}
		Map<Integer, Double> ttcByRate = new TreeMap<>();
		double[] totalAndStamp = SessionReportService.addTicketTtcByRate(salesHeader, salesLines, ttcByRate);
		BigDecimal total = BigDecimal.valueOf(totalAndStamp[0]).setScale(3, RoundingMode.HALF_UP);
		BigDecimal stamp = BigDecimal.valueOf(totalAndStamp[1]).setScale(3, RoundingMode.HALF_UP);
		BigDecimal vat = SessionReportService.vatLines(ttcByRate, total.subtract(stamp)).stream()
				.map(line -> BigDecimal.valueOf(line.getVatAmount())).reduce(BigDecimal.ZERO, BigDecimal::add);
		salesHeader.setTaxAmount(vat.doubleValue());
		salesHeader.setSubtotal(total.subtract(vat).doubleValue());
		return true;
	}

	/**
	 * 3.1.0: the discount of the free-item line of a FREE_QUANTITY promotion: the free pieces' TTC value,
	 * unitPriceIncludingVat x freeQuantity, the whole line's TTC discount as every other line stores it (it was
	 * unitPrice x freeQuantity, an HT amount: 1.900 too low on a free 10.000 HT item at 19 %).
	 */
	static double freeLineDiscountAmount(ProcessSaleRequestDTO.SaleLineDTO lineDTO) {
		if (lineDTO.getUnitPriceIncludingVat() == null || lineDTO.getFreeQuantity() == null) {
			return 0.0;
		}
		return lineDTO.getUnitPriceIncludingVat() * lineDTO.getFreeQuantity();
	}

	/**
	 * Tax stamp (timbre fiscal): adds one TAX_STAMP line per receipt when ENABLE_TAX_STAMP is true
	 * (e.g. Tunisia 100 millimes). Header totals are set from the request; the frontend includes
	 * the stamp in them when enabled. Shared by processCompleteSale and completePendingSale.
	 * <p>
	 * 3.12.0: the stamp the till counted in these totals ({@code sent}) is the ticket's when it was really in force
	 * (TaxStampRule.ofTicket): the setting changed while the cart was open (by the store, or by its head office) counts from the
	 * next ticket. Before, the line had the new stamp and the total the old one. Nothing sent: the present setting.
	 *
	 * @return the stamp amount in TND, or 0 when no stamp line was added
	 */
	private double addTaxStampLineIfEnabled(SalesHeader salesHeader, List<SalesLine> salesLines, Double sent) throws Exception {
		Item taxStampItem = taxStampItem();
		double present = taxStampItem == null ? 0.0 : taxStampAmount();
		double stampAmount = sent == null ? present : Quantities.roundAmount(taxStampRule.ofTicket(sent, () -> present));
		if (stampAmount != present) {
			log.warn("Ticket {}: the fiscal stamp changed while it was open, it keeps the one of its total: {} instead of {}",
					salesHeader.getSalesNumber(), stampAmount, present);
			if (stampAmount == 0.0) {
				return 0.0;
			}
			if (taxStampItem == null) {
				taxStampItem = itemRepository.findByItemCode(TaxStampRule.ITEM_CODE).orElse(null);
			}
		}
		if (taxStampItem == null) {
			return 0.0;
		}
		SalesLine taxStampLine = new SalesLine();
		taxStampLine.setSalesHeader(salesHeader);
		taxStampLine.setItem(taxStampItem);
		taxStampLine.setQuantity(BigDecimal.ONE);
		taxStampLine.setUnitPrice(stampAmount);
		taxStampLine.setLineTotal(stampAmount);
		taxStampLine.setVatPercent(0);
		taxStampLine.setVatAmount(0.0);
		taxStampLine.setUnitPriceIncludingVat(stampAmount);
		taxStampLine.setLineTotalIncludingVat(stampAmount);
		taxStampLine = salesLineService.save(taxStampLine);
		salesLines.add(taxStampLine);
		log.info("Tax stamp line added: {} TND", stampAmount);
		return stampAmount;
	}

	/** 3.10.0, B4: the customer a held ticket is priced for: the default one (selection off), the request's, its own. */
	private static Long pricedFor(Customer tillCustomer, ProcessSaleRequestDTO request, SalesHeader held) {
		return tillCustomer != null ? tillCustomer.getId() : request.getCustomerId() != null ? request.getCustomerId()
				: held.getCustomer() != null ? held.getCustomer().getId() : null;
	}

	/** The stamp's item, null when no stamp is added (the setting off, or no item). */
	private Item taxStampItem() {
		// 2.2.1: the rule of TaxStampRule (true in any case or 1, and the item), the one GET /config sends to the till
		Optional<GeneralSetup> enableTaxStampOpt = generalSetupRepository.findByCode(TaxStampRule.SETTING);
		if (!enableTaxStampOpt.isPresent() || !TaxStampRule.settingOn(enableTaxStampOpt.get().getValeur())) {
			return null;
		}
		Optional<Item> taxStampItemOpt = itemRepository.findByItemCode(TaxStampRule.ITEM_CODE);
		if (!taxStampItemOpt.isPresent()) {
			log.warn("Tax stamp enabled but TAX_STAMP item not found");
			return null;
		}
		return taxStampItemOpt.get();
	}

	/** The stamp in TND (TAX_STAMP_VALUE_MILLIMES). */
	private double taxStampAmount() {
		return TaxStampRule.amountOf(
				generalSetupRepository.findByCode(TaxStampRule.AMOUNT_SETTING).map(GeneralSetup::getValeur).orElse(null));
	}

	/**
	 * Attaches the loyalty card sent with the sale, or with the ticket put on hold (3.9.1). Returns the member, or null.
	 * 3.9.1: without one the ticket has none: a held ticket whose card was taken off at the till does not keep it.
	 */
	private LoyaltyMember attachLoyaltyMember(SalesHeader salesHeader, ProcessSaleRequestDTO request) {
		LoyaltyMember loyaltyMember = request.getLoyaltyMemberId() == null ? null
				: loyaltyMemberRepository.findById(request.getLoyaltyMemberId()).orElse(null);
		salesHeader.setLoyaltyMember(loyaltyMember);
		return loyaltyMember;
	}

	/**
	 * Redeems then earns loyalty points once the sale is saved. Shared by processCompleteSale and
	 * completePendingSale; must run before the NAV export so the points deduction is included.
	 * Errors are deliberately not caught: redeemPoints/earnPoints are @Transactional and join the
	 * sale's transaction, so a failure there rolls the whole sale back in any case. Letting it
	 * propagate gives the POS the real reason (e.g. "Insufficient points") instead of Spring's
	 * generic UnexpectedRollbackException.
	 */
	private SalesHeader processLoyaltyPoints(SalesHeader salesHeader, LoyaltyMember loyaltyMember,
			ProcessSaleRequestDTO request, CashierSession currentSession, double taxStampAmount, List<SalesLine> salesLines)
			throws Exception {
		if (loyaltyMember == null) {
			checkPointsPayAll(salesHeader, request, salesLines);
			return salesHeader;
		}
		// Redeem points first (if requested)
		int pointsToRedeem = request.getLoyaltyPointsToRedeem() != null ? request.getLoyaltyPointsToRedeem() : 0;
		if (pointsToRedeem > 0) {
			// 3.11.0: the limit from the ticket's own lines, never from the total the till sends
			double deduction = loyaltyService.redeemPoints(loyaltyMember.getId(), pointsToRedeem, salesHeader,
					currentSession, taxStampAmount, goodsToPay(salesHeader, salesLines));
			salesHeader.setLoyaltyPointsRedeemed(pointsToRedeem);
			salesHeader.setLoyaltyDeductionAmount(deduction);
		}
		checkPointsPayAll(salesHeader, request, salesLines);

		// Earn points on the sale total (always, after redemption)
		int earned = loyaltyService.earnPoints(loyaltyMember.getId(), salesHeader, currentSession, taxStampAmount);
		if (earned > 0) {
			salesHeader.setLoyaltyPointsEarned(earned);
		}

		return save(salesHeader);
	}

	/**
	 * 3.11.0: what is to be paid for the goods, from the ticket's own lines as saved: their TTC less the ticket discount
	 * (its amount, else its percentage), the fiscal stamp apart, before the points. As the payment page works it out.
	 */
	static double goodsToPay(SalesHeader salesHeader, List<SalesLine> salesLines) {
		double goods = ReturnHeaderService.goodsAndStamp(salesLines)[0];
		double discount = 0.0;
		if (positive(salesHeader.getDiscountAmount())) {
			discount = salesHeader.getDiscountAmount();
		} else if (positive(salesHeader.getDiscountPercentage())) {
			discount = Quantities.roundAmount(goods * salesHeader.getDiscountPercentage() / 100.0);
		}
		return Quantities.roundAmount(Math.max(0.0, goods - discount));
	}

	/**
	 * 3.11.0: a ticket paid with loyalty points only, sent with an empty list of payments (never an absent one), a total of 0
	 * and a member's points. Any other sale needs a payment. That the points really pay it is checked once they are counted
	 * ({@link #checkPointsPayAll}).
	 */
	public static boolean paidWithPointsOnly(ProcessSaleRequestDTO request) {
		return request.getPayments() != null && request.getPayments().isEmpty() && request.getTotalAmount() != null
				&& Quantities.roundAmount(request.getTotalAmount()) == 0.0 && request.getLoyaltyMemberId() != null
				&& request.getLoyaltyPointsToRedeem() != null && request.getLoyaltyPointsToRedeem() > 0;
	}

	/**
	 * 3.11.0: a sale without a payment is refused, all rolled back, unless its points took off the whole of its lines, the
	 * stamp included (points never pay it: with a stamp there is always a payment).
	 */
	private static void checkPointsPayAll(SalesHeader salesHeader, ProcessSaleRequestDTO request, List<SalesLine> salesLines) {
		if (!paidWithPointsOnly(request)) {
			return;
		}
		double stamp = ReturnHeaderService.goodsAndStamp(salesLines)[1];
		double points = salesHeader.getLoyaltyDeductionAmount() != null ? salesHeader.getLoyaltyDeductionAmount() : 0.0;
		double left = Quantities.roundAmount(goodsToPay(salesHeader, salesLines) + stamp - points);
		if (points <= 0.0 || left > 0.0) {
			throw new IllegalArgumentException("The loyalty points do not pay the whole ticket (" + millimes(left)
					+ " left): at least one payment method is required");
		}
	}

	/**
	 * Single place for creating and saving payments for a sale. Updates the header's paidAmount and changeAmount.
	 * Used by both processCompleteSale and completePendingSale.
	 */
	private List<Payment> createAndSavePaymentsForSale(SalesHeader salesHeader, ProcessSaleRequestDTO request,
			UserAccount currentUser) throws Exception {
		if (request.getPayments() == null || request.getPayments().isEmpty() && !paidWithPointsOnly(request)) {
			throw new IllegalArgumentException("At least one payment method is required");
		}
		validateCashPlafond(request.getPayments());

		List<Payment> payments = new ArrayList<>();
		Double totalPaid = 0.0;

		// 3.2.0, step 4: the scanned tickets pay after the other non-cash payments and before cash (the change comes
		// from cash only): what is left for them is the total minus the payments that are neither cash nor tickets
		BigDecimal ticketsRest = BigDecimal.valueOf(request.getTotalAmount() == null ? 0.0
				: Quantities.roundAmount(request.getTotalAmount()));
		for (ProcessSaleRequestDTO.PaymentDTO paymentDTO : request.getPayments()) {
			PaymentMethod method = paymentDTO.getPaymentMethodId() == null ? null
					: paymentMethodRepository.findById(paymentDTO.getPaymentMethodId()).orElse(null);
			if (method != null && !isScannedTickets(method) && method.getType() != PaymentMethodType.CLIENT_ESPECES
					&& paymentDTO.getAmount() != null && paymentDTO.getAmount() > 0) {
				ticketsRest = ticketsRest.subtract(BigDecimal.valueOf(Quantities.roundAmount(paymentDTO.getAmount())));
			}
		}
		Set<String> scannedBarcodes = new HashSet<>();

		for (ProcessSaleRequestDTO.PaymentDTO paymentDTO : request.getPayments()) {
			if (paymentDTO.getPaymentMethodId() == null) {
				throw new IllegalArgumentException("Payment method ID is required for all payments");
			}
			PaymentMethod paymentMethod = paymentMethodRepository.findById(paymentDTO.getPaymentMethodId()).orElseThrow(
					() -> new IllegalArgumentException("Payment method not found: " + paymentDTO.getPaymentMethodId()));

			// 3.2.0, step 4: a scanned-tickets method: the barcodes only (any amount sent is ignored), read and counted
			// here, one payment per ticket
			if (isScannedTickets(paymentMethod)) {
				List<Payment> ticketPayments = scannedTicketService.pay(salesHeader, paymentMethod,
						paymentDTO.getBarcodes(), ticketsRest, currentUser, scannedBarcodes);
				for (Payment ticketPayment : ticketPayments) {
					ticketsRest = ticketsRest.subtract(BigDecimal.valueOf(ticketPayment.getTotalAmount()));
					totalPaid += ticketPayment.getTotalAmount();
					payments.add(ticketPayment);
				}
				continue;
			}
			if (paymentDTO.getBarcodes() != null && !paymentDTO.getBarcodes().isEmpty()) {
				throw new IllegalArgumentException("Barcodes are taken by a scanned-tickets method only, not by "
						+ paymentMethod.getName());
			}
			if (paymentDTO.getAmount() == null || paymentDTO.getAmount() <= 0) {
				throw new IllegalArgumentException("Payment amount must be greater than 0");
			}

			if (paymentMethod.getType() == PaymentMethodType.RETURN_VOUCHER && networkVouchers != null
					&& networkVouchers.foreign(paymentDTO.getReference())) {
				// 3.7.0, exchange 3d: another store's voucher, nothing debited here; the head office checks and holds it
				// at the end of the sale (NetworkVouchers.holdForSale), the sale refused if it does not
			} else if (paymentMethod.getType() == PaymentMethodType.RETURN_VOUCHER) {
				if (paymentDTO.getReference() == null || paymentDTO.getReference().trim().isEmpty()) {
					throw new IllegalArgumentException("Voucher number is required for return voucher payment");
				}
				ReturnVoucher voucher = returnVoucherService.findByVoucherNumber(paymentDTO.getReference()).orElseThrow(
						() -> new IllegalArgumentException("Return voucher not found: " + paymentDTO.getReference()));
				if (!returnVoucherService.isVoucherValid(voucher)) {
					throw new IllegalStateException("Return voucher is not valid (expired or fully used)");
				}
				// 3.1.0 (test log I-07): the voucher is debited with the payment's amount as stored, to the millime
				double voucherDebit = Quantities.roundAmount(paymentDTO.getAmount());
				double remainingAmount = returnVoucherService.getRemainingAmount(voucher);
				if (voucherDebit > remainingAmount) {
					throw new IllegalArgumentException("Payment amount (" + paymentDTO.getAmount()
							+ ") exceeds remaining voucher amount (" + remainingAmount + ")");
				}
				returnVoucherService.useVoucherAmount(paymentDTO.getReference(), voucherDebit);
				paymentDTO.setReference(paymentDTO.getReference());
			}

			validateAdditionalPaymentFields(paymentMethod, paymentDTO);

			Payment payment = new Payment();
			payment.setSalesHeader(salesHeader);
			payment.setPaymentMethod(paymentMethod);
			payment.setCreatedByUser(currentUser);
			payment.setStatus(TransactionStatus.COMPLETED);
			payment.setTotalAmount(paymentDTO.getAmount());
			payment.setPaymentDate(LocalDateTime.now());
			payment.setPaymentReference(paymentDTO.getReference());
			payment.setNotes(paymentDTO.getNotes());
			populateAdditionalPaymentFields(payment, paymentDTO);

			payment = paymentService.save(payment);
			payments.add(payment);
			totalPaid += Quantities.roundAmount(paymentDTO.getAmount()); // I-07: as the payment is stored
			log.info("Payment created: {} - Method: {}, Amount: {}", payment.getId(), paymentMethod.getName(),
					paymentDTO.getAmount());
		}

		checkPaidCoversTotal(totalPaid, request.getTotalAmount());
		salesHeader.setPaidAmount(Quantities.roundAmount(totalPaid));
		boolean hasCashPayment = payments.stream()
				.anyMatch(p -> p.getPaymentMethod() != null
						&& p.getPaymentMethod().getType() == PaymentMethodType.CLIENT_ESPECES);
		salesHeader.setChangeAmount(changeAmount(totalPaid, request.getTotalAmount(), hasCashPayment));
		return payments;
	}

	/** The till's own tolerance: a ticket is paid when at most 0.010 remains (Payment.vue, isFullyPaid). */
	static final double PAID_SHORT_TOLERANCE = 0.010;

	/** The note the till writes on a parked sale (Payment.vue); cleared when the sale is paid without a note of its own. */
	static final String PENDING_SALE_NOTE = "Pending sale - customer will return";

	/**
	 * 3.1.0 (test log I-07): refuses a sale whose payments, rounded to the millime, fall short of the rounded total by
	 * more than the till's tolerance (0.010). Before, the server checked nothing.
	 */
	static void checkPaidCoversTotal(double paid, double total) {
		double shortBy = Quantities.roundAmount(Quantities.roundAmount(total) - Quantities.roundAmount(paid));
		if (shortBy > PAID_SHORT_TOLERANCE) {
			throw new IllegalArgumentException("Paid amount (" + millimes(paid) + ") is less than the ticket total ("
					+ millimes(total) + ")");
		}
	}

	/** 3.1.0 (test log I-07): the change, rounded paid minus rounded total, only with a cash payment; never below 0. */
	static double changeAmount(double paid, double total, boolean hasCashPayment) {
		double change = Quantities.roundAmount(Quantities.roundAmount(paid) - Quantities.roundAmount(total));
		return (change > 0 && hasCashPayment) ? change : 0.0;
	}

	private static String millimes(double amount) {
		return BigDecimal.valueOf(Quantities.roundAmount(amount)).setScale(3, RoundingMode.HALF_UP).toPlainString();
	}

	/**
	 * Change the payment method of a single payment on a COMPLETED ticket, WITHOUT
	 * changing any amount. Allowed only while the ticket's cashier session has not yet
	 * been synchronized with NAV (OPENED or CLOSED — never TERMINATED). The session is
	 * pessimistically locked for the whole operation, the ERP payment-export rows are
	 * rebuilt from the current payments, and (for CLOSED sessions) the frozen realCash
	 * is recomputed. Every change is recorded in {@link PaymentChangeLog}.
	 */
	@Transactional(rollbackFor = Exception.class)
	public Payment changePaymentMethod(Long salesHeaderId, ChangePaymentMethodRequestDTO request,
			UserAccount currentUser) throws Exception {
		if (request == null || request.getPaymentId() == null || request.getNewPaymentMethodId() == null) {
			throw new IllegalArgumentException("paymentId and newPaymentMethodId are required");
		}

		// Feature flag (GeneralSetup) — disabled by default.
		String featureEnabled = generalSetupRepository.findByCode("ENABLE_PAYMENT_METHOD_CHANGE")
				.map(GeneralSetup::getValeur).orElse("false");
		if (!"true".equalsIgnoreCase(featureEnabled)) {
			throw new IllegalStateException("Payment method change is disabled");
		}

		SalesHeader ticket = salesHeaderRepository.findById(salesHeaderId)
				.orElseThrow(() -> new IllegalArgumentException("Ticket not found: " + salesHeaderId));

		CashierSession session = ticket.getCashierSession();
		if (session == null) {
			throw new IllegalStateException("Ticket has no cashier session");
		}
		// Lock the session for the whole operation (serializes against the async export
		// creator and concurrent edits). Use the locked instance from here on.
		session = cashierSessionRepository.findByIdForUpdate(session.getId())
				.orElseThrow(() -> new IllegalStateException("Session not found"));

		// --- Guards ---
		if (ticket.getStatus() != TransactionStatus.COMPLETED) {
			throw new IllegalStateException("Only completed tickets can be modified");
		}
		if (session.getStatus() == SessionStatus.TERMINATED) {
			throw new IllegalStateException("Session is finally closed; payment method can no longer be changed");
		}
		// NOTE: we intentionally gate on the SESSION (payment-export) sync state, NOT on
		// SalesHeader.synchronizationStatus. Payment method only reaches NAV via the session
		// PaymentHeader/PaymentLine track; the ticket/sales export carries no payment method.
		// So a ticket whose sales lines are already in NAV can still have its payment method
		// corrected, as long as the session's payments have not been exported yet.
		if (session.getSynchronizationStatus() != SynchronizationStatus.NOT_SYNCHED) {
			throw new IllegalStateException("Session already synchronized with the ERP; payment method cannot be changed");
		}
		if (Boolean.TRUE.equals(ticket.getInvoiced())) {
			throw new IllegalStateException("Ticket is invoiced; payment method cannot be changed");
		}

		Payment payment = paymentService.findById(request.getPaymentId())
				.orElseThrow(() -> new IllegalArgumentException("Payment not found: " + request.getPaymentId()));
		if (payment.getSalesHeader() == null || !payment.getSalesHeader().getId().equals(ticket.getId())) {
			throw new IllegalArgumentException("Payment does not belong to this ticket");
		}
		if (Boolean.TRUE.equals(payment.getSynched())) {
			throw new IllegalStateException("Payment already synchronized with the ERP");
		}

		PaymentMethod oldMethod = payment.getPaymentMethod();
		// 3.7.0, exchange part 1d: an exchange's credit row is never changed (EXCHANGE_CREDIT_PAYMENT_LOCKED)
		if (Boolean.TRUE.equals(payment.getExchangeCredit())) {
			throw new ExchangeRefusal(409, ExchangeRefusal.CREDIT_PAYMENT_LOCKED,
					"The exchange credit payment cannot be changed");
		}
		if (oldMethod != null && oldMethod.getType() == PaymentMethodType.RETURN_VOUCHER) {
			throw new IllegalStateException("Return voucher payments cannot be changed");
		}
		refuseScannedTickets(oldMethod); // 3.2.0, step 4: a scanned ticket stays the ticket it was

		PaymentMethod newMethod = paymentMethodRepository.findById(request.getNewPaymentMethodId())
				.orElseThrow(() -> new IllegalArgumentException(
						"Payment method not found: " + request.getNewPaymentMethodId()));
		if (!Boolean.TRUE.equals(newMethod.getActive())) {
			throw new IllegalArgumentException("Selected payment method is not active");
		}
		refuseScannedTickets(newMethod);
		if (newMethod.getType() == PaymentMethodType.RETURN_VOUCHER && ticket.getExchangeReturnId() != null) {
			throw new ExchangeRefusal(409, ExchangeRefusal.CREDIT_PAYMENT_LOCKED,
					"A payment of an exchange ticket cannot become a return voucher");
		}
		if (newMethod.getType() == PaymentMethodType.RETURN_VOUCHER) {
			throw new IllegalArgumentException("Cannot change a payment to a return voucher");
		}
		if (oldMethod != null && oldMethod.getId().equals(newMethod.getId())) {
			throw new IllegalArgumentException("New payment method is the same as the current one");
		}
		// 3.6.0 (ZEN): the ticket's convention's accepted methods, as at the sale (CONVENTION_SALE_PAYMENT_METHOD); a
		// ticket without a convention, or a convention with an empty list, is not judged. Before anything is written.
		if (conventionPaymentMethodCheck != null && ticket.getConventionId() != null) {
			conventionPaymentMethodCheck.check(ticket.getConventionId(), Collections.singletonList(newMethod.getId()));
		}

		// Validate the new method's required fields (title number, due date, drawer, bank).
		ProcessSaleRequestDTO.PaymentDTO fieldDto = new ProcessSaleRequestDTO.PaymentDTO();
		fieldDto.setPaymentMethodId(newMethod.getId());
		fieldDto.setAmount(payment.getTotalAmount());
		fieldDto.setTitleNumber(request.getTitleNumber());
		fieldDto.setDueDate(request.getDueDate());
		fieldDto.setDrawerName(request.getDrawerName());
		fieldDto.setIssuingBank(request.getIssuingBank());
		validateAdditionalPaymentFields(newMethod, fieldDto);

		// If switching TO cash, re-validate the ticket's total cash against PLAFOND_ESPECE.
		if (newMethod.getType() == PaymentMethodType.CLIENT_ESPECES) {
			List<ProcessSaleRequestDTO.PaymentDTO> ticketCashView = new ArrayList<>();
			for (Payment p : paymentRepository.findBySalesHeader(ticket)) {
				ProcessSaleRequestDTO.PaymentDTO d = new ProcessSaleRequestDTO.PaymentDTO();
				boolean isTarget = p.getId().equals(payment.getId());
				d.setPaymentMethodId(isTarget ? newMethod.getId()
						: (p.getPaymentMethod() != null ? p.getPaymentMethod().getId() : null));
				d.setAmount(p.getTotalAmount());
				ticketCashView.add(d);
			}
			validateCashPlafond(ticketCashView);
		}

		Double changeAmountOld = ticket.getChangeAmount();
		Double realCashOld = session.getStatus() == SessionStatus.CLOSED ? session.getRealCash() : null;

		// --- Apply the change (UPDATE in place; amount untouched) ---
		payment.setPaymentMethod(newMethod);
		payment.setTitleNumber(asksTitleNumber(newMethod) ? request.getTitleNumber() : null);
		payment.setDueDate(Boolean.TRUE.equals(newMethod.getRequireDueDate()) ? request.getDueDate() : null);
		payment.setDrawerName(Boolean.TRUE.equals(newMethod.getRequireDrawerName()) ? request.getDrawerName() : null);
		payment.setIssuingBank(Boolean.TRUE.equals(newMethod.getRequireIssuingBank()) ? request.getIssuingBank() : null);
		if (currentUser != null) {
			payment.setUpdatedBy(currentUser.getUsername());
		}
		paymentService.save(payment);

		// Recompute the ticket's cash change from its current payments, then persist.
		recomputeChangeAmount(ticket);
		save(ticket);

		// Rebuild the session's (all NOT_SYNCHED) ERP payment-export rows from current payments; 3.2.0, step 3b: this
		// ticket too when it had none (paid only with a method not sent to the ERP, now changed to one that is).
		// 3.6.0 test round: only the classes whose rows change are written again (the same rows as the full rebuild)
		sessionExportService.rebuildPaymentRowsForTicket(session, ticket);

		// For a CLOSED session the expected cash is frozen — recompute & persist it.
		Double realCashNew = null;
		if (session.getStatus() == SessionStatus.CLOSED) {
			realCashNew = cashierSessionService.recalculateRealCashForClosedSession(session);
		}

		// --- Audit ---
		PaymentChangeLog audit = new PaymentChangeLog();
		audit.setSalesHeader(ticket);
		audit.setPayment(payment);
		audit.setOldPaymentMethod(oldMethod);
		audit.setNewPaymentMethod(newMethod);
		audit.setAmount(payment.getTotalAmount());
		audit.setChangeAmountOld(changeAmountOld);
		audit.setChangeAmountNew(ticket.getChangeAmount());
		audit.setRealCashOld(realCashOld);
		audit.setRealCashNew(realCashNew);
		audit.setChangedByUser(currentUser);
		audit.setSessionStatus(session.getStatus() != null ? session.getStatus().name() : null);
		audit.setReason(request.getReason());
		if (currentUser != null) {
			audit.setCreatedBy(currentUser.getUsername());
		}
		paymentChangeLogRepository.save(audit);

		log.info("Payment method changed: ticket={}, payment={}, {} -> {}, by={}, session={}", ticket.getSalesNumber(),
				payment.getId(), oldMethod != null ? oldMethod.getCode() : "?", newMethod.getCode(),
				currentUser != null ? currentUser.getUsername() : "?", session.getSessionNumber());

		if (tillEvents != null) tillEvents.paymentChanged(ticket, payment, oldMethod, newMethod, request.getReason(), session);
		return payment;
	}

	/**
	 * Recompute a ticket's cash change from its current payments: change is only given
	 * when at least one CLIENT_ESPECES payment is present (mirrors createAndSavePaymentsForSale).
	 */
	private void recomputeChangeAmount(SalesHeader ticket) {
		List<Payment> ticketPayments = paymentRepository.findBySalesHeader(ticket);
		double totalPaid = ticketPayments.stream()
				.mapToDouble(p -> p.getTotalAmount() != null ? p.getTotalAmount() : 0.0).sum();
		boolean hasCashPayment = ticketPayments.stream().anyMatch(p -> p.getPaymentMethod() != null
				&& p.getPaymentMethod().getType() == PaymentMethodType.CLIENT_ESPECES);
		double total = ticket.getTotalAmount() != null ? ticket.getTotalAmount() : 0.0;
		ticket.setChangeAmount(changeAmount(totalPaid, total, hasCashPayment));
	}

	/**
	 * 3.1.2: the unit cost a line of a completed ticket keeps (SalesLine.unitCost): the item's CMP at that instant, half
	 * up to 3 decimals; null when the item has none and for the tax stamp (no goods). Whatever the configuration: where
	 * the ERP keeps the stock the item's cost is copied as it is.
	 */
	static BigDecimal frozenCost(Item item) {
		if (item == null || "TAX_STAMP".equals(item.getItemCode())) {
			return null;
		}
		// 3.1.2: a service or a discount item carries no cost by nature: 0, never unknown (ItemType.carriesNoCost)
		if (ItemType.noCost(item.getType())) {
			return BigDecimal.ZERO.setScale(3);
		}
		if (item.getCostPrice() == null) {
			return null;
		}
		return BigDecimal.valueOf(item.getCostPrice()).setScale(3, RoundingMode.HALF_UP);
	}

	/**
	 * Decrement stock for all sale lines (standalone only). Single place used by processCompleteSale, completePendingSale
	 * and splitAndPay.
	 */
	private void decrementStockForSalesLines(List<SalesLine> salesLines, SalesHeader salesHeader) {
		for (SalesLine line : salesLines) {
			if (line.getItem() != null && line.getQuantity() != null && line.getQuantity().signum() > 0) {
				if ("TAX_STAMP".equals(line.getItem().getItemCode())) continue;
				stockService.decrementForSale(line.getItem().getId(), line.getQuantity());
				stockMovementService.recordSale(
						line.getItem().getId(), line.getQuantity(),
						line.getUnitPrice(), line.getVatPercent(), line.getUnitPriceIncludingVat(),
						salesHeader.getId(), salesHeader.getCashierSession());
			}
		}
	}

	/**
	 * Trigger async creation of payment headers/lines for session export. Non-fatal on failure.
	 */
	private void triggerSessionExportForPayments(List<Payment> payments, SalesHeader salesHeader) {
		try {
			sessionExportService.createPaymentHeadersAndLinesAsync(payments, salesHeader);
			log.info("Triggered async creation of payment headers/lines for {} payments", payments.size());
		} catch (Exception ex) {
			log.error("Failed to trigger async creation of payment headers/lines: {}", ex.getMessage(), ex);
		}
	}

	/**
	 * 3.7.0, exchange part 1c: the customer of an exchange's ticket, the original ticket's (the one given back), whatever
	 * the request says and whether the customer selection is on or off: it is not chosen at the till. None on the
	 * original: the default one.
	 */
	Customer exchangeCustomer(ReturnHeader exchangeReturn) {
		SalesHeader original = exchangeReturn.getOriginalSalesHeader();
		if (original == null && exchangeReturn.getOriginalCustomerCode() != null) {
			// 3.7.0, exchange 2c: a ticket of another store: its customer when this store has it, else the default one
			return customerRepository.findByCustomerCode(exchangeReturn.getOriginalCustomerCode())
					.orElseGet(this::defaultCustomer);
		}
		return original != null && original.getCustomer() != null ? original.getCustomer() : defaultCustomer();
	}

	/**
	 * 3.7.0, exchange part 1c: the payments without the exchange's credit (the RETURN_VOUCHER payment whose reference is
	 * the exchange's voucher number), for the convention's accepted methods: the credit is the goods given back, never
	 * refused by a convention.
	 */
	static List<ProcessSaleRequestDTO.PaymentDTO> withoutExchangeCredit(List<ProcessSaleRequestDTO.PaymentDTO> payments,
			String voucherNumber) {
		if (payments == null) {
			return null;
		}
		List<ProcessSaleRequestDTO.PaymentDTO> kept = new ArrayList<>();
		for (ProcessSaleRequestDTO.PaymentDTO payment : payments) {
			if (payment != null && voucherNumber != null && voucherNumber.equals(payment.getReference())) {
				continue;
			}
			kept.add(payment);
		}
		return kept;
	}

	/**
	 * 3.7.0, exchange part 1b: the export of an exchange ticket's payments starts once the exchange has committed (none if
	 * it rolls back); without a transaction (a test), at once.
	 */
	private void triggerSessionExportAfterCommit(List<Payment> payments, SalesHeader salesHeader) {
		if (TransactionSynchronizationManager.isSynchronizationActive()
				&& TransactionSynchronizationManager.isActualTransactionActive()) {
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronizationAdapter() {
				@Override
				public void afterCommit() {
					triggerSessionExportForPayments(payments, salesHeader);
				}
			});
		} else {
			triggerSessionExportForPayments(payments, salesHeader);
		}
	}

	/**
	 * 3.7.0, exchange part 1b: the payment made with the exchange's own voucher (a RETURN_VOUCHER payment whose reference
	 * is that voucher's number) is marked exchangeCredit, saved again, and replaced in the list.
	 */
	private void markExchangeCredit(List<Payment> payments, String voucherNumber) throws Exception {
		for (int i = 0; i < payments.size(); i++) {
			Payment payment = payments.get(i);
			if (payment.getPaymentMethod() != null && payment.getPaymentMethod().getType() == PaymentMethodType.RETURN_VOUCHER
					&& voucherNumber != null && voucherNumber.equals(payment.getPaymentReference())) {
				payment.setExchangeCredit(Boolean.TRUE);
				payments.set(i, paymentService.save(payment));
			}
		}
	}

	/** Package-private for its test (SalesTitleNumberLengthTest). */
	void validateAdditionalPaymentFields(PaymentMethod paymentMethod,
			ProcessSaleRequestDTO.PaymentDTO paymentDTO) {
		boolean requireTitle = Boolean.TRUE.equals(paymentMethod.getRequireTitleNumber());
		boolean requireDueDate = Boolean.TRUE.equals(paymentMethod.getRequireDueDate());
		boolean requireDrawer = Boolean.TRUE.equals(paymentMethod.getRequireDrawerName());
		boolean requireBank = Boolean.TRUE.equals(paymentMethod.getRequireIssuingBank());

		if (requireTitle && isBlank(paymentDTO.getTitleNumber())) {
			throw new IllegalArgumentException(
					"Title number is required for payment method: " + paymentMethod.getName());
		}

		// The N° titre's exact length when the method has one (3.2.0: the method's, no longer a setting per type), checked
		// on a N° titre given, required or optional (step 2: askTitleNumber, e.g. a card's slip number)
		if (asksTitleNumber(paymentMethod) && !isBlank(paymentDTO.getTitleNumber())) {
			Integer requiredLength = paymentMethod.getTitleNumberLength();
			if (requiredLength != null && requiredLength > 0) {
				String titleNumber = paymentDTO.getTitleNumber().trim();
				if (titleNumber.length() != requiredLength) {
					throw new IllegalArgumentException(
							"Title number must be exactly " + requiredLength + " characters for payment method: "
									+ paymentMethod.getName() + ". Provided: " + titleNumber.length() + " characters.");
				}
			}
		}

		if (requireDueDate && paymentDTO.getDueDate() == null) {
			throw new IllegalArgumentException("Due date is required for payment method: " + paymentMethod.getName());
		}
		if (requireDrawer && isBlank(paymentDTO.getDrawerName())) {
			throw new IllegalArgumentException(
					"Drawer name is required for payment method: " + paymentMethod.getName());
		}
		if (requireBank && isBlank(paymentDTO.getIssuingBank())) {
			throw new IllegalArgumentException(
					"Issuing bank is required for payment method: " + paymentMethod.getName());
		}
	}

	/**
	 * 3.2.0, steps 3-4: scanned tickets pay a sale only through the sale's own path (ScannedTicketService): a split bill or
	 * a payment change to or from a scanned-tickets method is refused, before anything is written (the caller's
	 * transaction is rolled back).
	 */
	static void refuseScannedTickets(PaymentMethod method) {
		if (isScannedTickets(method)) {
			throw new IllegalArgumentException("Le moyen de paiement « " + method.getName()
					+ " » (tickets scannés) ne s'utilise ni pour une addition partagée ni pour un changement de moyen de"
					+ " paiement.");
		}
	}

	static boolean isScannedTickets(PaymentMethod method) {
		return method != null && method.getBehaviour() == PaymentMethodBehaviour.SCANNED_TICKETS;
	}

	/** 3.2.0, step 2: the method asks a N° titre, required or optional. */
	static boolean asksTitleNumber(PaymentMethod method) {
		return Boolean.TRUE.equals(method.getRequireTitleNumber()) || Boolean.TRUE.equals(method.getAskTitleNumber());
	}

	private void populateAdditionalPaymentFields(Payment payment, ProcessSaleRequestDTO.PaymentDTO paymentDTO) {
		payment.setTitleNumber(paymentDTO.getTitleNumber());
		payment.setDueDate(paymentDTO.getDueDate());
		payment.setDrawerName(paymentDTO.getDrawerName());
		payment.setIssuingBank(paymentDTO.getIssuingBank());
	}

	private boolean isBlank(String value) {
		return value == null || value.trim().isEmpty();
	}

	/**
	 * Validate total cash (espèce) amount against Plafond espèce from GeneralSetup.
	 * When PLAFOND_ESPECE is empty or null, no limit is applied. When set (e.g. 1000), total cash per sale must not exceed that value (TND).
	 */
	private void validateCashPlafond(List<ProcessSaleRequestDTO.PaymentDTO> paymentDTOs) {
		double totalCash = 0.0;
		for (ProcessSaleRequestDTO.PaymentDTO dto : paymentDTOs) {
			if (dto.getPaymentMethodId() == null || dto.getAmount() == null || dto.getAmount() <= 0) {
				continue;
			}
			PaymentMethod pm = paymentMethodRepository.findById(dto.getPaymentMethodId()).orElse(null);
			if (pm != null && pm.getType() == PaymentMethodType.CLIENT_ESPECES) {
				totalCash += dto.getAmount();
			}
		}
		java.util.Optional<GeneralSetup> plafondOpt = generalSetupRepository.findByCode("PLAFOND_ESPECE");
		if (!plafondOpt.isPresent()) {
			return;
		}
		String valeur = plafondOpt.get().getValeur();
		if (valeur == null || valeur.trim().isEmpty()) {
			return;
		}
		try {
			double limit = Double.parseDouble(valeur.trim());
			if (limit <= 0) {
				return;
			}
			if (totalCash > limit) {
				throw new IllegalArgumentException(
						"Plafond espèce: le montant total en espèces (" + totalCash + " TND) dépasse la limite autorisée (" + limit + " TND).");
			}
		} catch (NumberFormatException e) {
			log.warn("Invalid PLAFOND_ESPECE value in GeneralSetup: {}", valeur);
		}
	}

	/**
	 * Count pending sales for session
	 */
	public long countPendingSalesForSession(CashierSession session) {
		return salesHeaderRepository.findByCashierSessionAndStatus(session, TransactionStatus.PENDING).size();
	}

	/**
	 * Cancel/Delete a pending sale
	 */
	@Transactional(rollbackFor = Exception.class)
	public void cancelPendingSale(Long salesHeaderId, UserAccount currentUser) throws Exception {
		cancelPendingSale(salesHeaderId, currentUser, null);
	}

	/**
	 * 3.6.0: the same with the till right checked: the ticket's lines go with it, so it needs EMPTY_CART (the user's
	 * role, else {@code tillGrant}, the grant of a badge scan; TillRightRequiredException, 403, and the ticket stays).
	 */
	@Transactional(rollbackFor = Exception.class)
	public void cancelPendingSale(Long salesHeaderId, UserAccount currentUser, String tillGrant) throws Exception {
		log.info("Cancelling pending sale: " + salesHeaderId + " for user: " + currentUser.getUsername());

		// Get the pending sale
		SalesHeader salesHeader = findById(salesHeaderId)
				.orElseThrow(() -> new IllegalArgumentException("Pending sale not found: " + salesHeaderId));

		// Verify it's actually pending
		if (salesHeader.getStatus() != TransactionStatus.PENDING) {
			throw new IllegalStateException(
					"Sale is not in PENDING status. Current status: " + salesHeader.getStatus());
		}

		// Verify session is still open and belongs to current user
		CashierSession currentSession = cashierSessionRepository
				.findByCashierAndStatus(currentUser, com.digithink.zsretail.core.model.enumeration.SessionStatus.OPENED)
				.orElseThrow(() -> new IllegalStateException("No open cashier session found"));

		if (!salesHeader.getCashierSession().getId().equals(currentSession.getId())) {
			throw new IllegalStateException("Pending sale does not belong to current session");
		}

		// 3.6.0: the right "Vider le panier", before anything is written
		tillRightsGuard.checkPendingCancel(tillGrant, currentUser, currentSession,
				"PENDING CANCEL " + salesHeader.getSalesNumber());

		// Change status to CANCELLED
		UserAccount heldBy = takeHeldTicket(salesHeader, currentUser); // 3.9.0: the ticket is who cancels it's
		salesHeader.setStatus(TransactionStatus.CANCELLED);
		save(salesHeader);

		SaleTagHooks tagHook = saleTagHook();
		if (tagHook != null) {
			tagHook.ticketCancelled(salesHeader);
		}

		log.info("Pending sale cancelled successfully: " + salesHeader.getSalesNumber());
		if (tillEvents != null && tillEvents.isOn()) tillEvents.pendingDeleted(salesHeader, salesLineRepository.findBySalesHeader(salesHeader).size(), heldBy);
	}

	/** The hook that follows the tagged pieces (RFID); null when there is none. */
	private SaleTagHooks saleTagHook() {
		return saleTagHooks == null ? null : saleTagHooks.getIfAvailable();
	}

	/** The tags sent with a line, kept with its paid line for the hook; nothing when the line has none. */
	private static void addLineTags(List<SaleTagHooks.LineTags> lineTags, SalesLine salesLine,
			ProcessSaleRequestDTO.SaleLineDTO lineDTO) {
		if (lineDTO.getEpcs() != null && !lineDTO.getEpcs().isEmpty()) {
			lineTags.add(new SaleTagHooks.LineTags(salesLine, lineDTO.getEpcs()));
		}
	}

	/**
	 * Generate unique sales number with location prefix and count by day
	 */
	private String generateSalesNumber() {
		// Get default location from GeneralSetup
		String locationCode = generalSetupRepository.findByCode("DEFAULT_LOCATION").map(gs -> gs.getValeur())
				.orElse("LOC001");

		// Count sales for today only
		LocalDateTime todayStart = LocalDateTime.now().withHour(0).withMinute(0).withSecond(0).withNano(0);
		long count = salesHeaderRepository.countBySalesDateGreaterThanEqual(todayStart);

		// Format: LOC001251102043 (locationCode + YY + MM + DD + sequence)
		String dateStr = LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyMMdd"));
		return locationCode + dateStr + String.format("%03d", count + 1);
	}

	/**
	 * Get tickets history with filters. 3.2.0, POS machines step 2: posMachineIdStr, the tickets of the sessions opened
	 * on that POS machine. 3.6.0, conventions B5: conventionIdStr, the tickets of that convention.
	 */
	public org.springframework.data.domain.Page<SalesHeader> getTicketsHistory(
			String dateFromStr, String dateToStr, String statusStr,
			String syncStatusStr, String paymentMethodIdStr, String searchStr,
			String minPriceStr, String maxPriceStr, String familyIdStr, String subFamilyIdStr,
			String cashierIdStr, String sessionNumberStr, String posMachineIdStr, String conventionIdStr, int page,
			int size) {
		org.springframework.data.domain.PageRequest pageRequest = org.springframework.data.domain.PageRequest.of(
				page, size, org.springframework.data.domain.Sort.by(
						org.springframework.data.domain.Sort.Direction.DESC, "salesDate"));
		return salesHeaderRepository.findAll(ticketsHistorySpec(dateFromStr, dateToStr, statusStr, syncStatusStr,
				paymentMethodIdStr, searchStr, minPriceStr, maxPriceStr, familyIdStr, subFamilyIdStr, cashierIdStr,
				sessionNumberStr).and(SessionPosMachineService.ofSessionOn(posMachineIdStr))
				.and(ofConvention(conventionIdStr)), pageRequest);
	}

	/**
	 * 3.6.0, conventions step 5, B5: the tickets history's "Convention" filter (the list's and its Excel export's), the
	 * tickets sold with a card of this convention (sales_header.convention_id: ix_sales_header_convention); blank, "all"
	 * or unreadable: no filter.
	 */
	public static org.springframework.data.jpa.domain.Specification<SalesHeader> ofConvention(String conventionIdStr) {
		Long id = null;
		if (conventionIdStr != null && !conventionIdStr.trim().isEmpty() && !conventionIdStr.trim().equalsIgnoreCase("all")) {
			try {
				id = Long.valueOf(conventionIdStr.trim());
			} catch (NumberFormatException e) {
				log.warn("Invalid conventionId: " + conventionIdStr);
			}
		}
		final Long conventionId = id;
		return (root, query, cb) -> conventionId == null ? null : cb.equal(root.get("conventionId"), conventionId);
	}

	/**
	 * The filters of the tickets history, the list's and (3.1.2) its Excel export's ({@link TicketsHistoryExport}): the
	 * request's values as they come, a blank or "all" value no filter, an unreadable one logged and ignored.
	 */
	public static org.springframework.data.jpa.domain.Specification<SalesHeader> ticketsHistorySpec(
			String dateFromStr, String dateToStr, String statusStr,
			String syncStatusStr, String paymentMethodIdStr, String searchStr,
			String minPriceStr, String maxPriceStr, String familyIdStr, String subFamilyIdStr,
			String cashierIdStr, String sessionNumberStr) {
		// Parse date from — supports datetime (2026-05-16T08:00) and date-only (2026-05-16)
		java.time.LocalDateTime dateFrom = null;
		if (dateFromStr != null && !dateFromStr.trim().isEmpty()) {
			try {
				dateFrom = java.time.LocalDateTime.parse(dateFromStr.trim(),
						java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"));
			} catch (Exception e1) {
				try {
					dateFrom = java.time.LocalDate.parse(dateFromStr.trim()).atStartOfDay();
				} catch (Exception e2) {
					log.warn("Invalid dateFrom format: " + dateFromStr);
				}
			}
		}

		// Parse date to — supports datetime (2026-05-16T20:00) and date-only (2026-05-16)
		java.time.LocalDateTime dateTo = null;
		if (dateToStr != null && !dateToStr.trim().isEmpty()) {
			try {
				dateTo = java.time.LocalDateTime.parse(dateToStr.trim(),
						java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"));
			} catch (Exception e1) {
				try {
					dateTo = java.time.LocalDate.parse(dateToStr.trim()).atTime(23, 59, 59);
				} catch (Exception e2) {
					log.warn("Invalid dateTo format: " + dateToStr);
				}
			}
		}

		// Parse status
		TransactionStatus status = null;
		if (statusStr != null && !statusStr.trim().isEmpty() && !statusStr.equalsIgnoreCase("all")) {
			try {
				status = TransactionStatus.valueOf(statusStr.toUpperCase());
			} catch (Exception e) {
				log.warn("Invalid status: " + statusStr);
			}
		}

		// Parse sync status
		com.digithink.zsretail.core.model.enumeration.SynchronizationStatus syncStatus = null;
		if (syncStatusStr != null && !syncStatusStr.trim().isEmpty() && !syncStatusStr.equalsIgnoreCase("all")) {
			try {
				syncStatus = com.digithink.zsretail.core.model.enumeration.SynchronizationStatus
						.valueOf(syncStatusStr.toUpperCase());
			} catch (Exception e) {
				log.warn("Invalid syncStatus: " + syncStatusStr);
			}
		}

		// Parse payment method ID
		Long paymentMethodId = null;
		if (paymentMethodIdStr != null && !paymentMethodIdStr.trim().isEmpty()
				&& !paymentMethodIdStr.equalsIgnoreCase("all")) {
			try {
				paymentMethodId = Long.parseLong(paymentMethodIdStr);
			} catch (Exception e) {
				log.warn("Invalid paymentMethodId format: " + paymentMethodIdStr);
			}
		}

		// Parse min/max price
		Double minPrice = null;
		if (minPriceStr != null && !minPriceStr.trim().isEmpty()) {
			try { minPrice = Double.parseDouble(minPriceStr.trim()); } catch (Exception e) { log.warn("Invalid minPrice: " + minPriceStr); }
		}
		Double maxPrice = null;
		if (maxPriceStr != null && !maxPriceStr.trim().isEmpty()) {
			try { maxPrice = Double.parseDouble(maxPriceStr.trim()); } catch (Exception e) { log.warn("Invalid maxPrice: " + maxPriceStr); }
		}

		// Parse family / subfamily
		Long familyId = null;
		if (familyIdStr != null && !familyIdStr.trim().isEmpty() && !familyIdStr.equalsIgnoreCase("all")) {
			try { familyId = Long.parseLong(familyIdStr.trim()); } catch (Exception e) { log.warn("Invalid familyId: " + familyIdStr); }
		}
		Long subFamilyId = null;
		if (subFamilyIdStr != null && !subFamilyIdStr.trim().isEmpty() && !subFamilyIdStr.equalsIgnoreCase("all")) {
			try { subFamilyId = Long.parseLong(subFamilyIdStr.trim()); } catch (Exception e) { log.warn("Invalid subFamilyId: " + subFamilyIdStr); }
		}

		// Capture variables for lambda (effectively final)
		final java.time.LocalDateTime finalDateFrom = dateFrom;
		final java.time.LocalDateTime finalDateTo = dateTo;
		final TransactionStatus finalStatus = status;
		final com.digithink.zsretail.core.model.enumeration.SynchronizationStatus finalSyncStatus = syncStatus;
		final Long finalPaymentMethodId = paymentMethodId;
		final String finalSearchStr = searchStr;
		final Double finalMinPrice = minPrice;
		final Double finalMaxPrice = maxPrice;
		final Long finalFamilyId = familyId;
		final Long finalSubFamilyId = subFamilyId;

		Long cashierId = null;
		if (cashierIdStr != null && !cashierIdStr.trim().isEmpty() && !cashierIdStr.equalsIgnoreCase("all")) {
			try { cashierId = Long.parseLong(cashierIdStr.trim()); } catch (Exception e) { log.warn("Invalid cashierId: " + cashierIdStr); }
		}
		final Long finalCashierId = cashierId;
		final String finalSessionNumber = sessionNumberStr != null && !sessionNumberStr.trim().isEmpty() ? sessionNumberStr.trim() : null;

		// Build specification for filtering
		org.springframework.data.jpa.domain.Specification<SalesHeader> spec = (root, query, criteriaBuilder) -> {
			java.util.List<javax.persistence.criteria.Predicate> predicates = new java.util.ArrayList<>();

			// Date range filter
			if (finalDateFrom != null && finalDateTo != null) {
				predicates.add(criteriaBuilder.between(root.get("salesDate"), finalDateFrom, finalDateTo));
			} else if (finalDateFrom != null) {
				predicates.add(criteriaBuilder.greaterThanOrEqualTo(root.get("salesDate"), finalDateFrom));
			} else if (finalDateTo != null) {
				predicates.add(criteriaBuilder.lessThanOrEqualTo(root.get("salesDate"), finalDateTo));
			}

			// Status filter
			if (finalStatus != null) {
				predicates.add(criteriaBuilder.equal(root.get("status"), finalStatus));
			}

			// Sync status filter
			if (finalSyncStatus != null) {
				predicates.add(criteriaBuilder.equal(root.get("synchronizationStatus"), finalSyncStatus));
			}

			// Payment method filter (filter by tickets that have payments with this payment
			// method)
			if (finalPaymentMethodId != null) {
				// Use subquery to find tickets with payments matching the payment method
				javax.persistence.criteria.Subquery<Long> paymentSubquery = query.subquery(Long.class);
				javax.persistence.criteria.Root<com.digithink.zsretail.core.model.Payment> paymentRoot = paymentSubquery
						.from(com.digithink.zsretail.core.model.Payment.class);
				paymentSubquery.select(paymentRoot.get("salesHeader").get("id"));
				paymentSubquery.where(criteriaBuilder.and(
						criteriaBuilder.equal(paymentRoot.get("paymentMethod").get("id"), finalPaymentMethodId),
						criteriaBuilder.equal(paymentRoot.get("salesHeader").get("id"), root.get("id"))));
				predicates.add(criteriaBuilder.exists(paymentSubquery));
			}

			// Search filter (by sales number, customer name or ERP document number)
			if (finalSearchStr != null && !finalSearchStr.trim().isEmpty()) {
				String searchPattern = "%" + finalSearchStr.trim().toLowerCase() + "%";
				javax.persistence.criteria.Predicate salesNumberPredicate = criteriaBuilder
						.like(criteriaBuilder.lower(root.get("salesNumber")), searchPattern);
				javax.persistence.criteria.Predicate customerNamePredicate = criteriaBuilder
						.like(criteriaBuilder.lower(root.join("customer", javax.persistence.criteria.JoinType.LEFT).get("name")), searchPattern);
				javax.persistence.criteria.Predicate erpNoPredicate = criteriaBuilder
						.like(criteriaBuilder.lower(root.get("erpNo")), searchPattern);
				predicates.add(criteriaBuilder.or(salesNumberPredicate, customerNamePredicate, erpNoPredicate));
			}

			// Price range filter
			if (finalMinPrice != null) {
				predicates.add(criteriaBuilder.greaterThanOrEqualTo(root.get("totalAmount"), finalMinPrice));
			}
			if (finalMaxPrice != null) {
				predicates.add(criteriaBuilder.lessThanOrEqualTo(root.get("totalAmount"), finalMaxPrice));
			}

			// Cashier filter: the ticket's own user, as its details show (3.9.0: a session may have several cashiers), its
			// session's cashier only when the ticket has none, as the Excel export names it
			if (finalCashierId != null) {
				predicates.add(criteriaBuilder.or(
						criteriaBuilder.equal(root.get("createdByUser").get("id"), finalCashierId),
						criteriaBuilder.and(criteriaBuilder.isNull(root.get("createdByUser").get("id")),
								criteriaBuilder.equal(
										root.join("cashierSession", javax.persistence.criteria.JoinType.LEFT)
												.get("cashier").get("id"),
										finalCashierId))));
			}

			// Session number filter
			if (finalSessionNumber != null) {
				predicates.add(criteriaBuilder.equal(
						root.get("cashierSession").get("sessionNumber"), finalSessionNumber));
			}

			// Family filter — ticket must have at least one line with item in this family
			if (finalFamilyId != null) {
				javax.persistence.criteria.Subquery<Long> familySubquery = query.subquery(Long.class);
				javax.persistence.criteria.Root<com.digithink.zsretail.core.model.SalesLine> lineRoot = familySubquery.from(com.digithink.zsretail.core.model.SalesLine.class);
				familySubquery.select(lineRoot.get("salesHeader").get("id"));
				familySubquery.where(criteriaBuilder.and(
						criteriaBuilder.equal(lineRoot.get("salesHeader").get("id"), root.get("id")),
						criteriaBuilder.equal(lineRoot.get("item").get("itemFamily").get("id"), finalFamilyId)));
				predicates.add(criteriaBuilder.exists(familySubquery));
			}

			// Subfamily filter
			if (finalSubFamilyId != null) {
				javax.persistence.criteria.Subquery<Long> subFamilySubquery = query.subquery(Long.class);
				javax.persistence.criteria.Root<com.digithink.zsretail.core.model.SalesLine> lineRoot2 = subFamilySubquery.from(com.digithink.zsretail.core.model.SalesLine.class);
				subFamilySubquery.select(lineRoot2.get("salesHeader").get("id"));
				subFamilySubquery.where(criteriaBuilder.and(
						criteriaBuilder.equal(lineRoot2.get("salesHeader").get("id"), root.get("id")),
						criteriaBuilder.equal(lineRoot2.get("item").get("itemSubFamily").get("id"), finalSubFamilyId)));
				predicates.add(criteriaBuilder.exists(subFamilySubquery));
			}

			return criteriaBuilder.and(predicates.toArray(new javax.persistence.criteria.Predicate[0]));
		};
		return spec;
	}

	/**
	 * Calculate VAT amount from line total and VAT percentage
	 */
	private Double calculateVat(Double lineTotal, Integer vatPercentage) {
		if (lineTotal == null || vatPercentage == null || vatPercentage == 0) {
			return 0.0;
		}
		// VAT calculation: lineTotal * (vatPercentage / 100)
		return lineTotal * (vatPercentage / 100.0);
	}

	/**
	 * Calculate unit price including VAT
	 */
	private Double calculateUnitPriceIncludingVat(Double unitPrice, Integer vatPercentage) {
		if (unitPrice == null) {
			return 0.0;
		}
		if (vatPercentage == null || vatPercentage == 0) {
			return unitPrice;
		}
		// Unit price including VAT: unitPrice * (1 + vatPercentage / 100)
		return unitPrice * (1.0 + (vatPercentage / 100.0));
	}

	/**
	 * 2.2.1: a line's quantity may carry decimals only when the store allows them (General Setup, Allow decimal
	 * quantities), and never more than 3; otherwise the sale is refused, before anything is written, with a message
	 * naming the item. Whole quantities are not looked at further.
	 */
	private void checkQuantities(ProcessSaleRequestDTO request) {
		if (request.getLines() == null) {
			return;
		}
		for (ProcessSaleRequestDTO.SaleLineDTO lineDTO : request.getLines()) {
			if (!Quantities.isWhole(lineDTO.getQuantity())) {
				String itemLabel = itemRepository.findById(lineDTO.getItemId()).map(Item::getItemCode)
						.orElse(String.valueOf(lineDTO.getItemId()));
				quantityPolicy.check(lineDTO.getQuantity(), itemLabel);
				// never a free item on a fraction: quantity-based promotions do not apply to a decimal line
				if (lineDTO.getFreeQuantity() != null && lineDTO.getFreeQuantity() > 0) {
					throw new IllegalArgumentException("Item " + itemLabel + ": no free quantity on the decimal quantity "
							+ Quantities.plain(lineDTO.getQuantity())
							+ " (quantity-based promotions do not apply to decimal quantities).");
				}
			}
		}
	}

	/**
	 * 2.2.1: the ticket's totals stay the till's (as in 2.2.0); for a ticket with a decimal line, only a warning in the
	 * log when its subtotal plus VAT differs from the sum of its lines (tax stamp line included) by more than 0.001.
	 */
	private void warnIfDecimalLinesDifferFromTotals(SalesHeader salesHeader, List<SalesLine> salesLines) {
		if (salesLines.stream().allMatch(line -> Quantities.isWhole(line.getQuantity()))) {
			return;
		}
		double lines = salesLines.stream()
				.mapToDouble(line -> line.getLineTotalIncludingVat() != null ? line.getLineTotalIncludingVat() : 0.0).sum();
		double totals = (salesHeader.getSubtotal() != null ? salesHeader.getSubtotal() : 0.0)
				+ (salesHeader.getTaxAmount() != null ? salesHeader.getTaxAmount() : 0.0);
		if (Math.abs(totals - lines) > 0.001) {
			log.warn("Ticket {} with a decimal quantity: subtotal + VAT {} differs from its lines {}",
					salesHeader.getSalesNumber(), totals, lines);
		}
	}

	/**
	 * 2.2.1: the amounts of a line whose quantity has decimals, computed here and never taken from the till. Same steps
	 * as the till for every line (VAT included first, then reduced backwards): the unit price including VAT times the
	 * quantity, rounded to 3 decimals ({@link Quantities#lineAmount}, the one place); minus the discount (a percentage of
	 * that amount, else the fixed amount); then the amount excluding VAT and the VAT.
	 */
	private void applyDecimalLineAmounts(SalesLine line, Double unitPriceHT, Integer vatPercent,
			Double discountPercentage, Double discountAmount) {
		double unitHt = unitPriceHT != null ? unitPriceHT : 0.0;
		int vat = vatPercent != null ? vatPercent : 0;
		double unitTtc = unitHt * (1 + (vat / 100.0));
		double grossTtc = Quantities.lineAmount(unitTtc, line.getQuantity());
		// 2.2.2: never more than the line (nothing stored below 0); 3.6.0, B3: the one formula (the engine's too)
		double discount = LineDiscounts.money(grossTtc, discountPercentage, discountAmount);
		double netTtc = Math.max(0, grossTtc - discount);
		double netHt = netTtc / (1 + (vat / 100.0));
		line.setUnitPrice(unitHt);
		line.setVatPercent(vatPercent);
		line.setDiscountPercentage(discountPercentage != null && discountPercentage > 0 ? discountPercentage : null);
		line.setDiscountAmount(discount > 0 ? discount : null);
		line.setUnitPriceIncludingVat(unitTtc);
		line.setLineTotal(netHt);
		line.setVatAmount(netTtc - netHt);
		line.setLineTotalIncludingVat(netTtc);
	}

	/** 3.6.0, B3: the convention rules of a request (ConventionSaleCheck); nothing without the bean. */
	private ConventionSaleCheck.Result checkConvention(ProcessSaleRequestDTO request) {
		return conventionSaleCheck == null ? ConventionSaleCheck.Result.NONE : conventionSaleCheck.check(request);
	}

	/**
	 * 3.6.0 (ZEN): every payment line's method among the card's convention's accepted methods (ConventionPaymentMethodCheck;
	 * no card, or an empty list: nothing judged). Refused before anything is written.
	 */
	private void checkConventionPayments(ConventionSaleCheck.Result convention,
			List<ProcessSaleRequestDTO.PaymentDTO> payments) {
		if (conventionPaymentMethodCheck == null || convention.conventionId == null || payments == null) {
			return;
		}
		List<Long> methodIds = new ArrayList<>();
		for (ProcessSaleRequestDTO.PaymentDTO payment : payments) {
			if (payment != null) {
				methodIds.add(payment.getPaymentMethodId());
			}
		}
		conventionPaymentMethodCheck.check(convention.conventionId, methodIds);
	}

	/** 3.6.0, B3: the ticket's card and its convention (null without a card, and while the module is off). */
	private static void stampConvention(SalesHeader salesHeader, ConventionSaleCheck.Result convention) {
		salesHeader.setConventionId(convention.conventionId);
		salesHeader.setConventionCardId(convention.cardId);
	}

	/**
	 * 3.6.0, conventions limits L1: a completed ticket with a card gets what it counts (ConventionUsage: each counted
	 * line's amount, saved here; the header's use, saved by the caller). A ticket without a card: false at once, nothing
	 * else runs. Held tickets never come here.
	 */
	private boolean stampConventionUse(SalesHeader salesHeader, List<SalesLine> salesLines) throws Exception {
		if (salesHeader.getConventionCardId() == null || conventionUsage == null) {
			return false;
		}
		for (SalesLine line : conventionUsage.stamp(salesHeader, salesLines)) {
			salesLineService.save(line);
		}
		if (conventionEarlyPush != null) { // 3.6.0, step 6, U2: an early push after the commit (never throws)
			conventionEarlyPush.saleCounted(salesHeader);
		}
		return true;
	}

	/**
	 * 3.6.0, conventions limits L3: a sale or a held ticket paid, for a card whose convention has a limit (the sale
	 * check's result): its lines as the save stores them (TTC, counted when priced by a promotion reserved to the card's
	 * convention or when the ticket discount is reserved, the till's amount) and its ticket factor, recounted under the
	 * card's lock (ConventionSaleLimit). {@code heldTable}: the held ticket being paid (a table's rest is not a use once a
	 * part holds it); null for a sale. Returns true when the lines store the till's amounts. No card, no limit: false at
	 * once, nothing else runs.
	 */
	private boolean checkLimits(ConventionSaleCheck.Result convention, ProcessSaleRequestDTO request, SalesHeader heldTable) {
		if (conventionSaleLimit == null || convention.cardId == null || convention.limits == null) {
			return false;
		}
		boolean reservedTicket = convention.reservedTicketDiscount && (positive(request.getDiscountAmount())
				|| positive(request.getDiscountPercentage()));
		double goods = 0.0;
		for (ProcessSaleRequestDTO.SaleLineDTO line : request.getLines()) {
			goods += lineTtc(line);
		}
		List<ConventionSaleLimit.Line> lines = new ArrayList<>();
		for (ProcessSaleRequestDTO.SaleLineDTO line : request.getLines()) {
			double ttc = lineTtc(line);
			boolean counted = ttc > 0 && (reservedTicket || "PROMOTION".equals(line.getDiscountSource())
					&& line.getPromotionId() != null && convention.reservedPromotionIds.contains(line.getPromotionId())
					|| line.getGiftLineConventionId() != null && line.getGiftLineConventionId().equals(convention.conventionId));
			lines.add(new ConventionSaleLimit.Line(ttc, counted, line.getConventionAmount()));
		}
		double factor = ConventionUsage.ticketFactor(request.getDiscountPercentage(), request.getDiscountAmount(), goods);
		return conventionSaleLimit.check(convention, lines, factor, () -> heldTable == null
				|| heldTable.getTableNumber() == null || conventionUsage == null
				|| !conventionUsage.useTakenBySplit(heldTable), request.getConventionRemaining());
	}

	/**
	 * Limits L3: a part of a split table (its lines as stored at the hold, its share of the ticket discount), recounted
	 * under the card's lock with the save's own amounts (the split sends none); the first part with a benefit is the
	 * table's use, a later one is checked on the amount only.
	 */
	private void checkSplitLimits(ConventionSaleCheck.Result convention, SalesHeader original, List<SalesLine> selected,
			SplitTicketDiscount.Share share) {
		if (conventionSaleLimit == null || convention.cardId == null || convention.limits == null) {
			return;
		}
		boolean reservedTicket = share.any() && share.conventionId != null;
		double goods = SplitTicketDiscount.ttc(selected);
		List<ConventionSaleLimit.Line> lines = new ArrayList<>();
		for (SalesLine line : selected) {
			double ttc = line.getLineTotalIncludingVat() != null ? line.getLineTotalIncludingVat() : 0.0;
			lines.add(new ConventionSaleLimit.Line(ttc, ttc > 0 && (reservedTicket || line.getConventionId() != null), null));
		}
		double factor = share.any() ? ConventionUsage.ticketFactor(share.discountPercentage, share.discount, goods) : 1.0;
		conventionSaleLimit.check(convention, lines, factor,
				() -> conventionUsage == null || !conventionUsage.useTakenBySplit(original), null);
	}

	/** A request line's TTC, as the save stores it for a whole quantity. */
	private static double lineTtc(ProcessSaleRequestDTO.SaleLineDTO line) {
		if (line.getLineTotalIncludingVat() != null) {
			return line.getLineTotalIncludingVat();
		}
		double ht = line.getLineTotal() != null ? line.getLineTotal() : 0.0;
		return ht + (line.getVatAmount() != null ? line.getVatAmount() : 0.0);
	}

	private static boolean positive(Double value) {
		return value != null && value > 0;
	}

	/** 3.12.0: as below; a line with a gift at a percentage, the convention whose price its other pieces have (MemberSaleCheck). */
	private static void stampConvention(SalesLine salesLine, ProcessSaleRequestDTO.SaleLineDTO lineDTO) {
		stampConvention(salesLine);
		if (salesLine.getConventionId() == null && salesLine.getPromotion() != null) {
			salesLine.setConventionId(lineDTO.getGiftLineConventionId());
		}
	}

	/** 3.6.0, B3: a line's convention, from the promotion the save has just read (no query). */
	private static void stampConvention(SalesLine salesLine) {
		salesLine.setConventionId(salesLine.getPromotion() != null ? salesLine.getPromotion().getConventionId() : null);
	}

	/**
	 * Till rights (3.1.0): a pending ticket's line keeps the source of its discount and its promotion, as a completed
	 * sale's does, so a recalled ticket sends them again and the server can verify them (TillRightsGuard); a line stored
	 * before had none and counts as MANUAL. 3.11.0: and its promotion's extra discount, for the same reason and for the part
	 * a split pays; a held line's quantity counts its free pieces, its amounts only the paid ones.
	 */
	private void keepDiscountSource(SalesLine salesLine, ProcessSaleRequestDTO.SaleLineDTO lineDTO) {
		salesLine.setDiscountSource(lineDTO.getDiscountSource());
		salesLine.setPromotion("PROMOTION".equals(lineDTO.getDiscountSource()) && lineDTO.getPromotionId() != null
				? promotionRepository.findById(lineDTO.getPromotionId()).orElse(null)
				: null);
		stampPromotionExtra(salesLine, lineDTO, lineDTO.getFreeQuantity() != null && lineDTO.getFreeQuantity() > 0
				? salesLine.getQuantity().subtract(Quantities.of(lineDTO.getFreeQuantity())) : salesLine.getQuantity());
	}

	/**
	 * 3.11.0 (ZEN, "Remise supplémentaire"): what the promotion's extra percentage took in the line's discount, which already
	 * holds it: nothing is applied here. {@code paid}: the line's paid pieces. The line's discount is the one stored, set
	 * before this call. When the promotion's part and the extra's do not add up to it (a till that paid before its cart was
	 * priced again, a discount changed since), the line keeps neither and the log says so; the sale goes on.
	 */
	private void stampPromotionExtra(SalesLine line, ProcessSaleRequestDTO.SaleLineDTO lineDTO, BigDecimal paid) {
		Double extra = lineDTO.getPromotionExtraPercentage();
		if (extra == null || extra == 0) {
			return;
		}
		double unit = line.getUnitPriceIncludingVat() != null ? line.getUnitPriceIncludingVat() : 0.0;
		double gross = Quantities.lineAmount(unit, paid.max(BigDecimal.ZERO));
		double discount = line.getDiscountAmount() != null ? line.getDiscountAmount()
				: LineDiscounts.money(gross, line.getDiscountPercentage(), null);
		Double amount = PromotionExtra.partOf(line.getPromotion(), extra, gross, discount, paid.max(BigDecimal.ZERO));
		if (amount == null) {
			log.warn("Extra discount not kept on a sale line: item {}, promotion {}, extra {} %, {} paid at {}, discount {}:"
					+ " the promotion's part and the extra do not add up to the line's discount", line.getItem().getItemCode(),
					line.getPromotion() != null ? line.getPromotion().getCode() : lineDTO.getPromotionId(), extra,
					Quantities.plain(paid), unit, discount);
			return;
		}
		line.setPromotionExtraPercentage(extra);
		line.setPromotionExtraAmount(amount);
	}

	/** The same for a pending ticket's header discount (MANUAL, or PROMOTION with its cart promotion). */
	private void keepDiscountSource(SalesHeader salesHeader, ProcessSaleRequestDTO request) {
		salesHeader.setDiscountSource(request.getDiscountSource());
		salesHeader.setPromotion("PROMOTION".equals(request.getDiscountSource()) && request.getPromotionId() != null
				? promotionRepository.findById(request.getPromotionId()).orElse(null)
				: null);
	}

	/** 3.11.0: the till sent a discount of its own with this line (a promotion's, the ERP's it applied, or a manual one). */
	private static boolean hasOwnDiscount(ProcessSaleRequestDTO.SaleLineDTO line) {
		return positive(line.getDiscountPercentage()) || positive(line.getDiscountAmount());
	}

	/**
	 * Apply pricing from PricingService to a sales line
	 * Calculates price and discount based on SalesPrice and SalesDiscount tables; 3.11.0: the discount only when the till
	 * sent no total (a held ticket kept the ERP's percentage beside a total made without it). A line with the till's
	 * discount, its free pieces, or at full price against an ERP discount, has the total before VAT of a direct sale: the
	 * till's, never worked out again here
	 */
	private void applyPricingToSalesLine(SalesLine salesLine, Item item, Customer customer,
			ProcessSaleRequestDTO.SaleLineDTO lineDTO) {
		// Calculate price using PricingService (if enabled, will use SalesPrice/SalesDiscount)
		PricingResult pricingResult = pricingService.calculateItemPrice(item, customer, lineDTO.getQuantity(), null);
		Double calculatedUnitPrice = pricingResult.getUnitPrice();
		Boolean priceIncludesVat = pricingResult.getPriceIncludesVat();
		Double discountPercentage = pricingResult.getDiscountPercentage();

		// Convert price from TTC to HT if needed
		Double unitPriceHT = calculatedUnitPrice;
		if (Boolean.TRUE.equals(priceIncludesVat) && item.getDefaultVAT() != null && item.getDefaultVAT() > 0) {
			// Price is TTC, convert to HT
			unitPriceHT = calculatedUnitPrice / (1.0 + (item.getDefaultVAT() / 100.0));
		}

		// 2.2.1: a decimal quantity's amounts are computed in one place, from the same price and discount as a direct
		// sale (the till's, else the ones found here), so a parked ticket ends with the same total
		if (!Quantities.isWhole(lineDTO.getQuantity())) {
			// 3.11.0: the till's fixed amount too (the ERP's percentage took its place)
			Double percentage = lineDTO.getDiscountPercentage() != null || hasOwnDiscount(lineDTO)
					? lineDTO.getDiscountPercentage() : discountPercentage;
			applyDecimalLineAmounts(salesLine, lineDTO.getUnitPrice() != null ? lineDTO.getUnitPrice() : unitPriceHT,
					lineDTO.getVatPercent() != null ? lineDTO.getVatPercent() : item.getDefaultVAT(), percentage,
					percentage != null ? null : lineDTO.getDiscountAmount());
			return;
		}

		// Calculate line total from calculated price
		Double lineTotalHT = Quantities.lineAmount(unitPriceHT, lineDTO.getQuantity());

		salesLine.setUnitPrice(unitPriceHT);

		// Set discount fields. 3.11.0: the till's own discount first, over the ERP's percentage: it is the one the line's
		// total holds (the engine chose between the two, or the cashier typed it). As a direct sale: its percentage and its
		// amount as sent, the total before VAT with it (the discount is VAT included: never taken off a total before VAT).
		// The same for a line with free pieces, its promotion chosen over the ERP's discount: a held line's quantity counts
		// them, its total does not; and for a line sent at full price while the article has an ERP discount (a "buy N, get M"
		// that gives this line no free piece). The ERP's percentage only on a line sent without its total: worked out here
		boolean freePieces = lineDTO.getFreeQuantity() != null && lineDTO.getFreeQuantity() > 0;
		boolean fullPriceSent = positive(discountPercentage) && lineDTO.getLineTotal() != null;
		if (hasOwnDiscount(lineDTO) || freePieces || fullPriceSent) {
			salesLine.setDiscountPercentage(lineDTO.getDiscountPercentage());
			salesLine.setDiscountAmount(lineDTO.getDiscountAmount());
			if (lineDTO.getLineTotal() != null) {
				lineTotalHT = lineDTO.getLineTotal();
			} else {
				Integer vat = lineDTO.getVatPercent() != null ? lineDTO.getVatPercent() : item.getDefaultVAT();
				double withVat = 1.0 + (vat != null ? vat : 0) / 100.0;
				lineTotalHT -= LineDiscounts.money(lineTotalHT * withVat, lineDTO.getDiscountPercentage(),
						lineDTO.getDiscountAmount()) / withVat;
			}
		} else if (discountPercentage != null) {
			salesLine.setDiscountPercentage(discountPercentage);
			// Calculate discount amount from percentage
			Double discountAmount = lineTotalHT * (discountPercentage / 100.0);
			salesLine.setDiscountAmount(discountAmount);
			lineTotalHT = lineTotalHT - discountAmount;
		} else { // no discount at all: as sent (nothing, or 0)
			salesLine.setDiscountPercentage(lineDTO.getDiscountPercentage());
			salesLine.setDiscountAmount(lineDTO.getDiscountAmount());
		}

		storeLineAmounts(salesLine, item, lineDTO, lineTotalHT);
	}

	/**
	 * A line's total before VAT, then its VAT, its unit price and its total VAT included as the till sent them, worked out
	 * only when it did not: the direct sale's and the held line's, in one place (3.11.0). The unit price is set before.
	 */
	private void storeLineAmounts(SalesLine salesLine, Item item, ProcessSaleRequestDTO.SaleLineDTO lineDTO,
			Double lineTotal) {
		salesLine.setLineTotal(lineTotal);

		Integer vatPercent = lineDTO.getVatPercent() != null ? lineDTO.getVatPercent() : item.getDefaultVAT();
		salesLine.setVatPercent(vatPercent);

		if (lineDTO.getVatAmount() != null) {
			salesLine.setVatAmount(lineDTO.getVatAmount());
		} else {
			salesLine.setVatAmount(calculateVat(lineTotal, vatPercent));
		}

		if (lineDTO.getUnitPriceIncludingVat() != null) {
			salesLine.setUnitPriceIncludingVat(lineDTO.getUnitPriceIncludingVat());
		} else {
			salesLine.setUnitPriceIncludingVat(calculateUnitPriceIncludingVat(salesLine.getUnitPrice(), vatPercent));
		}

		if (lineDTO.getLineTotalIncludingVat() != null) {
			salesLine.setLineTotalIncludingVat(lineDTO.getLineTotalIncludingVat());
		} else {
			salesLine.setLineTotalIncludingVat(
					lineTotal + (salesLine.getVatAmount() != null ? salesLine.getVatAmount() : 0.0));
		}
	}

	/**
	 * Prepare invoice for a completed ticket: set invoiced=true, fiscal registration,
	 * and optional invoice customer name.
	 * If the ticket was TOTALLY_SYNCHED, set status to PARTIALLY_SYNCHED so the sync job
	 * will push POS_Invoice, Fiscal_Registration and invoice customer name to ERP when
	 * available (offline-safe).
	 */
	@Transactional
	public SalesHeader prepareInvoice(Long ticketId, String fiscalRegistration, String invoiceCustomerName) {
		if (fiscalRegistration == null || fiscalRegistration.trim().isEmpty()) {
			throw new IllegalArgumentException("Fiscal Registration is mandatory for preparing an invoice");
		}
		// 3.6.0: the matricule limit the connector declares (ParaFendri 20), as invoice-now: refused here rather than
		// stored and refused later by the ticket export; a connector declaring none (EMTOP) keeps any length
		String tooLong = InvoiceNowService.fiscalRegistrationRefusal(environment, fiscalRegistration);
		if (tooLong != null) {
			throw new IllegalArgumentException(tooLong);
		}
		// NAV limits Bill_to_Name_2 (invoice customer name) to 50 characters
		if (invoiceCustomerName != null && invoiceCustomerName.trim().length() > 50) {
			throw new IllegalArgumentException(
					"Invoice customer name must not exceed 50 characters (ERP limit). Current length: "
							+ invoiceCustomerName.trim().length());
		}
		SalesHeader ticket = salesHeaderRepository.findById(ticketId)
				.orElseThrow(() -> new IllegalArgumentException("Ticket not found: " + ticketId));
		if (ticket.getStatus() != TransactionStatus.COMPLETED) {
			throw new IllegalArgumentException("Only completed tickets can be prepared for invoice");
		}
		if (Boolean.TRUE.equals(ticket.getInvoiced())) {
			throw new IllegalArgumentException("Ticket is already marked as invoiced");
		}
		// 3.6.0: the ERP already holds another ticket under this number (erp_conflict_amount): its invoice would be the
		// other one's. Refused, nothing changed (the export would not ask it either: TicketExportService)
		if (ticket.getErpConflictAmount() != null) {
			throw new IllegalArgumentException("Ticket " + ticket.getSalesNumber() + " is already in the ERP with a"
					+ " different amount (ERP " + ticket.getErpConflictAmount() + ", ours " + ticket.getTotalAmount()
					+ "): it cannot be invoiced, check it in the ERP");
		}
		ticket.setInvoiced(true);
		ticket.setFiscalRegistration(fiscalRegistration.trim());
		if (invoiceCustomerName != null && !invoiceCustomerName.trim().isEmpty()) {
			ticket.setInvoiceCustomerName(invoiceCustomerName.trim());
		}
		if (ticket.getSynchronizationStatus() == SynchronizationStatus.TOTALLY_SYNCHED) {
			ticket.setSynchronizationStatus(SynchronizationStatus.PARTIALLY_SYNCHED);
		}
		return salesHeaderRepository.save(ticket);
	}
}
