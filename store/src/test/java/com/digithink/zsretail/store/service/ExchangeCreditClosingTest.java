package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Field;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.stream.Collectors;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.ResolvableType;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.model.enumeration.ReturnType;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.repository.PaymentRepository;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.UserAccountRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.support.JpaContext;
import com.digithink.zsretail.store.cashdifference.CashDifferencesDTO;
import com.digithink.zsretail.store.cashdifference.CashDifferencesExcel;
import com.digithink.zsretail.store.cashdifference.CashDifferencesService;
import com.digithink.zsretail.store.dto.CloseSessionRequestDTO;
import com.digithink.zsretail.store.dto.SessionDashboardDTO;
import com.digithink.zsretail.store.dto.SessionReportTicketDTO;
import com.digithink.zsretail.store.dto.SessionReportTicketDTO.ControlLine;
import com.digithink.zsretail.store.repository.ScannedTicketPaymentRepository;
import com.digithink.zsretail.store.support.InMemoryExpectedCash;
import com.digithink.zsretail.store.support.InMemoryRfid;
import com.digithink.zsretail.store.support.InMemorySessionFigures;
import com.digithink.zsretail.store.support.InMemoryTillRights;

/**
 * 3.12.0: the credit of an exchange is not money to count (ExchangeCredits; docs/modules/cash-sessions.md, "The credit of
 * an exchange"), on H2 with the real repositories, so the queries and the Sessions list's filter too. A real paper voucher
 * is paid with the same method and does not change. Every session opens with 200.000. The one of the screen test: three
 * exchanges, credits 100.000 + 59.700 + 50.000 = 209.700, and 230.100 paid in cash: 430.100 expected.
 */
class ExchangeCreditClosingTest {

	private static final String VOUCHER = "RETURN_VOUCHER";

	private static AnnotationConfigApplicationContext context;
	private static TransactionTemplate transaction;
	private static CashierSessionService sessions;
	private static SessionReportService reports;
	private static CashDifferencesService differences;
	private static SessionSystemAmounts systemAmounts;
	private static SessionFiguresService figures;
	private static PaymentMethod cash;
	private static PaymentMethod voucher;
	private static int next = 1;

	/** Each test its cashier, so "Écarts de caisse" and the Sessions list read only its sessions. */
	private final UserAccount cashier = user("cashier" + next++);

	@BeforeAll
	static void database() throws Exception {
		CurrentUserProvider users = mock(CurrentUserProvider.class);
		when(users.getCurrentUserName()).thenReturn("amira");
		when(users.currentUserHasPermission(anyString())).thenReturn(true);
		Map<String, Object> file = new HashMap<>();
		file.put("node.type", "STORE");
		context = JpaContext.start("exchangecredit", "store", file, users, mock(ApplicationModeService.class),
				SessionCashCountService.class);
		transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
		InMemorySessionFigures none = new InMemorySessionFigures();

		figures = new SessionFiguresService();
		wire(figures);
		set(figures, "sessionPosMachineService", none.machines);
		systemAmounts = new SessionSystemAmounts(context.getBean(PaymentRepository.class),
				context.getBean(ScannedTicketPaymentRepository.class), context.getBean(PaymentMethodRepository.class));
		sessions = new CashierSessionService();
		wire(sessions);
		set(sessions, "tillRightsGuard", InMemoryTillRights.allowAll());
		set(sessions, "sessionPosMachineService", new InMemoryRfid().sessionMachineService);
		set(sessions, "sessionFiguresService", figures);
		set(sessions, "sessionSystemAmounts", systemAmounts);
		set(sessions, "expectedCashSums", InMemoryExpectedCash.over(context.getBean(SalesHeaderRepository.class),
				context.getBean(PaymentRepository.class), context.getBean(ReturnHeaderRepository.class)));
		reports = new SessionReportService();
		wire(reports);
		set(reports, "cashierSessionService", sessions);
		set(reports, "sessionPosMachineService", new InMemoryRfid().sessionMachineService);
		differences = new CashDifferencesService();
		wire(differences);
		set(differences, "sessionFigures", figures);
		set(differences, "drawerHandoverService", none.handover);

		cash = method("CLIENT_ESPECES", "Espèces", PaymentMethodType.CLIENT_ESPECES, 1);
		voucher = method(VOUCHER, "Bon de Retour", PaymentMethodType.RETURN_VOUCHER, 2);
	}

	@AfterAll
	static void close() {
		context.close();
	}

	// ─── Fixtures ────────────────────────────────────────────────────

	private static void wire(Object service) throws Exception {
		for (Class<?> type = service.getClass(); type != Object.class; type = type.getSuperclass()) {
			for (Field field : type.getDeclaredFields()) {
				if (field.isAnnotationPresent(Autowired.class)) {
					field.setAccessible(true);
					field.set(service, context.getBeanProvider(ResolvableType.forField(field)).getIfUnique());
				}
			}
		}
	}

	private static void set(Object target, String name, Object value) throws Exception {
		Field field = target.getClass().getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}

	private static PaymentMethod method(String code, String name, PaymentMethodType type, int order) {
		PaymentMethod method = new PaymentMethod();
		method.setCode(code);
		method.setName(name);
		method.setType(type);
		method.setDisplayOrder(order);
		return context.getBean(PaymentMethodRepository.class).save(method);
	}

	private static UserAccount user(String login) {
		UserAccount user = new UserAccount();
		user.setUsername(login);
		user.setFullName(login);
		user.setPassword("-");
		return context.getBean(UserAccountRepository.class).save(user);
	}

	private Long open() {
		CashierSession session = new CashierSession();
		session.setSessionNumber("SESSION" + next++);
		session.setCashier(cashier);
		session.setOpenedAt(LocalDateTime.now());
		session.setOpeningCash(200.0);
		return context.getBean(CashierSessionRepository.class).save(session).getId();
	}

	/** One ticket: the credit of its exchange (0: none, a plain sale), a paper voucher (0: none), the cash. */
	private void ticket(Long sessionId, UserAccount user, TransactionStatus status, double credit, double paper, double inCash) {
		CashierSession session = context.getBean(CashierSessionRepository.class).findById(sessionId).get();
		SalesHeader sale = new SalesHeader();
		sale.setSalesNumber("T" + next++);
		sale.setCashierSession(session);
		sale.setCreatedByUser(user);
		sale.setStatus(status);
		sale.setTotalAmount(credit + paper + inCash);
		sale = context.getBean(SalesHeaderRepository.class).save(sale);
		if (credit > 0) { // the exchange's return, a voucher return as every exchange's, and the credit it pays
			ReturnHeader back = new ReturnHeader();
			back.setReturnNumber("R" + next++);
			back.setCashierSession(session);
			back.setReturnType(ReturnType.RETURN_VOUCHER);
			back.setTotalReturnAmount(credit);
			back.setExchangeSalesHeaderId(sale.getId());
			context.getBean(ReturnHeaderRepository.class).save(back);
			pay(sale, voucher, credit, true);
		}
		if (paper > 0) {
			pay(sale, voucher, paper, false);
		}
		if (inCash > 0) {
			pay(sale, cash, inCash, false);
		}
	}

	private void ticket(Long sessionId, double credit, double paper, double inCash) {
		ticket(sessionId, cashier, TransactionStatus.COMPLETED, credit, paper, inCash);
	}

	private static void pay(SalesHeader sale, PaymentMethod method, double amount, boolean credit) {
		Payment payment = new Payment();
		payment.setSalesHeader(sale);
		payment.setPaymentMethod(method);
		payment.setTotalAmount(amount);
		payment.setExchangeCredit(credit ? Boolean.TRUE : null);
		context.getBean(PaymentRepository.class).save(payment);
	}

	/** The three exchanges of the screen test: 209.700 of credits, 230.100 in cash. */
	private Long threeExchanges() {
		Long id = open();
		ticket(id, 100.0, 0, 50.1);
		ticket(id, 59.7, 0, 80.0);
		ticket(id, 50.0, 0, 100.0);
		return id;
	}

	private static <R> R done(Callable<R> call) {
		return transaction.execute(status -> {
			try {
				return call.call();
			} catch (RuntimeException e) {
				throw e;
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		});
	}

	/** The cashier's closing: the cash, and the vouchers when counted (null: the row is not sent). */
	private static void cashierCloses(Long id, double inCash, Double vouchers) {
		cashierCloses(id, inCash, vouchers, false);
	}

	/** {@code confirmed}: the cash is not the one expected, and the cashier said so. */
	private static void cashierCloses(Long id, double inCash, Double vouchers, boolean confirmed) {
		CloseSessionRequestDTO request = new CloseSessionRequestDTO();
		List<CloseSessionRequestDTO.CashCountLineDTO> lines = new ArrayList<>();
		lines.add(line(cash, inCash));
		if (vouchers != null) {
			lines.add(line(voucher, vouchers));
		}
		request.setCashCountLines(lines);
		request.setCashierClosing(true);
		request.setDiscrepancyConfirmed(confirmed);
		done(() -> sessions.closeSessionWithCashCount(id, request));
	}

	private static CloseSessionRequestDTO.CashCountLineDTO line(PaymentMethod method, double amount) {
		CloseSessionRequestDTO.CashCountLineDTO line = new CloseSessionRequestDTO.CashCountLineDTO();
		line.setPaymentMethodId(method.getId());
		line.setDenominationValue(amount);
		line.setQuantity(1);
		return line;
	}

	/** The responsible's final closing. */
	private static void finalClosing(Long id, double inCash, Double vouchers) {
		List<Map<String, Object>> details = new ArrayList<>();
		details.add(detail(cash, inCash));
		if (vouchers != null) {
			details.add(detail(voucher, vouchers));
		}
		done(() -> sessions.verifySession(id, inCash + (vouchers == null ? 0.0 : vouchers), null, null, details, "NONE", null));
	}

	private static Map<String, Object> detail(PaymentMethod method, double amount) {
		Map<String, Object> detail = new HashMap<>();
		detail.put("code", method.getCode());
		detail.put("amount", amount);
		return detail;
	}

	// ─── What is read ────────────────────────────────────────────────

	private static Map<String, Object> details(Long id) {
		return done(() -> sessions.getSessionDetails(id));
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> summary(Map<String, Object> details) {
		return (List<Map<String, Object>>) details.get("paymentSummary");
	}

	private static Map<String, Object> row(Map<String, Object> details, PaymentMethod method) {
		return summary(details).stream().filter(r -> method.getCode().equals(r.get("code"))).findFirst().orElse(null);
	}

	/** The "Totals" line of the details' window: the sum of the rows' system amounts. */
	private static double totalSystem(Map<String, Object> details) {
		return summary(details).stream().mapToDouble(r -> (Double) r.get("systemAmount")).sum();
	}

	@SuppressWarnings("unchecked")
	private List<SessionDashboardDTO> list(String differenceSign) {
		return (List<SessionDashboardDTO>) done(() -> sessions.getSessionHistory(null, null, null, null, null,
				cashier.getId().toString(), null, null, null, null, differenceSign, null, 0, 50, true)).get("content");
	}

	private List<Long> found(String differenceSign) {
		return list(differenceSign).stream().map(SessionDashboardDTO::getId).sorted().collect(Collectors.toList());
	}

	private CashDifferencesDTO cashDifferences() {
		return done(() -> differences.all(new CashDifferencesService.Filter(LocalDate.now().minusDays(1),
				LocalDate.now().plusDays(1), null, cashier.getId()), true));
	}

	private static List<Long> notCounted(Long id) {
		return done(() -> sessions.methodsNotCounted(context.getBean(CashierSessionRepository.class).findById(id).get()));
	}

	private static List<String> methodsOfTheTill(Long id) {
		return done(() -> sessions.sessionPaymentMethods(context.getBean(CashierSessionRepository.class).findById(id).get())
				.stream().map(PaymentMethod::getCode).collect(Collectors.toList()));
	}

	private static ControlLine control(SessionReportTicketDTO ticket, PaymentMethod method) {
		return ticket.getControl().stream().filter(c -> method.getCode().equals(c.getCode())).findFirst().orElse(null);
	}

	private static double paid(SessionReportTicketDTO ticket, PaymentMethod method) {
		return ticket.getPayments().stream().filter(p -> method.getCode().equals(p.getCode())).findFirst().get().getAmount();
	}

	private static SessionReportTicketDTO ticketOf(Long id) {
		return done(() -> reports.build(id));
	}

	/** The cashier's and the responsible's difference, the same in the details and in the Sessions list. */
	private void assertDifferences(Long id, Double cashiers, Double responsibles) {
		SessionDashboardDTO detail = (SessionDashboardDTO) details(id).get("session");
		SessionDashboardDTO listed = list(null).stream().filter(s -> s.getId().equals(id)).findFirst().get();
		assertEquals(cashiers, detail.getCashDifference());
		assertEquals(responsibles, detail.getResponsibleDifference());
		assertEquals(cashiers, listed.getCashDifference());
		assertEquals(responsibles, listed.getResponsibleDifference());
	}

	// ─── Only exchanges ──────────────────────────────────────────────

	@Test
	@DisplayName("Only exchanges (209.700 of credits), 430.100 counted: no difference at the closing and at the final closing,"
			+ " in the details, the Sessions list and its filter; the credit shown on its row, not expected")
	void onlyExchanges() {
		Long id = threeExchanges();
		assertEquals(Arrays.asList(voucher.getId()), notCounted(id), "the closing window does not ask \"Bon de Retour\"");
		assertEquals(Arrays.asList("CLIENT_ESPECES"), methodsOfTheTill(id));
		cashierCloses(id, 430.1, null);

		assertDifferences(id, 0.0, null);
		Map<String, Object> details = details(id);
		assertEquals(430.1, totalSystem(details), 1e-9, "the Totals line: the cash alone");
		Map<String, Object> credit = row(details, voucher);
		assertEquals(0.0, credit.get("systemAmount"));
		assertNull(credit.get("deltaPOS"));
		assertEquals(false, credit.get("systemOnly"));
		assertEquals(209.7, credit.get("exchangeCreditAmount"));
		assertEquals(3L, credit.get("exchangeCreditCount"));
		assertEquals(true, credit.get("exchangeCreditOnly"));
		assertEquals(439.8, (Double) details.get("totalSalesAmount"), 1e-9, "the sales do not change");
		assertEquals(3L, details.get("exchangesCount"));
		assertEquals(209.7, details.get("exchangesAmount"));
		assertEquals(Arrays.asList(id), found("ZERO"));
		assertEquals(Collections.emptyList(), found("NEGATIVE"));
		assertEquals(Collections.emptyList(), found("POSITIVE"), "a sum of doubles, not exactly 0");

		finalClosing(id, 430.1, null);
		assertDifferences(id, 0.0, 0.0);
		assertEquals(Arrays.asList(id), found("ZERO"));
		assertEquals(Collections.emptyList(), found("NEGATIVE"));
	}

	@Test
	@DisplayName("Only exchanges, 5.000 missing in the drawer: -5.000, the cash's alone; found by the filter")
	void onlyExchangesShort() {
		Long id = threeExchanges();
		cashierCloses(id, 425.1, null, true);
		finalClosing(id, 431.1, null);
		assertDifferences(id, -5.0, 1.0);
		assertEquals(Arrays.asList(id), found("POSITIVE"), "the final closing's, as before");
		CashDifferencesDTO page = cashDifferences();
		assertEquals(-5.0, page.getTotal().getClosingTotal(), 1e-9);
		assertEquals(-5.0, page.getTotal().getClosingShortage(), 1e-9);
		assertEquals(1.0, page.getTotal().getFinalClosingTotal(), 1e-9);
	}

	@Test
	@DisplayName("Only exchanges: the ticket X and the ticket Z ask nothing of \"Bon de Retour\"; PAIEMENTS and RETOURS as before")
	void ticketsXAndZ() {
		Long id = threeExchanges();
		SessionReportTicketDTO x = ticketOf(id);
		assertEquals("X", x.getType());
		assertNull(control(x, voucher));
		assertEquals(430.1, control(x, cash).getExpected());
		cashierCloses(id, 430.1, null);
		SessionReportTicketDTO z = ticketOf(id);
		assertNull(control(z, voucher), "no line expected 209.700 and not declared");
		assertEquals(0.0, control(z, cash).getDifference());
		assertEquals(209.7, paid(z, voucher), "PAIEMENTS adds up to the sales, the credit in it");
		assertEquals(209.7, z.getReturns().getTotalAmount());
		finalClosing(id, 430.1, null);
		assertNull(control(ticketOf(id), voucher));
		assertTrue(ticketOf(id).getVerification().getLines().stream().noneMatch(l -> VOUCHER.equals(l.getCode())));
	}

	@Test
	@DisplayName("A credit typed on \"Bon de Retour\" before the correction, to balance the session: a surplus of that amount")
	void creditTypedBefore() {
		Long id = threeExchanges();
		cashierCloses(id, 430.1, 209.7);
		assertDifferences(id, 209.7, null);
		assertEquals(209.7, row(details(id), voucher).get("deltaPOS"));
		ControlLine line = control(ticketOf(id), voucher);
		assertEquals(0.0, line.getExpected());
		assertEquals(209.7, line.getDifference());
	}

	// ─── Only paper vouchers ─────────────────────────────────────────

	@Test
	@DisplayName("Only paper vouchers: expected and counted as before, a voucher missing is a shortage; nothing said of exchanges")
	void onlyPaperVouchers() {
		Long right = open();
		ticket(right, 0, 40.0, 20.0);
		assertEquals(Collections.emptyList(), notCounted(right));
		assertEquals(Arrays.asList(VOUCHER, "CLIENT_ESPECES"), methodsOfTheTill(right));
		cashierCloses(right, 220.0, 40.0);
		finalClosing(right, 220.0, 40.0);
		assertDifferences(right, 0.0, 0.0);
		Map<String, Object> row = row(details(right), voucher);
		assertEquals(40.0, row.get("systemAmount"));
		assertEquals(0.0, row.get("deltaPOS"));
		assertEquals(0.0, row.get("deltaResp"));
		assertFalse(row.containsKey("exchangeCreditAmount") || row.containsKey("exchangeCreditCount")
				|| row.containsKey("exchangeCreditOnly"), "the answer of before");
		assertEquals(40.0, control(ticketOf(right), voucher).getExpected());

		Long missing = open();
		ticket(missing, 0, 40.0, 20.0);
		cashierCloses(missing, 220.0, null);
		assertDifferences(missing, -40.0, null);
		assertEquals(true, row(details(missing), voucher).get("systemOnly"), "a line of the final closing, to count");
		assertEquals(Arrays.asList(missing), found("NEGATIVE"));
		assertEquals(Arrays.asList(right), found("ZERO"));
		assertEquals(-40.0, cashDifferences().getTotal().getClosingShortage(), 1e-9);
	}

	// ─── Both ────────────────────────────────────────────────────────

	@Test
	@DisplayName("Exchanges and a paper voucher: only the paper is expected, counted and in the difference")
	void both() {
		Long right = threeExchanges();
		ticket(right, 0, 40.0, 0);
		assertEquals(Collections.emptyList(), notCounted(right), "there is a paper to count");
		assertEquals(Arrays.asList("CLIENT_ESPECES", VOUCHER), methodsOfTheTill(right));
		cashierCloses(right, 430.1, 40.0);
		finalClosing(right, 430.1, 40.0);
		assertDifferences(right, 0.0, 0.0);
		Map<String, Object> row = row(details(right), voucher);
		assertEquals(40.0, row.get("systemAmount"));
		assertEquals(1L, row.get("ticketCount"), "the ticket of the paper");
		assertEquals(0.0, row.get("deltaPOS"));
		assertEquals(209.7, row.get("exchangeCreditAmount"));
		assertEquals(false, row.get("exchangeCreditOnly"));
		SessionReportTicketDTO z = ticketOf(right);
		assertEquals(40.0, control(z, voucher).getExpected());
		assertEquals(0.0, control(z, voucher).getDifference());
		assertEquals(249.7, paid(z, voucher), 1e-9);

		Long missing = threeExchanges();
		ticket(missing, 0, 40.0, 0);
		cashierCloses(missing, 430.1, null);
		assertDifferences(missing, -40.0, null);
		assertEquals(true, row(details(missing), voucher).get("systemOnly"));
	}

	@Test
	@DisplayName("A paper voucher on the exchange's own new ticket: the credit out, the paper expected")
	void paperOnTheExchangesTicket() {
		Long id = open();
		ticket(id, 100.0, 40.0, 10.0);
		cashierCloses(id, 210.0, 40.0);
		assertDifferences(id, 0.0, null);
		assertEquals(40.0, row(details(id), voucher).get("systemAmount"));
	}

	// ─── None ────────────────────────────────────────────────────────

	@Test
	@DisplayName("Neither: as before, no row \"Bon de Retour\"; a cancelled exchange ticket is not read")
	void none() {
		Long id = open();
		ticket(id, 0, 0, 30.0);
		ticket(id, cashier, TransactionStatus.CANCELLED, 70.0, 0, 5.0);
		assertEquals(Collections.emptyList(), notCounted(id), "no voucher at all: the window's row as before");
		cashierCloses(id, 230.0, null);
		finalClosing(id, 228.0, null);
		assertDifferences(id, 0.0, -2.0);
		assertNull(row(details(id), voucher));
		assertEquals(Arrays.asList(id), found("NEGATIVE"));
	}

	// ─── "Écarts de caisse" ──────────────────────────────────────────

	@Test
	@DisplayName("Écarts de caisse: a right session with exchanges is not listed; the totals and the Excel hold the paper"
			+ " voucher missing and the cash missing, never a credit")
	void cashDifferencesTotals() throws Exception {
		Long exchanges = threeExchanges();
		cashierCloses(exchanges, 430.1, null);
		finalClosing(exchanges, 430.1, null);
		assertEquals(0, cashDifferences().getListedSessions());
		assertEquals(0.0, cashDifferences().getTotal().getClosingShortage(), 1e-9);

		Long both = threeExchanges(); // the paper voucher missing at both closings
		ticket(both, 0, 40.0, 0);
		cashierCloses(both, 430.1, null);
		finalClosing(both, 430.1, null);
		Long plain = open(); // 3.000 missing at the cashier's closing
		ticket(plain, 0, 0, 30.0);
		cashierCloses(plain, 227.0, null, true);
		finalClosing(plain, 230.0, null);

		CashDifferencesDTO page = cashDifferences();
		assertEquals(3, page.getPeriodSessions());
		assertEquals(2, page.getListedSessions());
		assertEquals(-43.0, page.getTotal().getClosingTotal(), 1e-9);
		assertEquals(-43.0, page.getTotal().getClosingShortage(), 1e-9);
		assertEquals(-40.0, page.getTotal().getFinalClosingTotal(), 1e-9);
		assertEquals(-43.0, page.getCashiers().get(0).getClosingShortage(), 1e-9, "the cashier's row");
		try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(CashDifferencesExcel.of(page)))) {
			List<Double> numbers = new ArrayList<>();
			book.forEach(sheet -> sheet.forEach(r -> r.forEach(cell -> {
				if (cell.getCellType() == org.apache.poi.ss.usermodel.CellType.NUMERIC) {
					numbers.add(cell.getNumericCellValue());
				}
			})));
			assertTrue(numbers.contains(-43.0), numbers.toString());
			assertTrue(numbers.stream().noneMatch(n -> Math.abs(n) > 200 && Math.abs(n) < 300), numbers.toString());
		}
	}

	@Test
	@DisplayName("The figures per user add up to the session's: each credit on its own ticket's user")
	void figuresPerUser() {
		UserAccount other = user("other" + next++);
		Long id = open();
		ticket(id, 100.0, 0, 50.0);
		ticket(id, other, TransactionStatus.COMPLETED, 30.0, 0, 0);
		ticket(id, other, TransactionStatus.PENDING, 11.0, 0, 0);
		SessionFiguresService.Figures session = done(() -> figures.of(Arrays.asList(id))).get(id);
		assertEquals(130.0, session.exchangeCredit(), 1e-9);
		assertEquals(-130.0, session.systemExtra(), 1e-9);
		Map<Long, SessionFiguresService.Figures> users = session.byUser(cashier.getId());
		assertEquals(100.0, users.get(cashier.getId()).exchangeCredit(), 1e-9);
		assertEquals(30.0, users.get(other.getId()).exchangeCredit(), 1e-9);
	}

	// ─── The count at the till, the rights ───────────────────────────

	@Test
	@DisplayName("\"Bon de Retour\" ticked to show its system amount at the count: no row with only credits, the paper's"
			+ " amount alone with both; the closing without the row is no amount changed")
	void systemAmountsAtTheCount() {
		voucher.setShowSystemAmountAtCount(true);
		context.getBean(PaymentMethodRepository.class).save(voucher);
		try {
			CashierSessionRepository all = context.getBean(CashierSessionRepository.class);
			Long only = threeExchanges();
			assertTrue(done(() -> systemAmounts.of(all.findById(only).get())).isEmpty());
			assertTrue(done(() -> systemAmounts.changedAtClosing(all.findById(only).get(), Collections.emptyList())).isEmpty());
			ticket(only, 0, 40.0, 0);
			List<SessionSystemAmounts.Row> rows = done(() -> systemAmounts.of(all.findById(only).get()));
			assertEquals(1, rows.size());
			assertEquals(40.0, rows.get(0).getSystemAmount());
			Long none = open();
			assertEquals(0.0, done(() -> systemAmounts.of(all.findById(none).get())).get(0).getSystemAmount(),
					"no voucher at all: the row at 0, as before");
		} finally {
			voucher.setShowSystemAmountAtCount(null);
			context.getBean(PaymentMethodRepository.class).save(voucher);
		}
	}

	@Test
	@DisplayName("Without \"Voir montants session\": the credits' amount is not sent, their number is")
	void amountsHidden() {
		Long id = threeExchanges();
		cashierCloses(id, 430.1, null);
		Map<String, Object> details = details(id);
		SessionAmounts.maskDetails(details);
		Map<String, Object> row = row(details, voucher);
		assertTrue(row.containsKey("exchangeCreditAmount"));
		assertNull(row.get("exchangeCreditAmount"));
		assertEquals(3L, row.get("exchangeCreditCount"));
		assertEquals(true, row.get("exchangeCreditOnly"));
	}
}
