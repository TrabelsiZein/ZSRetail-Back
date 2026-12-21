package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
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

import com.digithink.zsretail.core.dto.PricingResult;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.LoyaltyEarningTier;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.LoyaltyTransaction;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.CustomerRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.LoyaltyMemberRepository;
import com.digithink.zsretail.core.repository.LoyaltyProgramRepository;
import com.digithink.zsretail.core.repository.LoyaltyTransactionRepository;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.LoyaltyService;
import com.digithink.zsretail.core.service.PricingService;
import com.digithink.zsretail.core.service.StockMovementService;
import com.digithink.zsretail.core.service.StockService;
import com.digithink.zsretail.core.service._BaseService;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.erp.service.SessionExportService;
import com.digithink.zsretail.store.support.InMemoryTillRights;

/**
 * Loyalty points and fiscal stamp on both ways a sale is completed: a normal sale
 * (processCompleteSale) and a parked ticket completed later (completePendingSale).
 * Runs the real SalesHeaderService and LoyaltyService over in-memory stubs
 * (no Spring, no database, no mocking library).
 */
class SaleCompletionLoyaltyStampTest {

	private static final long ITEM_ID = 10L;
	private static final long CUSTOMER_ID = 5L;
	private static final long CASH_METHOD_ID = 1L;

	private SalesHeaderService sales;
	private final UserAccount cashier = new UserAccount();
	private final CashierSession session = new CashierSession();
	private final Customer customer = new Customer();
	private final Item item = new Item();
	private final Item stampItem = new Item();
	private final PaymentMethod cash = new PaymentMethod();

	private final Map<String, String> settings = new HashMap<>();
	private final Map<Long, SalesHeader> headers = new HashMap<>();
	private final List<SalesLine> savedLines = new ArrayList<>();
	private final List<SalesHeader> linesDeletedFor = new ArrayList<>();
	private final List<Payment> savedPayments = new ArrayList<>();
	private final List<Long> stockDecrementedItemIds = new ArrayList<>();
	private final List<SalesHeader> exportedHeaders = new ArrayList<>();
	private final List<Double> deductionSeenByExport = new ArrayList<>();
	private final Map<Long, LoyaltyMember> members = new HashMap<>();
	private final List<LoyaltyTransaction> loyaltyTransactions = new ArrayList<>();
	private LoyaltyProgram program;
	private long nextId;

	@BeforeEach
	void setUp() throws Exception {
		nextId = 1000;
		settings.clear();
		settings.put("LOYALTY_ENABLED", "true");
		settings.put("ENABLE_TAX_STAMP", "true");
		settings.put("TAX_STAMP_VALUE_MILLIMES", "100");
		settings.put("DEFAULT_LOCATION", "LOC001");

		cashier.setUsername("cashier");
		session.setId(7L);
		customer.setId(CUSTOMER_ID);
		item.setId(ITEM_ID);
		item.setItemCode("ART-10");
		item.setName("Article 10");
		item.setDefaultVAT(0);
		stampItem.setId(99L);
		stampItem.setItemCode("TAX_STAMP");
		stampItem.setName("Timbre Fiscal");
		cash.setId(CASH_METHOD_ID);
		cash.setName("Cash");
		cash.setType(PaymentMethodType.CLIENT_ESPECES);
		program = flatProgram();

		LoyaltyMemberRepository memberRepository = stub(LoyaltyMemberRepository.class, (m, a) -> {
			switch (m) {
				case "findById": return Optional.ofNullable(members.get(a[0]));
				case "save": return a[0];
				default: return UNHANDLED;
			}
		});
		GeneralSetupRepository setupRepository = stub(GeneralSetupRepository.class, (m, a) -> {
			if (!"findByCode".equals(m)) return UNHANDLED;
			if (!settings.containsKey(a[0])) return Optional.empty();
			GeneralSetup setup = new GeneralSetup();
			setup.setCode((String) a[0]);
			setup.setValeur(settings.get(a[0]));
			return Optional.of(setup);
		});

		LoyaltyService loyalty = new LoyaltyService();
		inject(loyalty, LoyaltyService.class, "loyaltyMemberRepository", memberRepository);
		inject(loyalty, LoyaltyService.class, "generalSetupRepository", setupRepository);
		inject(loyalty, LoyaltyService.class, "loyaltyProgramRepository", stub(LoyaltyProgramRepository.class, (m, a) ->
				"findCurrentActivePrograms".equals(m) ? new ArrayList<>(Collections.singletonList(program)) : UNHANDLED));
		inject(loyalty, LoyaltyService.class, "loyaltyTransactionRepository", stub(LoyaltyTransactionRepository.class, (m, a) -> {
			if (!"save".equals(m)) return UNHANDLED;
			loyaltyTransactions.add((LoyaltyTransaction) a[0]);
			return a[0];
		}));

		sales = new SalesHeaderService();
		inject(sales, SalesHeaderService.class, "tillRightsGuard", InMemoryTillRights.allowAll()); // step D
		inject(sales, _BaseService.class, "currentUserProvider", new CurrentUserProvider() {
			@Override
			public String getCurrentUserName() {
				return "cashier";
			}
		});
		inject(sales, SalesHeaderService.class, "loyaltyService", loyalty);
		inject(sales, SalesHeaderService.class, "loyaltyMemberRepository", memberRepository);
		inject(sales, SalesHeaderService.class, "generalSetupRepository", setupRepository);
		inject(sales, SalesHeaderService.class, "salesHeaderRepository", stub(SalesHeaderRepository.class, (m, a) -> {
			switch (m) {
				case "save": {
					SalesHeader h = (SalesHeader) a[0];
					if (h.getId() == null) h.setId(nextId++);
					headers.put(h.getId(), h);
					return h;
				}
				case "findById": return Optional.ofNullable(headers.get(a[0]));
				case "countBySalesDateGreaterThanEqual": return 0L;
				default: return UNHANDLED;
			}
		}));
		inject(sales, SalesHeaderService.class, "salesLineRepository", stub(SalesLineRepository.class, (m, a) -> {
			if (!"deleteBySalesHeader".equals(m)) return UNHANDLED;
			linesDeletedFor.add((SalesHeader) a[0]);
			return null;
		}));
		inject(sales, SalesHeaderService.class, "itemRepository", stub(ItemRepository.class, (m, a) -> {
			switch (m) {
				case "findById": return ITEM_ID == (Long) a[0] ? Optional.of(item) : Optional.empty();
				case "findByItemCode": return "TAX_STAMP".equals(a[0]) ? Optional.of(stampItem) : Optional.empty();
				default: return UNHANDLED;
			}
		}));
		inject(sales, SalesHeaderService.class, "customerRepository", stub(CustomerRepository.class, (m, a) ->
				"findById".equals(m) ? (CUSTOMER_ID == (Long) a[0] ? Optional.of(customer) : Optional.empty()) : UNHANDLED));
		inject(sales, SalesHeaderService.class, "paymentMethodRepository", stub(PaymentMethodRepository.class, (m, a) ->
				"findById".equals(m) ? (CASH_METHOD_ID == (Long) a[0] ? Optional.of(cash) : Optional.empty()) : UNHANDLED));
		inject(sales, SalesHeaderService.class, "cashierSessionRepository", stub(CashierSessionRepository.class, (m, a) ->
				"findByCashierAndStatus".equals(m) ? Optional.of(session) : UNHANDLED));
		inject(sales, SalesHeaderService.class, "salesLineService", new SalesLineService() {
			@Override
			public SalesLine save(SalesLine line) {
				if (line.getId() == null) line.setId(nextId++);
				savedLines.add(line);
				return line;
			}
		});
		inject(sales, SalesHeaderService.class, "paymentService", new PaymentService() {
			@Override
			public Payment save(Payment payment) {
				if (payment.getId() == null) payment.setId(nextId++);
				savedPayments.add(payment);
				return payment;
			}
		});
		inject(sales, SalesHeaderService.class, "stockService", new StockService() {
			@Override
			public void decrementForSale(Long itemId, BigDecimal quantity) {
				stockDecrementedItemIds.add(itemId);
			}
		});
		inject(sales, SalesHeaderService.class, "stockMovementService", new StockMovementService() {
			@Override
			public void recordSale(Long itemId, BigDecimal quantity, Double unitPriceHt, Integer vatPercent, Double unitPriceTtc,
					Long salesHeaderId, CashierSession cashierSession) {
				// recorded through decrementForSale
			}
		});
		inject(sales, SalesHeaderService.class, "pricingService", new PricingService() {
			@Override
			public PricingResult calculateItemPrice(Item i, Customer c, BigDecimal quantity, String responsibilityCenter) {
				PricingResult r = new PricingResult();
				r.setUnitPrice(i.getUnitPrice());
				r.setPriceIncludesVat(true);
				r.setSource("BASE_PRICE");
				return r;
			}
		});
		inject(sales, SalesHeaderService.class, "sessionExportService",
				new SessionExportService(null, null, null, null, null, null, null, null, null, null) {
					@Override
					public void createPaymentHeadersAndLinesAsync(List<Payment> payments, SalesHeader salesHeader) {
						exportedHeaders.add(salesHeader);
						deductionSeenByExport.add(salesHeader.getLoyaltyDeductionAmount());
					}
				});
	}

	// ─── Normal sale: current behaviour must not change ──────────────

	@Test
	@DisplayName("Normal sale: stamp line added, flat points on the total including the stamp")
	void normalSaleFlatProgram() throws Exception {
		LoyaltyMember m = member(0);
		SalesHeader sale = sales.processCompleteSale(request(150, m, 0), cashier);
		assertStampLineOnce(sale);
		assertEquals(150, sale.getLoyaltyPointsEarned().intValue()); // floor(150.1 x 1)
		assertEquals(150, m.getLoyaltyPoints().intValue());
		assertSame(m, sale.getLoyaltyMember());
		assertEquals(Collections.singletonList(ITEM_ID), stockDecrementedItemIds);
		assertEquals(1, exportedHeaders.size());
	}

	@Test
	@DisplayName("Normal sale: tiered program earns on the amount without the stamp")
	void normalSaleTieredProgram() throws Exception {
		program = tieredProgram();
		LoyaltyMember m = member(0);
		SalesHeader sale = sales.processCompleteSale(request(350, m, 0), cashier);
		assertEquals(525, sale.getLoyaltyPointsEarned().intValue());
		assertEquals(525, m.getLoyaltyPoints().intValue());
	}

	@Test
	@DisplayName("Normal sale: converted points are debited before the NAV export sees the ticket")
	void normalSaleRedemption() throws Exception {
		LoyaltyMember m = member(1000);
		SalesHeader sale = sales.processCompleteSale(request(150, m, 600), cashier); // 30 DT off, pays 120.100
		assertEquals(600, sale.getLoyaltyPointsRedeemed().intValue());
		assertEquals(30.0, sale.getLoyaltyDeductionAmount().doubleValue());
		assertEquals(120, sale.getLoyaltyPointsEarned().intValue());
		assertEquals(1000 - 600 + 120, m.getLoyaltyPoints().intValue());
		assertEquals(Collections.singletonList(30.0), deductionSeenByExport);
	}

	@Test
	@DisplayName("Normal sale without a card: stamp line only, no loyalty")
	void normalSaleWithoutMember() throws Exception {
		SalesHeader sale = sales.processCompleteSale(request(150, null, 0), cashier);
		assertStampLineOnce(sale);
		assertNull(sale.getLoyaltyMember());
		assertTrue(loyaltyTransactions.isEmpty());
	}

	@Test
	@DisplayName("Normal sale with the stamp disabled: no stamp line, tiers use the full total")
	void normalSaleStampDisabled() throws Exception {
		settings.put("ENABLE_TAX_STAMP", "false");
		program = tieredProgram();
		LoyaltyMember m = member(0);
		SalesHeader sale = sales.processCompleteSale(request(350, m, 0), cashier);
		assertEquals(0, stampLines(sale).size());
		assertEquals(525, sale.getLoyaltyPointsEarned().intValue());
	}

	@Test
	@DisplayName("2.2.1, one tax stamp rule: TRUE and 1 add the stamp line as true does (the till's reading); 0 adds none")
	void stampSettingReadings() throws Exception {
		for (String on : new String[] { "TRUE", "1" }) {
			settings.put("ENABLE_TAX_STAMP", on);
			assertStampLineOnce(sales.processCompleteSale(request(150, null, 0), cashier));
		}
		settings.put("ENABLE_TAX_STAMP", "0");
		assertEquals(0, stampLines(sales.processCompleteSale(request(150, null, 0), cashier)).size());
	}

	// ─── Parked ticket completed later ───────────────────────────────

	@Test
	@DisplayName("Parked ticket: completing it earns points and adds the stamp line once")
	void parkedTicketEarnsPoints() throws Exception {
		program = tieredProgram();
		LoyaltyMember m = member(0);
		SalesHeader parked = parkedTicket();
		SalesHeader sale = sales.completePendingSale(parked.getId(), request(350, m, 0), cashier);
		assertEquals(TransactionStatus.COMPLETED, sale.getStatus());
		assertEquals(Collections.singletonList(parked), linesDeletedFor);
		assertStampLineOnce(sale);
		assertSame(m, sale.getLoyaltyMember());
		assertEquals(525, sale.getLoyaltyPointsEarned().intValue());
		assertEquals(525, m.getLoyaltyPoints().intValue());
		assertEquals(Collections.singletonList(ITEM_ID), stockDecrementedItemIds);
		assertEquals(1, exportedHeaders.size());
	}

	@Test
	@DisplayName("Parked ticket: converted points are debited before the NAV export sees the ticket")
	void parkedTicketRedemption() throws Exception {
		LoyaltyMember m = member(1000);
		SalesHeader parked = parkedTicket();
		SalesHeader sale = sales.completePendingSale(parked.getId(), request(150, m, 600), cashier);
		assertEquals(600, sale.getLoyaltyPointsRedeemed().intValue());
		assertEquals(30.0, sale.getLoyaltyDeductionAmount().doubleValue());
		assertEquals(1000 - 600 + 120, m.getLoyaltyPoints().intValue());
		assertEquals(Collections.singletonList(30.0), deductionSeenByExport);
	}

	@Test
	@DisplayName("Parked ticket without a card: stamp line added once, no loyalty")
	void parkedTicketWithoutMember() throws Exception {
		SalesHeader parked = parkedTicket();
		SalesHeader sale = sales.completePendingSale(parked.getId(), request(150, null, 0), cashier);
		assertStampLineOnce(sale);
		assertNull(sale.getLoyaltyMember());
		assertTrue(loyaltyTransactions.isEmpty());
	}

	@Test
	@DisplayName("Parked ticket with the stamp disabled: no stamp line, tiers use the full total")
	void parkedTicketStampDisabled() throws Exception {
		settings.put("ENABLE_TAX_STAMP", "false");
		program = tieredProgram();
		LoyaltyMember m = member(0);
		SalesHeader parked = parkedTicket();
		SalesHeader sale = sales.completePendingSale(parked.getId(), request(350, m, 0), cashier);
		assertEquals(0, stampLines(sale).size());
		assertEquals(525, sale.getLoyaltyPointsEarned().intValue());
	}

	@Test
	@DisplayName("A ticket that is not parked cannot be completed as parked (unchanged)")
	void completedTicketIsRejected() throws Exception {
		SalesHeader parked = parkedTicket();
		parked.setStatus(TransactionStatus.COMPLETED);
		assertThrows(IllegalStateException.class,
				() -> sales.completePendingSale(parked.getId(), request(150, null, 0), cashier));
	}

	// ─── Conversion limit: the till and the server must agree ────────

	@Test
	@DisplayName("Conversion: 600 points (30 DT) on a 50 DT ticket is accepted")
	void largeConversionAccepted() throws Exception {
		LoyaltyMember m = member(600);
		SalesHeader sale = sales.processCompleteSale(request(50, m, 600), cashier); // pays 20.100
		assertEquals(600, sale.getLoyaltyPointsRedeemed().intValue());
		assertEquals(30.0, sale.getLoyaltyDeductionAmount().doubleValue());
		assertEquals(20, m.getLoyaltyPoints().intValue()); // 600 - 600 + floor(20.1)
	}

	@Test
	@DisplayName("Conversion: points can pay all the goods, the fiscal stamp is still paid")
	void conversionCoversAllGoods() throws Exception {
		LoyaltyMember m = member(600);
		SalesHeader sale = sales.processCompleteSale(request(30, m, 600), cashier); // pays only the 0.100 stamp
		assertEquals(30.0, sale.getLoyaltyDeductionAmount().doubleValue());
		assertEquals(0, m.getLoyaltyPoints().intValue());
	}

	@Test
	@DisplayName("Conversion: exactly at the program limit is accepted, one point more is refused with its reason")
	void conversionAtAndAboveLimit() throws Exception {
		program.setMaximumRedemptionPercentage(50.0);
		program.setMinimumRedemptionPoints(100);
		LoyaltyMember m = member(1000);
		SalesHeader sale = sales.processCompleteSale(request(40, m, 400), cashier); // 20 DT = 50% of 40 DT
		assertEquals(20.0, sale.getLoyaltyDeductionAmount().doubleValue());

		LoyaltyMember other = member(1000);
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
				() -> sales.processCompleteSale(request(40, other, 401), cashier));
		assertTrue(e.getMessage().contains("exceeds maximum"), e.getMessage());
		assertEquals(1000, other.getLoyaltyPoints().intValue());
	}

	@Test
	@DisplayName("Conversion refused (balance too low): the sale fails with the real reason")
	void refusedConversionFailsWithReason() {
		LoyaltyMember m = member(500);
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
				() -> sales.processCompleteSale(request(150, m, 600), cashier));
		assertTrue(e.getMessage().contains("Insufficient points"), e.getMessage());
	}

	@Test
	@DisplayName("Conversion below the 600-point minimum is refused with its reason (unchanged rule)")
	void belowMinimumRefusedWithReason() {
		LoyaltyMember m = member(1000);
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
				() -> sales.processCompleteSale(request(150, m, 500), cashier));
		assertTrue(e.getMessage().contains("Minimum redemption is 600"), e.getMessage());
		assertEquals(1000, m.getLoyaltyPoints().intValue());
	}

	@Test
	@DisplayName("Parked ticket: 600 points (30 DT) on a 50 DT ticket is accepted")
	void parkedTicketLargeConversionAccepted() throws Exception {
		LoyaltyMember m = member(600);
		SalesHeader parked = parkedTicket();
		SalesHeader sale = sales.completePendingSale(parked.getId(), request(50, m, 600), cashier);
		assertEquals(30.0, sale.getLoyaltyDeductionAmount().doubleValue());
		assertEquals(20, m.getLoyaltyPoints().intValue());
	}

	// ─── 3.11.0: a ticket paid with loyalty points only ──────────────

	@Test
	@DisplayName("Points only: no payment, total 0: completed, points taken, goods' figures at 0, nothing to export")
	void paidWithPointsOnly() throws Exception {
		settings.put("ENABLE_TAX_STAMP", "false");
		LoyaltyMember m = member(700);
		SalesHeader sale = sales.processCompleteSale(pointsOnly(30, m, 600), cashier);
		assertEquals(TransactionStatus.COMPLETED, sale.getStatus());
		assertEquals(0.0, sale.getTotalAmount().doubleValue());
		assertEquals(30.0, sale.getLoyaltyDeductionAmount().doubleValue());
		assertEquals(600, sale.getLoyaltyPointsRedeemed().intValue());
		assertEquals(100, m.getLoyaltyPoints().intValue(), "a ticket paid with points earns none");
		assertTrue(savedPayments.isEmpty());
		assertEquals(Collections.singletonList(ITEM_ID), stockDecrementedItemIds);

		LoyaltyMember other = member(600);
		SalesHeader parked = sales.completePendingSale(parkedTicket().getId(), pointsOnly(30, other, 600), cashier);
		assertEquals(TransactionStatus.COMPLETED, parked.getStatus());
		assertEquals(0, other.getLoyaltyPoints().intValue());
		assertTrue(savedPayments.isEmpty());
	}

	@Test
	@DisplayName("Last point: 12.990 at 50 millimes is 260 points, 12.990 deducted; 261 refused, 259 leaves something to pay")
	void lastPoint() throws Exception {
		settings.put("ENABLE_TAX_STAMP", "false");
		program.setMinimumRedemptionPoints(1);
		LoyaltyMember m = member(1000);
		SalesHeader sale = sales.processCompleteSale(pointsOnly(12.99, m, 260), cashier);
		assertEquals(12.99, sale.getLoyaltyDeductionAmount().doubleValue());
		assertEquals(740, m.getLoyaltyPoints().intValue());
		assertRefused(pointsOnly(12.99, m, 261), "exceeds maximum");
		assertRefused(pointsOnly(12.99, member(1000), 259), "do not pay the whole ticket");

		// 13.000 is a whole number of points: no point more
		assertRefused(pointsOnly(13, member(1000), 261), "exceeds maximum");

		// under 100 % there is no last point: 50 % of 12.990 is 129.9 points
		program.setMaximumRedemptionPercentage(50.0);
		assertRefused(request(12.99, member(1000), 130), "exceeds maximum");
		assertEquals(6.45, sales.processCompleteSale(request(12.99, member(1000), 129), cashier)
				.getLoyaltyDeductionAmount().doubleValue());
	}

	@Test
	@DisplayName("The limit follows the ticket's lines, not the total sent; the ticket discount is taken off first")
	void limitFromTheLines() throws Exception {
		settings.put("ENABLE_TAX_STAMP", "false");
		ProcessSaleRequestDTO inflated = request(30, member(5000), 700); // 35.000 of points on 30.000 of goods
		inflated.setTotalAmount(10.0);
		inflated.setPaidAmount(10.0);
		inflated.getPayments().get(0).setAmount(10.0);
		assertRefused(inflated, "exceeds maximum");

		LoyaltyMember m = member(5000);
		ProcessSaleRequestDTO discounted = pointsOnly(40, m, 720); // 40.000 less 10 % = 36.000 = 720 points
		discounted.setDiscountPercentage(10.0);
		assertEquals(36.0, sales.processCompleteSale(discounted, cashier).getLoyaltyDeductionAmount().doubleValue());
		ProcessSaleRequestDTO tooMany = pointsOnly(40, m, 721);
		tooMany.setDiscountPercentage(10.0);
		assertRefused(tooMany, "exceeds maximum");
	}

	@Test
	@DisplayName("No payment: refused without points, without a member, with loyalty off, with a total, with a stamp, with no list")
	void noPaymentStaysRefused() throws Exception {
		assertRefused(pointsOnly(30, member(600), 600), "do not pay the whole ticket"); // the stamp is on: 0.100 left
		settings.put("ENABLE_TAX_STAMP", "false");
		assertRefused(pointsOnly(30, member(600), 0), "At least one payment method is required");
		assertRefused(pointsOnly(30, null, 600), "At least one payment method is required");
		ProcessSaleRequestDTO withTotal = pointsOnly(50, member(600), 600);
		withTotal.setTotalAmount(20.0);
		assertRefused(withTotal, "At least one payment method is required");
		ProcessSaleRequestDTO absent = pointsOnly(30, member(600), 600);
		absent.setPayments(null);
		assertRefused(absent, "At least one payment method is required");
		settings.put("LOYALTY_ENABLED", "false");
		assertRefused(pointsOnly(30, member(600), 600), "do not pay the whole ticket");
		assertTrue(savedPayments.isEmpty());
	}

	@Test
	@DisplayName("Both endpoints let a points-only ticket through to the service, and refuse any other empty list")
	void endpointsAcceptPointsOnly() throws Exception {
		LoyaltyMember m = member(600);
		assertTrue(SalesHeaderService.paidWithPointsOnly(pointsOnly(30, m, 600)));
		assertFalse(SalesHeaderService.paidWithPointsOnly(request(30, m, 600)), "it has a payment");
		com.digithink.zsretail.store.controller.SalesHeaderAPI api =
				new com.digithink.zsretail.store.controller.SalesHeaderAPI();
		CurrentUserProvider user = new CurrentUserProvider() {
			@Override
			public UserAccount getCurrentUser() {
				return cashier;
			}
		};
		for (Class<?> c = api.getClass(); c != null; c = c.getSuperclass()) {
			for (Field field : c.getDeclaredFields()) {
				if (field.getType() == CurrentUserProvider.class) inject(api, c, field.getName(), user);
				if ("service".equals(field.getName())) inject(api, c, field.getName(), sales);
				if (field.getType() == com.digithink.zsretail.core.repository.PaymentRepository.class) inject(api, c,
						field.getName(), stub(com.digithink.zsretail.core.repository.PaymentRepository.class,
								(name, a) -> "findBySalesHeader".equals(name) ? new ArrayList<>() : UNHANDLED));
				if (field.getType() == SalesLineRepository.class) inject(api, c, field.getName(), stub(
						SalesLineRepository.class, (name, a) -> "findBySalesHeader".equals(name) ? new ArrayList<>() : UNHANDLED));
			}
		}
		settings.put("ENABLE_TAX_STAMP", "false");
		for (org.springframework.http.ResponseEntity<?> answer : Arrays.asList(api.processSale(pointsOnly(30, m, 600)),
				api.completePendingSale(parkedTicket().getId(), pointsOnly(30, member(600), 600)))) {
			assertEquals(200, answer.getStatusCodeValue(), String.valueOf(answer.getBody()));
		}
		for (ProcessSaleRequestDTO refused : Arrays.asList(pointsOnly(30, m, 0), pointsOnly(30, null, 600))) {
			for (org.springframework.http.ResponseEntity<?> answer : Arrays.asList(api.processSale(refused),
					api.completePendingSale(1L, refused))) {
				assertEquals(400, answer.getStatusCodeValue());
				assertTrue(String.valueOf(answer.getBody()).contains("At least one payment"), String.valueOf(answer.getBody()));
			}
		}
	}

	private void assertRefused(ProcessSaleRequestDTO request, String reason) {
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
				() -> sales.processCompleteSale(request, cashier));
		assertTrue(e.getMessage().contains(reason), e.getMessage());
	}

	/** What the till sends when points pay all: no payment, nothing paid, a total of 0. */
	private ProcessSaleRequestDTO pointsOnly(double goods, LoyaltyMember m, int points) {
		ProcessSaleRequestDTO r = request(goods, m, points);
		r.setTotalAmount(0.0);
		r.setPaidAmount(0.0);
		r.setPayments(new ArrayList<>());
		return r;
	}

	// ─── RFID POS step: the tag hook (SaleTagHooks) ──────────────────

	@Test
	@DisplayName("RFID hook: a sale gives the hook its paid line with the tags sent, never the free line; the ticket is completed")
	void hookOnSale() throws Exception {
		RecordingSaleTagHooks hook = withHook();
		ProcessSaleRequestDTO r = request(150, null, 0);
		r.getLines().get(0).setQuantity(new BigDecimal("2"));
		r.getLines().get(0).setFreeQuantity(1);
		r.getLines().get(0).setEpcs(Arrays.asList("E1", "E2"));
		SalesHeader sale = sales.processCompleteSale(r, cashier);
		assertEquals(Collections.singletonList("completed " + sale.getSalesNumber() + " COMPLETED [ART-10[E1, E2]]"),
				hook.calls);
		SalesLine paid = hook.lastLines.get(0).getLine();
		assertEquals(150.0, paid.getLineTotal(), 0.0, "the paid line, not the free one (total 0)");
		assertTrue(savedLines.stream().anyMatch(l -> l.getItem() == item && l.getLineTotal() == 0.0), "the free line exists");
	}

	@Test
	@DisplayName("RFID hook: a line without tags is not given; the hook is still told the ticket is completed")
	void hookOnSaleWithoutTags() throws Exception {
		RecordingSaleTagHooks hook = withHook();
		SalesHeader sale = sales.processCompleteSale(request(150, null, 0), cashier);
		assertEquals(Collections.singletonList("completed " + sale.getSalesNumber() + " COMPLETED []"), hook.calls);
	}

	@Test
	@DisplayName("Till rights: a pending ticket keeps each line's discount source and promotion, and its header's, on save and on update (a recalled ticket sends them again); none stays none")
	void pendingTicketKeepsDiscountSources() throws Exception {
		com.digithink.zsretail.core.model.Promotion promotion = new com.digithink.zsretail.core.model.Promotion();
		promotion.setId(70L);
		inject(sales, SalesHeaderService.class, "promotionRepository", stub(
				com.digithink.zsretail.core.repository.PromotionRepository.class,
				(m, a) -> "findById".equals(m) ? Optional.ofNullable(70L == (Long) a[0] ? promotion : null) : UNHANDLED));

		ProcessSaleRequestDTO held = request(150, null, 0);
		held.getLines().get(0).setDiscountSource("PROMOTION");
		held.getLines().get(0).setPromotionId(70L);
		held.setDiscountSource("MANUAL");
		held.setDiscountAmount(5.0);
		SalesHeader pending = sales.savePendingSale(held, cashier);
		SalesLine saved = savedLines.get(savedLines.size() - 1);
		assertEquals("PROMOTION", saved.getDiscountSource());
		assertSame(promotion, saved.getPromotion());
		assertEquals("MANUAL", pending.getDiscountSource());

		ProcessSaleRequestDTO again = request(150, null, 0);
		again.getLines().get(0).setDiscountSource("MANUAL");
		again.getLines().get(0).setPromotionId(70L); // a promotion id with another source is not kept
		SalesHeader updated = sales.updatePendingSale(pending.getId(), again, cashier);
		SalesLine resaved = savedLines.get(savedLines.size() - 1);
		assertEquals("MANUAL", resaved.getDiscountSource());
		assertNull(resaved.getPromotion());
		assertNull(updated.getDiscountSource(), "no header discount source any more");

		sales.updatePendingSale(pending.getId(), request(150, null, 0), cashier);
		assertNull(savedLines.get(savedLines.size() - 1).getDiscountSource());
	}

	@Test
	@DisplayName("RFID hook: put on hold, saved again (even with no tag left), completed, cancelled")
	void hookOnPendingTicket() throws Exception {
		RecordingSaleTagHooks hook = withHook();
		ProcessSaleRequestDTO held = request(150, null, 0);
		held.getLines().get(0).setEpcs(Arrays.asList("E1"));
		SalesHeader pending = sales.savePendingSale(held, cashier);
		assertEquals("held " + pending.getSalesNumber() + " [ART-10[E1]]", hook.calls.get(0));

		sales.updatePendingSale(pending.getId(), request(150, null, 0), cashier);
		assertEquals("held " + pending.getSalesNumber() + " []", hook.calls.get(1), "saved again without a tag: none held");

		ProcessSaleRequestDTO paid = request(150, null, 0);
		paid.getLines().get(0).setEpcs(Arrays.asList("E1", "E3"));
		sales.completePendingSale(pending.getId(), paid, cashier);
		assertEquals("completed " + pending.getSalesNumber() + " COMPLETED [ART-10[E1, E3]]", hook.calls.get(2));

		SalesHeader other = parkedTicket();
		sales.cancelPendingSale(other.getId(), cashier);
		assertEquals("cancelled LOC001-PARKED CANCELLED", hook.calls.get(3));
		assertEquals(4, hook.calls.size());
	}

	private RecordingSaleTagHooks withHook() throws Exception {
		RecordingSaleTagHooks hook = new RecordingSaleTagHooks();
		inject(sales, SalesHeaderService.class, "saleTagHooks", hook.provider());
		return hook;
	}

	// ─── Fixtures ────────────────────────────────────────────────────

	/**
	 * What the till sends: one article line of {@code goods} DT, the 0.100 DT stamp included in
	 * the total when enabled, minus the points deduction (50 millimes per point).
	 */
	private ProcessSaleRequestDTO request(double goods, LoyaltyMember m, int pointsToRedeem) {
		double stamp = "true".equals(settings.get("ENABLE_TAX_STAMP")) ? 0.1 : 0.0;
		double total = goods + stamp - pointsToRedeem * 50 / 1000.0;
		item.setUnitPrice(goods);

		ProcessSaleRequestDTO.SaleLineDTO line = new ProcessSaleRequestDTO.SaleLineDTO();
		line.setItemId(ITEM_ID);
		line.setQuantity(BigDecimal.ONE);
		line.setUnitPrice(goods);
		line.setLineTotal(goods);
		line.setVatPercent(0);
		line.setVatAmount(0.0);
		line.setUnitPriceIncludingVat(goods);
		line.setLineTotalIncludingVat(goods);

		ProcessSaleRequestDTO.PaymentDTO payment = new ProcessSaleRequestDTO.PaymentDTO();
		payment.setPaymentMethodId(CASH_METHOD_ID);
		payment.setAmount(total);

		ProcessSaleRequestDTO r = new ProcessSaleRequestDTO();
		r.setSubtotal(goods);
		r.setTaxAmount(0.0);
		r.setTotalAmount(total);
		r.setPaidAmount(total);
		r.setChangeAmount(0.0);
		r.setCustomerId(CUSTOMER_ID);
		r.setLines(new ArrayList<>(Collections.singletonList(line)));
		r.setPayments(new ArrayList<>(Collections.singletonList(payment)));
		r.setLoyaltyMemberId(m != null ? m.getId() : null);
		r.setLoyaltyPointsToRedeem(pointsToRedeem);
		return r;
	}

	private SalesHeader parkedTicket() {
		SalesHeader h = new SalesHeader();
		h.setId(nextId++);
		h.setSalesNumber("LOC001-PARKED");
		h.setStatus(TransactionStatus.PENDING);
		h.setCashierSession(session);
		h.setCustomer(customer);
		headers.put(h.getId(), h);
		return h;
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

	/** 1 point per DT, 1 point = 50 millimes, conversion from 600 points, no cap. */
	private LoyaltyProgram flatProgram() {
		LoyaltyProgram p = new LoyaltyProgram();
		p.setId(nextId++);
		p.setProgramCode("PRG");
		p.setName("Program");
		p.setPointsPerDinar(1.0);
		p.setPointValueMillimes(50);
		p.setMinimumRedemptionPoints(600);
		p.setMaximumRedemptionPercentage(100.0);
		p.setEarningTiers(new ArrayList<>());
		p.setActive(true);
		return p;
	}

	/** Same program with the client's tiers: above 200 DT 1.5, above 500 DT 2. */
	private LoyaltyProgram tieredProgram() {
		LoyaltyProgram p = flatProgram();
		p.setEarningTiers(new ArrayList<>(Arrays.asList(
				new LoyaltyEarningTier(200.0, 1.5), new LoyaltyEarningTier(500.0, 2.0))));
		return p;
	}

	private List<SalesLine> stampLines(SalesHeader sale) {
		return savedLines.stream()
				.filter(l -> l.getSalesHeader() == sale && "TAX_STAMP".equals(l.getItem().getItemCode()))
				.collect(Collectors.toList());
	}

	private void assertStampLineOnce(SalesHeader sale) {
		List<SalesLine> stamps = stampLines(sale);
		assertEquals(1, stamps.size(), "exactly one fiscal stamp line");
		SalesLine stamp = stamps.get(0);
		assertEquals(1, stamp.getQuantity().intValue());
		assertEquals(0.1, stamp.getUnitPrice().doubleValue());
		assertEquals(0.1, stamp.getLineTotalIncludingVat().doubleValue());
		assertEquals(0, stamp.getVatPercent().intValue());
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
