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
		set(returns, ReturnHeaderService.class, "tillRightsGuard", InMemoryTillRights.allowAll());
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
		assertEquals(Boolean.TRUE, paid.get(0).getExchangeCredit());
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
