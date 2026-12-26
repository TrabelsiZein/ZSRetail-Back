package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static com.digithink.zsretail.core.support.InMemoryStock.set;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.digithink.zsretail.core.link.dto.ForeignTicketDTO;
import com.digithink.zsretail.core.link.dto.ReturnCopyDTO;
import com.digithink.zsretail.core.link.dto.SalesCopyResultDTO;
import com.digithink.zsretail.core.repository.CustomerRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.dto.HeadOfficeCallResult;
import com.digithink.zsretail.store.holink.dto.LiveAnswer;
import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;
import com.digithink.zsretail.store.holink.service.ForeignReturns;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.digithink.zsretail.core.eventlog.model.EventLogEntry;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnLine;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.model.enumeration.ReturnType;
import com.digithink.zsretail.core.model.enumeration.StockMovementType;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.repository.PaymentRepository;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.ReturnLineRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.returns.ReturnSettings;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.LoyaltyService;
import com.digithink.zsretail.core.service._BaseService;
import com.digithink.zsretail.core.support.InMemoryEventLog;
import com.digithink.zsretail.core.support.InMemoryLoyalty;
import com.digithink.zsretail.store.dto.ExchangeRequestDTO;
import com.digithink.zsretail.store.dto.ProcessReturnRequestDTO;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.erp.service.SessionExportService;
import com.digithink.zsretail.store.eventlog.TillEvents;
import com.digithink.zsretail.store.exception.ExchangeRefusal;
import com.digithink.zsretail.store.repository.ReturnVoucherRepository;
import com.digithink.zsretail.store.repository.ScannedTicketPaymentRepository;
import com.digithink.zsretail.store.support.InMemoryTillRights;

/**
 * 3.7.0, exchange part 1b (docs/roadmap/exchange.md): POST /exchange's service over the real return
 * (ReturnHeaderService), the real sale (SalesHeaderService, SaleFixture), the real voucher service and the real loyalty
 * service, on in-memory tables. A ticket of 100 TND (one item A) is exchanged against new items of 100, 130 and 70; the
 * refusals; the loyalty; the export after the commit; and, through Spring's transaction proxy, the rollback of the whole
 * exchange when its sale fails or the rest is not confirmed (every write made inside that one transaction).
 */
class ExchangeServiceTest {

	static final long VOUCHER_METHOD_ID = 2L;
	static final long CARD_METHOD_ID = 3L;

	private SaleFixture f;
	private ReturnHeaderService returns;
	private ReturnVoucherService vouchers;
	private ExchangeService exchange;
	private InMemoryLoyalty loyalty;
	private InMemoryEventLog log;
	private final PaymentMethod voucherMethod = new PaymentMethod();
	private final PaymentMethod card = new PaymentMethod();
	private final Map<Long, PaymentMethod> methods = new HashMap<>();
	private final List<ReturnHeader> savedReturns = new ArrayList<>();
	private final List<ReturnLine> savedReturnLines = new ArrayList<>();
	private final List<ReturnVoucher> savedVouchers = new ArrayList<>();
	private final List<Payment> savedPayments = new ArrayList<>();
	/** The payments handed to the ERP's session export, one entry per call (the ticket's number). */
	private final List<String> exports = new ArrayList<>();
	/** Each write of the return and of the sale: inside a transaction or not. */
	private final List<Boolean> writesInTransaction = new ArrayList<>();
	private final ScannedTicketPaymentRepository scannedTickets = mock(ScannedTicketPaymentRepository.class);
	private RecordingTransactions transactions;
	/** 3.9.1: the rights of a return's type asked ("ISSUE_RETURN_VOUCHER EXCHANGE of T1"), refused while true. */
	private final List<String> typesAsked = new ArrayList<>();
	private boolean refuseTypes;
	/** 3.12.0, the linked offers: the right RETURN_WITH_GIFT asked ("RETURN of T1"), refused while true. */
	private final List<String> giftsAsked = new ArrayList<>();
	private boolean refuseGift;
	private final TillRightsGuard typeGuard = new TillRightsGuard() {
		@Override
		public void checkReturnWithGift(ProcessReturnRequestDTO request, com.digithink.zsretail.core.model.UserAccount user,
				com.digithink.zsretail.core.model.CashierSession session, String ref) {
			giftsAsked.add(ref);
			if (refuseGift) {
				throw new com.digithink.zsretail.store.exception.TillRightRequiredException(
						com.digithink.zsretail.core.model.enumeration.BadgePermission.RETURN_WITH_GIFT,
						com.digithink.zsretail.store.exception.TillRightRequiredException.Reason.NO_GRANT, null);
			}
		}

		@Override
		public void checkReturn(ProcessReturnRequestDTO request, com.digithink.zsretail.core.model.UserAccount user,
				com.digithink.zsretail.core.model.CashierSession session, String ref) {
		}

		@Override
		public void checkReturnType(ProcessReturnRequestDTO request,
				com.digithink.zsretail.core.model.enumeration.BadgePermission action,
				com.digithink.zsretail.core.model.UserAccount user, com.digithink.zsretail.core.model.CashierSession session,
				String ref) {
			typesAsked.add(action + " " + ref);
			if (refuseTypes) {
				throw new com.digithink.zsretail.store.exception.TillRightRequiredException(action,
						com.digithink.zsretail.store.exception.TillRightRequiredException.Reason.NO_GRANT, null);
			}
		}
	};
	private PaymentMethodRepository methodRepository;
	private Item a;
	private long nextId = 50000;

	@BeforeEach
	void setUp() throws Exception {
		f = new SaleFixture();
		f.settings.put(ReturnSettings.EXCHANGE, "true");
		f.settings.put(ReturnSettings.VOUCHER, "true");
		f.settings.put(ReturnSettings.MAX_DAYS, "30");
		CurrentUserProvider user = new CurrentUserProvider() {
			@Override
			public String getCurrentUserName() {
				return "cashier";
			}
		};
		GeneralSetupRepository setup = proxy(GeneralSetupRepository.class, (m, args) -> {
			if (!"findByCode".equals(m)) {
				return UNHANDLED;
			}
			if (!f.settings.containsKey(args[0])) {
				return Optional.empty();
			}
			GeneralSetup row = new GeneralSetup();
			row.setCode((String) args[0]);
			row.setValeur(f.settings.get(args[0]));
			return Optional.of(row);
		});

		// The payment methods: cash (1), the return voucher (2: hidden at the till, gives no points), a card (3)
		voucherMethod.setId(VOUCHER_METHOD_ID);
		voucherMethod.setCode(ExchangeService.VOUCHER_METHOD_CODE);
		voucherMethod.setName("Bon de retour");
		voucherMethod.setType(PaymentMethodType.RETURN_VOUCHER);
		voucherMethod.setActive(false);
		voucherMethod.setGivesLoyaltyPoints(false);
		card.setId(CARD_METHOD_ID);
		card.setCode("CB");
		card.setName("Carte");
		card.setType(PaymentMethodType.CLIENT_TPE);
		methods.put(SaleFixture.CASH_METHOD_ID, f.cash);
		methods.put(VOUCHER_METHOD_ID, voucherMethod);
		methods.put(CARD_METHOD_ID, card);
		methodRepository = proxy(PaymentMethodRepository.class, (m, args) -> {
			switch (m) {
				case "findById":
					return Optional.ofNullable(methods.get(args[0]));
				case "findByCode":
					return methods.values().stream().filter(p -> args[0].equals(p.getCode())).findFirst();
				case "findAll":
					return new ArrayList<>(methods.values());
				default:
					return UNHANDLED;
			}
		});

		// The vouchers: one table for the return that makes them and the sale that uses them
		ReturnVoucherRepository voucherRepository = proxy(ReturnVoucherRepository.class, (m, args) -> {
			switch (m) {
				case "save": {
					ReturnVoucher v = (ReturnVoucher) args[0];
					v.roundAmounts();
					if (v.getId() == null) {
						v.setId(nextId++);
					}
					if (savedVouchers.stream().noneMatch(s -> s == v)) {
						savedVouchers.add(v);
					}
					return v;
				}
				case "findByVoucherNumber":
					return savedVouchers.stream().filter(v -> args[0].equals(v.getVoucherNumber())).findFirst();
				case "count":
					return (long) savedVouchers.size();
				default:
					return UNHANDLED;
			}
		});
		vouchers = new ReturnVoucherService();
		set(vouchers, ReturnVoucherService.class, "returnVoucherRepository", voucherRepository);
		set(vouchers, _BaseService.class, "currentUserProvider", user);

		// Loyalty: a programme of 1 point per TND; the payments read from the saved ones (rule C)
		loyalty = new InMemoryLoyalty(90000);
		loyalty.program("FID", 1.0, true, null);
		LoyaltyService loyaltyService = loyalty.loyaltyService(null);
		InMemoryLoyalty.inject(loyaltyService, "paymentRepository", proxy(PaymentRepository.class, (m, args) ->
				"findBySalesHeader".equals(m) ? paymentsOf((SalesHeader) args[0]) : UNHANDLED));

		// The sale: the fixture's, with the voucher, the methods, loyalty, the payments kept, the export recorded
		log = new InMemoryEventLog();
		TillEvents tillEvents = new TillEvents(log.eventLog());
		set(f.sales, SalesHeaderService.class, "paymentMethodRepository", methodRepository);
		set(f.sales, SalesHeaderService.class, "returnVoucherService", vouchers);
		set(f.sales, SalesHeaderService.class, "loyaltyService", loyaltyService);
		set(f.sales, SalesHeaderService.class, "loyaltyMemberRepository", loyalty.memberRepository());
		set(f.sales, SalesHeaderService.class, "tillEvents", tillEvents);
		set(f.sales, SalesHeaderService.class, "paymentService", new PaymentService() {
			@Override
			public Payment save(Payment payment) {
				payment.roundAmounts();
				if (payment.getId() == null) {
					payment.setId(nextId++);
					writesInTransaction.add(TransactionSynchronizationManager.isActualTransactionActive());
				}
				if (savedPayments.stream().noneMatch(p -> p == payment)) {
					savedPayments.add(payment);
				}
				return payment;
			}
		});
		set(f.sales, SalesHeaderService.class, "sessionExportService",
				new SessionExportService(null, null, null, null, null, null, null, null, null, null) {
					@Override
					public void createPaymentHeadersAndLinesAsync(List<Payment> payments, SalesHeader salesHeader) {
						exports.add(salesHeader.getSalesNumber() + (transactions != null
								? " after " + transactions.commits + " commit(s)" : ""));
					}
				});

		// The return: the real service over the fixture's tickets, stock and settings
		returns = new ReturnHeaderService();
		set(returns, ReturnHeaderService.class, "tillRightsGuard", typeGuard);
		set(returns, ReturnHeaderService.class, "scannedTicketPaymentRepository", scannedTickets);
		set(returns, _BaseService.class, "currentUserProvider", user);
		set(returns, ReturnHeaderService.class, "loyaltyService", loyaltyService);
		set(returns, ReturnHeaderService.class, "generalSetupRepository", setup);
		set(returns, ReturnHeaderService.class, "quantityPolicy", readField(f.sales, "quantityPolicy"));
		set(returns, ReturnHeaderService.class, "tillEvents", tillEvents);
		set(returns, ReturnHeaderService.class, "cashierSessionRepository", proxy(CashierSessionRepository.class,
				(m, args) -> "findByCashierAndStatus".equals(m) ? Optional.of(f.session) : UNHANDLED));
		set(returns, ReturnHeaderService.class, "salesHeaderRepository", proxy(SalesHeaderRepository.class,
				(m, args) -> "findBySalesNumber".equals(m) ? f.headers.values().stream()
						.filter(h -> args[0].equals(h.getSalesNumber())).findFirst() : UNHANDLED));
		set(returns, ReturnHeaderService.class, "salesLineRepository", proxy(SalesLineRepository.class,
				(m, args) -> "findBySalesHeader".equals(m) ? f.linesOf((SalesHeader) args[0]) : UNHANDLED));
		set(returns, ReturnHeaderService.class, "returnHeaderRepository", proxy(ReturnHeaderRepository.class, (m, args) -> {
			switch (m) {
				case "save": {
					ReturnHeader h = (ReturnHeader) args[0];
					h.roundAmounts();
					if (h.getId() == null) {
						h.setId(nextId++);
						writesInTransaction.add(TransactionSynchronizationManager.isActualTransactionActive());
					}
					if (savedReturns.stream().noneMatch(r -> r == h)) {
						savedReturns.add(h);
					}
					return h;
				}
				case "findAllByOriginalSalesHeader":
					return savedReturns.stream().filter(r -> r.getOriginalSalesHeader() == args[0])
							.collect(Collectors.toList());
				case "count":
					return (long) savedReturns.size();
				default:
					return UNHANDLED;
			}
		}));
		set(returns, ReturnHeaderService.class, "returnLineRepository", proxy(ReturnLineRepository.class, (m, args) -> {
			switch (m) {
				case "save": {
					ReturnLine l = (ReturnLine) args[0];
					if (l.getId() == null) {
						l.setId(nextId++);
					}
					savedReturnLines.add(l);
					return l;
				}
				case "findByReturnHeader":
					return savedReturnLines.stream().filter(l -> l.getReturnHeader() == args[0]).collect(Collectors.toList());
				default:
					return UNHANDLED;
			}
		}));
		set(returns, ReturnHeaderService.class, "returnVoucherRepository", voucherRepository);
		set(returns, ReturnHeaderService.class, "stockService", readField(f.sales, "stockService"));
		set(returns, ReturnHeaderService.class, "stockMovementService", f.stock.stockMovementService());

		exchange = new ExchangeService();
		set(exchange, ExchangeService.class, "returnHeaderService", returns);
		set(exchange, ExchangeService.class, "salesHeaderService", f.sales);
		set(exchange, ExchangeService.class, "returnVoucherService", vouchers);
		set(exchange, ExchangeService.class, "paymentMethodRepository", methodRepository);
		set(exchange, ExchangeService.class, "tillEvents", tillEvents);
		set(exchange, ExchangeService.class, "tillRightsGuard", typeGuard);

		a = f.item("A", 100.0);
	}

	private static Object readField(Object target, String name) throws Exception {
		java.lang.reflect.Field field = SalesHeaderService.class.getDeclaredField(name);
		field.setAccessible(true);
		return field.get(target);
	}

	private List<Payment> paymentsOf(SalesHeader sale) {
		return savedPayments.stream().filter(p -> p.getSalesHeader() == sale).collect(Collectors.toList());
	}

	// ─── Data ──────────────────────────────────────────────────────

	/** The ticket given back: one item A of 100 TND paid in cash, the member's if one is given. */
	private SalesHeader original(LoyaltyMember member) throws Exception {
		ProcessSaleRequestDTO request = f.request(SaleFixture.line(a, "1"));
		if (member != null) {
			request.setLoyaltyMemberId(member.getId());
		}
		SalesHeader sale = f.sales.processCompleteSale(request, f.cashier);
		sale.setSalesNumber(sale.getSalesNumber() + "-" + sale.getId()); // the fixture numbers every ticket alike
		exports.clear();
		log.rows.clear();
		writesInTransaction.clear();
		return sale;
	}

	/** The exchange of the original's line A against new items; payments the customer's (none: the credit covers). */
	private ExchangeRequestDTO request(SalesHeader original, List<ProcessSaleRequestDTO.PaymentDTO> customerPays,
			Item... newItems) {
		ProcessReturnRequestDTO ret = new ProcessReturnRequestDTO();
		ret.setTicketNumber(original.getSalesNumber());
		ret.setReturnType(ReturnType.SIMPLE_RETURN); // not read: an exchange's return is a voucher return
		ProcessReturnRequestDTO.ReturnLineDTO line = new ProcessReturnRequestDTO.ReturnLineDTO();
		line.setSalesLineId(f.linesOf(original).get(0).getId());
		line.setQuantity(BigDecimal.ONE);
		ret.setReturnLines(new ArrayList<>(Arrays.asList(line)));
		ProcessSaleRequestDTO.SaleLineDTO[] lines = new ProcessSaleRequestDTO.SaleLineDTO[newItems.length];
		for (int i = 0; i < newItems.length; i++) {
			lines[i] = SaleFixture.line(newItems[i], "1");
		}
		ProcessSaleRequestDTO sale = f.request(lines);
		sale.setPayments(new ArrayList<>(customerPays));
		ExchangeRequestDTO request = new ExchangeRequestDTO();
		request.setReturnRequest(ret);
		request.setSaleRequest(sale);
		return request;
	}

	private static ProcessSaleRequestDTO.PaymentDTO pays(long methodId, double amount) {
		ProcessSaleRequestDTO.PaymentDTO payment = new ProcessSaleRequestDTO.PaymentDTO();
		payment.setPaymentMethodId(methodId);
		payment.setAmount(amount);
		return payment;
	}

	private static List<ProcessSaleRequestDTO.PaymentDTO> none() {
		return new ArrayList<>();
	}

	private Payment creditPayment(SalesHeader sale) {
		return paymentsOf(sale).stream().filter(p -> p.getPaymentMethod() == voucherMethod).findFirst().orElse(null);
	}

	// ─── 3.11.0, a promotion's extra percentage ("Remise supplémentaire") ─────────────

	/** A line the till sends for a promotion with an extra: its one discount in money, the percentage when it is one. */
	private ProcessSaleRequestDTO.SaleLineDTO withExtra(Item item, String quantity, double discount, Double percentage) {
		ProcessSaleRequestDTO.SaleLineDTO line = SaleFixture.line(item, quantity);
		double net = line.getLineTotalIncludingVat() - discount;
		line.setDiscountPercentage(percentage);
		line.setDiscountAmount(discount);
		line.setLineTotalIncludingVat(net);
		line.setLineTotal(net / 1.19);
		line.setVatAmount(net - net / 1.19);
		line.setDiscountSource("PROMOTION");
		line.setPromotionId(80L);
		line.setPromotionExtraPercentage(20.0);
		return line;
	}

	private ReturnHeader giveBackOne(SalesHeader sale) throws Exception {
		ProcessReturnRequestDTO request = new ProcessReturnRequestDTO();
		request.setTicketNumber(sale.getSalesNumber());
		request.setReturnType(ReturnType.RETURN_VOUCHER);
		ProcessReturnRequestDTO.ReturnLineDTO line = new ProcessReturnRequestDTO.ReturnLineDTO();
		line.setSalesLineId(f.linesOf(sale).get(0).getId());
		line.setQuantity(BigDecimal.ONE);
		request.setReturnLines(new ArrayList<>(Arrays.asList(line)));
		return returns.processReturn(request, f.cashier);
	}

	@Test
	@DisplayName("3.11.0: a return gives back what was paid: 100 at 50 % then 20 % is 40; two pieces at 30 then 20 %, 136"
			+ " paid: 68 each")
	void extraGivenBack() throws Exception {
		com.digithink.zsretail.core.model.Promotion p = f.promotion(80, "EXTRA");
		p.setBenefitType(com.digithink.zsretail.core.model.enumeration.PromotionBenefitType.PERCENTAGE_DISCOUNT);
		p.setDiscountPercentage(50.0);
		SalesHeader sale = f.sales.processCompleteSale(f.request(withExtra(a, "1", 60.0, 60.0)), f.cashier);
		assertEquals(10.0, f.linesOf(sale).get(0).getPromotionExtraAmount());
		assertEquals(40.0, giveBackOne(sale).getTotalReturnAmount(), 1e-9);

		p.setBenefitType(com.digithink.zsretail.core.model.enumeration.PromotionBenefitType.FIXED_DISCOUNT);
		p.setDiscountPercentage(null);
		p.setDiscountAmount(30.0);
		SalesHeader two = f.sales.processCompleteSale(f.request(withExtra(a, "2", 64.0, null)), f.cashier);
		two.setSalesNumber("TWO");
		assertEquals(34.0, f.linesOf(two).get(0).getPromotionExtraAmount());
		assertEquals(68.0, giveBackOne(two).getTotalReturnAmount(), 1e-9);
		assertEquals(68.0, giveBackOne(two).getTotalReturnAmount(), 1e-9);
	}

	@Test
	@DisplayName("3.12.0, topic 3: a piece of a progressive line given back: its share of the line, as any line with an amount: 4 x 100"
			+ " paid 320 give back 80 each; 100 + 80 + 60 + 50 paid 244: the 50 gives back its 30, the 100 its 100")
	void progressiveGivenBack() throws Exception {
		com.digithink.zsretail.core.model.Promotion p = f.promotion(80, "PROG");
		p.setBenefitType(com.digithink.zsretail.core.model.enumeration.PromotionBenefitType.PROGRESSIVE_DISCOUNT);
		p.setProgressiveSteps("2:10;3:30;4:40");
		SalesHeader one = f.sales.processCompleteSale(f.request(progressive(a, "4", 80.0)), f.cashier);
		one.setSalesNumber("ONE");
		assertEquals(320.0, one.getTotalAmount(), 1e-9);
		for (int piece = 0; piece < 4; piece++) {
			assertEquals(80.0, giveBack(one, 0).getTotalReturnAmount(), 1e-9);
		}

		SalesHeader four = f.sales.processCompleteSale(f.request(SaleFixture.line(a, "1"), progressive(f.item("B80", 80.0), "1", 8.0),
				progressive(f.item("C60", 60.0), "1", 18.0), progressive(f.item("D50", 50.0), "1", 20.0)), f.cashier);
		four.setSalesNumber("FOUR");
		assertEquals(244.0, four.getTotalAmount(), 1e-9);
		assertEquals(30.0, giveBack(four, 3).getTotalReturnAmount(), 1e-9);
		assertEquals(100.0, giveBack(four, 0).getTotalReturnAmount(), 1e-9, "the dearest piece: the three kept cost 144, 169 bought alone");
	}

	@Test
	@DisplayName("3 x 60 on one line, \"2 of A, one A at -50 %\", pays 150: 2 of the 3 pieces given back or exchanged ask RETURN_WITH_GIFT"
			+ " (the reduced piece may be the one kept); the 3 pieces, or the ones left, do not")
	void partOfTheLineOfAPercentageGift() throws Exception {
		com.digithink.zsretail.core.model.Promotion offer = f.promotion(80, "2A-A");
		offer.setBenefitType(com.digithink.zsretail.core.model.enumeration.PromotionBenefitType.PERCENTAGE_DISCOUNT);
		offer.setDiscountPercentage(50.0);
		Item sixty = f.item("A60", 60.0);
		SalesHeader ticket = f.sales.processCompleteSale(f.request(progressive(sixty, "3", 30.0)), f.cashier);
		ticket.setSalesNumber("HALF");
		SalesHeader whole = f.sales.processCompleteSale(f.request(progressive(sixty, "3", 30.0)), f.cashier);
		whole.setSalesNumber("WHOLE");
		assertEquals(150.0, ticket.getTotalAmount(), 1e-9);
		offer.setPromotionType(com.digithink.zsretail.core.model.enumeration.PromotionType.LINKED_OFFER);
		refuseGift = true;
		assertEquals(com.digithink.zsretail.core.model.enumeration.BadgePermission.RETURN_WITH_GIFT,
				assertThrows(com.digithink.zsretail.store.exception.TillRightRequiredException.class, () -> giveBack(ticket, 0, "2")).getAction());
		ExchangeRequestDTO swap = request(ticket, none(), sixty);
		assertEquals(com.digithink.zsretail.core.model.enumeration.BadgePermission.RETURN_WITH_GIFT,
				assertThrows(com.digithink.zsretail.store.exception.TillRightRequiredException.class,
						() -> exchange.exchange(swap, f.cashier)).getAction(), "one piece exchanged");
		refuseGift = false;
		giftsAsked.clear();
		assertEquals(100.0, giveBack(ticket, 0, "2").getTotalReturnAmount(), 1e-9);
		assertEquals(Arrays.asList("RETURN of HALF"), giftsAsked);
		giftsAsked.clear();
		assertEquals(50.0, giveBack(ticket, 0, "1").getTotalReturnAmount(), 1e-9);
		assertEquals(Arrays.asList(), giftsAsked, "the pieces left: nothing kept");
		giveBack(whole, 0, "3");
		assertEquals(Arrays.asList(), giftsAsked, "the whole line");
	}

	@Test
	@DisplayName("3.12.0, the linked offers: on a ticket that holds a gift, the return or the exchange of another line asks"
			+ " RETURN_WITH_GIFT while the gift is not returned; the gift alone, with it, or after it: nothing more; refused: nothing written")
	void returnWithGift() throws Exception {
		com.digithink.zsretail.core.model.Promotion offer = f.promotion(80, "A-B");
		Item b = f.item("B50", 50.0);
		// the gift at a percentage: 2 pieces of B, one amount for the line under the offer
		SalesHeader ticket = f.sales.processCompleteSale(f.request(SaleFixture.line(a, "2"), progressive(b, "2", 25.0)), f.cashier);
		ticket.setSalesNumber("GIFT");
		offer.setPromotionType(com.digithink.zsretail.core.model.enumeration.PromotionType.LINKED_OFFER);
		String ref = "RETURN of GIFT";

		giveBack(ticket, 0);
		assertEquals(Arrays.asList(ref), giftsAsked, "another line, the gift's line not wholly returned");
		refuseGift = true;
		int returnsBefore = savedReturns.size();
		assertEquals(com.digithink.zsretail.core.model.enumeration.BadgePermission.RETURN_WITH_GIFT,
				assertThrows(com.digithink.zsretail.store.exception.TillRightRequiredException.class, () -> giveBack(ticket, 0)).getAction());
		assertEquals(returnsBefore, savedReturns.size(), "nothing written");
		ExchangeRequestDTO swap = request(ticket, none(), b);
		int tickets = f.headers.size();
		assertEquals(com.digithink.zsretail.core.model.enumeration.BadgePermission.RETURN_WITH_GIFT,
				assertThrows(com.digithink.zsretail.store.exception.TillRightRequiredException.class,
						() -> exchange.exchange(swap, f.cashier)).getAction(), "the same for an exchange");
		assertEquals(tickets, f.headers.size());
		assertEquals(Arrays.asList(ref, ref, ref), giftsAsked);
		giftsAsked.clear();
		giveBack(ticket, 1, "2");
		assertEquals(Arrays.asList(), giftsAsked, "the gift's line alone, whole");
		giveBack(ticket, 0);
		assertEquals(Arrays.asList(), giftsAsked, "the gift is returned: any return");

		// a free gift: its free line under the offer; the paid piece of the same item is another line
		refuseGift = false;
		ProcessSaleRequestDTO.SaleLineDTO withFree = SaleFixture.line(b, "1");
		withFree.setFreeQuantity(1);
		withFree.setFreePromotionId(80L);
		SalesHeader free = f.sales.processCompleteSale(f.request(SaleFixture.line(a, "2"), withFree), f.cashier);
		free.setSalesNumber("FREE");
		assertEquals(3, f.linesOf(free).size());
		giveBack(free, 1);
		assertEquals(Arrays.asList("RETURN of FREE"), giftsAsked);
		ProcessReturnRequestDTO both = new ProcessReturnRequestDTO();
		both.setTicketNumber("FREE");
		both.setReturnType(ReturnType.RETURN_VOUCHER);
		both.setReturnLines(new ArrayList<>());
		for (int index : new int[] { 0, 2 }) {
			ProcessReturnRequestDTO.ReturnLineDTO line = new ProcessReturnRequestDTO.ReturnLineDTO();
			line.setSalesLineId(f.linesOf(free).get(index).getId());
			line.setQuantity(BigDecimal.ONE);
			both.getReturnLines().add(line);
		}
		giftsAsked.clear();
		returns.processReturn(both, f.cashier);
		assertEquals(Arrays.asList(), giftsAsked, "the gift in the same return");

		// a ticket with a promotion that is no linked offer: never asked
		f.promotion(81, "PLAIN");
		ProcessSaleRequestDTO.SaleLineDTO plain = progressive(b, "2", 25.0);
		plain.setPromotionId(81L);
		SalesHeader other = f.sales.processCompleteSale(f.request(SaleFixture.line(a, "2"), plain), f.cashier);
		other.setSalesNumber("PLAIN");
		giveBack(other, 0);
		assertEquals(Arrays.asList(), giftsAsked);
	}

	/** A line the till sends for a progressive promotion: one amount, no percentage. */
	private ProcessSaleRequestDTO.SaleLineDTO progressive(Item item, String quantity, double discount) {
		ProcessSaleRequestDTO.SaleLineDTO line = withExtra(item, quantity, discount, null);
		line.setPromotionExtraPercentage(null);
		return line;
	}

	private ReturnHeader giveBack(SalesHeader sale, int index) throws Exception {
		return giveBack(sale, index, "1");
	}

	private ReturnHeader giveBack(SalesHeader sale, int index, String quantity) throws Exception {
		ProcessReturnRequestDTO request = new ProcessReturnRequestDTO();
		request.setTicketNumber(sale.getSalesNumber());
		request.setReturnType(ReturnType.RETURN_VOUCHER);
		ProcessReturnRequestDTO.ReturnLineDTO line = new ProcessReturnRequestDTO.ReturnLineDTO();
		line.setSalesLineId(f.linesOf(sale).get(index).getId());
		line.setQuantity(new BigDecimal(quantity));
		request.setReturnLines(new ArrayList<>(Arrays.asList(line)));
		return returns.processReturn(request, f.cashier);
	}

	@Test
	@DisplayName("3.11.0: an exchange: the new ticket's line keeps its extra, as a sale's")
	void extraInAnExchange() throws Exception {
		com.digithink.zsretail.core.model.Promotion p = f.promotion(80, "EXTRA");
		p.setBenefitType(com.digithink.zsretail.core.model.enumeration.PromotionBenefitType.PERCENTAGE_DISCOUNT);
		p.setDiscountPercentage(50.0);
		SalesHeader original = original(null);
		Item b = f.item("B", 250.0);
		ExchangeRequestDTO request = request(original, none(), b);
		ProcessSaleRequestDTO sale = f.request(withExtra(b, "1", 150.0, 60.0));
		sale.setPayments(new ArrayList<>());
		request.setSaleRequest(sale);
		com.digithink.zsretail.core.model.SalesLine line = f.linesOf(exchange.exchange(request, f.cashier).getSale()).get(0);
		assertEquals(20.0, line.getPromotionExtraPercentage());
		assertEquals(25.0, line.getPromotionExtraAmount());
		assertEquals(100.0, line.getLineTotalIncludingVat(), 1e-9);
	}

	// ─── The three amounts ─────────────────────────────────────────

	@Test
	@DisplayName("Credit 100, new ticket 100: the voucher pays it all, used up; the return and the ticket name each other")
	void creditEqualsTicket() throws Exception {
		SalesHeader original = original(null);
		Item b = f.item("B", 100.0);
		ExchangeService.Result result = exchange.exchange(request(original, none(), b), f.cashier);

		ReturnHeader ret = result.getReturnHeader();
		SalesHeader sale = result.getSale();
		assertEquals(ReturnType.RETURN_VOUCHER, ret.getReturnType(), "the type of a voucher return: ERP, closing, X / Z");
		assertEquals(100.0, result.getCredit(), 1e-9);
		assertEquals(100.0, result.getCreditUsed(), 1e-9);
		assertEquals(0.0, result.getDifferencePaid(), 1e-9);
		assertEquals(0.0, result.getRest(), 1e-9);
		assertEquals(ExchangeService.RestMode.NONE, result.getRestMode());
		assertEquals(sale.getId(), ret.getExchangeSalesHeaderId());
		assertEquals(ret.getId(), sale.getExchangeReturnId());
		assertNull(original.getExchangeReturnId(), "the ticket given back is not marked");

		ReturnVoucher voucher = result.getVoucher();
		assertSame(voucher, ret.getReturnVoucher());
		assertEquals(100.0, voucher.getVoucherAmount(), 1e-9);
		assertEquals(100.0, voucher.getUsedAmount(), 1e-9);
		assertEquals(TransactionStatus.COMPLETED, voucher.getStatus());
		assertNull(voucher.getForfeitedAmount());

		List<Payment> paid = paymentsOf(sale);
		assertEquals(1, paid.size());
		assertEquals(voucher.getVoucherNumber(), paid.get(0).getPaymentReference());
		assertEquals(Boolean.TRUE, paid.get(0).getExchangeCredit());
		assertEquals(0.0, sale.getChangeAmount(), 1e-9);

		// The goods: A back in stock (a voucher return's movement), B sold
		assertEquals(1, f.stock.movements(StockMovementType.CUSTOMER_RETURN_VOUCHER).size());
		assertEquals(100, f.stock.stockOf("A"), "sold 1 then given back: 100 again");
		assertEquals(99, f.stock.stockOf("B"));
	}

	@Test
	@DisplayName("Credit 100, new ticket 130: the voucher pays 100, the customer the 30 left (a card), never money back")
	void ticketBiggerThanCredit() throws Exception {
		SalesHeader original = original(null);
		Item c = f.item("C", 130.0);
		ExchangeService.Result result = exchange.exchange(request(original,
				new ArrayList<>(Arrays.asList(pays(CARD_METHOD_ID, 30.0))), c), f.cashier);

		assertEquals(100.0, result.getCreditUsed(), 1e-9);
		assertEquals(30.0, result.getDifferencePaid(), 1e-9);
		assertEquals(ExchangeService.RestMode.NONE, result.getRestMode());
		List<Payment> paid = paymentsOf(result.getSale());
		assertEquals(Arrays.asList(voucherMethod, card), paid.stream().map(Payment::getPaymentMethod).collect(Collectors.toList()));
		assertEquals(Arrays.asList(100.0, 30.0), paid.stream().map(Payment::getTotalAmount).collect(Collectors.toList()));
		assertEquals(Boolean.TRUE, paid.get(0).getExchangeCredit(), "always the ticket's first payment: the head office's"
				+ " copies carry no mark and are read so (HoTicketRepository.exchangeCreditsBySession)");
		assertNull(paid.get(1).getExchangeCredit(), "the customer's payment is not the credit");
		assertEquals(130.0, result.getSale().getPaidAmount(), 1e-9);
		assertEquals(TransactionStatus.COMPLETED, result.getVoucher().getStatus());

		// The difference not covered: the sale's own refusal, as at a normal sale
		SalesHeader again = original(null);
		assertThrows(IllegalArgumentException.class, () -> exchange.exchange(request(again,
				new ArrayList<>(Arrays.asList(pays(CARD_METHOD_ID, 10.0))), c), f.cashier));
	}

	@Test
	@DisplayName("Credit 100, new ticket 70, the voucher allowed: the 30 left stay on the voucher, a real voucher")
	void restKeptAsVoucher() throws Exception {
		SalesHeader original = original(null);
		Item d = f.item("D", 70.0);
		ExchangeService.Result result = exchange.exchange(request(original, none(), d), f.cashier);

		assertEquals(70.0, result.getCreditUsed(), 1e-9);
		assertEquals(0.0, result.getDifferencePaid(), 1e-9);
		assertEquals(30.0, result.getRest(), 1e-9);
		assertEquals(ExchangeService.RestMode.KEPT_AS_VOUCHER, result.getRestMode());
		ReturnVoucher voucher = result.getVoucher();
		assertEquals(70.0, voucher.getUsedAmount(), 1e-9);
		assertEquals(TransactionStatus.PENDING, voucher.getStatus(), "still to use");
		assertNull(voucher.getForfeitedAmount());
		assertTrue(vouchers.isVoucherValid(voucher));
		assertEquals(30.0, vouchers.getRemainingAmount(voucher), 1e-9);
		assertEquals(70.0, creditPayment(result.getSale()).getTotalAmount(), 1e-9);
		assertTrue(log.only("EXCHANGE_DONE").getDetails().contains("reste 30,000 gardé en bon de retour "
				+ voucher.getVoucherNumber()), log.only("EXCHANGE_DONE").getDetails());
	}

	@Test
	@DisplayName("Credit 100, new ticket 70, the voucher not allowed: refused until confirmed, then the 30 given up, closed")
	void restForfeited() throws Exception {
		f.settings.put(ReturnSettings.VOUCHER, "false");
		SalesHeader original = original(null);
		Item d = f.item("D", 70.0);

		ExchangeRefusal refused = assertThrows(ExchangeRefusal.class,
				() -> exchange.exchange(request(original, none(), d), f.cashier));
		assertEquals(ExchangeRefusal.FORFEIT_NOT_CONFIRMED, refused.getCode());
		assertEquals(409, refused.getStatus());
		assertEquals(30.0, refused.getParams().get("amount"));
		assertEquals(100.0, refused.getParams().get("credit"));
		assertEquals(70.0, refused.getParams().get("total"));
		assertEquals(1, f.headers.size(), "refused before the sale: no new ticket (the return rolls back with it)");
		assertEquals(100, f.stock.stockOf("D"), "D not sold");

		savedReturns.clear();
		savedReturnLines.clear();
		savedVouchers.clear();
		ExchangeRequestDTO confirmed = request(original, none(), d);
		confirmed.setForfeitConfirmed(true);
		ExchangeService.Result result = exchange.exchange(confirmed, f.cashier);
		assertEquals(ExchangeService.RestMode.FORFEITED, result.getRestMode());
		assertEquals(30.0, result.getRest(), 1e-9);
		ReturnVoucher voucher = result.getVoucher();
		assertEquals(30.0, voucher.getForfeitedAmount(), 1e-9);
		assertEquals(70.0, voucher.getUsedAmount(), 1e-9);
		assertEquals(100.0, voucher.getVoucherAmount(), 1e-9, "voucher = used + given up");
		assertEquals(TransactionStatus.COMPLETED, voucher.getStatus());
		assertFalse(vouchers.isVoucherValid(voucher));
		assertEquals(0.0, vouchers.getRemainingAmount(voucher), 1e-9);
		assertTrue(log.only("EXCHANGE_DONE").getDetails().contains("reste 30,000 abandonné par le client"),
				log.only("EXCHANGE_DONE").getDetails());
	}

	@Test
	@DisplayName("The rest is 0 with the voucher off: no confirmation asked; the credit covering the ticket takes no payment")
	void noRestNoConfirmation() throws Exception {
		f.settings.put(ReturnSettings.VOUCHER, "false");
		SalesHeader original = original(null);
		Item b = f.item("B", 100.0);
		assertEquals(ExchangeService.RestMode.NONE, exchange.exchange(request(original, none(), b), f.cashier).getRestMode());

		SalesHeader again = original(null);
		ExchangeRefusal refused = assertThrows(ExchangeRefusal.class, () -> exchange.exchange(request(again,
				new ArrayList<>(Arrays.asList(pays(SaleFixture.CASH_METHOD_ID, 20.0))), b), f.cashier));
		assertEquals(ExchangeRefusal.PAYMENT_NOT_NEEDED, refused.getCode());
		assertEquals(400, refused.getStatus());
	}

	@Test
	@DisplayName("3.9.1: ISSUE_RETURN_VOUCHER only for a rest kept as a voucher, before the new ticket; no rest, a rest given up:"
			+ " MAKE_RETURN alone; a plain return: the right of its type")
	void voucherRightForTheRest() throws Exception {
		Item b = f.item("B", 100.0);
		Item c = f.item("C", 130.0);
		Item d = f.item("D", 70.0);
		exchange.exchange(request(original(null), none(), b), f.cashier);
		exchange.exchange(request(original(null), new ArrayList<>(Arrays.asList(pays(CARD_METHOD_ID, 30.0))), c), f.cashier);
		f.settings.put(ReturnSettings.VOUCHER, "false");
		ExchangeRequestDTO givenUp = request(original(null), none(), d);
		givenUp.setForfeitConfirmed(true);
		exchange.exchange(givenUp, f.cashier);
		assertEquals(Arrays.asList(), typesAsked, "nothing given back to the customer: no extra right");

		f.settings.put(ReturnSettings.VOUCHER, "true");
		SalesHeader original = original(null);
		exchange.exchange(request(original, none(), d), f.cashier);
		assertEquals(Arrays.asList("ISSUE_RETURN_VOUCHER EXCHANGE of " + original.getSalesNumber()), typesAsked);

		refuseTypes = true;
		SalesHeader again = original(null);
		int tickets = f.headers.size();
		assertEquals(com.digithink.zsretail.core.model.enumeration.BadgePermission.ISSUE_RETURN_VOUCHER,
				assertThrows(com.digithink.zsretail.store.exception.TillRightRequiredException.class,
						() -> exchange.exchange(request(again, none(), d), f.cashier)).getAction());
		assertEquals(tickets, f.headers.size(), "refused before the new ticket (the return rolls back with it)");

		refuseTypes = false;
		typesAsked.clear();
		f.settings.put("ENABLE_SIMPLE_RETURN", "true");
		for (ReturnType type : new ReturnType[] { ReturnType.SIMPLE_RETURN, ReturnType.RETURN_VOUCHER }) {
			ProcessReturnRequestDTO plain = request(original(null), none(), d).getReturnRequest();
			plain.setReturnType(type);
			returns.processReturn(plain, f.cashier);
		}
		assertEquals(Arrays.asList("CASH_REFUND", "ISSUE_RETURN_VOUCHER"),
				typesAsked.stream().map(asked -> asked.split(" ")[0]).collect(Collectors.toList()));
	}

	// ─── Loyalty, events, export ───────────────────────────────────

	@Test
	@DisplayName("Loyalty: the new ticket takes the member of the ticket given back; the credit earns though its method gives"
			+ " no points")
	void loyalty() throws Exception {
		LoyaltyMember member = loyalty.member("FID-1", "Sami", "Ben Ali", "20000000", true, null);
		member.setLoyaltyPoints(0);
		SalesHeader original = original(member);
		assertEquals(100, member.getLoyaltyPoints().intValue(), "100 TND in cash: 100 points");

		Item c = f.item("C", 130.0);
		ExchangeRequestDTO request = request(original, new ArrayList<>(Arrays.asList(pays(CARD_METHOD_ID, 30.0))), c);
		LoyaltyMember other = loyalty.member("FID-2", "Autre", "Membre", "20000001", true, null);
		request.getSaleRequest().setLoyaltyMemberId(other.getId()); // not read
		ExchangeService.Result result = exchange.exchange(request, f.cashier);

		assertSame(member, result.getSale().getLoyaltyMember());
		assertEquals(130, result.getSale().getLoyaltyPointsEarned().intValue(), "100 credit + 30 card: 130 points");
		assertEquals(130, member.getLoyaltyPoints().intValue(), "100 - 100 (the goods given back) + 130");
		assertEquals(0, other.getLoyaltyPoints() == null ? 0 : other.getLoyaltyPoints().intValue());

		// A ticket given back without a member: the new ticket has none, whatever the request says
		SalesHeader anonymous = original(null);
		ExchangeRequestDTO without = request(anonymous, none(), f.item("B", 100.0));
		without.getSaleRequest().setLoyaltyMemberId(other.getId());
		assertNull(exchange.exchange(without, f.cashier).getSale().getLoyaltyMember());
	}

	@Test
	@DisplayName("3.10.0, B4: the new ticket's member price is the original ticket's member's, whatever the request says; not"
			+ " its price any more: refused, as at a sale; a return of goods sold at a member price is unchanged")
	void memberPrice() throws Exception {
		LoyaltyMember member = loyalty.member("FID-1", "Sami", "Ben Ali", "20000000", true, null);
		PromotionEngineFixture engine = new PromotionEngineFixture();
		com.digithink.zsretail.core.model.Promotion m10 = engine.percent("M10",
				com.digithink.zsretail.core.model.enumeration.PromotionScope.ALL_ITEMS, 10.0);
		m10.setId(70L);
		m10.setMemberOnly(true);
		f.promotions.put(70L, m10);
		MemberPromotions members = new MemberPromotions(id -> member.getId().equals(id) ? member : null, () -> null, () -> true);
		engine.inject("memberPromotions", members);
		engine.inject("customerRepository", proxy(CustomerRepository.class,
				(m, args) -> "findById".equals(m) ? Optional.of(f.customer) : UNHANDLED));
		set(f.sales, SalesHeaderService.class, "memberSaleCheck", new MemberSaleCheck(
				proxy(com.digithink.zsretail.core.repository.PromotionRepository.class, (m, args) -> "findById".equals(m)
						? Optional.ofNullable(f.promotions.get(args[0])) : UNHANDLED),
				members, engine.engine, proxy(SalesLineRepository.class, (m, args) -> UNHANDLED)));
		Item b = f.item("B", 100.0);
		engine.items.put(b.getId(), b);

		SalesHeader original = original(member);
		ExchangeRequestDTO right = request(original, none(), b);
		right.getSaleRequest().getLines().set(0, SaleFixture.promoted(b, "1", 70, 10));
		right.getSaleRequest().setTotalAmount(90.0);
		right.getSaleRequest().setLoyaltyMemberId(null); // not read
		ExchangeService.Result done = exchange.exchange(right, f.cashier);
		assertSame(member, done.getSale().getLoyaltyMember());
		assertSame(m10, f.linesOf(done.getSale()).get(0).getPromotion());

		SalesHeader second = original(member);
		ExchangeRequestDTO wrong = request(second, none(), b);
		wrong.getSaleRequest().getLines().set(0, SaleFixture.promoted(b, "1", 70, 20));
		assertEquals(MemberSaleCheck.PRICE_CHANGED, assertThrows(com.digithink.zsretail.store.exception.MemberSaleRefusal.class,
				() -> exchange.exchange(wrong, f.cashier)).getCode());
		savedReturns.clear();

		// 3.12.0: a promo code typed that no line carries reaches the check with the exchange's sale
		Item c = f.item("C", 50.0);
		engine.items.put(c.getId(), c);
		com.digithink.zsretail.core.model.Promotion code20 = engine.percent("CODE20",
				com.digithink.zsretail.core.model.enumeration.PromotionScope.ITEM, 20.0);
		code20.setItem(b);
		code20.setRequiresCode(true);
		engine.free("2+1", com.digithink.zsretail.core.model.enumeration.PromotionScope.ALL_ITEMS, 2, 1);
		m10.setDiscountPercentage(30.0);
		ExchangeRequestDTO coded = request(original(member), new ArrayList<>(java.util.Arrays.asList(
				pays(SaleFixture.CASH_METHOD_ID, 145.0))), b, c);
		coded.getSaleRequest().getLines().set(0, SaleFixture.promoted(b, "3", 70, 30));
		coded.getSaleRequest().getLines().set(1, SaleFixture.promoted(c, "1", 70, 30));
		coded.getSaleRequest().setTotalAmount(245.0);
		coded.getSaleRequest().setAppliedCodes(java.util.Arrays.asList("CODE20"));
		assertEquals(245.0, exchange.exchange(coded, f.cashier).getSale().getTotalAmount(), 1e-9);
		savedReturns.clear();

		SalesHeader anonymous = original(null);
		ExchangeRequestDTO none = request(anonymous, none(), b);
		none.getSaleRequest().getLines().set(0, SaleFixture.promoted(b, "1", 70, 10));
		none.getSaleRequest().setLoyaltyMemberId(member.getId());
		assertEquals("NO_MEMBER", assertThrows(com.digithink.zsretail.store.exception.MemberSaleRefusal.class,
				() -> exchange.exchange(none, f.cashier)).getParams().get("reason"));

		// The goods sold at the member price given back once the member is deactivated: what was paid, as before
		member.setActive(false);
		SalesHeader sold = done.getSale();
		sold.setSalesNumber(sold.getSalesNumber() + "-X");
		f.settings.put("ENABLE_SIMPLE_RETURN", "true");
		ProcessReturnRequestDTO back = request(sold, none(), b).getReturnRequest();
		assertEquals(90.0, returns.processReturn(back, f.cashier).getTotalReturnAmount(), 1e-9);
	}

	@Test
	@DisplayName("3.12.0: the new item's discount stopped while the exchange was open: refused with its own code, no right asked;"
			+ " priced again it passes")
	void itemDiscountStopped() throws Exception {
		Item b = f.item("B", 100.0);
		InMemoryTillRights rights = new InMemoryTillRights();
		set(rights.guard, TillRightsGuard.class, "itemRepository", f.stock.itemRepository());
		set(rights.guard, TillRightsGuard.class, "pricingService", new com.digithink.zsretail.core.service.PricingService());
		set(f.sales, SalesHeaderService.class, "tillRightsGuard", rights.guard);
		SalesHeader original = original(null);
		ExchangeRequestDTO request = request(original, none(), b);
		ProcessSaleRequestDTO.SaleLineDTO line = request.getSaleRequest().getLines().get(0);
		line.setDiscountPercentage(20.0);
		line.setDiscountSource("SALES_DISCOUNT");
		com.digithink.zsretail.store.exception.ItemDiscountChangedRefusal refusal = assertThrows(
				com.digithink.zsretail.store.exception.ItemDiscountChangedRefusal.class, () -> exchange.exchange(request, f.cashier));
		assertTrue(refusal.getParams().toString().contains("itemCode=B"), refusal.getParams().toString());
		savedReturns.clear();
		com.digithink.zsretail.store.controller.ExchangeAPI api = new com.digithink.zsretail.store.controller.ExchangeAPI();
		set(api, com.digithink.zsretail.store.controller.ExchangeAPI.class, "exchangeService", exchange);
		set(api, com.digithink.zsretail.store.controller.ExchangeAPI.class, "currentUserProvider",
				new com.digithink.zsretail.core.security.CurrentUserProvider() {
					@Override
					public com.digithink.zsretail.core.model.UserAccount getCurrentUser() {
						return f.cashier;
					}
				});
		ExchangeRequestDTO again = request(original, none(), b);
		again.getSaleRequest().getLines().set(0, line);
		org.springframework.http.ResponseEntity<?> answer = api.exchange(again); // POST /exchange, the real check behind it
		assertEquals(409, answer.getStatusCodeValue(), String.valueOf(answer.getBody()));
		assertEquals(refusal.body(), answer.getBody());
		savedReturns.clear();
		// the ERP's discounts used, B at 20 %: its percentage with a larger amount asks the right, the till's amount does not
		set(rights.guard, TillRightsGuard.class, "pricingService", new com.digithink.zsretail.core.service.PricingService() {
			@Override
			public boolean usesErpDiscounts() {
				return true;
			}

			@Override
			public com.digithink.zsretail.core.dto.PricingResult calculateItemPrice(Item item,
					com.digithink.zsretail.core.model.Customer customer, BigDecimal quantity, String center,
					com.digithink.zsretail.core.service.ItemDiscountsOfDay discounts) {
				return new com.digithink.zsretail.core.dto.PricingResult(100.0, false, 20.0, "SALES_DISCOUNT");
			}
		});
		ExchangeRequestDTO more = request(original, none(), b);
		ProcessSaleRequestDTO.SaleLineDTO byHand = more.getSaleRequest().getLines().get(0);
		byHand.setDiscountPercentage(20.0);
		byHand.setDiscountSource("SALES_DISCOUNT");
		byHand.setDiscountAmount(50.0);
		assertThrows(com.digithink.zsretail.store.exception.TillRightRequiredException.class,
				() -> exchange.exchange(more, f.cashier));
		savedReturns.clear();
		assertEquals(100.0, exchange.exchange(request(original, none(), b), f.cashier).getSale().getTotalAmount(), 1e-9);
		assertTrue(rights.log.isEmpty());
	}

	@Test
	@DisplayName("EXCHANGE_DONE (Notable) says it all; the return writes no RETURN_DONE; the sale its SALE_VALIDATED")
	void event() throws Exception {
		SalesHeader original = original(null);
		Item c = f.item("C", 130.0);
		ExchangeService.Result result = exchange.exchange(request(original,
				new ArrayList<>(Arrays.asList(pays(CARD_METHOD_ID, 30.0))), c), f.cashier);
		EventLogEntry row = log.only("EXCHANGE_DONE");
		assertEquals(100.0, row.getAmount(), 1e-9);
		assertEquals(String.valueOf(result.getReturnHeader().getId()), row.getSubjectId());
		String text = row.getDetails();
		assertTrue(text.contains("du ticket " + original.getSalesNumber()), text);
		assertTrue(text.contains("retour " + result.getReturnHeader().getReturnNumber() + " (avoir 100,000)"), text);
		assertTrue(text.contains("nouveau ticket " + result.getSale().getSalesNumber() + " (total 130,000)"), text);
		assertTrue(text.contains("différence payée 30,000"), text);
		assertFalse(text.contains("reste"), text);
		assertTrue(log.all("RETURN_DONE").isEmpty());
		assertEquals(1, log.all("SALE_VALIDATED").size());
	}

	@Test
	@DisplayName("A plain return still writes RETURN_DONE; a voucher return still needs the voucher allowed")
	void plainReturnUnchanged() throws Exception {
		SalesHeader original = original(null);
		ProcessReturnRequestDTO ret = request(original, none(), a).getReturnRequest();
		ret.setReturnType(ReturnType.RETURN_VOUCHER);
		f.settings.put(ReturnSettings.VOUCHER, "false");
		IllegalStateException refused = assertThrows(IllegalStateException.class, () -> returns.processReturn(ret, f.cashier));
		assertEquals(ReturnHeaderService.VOUCHER_NOT_ENABLED, refused.getMessage());
		f.settings.put(ReturnSettings.VOUCHER, "true");
		returns.processReturn(ret, f.cashier);
		assertEquals(1, log.all("RETURN_DONE").size());
		assertTrue(log.all("EXCHANGE_DONE").isEmpty());
	}

	@Test
	@DisplayName("Without a transaction (this test) the export starts at once, for the exchange's ticket only")
	void exportOutsideTransaction() throws Exception {
		SalesHeader original = original(null);
		ExchangeService.Result result = exchange.exchange(request(original, none(), f.item("B", 100.0)), f.cashier);
		assertEquals(Arrays.asList(result.getSale().getSalesNumber()), exports);
	}

	// ─── Part 1c: the customer, the conventions ────────────────────

	@Test
	@DisplayName("1c: the new ticket takes the original ticket's customer, the request's ignored, the selection on or off")
	void customerForced() throws Exception {
		SalesHeader original = original(null);
		SalesHeader second = original(null);
		com.digithink.zsretail.core.model.Customer theirs = new com.digithink.zsretail.core.model.Customer();
		theirs.setId(77L);
		theirs.setName("Client du ticket");
		original.setCustomer(theirs);

		ExchangeRequestDTO request = request(original, none(), f.item("B", 100.0));
		request.getSaleRequest().setCustomerId(SaleFixture.CUSTOMER_ID); // not read
		assertSame(theirs, exchange.exchange(request, f.cashier).getSale().getCustomer());

		// The customer selection off: no refusal for a customer other than the default one, the original's kept
		com.digithink.zsretail.core.config.ApplicationModeService modes = mock(
				com.digithink.zsretail.core.config.ApplicationModeService.class);
		when(modes.isPosCustomerSelectionEnabled()).thenReturn(false);
		set(f.sales, SalesHeaderService.class, "applicationModeService", modes);
		second.setCustomer(theirs);
		ExchangeRequestDTO again = request(second, none(), f.item("B", 100.0));
		again.getSaleRequest().setCustomerId(999L);
		assertSame(theirs, exchange.exchange(again, f.cashier).getSale().getCustomer());
	}

	@Test
	@DisplayName("1c: a convention accepting only the card: the credit passes, the customer's payment follows the rule")
	void conventionPaymentMethods() throws Exception {
		f.cash.setCode("CASH");
		SalesHeader original = original(null);
		SalesHeader covered = original(null);
		SalesHeader inCash = original(null);
		set(f.sales, SalesHeaderService.class, "conventionSaleCheck", new ConventionSaleCheck(null, null) {
			@Override
			public Result check(ProcessSaleRequestDTO request) {
				return new Result(1L, 901L, null, java.util.Collections.emptySet(), false);
			}
		});
		com.digithink.zsretail.core.convention.model.Convention staff = new com.digithink.zsretail.core.convention.model.Convention();
		staff.setId(1L);
		staff.setCode("ZEN-STAFF");
		staff.setName("Personnel ZEN");
		set(f.sales, SalesHeaderService.class, "conventionPaymentMethodCheck", new ConventionPaymentMethodCheck(
				proxy(com.digithink.zsretail.core.convention.repository.ConventionRepository.class, (m, args) -> {
					switch (m) {
						case "findAcceptedPaymentMethodCodes":
							return new ArrayList<>(Arrays.asList("CB"));
						case "findById":
							return Optional.of(staff);
						default:
							return UNHANDLED;
					}
				}), methodRepository));

		ExchangeService.Result paidByCard = exchange.exchange(request(original,
				new ArrayList<>(Arrays.asList(pays(CARD_METHOD_ID, 30.0))), f.item("C", 130.0)), f.cashier);
		assertEquals(30.0, paidByCard.getDifferencePaid(), 1e-9, "the credit (RETURN_VOUCHER) not judged, the card accepted");

		assertNotNull(exchange.exchange(request(covered, none(), f.item("B", 100.0)), f.cashier).getSale(),
				"the credit alone: nothing judged");

		com.digithink.zsretail.store.exception.ConventionSaleRefusal refused = assertThrows(
				com.digithink.zsretail.store.exception.ConventionSaleRefusal.class, () -> exchange.exchange(request(inCash,
						new ArrayList<>(Arrays.asList(pays(SaleFixture.CASH_METHOD_ID, 30.0))), f.item("C", 130.0)),
						f.cashier));
		assertEquals("CASH", refused.getParams().get("paymentMethodCode"), "the customer's cash refused by the convention");
		assertTrue(String.valueOf(refused.getMessage()).contains("not accepted"), refused.getMessage());
	}

	@Test
	@DisplayName("1c: withoutExchangeCredit leaves out only the payment with the exchange's voucher number")
	void withoutExchangeCredit() {
		ProcessSaleRequestDTO.PaymentDTO credit = pays(VOUCHER_METHOD_ID, 100.0);
		credit.setReference("VOU-202612-000001");
		ProcessSaleRequestDTO.PaymentDTO old = pays(VOUCHER_METHOD_ID, 20.0);
		old.setReference("VOU-202611-000009");
		ProcessSaleRequestDTO.PaymentDTO cash = pays(SaleFixture.CASH_METHOD_ID, 10.0);
		assertEquals(Arrays.asList(old, cash),
				SalesHeaderService.withoutExchangeCredit(Arrays.asList(credit, old, cash), "VOU-202612-000001"));
		assertNull(SalesHeaderService.withoutExchangeCredit(null, "X"));
	}

	// ─── Refusals ──────────────────────────────────────────────────

	@Test
	@DisplayName("Refused, nothing saved: the exchange off, no line given back, no new item, no return voucher method")
	void refusals() throws Exception {
		SalesHeader original = original(null);
		Item b = f.item("B", 100.0);

		f.settings.put(ReturnSettings.EXCHANGE, "false");
		assertEquals(ExchangeRefusal.NOT_ENABLED, assertThrows(ExchangeRefusal.class,
				() -> exchange.exchange(request(original, none(), b), f.cashier)).getCode());
		f.settings.remove(ReturnSettings.EXCHANGE);
		assertEquals(ExchangeRefusal.NOT_ENABLED, assertThrows(ExchangeRefusal.class,
				() -> exchange.exchange(request(original, none(), b), f.cashier)).getCode(), "the row absent: off");
		f.settings.put(ReturnSettings.EXCHANGE, "true");

		ExchangeRequestDTO noReturn = request(original, none(), b);
		noReturn.getReturnRequest().setReturnLines(new ArrayList<>());
		assertEquals(ExchangeRefusal.RETURN_REQUIRED, assertThrows(ExchangeRefusal.class,
				() -> exchange.exchange(noReturn, f.cashier)).getCode());

		ExchangeRefusal noItem = assertThrows(ExchangeRefusal.class,
				() -> exchange.exchange(request(original, none()), f.cashier));
		assertEquals(ExchangeRefusal.NO_NEW_ITEM, noItem.getCode());
		assertEquals(400, noItem.getStatus());

		methods.remove(VOUCHER_METHOD_ID);
		ExchangeRefusal noMethod = assertThrows(ExchangeRefusal.class,
				() -> exchange.exchange(request(original, none(), b), f.cashier));
		assertEquals(ExchangeRefusal.VOUCHER_METHOD_MISSING, noMethod.getCode());
		assertEquals(409, noMethod.getStatus());

		assertTrue(savedReturns.isEmpty() && savedVouchers.isEmpty(), "refused before the return");
		assertEquals(1, f.headers.size());
	}

	@Test
	@DisplayName("The return voucher method found by its type when its code was changed; inactive (hidden at the till) is fine")
	void voucherMethodByType() throws Exception {
		voucherMethod.setCode("BON-RET");
		assertSame(voucherMethod, exchange.voucherMethod());
		SalesHeader original = original(null);
		assertNotNull(exchange.exchange(request(original, none(), f.item("B", 100.0)), f.cashier).getSale());
	}

	@Test
	@DisplayName("The period passed: the return's own refusal (too old), nothing saved")
	void periodPassed() throws Exception {
		SalesHeader original = original(null);
		original.setSalesDate(LocalDateTime.now().minusDays(31));
		IllegalStateException refused = assertThrows(IllegalStateException.class,
				() -> exchange.exchange(request(original, none(), f.item("B", 100.0)), f.cashier));
		assertEquals("This ticket is too old to be returned", refused.getMessage());
		assertTrue(savedReturns.isEmpty());
		f.settings.put(ReturnSettings.MAX_DAYS, ""); // empty: no limit
		assertNotNull(exchange.exchange(request(original, none(), f.item("B", 100.0)), f.cashier).getSale());
	}

	@Test
	@DisplayName("A ticket paid with scanned tickets, the voucher off: exchanged (never cash), the rest given up if any")
	void scannedTickets() throws Exception {
		f.settings.put(ReturnSettings.VOUCHER, "false");
		SalesHeader original = original(null);
		when(scannedTickets.existsByPayment_SalesHeader(original)).thenReturn(true);
		ExchangeService.Result result = exchange.exchange(request(original,
				new ArrayList<>(Arrays.asList(pays(SaleFixture.CASH_METHOD_ID, 30.0))), f.item("C", 130.0)), f.cashier);
		assertEquals(ReturnType.RETURN_VOUCHER, result.getReturnHeader().getReturnType());
		assertEquals(30.0, result.getDifferencePaid(), 1e-9);

		// The same ticket's plain cash refund stays refused (part 1a)
		SalesHeader other = original(null);
		when(scannedTickets.existsByPayment_SalesHeader(other)).thenReturn(true);
		f.settings.put(ReturnSettings.CASH_REFUND, "true");
		ProcessReturnRequestDTO cash = request(other, none(), a).getReturnRequest();
		cash.setReturnType(ReturnType.SIMPLE_RETURN);
		assertEquals(ReturnHeaderService.SCANNED_TICKETS_NO_MODE, assertThrows(IllegalStateException.class,
				() -> returns.processReturn(cash, f.cashier)).getMessage());
	}

	// ─── One transaction ───────────────────────────────────────────

	@Test
	@DisplayName("The entry points: the exchange opens the transaction, the return and the sale join it (REQUIRED)")
	void transactionalEntryPoints() throws Exception {
		Method exchangeMethod = ExchangeService.class.getMethod("exchange", ExchangeRequestDTO.class,
				com.digithink.zsretail.core.model.UserAccount.class);
		Method returnMethod = ReturnHeaderService.class.getMethod("processReturnForExchange", ProcessReturnRequestDTO.class,
				com.digithink.zsretail.core.model.UserAccount.class);
		Method saleMethod = SalesHeaderService.class.getMethod("processExchangeSale", ProcessSaleRequestDTO.class,
				com.digithink.zsretail.core.model.UserAccount.class, ReturnHeader.class);
		Method forfeitMethod = ReturnVoucherService.class.getMethod("forfeitRest", ReturnVoucher.class);
		for (Method method : Arrays.asList(exchangeMethod, returnMethod, saleMethod, forfeitMethod)) {
			Transactional tx = method.getAnnotation(Transactional.class);
			assertNotNull(tx, method.getName());
			assertEquals(Propagation.REQUIRED, tx.propagation(), method.getName());
			assertTrue(Arrays.asList(tx.rollbackFor()).contains(Exception.class), method.getName());
		}
	}

	@Test
	@DisplayName("Through Spring's proxy: done, one commit, the export and EXCHANGE_DONE after it; the sale failing or the"
			+ " rest not confirmed, one rollback of every write (the return, the voucher, the stock), nothing after it")
	void oneTransaction() throws Exception {
		try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
			context.register(TransactionConfig.class);
			context.getBeanFactory().registerSingleton("returnHeaderService", returns);
			context.getBeanFactory().registerSingleton("salesHeaderService", f.sales);
			context.getBeanFactory().registerSingleton("returnVoucherService", vouchers);
			context.getBeanFactory().registerSingleton("tillRightsGuard", typeGuard);
			context.getBeanFactory().registerSingleton("paymentMethodRepository",
					readExchangeField("paymentMethodRepository"));
			context.getBeanFactory().registerSingleton("tillEvents", readExchangeField("tillEvents"));
			context.registerBean(ExchangeService.class);
			context.refresh();
			ExchangeService proxied = context.getBean(ExchangeService.class);
			transactions = context.getBean(RecordingTransactions.class);

			// Done: one commit; the export and the event once committed
			SalesHeader original = original(null);
			ExchangeService.Result done = proxied.exchange(request(original,
					new ArrayList<>(Arrays.asList(pays(CARD_METHOD_ID, 30.0))), f.item("C", 130.0)), f.cashier);
			assertEquals(1, transactions.commits);
			assertEquals(0, transactions.rollbacks);
			assertEquals(Arrays.asList(done.getSale().getSalesNumber() + " after 1 commit(s)"), exports);
			assertEquals(1, log.all("EXCHANGE_DONE").size());
			assertFalse(writesInTransaction.isEmpty());
			assertTrue(writesInTransaction.stream().allMatch(Boolean::booleanValue), "every write inside the transaction");

			// The sale fails (an item that does not exist) after the return was written: rolled back, nothing after it
			SalesHeader second = original(null);
			ExchangeRequestDTO failing = request(second, none(), f.item("B", 100.0));
			failing.getSaleRequest().getLines().get(0).setItemId(999999L);
			assertThrows(IllegalArgumentException.class, () -> proxied.exchange(failing, f.cashier));
			assertEquals(1, transactions.commits);
			assertEquals(1, transactions.rollbacks);
			assertTrue(exports.isEmpty(), "no export");
			assertTrue(log.all("EXCHANGE_DONE").isEmpty(), "no event");
			assertFalse(writesInTransaction.isEmpty(), "the return was written...");
			assertTrue(writesInTransaction.stream().allMatch(Boolean::booleanValue), "...inside the transaction rolled back");

			// The rest not confirmed: rolled back the same way
			f.settings.put(ReturnSettings.VOUCHER, "false");
			SalesHeader third = original(null);
			assertThrows(ExchangeRefusal.class, () -> proxied.exchange(request(third, none(), f.item("D", 70.0)), f.cashier));
			assertEquals(2, transactions.rollbacks);
			assertEquals(1, transactions.commits);
			assertTrue(exports.isEmpty() && log.all("EXCHANGE_DONE").isEmpty());
		} finally {
			transactions = null;
		}
	}

	// ─── 3.7.0, exchange step 2, part 2c: a ticket of another store ─────

	/** The head office's client: answers what the test puts in (call 1 / call 2), counts the calls. */
	private final List<Object> calls = new ArrayList<>();
	private LiveAnswer<ForeignTicketDTO> ticketAnswer;
	private LiveAnswer<SalesCopyResultDTO> returnAnswer;
	private final List<ReturnCopyDTO> sentCopies = new ArrayList<>();

	/** A client stub that fails the test if it is called at all. */
	private static HeadOfficeClient refusingClient() {
		return mock(HeadOfficeClient.class, invocation -> {
			throw new AssertionError("the head office must not be called: " + invocation.getMethod().getName());
		});
	}

	private HeadOfficeClient answeringClient() {
		HeadOfficeClient client = mock(HeadOfficeClient.class);
		when(client.foreignTicket(org.mockito.ArgumentMatchers.anyString())).thenAnswer(i -> {
			calls.add("ticket " + i.getArgument(0));
			return ticketAnswer;
		});
		when(client.foreignReturn(org.mockito.ArgumentMatchers.any(ReturnCopyDTO.class))).thenAnswer(i -> {
			calls.add("return");
			sentCopies.add(i.getArgument(0));
			return returnAnswer;
		});
		return client;
	}

	/** The service of a store taking part (on) or not, over the exchange's own return, tables and stock. */
	private ForeignReturnService foreign(boolean on, HeadOfficeClient client) throws Exception {
		ForeignReturns takesPart = mock(ForeignReturns.class);
		when(takesPart.on()).thenReturn(on);
		ForeignReturnService service = new ForeignReturnService();
		set(service, ForeignReturnService.class, "foreignReturns", takesPart);
		set(service, ForeignReturnService.class, "headOfficeClient", client);
		set(service, ForeignReturnService.class, "returnHeaderService", returns);
		set(service, ForeignReturnService.class, "salesHeaderRepository", readReturnsField("salesHeaderRepository"));
		set(service, ForeignReturnService.class, "returnLineRepository", readReturnsField("returnLineRepository"));
		set(service, ForeignReturnService.class, "cashierSessionRepository", readReturnsField("cashierSessionRepository"));
		set(service, ForeignReturnService.class, "quantityPolicy", readReturnsField("quantityPolicy"));
		set(service, ForeignReturnService.class, "stockService", readReturnsField("stockService"));
		set(service, ForeignReturnService.class, "stockMovementService", readReturnsField("stockMovementService"));
		set(service, ForeignReturnService.class, "tillRightsGuard", InMemoryTillRights.allowAll());
		set(service, ForeignReturnService.class, "itemRepository", proxy(ItemRepository.class, (m, args) ->
				"findByItemCodeIn".equals(m) ? f.catalogue.items.values().stream()
						.filter(i -> ((java.util.Collection<?>) args[0]).contains(i.getItemCode()))
						.collect(Collectors.toList()) : UNHANDLED));
		set(service, ForeignReturnService.class, "customerRepository", customers());
		set(f.sales, SalesHeaderService.class, "customerRepository", customers());
		set(exchange, ExchangeService.class, "foreignReturnService", service);
		return service;
	}

	/** This store's customers: the fixture's (C001) and the passenger customer (PASS, the default one). */
	private final com.digithink.zsretail.core.model.Customer passenger = new com.digithink.zsretail.core.model.Customer();

	private CustomerRepository customers() {
		f.customer.setCustomerCode("C001");
		passenger.setId(6L);
		passenger.setCustomerCode("PASS");
		f.settings.put("PASSENGER_CUSTOMER", "PASS");
		return proxy(CustomerRepository.class, (m, args) -> {
			switch (m) {
				case "findById":
					return SaleFixture.CUSTOMER_ID == (Long) args[0] ? Optional.of(f.customer) : Optional.empty();
				case "findByCustomerCode":
					return "C001".equals(args[0]) ? Optional.of(f.customer)
							: "PASS".equals(args[0]) ? Optional.of(passenger) : Optional.empty();
				default:
					return UNHANDLED;
			}
		});
	}

	private Object readReturnsField(String name) throws Exception {
		java.lang.reflect.Field field = ReturnHeaderService.class.getDeclaredField(name);
		field.setAccessible(true);
		return field.get(returns);
	}

	/**
	 * Store S02's ticket S02-T-1 as the head office answers it: line 1, two of item A at 50 TND (100 TTC, 84.034 HT, VAT
	 * 19 %, line discount 0 %, promotion P5), line 2 one of item ZZ unknown here (20 TTC); the ticket's discount 10 %;
	 * customer C001; nothing returned yet.
	 */
	private ForeignTicketDTO foreignTicket() {
		ForeignTicketDTO t = new ForeignTicketDTO();
		t.setStoreCode("S02");
		t.setStoreName("Boutique Lac");
		t.setSalesNumber("S02-T-1");
		t.setSalesDate(java.time.LocalDateTime.now().minusDays(2));
		t.setStatus("COMPLETED");
		t.setDiscountPercentage(10.0);
		t.setTotalAmount(108.0);
		t.setCustomerCode("C001");
		t.setCustomerName("Client C001");
		t.getLines().add(foreignLine(1, "A", "2", 50.0, 100.0));
		t.getLines().add(foreignLine(2, "ZZ", "1", 20.0, 20.0));
		t.getLines().get(0).setPromotionCode("P5");
		t.getLines().get(0).setDiscountPercentage(0.0);
		return t;
	}

	private static ForeignTicketDTO.Line foreignLine(int lineNo, String code, String quantity, double unitTtc, double totalTtc) {
		ForeignTicketDTO.Line l = new ForeignTicketDTO.Line();
		l.setLineNo(lineNo);
		l.setItemCode(code);
		l.setItemName("Article " + code);
		l.setQuantity(new BigDecimal(quantity));
		l.setReturnedQuantity(BigDecimal.ZERO);
		l.setRemainingQuantity(new BigDecimal(quantity));
		l.setUnitPriceIncludingVat(unitTtc);
		l.setUnitPrice(Math.round(unitTtc / 1.19 * 1000) / 1000.0);
		l.setLineTotalIncludingVat(totalTtc);
		l.setLineTotal(Math.round(totalTtc / 1.19 * 1000) / 1000.0);
		l.setVatPercent(19);
		return l;
	}

	/** The exchange of one item A of S02-T-1 (line 1) against the new items. */
	private ExchangeRequestDTO foreignRequest(int lineNo, String quantity, Item... newItems) {
		ProcessReturnRequestDTO ret = new ProcessReturnRequestDTO();
		ret.setTicketNumber("S02-T-1");
		ProcessReturnRequestDTO.ReturnLineDTO line = new ProcessReturnRequestDTO.ReturnLineDTO();
		line.setLineNo(lineNo);
		line.setQuantity(new BigDecimal(quantity));
		ret.setReturnLines(new ArrayList<>(Arrays.asList(line)));
		ProcessSaleRequestDTO.SaleLineDTO[] lines = new ProcessSaleRequestDTO.SaleLineDTO[newItems.length];
		for (int i = 0; i < newItems.length; i++) {
			lines[i] = SaleFixture.line(newItems[i], "1");
		}
		ProcessSaleRequestDTO sale = f.request(lines);
		sale.setPayments(new ArrayList<>());
		ExchangeRequestDTO request = new ExchangeRequestDTO();
		request.setReturnRequest(ret);
		request.setSaleRequest(sale);
		return request;
	}

	private void answersOk() {
		ticketAnswer = LiveAnswer.ok(foreignTicket());
		returnAnswer = LiveAnswer.ok(SalesCopyResultDTO.accepted("R"));
	}

	@Test
	@DisplayName("2c: a ticket of store S02 exchanged: call 1, the return with no original and its snapshot, the voucher,"
			+ " the stock, the customer found here, then call 2 with the store, the line number and the new ticket")
	void foreignExchange() throws Exception {
		foreign(true, answeringClient());
		answersOk();
		Item b = f.item("B", 45.0);
		ExchangeService.Result result = exchange.exchange(foreignRequest(1, "1", b), f.cashier);

		ReturnHeader ret = result.getReturnHeader();
		assertNull(ret.getOriginalSalesHeader());
		assertTrue(ret.foreignOriginal());
		assertEquals("S02", ret.getOriginalStoreCode());
		assertEquals("Boutique Lac", ret.getOriginalStoreName());
		assertEquals("S02-T-1", ret.getOriginalSalesNumber());
		assertNotNull(ret.getOriginalSalesDate());
		assertEquals("C001", ret.getOriginalCustomerCode());
		assertNull(ret.getOriginalLoyaltyCard());
		assertEquals(ReturnType.RETURN_VOUCHER, ret.getReturnType());
		assertEquals(10.0, ret.getDiscountPercentage(), 1e-9);
		assertEquals(45.0, result.getCredit(), 1e-9, "50 TTC of the line, less the ticket's 10 %");
		assertEquals(0.0, result.getDifferencePaid(), 1e-9);
		assertSame(f.customer, ret.getReturnVoucher().getCustomer(), "the voucher's customer: C001, known here");
		assertSame(f.customer, result.getSale().getCustomer(), "the new ticket's customer: the ticket's, known here");

		ReturnLine line = savedReturnLines.stream().filter(l -> l.getReturnHeader() == ret).findFirst().get();
		assertNull(line.getOriginalSalesLine());
		assertSame(a, line.getItem(), "matched by its item code");
		assertEquals(Integer.valueOf(1), line.getOriginalLineNo());
		assertEquals(Integer.valueOf(19), line.getOriginalVatPercent());
		assertEquals(0.0, line.getOriginalDiscountPercentage(), 1e-9);
		assertEquals("P5", line.getOriginalPromotionCode());
		assertEquals(50.0, line.getLineTotalIncludingVat(), 1e-9);
		assertEquals(101, f.stock.stockOf("A"), "100, one given back: 101 (A never sold here)");
		assertEquals(1, f.stock.movements(StockMovementType.CUSTOMER_RETURN_VOUCHER).size());

		assertEquals(Arrays.asList("ticket S02-T-1", "return"), calls, "call 1 once, call 2 last");
		ReturnCopyDTO copy = sentCopies.get(0);
		assertEquals("S02", copy.getOriginalStoreCode());
		assertEquals("S02-T-1", copy.getOriginalSalesNumber());
		assertEquals(Integer.valueOf(1), copy.getLines().get(0).getOriginalLineNo());
		assertEquals(result.getSale().getSalesNumber(), copy.getExchangeSalesNumber());
		assertEquals(ret.getReturnNumber(), copy.getReturnNumber());

		String text = log.only("EXCHANGE_DONE").getDetails();
		assertTrue(text.contains("du ticket S02-T-1 du magasin S02"), text);
		Map<String, Object> printed = ExchangeTicketInfo.info(ret, Arrays.asList(line), 45.0);
		assertEquals("S02-T-1", printed.get("originalTicketNumber"));
		assertEquals("S02", printed.get("originalStoreCode"));
		assertEquals("Boutique Lac", printed.get("originalStoreName"));
	}

	@Test
	@DisplayName("2c: the ticket's customer unknown in this store: the voucher has none, the new ticket the default one")
	void foreignCustomerUnknown() throws Exception {
		foreign(true, answeringClient());
		answersOk();
		ticketAnswer.getBody().setCustomerCode("C999");
		ExchangeService.Result result = exchange.exchange(foreignRequest(1, "1", f.item("B", 45.0)), f.cashier);
		assertNull(result.getReturnHeader().getReturnVoucher().getCustomer());
		assertSame(passenger, result.getSale().getCustomer());
		assertEquals("C999", result.getReturnHeader().getOriginalCustomerCode());
	}

	@Test
	@DisplayName("2c: the switch off, a ticket not found here: today's refusal, the head office never called")
	void switchOffNoCall() throws Exception {
		ForeignReturnService service = foreign(false, refusingClient());
		assertFalse(service.handles("S02-T-1"));
		IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
				() -> exchange.exchange(foreignRequest(1, "1", f.item("B", 45.0)), f.cashier));
		assertEquals("Ticket not found: S02-T-1", refused.getMessage());
		assertTrue(savedReturns.isEmpty() && savedVouchers.isEmpty());
	}

	@Test
	@DisplayName("2c: the switch on, a ticket of this store: the exchange of before, the head office never called")
	void ownTicketUnchanged() throws Exception {
		foreign(true, refusingClient());
		SalesHeader original = original(null);
		ExchangeService.Result result = exchange.exchange(request(original, none(), f.item("B", 100.0)), f.cashier);
		assertSame(original, result.getReturnHeader().getOriginalSalesHeader());
		assertFalse(result.getReturnHeader().foreignOriginal());
		assertNull(result.getReturnHeader().getOriginalStoreCode());
		assertEquals(100.0, result.getCredit(), 1e-9);
	}

	@Test
	@DisplayName("2c: refused at call 1 or by this store, nothing saved: convention card, loyalty card, unknown item, too"
			+ " much, too old, not completed, offline, a head office code passed on")
	void foreignRefusals() throws Exception {
		foreign(true, answeringClient());
		Item b = f.item("B", 45.0);

		answersOk();
		ticketAnswer.getBody().setWithConventionCard(true);
		assertEquals(ForeignReturnService.CONVENTION_TICKET, refusalCode(foreignRequest(1, "1", b)));
		answersOk();
		ticketAnswer.getBody().setWithLoyaltyCard(true);
		assertEquals(ForeignReturnService.LOYALTY_TICKET, refusalCode(foreignRequest(1, "1", b)));
		answersOk();
		assertEquals(ForeignReturnService.ITEM_UNKNOWN, refusalCode(foreignRequest(2, "1", b)));
		answersOk();
		IllegalArgumentException over = assertThrows(IllegalArgumentException.class,
				() -> exchange.exchange(foreignRequest(1, "3", b), f.cashier));
		assertTrue(over.getMessage().contains("cannot exceed remaining returnable quantity (2)"), over.getMessage());
		answersOk();
		ticketAnswer.getBody().setSalesDate(java.time.LocalDateTime.now().minusDays(31));
		assertEquals(ForeignReturnService.TOO_OLD, assertThrows(IllegalStateException.class,
				() -> exchange.exchange(foreignRequest(1, "1", b), f.cashier)).getMessage());
		answersOk();
		ticketAnswer.getBody().setStatus("CANCELLED");
		assertEquals(ForeignReturnService.NOT_COMPLETED, assertThrows(IllegalStateException.class,
				() -> exchange.exchange(foreignRequest(1, "1", b), f.cashier)).getMessage());
		ticketAnswer = LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "unreachable"));
		assertEquals(ForeignReturnService.HEAD_OFFICE_OFFLINE, refusalCode(foreignRequest(1, "1", b)));
		Map<String, Object> params = new java.util.LinkedHashMap<>();
		params.put("stores", Arrays.asList("S02", "S03"));
		ticketAnswer = LiveAnswer.refused(409, "two stores", "FOREIGN_TICKET_AMBIGUOUS", params);
		ExchangeRefusal ambiguous = assertThrows(ExchangeRefusal.class,
				() -> exchange.exchange(foreignRequest(1, "1", b), f.cashier));
		assertEquals("FOREIGN_TICKET_AMBIGUOUS", ambiguous.getCode());
		assertEquals(Arrays.asList("S02", "S03"), ambiguous.getParams().get("stores"));

		assertTrue(savedReturns.isEmpty(), "no return saved");
		assertTrue(savedVouchers.isEmpty(), "no voucher saved");
		assertTrue(sentCopies.isEmpty(), "call 2 never made");
	}

	private String refusalCode(ExchangeRequestDTO request) {
		return assertThrows(ExchangeRefusal.class, () -> exchange.exchange(request, f.cashier)).getCode();
	}

	@Test
	@DisplayName("2c: ticket-details of another store's ticket: its lines by lineNo, the unknown item not returnable, the"
			+ " exchange only, the store named; the exchange off: refused")
	void foreignTicketDetails() throws Exception {
		ForeignReturnService service = foreign(true, answeringClient());
		answersOk();
		Map<String, Object> details = service.ticketDetails("S02-T-1");
		@SuppressWarnings("unchecked")
		Map<String, Object> store = (Map<String, Object>) details.get("foreign");
		assertEquals("S02", store.get("storeCode"));
		assertEquals("Boutique Lac", store.get("storeName"));
		assertEquals(Boolean.TRUE, details.get("isExchangeEnabled"));
		assertEquals(Boolean.FALSE, details.get("isSimpleReturnEnabled"));
		assertEquals(Boolean.FALSE, details.get("isReturnVoucherEnabled"));
		@SuppressWarnings("unchecked")
		List<Map<String, Object>> lines = (List<Map<String, Object>>) details.get("salesLines");
		assertEquals(2, lines.size());
		assertNull(lines.get(0).get("id"));
		assertEquals(1, lines.get(0).get("lineNo"));
		assertEquals(0, new BigDecimal("2").compareTo((BigDecimal) lines.get(0).get("remainingQuantity")));
		assertNull(lines.get(0).get("returnable"), "returnable unless said otherwise, as a line of this store");
		assertEquals(false, lines.get(1).get("returnable"));
		assertTrue(((String) lines.get(1).get("notReturnableReason")).contains("ZZ"));

		f.settings.put(ReturnSettings.EXCHANGE, "false");
		answersOk();
		ExchangeRefusal off = assertThrows(ExchangeRefusal.class, () -> service.ticketDetails("S02-T-1"));
		assertEquals(ExchangeRefusal.NOT_ENABLED, off.getCode());
	}

	@Test
	@DisplayName("2c, through Spring's proxy: call 2 not answered, each head office code and an answer not accepted roll"
			+ " the whole exchange back (the return, the voucher, the stock, the sale), nothing after it")
	void foreignRollback() throws Exception {
		ForeignReturnService service = foreign(true, answeringClient());
		try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
			context.register(TransactionConfig.class);
			context.getBeanFactory().registerSingleton("returnHeaderService", returns);
			context.getBeanFactory().registerSingleton("salesHeaderService", f.sales);
			context.getBeanFactory().registerSingleton("returnVoucherService", vouchers);
			context.getBeanFactory().registerSingleton("tillRightsGuard", typeGuard);
			context.getBeanFactory().registerSingleton("paymentMethodRepository",
					readExchangeField("paymentMethodRepository"));
			context.getBeanFactory().registerSingleton("tillEvents", readExchangeField("tillEvents"));
			context.getBeanFactory().registerSingleton("foreignReturnService", service);
			context.registerBean(ExchangeService.class);
			context.refresh();
			ExchangeService proxied = context.getBean(ExchangeService.class);
			transactions = context.getBean(RecordingTransactions.class);
			Item b = f.item("B", 45.0);

			List<LiveAnswer<SalesCopyResultDTO>> refusals = new ArrayList<>();
			refusals.add(LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "timeout")));
			for (String code : new String[] { "FOREIGN_RETURN_OVER", "FOREIGN_RETURN_LINE_UNKNOWN",
					"FOREIGN_TICKET_STORE_OFF", "FOREIGN_RETURNS_OFF", "FOREIGN_TICKET_UNKNOWN",
					"FOREIGN_TICKET_AMBIGUOUS" }) {
				refusals.add(LiveAnswer.refused(code.endsWith("_OFF") ? 403 : code.endsWith("UNKNOWN") ? 404 : 409,
						code, code, null));
			}
			refusals.add(LiveAnswer.refused(400, "invalid", "FOREIGN_RETURN_INVALID", null));
			refusals.add(LiveAnswer.refused(409, "no code", null, null));
			refusals.add(LiveAnswer.ok(SalesCopyResultDTO.rejected("R", "not accepted")));
			String[] expected = { ForeignReturnService.HEAD_OFFICE_OFFLINE, "FOREIGN_RETURN_OVER",
					"FOREIGN_RETURN_LINE_UNKNOWN", "FOREIGN_TICKET_STORE_OFF", "FOREIGN_RETURNS_OFF",
					"FOREIGN_TICKET_UNKNOWN", "FOREIGN_TICKET_AMBIGUOUS", "FOREIGN_RETURN_INVALID",
					ForeignReturnService.HEAD_OFFICE_REFUSED, "FOREIGN_RETURN_INVALID" };
			for (int i = 0; i < refusals.size(); i++) {
				answersOk();
				returnAnswer = refusals.get(i);
				writesInTransaction.clear();
				ExchangeRefusal refused = assertThrows(ExchangeRefusal.class,
						() -> proxied.exchange(foreignRequest(1, "1", b), f.cashier));
				assertEquals(expected[i], refused.getCode());
				assertEquals(i == 7 || i == 9 ? 400 : 409, refused.getStatus(), expected[i]);
				assertEquals(i + 1, transactions.rollbacks, "rolled back: " + expected[i]);
				assertEquals(0, transactions.commits);
				assertFalse(writesInTransaction.isEmpty(), "the return and the sale were written...");
				assertTrue(writesInTransaction.stream().allMatch(Boolean::booleanValue), "...inside the transaction");
			}
			assertTrue(exports.isEmpty(), "no export");
			assertTrue(log.all("EXCHANGE_DONE").isEmpty(), "no event");

			// Then accepted: one commit
			answersOk();
			proxied.exchange(foreignRequest(1, "1", b), f.cashier);
			assertEquals(1, transactions.commits);
		} finally {
			transactions = null;
		}
	}

	// ─── 2d: the selling store protects its own tickets ──────────────

	private final List<Long> ownCopies = new ArrayList<>();
	private LiveAnswer<SalesCopyResultDTO> ownAnswer;

	/** The guard over the real return and exchange: on or off, the client and the copy source given. */
	private OwnReturnGuard own(boolean on, HeadOfficeClient client,
			com.digithink.zsretail.store.holink.service.SalesDocumentSource source) throws Exception {
		ForeignReturns takesPart = mock(ForeignReturns.class);
		when(takesPart.on()).thenReturn(on);
		OwnReturnGuard guard = new OwnReturnGuard();
		set(guard, OwnReturnGuard.class, "foreignReturns", takesPart);
		set(guard, OwnReturnGuard.class, "headOfficeClient", client);
		set(guard, OwnReturnGuard.class, "salesDocumentSource", source);
		set(guard, OwnReturnGuard.class, "tillEvents", readExchangeField("tillEvents"));
		set(returns, ReturnHeaderService.class, "ownReturnGuard", guard);
		set(exchange, ExchangeService.class, "ownReturnGuard", guard);
		return guard;
	}

	private HeadOfficeClient ownClient() {
		HeadOfficeClient client = mock(HeadOfficeClient.class);
		when(client.ownReturn(org.mockito.ArgumentMatchers.any(ReturnCopyDTO.class))).thenAnswer(i -> {
			calls.add("own return " + ((ReturnCopyDTO) i.getArgument(0)).getReturnNumber());
			return ownAnswer;
		});
		return client;
	}

	/** The push's copy source: records the return asked for, its copy numbered as the return (its exchange's ticket). */
	private com.digithink.zsretail.store.holink.service.SalesDocumentSource ownCopies() {
		com.digithink.zsretail.store.holink.service.SalesDocumentSource source = mock(
				com.digithink.zsretail.store.holink.service.SalesDocumentSource.class);
		when(source.loadCopy(org.mockito.ArgumentMatchers.eq(
				com.digithink.zsretail.store.holink.enumeration.SalesCopyType.RETURN),
				org.mockito.ArgumentMatchers.anyLong())).thenAnswer(i -> {
					Long id = i.getArgument(1);
					ownCopies.add(id);
					ReturnHeader header = savedReturnLines.stream().map(ReturnLine::getReturnHeader)
							.filter(h -> id.equals(h.getId())).findFirst().get();
					ReturnCopyDTO copy = new ReturnCopyDTO();
					copy.setReturnNumber(header.getReturnNumber());
					copy.setExchangeSalesNumber(header.getExchangeSalesHeaderId() == null ? null
							: "sale " + header.getExchangeSalesHeaderId());
					return copy;
				});
		return source;
	}

	@SuppressWarnings("unchecked")
	private static <T> T refusingMock(Class<T> type) {
		return mock(type, invocation -> {
			throw new AssertionError("must not be touched: " + invocation.getMethod().getName());
		});
	}

	private ProcessReturnRequestDTO plainReturn(SalesHeader original) {
		ProcessReturnRequestDTO ret = request(original, none(), a).getReturnRequest();
		ret.setReturnType(ReturnType.RETURN_VOUCHER);
		return ret;
	}

	@Test
	@DisplayName("2d: an own return recorded live (call 2 once, the return's copy as the push builds it); an own exchange"
			+ " too, its copy read once the new ticket is named; the events as before, no RETURN_NOT_CHECKED")
	void ownReturnRecordedLive() throws Exception {
		own(true, ownClient(), ownCopies());
		ownAnswer = LiveAnswer.ok(SalesCopyResultDTO.accepted("R"));
		ReturnHeader done = returns.processReturn(plainReturn(original(null)), f.cashier);
		assertEquals(Arrays.asList("own return " + done.getReturnNumber()), calls);
		assertEquals(Arrays.asList(done.getId()), ownCopies);
		assertEquals(1, log.all("RETURN_DONE").size());

		ExchangeService.Result result = exchange.exchange(request(original(null), none(), f.item("B", 100.0)), f.cashier);
		assertEquals(2, calls.size(), "one call for the exchange");
		assertEquals(result.getReturnHeader().getId(), ownCopies.get(1));
		assertEquals(result.getSale().getId(), result.getReturnHeader().getExchangeSalesHeaderId(),
				"the new ticket named before the copy is read");
		assertEquals(1, log.all("EXCHANGE_DONE").size());
		assertTrue(log.all("RETURN_NOT_CHECKED").isEmpty());
	}

	@Test
	@DisplayName("2d: refused after another store's return (409 FOREIGN_RETURN_OVER): process-return throws the refusal"
			+ " (its transaction rolls it back); offline: the return is saved, RETURN_DONE and one RETURN_NOT_CHECKED")
	void ownPlainReturn() throws Exception {
		own(true, ownClient(), ownCopies());
		Map<String, Object> params = new HashMap<>();
		params.put("stores", "Boutique Lac (S02)");
		ownAnswer = LiveAnswer.refused(409, "Line 1 (A): 1 asked, 0 left", OwnReturnGuard.RETURN_OVER, params);
		SalesHeader original = original(null);
		ExchangeRefusal refused = assertThrows(ExchangeRefusal.class,
				() -> returns.processReturn(plainReturn(original), f.cashier));
		assertEquals("FOREIGN_RETURN_OVER", refused.getCode());
		assertEquals("Boutique Lac (S02)", refused.getParams().get("stores"));
		Transactional tx = ReturnHeaderService.class.getMethod("processReturn", ProcessReturnRequestDTO.class,
				com.digithink.zsretail.core.model.UserAccount.class).getAnnotation(Transactional.class);
		assertTrue(Arrays.asList(tx.rollbackFor()).contains(Exception.class), "rolled back with its transaction");
		assertTrue(log.all("RETURN_NOT_CHECKED").isEmpty());

		log.rows.clear();
		ownAnswer = LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "Read timed out"));
		ReturnHeader done = returns.processReturn(plainReturn(original(null)), f.cashier);
		assertNotNull(done.getId());
		assertEquals(1, log.all("RETURN_DONE").size());
		EventLogEntry row = log.only("RETURN_NOT_CHECKED");
		assertTrue(row.getDetails().startsWith("Retour " + done.getReturnNumber() + " du ticket "), row.getDetails());
		assertTrue(row.getDetails().contains("(le headoffice ne répond pas)"), row.getDetails());
	}

	@Test
	@DisplayName("2d, through Spring's proxy: an own exchange refused over what is left rolls everything back (no event);"
			+ " the head office offline, it commits once and RETURN_NOT_CHECKED is written after the commit")
	void ownExchangeRollback() throws Exception {
		OwnReturnGuard guard = own(true, ownClient(), ownCopies());
		try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
			context.register(TransactionConfig.class);
			context.getBeanFactory().registerSingleton("returnHeaderService", returns);
			context.getBeanFactory().registerSingleton("salesHeaderService", f.sales);
			context.getBeanFactory().registerSingleton("returnVoucherService", vouchers);
			context.getBeanFactory().registerSingleton("tillRightsGuard", typeGuard);
			context.getBeanFactory().registerSingleton("paymentMethodRepository",
					readExchangeField("paymentMethodRepository"));
			context.getBeanFactory().registerSingleton("tillEvents", readExchangeField("tillEvents"));
			context.getBeanFactory().registerSingleton("ownReturnGuard", guard);
			context.registerBean(ExchangeService.class);
			context.refresh();
			ExchangeService proxied = context.getBean(ExchangeService.class);
			transactions = context.getBean(RecordingTransactions.class);
			Item b = f.item("B", 100.0);

			ownAnswer = LiveAnswer.refused(409, "over", OwnReturnGuard.RETURN_OVER, null);
			SalesHeader original = original(null);
			ExchangeRefusal refused = assertThrows(ExchangeRefusal.class,
					() -> proxied.exchange(request(original, none(), b), f.cashier));
			assertEquals("FOREIGN_RETURN_OVER", refused.getCode());
			assertEquals(1, transactions.rollbacks);
			assertEquals(0, transactions.commits);
			assertTrue(writesInTransaction.stream().allMatch(Boolean::booleanValue), "written inside the transaction");
			assertTrue(exports.isEmpty(), "no export");
			assertTrue(log.rows.isEmpty(), "no event");

			ownAnswer = LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "timeout"));
			proxied.exchange(request(original(null), none(), b), f.cashier); // the lists in memory keep the first try
			assertEquals(1, transactions.commits);
			assertEquals(1, log.all("EXCHANGE_DONE").size());
			assertTrue(log.only("RETURN_NOT_CHECKED").getDetails().startsWith("Échange, retour "));
		} finally {
			transactions = null;
		}
	}

	@Test
	@DisplayName("2d, switch off: a return and an exchange of an own ticket make no call and read no copy (a client and a"
			+ " source that fail when touched)")
	void ownSwitchOffNoCall() throws Exception {
		own(false, refusingMock(HeadOfficeClient.class),
				refusingMock(com.digithink.zsretail.store.holink.service.SalesDocumentSource.class));
		returns.processReturn(plainReturn(original(null)), f.cashier);
		exchange.exchange(request(original(null), none(), f.item("B", 100.0)), f.cashier);
		assertTrue(calls.isEmpty());
		assertTrue(log.all("RETURN_NOT_CHECKED").isEmpty());
	}

	// ─── 2e: the loyalty of a ticket of another store ────────────────

	private LoyaltyMember networkMember;

	private static com.digithink.zsretail.core.config.ApplicationModeService modes(boolean headOfficeLoyalty) {
		com.digithink.zsretail.core.config.ApplicationModeService modes = mock(
				com.digithink.zsretail.core.config.ApplicationModeService.class);
		when(modes.isLoyaltyOwnedByHeadOffice()).thenReturn(headOfficeLoyalty);
		return modes;
	}

	/**
	 * 2c's service with the loyalty: this store's loyalty the head office's (or local); the card's member here, a copy of
	 * the network's (origin HEAD_OFFICE), 2,000 points.
	 */
	private ForeignReturnService foreignWithLoyalty(boolean headOfficeLoyalty) throws Exception {
		ForeignReturnService service = foreign(true, answeringClient());
		set(service, ForeignReturnService.class, "modes", modes(headOfficeLoyalty));
		set(service, ForeignReturnService.class, "loyaltyService", readReturnsField("loyaltyService"));
		set(service, ForeignReturnService.class, "loyaltyMemberRepository", loyalty.memberRepository());
		set(service, ForeignReturnService.class, "loyaltyProgramRepository", loyalty.programRepository());
		set(service, ForeignReturnService.class, "loyaltyTransactionRepository", loyalty.transactionRepository());
		networkMember = loyalty.member("LYL-S02-000001", "Amel", "Gharbi", "20000009", true,
				com.digithink.zsretail.core.model.enumeration.RecordOrigin.HEAD_OFFICE);
		networkMember.setLoyaltyPoints(2000);
		return service;
	}

	/** The ticket sold with the card: its points as the head office answers them, programme FID, nothing taken yet. */
	private static ForeignTicketDTO withCard(ForeignTicketDTO t, int earned, Double base, int redeemed, Double deduction) {
		t.setWithLoyaltyCard(true);
		ForeignTicketDTO.Loyalty l = new ForeignTicketDTO.Loyalty();
		l.setCardNumber("LYL-S02-000001");
		l.setMemberName("Amel Gharbi");
		l.setPointsEarned(earned);
		l.setEarnBase(base);
		l.setPointsRedeemed(redeemed);
		l.setDeductionAmount(deduction);
		l.setProgramCode("FID");
		t.setLoyalty(l);
		return t;
	}

	/** S02-T-1 (A×2 100 TTC, ZZ 20 TTC, ticket discount 10 %: 108) sold with the card: 108 points earned on 108. */
	private void answersCard() {
		answersOk();
		withCard(ticketAnswer.getBody(), 108, 108.0, 0, null);
	}

	private static ForeignTicketDTO.LoyaltyReturned took(String store, int reversed, int givenBack) {
		ForeignTicketDTO.LoyaltyReturned by = new ForeignTicketDTO.LoyaltyReturned();
		by.setStoreCode(store);
		by.setStoreName("Boutique " + store);
		by.setPointsReversed(reversed);
		by.setPointsGivenBack(givenBack);
		return by;
	}

	private static ForeignTicketDTO.Returned gaveBack(String store, String quantity) {
		ForeignTicketDTO.Returned by = new ForeignTicketDTO.Returned();
		by.setStoreCode(store);
		by.setStoreName("Boutique " + store);
		by.setQuantity(new BigDecimal(quantity));
		return by;
	}

	private List<com.digithink.zsretail.core.model.LoyaltyTransaction> rows(ReturnHeader ret,
			com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType type) {
		return loyalty.transactions.stream().filter(t -> t.getReturnHeader() == ret && t.getType() == type)
				.collect(Collectors.toList());
	}

	private int points(ReturnHeader ret, com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType type) {
		return rows(ret, type).stream().mapToInt(t -> t.getPoints()).sum();
	}

	private static final com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType REVERSED =
			com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType.REVERSED;
	private static final com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType ADJUSTED =
			com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType.ADJUSTED;

	@Test
	@DisplayName("2e: a ticket of S02 sold with a card, one A of two given back: 45 points removed once on this store's"
			+ " member of the card (no sale linked, the store named), call 2 carries them, the new ticket is the member's")
	void foreignLoyaltyRemovedOnce() throws Exception {
		foreignWithLoyalty(true);
		answersCard();
		ExchangeService.Result result = exchange.exchange(foreignRequest(1, "1", f.item("B", 45.0)), f.cashier);

		ReturnHeader ret = result.getReturnHeader();
		assertEquals("LYL-S02-000001", ret.getOriginalLoyaltyCard());
		assertEquals(45.0, result.getCredit(), 1e-9, "as 2c: 50 less the ticket's 10 %");
		List<com.digithink.zsretail.core.model.LoyaltyTransaction> reversed = rows(ret, REVERSED);
		assertEquals(1, reversed.size());
		assertEquals(45, reversed.get(0).getPoints().intValue(), "108 earned on 108; 50 of 120 goods returned: 45");
		assertSame(networkMember, reversed.get(0).getLoyaltyMember());
		assertNull(reversed.get(0).getSalesHeader(), "the sale is the other store's");
		assertEquals("FID", reversed.get(0).getLoyaltyProgram().getProgramCode());
		assertTrue(reversed.get(0).getDescription().contains("of sale #S02-T-1 (store S02)"),
				reversed.get(0).getDescription());
		assertTrue(rows(ret, ADJUSTED).isEmpty(), "no points converted on the ticket");

		assertSame(networkMember, result.getSale().getLoyaltyMember(), "the new ticket: the card's member here");
		int earnedNow = result.getSale().getLoyaltyPointsEarned() == null ? 0 : result.getSale().getLoyaltyPointsEarned();
		assertEquals(45, earnedNow, "the new ticket earns as in step 1: 45 credit, 45 points");
		assertEquals(2000 - 45 + 45, networkMember.getLoyaltyPoints().intValue());

		ReturnCopyDTO copy = sentCopies.get(0);
		assertEquals(Integer.valueOf(45), copy.getLoyaltyPointsReversed());
		assertEquals(Integer.valueOf(0), copy.getLoyaltyPointsGivenBack());
	}

	@Test
	@DisplayName("2e: the other A given back in a third store after S01 took 45: only the rest (90 - 45) is removed")
	void foreignLoyaltySecondReturnElsewhere() throws Exception {
		foreignWithLoyalty(true);
		answersCard();
		ForeignTicketDTO.Line line = ticketAnswer.getBody().getLines().get(0);
		line.setReturnedQuantity(BigDecimal.ONE);
		line.setRemainingQuantity(BigDecimal.ONE);
		line.getReturnedBy().add(gaveBack("S01", "1"));
		ticketAnswer.getBody().getLoyalty().getReturnedBy().add(took("S01", 45, 0));
		ReturnHeader ret = exchange.exchange(foreignRequest(1, "1", f.item("B", 45.0)), f.cashier).getReturnHeader();
		assertEquals(45, points(ret, REVERSED), "100 of 120 returned so far: 90 to have removed, 45 already were");
		assertEquals(Integer.valueOf(45), sentCopies.get(0).getLoyaltyPointsReversed());

		// The whole ticket back at last (ZZ is not known here: the head office counts it given back elsewhere)
		answersCard();
		ForeignTicketDTO all = ticketAnswer.getBody();
		all.getLines().get(0).setReturnedQuantity(BigDecimal.ONE);
		all.getLines().get(0).setRemainingQuantity(BigDecimal.ONE);
		all.getLines().get(1).setReturnedQuantity(BigDecimal.ONE);
		all.getLines().get(1).setRemainingQuantity(BigDecimal.ZERO);
		all.getLoyalty().getReturnedBy().add(took("S01", 45, 0));
		all.getLoyalty().getReturnedBy().add(took("S03", 12, 0));
		ReturnHeader last = exchange.exchange(foreignRequest(1, "1", f.item("B", 45.0)), f.cashier).getReturnHeader();
		assertEquals(108 - 45 - 12, points(last, REVERSED), "a full return removes what is left of the 108");
	}

	/** A ticket of S02 with a promoted line that earned no points: A×2 100 TTC earns, B 50 TTC does not; 100 points. */
	private ForeignTicketDTO promotedTicket(boolean bReturned) {
		ForeignTicketDTO t = foreignTicket();
		t.getLines().remove(1);
		t.setDiscountPercentage(0.0);
		t.setTotalAmount(150.0);
		ForeignTicketDTO.Line promoted = foreignLine(2, "B", "1", 50.0, 50.0);
		promoted.setPromotionCode("P-50");
		promoted.setLoyaltyEligible(false);
		if (bReturned) {
			promoted.setReturnedQuantity(BigDecimal.ONE);
			promoted.setRemainingQuantity(BigDecimal.ZERO);
		}
		t.getLines().add(promoted);
		return withCard(t, 100, 100.0, 0, null);
	}

	@Test
	@DisplayName("2e: a promoted line that earned no points given back removes nothing; then one A removes its 50")
	void foreignLoyaltyPromotedLine() throws Exception {
		foreignWithLoyalty(true);
		f.item("B", 50.0);
		Item c = f.item("C", 50.0);
		returnAnswer = LiveAnswer.ok(SalesCopyResultDTO.accepted("R"));
		ticketAnswer = LiveAnswer.ok(promotedTicket(false));
		ReturnHeader first = exchange.exchange(foreignRequest(2, "1", c), f.cashier).getReturnHeader();
		assertEquals(0, points(first, REVERSED), "B earned nothing: nothing to remove");
		assertEquals(Integer.valueOf(0), sentCopies.get(0).getLoyaltyPointsReversed());

		ticketAnswer = LiveAnswer.ok(promotedTicket(true));
		ReturnHeader second = exchange.exchange(foreignRequest(1, "1", c), f.cashier).getReturnHeader();
		assertEquals(50, points(second, REVERSED), "half of the lines that earned: 50 of the 100 points");
	}

	@Test
	@DisplayName("2e: a ticket paid partly with points (10 TND, 1,000 points): the credit refunds the money only, half the"
			+ " converted points go back, the earned ones removed as in the selling store; ticket-details shows them")
	void foreignLoyaltyPaidWithPoints() throws Exception {
		ForeignReturnService service = foreignWithLoyalty(true);
		returnAnswer = LiveAnswer.ok(SalesCopyResultDTO.accepted("R"));
		ForeignTicketDTO t = foreignTicket();
		t.getLines().remove(1);
		t.setDiscountPercentage(null);
		t.setTotalAmount(90.0);
		withCard(t, 90, 90.0, 1000, 10.0);
		ticketAnswer = LiveAnswer.ok(t);

		Map<String, Object> details = service.ticketDetails("S02-T-1");
		@SuppressWarnings("unchecked")
		Map<String, Object> summary = (Map<String, Object>) details.get("ticket");
		Map<String, Object> keys = summary;
		assertEquals(1000, keys.get("loyaltyPointsRedeemed"));
		assertEquals(10.0, (Double) keys.get("loyaltyDeductionAmount"), 1e-9);
		assertEquals(0.9, (Double) keys.get("loyaltyRefundFactor"), 1e-9);
		assertEquals(1.0, (Double) keys.get("loyaltyHeaderFactor"), 1e-9);
		@SuppressWarnings("unchecked")
		Map<String, Object> member = (Map<String, Object>) keys.get("loyaltyMember");
		assertEquals(networkMember.getId(), member.get("id"));
		assertEquals("LYL-S02-000001", member.get("cardNumber"));

		ExchangeService.Result result = exchange.exchange(foreignRequest(1, "1", f.item("B", 45.0)), f.cashier);
		ReturnHeader ret = result.getReturnHeader();
		assertEquals(45.0, result.getCredit(), 1e-9, "50 TTC of the line, 90 % of it paid in money");
		assertEquals(10.0, ret.getDiscountPercentage(), 1e-9, "the points share as the ERP's rate");
		assertEquals(500, points(ret, ADJUSTED), "half the goods back: half the 1,000 converted points");
		assertEquals(45, points(ret, REVERSED), "half the 90 earned");
		assertEquals(Integer.valueOf(45), sentCopies.get(0).getLoyaltyPointsReversed());
		assertEquals(Integer.valueOf(500), sentCopies.get(0).getLoyaltyPointsGivenBack());
	}

	@Test
	@DisplayName("2e: refused, nothing saved: loyalty local in this store (2c's code, ticket-details too), the card not"
			+ " among the network's members here (unknown, or a local member with the same card), no earn base")
	void foreignLoyaltyRefusals() throws Exception {
		ForeignReturnService service = foreignWithLoyalty(false);
		Item b = f.item("B", 45.0);
		answersCard();
		assertEquals(ForeignReturnService.LOYALTY_TICKET, refusalCode(foreignRequest(1, "1", b)));
		answersCard();
		assertEquals(ForeignReturnService.LOYALTY_TICKET,
				assertThrows(ExchangeRefusal.class, () -> service.ticketDetails("S02-T-1")).getCode());

		set(service, ForeignReturnService.class, "modes", modes(true));
		answersCard();
		ticketAnswer.getBody().getLoyalty().setCardNumber("LYL-S09-000404");
		ExchangeRefusal unknown = assertThrows(ExchangeRefusal.class,
				() -> exchange.exchange(foreignRequest(1, "1", b), f.cashier));
		assertEquals(ForeignReturnService.LOYALTY_MEMBER_UNKNOWN, unknown.getCode());
		assertEquals("LYL-S09-000404", unknown.getParams().get("cardNumber"));

		loyalty.member("LOC-7", "Local", "Membre", "20000010", true,
				com.digithink.zsretail.core.model.enumeration.RecordOrigin.LOCAL);
		answersCard();
		ticketAnswer.getBody().getLoyalty().setCardNumber("LOC-7");
		assertEquals(ForeignReturnService.LOYALTY_MEMBER_UNKNOWN, refusalCode(foreignRequest(1, "1", b)));

		answersCard();
		ticketAnswer.getBody().getLoyalty().setEarnBase(null);
		assertEquals(ForeignReturnService.LOYALTY_BASE_UNKNOWN, refusalCode(foreignRequest(1, "1", b)));

		assertTrue(savedReturns.isEmpty(), "no return saved");
		assertTrue(savedVouchers.isEmpty(), "no voucher saved");
		assertTrue(sentCopies.isEmpty(), "call 2 never made");
		assertTrue(loyalty.transactions.isEmpty(), "no points moved");
		assertEquals(2000, networkMember.getLoyaltyPoints().intValue());
	}

	// 2e, the selling store: what other stores took of its own tickets is counted

	/** An own ticket of two A (200 TND) of the member, on a programme of 1 point per TND and 2 above 150: 400 points. */
	private SalesHeader twoA(LoyaltyMember member) throws Exception {
		loyalty.programs.values().iterator().next().setEarningTiers(new ArrayList<>(Arrays.asList(
				new com.digithink.zsretail.core.model.LoyaltyEarningTier(150.0, 2.0))));
		ProcessSaleRequestDTO request = f.request(SaleFixture.line(a, "2"));
		request.setLoyaltyMemberId(member.getId());
		SalesHeader sale = f.sales.processCompleteSale(request, f.cashier);
		sale.setSalesNumber(sale.getSalesNumber() + "-" + sale.getId());
		log.rows.clear();
		return sale;
	}

	/** The guard with a client answering call 1 (the head office's view of the own ticket) and call 2, store S01. */
	private HeadOfficeClient ownLoyaltyClient(LiveAnswer<ForeignTicketDTO> view) {
		HeadOfficeClient client = ownClient();
		when(client.readStoreCode()).thenReturn("S01");
		when(client.ownTicket(org.mockito.ArgumentMatchers.anyString())).thenAnswer(i -> {
			calls.add("own ticket " + i.getArgument(0));
			return view;
		});
		ownAnswer = LiveAnswer.ok(SalesCopyResultDTO.accepted("R"));
		return client;
	}

	/** The head office's view of the own ticket: store S03 gave one A back and its return took 300 points. */
	private static ForeignTicketDTO viewOf(SalesHeader sale) {
		ForeignTicketDTO view = new ForeignTicketDTO();
		view.setStoreCode("S01");
		view.setSalesNumber(sale.getSalesNumber());
		ForeignTicketDTO.Line line = foreignLine(1, "A", "2", 100.0, 200.0);
		line.setReturnedQuantity(BigDecimal.ONE);
		line.setRemainingQuantity(BigDecimal.ONE);
		line.getReturnedBy().add(gaveBack("S03", "1"));
		view.getLines().add(line);
		view.setWithLoyaltyCard(true);
		ForeignTicketDTO.Loyalty l = new ForeignTicketDTO.Loyalty();
		l.setCardNumber("LYL-S01-000001");
		l.setPointsEarned(400);
		l.setEarnBase(200.0);
		l.getReturnedBy().add(took("S03", 300, 0));
		view.setLoyalty(l);
		return view;
	}

	@Test
	@DisplayName("2e, the selling store: S03 gave one A back and took 300 points (the tier's fall): the other A given back"
			+ " here removes only the 100 left, never the fall twice")
	void ownLoyaltyCountsOtherStores() throws Exception {
		LoyaltyMember member = loyalty.member("LYL-S01-000001", "Sami", "Ben Ali", "20000000", true,
				com.digithink.zsretail.core.model.enumeration.RecordOrigin.HEAD_OFFICE);
		SalesHeader original = twoA(member);
		assertEquals(400, member.getLoyaltyPoints().intValue(), "200 TND above 150: 2 points per TND");
		member.setLoyaltyPoints(100); // what the head office left after S03's return, pulled back here
		OwnReturnGuard guard = own(true, ownLoyaltyClient(LiveAnswer.ok(viewOf(original))), ownCopies());
		set(guard, OwnReturnGuard.class, "modes", modes(true));

		ReturnHeader done = returns.processReturn(plainReturn(original), f.cashier);
		assertEquals(100, points(done, REVERSED), "400 earned, 300 taken by S03: the last 100");
		assertEquals(0, member.getLoyaltyPoints().intValue());
		assertEquals(Arrays.asList("own ticket " + original.getSalesNumber(), "own return " + done.getReturnNumber()),
				calls, "call 1 for the points, call 2 as in 2d");
		assertNull(done.getHeadOfficeSilence());
		assertTrue(log.all("RETURN_NOT_CHECKED").isEmpty());
	}

	@Test
	@DisplayName("2e, the selling store: the head office silent at call 1: this store's figures (300, the tier's fall),"
			+ " call 2 not made (one wait), one RETURN_NOT_CHECKED")
	void ownLoyaltyHeadOfficeSilent() throws Exception {
		LoyaltyMember member = loyalty.member("LYL-S01-000001", "Sami", "Ben Ali", "20000000", true,
				com.digithink.zsretail.core.model.enumeration.RecordOrigin.HEAD_OFFICE);
		SalesHeader original = twoA(member);
		OwnReturnGuard guard = own(true, ownLoyaltyClient(LiveAnswer.notAnswered(
				HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "timeout"))), ownCopies());
		set(guard, OwnReturnGuard.class, "modes", modes(true));

		ReturnHeader done = returns.processReturn(plainReturn(original), f.cashier);
		assertEquals(300, points(done, REVERSED), "half of 200 returned: 400 - 100 at 1 point per TND");
		assertEquals(Arrays.asList("own ticket " + original.getSalesNumber()), calls, "no call 2");
		assertTrue(ownCopies.isEmpty(), "no copy read for call 2");
		assertEquals(1, log.all("RETURN_NOT_CHECKED").size());
		assertTrue(log.only("RETURN_NOT_CHECKED").getDetails().contains("le headoffice ne répond pas"),
				log.only("RETURN_NOT_CHECKED").getDetails());
	}

	@Test
	@DisplayName("2e, the selling store: loyalty local, or the switch off: no call 1 for the points")
	void ownLoyaltyNotAsked() throws Exception {
		LoyaltyMember member = loyalty.member("LYL-S01-000001", "Sami", "Ben Ali", "20000000", true, null);
		OwnReturnGuard guard = own(true, ownLoyaltyClient(LiveAnswer.ok(new ForeignTicketDTO())), ownCopies());
		set(guard, OwnReturnGuard.class, "modes", modes(false));
		ReturnHeader done = returns.processReturn(plainReturn(twoA(member)), f.cashier);
		assertEquals(Arrays.asList("own return " + done.getReturnNumber()), calls, "call 2 only, as in 2d");

		calls.clear();
		guard = own(false, refusingMock(HeadOfficeClient.class),
				refusingMock(com.digithink.zsretail.store.holink.service.SalesDocumentSource.class));
		set(guard, OwnReturnGuard.class, "modes", modes(true));
		returns.processReturn(plainReturn(twoA(member)), f.cashier);
		assertTrue(calls.isEmpty());
	}

	private Object readExchangeField(String name) throws Exception {
		java.lang.reflect.Field field = ExchangeService.class.getDeclaredField(name);
		field.setAccessible(true);
		return field.get(exchange);
	}

	@Configuration
	@EnableTransactionManagement
	static class TransactionConfig {
		@Bean
		RecordingTransactions transactionManager() {
			return new RecordingTransactions();
		}
	}

	/** A transaction manager that only counts: its synchronizations run as a real one's (after commit, never on rollback). */
	static class RecordingTransactions extends AbstractPlatformTransactionManager {
		private static final long serialVersionUID = 1L;
		int commits;
		int rollbacks;

		@Override
		protected Object doGetTransaction() {
			return new Object();
		}

		@Override
		protected void doBegin(Object transaction, TransactionDefinition definition) {
			// nothing to open
		}

		@Override
		protected void doCommit(DefaultTransactionStatus status) {
			commits++;
		}

		@Override
		protected void doRollback(DefaultTransactionStatus status) {
			rollbacks++;
		}
	}
}
