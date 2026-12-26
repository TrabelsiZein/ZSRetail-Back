package com.digithink.zsretail.store.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnLine;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.ItemType;
import com.digithink.zsretail.core.model.enumeration.ReturnType;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.ReturnLineRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.repository._BaseRepository;
import com.digithink.zsretail.core.returns.ReturnSettings;
import com.digithink.zsretail.core.service.LoyaltyService;
import com.digithink.zsretail.core.service.QuantityPolicy;
import com.digithink.zsretail.core.service.StockMovementService;
import com.digithink.zsretail.core.service.StockService;
import com.digithink.zsretail.core.service._BaseService;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.repository.ScannedTicketPaymentRepository;
import com.digithink.zsretail.store.dto.ProcessReturnRequestDTO;
import com.digithink.zsretail.store.repository.ReturnVoucherRepository;

import lombok.extern.log4j.Log4j2;

@Service
@Log4j2
public class ReturnHeaderService extends _BaseService<ReturnHeader, Long> {

	/** Step D (3.1.0): the till right of the return, checked on the request. */
	@Autowired
	private TillRightsGuard tillRightsGuard;

	/** 3.4.0, event log step 2: the event of a return. */
	@Autowired
	private com.digithink.zsretail.store.eventlog.TillEvents tillEvents;

	@Autowired
	private ReturnHeaderRepository returnHeaderRepository;

	@Autowired
	private ReturnLineRepository returnLineRepository;

	@Autowired
	private ReturnVoucherRepository returnVoucherRepository;

	@Autowired
	private SalesHeaderRepository salesHeaderRepository;

	@Autowired
	private SalesLineRepository salesLineRepository;

	@Autowired
	private CashierSessionRepository cashierSessionRepository;

	@Autowired
	private GeneralSetupRepository generalSetupRepository;

	@Autowired
	private CashierSessionService cashierSessionService;

	@Autowired
	private StockService stockService;

	@Autowired
	private StockMovementService stockMovementService;

	@Autowired
	private LoyaltyService loyaltyService;

	@Autowired
	private QuantityPolicy quantityPolicy;

	/** What follows the tagged pieces of the tickets (RFID); none by default. */
	@Autowired(required = false)
	private ObjectProvider<SaleTagHooks> saleTagHooks;

	/** 3.6.0, conventions limits L1 (option B): the full return gives the card's use back (absent in the tests by hand). */
	@Autowired(required = false)
	private ConventionUsage conventionUsage;

	@Autowired
	private ScannedTicketPaymentRepository scannedTicketPaymentRepository;

	/** 3.7.0, exchange 2d: the head office's check of a return of an own ticket (absent without a sales push). */
	@Autowired(required = false)
	private OwnReturnGuard ownReturnGuard;

	/** 3.7.0, exchange 3b: the voucher number with the store code while the store takes part (absent off a linked store). */
	@Autowired(required = false)
	private VoucherNumbers voucherNumbers;

	/** 3.7.0, exchange 3c: a new voucher reaches the head office's registry early (absent without a sales push). */
	@Autowired(required = false)
	private com.digithink.zsretail.store.holink.service.VoucherEarlyPush voucherEarlyPush;

	@Override
	protected _BaseRepository<ReturnHeader, Long> getRepository() {
		return returnHeaderRepository;
	}

	/**
	 * Get current cashier session for a user (helper method)
	 */
	public Optional<CashierSession> getCurrentCashierSession(UserAccount user) {
		return cashierSessionService.getCurrentOpenSession(user);
	}

	/**
	 * Check if a ticket can be returned based on max days configuration
	 */
	public boolean canReturnTicket(SalesHeader salesHeader) {
		return canReturnSoldOn(salesHeader.getSalesDate());
	}

	/**
	 * 3.7.0, exchange step 2, part 2c: the store's return period (MAX_DAYS_FOR_RETURN) on a ticket sold on this date, this
	 * store's or another store's (ForeignReturnService); the rule of {@link #canReturnTicket}, unchanged.
	 */
	public boolean canReturnSoldOn(LocalDateTime salesDate) {
		// Get max days for return from GeneralSetup
		Optional<GeneralSetup> maxDaysSetup = generalSetupRepository.findByCode("MAX_DAYS_FOR_RETURN");

		if (!maxDaysSetup.isPresent()) {
			log.warn("MAX_DAYS_FOR_RETURN not found in GeneralSetup, allowing return");
			return true; // If not configured, allow return
		}
		// 3.7.0, exchange part 1a: an empty period is no limit, on purpose (nothing logged)
		if (ReturnSettings.noPeriod(maxDaysSetup.get().getValeur())) {
			return true;
		}

		try {
			int maxDays = Integer.parseInt(maxDaysSetup.get().getValeur());
			LocalDateTime now = LocalDateTime.now();
			long daysDiff = java.time.temporal.ChronoUnit.DAYS.between(salesDate.toLocalDate(), now.toLocalDate());

			return daysDiff <= maxDays;
		} catch (NumberFormatException e) {
			log.error("Invalid MAX_DAYS_FOR_RETURN value: " + maxDaysSetup.get().getValeur(), e);
			return true; // If invalid, allow return
		}
	}

	/**
	 * Check if simple return is enabled
	 */
	public boolean isSimpleReturnEnabled() {
		// Default to disabled if not configured (ReturnSettings.cashRefund: Boolean.parseBoolean, as before)
		return ReturnSettings.cashRefund(settingValue(ReturnSettings.CASH_REFUND));
	}

	/** 3.7.0, exchange part 1a: a return given as a voucher is allowed (RETURN_VOUCHER_ENABLED; the row absent: yes). */
	public boolean isReturnVoucherEnabled() {
		return ReturnSettings.voucher(settingValue(ReturnSettings.VOUCHER));
	}

	/** 3.7.0, exchange part 1a: the exchange is allowed (EXCHANGE_ENABLED; the row absent: no). */
	public boolean isExchangeEnabled() {
		return ReturnSettings.exchange(settingValue(ReturnSettings.EXCHANGE));
	}

	/** A General setup row's value; null when the row is absent. */
	private String settingValue(String code) {
		return generalSetupRepository.findByCode(code).map(GeneralSetup::getValeur).orElse(null);
	}

	/** 3.2.0, step 4: the ticket was paid, even in part, with scanned tickets (meal tickets, gift cheques). */
	public boolean paidByScannedTickets(SalesHeader ticket) {
		return scannedTicketPaymentRepository.existsByPayment_SalesHeader(ticket);
	}

	/** 3.7.0, exchange part 1a: a voucher return refused, the voucher being off (the return screen says it in its language). */
	public static final String VOUCHER_NOT_ENABLED = "Return voucher is not enabled";

	/**
	 * 3.7.0, exchange part 1a: a ticket paid with scanned tickets is never refunded in cash, and the voucher is off: no
	 * return (the exchange, part 1b on, will be its way).
	 */
	public static final String SCANNED_TICKETS_NO_MODE = "Ticket paid with scanned tickets: no cash refund, and the return voucher is not enabled";

	/**
	 * Check if returns for promoted items are blocked
	 */
	public boolean isBlockReturnForPromotion() {
		Optional<GeneralSetup> config = generalSetupRepository.findByCode("BLOCK_RETURN_FOR_PROMOTION");
		if (!config.isPresent()) {
			return false;
		}
		return Boolean.parseBoolean(config.get().getValeur());
	}

	/**
	 * Get return voucher validity days
	 */
	public int getReturnVoucherValidityDays() {
		Optional<GeneralSetup> validityDaysSetup = generalSetupRepository.findByCode("RETURN_VOUCHER_VALIDITY_DAYS");

		if (!validityDaysSetup.isPresent()) {
			return 30; // Default to 30 days
		}

		try {
			return Integer.parseInt(validityDaysSetup.get().getValeur());
		} catch (NumberFormatException e) {
			log.error("Invalid RETURN_VOUCHER_VALIDITY_DAYS value: " + validityDaysSetup.get().getValeur(), e);
			return 30; // Default to 30 days
		}
	}

	// ─── Loyalty points on returns ──────────────────────────────────

	/** True for the fiscal stamp item, which is never part of the goods. */
	static boolean isTaxStamp(Item item) {
		return item != null && TAX_STAMP_CODE.equals(item.getItemCode());
	}

	/**
	 * 3.6.0, loyalty rules A and B: for a ticket with lines that earned no points (SalesLine.loyaltyEligible false), the
	 * goods TTC of the lines that earned and what was returned of them so far, this return included: {eligible,
	 * returned}. Null when no line is marked (every line earned, every ticket of before).
	 */
	static double[] eligibleGoods(List<SalesLine> ticketLines, Returned returned, List<ReturnLine> returnLines) {
		boolean marked = false;
		for (SalesLine line : ticketLines) {
			marked |= Boolean.FALSE.equals(line.getLoyaltyEligible());
		}
		if (!marked) {
			return null;
		}
		double eligible = 0.0;
		double returnedEligible = 0.0;
		for (SalesLine line : ticketLines) {
			if (isTaxStamp(line.getItem()) || Boolean.FALSE.equals(line.getLoyaltyEligible())) {
				continue;
			}
			eligible += line.getLineTotalIncludingVat() != null ? line.getLineTotalIncludingVat() : 0.0;
			returnedEligible += returned.lineTotalIncludingVat(line.getId());
		}
		for (ReturnLine returnLine : returnLines) {
			SalesLine line = returnLine.getOriginalSalesLine();
			if (line == null || isTaxStamp(line.getItem()) || Boolean.FALSE.equals(line.getLoyaltyEligible())
					|| returnLine.getLineTotalIncludingVat() == null) {
				continue;
			}
			returnedEligible += returnLine.getLineTotalIncludingVat();
		}
		return new double[] { eligible, returnedEligible };
	}

	/** The fiscal stamp's item code (3.6.0, conventions B1: ConventionFigures reads lines by their item code). */
	static final String TAX_STAMP_CODE = "TAX_STAMP";

	/** Goods TTC of a ticket (fiscal stamp lines excluded) and its stamp amount: {goods, stamp}. */
	static double[] goodsAndStamp(List<SalesLine> ticketLines) {
		double goods = 0.0;
		double stamp = 0.0;
		for (SalesLine line : ticketLines) {
			double ttc = line.getLineTotalIncludingVat() != null ? line.getLineTotalIncludingVat() : 0.0;
			if (isTaxStamp(line.getItem())) {
				stamp += ttc;
			} else {
				goods += ttc;
			}
		}
		return new double[] { goods, stamp };
	}

	/**
	 * For a ticket partly paid with loyalty points: the part of each goods dinar paid in money,
	 * (total - fiscal stamp) / goods. A return refunds the returned goods TTC times this factor.
	 * Null when the ticket used no points: the existing refund rules then apply unchanged.
	 */
	public static Double loyaltyRefundFactor(SalesHeader ticket, List<SalesLine> ticketLines) {
		Double deduction = ticket.getLoyaltyDeductionAmount();
		if (deduction == null || deduction <= 0 || ticket.getTotalAmount() == null) {
			return null;
		}
		double[] goodsAndStamp = goodsAndStamp(ticketLines);
		return loyaltyRefundFactor(deduction, ticket.getTotalAmount(), goodsAndStamp[0], goodsAndStamp[1]);
	}

	/**
	 * 3.7.0, exchange 2e: the same factor from the ticket's figures (a ticket of another store, as the head office answers
	 * it): its points deduction, its total, its goods TTC and its fiscal stamp. Null when it used no points.
	 */
	public static Double loyaltyRefundFactor(Double deduction, Double total, double goods, double stamp) {
		if (deduction == null || deduction <= 0 || total == null || goods <= 0) {
			return null;
		}
		return Math.max(0.0, total - stamp) / goods;
	}

	/** 3.7.0, exchange 2e: {@link #loyaltyHeaderFactor(SalesHeader, List)} from the ticket's figures. */
	public static Double loyaltyHeaderFactor(Double deduction, Double total, double goods, double stamp) {
		if (deduction == null || deduction <= 0 || total == null || goods <= 0) {
			return null;
		}
		return Math.max(0.0, total + deduction - stamp) / goods;
	}

	/**
	 * What a return gives back of each goods dinar of this ticket: {@link #loyaltyRefundFactor(SalesHeader, List)} for a ticket
	 * partly paid with points, else its ticket discount ({@link #ticketFactor}).
	 */
	public static double refundFactor(SalesHeader ticket, List<SalesLine> ticketLines) {
		Double points = loyaltyRefundFactor(ticket, ticketLines);
		double[] goodsAndStamp = goodsAndStamp(ticketLines);
		return points != null ? points : ticketFactor(ticket.getDiscountPercentage(), ticket.getDiscountAmount(),
				ticket.getTotalAmount(), goodsAndStamp[0], goodsAndStamp[1]);
	}

	/**
	 * 3.12.0: what the ticket discount leaves to pay of the goods: (total - fiscal stamp) / goods: the stamp has no discount and
	 * is never given back. The ticket's percentage when it gives the same money, so a return says the same one; not on a ticket
	 * sold before 3.12.0 with a promotion in %, taken off the stamp too. Without a ticket discount: the total over the lines.
	 */
	static double ticketFactor(Double percentage, Double discount, Double total, double goods, double stamp) {
		boolean inPercent = percentage != null && percentage > 0;
		if (total == null || total < 0 || goods + stamp <= 0) {
			return inPercent ? 1.0 - percentage / 100.0 : 1.0;
		}
		if (!inPercent && (discount == null || discount <= 0) || goods <= 0) {
			return total / (goods + stamp);
		}
		double paid = Math.max(0.0, total - stamp);
		return inPercent && Math.abs(goods * (1.0 - percentage / 100.0) - paid) <= SAME_MONEY ? 1.0 - percentage / 100.0 : paid / goods;
	}

	/** The roundings of a ticket's lines, in dinars. */
	private static final double SAME_MONEY = 0.005;

	/** The percentage the return keeps for the ERP: the ticket's, or the one of what it gives back when the two differ (5 decimals). */
	static Double percentageKept(Double percentage, double factor) {
		return percentage == null || percentage <= 0 || Math.abs(1.0 - percentage / 100.0 - factor) < 1e-9 ? percentage
				: (Double) (Math.round((1.0 - factor) * 100.0 * 100000.0) / 100000.0);
	}

	/**
	 * For a ticket partly paid with loyalty points: goods after the header discount and before the
	 * points, over goods. Lets the return screen show the real discount and the points share on
	 * separate lines. Null when the ticket used no points.
	 */
	public static Double loyaltyHeaderFactor(SalesHeader ticket, List<SalesLine> ticketLines) {
		Double deduction = ticket.getLoyaltyDeductionAmount();
		if (deduction == null || deduction <= 0 || ticket.getTotalAmount() == null) {
			return null;
		}
		double[] goodsAndStamp = goodsAndStamp(ticketLines);
		return loyaltyHeaderFactor(deduction, ticket.getTotalAmount(), goodsAndStamp[0], goodsAndStamp[1]);
	}

	/**
	 * 3.7.0, exchange 2e: what the other stores of the network returned of this store's ticket, as goods for the loyalty
	 * rules: {their goods TTC, their goods TTC of the lines that earned, 1 when every goods line is now returned in full
	 * (this store's returns, this one and theirs: a full return whatever the rounding) else 0, the same for the lines that
	 * earned}. Their share of a line is its TTC times their quantity over the quantity sold.
	 */
	static double[] othersGoods(List<SalesLine> ticketLines, Returned returned, List<ReturnLine> returnLines,
			Map<Long, BigDecimal> othersQuantities) {
		Map<Long, BigDecimal> now = new HashMap<>();
		for (ReturnLine returnLine : returnLines) {
			if (returnLine.getOriginalSalesLine() != null && returnLine.getQuantity() != null) {
				now.merge(returnLine.getOriginalSalesLine().getId(), returnLine.getQuantity(), BigDecimal::add);
			}
		}
		double goods = 0.0;
		double eligibleGoods = 0.0;
		boolean full = true;
		boolean fullEligible = true;
		for (SalesLine line : ticketLines) {
			if (isTaxStamp(line.getItem())) {
				continue;
			}
			BigDecimal sold = line.getQuantity() == null ? BigDecimal.ZERO : line.getQuantity();
			BigDecimal others = othersQuantities.getOrDefault(line.getId(), BigDecimal.ZERO);
			double ttc = line.getLineTotalIncludingVat() != null ? line.getLineTotalIncludingVat() : 0.0;
			double share = others.signum() <= 0 || sold.signum() <= 0 ? 0.0 : Quantities.shareOf(ttc, sold, others);
			boolean lineFull = returned.quantity(line.getId()).add(now.getOrDefault(line.getId(), BigDecimal.ZERO))
					.add(others).compareTo(sold) >= 0;
			goods += share;
			full &= lineFull;
			if (!Boolean.FALSE.equals(line.getLoyaltyEligible())) {
				eligibleGoods += share;
				fullEligible &= lineFull;
			}
		}
		return new double[] { goods, eligibleGoods, full ? 1 : 0, fullEligible ? 1 : 0 };
	}

	/**
	 * 2.2.2: what the earlier returns of a ticket took from each of its sales lines (quantity, amounts excluding and
	 * including VAT, whether one had decimals) and the goods amount they refunded (fiscal stamp excluded, for the
	 * loyalty points). Read by {@link #processReturn} and by the ticket details of the return screen.
	 */
	public static final class Returned {

		private final Map<Long, BigDecimal> quantities = new HashMap<>();
		private final Map<Long, Double> lineTotals = new HashMap<>();
		private final Map<Long, Double> lineTotalsIncludingVat = new HashMap<>();
		private final Set<Long> withDecimals = new HashSet<>();
		private double goods;

		public static Returned of(List<ReturnHeader> returns, ReturnLineRepository returnLines) {
			Returned returned = new Returned();
			for (ReturnHeader header : returns) {
				for (ReturnLine line : returnLines.findByReturnHeader(header)) {
					Long salesLineId = line.getOriginalSalesLine().getId();
					BigDecimal quantity = line.getQuantity() == null ? BigDecimal.ZERO : line.getQuantity();
					returned.quantities.merge(salesLineId, quantity, BigDecimal::add);
					returned.lineTotals.merge(salesLineId, orZero(line.getLineTotal()), Double::sum);
					returned.lineTotalsIncludingVat.merge(salesLineId, orZero(line.getLineTotalIncludingVat()), Double::sum);
					if (!Quantities.isWhole(quantity)) {
						returned.withDecimals.add(salesLineId);
					}
					if (!isTaxStamp(line.getItem()) && line.getLineTotalIncludingVat() != null) {
						returned.goods += line.getLineTotalIncludingVat();
					}
				}
			}
			return returned;
		}

		private static double orZero(Double amount) {
			return amount == null ? 0.0 : amount;
		}

		/** The quantity already returned of the sales line, normalized (0 when none). */
		public BigDecimal quantity(Long salesLineId) {
			return Quantities.normalize(quantities.getOrDefault(salesLineId, BigDecimal.ZERO));
		}

		/** Excluding VAT already refunded for the sales line. */
		public double lineTotal(Long salesLineId) {
			return lineTotals.getOrDefault(salesLineId, 0.0);
		}

		/** Including VAT already refunded for the sales line. */
		public double lineTotalIncludingVat(Long salesLineId) {
			return lineTotalsIncludingVat.getOrDefault(salesLineId, 0.0);
		}

		/** True when an earlier return of the sales line had decimals. */
		public boolean withDecimals(Long salesLineId) {
			return withDecimals.contains(salesLineId);
		}

		/**
		 * True when a return of {@code quantity} on the line follows the decimal rules (amounts rounded to 3 decimals, the
		 * last return takes what is left): the line was sold with decimals, the quantity has some, or an earlier return
		 * of the line had some. False for a whole return of a whole line: the 2.2.1 formula.
		 */
		public boolean decimalInvolved(SalesLine line, BigDecimal quantity) {
			return !Quantities.isWhole(line.getQuantity()) || !Quantities.isWhole(quantity) || withDecimals(line.getId());
		}

		/** Goods TTC already refunded on the ticket, fiscal stamp excluded. */
		public double goods() {
			return goods;
		}
	}

	/**
	 * Process return transactionally
	 */
	@Transactional(rollbackFor = Exception.class)
	public ReturnHeader processReturn(ProcessReturnRequestDTO request, UserAccount currentUser) throws Exception {
		ReturnHeader done = doProcessReturn(request, currentUser, false);
		// 3.7.0, exchange 2d: switch on, the head office checks the other stores' returns and saves this one (call 2),
		// the last step before the commit; refused over what is left, everything above rolls back
		if (ownReturnGuard != null) {
			ownReturnGuard.confirm(done);
		}
		return done;
	}

	/**
	 * 3.7.0, exchange part 1b: the return of an exchange (ExchangeService), in the exchange's transaction. The same return
	 * as {@link #processReturn} in voucher mode (checks, quantities, promotion rule, the till right MAKE_RETURN, stock,
	 * loyalty, the voucher), with three differences: the type is RETURN_VOUCHER whatever the request says; the voucher is
	 * made even while RETURN_VOUCHER_ENABLED is off (it is the exchange's internal credit) and for a ticket paid with
	 * scanned tickets; RETURN_DONE is not written (EXCHANGE_DONE says it all).
	 */
	@Transactional(rollbackFor = Exception.class)
	public ReturnHeader processReturnForExchange(ProcessReturnRequestDTO request, UserAccount currentUser) throws Exception {
		request.setReturnType(ReturnType.RETURN_VOUCHER);
		return doProcessReturn(request, currentUser, true);
	}

	private ReturnHeader doProcessReturn(ProcessReturnRequestDTO request, UserAccount currentUser, boolean exchange)
			throws Exception {
		log.info("Processing return for ticket: " + request.getTicketNumber() + " by user: "
				+ currentUser.getUsername());

		// Get current cashier session
		CashierSession currentSession = cashierSessionRepository
				.findByCashierAndStatus(currentUser, com.digithink.zsretail.core.model.enumeration.SessionStatus.OPENED)
				.orElseThrow(() -> new IllegalStateException("No open cashier session found"));

		// Find original sales header
		SalesHeader originalSalesHeader = salesHeaderRepository.findBySalesNumber(request.getTicketNumber())
				.orElseThrow(() -> new IllegalArgumentException("Ticket not found: " + request.getTicketNumber()));

		// Check if ticket is completed
		if (originalSalesHeader.getStatus() != TransactionStatus.COMPLETED) {
			throw new IllegalStateException("Only completed tickets can be returned");
		}

		// Check if ticket can be returned (max days check)
		if (!canReturnTicket(originalSalesHeader)) {
			throw new IllegalStateException("This ticket is too old to be returned");
		}

		// Validate return type
		// 3.7.0, exchange part 1a: a voucher return needs RETURN_VOUCHER_ENABLED (the row absent: allowed, as before)
		if (request.getReturnType() == ReturnType.RETURN_VOUCHER && !exchange && !isReturnVoucherEnabled()) {
			throw new IllegalStateException(VOUCHER_NOT_ENABLED);
		}
		if (request.getReturnType() == ReturnType.SIMPLE_RETURN && !isSimpleReturnEnabled()) {
			throw new IllegalStateException("Simple return is not enabled");
		}
		// 3.2.0, step 4: a ticket paid, even in part, with scanned tickets (meal tickets, gift cheques) is never refunded in
		// cash: a return voucher only (a refund split between cash and voucher is for later)
		if (request.getReturnType() == ReturnType.SIMPLE_RETURN && paidByScannedTickets(originalSalesHeader)) {
			if (!isReturnVoucherEnabled()) { // 3.7.0, exchange part 1a: no voucher to offer instead
				throw new IllegalStateException(SCANNED_TICKETS_NO_MODE);
			}
			throw new IllegalStateException("Ce ticket a été payé, au moins en partie, par tickets restaurant ou chèques cadeaux :"
					+ " il ne se rembourse pas en espèces. Faites un bon de retour.");
		}

		// Validate return lines
		if (request.getReturnLines() == null || request.getReturnLines().isEmpty()) {
			throw new IllegalArgumentException("At least one return line is required");
		}

		// Block return if the ticket had a cart-level promotion
		if (isBlockReturnForPromotion() && "PROMOTION".equals(originalSalesHeader.getDiscountSource())) {
			throw new IllegalStateException("Ce ticket bénéficie d'une promotion globale. Aucun retour n'est autorisé pour les articles en promotion.");
		}

		// Step D: the return needs the role's right or the grant of a badge scan (403 otherwise, nothing written)
		tillRightsGuard.checkReturn(request, currentUser, currentSession, "RETURN of " + request.getTicketNumber());
		// 3.9.1: and the right of its type, money given back or a voucher; an exchange's is asked by ExchangeService, only
		// when a voucher is left to the customer
		if (!exchange) {
			tillRightsGuard.checkReturnType(request, request.getReturnType() == ReturnType.RETURN_VOUCHER
					? com.digithink.zsretail.core.model.enumeration.BadgePermission.ISSUE_RETURN_VOUCHER
					: com.digithink.zsretail.core.model.enumeration.BadgePermission.CASH_REFUND, currentUser, currentSession,
					"RETURN of " + request.getTicketNumber());
		}

		// Get all sales lines for the original ticket
		List<SalesLine> originalSalesLines = salesLineRepository.findBySalesHeader(originalSalesHeader);

		// Get all previous returns for this sales header to calculate remaining
		// quantities
		List<ReturnHeader> previousReturns = returnHeaderRepository.findAllByOriginalSalesHeader(originalSalesHeader);

		// Calculate already returned quantities for each sales line, and the goods amount already
		// returned (fiscal stamp excluded) for the cumulative loyalty points adjustment
		Returned returned = Returned.of(previousReturns, returnLineRepository);
		double previouslyReturnedGoods = returned.goods();

		// 3.12.0, the linked offers: another line given back while a gift of the ticket is not, or a part of the line of a gift at a
		// percentage: its own right, for an exchange too
		if (GiftReturnRule.asksRight(originalSalesLines, returned::quantity, request.getReturnLines())) {
			tillRightsGuard.checkReturnWithGift(request, currentUser, currentSession, "RETURN of " + request.getTicketNumber());
		}

		// Validate return quantities
		double totalReturnAmount = 0.0;
		List<ReturnLine> returnLines = new ArrayList<>();
		List<Boolean> wholeRemaining = new ArrayList<>();

		for (ProcessReturnRequestDTO.ReturnLineDTO returnLineDTO : request.getReturnLines()) {
			// Find original sales line
			SalesLine originalSalesLine = originalSalesLines.stream()
					.filter(line -> line.getId().equals(returnLineDTO.getSalesLineId())).findFirst()
					.orElseThrow(() -> new IllegalArgumentException(
							"Sales line not found: " + returnLineDTO.getSalesLineId()));

			// Block return if this line was sold via a promotion
			if (isBlockReturnForPromotion() && "PROMOTION".equals(originalSalesLine.getDiscountSource())) {
				String itemName = originalSalesLine.getItem() != null ? originalSalesLine.getItem().getName() : "Article";
				throw new IllegalStateException("L'article '" + itemName + "' a été vendu en promotion et ne peut pas être retourné.");
			}

			// Validate quantity
			if (returnLineDTO.getQuantity() == null || returnLineDTO.getQuantity().signum() <= 0) {
				throw new IllegalArgumentException("Return quantity must be greater than 0");
			}

			// 2.2.2: decimal quantities. A line sold with decimals while the store no longer allows them is not returnable;
			// a quantity asked with decimals needs the setting, and never more than 3 decimals (refused by name before
			// anything is written, never rounded)
			com.digithink.zsretail.core.model.Item soldItem = originalSalesLine.getItem();
			String soldCode = soldItem == null ? null : soldItem.getItemCode();
			String soldName = soldItem == null ? null : soldItem.getName();
			BigDecimal soldQuantity = originalSalesLine.getQuantity();
			BigDecimal quantity = Quantities.normalize(returnLineDTO.getQuantity());
			if (!Quantities.isWhole(soldQuantity) && !quantityPolicy.decimalAllowed()) {
				throw new IllegalArgumentException(Quantities.notAllowedInStore(soldCode, soldName, soldQuantity));
			}
			quantityPolicy.check(quantity, Quantities.itemLabel(soldCode, soldName));

			// Calculate remaining returnable quantity
			BigDecimal alreadyReturned = returned.quantity(originalSalesLine.getId());
			BigDecimal remainingReturnable = Quantities.normalize(soldQuantity.subtract(alreadyReturned));
			if (quantity.compareTo(remainingReturnable) > 0) {
				throw new IllegalArgumentException("Return quantity (" + Quantities.plain(quantity)
						+ ") cannot exceed remaining returnable quantity (" + Quantities.plain(remainingReturnable) + ")");
			}

			// Calculate line totals (both HT and TTC)
			// Calculate proportional amounts based on return quantity
			double unitPriceHT = originalSalesLine.getUnitPrice();
			double unitPriceTTC = originalSalesLine.getUnitPriceIncludingVat();
			double lineTotalHT;
			double lineTotalTTC;
			if (!returned.decimalInvolved(originalSalesLine, quantity)) {
				// whole return of a whole line: the 2.2.1 formula, unchanged
				int wholeSold = soldQuantity.intValueExact();
				int wholeQuantity = quantity.intValueExact();
				lineTotalHT = (originalSalesLine.getLineTotal() / wholeSold) * wholeQuantity;
				lineTotalTTC = (originalSalesLine.getLineTotalIncludingVat() / wholeSold) * wholeQuantity;
			} else if (quantity.compareTo(remainingReturnable) == 0) {
				// the return that closes the line: what is left of it, so the refunds add up to the line paid
				lineTotalHT = Quantities.roundAmount(
						originalSalesLine.getLineTotal() - returned.lineTotal(originalSalesLine.getId()));
				lineTotalTTC = Quantities.roundAmount(originalSalesLine.getLineTotalIncludingVat()
						- returned.lineTotalIncludingVat(originalSalesLine.getId()));
			} else {
				lineTotalHT = Quantities.shareOf(originalSalesLine.getLineTotal(), soldQuantity, quantity);
				lineTotalTTC = Quantities.shareOf(originalSalesLine.getLineTotalIncludingVat(), soldQuantity, quantity);
			}

			// Create return line
			ReturnLine returnLine = new ReturnLine();
			returnLine.setReturnHeader(null); // Will be set after header is created
			returnLine.setOriginalSalesLine(originalSalesLine);
			returnLine.setItem(originalSalesLine.getItem());
			returnLine.setQuantity(quantity);
			returnLine.setUnitPrice(unitPriceHT); // Store HT unit price
			returnLine.setUnitPriceIncludingVat(unitPriceTTC); // Store TTC unit price
			returnLine.setLineTotal(lineTotalHT); // Store HT line total
			returnLine.setLineTotalIncludingVat(lineTotalTTC); // Store TTC line total
			// 3.1.2: the sale's cost, null included; a service or a discount item 0 (no cost by nature, ItemType.carriesNoCost)
			returnLine.setUnitCost(originalSalesLine.getItem() != null && ItemType.noCost(originalSalesLine.getItem().getType())
					? BigDecimal.ZERO.setScale(3) : originalSalesLine.getUnitCost());
			returnLine.setNotes("");

			returnLines.add(returnLine);
			wholeRemaining.add(quantity.compareTo(remainingReturnable) == 0);
			totalReturnAmount += lineTotalTTC;
		}

		// Apply the original ticket's header discount to the return amount so the voucher
		// refunds exactly what the customer paid for the returned lines.
		// 3.12.0: the fiscal stamp apart, in one place (ticketFactor); the return screen shows the same (ticket-details, refundFactor)
		double refundFactor = refundFactor(originalSalesHeader, originalSalesLines);
		double effectiveTotalReturnAmount = totalReturnAmount * refundFactor;
		log.info("Return amount: goods returned {}, refund factor {}, given back {}", totalReturnAmount, refundFactor, effectiveTotalReturnAmount);

		// Ticket partly paid with loyalty points: refund only the money actually paid for the returned
		// goods; the points go back as points (LoyaltyService.applyReturn). The header discount and the
		// points share are folded into one rate so NAV reconciles lines x (1 - pct) = refund.
		Double returnDiscountPercentage = percentageKept(originalSalesHeader.getDiscountPercentage(), refundFactor);
		if (loyaltyRefundFactor(originalSalesHeader, originalSalesLines) != null) {
			// Rounded to 5 decimals, the precision NAV keeps; the refund above uses the exact factor
			returnDiscountPercentage = Math.round((1.0 - refundFactor) * 100.0 * 100000.0) / 100000.0;
		}

		// Generate return number
		String returnNumber = generateReturnNumber();

		// Create return header
		ReturnHeader returnHeader = new ReturnHeader();
		returnHeader.setReturnNumber(returnNumber);
		returnHeader.setReturnDate(LocalDateTime.now());
		returnHeader.setOriginalSalesHeader(originalSalesHeader);
		returnHeader.setCreatedByUser(currentUser);
		returnHeader.setCashierSession(currentSession);
		returnHeader.setReturnType(request.getReturnType());
		returnHeader.setStatus(TransactionStatus.COMPLETED);
		returnHeader.setTotalReturnAmount(effectiveTotalReturnAmount);
		returnHeader.setNotes(request.getNotes());
		returnHeader.setDiscountPercentage(returnDiscountPercentage);

		// Save return header
		returnHeader = save(returnHeader);
		log.info("Return header created: " + returnHeader.getId());

		// Save return lines
		for (ReturnLine returnLine : returnLines) {
			returnLine.setReturnHeader(returnHeader);
			returnLineRepository.save(returnLine);
		}

		// 3.6.0, conventions limits L1 (option B): the return that closes the ticket's last counted line gives the card's
		// use back. Only a ticket with a convention benefit (convention_use set): any other ticket, nothing more runs.
		if (conventionUsage != null && originalSalesHeader.getConventionUse() != null) {
			conventionUsage.returned(originalSalesHeader, originalSalesLines, lineId -> {
				BigDecimal back = returned.quantity(lineId);
				for (ReturnLine now : returnLines) {
					if (lineId.equals(now.getOriginalSalesLine().getId()) && now.getQuantity() != null) {
						back = back.add(now.getQuantity());
					}
				}
				return back;
			});
		}

		// Update stock for all return types — goods always come back to stock regardless of refund method.
		for (ReturnLine returnLine : returnLines) {
			if (returnLine.getItem() != null && returnLine.getQuantity() != null && returnLine.getQuantity().signum() > 0) {
				stockService.incrementForReturn(returnLine.getItem().getId(), returnLine.getQuantity());
				if (request.getReturnType() == ReturnType.SIMPLE_RETURN) {
					stockMovementService.recordSimpleReturn(
							returnLine.getItem().getId(), returnLine.getQuantity(),
							returnLine.getUnitPrice(), null, returnLine.getUnitPriceIncludingVat(),
							returnHeader.getId(), returnHeader.getCashierSession());
				} else {
					stockMovementService.recordVoucherReturn(
							returnLine.getItem().getId(), returnLine.getQuantity(),
							returnLine.getUnitPrice(), null, returnLine.getUnitPriceIncludingVat(),
							returnHeader.getId(), returnHeader.getCashierSession());
				}
			}
		}

		// The tagged pieces back in stock (RFID), none without the hook
		SaleTagHooks tagHook = saleTagHooks == null ? null : saleTagHooks.getIfAvailable();
		if (tagHook != null) {
			List<SaleTagHooks.ReturnedLine> taggedLines = new ArrayList<>();
			for (int i = 0; i < returnLines.size(); i++) {
				taggedLines.add(new SaleTagHooks.ReturnedLine(returnLines.get(i), wholeRemaining.get(i)));
			}
			tagHook.returned(returnHeader, taggedLines,
					request.getReturnedEpcs() == null ? new ArrayList<>() : request.getReturnedEpcs());
		}

		// If return type is RETURN_VOUCHER, create voucher. 3.11.0: none of 0 (a ticket paid with loyalty points only: its
		// points go back, no money); an exchange always has its voucher, the credit it is built on
		if (request.getReturnType() == ReturnType.RETURN_VOUCHER
				&& (exchange || Quantities.roundAmount(effectiveTotalReturnAmount) > 0)) {
			ReturnVoucher voucher = createReturnVoucher(returnHeader, originalSalesHeader.getCustomer());
			returnHeader.setReturnVoucher(voucher);
			returnHeader = save(returnHeader);
		}

		// Loyalty: give converted points back and remove only the points the returned goods earned,
		// cumulatively over every return of this ticket (LoyaltyService.applyReturn). Not caught on
		// purpose: applyReturn joins this transaction, so a failure there fails the return anyway,
		// and letting it propagate gives the POS the real reason.
		if (originalSalesHeader.getLoyaltyMember() != null) {
			double[] goodsAndStamp = goodsAndStamp(originalSalesLines);
			double returnedGoodsNow = 0.0;
			for (ReturnLine returnLine : returnLines) {
				if (!isTaxStamp(returnLine.getItem()) && returnLine.getLineTotalIncludingVat() != null) {
					returnedGoodsNow += returnLine.getLineTotalIncludingVat();
				}
			}
			double[] eligible = eligibleGoods(originalSalesLines, returned, returnLines);
			// 3.7.0, exchange 2e: while the store takes part, other stores may have given some of the ticket back and taken
			// their share of its points: counted here too (one call; none, or no answer: this store's figures, as before)
			OwnReturnGuard.LoyaltyElsewhere elsewhere = ownReturnGuard == null ? null
					: ownReturnGuard.loyaltyElsewhere(originalSalesHeader, originalSalesLines, returnHeader);
			if (elsewhere != null) {
				double[] others = othersGoods(originalSalesLines, returned, returnLines, elsewhere.quantities());
				double returnedGross = others[2] > 0 ? goodsAndStamp[0]
						: previouslyReturnedGoods + returnedGoodsNow + others[0];
				Double eligibleGross = eligible == null ? null : eligible[0];
				Double returnedEligible = eligible == null ? null
						: others[3] > 0 ? eligible[0] : eligible[1] + others[1];
				loyaltyService.applyReturn(originalSalesHeader.getLoyaltyMember().getId(), originalSalesHeader,
						returnHeader, goodsAndStamp[0], returnedGross, goodsAndStamp[1], eligibleGross, returnedEligible,
						elsewhere.points());
			} else if (eligible == null) { // every line earned (and every ticket of before): as before
				loyaltyService.applyReturn(originalSalesHeader.getLoyaltyMember().getId(), originalSalesHeader,
						returnHeader, goodsAndStamp[0], previouslyReturnedGoods + returnedGoodsNow, goodsAndStamp[1]);
			} else { // 3.6.0, loyalty rules A and B: points removed only for the lines that earned
				loyaltyService.applyReturn(originalSalesHeader.getLoyaltyMember().getId(), originalSalesHeader,
						returnHeader, goodsAndStamp[0], previouslyReturnedGoods + returnedGoodsNow, goodsAndStamp[1],
						eligible[0], eligible[1]);
			}
		}

		if (tillEvents != null && !exchange) tillEvents.returnDone(returnHeader, returnLines.size());
		return returnHeader;
	}

	/**
	 * Create return voucher. Return header total (and thus voucher amount) already has
	 * the original ticket's header discount applied in processReturn.
	 */
	ReturnVoucher createReturnVoucher(ReturnHeader returnHeader, Customer customer) throws Exception {
		String voucherNumber = generateVoucherNumber();
		int validityDays = getReturnVoucherValidityDays();
		LocalDate expiryDate = LocalDate.now().plusDays(validityDays);

		double voucherAmount = returnHeader.getTotalReturnAmount() != null ? returnHeader.getTotalReturnAmount() : 0.0;

		ReturnVoucher voucher = new ReturnVoucher();
		voucher.setVoucherNumber(voucherNumber);
		voucher.setVoucherDate(LocalDateTime.now());
		voucher.setReturnHeader(returnHeader);
		voucher.setCustomer(customer);
		voucher.setVoucherAmount(voucherAmount);
		voucher.setExpiryDate(expiryDate);
		voucher.setStatus(TransactionStatus.PENDING);
		voucher.setUsedAmount(0.0);
		voucher.setNotes("Return voucher for return: " + returnHeader.getReturnNumber());

		voucher = returnVoucherRepository.save(voucher);
		log.info("Return voucher created: " + voucher.getVoucherNumber());
		if (voucherEarlyPush != null) { // 3.7.0, exchange 3c: only while the store takes part, after the commit
			voucherEarlyPush.voucherChanged();
		}

		return voucher;
	}

	/**
	 * Generate unique return number
	 */
	String generateReturnNumber() {
		LocalDateTime now = LocalDateTime.now();
		String prefix = "RET-" + now.getYear() + String.format("%02d", now.getMonthValue());
		long count = returnHeaderRepository.count() + 1;
		return prefix + "-" + String.format("%06d", count);
	}

	/**
	 * Generate unique voucher number. 3.7.0, exchange 3b: while the store takes part in the vouchers between stores, the
	 * number with the store code (VoucherNumbers); otherwise, as before.
	 */
	private String generateVoucherNumber() {
		String networkNumber = voucherNumbers == null ? null : voucherNumbers.next();
		if (networkNumber != null) {
			return networkNumber;
		}
		LocalDateTime now = LocalDateTime.now();
		String prefix = "VOU-" + now.getYear() + String.format("%02d", now.getMonthValue());
		long count = returnVoucherRepository.count() + 1;
		return prefix + "-" + String.format("%06d", count);
	}

	/**
	 * Get return details by ID
	 */
	public ReturnHeader getReturnDetails(Long returnId) {
		return returnHeaderRepository.findById(returnId)
				.orElseThrow(() -> new IllegalArgumentException("Return not found: " + returnId));
	}

	/**
	 * Get return by return number
	 */
	public Optional<ReturnHeader> getReturnByReturnNumber(String returnNumber) {
		return returnHeaderRepository.findByReturnNumber(returnNumber);
	}
}
