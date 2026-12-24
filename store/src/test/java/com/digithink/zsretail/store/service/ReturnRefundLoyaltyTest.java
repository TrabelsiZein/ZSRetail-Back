package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.LoyaltyEarningTier;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.LoyaltyTransaction;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnLine;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType;
import com.digithink.zsretail.core.model.enumeration.ReturnType;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.LoyaltyMemberRepository;
import com.digithink.zsretail.core.repository.LoyaltyProgramRepository;
import com.digithink.zsretail.core.repository.LoyaltyTransactionRepository;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.ReturnLineRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.service.LoyaltyService;
import com.digithink.zsretail.core.service.QuantityPolicy;
import com.digithink.zsretail.core.service.StockMovementService;
import com.digithink.zsretail.core.service.StockService;
import com.digithink.zsretail.core.service._BaseService;
import com.digithink.zsretail.store.dto.ProcessReturnRequestDTO;
import com.digithink.zsretail.store.repository.ReturnVoucherRepository;
import com.digithink.zsretail.store.support.InMemoryTillRights;

/**
 * Returns: money refunded and member points. Tickets without loyalty points keep their
 * refund rules unchanged; tickets partly paid with points refund only the money actually
 * paid, give the converted points back, and remove only the points the returned goods earned.
 * Runs the real ReturnHeaderService and LoyaltyService over in-memory stubs.
 */
class ReturnRefundLoyaltyTest {

	private static final double STAMP = 0.1;
	private static final double EPS = 1e-9;

	private ReturnHeaderService returns;
	private QuantityPolicy quantityPolicy;
	private final List<BigDecimal> stockBack = new ArrayList<>();
	private final UserAccount cashier = new UserAccount();
	private final CashierSession session = new CashierSession();
	private final Item stampItem = new Item();

	private final Map<String, String> settings = new HashMap<>();
	private final Map<String, SalesHeader> salesByNumber = new HashMap<>();
	private final Map<SalesHeader, List<SalesLine>> linesBySale = new java.util.IdentityHashMap<>(); // tickets mutate, so key by identity
	private final List<ReturnHeader> savedReturns = new ArrayList<>();
	private final List<ReturnLine> savedReturnLines = new ArrayList<>();
	private final List<ReturnVoucher> savedVouchers = new ArrayList<>();
	private final Map<Long, LoyaltyMember> members = new HashMap<>();
	private final List<LoyaltyTransaction> loyaltyTransactions = new ArrayList<>();
	private long nextId;

	@BeforeEach
	void setUp() throws Exception {
		nextId = 1000;
		settings.clear();
		settings.put("LOYALTY_ENABLED", "true");
		settings.put("ENABLE_SIMPLE_RETURN", "true");
		cashier.setUsername("cashier");
		session.setId(7L);
		stampItem.setId(99L);
		stampItem.setItemCode("TAX_STAMP");
		stampItem.setName("Timbre Fiscal");

		GeneralSetupRepository setupRepository = stub(GeneralSetupRepository.class, (m, a) -> {
			if (!"findByCode".equals(m)) return UNHANDLED;
			if (!settings.containsKey(a[0])) return Optional.empty();
			GeneralSetup setup = new GeneralSetup();
			setup.setCode((String) a[0]);
			setup.setValeur(settings.get(a[0]));
			return Optional.of(setup);
		});

		LoyaltyService loyalty = new LoyaltyService();
		inject(loyalty, LoyaltyService.class, "generalSetupRepository", setupRepository);
		inject(loyalty, LoyaltyService.class, "loyaltyMemberRepository", stub(LoyaltyMemberRepository.class, (m, a) -> {
			switch (m) {
				case "findById": return Optional.ofNullable(members.get(a[0]));
				case "save": return a[0];
				default: return UNHANDLED;
			}
		}));
		inject(loyalty, LoyaltyService.class, "loyaltyProgramRepository", stub(LoyaltyProgramRepository.class,
				(m, a) -> "findCurrentActivePrograms".equals(m) ? new ArrayList<>() : UNHANDLED));
		inject(loyalty, LoyaltyService.class, "loyaltyTransactionRepository", stub(LoyaltyTransactionRepository.class, (m, a) -> {
			switch (m) {
				case "save":
					loyaltyTransactions.add((LoyaltyTransaction) a[0]);
					return a[0];
				case "findByLoyaltyMemberAndSalesHeaderAndType":
					return transactionsOf((LoyaltyMember) a[0], (SalesHeader) a[1], (LoyaltyTransactionType) a[2]);
				case "findTopByLoyaltyMemberAndSalesHeaderAndTypeOrderByCreatedAtDesc": {
					List<LoyaltyTransaction> found = transactionsOf((LoyaltyMember) a[0], (SalesHeader) a[1], (LoyaltyTransactionType) a[2]);
					return found.isEmpty() ? Optional.empty() : Optional.of(found.get(found.size() - 1));
				}
				default: return UNHANDLED;
			}
		}));

		returns = new ReturnHeaderService();
		inject(returns, ReturnHeaderService.class, "tillRightsGuard", InMemoryTillRights.allowAll()); // step D
		// 3.2.0, step 4: no ticket paid with scanned tickets here
		inject(returns, ReturnHeaderService.class, "scannedTicketPaymentRepository", scannedTickets);
		inject(returns, _BaseService.class, "currentUserProvider", new CurrentUserProvider() {
			@Override
			public String getCurrentUserName() {
				return "cashier";
			}
		});
		inject(returns, ReturnHeaderService.class, "loyaltyService", loyalty);
		inject(returns, ReturnHeaderService.class, "generalSetupRepository", setupRepository);
		quantityPolicy = new QuantityPolicy(); // the real policy, ALLOW_DECIMAL_QUANTITY read from the settings map
		inject(quantityPolicy, QuantityPolicy.class, "generalSetupRepository", setupRepository);
		inject(returns, ReturnHeaderService.class, "quantityPolicy", quantityPolicy);
		inject(returns, ReturnHeaderService.class, "cashierSessionRepository", stub(CashierSessionRepository.class, (m, a) ->
				"findByCashierAndStatus".equals(m) ? Optional.of(session) : UNHANDLED));
		inject(returns, ReturnHeaderService.class, "salesHeaderRepository", stub(SalesHeaderRepository.class, (m, a) ->
				"findBySalesNumber".equals(m) ? Optional.ofNullable(salesByNumber.get(a[0])) : UNHANDLED));
		inject(returns, ReturnHeaderService.class, "salesLineRepository", stub(SalesLineRepository.class, (m, a) ->
				"findBySalesHeader".equals(m) ? new ArrayList<>(linesBySale.getOrDefault(a[0], new ArrayList<>())) : UNHANDLED));
		inject(returns, ReturnHeaderService.class, "returnHeaderRepository", stub(ReturnHeaderRepository.class, (m, a) -> {
			switch (m) {
				case "save": {
					ReturnHeader h = (ReturnHeader) a[0];
					if (h.getId() == null) h.setId(nextId++);
					if (savedReturns.stream().noneMatch(r -> r == h)) savedReturns.add(h);
					return h;
				}
				case "findAllByOriginalSalesHeader":
					return savedReturns.stream().filter(r -> r.getOriginalSalesHeader() == a[0]).collect(Collectors.toList());
				case "count": return (long) savedReturns.size();
				default: return UNHANDLED;
			}
		}));
		inject(returns, ReturnHeaderService.class, "returnLineRepository", stub(ReturnLineRepository.class, (m, a) -> {
			switch (m) {
				case "save": {
					ReturnLine l = (ReturnLine) a[0];
					if (l.getId() == null) l.setId(nextId++);
					savedReturnLines.add(l);
					return l;
				}
				case "findByReturnHeader":
					return savedReturnLines.stream().filter(l -> l.getReturnHeader() == a[0]).collect(Collectors.toList());
				default: return UNHANDLED;
			}
		}));
		inject(returns, ReturnHeaderService.class, "returnVoucherRepository", stub(ReturnVoucherRepository.class, (m, a) -> {
			switch (m) {
				case "save": {
					ReturnVoucher v = (ReturnVoucher) a[0];
					if (v.getId() == null) v.setId(nextId++);
					savedVouchers.add(v);
					return v;
				}
				case "count": return (long) savedVouchers.size();
				default: return UNHANDLED;
			}
		}));
		inject(returns, ReturnHeaderService.class, "stockService", new StockService() {
			@Override
			public void incrementForReturn(Long itemId, BigDecimal quantity) {
				stockBack.add(quantity); // what goes back to stock, as asked
			}
		});
		inject(returns, ReturnHeaderService.class, "stockMovementService", new StockMovementService() {
			@Override
			public void recordSimpleReturn(Long itemId, BigDecimal quantity, Double unitPriceHt, Integer vatPercent,
					Double unitPriceTtc, Long returnHeaderId, CashierSession s) {
				// stock is not under test
			}

			@Override
			public void recordVoucherReturn(Long itemId, BigDecimal quantity, Double unitPriceHt, Integer vatPercent,
					Double unitPriceTtc, Long returnHeaderId, CashierSession s) {
				// stock is not under test
			}
		});
	}

	/** 3.2.0, step 4: the sales paid with scanned tickets (none unless a test says so). */
	private final com.digithink.zsretail.store.repository.ScannedTicketPaymentRepository scannedTickets = org.mockito.Mockito
			.mock(com.digithink.zsretail.store.repository.ScannedTicketPaymentRepository.class);

	@Test
	@DisplayName("3.2.0, step 4: a ticket paid with scanned tickets is never refunded in cash; a return voucher is")
	void scannedTicketsNeverInCash() throws Exception {
		SalesHeader sale = sale(null, 0.0, 0, 0.0, 100.0, 50.0);
		org.mockito.Mockito.when(scannedTickets.existsByPayment_SalesHeader(sale)).thenReturn(true);
		IllegalStateException refused = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
				() -> returnLines(sale, ReturnType.SIMPLE_RETURN, 1));
		org.junit.jupiter.api.Assertions.assertTrue(refused.getMessage().contains("il ne se rembourse pas en espèces"),
				refused.getMessage());
		ReturnHeader voucher = returnLines(sale, ReturnType.RETURN_VOUCHER, 1);
		assertEquals(50.0, voucher.getTotalReturnAmount().doubleValue(), 1e-6);
	}

	@Test
	@DisplayName("3.4.0, event log step 2: a return writes RETURN_DONE, its amount, the ticket returned, and the badge's owner"
			+ " whose grant the request used (MAKE_RETURN)")
	void returnEvent() throws Exception {
		com.digithink.zsretail.core.support.InMemoryEventLog log = new com.digithink.zsretail.core.support.InMemoryEventLog();
		log.contexts.add(new com.digithink.zsretail.store.eventlog.StoreEventContext(id -> Optional.empty(),
				id -> Optional.empty(), address -> Optional.empty()));
		inject(returns, ReturnHeaderService.class, "tillEvents",
				new com.digithink.zsretail.store.eventlog.TillEvents(log.eventLog()));
		org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
				new org.springframework.web.context.request.ServletRequestAttributes(
						new org.springframework.mock.web.MockHttpServletRequest()));
		try {
			UserAccount owner = new UserAccount();
			owner.setId(1L);
			owner.setUsername("karim");
			owner.setFullName("Karim Responsable");
			com.digithink.zsretail.store.model.TillGrant grant = new com.digithink.zsretail.store.model.TillGrant();
			grant.setBadgeOwner(owner);
			com.digithink.zsretail.store.eventlog.TillRequestGrants.keep(grant); // as TillRightsGuard.checkReturn does

			SalesHeader sale = sale(null, 0.0, 0, 0.0, 100.0, 50.0);
			ReturnHeader done = returnLines(sale, ReturnType.SIMPLE_RETURN, 1);
			com.digithink.zsretail.core.eventlog.model.EventLogEntry row = log.only("RETURN_DONE");
			assertEquals(50.0, row.getAmount(), 1e-6);
			assertEquals(String.valueOf(done.getId()), row.getSubjectId());
			assertEquals("karim", row.getAuthorisedByLogin());
			assertEquals("Karim Responsable", row.getAuthorisedByName());
			org.junit.jupiter.api.Assertions.assertTrue(row.getDetails().contains("remboursés en espèces"), row.getDetails());
		} finally {
			org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
		}
	}

	// ─── Tickets without loyalty points: refund rules unchanged ──────

	@Test
	@DisplayName("No discount: returning one article refunds its price")
	void noDiscountRefund() throws Exception {
		SalesHeader sale = sale(null, 0.0, 0, 0.0, 100.0, 50.0);
		ReturnHeader r = returnLines(sale, ReturnType.SIMPLE_RETURN, 1);
		assertEquals(50.0, r.getTotalReturnAmount().doubleValue(), 1e-6);
		assertNull(r.getDiscountPercentage());
	}

	@Test
	@DisplayName("3.1.2: a return line takes the unit cost of its sales line, null included; the item's CMP of today is never read")
	void returnTakesTheSaleLineCost() throws Exception {
		SalesHeader sale = sale(null, 0.0, 0, 0.0, 100.0, 50.0);
		SalesLine costed = linesBySale.get(sale).get(0);
		SalesLine unknown = linesBySale.get(sale).get(1); // sold before 3.1.2: no cost
		costed.setUnitCost(new BigDecimal("41.250"));
		costed.getItem().setCostPrice(60.0); // the CMP moved since the sale
		unknown.getItem().setCostPrice(30.0);

		assertEquals(new BigDecimal("41.250"), storedLine(returnLines(sale, ReturnType.SIMPLE_RETURN, 0)).getUnitCost());
		assertNull(storedLine(returnLines(sale, ReturnType.SIMPLE_RETURN, 1)).getUnitCost(),
				"null stays null: the sale counted no cost");
	}

	@Test
	@DisplayName("3.1.2: a service or a discount item returned takes cost 0 (no cost by nature), even when its sale line has none")
	void noCostTypeReturned() throws Exception {
		SalesHeader sale = sale(null, 0.0, 0, 0.0, 100.0, 50.0);
		SalesLine service = linesBySale.get(sale).get(0);
		service.getItem().setType(com.digithink.zsretail.core.model.enumeration.ItemType.SERVICE);
		SalesLine product = linesBySale.get(sale).get(1);
		assertEquals(new BigDecimal("0.000"), storedLine(returnLines(sale, ReturnType.SIMPLE_RETURN, 0)).getUnitCost());
		assertNull(storedLine(returnLines(sale, ReturnType.SIMPLE_RETURN, 1)).getUnitCost(), "a product sold without cost: null");
		assertNull(product.getUnitCost());
	}

	@Test
	@DisplayName("Percentage discount: the refund applies the ticket's percentage")
	void percentDiscountRefund() throws Exception {
		SalesHeader sale = sale(10.0, 0.0, 0, 0.0, 100.0, 50.0);
		ReturnHeader r = returnLines(sale, ReturnType.SIMPLE_RETURN, 0);
		assertEquals(90.0, r.getTotalReturnAmount().doubleValue(), 1e-6);
		assertEquals(10.0, r.getDiscountPercentage().doubleValue());
	}

	@Test
	@DisplayName("Amount discount: the refund is the goods' part of what was paid (3.12.0: the fiscal stamp apart)")
	void amountDiscountRefund() throws Exception {
		SalesHeader sale = sale(null, 15.0, 0, 0.0, 100.0, 50.0);
		ReturnHeader r = returnLines(sale, ReturnType.SIMPLE_RETURN, 0);
		assertEquals(90.0, r.getTotalReturnAmount().doubleValue(), 1e-9); // 135 of 150
		assertNull(r.getDiscountPercentage());
	}

	/** The ticket of a promotion on the ticket: its stamp and what was paid, set as the till sent them. */
	private SalesHeader promotionTicket(Double percent, double discount, double paid, double stamp, double... goods) {
		SalesHeader sale = sale(null, discount, 0, 0.0, goods);
		sale.setDiscountPercentage(percent);
		sale.setDiscountSource("PROMOTION");
		sale.setTotalAmount(paid);
		List<SalesLine> lines = linesBySale.get(sale);
		lines.get(lines.size() - 1).setLineTotalIncludingVat(stamp);
		return sale;
	}

	private double refund(SalesHeader sale, int... indexes) throws Exception {
		return returnLines(sale, ReturnType.RETURN_VOUCHER, indexes).getTotalReturnAmount();
	}

	@Test
	@DisplayName("3.12.0: goods 200, stamp 1, \"30 off\", paid 171: 170 given back, never a part of the stamp; in parts, the same 170")
	void fiscalStampNeverGivenBack() throws Exception {
		assertEquals(170.0, refund(promotionTicket(null, 30.0, 171.0, 1.0, 120.0, 80.0), 0, 1), 1e-9);
		SalesHeader inParts = promotionTicket(null, 30.0, 171.0, 1.0, 120.0, 80.0);
		assertEquals(102.0, refund(inParts, 0), 1e-9);
		assertEquals(68.0, refund(inParts, 1), 1e-9);
		assertEquals(170.0, refund(promotionTicket(null, 30.0, 170.0, 0.0, 120.0, 80.0), 0, 1), 1e-9, "no stamp");
		assertEquals(0.0, refund(promotionTicket(null, 200.0, 1.0, 1.0, 120.0, 80.0), 0, 1), 1e-9, "the stamp only was paid");
	}

	@Test
	@DisplayName("3.12.0: a ticket promotion in %: 10 % of the goods, 180 given back; sold before 3.12.0, 10 % of the goods and the"
			+ " stamp (180.900 paid): 179.900, what the goods paid, and the return's percentage says so")
	void percentageTicketPromotion() throws Exception {
		SalesHeader now = promotionTicket(10.0, 20.0, 181.0, 1.0, 120.0, 80.0);
		assertEquals(108.0, refund(now, 0), 1e-9);
		ReturnHeader rest = returnLines(now, ReturnType.RETURN_VOUCHER, 1);
		assertEquals(72.0, rest.getTotalReturnAmount(), 1e-9);
		assertEquals(10.0, rest.getDiscountPercentage());

		SalesHeader before = promotionTicket(10.0, 20.1, 180.9, 1.0, 120.0, 80.0);
		ReturnHeader first = returnLines(before, ReturnType.RETURN_VOUCHER, 0);
		assertEquals(107.94, first.getTotalReturnAmount(), 1e-9);
		assertEquals(10.05, first.getDiscountPercentage(), 1e-9);
		assertEquals(71.96, refund(before, 1), 1e-9);

		// 33.33 % of 99.999, to the millime: the exact percentage, no share of what was paid
		SalesHeader rounded = promotionTicket(33.33, 33.33, 67.669, 1.0, 99.999);
		assertEquals(99.999 * (1 - 0.3333), refund(rounded, 0), 1e-9);
	}

	@Test
	@DisplayName("3.12.0: the ticket's details give the return screen the same factor, all its lines counted, a part given back or not;"
			+ " a ticket of another store follows the same rule")
	@SuppressWarnings("unchecked")
	void refundFactorOfTheReturnScreen() throws Exception {
		SalesHeader sale = promotionTicket(null, 30.0, 171.0, 1.0, 120.0, 80.0);
		for (int returned = 0; returned < 2; returned++) { // nothing yet, then the first line
			Map<String, Object> body = (Map<String, Object>) ticketDetailsApi().getTicketDetails(sale.getSalesNumber()).getBody();
			assertEquals(0.85, (Double) ((Map<String, Object>) body.get("ticket")).get("refundFactor"), 1e-12);
			if (returned == 0) {
				refund(sale, 0);
			}
		}
		com.digithink.zsretail.core.link.dto.ForeignTicketDTO foreign = new com.digithink.zsretail.core.link.dto.ForeignTicketDTO();
		for (double ttc : new double[] { 120.0, 80.0, 1.0 }) {
			com.digithink.zsretail.core.link.dto.ForeignTicketDTO.Line line = new com.digithink.zsretail.core.link.dto.ForeignTicketDTO.Line();
			line.setItemCode(ttc == 1.0 ? "TAX_STAMP" : "ART");
			line.setLineTotalIncludingVat(ttc);
			foreign.getLines().add(line);
		}
		foreign.setTotalAmount(171.0);
		foreign.setDiscountAmount(30.0);
		assertEquals(0.85, ForeignReturnService.headerFactor(foreign), 1e-12);
		foreign.setTotalAmount(180.9);
		foreign.setDiscountPercentage(10.0);
		assertEquals(0.8995, ForeignReturnService.headerFactor(foreign), 1e-12);
	}

	@Test
	@DisplayName("Return voucher: the voucher amount equals the refund")
	void voucherAmountEqualsRefund() throws Exception {
		SalesHeader sale = sale(10.0, 0.0, 0, 0.0, 100.0, 50.0);
		ReturnHeader r = returnLines(sale, ReturnType.RETURN_VOUCHER, 0);
		assertEquals(1, savedVouchers.size());
		assertEquals(r.getTotalReturnAmount().doubleValue(), savedVouchers.get(0).getVoucherAmount().doubleValue(), EPS);
	}

	@Test
	@DisplayName("Points already spent: removing earned points never makes the balance negative (unchanged)")
	void balanceNeverNegative() throws Exception {
		LoyaltyMember m = member(0);
		SalesHeader sale = sale(null, 0.0, 0, 0.0, 50.0);
		earned(sale, m, flatProgram(), 50);
		returnLines(sale, ReturnType.SIMPLE_RETURN, 0);
		assertEquals(0, m.getLoyaltyPoints().intValue());
	}

	// ─── Tickets partly paid with points ─────────────────────────────

	@Test
	@DisplayName("Full return of a ticket paid partly with points: refund the money paid, give the points back")
	void pointsTicketFullReturn() throws Exception {
		LoyaltyMember m = member(20); // 600 before the sale, -600 converted, +20 earned
		SalesHeader sale = sale(null, 0.0, 600, 30.0, 50.0);
		earned(sale, m, flatProgram(), 20);
		redeemed(sale, m, 600);
		ReturnHeader r = returnLines(sale, ReturnType.SIMPLE_RETURN, 0);
		assertEquals(20.0, r.getTotalReturnAmount().doubleValue(), 1e-9); // money paid for the goods
		assertEquals(60.0, r.getDiscountPercentage().doubleValue(), 1e-9); // 50 x (1 - 60%) = 20, as NAV computes it
		assertEquals(600, m.getLoyaltyPoints().intValue()); // back to the balance before the sale
		assertEquals(600, sumOf(sale, m, LoyaltyTransactionType.ADJUSTED));
		assertEquals(20, sumOf(sale, m, LoyaltyTransactionType.REVERSED));
		LoyaltyTransaction back = transactionsOf(m, sale, LoyaltyTransactionType.ADJUSTED).get(0);
		assertSame(r, back.getReturnHeader());
		assertTrue(back.getBalanceAfter() > back.getBalanceBefore(), "shown as + in the history");
	}

	@Test
	@DisplayName("Points and a 10% cart discount: 100 DT goods, 30 DT in points, the full return refunds 60 DT, not 90")
	void pointsTicketWithPercentDiscount() throws Exception {
		LoyaltyMember m = member(60);
		SalesHeader sale = sale(10.0, 0.0, 600, 30.0, 100.0);
		earned(sale, m, flatProgram(), 60);
		redeemed(sale, m, 600);
		ReturnHeader r = returnLines(sale, ReturnType.RETURN_VOUCHER, 0);
		assertEquals(60.0, r.getTotalReturnAmount().doubleValue(), 1e-9);
		assertEquals(60.0, savedVouchers.get(0).getVoucherAmount().doubleValue(), 1e-9);
		assertEquals(600, m.getLoyaltyPoints().intValue());
	}

	@Test
	@DisplayName("Partial returns of a points ticket: money and points go back in proportion, the last return completes")
	void pointsTicketPartialReturns() throws Exception {
		LoyaltyMember m = member(20);
		SalesHeader sale = sale(null, 0.0, 600, 30.0, 30.0, 20.0);
		earned(sale, m, flatProgram(), 20);
		redeemed(sale, m, 600);

		ReturnHeader first = returnLines(sale, ReturnType.SIMPLE_RETURN, 0); // 30 of 50 DT of goods
		assertEquals(12.0, first.getTotalReturnAmount().doubleValue(), 1e-9); // 30 x 20/50
		assertEquals(360, sumOf(sale, m, LoyaltyTransactionType.ADJUSTED)); // 60% of 600
		assertEquals(12, sumOf(sale, m, LoyaltyTransactionType.REVERSED)); // keeps floor(8.1) = 8

		ReturnHeader second = returnLines(sale, ReturnType.SIMPLE_RETURN, 1); // the remaining 20 DT
		assertEquals(8.0, second.getTotalReturnAmount().doubleValue(), 1e-9);
		assertEquals(600, sumOf(sale, m, LoyaltyTransactionType.ADJUSTED));
		assertEquals(20, sumOf(sale, m, LoyaltyTransactionType.REVERSED));
		assertEquals(600, m.getLoyaltyPoints().intValue());
	}

	@Test
	@DisplayName("I-57: the points removed are rounded down as the points earned (24.657 DT returned removes 24, not 25)")
	void removedPointsRoundedDown() throws Exception {
		LoyaltyMember m = member(48);
		SalesHeader sale = sale(null, 0.0, 0, 0.0, 24.657, 23.681);
		earned(sale, m, flatProgram(), 48);

		returnLines(sale, ReturnType.SIMPLE_RETURN, 0);
		assertEquals(24, sumOf(sale, m, LoyaltyTransactionType.REVERSED)); // was 25 (48 - floor(23.681 + stamp))
		assertEquals(24, m.getLoyaltyPoints().intValue());

		returnLines(sale, ReturnType.SIMPLE_RETURN, 1);
		assertEquals(48, sumOf(sale, m, LoyaltyTransactionType.REVERSED)); // the last return removes the rest
		assertEquals(0, m.getLoyaltyPoints().intValue());
	}

	@Test
	@DisplayName("Tiered program: returning 200 of 650 DT recalculates the points on the 450 DT kept")
	void tieredPartialReturns() throws Exception {
		LoyaltyMember m = member(1300);
		SalesHeader sale = sale(null, 0.0, 0, 0.0, 200.0, 450.0);
		earned(sale, m, tieredProgram(), 1300);

		returnLines(sale, ReturnType.SIMPLE_RETURN, 0);
		assertEquals(625, sumOf(sale, m, LoyaltyTransactionType.REVERSED)); // 1300 - 450 x 1.5
		assertEquals(675, m.getLoyaltyPoints().intValue());

		returnLines(sale, ReturnType.SIMPLE_RETURN, 1);
		assertEquals(1300, sumOf(sale, m, LoyaltyTransactionType.REVERSED)); // never more than earned
		assertEquals(0, m.getLoyaltyPoints().intValue());
	}

	// ─── 2.2.2: returns with decimal quantities ──────────────────────

	/** A line of the ticket sold with a decimal quantity, amounts as the server stores them (TTC rounded, HT from it). */
	private SalesLine decimalLine(SalesHeader sale, int index, String quantity, double unitHt, double lineTtc) {
		SalesLine line = linesBySale.get(sale).get(index);
		line.setQuantity(new BigDecimal(quantity));
		line.setUnitPrice(unitHt);
		line.setUnitPriceIncludingVat(unitHt * 1.19);
		line.setLineTotal(lineTtc / 1.19);
		line.setLineTotalIncludingVat(lineTtc);
		line.setVatPercent(19);
		return line;
	}

	private ReturnLine storedLine(ReturnHeader header) {
		return savedReturnLines.stream().filter(l -> l.getReturnHeader() == header).findFirst().get();
	}

	@Test
	@DisplayName("2.2.2: sold 0.5, returned 0.2 then 0.3 (amounts to 3 decimals, the last takes what is left), a third 0.1 refused; stock, vouchers and points")
	void decimalSoldLineReturnedInParts() throws Exception {
		settings.put(QuantityPolicy.SETTING, "true");
		LoyaltyMember m = member(7);
		SalesHeader sale = sale(null, 0.0, 0, 0.0, 7.979);
		SalesLine bulk = decimalLine(sale, 0, "0.5", 13.41, 7.979); // 0.5 x 15.9579 TTC = 7.97895, rounded 7.979
		earned(sale, m, flatProgram(), 7);

		ReturnHeader first = returnQuantity(sale, 0, "0.2", ReturnType.RETURN_VOUCHER);
		ReturnLine firstLine = storedLine(first);
		assertEquals(new BigDecimal("0.2"), firstLine.getQuantity());
		assertEquals(3.192, firstLine.getLineTotalIncludingVat(), 0.0); // 7.979 / 0.5 x 0.2 = 3.1916
		assertEquals(2.682, firstLine.getLineTotal(), 0.0); // 6.70504... / 0.5 x 0.2 = 2.68201...
		assertEquals(3.192, savedVouchers.get(0).getVoucherAmount(), 0.0);
		assertEquals(3, sumOf(sale, m, LoyaltyTransactionType.REVERSED)); // keeps floor(4.787) = 4 of 7

		ReturnHeader second = returnQuantity(sale, 0, "0.3", ReturnType.RETURN_VOUCHER);
		ReturnLine secondLine = storedLine(second);
		assertEquals(new BigDecimal("0.3"), secondLine.getQuantity());
		assertEquals(4.787, secondLine.getLineTotalIncludingVat(), 0.0); // 7.979 - 3.192
		assertEquals(4.023, secondLine.getLineTotal(), 0.0); // 6.70504... - 2.682, rounded
		assertEquals(4.787, savedVouchers.get(1).getVoucherAmount(), 0.0);
		assertEquals(bulk.getLineTotalIncludingVat(), savedVouchers.get(0).getVoucherAmount()
				+ savedVouchers.get(1).getVoucherAmount(), 1e-12, "the vouchers add up to the line paid");
		assertEquals(7, sumOf(sale, m, LoyaltyTransactionType.REVERSED));
		assertEquals(0, m.getLoyaltyPoints().intValue());

		IllegalArgumentException third = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
				() -> returnQuantity(sale, 0, "0.1", ReturnType.RETURN_VOUCHER));
		assertEquals("Return quantity (0.1) cannot exceed remaining returnable quantity (0)", third.getMessage());
		assertEquals(2, savedReturns.size(), "nothing written");
		assertEquals(Arrays.asList(new BigDecimal("0.2"), new BigDecimal("0.3")), stockBack);
		assertEquals(0, new BigDecimal("0.5").compareTo(stockBack.get(0).add(stockBack.get(1))), "the 0.5 sold is back");
	}

	@Test
	@DisplayName("2.2.2: sold 2, return 1.5: refused with the setting off (nothing written, never rounded to 2), accepted with it on; the 0.5 left closes the line")
	void wholeLineReturnedWithDecimals() throws Exception {
		SalesHeader sale = sale(null, 0.0, 0, 0.0, 40.0);
		SalesLine line = linesBySale.get(sale).get(0);
		line.setQuantity(new BigDecimal("2.000"));
		line.setUnitPrice(16.807);
		line.setUnitPriceIncludingVat(20.0);
		line.setLineTotal(33.61);

		IllegalArgumentException off = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
				() -> returnQuantity(sale, 0, "1.5"));
		assertEquals("Quantity 1.5 of item " + line.getItem().getItemCode() + " (" + line.getItem().getName()
				+ "): decimal quantities are not allowed in this store (General Setup, Allow decimal quantities)",
				off.getMessage());
		assertTrue(savedReturns.isEmpty() && savedReturnLines.isEmpty() && stockBack.isEmpty(), "nothing written");

		settings.put(QuantityPolicy.SETTING, "true");
		ReturnHeader part = returnQuantity(sale, 0, "1.5");
		assertEquals(new BigDecimal("1.5"), storedLine(part).getQuantity());
		assertEquals(30.0, storedLine(part).getLineTotalIncludingVat(), 0.0);
		assertEquals(25.208, storedLine(part).getLineTotal(), 0.0); // 33.61 / 2 x 1.5 = 25.2075, half up
		assertEquals(30.0, part.getTotalReturnAmount(), 0.0);

		ReturnHeader rest = returnQuantity(sale, 0, "0.5");
		assertEquals(10.0, storedLine(rest).getLineTotalIncludingVat(), 0.0);
		assertEquals(8.402, storedLine(rest).getLineTotal(), 0.0); // 33.61 - 25.208
		assertEquals(Arrays.asList(new BigDecimal("1.5"), new BigDecimal("0.5")), stockBack);
	}

	@Test
	@DisplayName("2.2.2: sold 1.5, return 1 (a whole quantity of a decimal line): rounded to 3 decimals; the 0.5 left takes what is left")
	void decimalLineReturnedWhole() throws Exception {
		settings.put(QuantityPolicy.SETTING, "true");
		SalesHeader sale = sale(null, 0.0, 0, 0.0, 23.869);
		decimalLine(sale, 0, "1.5", 13.372, 23.869);
		ReturnHeader one = returnQuantity(sale, 0, "1");
		assertEquals(15.913, storedLine(one).getLineTotalIncludingVat(), 0.0); // 23.869 / 1.5 = 15.91266...
		ReturnHeader rest = returnQuantity(sale, 0, "0.5");
		assertEquals(7.956, storedLine(rest).getLineTotalIncludingVat(), 0.0); // 23.869 - 15.913
	}

	@Test
	@DisplayName("2.2.2: setting off, a line sold with decimals is not returnable (named, nothing written); the whole line of the same ticket returns as in 2.2.1")
	void decimalSoldLineSettingOff() throws Exception {
		SalesHeader sale = sale(null, 0.0, 0, 0.0, 10.0, 50.0);
		SalesLine bulk = decimalLine(sale, 0, "0.2", 42.017, 10.0);
		bulk.getItem().setItemCode("VH52-1L");
		bulk.getItem().setName("V H 52 1L");

		IllegalArgumentException refused = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
				() -> returnQuantity(sale, 0, "0.2"));
		assertEquals("Item VH52-1L (V H 52 1L): the quantity 0.2 has decimals, and decimal quantities are not allowed in"
				+ " this store (General Setup, Allow decimal quantities).", refused.getMessage());
		assertTrue(savedReturns.isEmpty() && savedReturnLines.isEmpty(), "nothing written");

		ReturnHeader r = returnLines(sale, ReturnType.SIMPLE_RETURN, 1);
		assertEquals(50.0, r.getTotalReturnAmount().doubleValue(), 1e-6);
		assertEquals(BigDecimal.ONE, savedReturnLines.get(0).getQuantity());
	}

	@Test
	@DisplayName("2.2.2: more than 3 decimals refused even with the setting on; 1.0 asked is 1, stored and read as 1")
	void decimalsBeyondThreeRefused() throws Exception {
		settings.put(QuantityPolicy.SETTING, "true");
		SalesHeader sale = sale(null, 0.0, 0, 0.0, 50.0);
		IllegalArgumentException refused = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
				() -> returnQuantity(sale, 0, "0.1234"));
		assertTrue(refused.getMessage().endsWith(": at most 3 decimals"), refused.getMessage());
		assertTrue(savedReturns.isEmpty());

		ReturnHeader r = returnQuantity(sale, 0, "1.0");
		assertEquals(50.0, r.getTotalReturnAmount(), 0.0);
		assertEquals("1", storedLine(r).getQuantity().toPlainString());
	}

	@Test
	@DisplayName("2.2.2: ticket details: a decimal line after a return of 0.2 (remaining 0.3, amount left); a whole line keeps its 2.2.1 values")
	@SuppressWarnings("unchecked")
	void ticketDetails() throws Exception {
		settings.put(QuantityPolicy.SETTING, "true");
		SalesHeader sale = sale(null, 0.0, 0, 0.0, 7.979, 60.0);
		decimalLine(sale, 0, "0.5", 13.41, 7.979);
		SalesLine whole = linesBySale.get(sale).get(1);
		whole.setQuantity(new BigDecimal("3.000"));
		returnQuantity(sale, 0, "0.2");
		returnQuantity(sale, 1, "1");

		com.digithink.zsretail.store.controller.ReturnHeaderAPI api = ticketDetailsApi();
		com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper()
				.findAndRegisterModules();

		Map<String, Object> body = (Map<String, Object>) api.getTicketDetails(sale.getSalesNumber()).getBody();
		List<Map<String, Object>> lines = (List<Map<String, Object>>) body.get("salesLines");
		com.fasterxml.jackson.databind.JsonNode bulk = json.valueToTree(lines.get(0));
		assertEquals("0.5", bulk.get("quantity").asText());
		assertEquals("0.2", bulk.get("returnedQuantity").asText());
		assertEquals("0.3", bulk.get("remainingQuantity").asText());
		assertEquals(4.787, bulk.get("remainingLineTotalIncludingVat").asDouble(), 1e-12);
		assertTrue(bulk.get("decimalReturned").asBoolean());
		assertNull(bulk.get("returnable"), "returnable: no flag, as every returnable line");

		com.fasterxml.jackson.databind.JsonNode wholeLine = json.valueToTree(lines.get(1));
		assertEquals("3", wholeLine.get("quantity").toString(), "JSON 3, never 3.000");
		assertEquals("1", wholeLine.get("returnedQuantity").toString());
		assertEquals("2", wholeLine.get("remainingQuantity").toString());
		assertEquals(40.0, wholeLine.get("remainingLineTotalIncludingVat").asDouble(), 1e-12);
		assertTrue(!wholeLine.get("decimalReturned").asBoolean());

		// setting off: the decimal line is listed, not returnable, with the reason; the whole line unchanged
		settings.put(QuantityPolicy.SETTING, "false");
		body = (Map<String, Object>) api.getTicketDetails(sale.getSalesNumber()).getBody();
		lines = (List<Map<String, Object>>) body.get("salesLines");
		assertEquals(Boolean.FALSE, lines.get(0).get("returnable"));
		assertEquals("0.2", json.valueToTree(lines.get(0)).get("returnedQuantity").asText());
		assertTrue(String.valueOf(lines.get(0).get("notReturnableReason")).contains("not allowed in this store"));
		assertEquals("2", json.valueToTree(lines.get(1)).get("remainingQuantity").toString());
	}

	/** The ticket details endpoint over the stubs of this test (the service's repositories). */
	private com.digithink.zsretail.store.controller.ReturnHeaderAPI ticketDetailsApi() throws Exception {
		com.digithink.zsretail.store.controller.ReturnHeaderAPI api = new com.digithink.zsretail.store.controller.ReturnHeaderAPI();
		for (String name : new String[] { "salesHeaderRepository", "salesLineRepository", "returnLineRepository",
				"returnHeaderRepository", "quantityPolicy" }) {
			Field from = ReturnHeaderService.class.getDeclaredField(name);
			from.setAccessible(true);
			inject(api, com.digithink.zsretail.store.controller.ReturnHeaderAPI.class, name, from.get(returns));
		}
		inject(api, com.digithink.zsretail.core.controller._BaseController.class, "service", returns);
		return api;
	}

	@Test
	@DisplayName("3.1.0: ticket details refuse a pending or cancelled ticket, as the return itself does; a completed one loads")
	void ticketDetailsOnlyForCompletedTickets() throws Exception {
		com.digithink.zsretail.store.controller.ReturnHeaderAPI api = ticketDetailsApi();
		SalesHeader sale = sale(null, 0.0, 0, 0.0, 60.0);
		for (TransactionStatus status : new TransactionStatus[] { TransactionStatus.PENDING, TransactionStatus.CANCELLED }) {
			sale.setStatus(status);
			org.springframework.http.ResponseEntity<?> refused = api.getTicketDetails(sale.getSalesNumber());
			assertEquals(400, refused.getStatusCodeValue(), status.name());
			assertEquals("Only completed tickets can be returned", refused.getBody(), status.name());
		}
		sale.setStatus(TransactionStatus.COMPLETED);
		assertEquals(200, api.getTicketDetails(sale.getSalesNumber()).getStatusCodeValue());
	}
	// ─── 2.2.2: a whole return gives the values of 2.2.1 ─────────────

	/** Sold 3 at 20.000 TTC (16.807 HT, 19%), returned 1 then 2: stored line, copy JSON and hash, NAV payload of 2.2.1. */
	@Test
	@DisplayName("2.2.2: a whole return (sold 3, return 1 then 2) stores, copies and exports to NAV exactly as 2.2.1")
	void wholeReturnAsIn221() throws Exception {
		SalesHeader sale = sale(null, 0.0, 0, 0.0, 60.0);
		SalesLine line = linesBySale.get(sale).get(0);
		line.setQuantity(new BigDecimal("3.000"));
		line.setUnitPrice(16.807);
		line.setUnitPriceIncludingVat(20.0);
		line.setLineTotal(50.42);
		line.setLineTotalIncludingVat(60.0);
		line.setVatPercent(19);
		line.setVatAmount(9.58);
		line.setDiscountPercentage(5.0);
		line.getItem().setItemCode("ITM-100");
		line.getItem().setName("Soap");

		ReturnHeader first = returnQuantity(sale, 0, "1");
		ReturnHeader second = returnQuantity(sale, 0, "2");
		assertEquals(WHOLE_RETURN_221[0] + "\n----\n" + WHOLE_RETURN_221[1], pinned(first) + "\n----\n" + pinned(second));
	}

	/** The values of {@link #wholeReturnAsIn221} produced by the 2.2.1 code (captured on 2026-10-10), one per return. */
	private static final String[] WHOLE_RETURN_221 = {
			"stored 1 16.807 20.0 16.80666666666667 20.0 total 20.0 pct null\n"
					+ "copy {\"cashierLogin\":\"cashier\",\"cashierName\":null,\"discountPercentage\":null,\"lines\":[{\"itemCode\":\"ITM-100\",\"itemName\":\"Soap\",\"lineNo\":1,\"lineTotal\":16.80666666666667,\"lineTotalIncludingVat\":20.0,\"notes\":\"\",\"quantity\":1,\"unitPrice\":16.807,\"unitPriceIncludingVat\":20.0}],\"notes\":null,\"originalSalesNumber\":\"T-1000\",\"returnDate\":\"2026-10-10T09:30:00\",\"returnNumber\":\"RET-202610-000001\",\"returnType\":\"SIMPLE_RETURN\",\"sessionNumber\":null,\"status\":\"COMPLETED\",\"totalReturnAmount\":20.0,\"voucherAmount\":null,\"voucherExpiryDate\":null,\"voucherNumber\":null}\n"
					+ "hash 1a3393ab288903c9080544517e5f452e8c3fbfd57bd1145bef80e887ddc4f31c\n"
					+ "nav header {\"Document_Type\":\"Return Order\",\"Location_Code\":\"MAG01\",\"Posting_Date\":\"2026-10-10\",\"POS_Document_No\":\"RET-202610-000001\",\"Ticket_Amount\":20.0}\n"
					+ "nav line {\"Document_Type\":\"Return Order\",\"Document_No\":\"RO-0001\",\"Type\":\"Item\",\"No\":\"ITM-100\",\"Quantity\":1.0,\"Return_Qty_to_Receive\":1.0,\"Unit_Price\":16.807,\"Line_Discount_Percent\":5.0,\"Location_Code\":\"MAG01\"}",
			"stored 2 16.807 20.0 33.61333333333334 40.0 total 40.0 pct null\n"
					+ "copy {\"cashierLogin\":\"cashier\",\"cashierName\":null,\"discountPercentage\":null,\"lines\":[{\"itemCode\":\"ITM-100\",\"itemName\":\"Soap\",\"lineNo\":1,\"lineTotal\":33.61333333333334,\"lineTotalIncludingVat\":40.0,\"notes\":\"\",\"quantity\":2,\"unitPrice\":16.807,\"unitPriceIncludingVat\":20.0}],\"notes\":null,\"originalSalesNumber\":\"T-1000\",\"returnDate\":\"2026-10-10T09:30:00\",\"returnNumber\":\"RET-202610-000001\",\"returnType\":\"SIMPLE_RETURN\",\"sessionNumber\":null,\"status\":\"COMPLETED\",\"totalReturnAmount\":40.0,\"voucherAmount\":null,\"voucherExpiryDate\":null,\"voucherNumber\":null}\n"
					+ "hash d14a983855324d1f9f5b33906d6b4bd519d6353615f16006f5f8d16cd7213e31\n"
					+ "nav header {\"Document_Type\":\"Return Order\",\"Location_Code\":\"MAG01\",\"Posting_Date\":\"2026-10-10\",\"POS_Document_No\":\"RET-202610-000001\",\"Ticket_Amount\":40.0}\n"
					+ "nav line {\"Document_Type\":\"Return Order\",\"Document_No\":\"RO-0001\",\"Type\":\"Item\",\"No\":\"ITM-100\",\"Quantity\":2.0,\"Return_Qty_to_Receive\":2.0,\"Unit_Price\":16.807,\"Line_Discount_Percent\":5.0,\"Location_Code\":\"MAG01\"}" };

	/** Stored line, copy JSON and hash, NAV header and line JSON of one return, dates and numbers fixed. */
	private String pinned(ReturnHeader header) throws Exception {
		header.setReturnNumber("RET-202610-000001");
		header.setReturnDate(LocalDateTime.of(2026, 10, 10, 9, 30));
		List<ReturnLine> lines = savedReturnLines.stream().filter(l -> l.getReturnHeader() == header)
				.collect(Collectors.toList());
		ReturnLine stored = lines.get(0);
		StringBuilder pin = new StringBuilder();
		pin.append("stored ").append(stored.getQuantity()).append(' ').append(stored.getUnitPrice()).append(' ')
				.append(stored.getUnitPriceIncludingVat()).append(' ').append(stored.getLineTotal()).append(' ')
				.append(stored.getLineTotalIncludingVat()).append(" total ").append(header.getTotalReturnAmount())
				.append(" pct ").append(header.getDiscountPercentage()).append('\n');

		com.digithink.zsretail.core.link.dto.ReturnCopyDTO copy =
				com.digithink.zsretail.store.holink.service.SalesCopyMapper.returnCopy(header, lines);
		com.fasterxml.jackson.databind.ObjectMapper sorted = new com.fasterxml.jackson.databind.ObjectMapper()
				.registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule())
				.disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
				.configure(com.fasterxml.jackson.databind.MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true);
		java.lang.reflect.Method hash = com.digithink.zsretail.store.holink.service.SalesPushService.class
				.getDeclaredMethod("hash", Object.class);
		hash.setAccessible(true);
		pin.append("copy ").append(sorted.writeValueAsString(copy)).append('\n');
		pin.append("hash ").append(hash.invoke(null, copy)).append('\n');

		// EMTOP: ReturnExportService's own conversion, then the NAV mapper and the NAV client's JSON settings
		GeneralSetupService setup = new GeneralSetupService() {
			@Override
			public String findValueByCode(String code) {
				return "DEFAULT_LOCATION".equals(code) ? "MAG01" : "RESPONSIBILITY_CENTER".equals(code) ? "RC01" : null;
			}
		};
		ReturnLineRepository lineRepository = stub(ReturnLineRepository.class, (m, a) ->
				"findByReturnHeader".equals(m) ? lines : UNHANDLED);
		com.digithink.zsretail.store.erp.service.ReturnExportService export =
				new com.digithink.zsretail.store.erp.service.ReturnExportService(null, null, lineRepository, setup, null, null);
		java.lang.reflect.Method toHeader = export.getClass().getDeclaredMethod("toErpReturnDTO", ReturnHeader.class);
		toHeader.setAccessible(true);
		java.lang.reflect.Method toLine = export.getClass().getDeclaredMethod("toErpReturnLineDTO", ReturnLine.class);
		toLine.setAccessible(true);
		com.digithink.zsretail.connector.emtop.mapper.DynamicsNavMapper nav =
				new com.digithink.zsretail.connector.emtop.mapper.DynamicsNavMapper();
		com.fasterxml.jackson.databind.ObjectMapper navJson = new com.fasterxml.jackson.databind.ObjectMapper()
				.registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule())
				.setSerializationInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
				.configure(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false);
		pin.append("nav header ").append(navJson.writeValueAsString(nav.toReturnHeaderDTO(
				(com.digithink.zsretail.erp.api.dto.ErpReturnDTO) toHeader.invoke(export, header)))).append('\n');
		pin.append("nav line ").append(navJson.writeValueAsString(nav.toReturnLineDTO(
				(com.digithink.zsretail.erp.api.dto.ErpReturnLineDTO) toLine.invoke(export, stored), "RO-0001")));
		return pin.toString();
	}

	@Test
	@DisplayName("RFID hook: sold 3, 1 returned before the hook, then 1 (part, with the tags read), then the last 1 (the whole remaining)")
	void hookOnReturn() throws Exception {
		SalesHeader sale = sale(null, 0.0, 0, 0.0, 60.0);
		SalesLine line = linesBySale.get(sale).get(0);
		line.setQuantity(new BigDecimal("3"));
		returnQuantity(sale, 0, "1");

		RecordingSaleTagHooks hook = new RecordingSaleTagHooks();
		inject(returns, ReturnHeaderService.class, "saleTagHooks", hook.provider());
		ProcessReturnRequestDTO.ReturnLineDTO dto = new ProcessReturnRequestDTO.ReturnLineDTO();
		dto.setSalesLineId(line.getId());
		dto.setQuantity(BigDecimal.ONE);
		ProcessReturnRequestDTO request = new ProcessReturnRequestDTO();
		request.setTicketNumber(sale.getSalesNumber());
		request.setReturnType(ReturnType.SIMPLE_RETURN);
		request.setReturnLines(new ArrayList<>(Arrays.asList(dto)));
		request.setReturnedEpcs(Arrays.asList("E1"));
		ReturnHeader part = returns.processReturn(request, cashier);
		assertEquals("returned " + part.getReturnNumber() + " [1 part] [E1]", hook.calls.get(0));
		assertTrue(hook.lastReturned.get(0).getLine().getReturnHeader() == part, "the saved return line");

		ReturnHeader rest = returnQuantity(sale, 0, "1");
		assertEquals("returned " + rest.getReturnNumber() + " [1 whole] []", hook.calls.get(1),
				"the last piece left: the whole remaining, no tag read");
		assertEquals(2, hook.calls.size());
	}

	/** One return of the given quantities ("1", "0.2"), one per article line index starting at {@code index}. */
	private ReturnHeader returnQuantity(SalesHeader sale, int index, String quantity) throws Exception {
		return returnQuantity(sale, index, quantity, ReturnType.SIMPLE_RETURN);
	}

	private ReturnHeader returnQuantity(SalesHeader sale, int index, String quantity, ReturnType type) throws Exception {
		ProcessReturnRequestDTO.ReturnLineDTO dto = new ProcessReturnRequestDTO.ReturnLineDTO();
		dto.setSalesLineId(linesBySale.get(sale).get(index).getId());
		dto.setQuantity(new BigDecimal(quantity));
		ProcessReturnRequestDTO request = new ProcessReturnRequestDTO();
		request.setTicketNumber(sale.getSalesNumber());
		request.setReturnType(type);
		request.setReturnLines(new ArrayList<>(Arrays.asList(dto)));
		return returns.processReturn(request, cashier);
	}

	// ─── 3.6.0, conventions limits L1: option B through processReturn ──

	/** The real ConventionUsage over stubs that record the header saves (any other call fails the test). */
	private List<SalesHeader> withConventionUsage() throws Exception {
		List<SalesHeader> saved = new ArrayList<>();
		inject(returns, ReturnHeaderService.class, "conventionUsage", new ConventionUsage(
				stub(SalesHeaderRepository.class, (m, a) -> {
					if (!"save".equals(m)) return UNHANDLED;
					saved.add((SalesHeader) a[0]);
					return a[0];
				}), stub(SalesLineRepository.class, (m, a) -> UNHANDLED),
				stub(ReturnHeaderRepository.class, (m, a) -> UNHANDLED), stub(ReturnLineRepository.class, (m, a) -> UNHANDLED)));
		return saved;
	}

	@Test
	@DisplayName("Limits L1, option B: the return that closes the ticket's last counted line gives the use back (one save);"
			+ " a partial return before it gives nothing")
	void conventionUseGivenBack() throws Exception {
		List<SalesHeader> saved = withConventionUsage();
		SalesHeader sale = sale(null, 0.0, 0, 0.0, 30.0, 10.0);
		sale.setConventionCardId(2L);
		sale.setConventionUse(true);
		SalesLine counted = linesBySale.get(sale).get(0);
		counted.setQuantity(new BigDecimal("2"));
		counted.setConventionAmount(30.0); // the second article is public: not counted, never returned here

		returnQuantity(sale, 0, "1");
		assertEquals(Boolean.TRUE, sale.getConventionUse(), "a partial return: the use stays");
		assertTrue(saved.isEmpty());
		returnQuantity(sale, 0, "1");
		assertEquals(Boolean.FALSE, sale.getConventionUse(), "the last piece: the use given back");
		assertEquals(1, saved.size());
		assertSame(sale, saved.get(0));
	}

	@Test
	@DisplayName("Limits L1, option B: a ticket without a convention benefit (no card, or a card and public lines) makes no"
			+ " call to ConventionUsage, its return unchanged")
	void noConventionNoCall() throws Exception {
		withConventionUsage(); // any call would fail
		SalesHeader sale = sale(null, 0.0, 0, 0.0, 20.0);
		ReturnHeader done = returnLines(sale, ReturnType.SIMPLE_RETURN, 0);
		assertEquals(20.0, done.getTotalReturnAmount(), EPS);
		assertNull(sale.getConventionUse());
		SalesHeader withCard = sale(null, 0.0, 0, 0.0, 20.0);
		withCard.setConventionCardId(2L); // the card, no benefit: convention_use null
		returnLines(withCard, ReturnType.SIMPLE_RETURN, 0);
		assertNull(withCard.getConventionUse());
	}

	// ─── Fixtures ────────────────────────────────────────────────────

	/**
	 * A completed ticket with one line per amount (TTC, quantity 1) plus the 0.100 DT stamp line.
	 * Total = goods after the header discount + stamp - points deduction, as the till sends it.
	 */
	@Test
	@DisplayName("3.11.0: a ticket paid with points only, given back: the points go back, 0 to refund, no voucher of 0")
	void ticketPaidWithPointsOnly() throws Exception {
		LoyaltyMember m = member(0);
		SalesHeader sale = sale(null, 0, 600, 30.0, 10.0, 20.0);
		sale.setLoyaltyMember(m);
		redeemed(sale, m, 600);

		ReturnHeader part = returnLines(sale, ReturnType.RETURN_VOUCHER, 0);
		assertEquals(0.0, part.getTotalReturnAmount(), 0.0005);
		assertNull(part.getReturnVoucher());
		assertEquals(200, m.getLoyaltyPoints().intValue(), "a third of the goods, a third of the points");

		ReturnHeader rest = returnLines(sale, ReturnType.SIMPLE_RETURN, 1);
		assertEquals(0.0, rest.getTotalReturnAmount(), 0.0005);
		assertEquals(600, m.getLoyaltyPoints().intValue());
		assertTrue(savedVouchers.isEmpty());
	}

	private SalesHeader sale(Double discountPct, double discountAmount, int pointsRedeemed, double deduction,
			double... goods) {
		SalesHeader s = new SalesHeader();
		s.setId(nextId++);
		s.setSalesNumber("T-" + s.getId());
		s.setStatus(TransactionStatus.COMPLETED);
		s.setSalesDate(LocalDateTime.now());
		double gross = Arrays.stream(goods).sum();
		double afterHeader = discountPct != null ? gross * (1 - discountPct / 100.0) : gross - discountAmount;
		s.setDiscountPercentage(discountPct);
		s.setDiscountAmount(discountAmount);
		s.setTotalAmount(afterHeader + STAMP - deduction);
		if (pointsRedeemed > 0) {
			s.setLoyaltyPointsRedeemed(pointsRedeemed);
			s.setLoyaltyDeductionAmount(deduction);
		}
		List<SalesLine> lines = new ArrayList<>();
		for (double amount : goods) {
			Item item = new Item();
			item.setId(nextId++);
			item.setItemCode("ART-" + item.getId());
			item.setName("Article " + item.getId());
			lines.add(line(s, item, amount));
		}
		lines.add(line(s, stampItem, STAMP));
		salesByNumber.put(s.getSalesNumber(), s);
		linesBySale.put(s, lines);
		return s;
	}

	private SalesLine line(SalesHeader s, Item item, double ttc) {
		SalesLine l = new SalesLine();
		l.setId(nextId++);
		l.setSalesHeader(s);
		l.setItem(item);
		l.setQuantity(BigDecimal.ONE);
		l.setUnitPrice(ttc);
		l.setLineTotal(ttc);
		l.setVatPercent(0);
		l.setVatAmount(0.0);
		l.setUnitPriceIncludingVat(ttc);
		l.setLineTotalIncludingVat(ttc);
		return l;
	}

	/** Returns the article lines at the given indexes (stamp line excluded), whole quantity. */
	private ReturnHeader returnLines(SalesHeader sale, ReturnType type, int... indexes) throws Exception {
		List<SalesLine> lines = linesBySale.get(sale);
		List<ProcessReturnRequestDTO.ReturnLineDTO> dtos = new ArrayList<>();
		for (int i : indexes) {
			ProcessReturnRequestDTO.ReturnLineDTO dto = new ProcessReturnRequestDTO.ReturnLineDTO();
			dto.setSalesLineId(lines.get(i).getId());
			dto.setQuantity(java.math.BigDecimal.ONE);
			dtos.add(dto);
		}
		ProcessReturnRequestDTO request = new ProcessReturnRequestDTO();
		request.setTicketNumber(sale.getSalesNumber());
		request.setReturnType(type);
		request.setReturnLines(dtos);
		return returns.processReturn(request, cashier);
	}

	private LoyaltyMember member(int points) {
		LoyaltyMember m = new LoyaltyMember();
		m.setId(nextId++);
		m.setCardNumber("LYL-" + m.getId());
		m.setLoyaltyPoints(points);
		m.setTotalPointsEarned(0);
		m.setTotalPointsRedeemed(0);
		m.setActive(true);
		members.put(m.getId(), m);
		return m;
	}

	private void earned(SalesHeader sale, LoyaltyMember m, LoyaltyProgram program, int points) {
		sale.setLoyaltyMember(m);
		sale.setLoyaltyPointsEarned(points);
		loyaltyTransactions.add(tx(sale, m, program, LoyaltyTransactionType.EARNED, points));
		m.setTotalPointsEarned(m.getTotalPointsEarned() + points);
	}

	private void redeemed(SalesHeader sale, LoyaltyMember m, int points) {
		loyaltyTransactions.add(tx(sale, m, null, LoyaltyTransactionType.REDEEMED, points));
		m.setTotalPointsRedeemed(m.getTotalPointsRedeemed() + points);
	}

	private LoyaltyTransaction tx(SalesHeader sale, LoyaltyMember m, LoyaltyProgram program,
			LoyaltyTransactionType type, int points) {
		LoyaltyTransaction t = new LoyaltyTransaction();
		t.setId(nextId++);
		t.setLoyaltyMember(m);
		t.setLoyaltyProgram(program);
		t.setSalesHeader(sale);
		t.setType(type);
		t.setPoints(points);
		return t;
	}

	private List<LoyaltyTransaction> transactionsOf(LoyaltyMember m, SalesHeader sale, LoyaltyTransactionType type) {
		return loyaltyTransactions.stream()
				.filter(t -> t.getLoyaltyMember() == m && t.getSalesHeader() == sale && t.getType() == type)
				.collect(Collectors.toList());
	}

	private int sumOf(SalesHeader sale, LoyaltyMember m, LoyaltyTransactionType type) {
		return transactionsOf(m, sale, type).stream().mapToInt(LoyaltyTransaction::getPoints).sum();
	}

	/** 1 point per DT, no tiers. */
	private LoyaltyProgram flatProgram() {
		LoyaltyProgram p = new LoyaltyProgram();
		p.setId(nextId++);
		p.setPointsPerDinar(1.0);
		p.setPointValueMillimes(50);
		p.setEarningTiers(new ArrayList<>());
		return p;
	}

	/** The client's tiers: 1 pt/DT, above 200 DT 1.5, above 500 DT 2. */
	private LoyaltyProgram tieredProgram() {
		LoyaltyProgram p = flatProgram();
		p.setEarningTiers(new ArrayList<>(Arrays.asList(
				new LoyaltyEarningTier(200.0, 1.5), new LoyaltyEarningTier(500.0, 2.0))));
		return p;
	}

	// ─── Stub plumbing ───────────────────────────────────────────────

	private interface Handler {
		Object handle(String method, Object[] args);
	}

	private static final Object UNHANDLED = new Object();

	@SuppressWarnings("unchecked")
	private static <T> T stub(Class<T> type, Handler handler) {
		return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (proxy, method, args) -> {
			switch (method.getName()) {
				case "hashCode": return System.identityHashCode(proxy);
				case "equals": return proxy == args[0];
				case "toString": return type.getSimpleName() + "Stub";
				default: break;
			}
			Object result = handler.handle(method.getName(), args == null ? new Object[0] : args);
			if (result == UNHANDLED) {
				throw new UnsupportedOperationException("Unexpected call: " + type.getSimpleName() + "." + method.getName());
			}
			return result;
		});
	}

	private static void inject(Object target, Class<?> declaringClass, String fieldName, Object value) throws Exception {
		Field field = declaringClass.getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(target, value);
	}
}
