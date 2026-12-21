package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import javax.persistence.Column;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.eventlog.EventCode;
import com.digithink.zsretail.core.eventlog.EventImportance;
import com.digithink.zsretail.core.eventlog.model.EventLogEntry;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodBehaviour;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.repository.PaymentRepository;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service._BaseService;
import com.digithink.zsretail.core.support.InMemoryEventLog;
import com.digithink.zsretail.store.dto.CloseSessionRequestDTO;
import com.digithink.zsretail.store.erp.repository.PaymentHeaderRepository;
import com.digithink.zsretail.store.eventlog.TillEvents;
import com.digithink.zsretail.store.model.ScannedTicketPayment;
import com.digithink.zsretail.store.model.SessionCashCount;
import com.digithink.zsretail.store.repository.ScannedTicketPaymentRepository;
import com.digithink.zsretail.store.repository.SessionCashCountRepository;
import com.digithink.zsretail.store.support.InMemoryRfid;
import com.digithink.zsretail.store.support.InMemoryTillRights;

/**
 * 3.11.0 (ZEN), point 2: the system amounts of the payment methods ticked "show the system amount at the count", never
 * cash; the cashier's closing traces the amounts shown that the cashier changed (SESSION_AMOUNTS_CHANGED). The session:
 * 100.000 opening; a sale paid 12.600 cash, 20.000 by card and a Servimax ticket (face 7.000, 6.300 applied); a sale paid
 * 15.500 by card, a Servimax (7.000, 6.300) and 30.000 by cheque; a cancelled sale's card and ticket left out. Ticked: the
 * card, the tickets, an old card switched off and never used, and the cash (by the data: ignored). So: card 35.500,
 * tickets 2 for 14.000; the cheque blind.
 */
class SessionSystemAmountsTest {

	private final UserAccount amira = user(5L, "amira");
	private final UserAccount karim = user(6L, "karim");
	private final PaymentMethod cash = method(1L, "ESP", "Espèces", PaymentMethodType.CLIENT_ESPECES, null, 1);
	private final PaymentMethod card = method(2L, "CB", "Carte bancaire", null, null, 2);
	private final PaymentMethod meal = method(3L, "TR", "Ticket Restaurant", null, PaymentMethodBehaviour.SCANNED_TICKETS, 3);
	private final PaymentMethod cheque = method(4L, "CHQ", "Chèque", PaymentMethodType.CLIENT_CHEQUE, null, 4);
	private final PaymentMethod oldCard = method(5L, "CB-OLD", "Ancienne carte", null, null, 0);

	private CashierSession session;
	private final List<SalesHeader> sales = new ArrayList<>();
	private final List<Payment> payments = new ArrayList<>();
	private final List<ScannedTicketPayment> tickets = new ArrayList<>();
	private long nextId = 100;

	private final InMemoryEventLog log = new InMemoryEventLog().logged(amira);
	private SessionSystemAmounts amounts;
	private CashierSessionService sessions;

	@BeforeEach
	void setUp() throws Exception {
		cash.setShowSystemAmountAtCount(true); // by the data: never shown
		card.setShowSystemAmountAtCount(true);
		meal.setShowSystemAmountAtCount(true);
		oldCard.setShowSystemAmountAtCount(true);
		oldCard.setActive(false);

		session = new CashierSession();
		session.setId(7L);
		session.setSessionNumber("SESSION261221001");
		session.setCashier(amira);
		session.setOpeningCash(100.0);
		session.setOpenedAt(LocalDateTime.of(2026, 12, 21, 8, 0));
		session.setStatus(SessionStatus.OPENED);

		SalesHeader first = sale(TransactionStatus.COMPLETED, 38.9);
		pay(first, cash, 12.6);
		pay(first, card, 20.0);
		ticket(pay(first, meal, 6.3), "7.000", "6.300");
		SalesHeader second = sale(TransactionStatus.COMPLETED, 51.8);
		pay(second, card, 15.5);
		ticket(pay(second, meal, 6.3), "7.000", "6.300");
		pay(second, cheque, 30.0);
		SalesHeader cancelled = sale(TransactionStatus.CANCELLED, 16.0);
		pay(cancelled, card, 9.0);
		ticket(pay(cancelled, meal, 7.0), "7.000", "7.000");

		List<PaymentMethod> methods = Arrays.asList(cash, card, meal, cheque, oldCard);
		CashierSessionRepository sessionRepo = proxy(CashierSessionRepository.class, (m, a) -> {
			if ("findById".equals(m) || "findByIdForUpdate".equals(m)) {
				return session.getId().equals(a[0]) ? Optional.of(session) : Optional.empty();
			}
			if ("findByCashierAndStatus".equals(m)) {
				return a[0] == session.getCashier() && a[1] == session.getStatus() ? Optional.of(session) : Optional.empty();
			}
			return "save".equals(m) ? a[0] : UNHANDLED;
		});
		SalesHeaderRepository salesRepo = proxy(SalesHeaderRepository.class, (m, a) -> {
			if ("findByCashierSession".equals(m)) return new ArrayList<>(sales);
			if ("findByCashierSessionAndStatus".equals(m)) {
				return sales.stream().filter(s -> s.getStatus() == a[1]).collect(Collectors.toList());
			}
			return UNHANDLED;
		});
		PaymentRepository paymentRepo = proxy(PaymentRepository.class, (m, a) -> {
			if ("findByCashierSession".equals(m)) {
				List<?> excluded = (List<?>) a[1];
				return payments.stream().filter(p -> !excluded.contains(p.getSalesHeader().getStatus()))
						.collect(Collectors.toList());
			}
			if ("findBySalesHeader".equals(m)) {
				return payments.stream().filter(p -> p.getSalesHeader() == a[0]).collect(Collectors.toList());
			}
			return UNHANDLED;
		});
		ReturnHeaderRepository returnRepo = proxy(ReturnHeaderRepository.class,
				(m, a) -> "findByCashierSession".equals(m) ? new ArrayList<>() : UNHANDLED);
		PaymentMethodRepository methodRepo = proxy(PaymentMethodRepository.class, (m, a) -> {
			if ("findByType".equals(m)) return a[0] == PaymentMethodType.CLIENT_ESPECES ? Optional.of(cash) : Optional.empty();
			if ("findById".equals(m)) return methods.stream().filter(pm -> pm.getId().equals(a[0])).findFirst();
			if ("findAll".equals(m)) return new ArrayList<>(methods);
			return UNHANDLED;
		});
		ScannedTicketPaymentRepository ticketRepo = proxy(ScannedTicketPaymentRepository.class, (m, a) -> {
			if (!"findByCashierSession".equals(m)) return UNHANDLED;
			List<?> excluded = (List<?>) a[1];
			return tickets.stream().filter(t -> !excluded.contains(t.getPayment().getSalesHeader().getStatus()))
					.collect(Collectors.toList());
		});
		CurrentUserProvider user = new CurrentUserProvider() {
			@Override
			public UserAccount getCurrentUser() {
				return amira;
			}

			@Override
			public String getCurrentUserName() {
				return "amira";
			}
		};
		amounts = new SessionSystemAmounts(paymentRepo, ticketRepo, methodRepo);

		sessions = new CashierSessionService();
		set(sessions, CashierSessionService.class, "cashierSessionRepository", sessionRepo);
		set(sessions, CashierSessionService.class, "salesHeaderRepository", salesRepo);
		set(sessions, CashierSessionService.class, "paymentRepository", paymentRepo);
		set(sessions, CashierSessionService.class, "returnHeaderRepository", returnRepo);
		set(sessions, CashierSessionService.class, "expectedCashSums",
				com.digithink.zsretail.store.support.InMemoryExpectedCash.over(salesRepo, paymentRepo, returnRepo));
		set(sessions, CashierSessionService.class, "paymentMethodRepository", methodRepo);
		set(sessions, CashierSessionService.class, "sessionCashCountRepository", proxy(SessionCashCountRepository.class,
				(m, a) -> "findByCashierSession".equals(m) ? new ArrayList<>() : UNHANDLED));
		set(sessions, CashierSessionService.class, "scannedTicketPaymentRepository", ticketRepo);
		set(sessions, CashierSessionService.class, "paymentHeaderRepository", proxy(PaymentHeaderRepository.class,
				(m, a) -> "findByCashierSession".equals(m) ? new ArrayList<>() : UNHANDLED));
		set(sessions, CashierSessionService.class, "tillRightsGuard", InMemoryTillRights.allowAll());
		set(sessions, CashierSessionService.class, "generalSetupRepository", proxy(GeneralSetupRepository.class,
				(m, a) -> {
					if (!"findByCode".equals(m)) return UNHANDLED;
					GeneralSetup on = new GeneralSetup();
					on.setCode((String) a[0]);
					on.setValeur("true");
					return "ENABLE_CASH_DISCREPANCY_CHECK".equals(a[0]) ? Optional.of(on) : Optional.empty();
				}));
		set(sessions, _BaseService.class, "currentUserProvider", user);
		set(sessions, CashierSessionService.class, "sessionCashCountService", new SessionCashCountService() {
			@Override
			public SessionCashCount save(SessionCashCount count) {
				return count;
			}
		});
		set(sessions, CashierSessionService.class, "sessionPosMachineService", new InMemoryRfid().sessionMachineService);
		set(sessions, CashierSessionService.class, "sessionSystemAmounts", amounts);
		set(sessions, CashierSessionService.class, "tillEvents", new TillEvents(log.eventLog()));
	}

	// ─── Fixtures ────────────────────────────────────────────────────

	private static PaymentMethod method(Long id, String code, String name, PaymentMethodType type,
			PaymentMethodBehaviour behaviour, int order) {
		PaymentMethod method = new PaymentMethod();
		method.setId(id);
		method.setCode(code);
		method.setName(name);
		method.setType(type);
		method.setBehaviour(behaviour != null ? behaviour : PaymentMethodBehaviour.AMOUNT);
		method.setDisplayOrder(order);
		return method;
	}

	private static UserAccount user(Long id, String login) {
		UserAccount user = new UserAccount();
		user.setId(id);
		user.setUsername(login);
		user.setFullName(login);
		return user;
	}

	private SalesHeader sale(TransactionStatus status, double total) {
		SalesHeader sale = new SalesHeader();
		sale.setId(nextId++);
		sale.setCashierSession(session);
		sale.setStatus(status);
		sale.setTotalAmount(total);
		sale.setDiscountAmount(0.0);
		sale.setChangeAmount(0.0);
		sales.add(sale);
		return sale;
	}

	private Payment pay(SalesHeader sale, PaymentMethod method, double amount) {
		Payment payment = new Payment();
		payment.setId(nextId++);
		payment.setSalesHeader(sale);
		payment.setPaymentMethod(method);
		payment.setTotalAmount(amount);
		payments.add(payment);
		return payment;
	}

	private void ticket(Payment payment, String face, String applied) {
		ScannedTicketPayment ticket = new ScannedTicketPayment();
		ticket.setId(nextId++);
		ticket.setPayment(payment);
		ticket.setIssuerName("Servimax Repas");
		ticket.setFaceValue(new BigDecimal(face));
		ticket.setCountedValue(new BigDecimal(applied));
		ticket.setAppliedAmount(new BigDecimal(applied));
		ticket.setExcessAmount(BigDecimal.ZERO);
		tickets.add(ticket);
	}

	private static void set(Object target, Class<?> declaring, String name, Object value) throws Exception {
		Field field = declaring.getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}

	private static CloseSessionRequestDTO.CashCountLineDTO line(Long methodId, double amount, int quantity) {
		CloseSessionRequestDTO.CashCountLineDTO line = new CloseSessionRequestDTO.CashCountLineDTO();
		line.setPaymentMethodId(methodId);
		line.setDenominationValue(amount);
		line.setQuantity(quantity);
		return line;
	}

	/** The cashier's closing (POST /close sets the flag), the cash right: 112.600. */
	private void close(boolean cashierClosing, CloseSessionRequestDTO.CashCountLineDTO... others) throws Exception {
		CloseSessionRequestDTO request = new CloseSessionRequestDTO();
		List<CloseSessionRequestDTO.CashCountLineDTO> lines = new ArrayList<>();
		lines.add(line(1L, 112.6, 1));
		lines.addAll(Arrays.asList(others));
		request.setCashCountLines(lines);
		request.setCashierClosing(cashierClosing);
		sessions.closeSessionWithCashCount(7L, request);
		assertEquals(SessionStatus.CLOSED, session.getStatus());
	}

	// ─── The call ────────────────────────────────────────────────────

	@Test
	@DisplayName("The rows: the ticked methods only, never cash, nor a ticked method switched off and unused; a scanned"
			+ " method's face total and number of tickets; the cancelled sale left out; the till's order")
	void rows() {
		List<SessionSystemAmounts.Row> rows = amounts.of(session);
		assertEquals(Arrays.asList("CB", "TR"), rows.stream().map(SessionSystemAmounts.Row::getCode)
				.collect(Collectors.toList()));
		assertEquals(new SessionSystemAmounts.Row(2L, "CB", "Carte bancaire", false, 35.5, null), rows.get(0));
		assertEquals(new SessionSystemAmounts.Row(3L, "TR", "Ticket Restaurant", true, 14.0, 2L), rows.get(1));

		pay(sales.get(0), oldCard, 4.0); // switched off since, but it took a payment in this session
		assertEquals(Arrays.asList("CB-OLD", "CB", "TR"), amounts.of(session).stream()
				.map(SessionSystemAmounts.Row::getCode).collect(Collectors.toList()));
	}

	@Test
	@DisplayName("Nothing ticked: no row and nothing read but the methods")
	void nothingTicked() {
		card.setShowSystemAmountAtCount(null);
		meal.setShowSystemAmountAtCount(false);
		oldCard.setShowSystemAmountAtCount(null);
		payments.clear(); // a read of the payments would find nothing anyway: the rows are empty
		assertTrue(amounts.of(session).isEmpty());
		assertFalse(cash.showsSystemAmountAtCount(), "the cash, ticked by the data, never");
	}

	@Test
	@DisplayName("The same figures as the session's details (history, verification)")
	@SuppressWarnings("unchecked")
	void sameAsDetails() {
		Map<String, Object> details = sessions.getSessionDetails(7L);
		List<Map<String, Object>> summary = (List<Map<String, Object>>) details.get("paymentSummary");
		for (SessionSystemAmounts.Row row : amounts.of(session)) {
			Map<String, Object> line = summary.stream().filter(r -> row.getCode().equals(r.get("code"))).findFirst().get();
			assertEquals((double) line.get("systemAmount"), row.getSystemAmount(), 0.0005, row.getCode());
			if (row.isScanned()) {
				assertEquals(line.get("systemCount"), row.getTicketCount());
			}
		}
	}

	@Test
	@DisplayName("GET /current/system-amounts: the caller's own open session only; another user, or none open: empty")
	void current() {
		assertEquals(2, sessions.currentSystemAmounts(amira).size());
		assertTrue(sessions.currentSystemAmounts(karim).isEmpty(), "not the caller's session");
		session.setStatus(SessionStatus.CLOSED);
		assertTrue(sessions.currentSystemAmounts(amira).isEmpty(), "no open session");
	}

	// ─── The closing ─────────────────────────────────────────────────

	@Test
	@DisplayName("Closing as shown (the card in two rows): no event but the closing's own")
	void unchanged() throws Exception {
		close(true, line(2L, 20.0, 1), line(2L, 15.5, 1), line(3L, 14.0, 2), line(4L, 25.0, 1));
		assertEquals(Arrays.asList("SESSION_CLOSED"), log.codes(), "the cheque, not shown, is not looked at");
	}

	@Test
	@DisplayName("A shown amount changed: ONE event (Notable), each changed method, system → declared; the totals as the"
			+ " change, the difference as the amount; written after the closing's")
	void changed() throws Exception {
		close(true, line(2L, 30.0, 1), line(3L, 14.0, 1));
		assertEquals(Arrays.asList("SESSION_CLOSED", "SESSION_AMOUNTS_CHANGED"), log.codes());
		EventLogEntry row = log.only("SESSION_AMOUNTS_CHANGED");
		assertEquals(EventImportance.NOTABLE, row.getImportance());
		assertEquals("SESSION261221001", row.getSessionNumber());
		assertEquals("amira", row.getUserLogin());
		assertEquals("Montants modifiés à la clôture de la session SESSION261221001 : Carte bancaire : système 35,500"
				+ " → déclaré 30,000 ; Ticket Restaurant : système 2 tickets, 14,000 → déclaré 1 ticket, 14,000.",
				row.getDetails());
		assertEquals("49,500", row.getOldValue());
		assertEquals("44,000", row.getNewValue());
		assertEquals(-5.5, row.getAmount(), 1e-9);
	}

	@Test
	@DisplayName("A shown method not sent counts as 0: a prefilled amount put to 0 is traced")
	void missingIsZero() throws Exception {
		close(true, line(3L, 14.0, 2));
		assertEquals("Montants modifiés à la clôture de la session SESSION261221001 : Carte bancaire : système 35,500"
				+ " → déclaré 0,000.", log.only("SESSION_AMOUNTS_CHANGED").getDetails());
	}

	@Test
	@DisplayName("The closing of a session by its id (not the cashier's own): nothing compared")
	void notTheCashiersClosing() throws Exception {
		close(false);
		assertEquals(Arrays.asList("SESSION_CLOSED"), log.codes());
	}

	@Test
	@DisplayName("Nothing ticked: the closing as before")
	void closingNothingTicked() throws Exception {
		card.setShowSystemAmountAtCount(null);
		meal.setShowSystemAmountAtCount(null);
		close(true);
		assertEquals(Arrays.asList("SESSION_CLOSED"), log.codes());
		assertNull(log.all("SESSION_AMOUNTS_CHANGED").stream().findFirst().orElse(null));
	}

	@Test
	@DisplayName("The catalogue: SESSION_AMOUNTS_CHANGED, a session's event, Notable, not sent by the till")
	void catalogue() {
		assertEquals(EventImportance.NOTABLE, EventCode.SESSION_AMOUNTS_CHANGED.getImportance());
		assertEquals(com.digithink.zsretail.core.eventlog.EventSubject.SESSION, EventCode.SESSION_AMOUNTS_CHANGED.getSubject());
		assertFalse(EventCode.FROM_TILL.contains(EventCode.SESSION_AMOUNTS_CHANGED));
	}

	@Test
	@DisplayName("db/3.11.0/update.sql: one nullable bit column, added only where it is missing, no data")
	void script() throws Exception {
		Column mapped = PaymentMethod.class.getDeclaredField("showSystemAmountAtCount").getAnnotation(Column.class);
		assertTrue(mapped.nullable());
		try (InputStream in = getClass().getResourceAsStream("/db/3.11.0/update.sql")) {
			String whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			String section = whole.substring(whole.indexOf("-- >>> section payment-method-system-amount"),
					whole.indexOf("-- <<< section payment-method-system-amount")).replaceAll("(?m)^--.*$", " ")
					.replaceAll("\\s+", " ").trim();
			assertEquals("IF OBJECT_ID(N'payment_method', N'U') IS NOT NULL AND COL_LENGTH(N'payment_method', N'"
					+ mapped.name() + "') IS NULL alter table payment_method add " + mapped.name() + " bit; GO", section);
		}
	}
}
