package com.digithink.zsretail.store.cashierchange;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static com.digithink.zsretail.store.support.InMemorySessionFigures.set;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Field;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import javax.persistence.Entity;
import javax.persistence.criteria.CriteriaBuilder;
import javax.persistence.criteria.CriteriaQuery;
import javax.persistence.criteria.Root;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;

import com.digithink.zsretail.core.model.BadgeScanLog;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.BadgePermission;
import com.digithink.zsretail.core.model.enumeration.CounterType;
import com.digithink.zsretail.core.model.enumeration.GrantedBy;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.model.enumeration.ReturnType;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.store.cashdifference.CashDifferencesDTO;
import com.digithink.zsretail.store.cashdifference.CashDifferencesDTO.Line;
import com.digithink.zsretail.store.cashdifference.CashDifferencesDTO.WatchRow;
import com.digithink.zsretail.store.cashdifference.CashDifferencesExcel;
import com.digithink.zsretail.store.cashdifference.CashDifferencesService;
import com.digithink.zsretail.store.cashdifference.CashWatchRepository;
import com.digithink.zsretail.store.cashierchange.dto.DifferencePartDTO;
import com.digithink.zsretail.store.cashierchange.dto.SessionCashiersDTO;
import com.digithink.zsretail.store.cashierchange.model.CashierChange;
import com.digithink.zsretail.store.cashierchange.model.DrawerCount;
import com.digithink.zsretail.store.cashierchange.repository.CashierChangeRepository;
import com.digithink.zsretail.store.cashierchange.service.HolderDifferences;
import com.digithink.zsretail.store.cashierchange.service.HolderDifferences.Part;
import com.digithink.zsretail.store.cashierchange.service.HolderDifferences.Split;
import com.digithink.zsretail.store.cashierchange.service.SessionCashiers;
import com.digithink.zsretail.store.cashierchange.service.SessionOpeners;
import com.digithink.zsretail.store.cashmovement.model.CashMovement;
import com.digithink.zsretail.store.cashmovement.model.CashMovementType;
import com.digithink.zsretail.store.cashmovement.model.OpeningFloat;
import com.digithink.zsretail.store.cashmovement.repository.OpeningFloatRepository;
import com.digithink.zsretail.store.cashmovement.repository.OpeningUnverifiedRepository;
import com.digithink.zsretail.store.cashmovement.service.DrawerHandoverService;
import com.digithink.zsretail.store.model.PaymentChangeLog;
import com.digithink.zsretail.store.model.SessionCashCount;
import com.digithink.zsretail.store.posmachine.repository.SessionPosMachineRepository;
import com.digithink.zsretail.store.posmachine.service.SessionPosMachineService;
import com.digithink.zsretail.store.repository.ExpectedCashRepository;
import com.digithink.zsretail.store.repository.PaymentChangeLogRepository;
import com.digithink.zsretail.store.repository.SessionCashCountRepository;
import com.digithink.zsretail.store.repository.SessionFiguresRepository;
import com.digithink.zsretail.store.service.ExpectedCashSums;
import com.digithink.zsretail.store.service.SessionFiguresService;
import com.digithink.zsretail.store.service.SqlExpectedCashSums;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.9.0, "passation de caisse" step 6 B4 (docs/modules/cashier-change.md, "The difference per cashier"): a session's cash
 * difference split between its cashiers, over H2 with the real queries. Opening 200; the hours are those of one day. The
 * closing's check and event on the cashier's own part are DrawerTakingTest's. Each split is checked to add up.
 */
class HolderDifferencesTest {

	private static SessionFactory factory;

	private Session db;
	private HolderDifferences differences;
	private CashierSession session;
	private UserAccount a;
	private UserAccount b;
	private UserAccount c;
	private PaymentMethod cash;
	private PaymentMethod card;
	private int tickets;

	@BeforeAll
	static void database() throws Exception {
		Configuration configuration = new Configuration();
		ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
		scan.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
		for (String root : new String[] { "com.digithink.zsretail.core", "com.digithink.zsretail.store" }) {
			for (BeanDefinition entity : scan.findCandidateComponents(root)) {
				configuration.addAnnotatedClass(Class.forName(entity.getBeanClassName()));
			}
		}
		configuration.setPhysicalNamingStrategy(new SpringPhysicalNamingStrategy());
		configuration.setImplicitNamingStrategy(new SpringImplicitNamingStrategy());
		factory = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:holderdifferences;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
	}

	@AfterAll
	static void closeFactory() {
		factory.close();
	}

	@BeforeEach
	void store() {
		db = factory.openSession();
		db.beginTransaction();
		JpaRepositoryFactory jpa = new JpaRepositoryFactory(db);
		differences = new HolderDifferences(jpa.getRepository(CashierChangeRepository.class),
				jpa.getRepository(PaymentChangeLogRepository.class), jpa.getRepository(SessionCashCountRepository.class));
		a = user("A");
		b = user("B");
		c = user("C");
		cash = method("ESP", PaymentMethodType.CLIENT_ESPECES);
		card = method("TPE", PaymentMethodType.CLIENT_TPE);
		session = new CashierSession();
		session.setSessionNumber("S1");
		session.setOpenedAt(at(8));
		session.setOpeningCash(200.0);
		session.setCashier(a);
		db.persist(session);
		db.persist(CashierChange.open(session, c, at(8)));
		db.persist(CashierChange.take(session, a, a, at(8), null));
	}

	@AfterEach
	void end() {
		db.getTransaction().rollback();
		db.close();
	}

	private static LocalDateTime at(double hour) {
		return LocalDateTime.of(2026, 12, 17, 0, 0).plusMinutes(Math.round(hour * 60));
	}

	private UserAccount user(String name) {
		UserAccount user = new UserAccount();
		user.setUsername(name);
		user.setPassword("-");
		user.setFullName(name);
		db.persist(user);
		return user;
	}

	private PaymentMethod method(String code, PaymentMethodType type) {
		PaymentMethod method = new PaymentMethod();
		method.setCode(code);
		method.setName(code);
		method.setType(type);
		db.persist(method);
		return method;
	}

	private static DrawerCount counted(double counted, double expected, UserAccount by) {
		return DrawerCount.counted(counted, expected, by, by);
	}

	private void change(UserAccount from, UserAccount to, double hour, DrawerCount count) {
		db.persist(CashierChange.change(session, from, to, to, at(hour), count));
		session.setCashier(to);
	}

	/** The cashier's closing: the cash row and a card row, which is no cash. */
	private void closed(double expected, double counted) {
		session.setStatus(SessionStatus.CLOSED);
		session.setRealCash(expected);
		session.setPosUserClosureCash(counted + 500);
		row(CounterType.POS_USER, cash, counted);
		row(CounterType.POS_USER, card, 500);
	}

	/** The responsible's clôture: the cash without a method. */
	private void verified(double counted) {
		session.setStatus(SessionStatus.TERMINATED);
		session.setResponsibleClosureCash(counted + 500);
		row(CounterType.RESPONSIBLE, null, counted);
		row(CounterType.RESPONSIBLE, card, 500);
	}

	private void row(CounterType by, PaymentMethod method, double total) {
		SessionCashCount row = new SessionCashCount();
		row.setCashierSession(session);
		row.setCounterType(by);
		row.setPaymentMethod(method);
		row.setDenominationValue(total);
		row.setQuantity(1);
		row.setLineTotal(total);
		db.persist(row);
	}

	private Split split(boolean amountsVisible) {
		db.flush();
		return differences.of(Collections.singletonList(session), amountsVisible).get(session.getId());
	}

	/** "A -2.0", "A+B -4.0", "B -2.0 after"; the parts' sum is checked against the session's difference. */
	private List<String> parts(double total) {
		Split split = split(true);
		assertEquals(total, split.getDifference(), 1e-9);
		assertEquals(total, split.getParts().stream().mapToDouble(Part::getDifference).sum(), 1e-9);
		return split.getParts().stream().map(p -> String.join("+", p.names()) + " " + p.getDifference()
				+ (p.isAfterClosing() ? " after" : "")).collect(Collectors.toList());
	}

	private Payment paid(double amount, double change, PaymentMethod method, double hour) {
		SalesHeader ticket = new SalesHeader();
		ticket.setSalesNumber("T" + ++tickets);
		ticket.setCashierSession(session);
		ticket.setStatus(TransactionStatus.COMPLETED);
		ticket.setCreatedByUser(session.getCashier());
		ticket.setTotalAmount(amount - change);
		ticket.setChangeAmount(change);
		db.persist(ticket);
		Payment payment = new Payment();
		payment.setSalesHeader(ticket);
		payment.setPaymentMethod(method);
		payment.setTotalAmount(amount);
		payment.setCreatedAt(at(hour));
		db.persist(payment);
		return payment;
	}

	/** As SalesHeaderService.changePaymentMethod: the payment, the ticket's change, the log. */
	private void changed(Payment payment, PaymentMethod to, double changeAfter, double hour) {
		SalesHeader ticket = payment.getSalesHeader();
		PaymentChangeLog log = new PaymentChangeLog();
		log.setSalesHeader(ticket);
		log.setPayment(payment);
		log.setOldPaymentMethod(payment.getPaymentMethod());
		log.setNewPaymentMethod(to);
		log.setAmount(payment.getTotalAmount());
		log.setChangeAmountOld(ticket.getChangeAmount());
		log.setChangeAmountNew(changeAfter);
		log.setCreatedAt(at(hour));
		db.persist(log);
		payment.setPaymentMethod(to);
		ticket.setChangeAmount(changeAfter);
	}

	/** The session's expected cash now, by the closing's own queries. */
	private double expectedNow() throws ReflectiveOperationException {
		db.flush();
		SqlExpectedCashSums sql = new SqlExpectedCashSums();
		Field repository = SqlExpectedCashSums.class.getDeclaredField("repository");
		repository.setAccessible(true);
		repository.set(sql, new JpaRepositoryFactory(db).getRepository(ExpectedCashRepository.class));
		ExpectedCashSums.Sums sums = sql.of(Collections.singletonList(session)).get(session.getId());
		return 200 + sums.cashPaid - sums.changeGiven - sums.simpleReturns;
	}

	// ─── The worked examples ─────────────────────────────────────────

	@Test
	@DisplayName("Opening 200, A sells 100 and counts 298, B sells 50 and closes at 347: A -2, B -1, session -3; at 348: B 0,"
			+ " session -2. The card rows are no cash")
	void twoCashiers() {
		change(a, b, 12, counted(298, 300, a));
		assertEquals(Arrays.asList("A -2.0"), parts(-2), "open: as far as the last count");
		closed(350, 347);
		assertEquals(Arrays.asList("A -2.0", "B -1.0"), parts(-3));
		db.createQuery("UPDATE SessionCashCount SET lineTotal = 348 WHERE paymentMethod = :cash").setParameter("cash", cash)
				.executeUpdate();
		assertEquals(Arrays.asList("A -2.0", "B 0.0"), parts(-2));
	}

	@Test
	@DisplayName("A sells 100 and skips, B sells 50 and counts 346, C sells 100 and closes at 445: A and B share -4, C -1")
	void skippedIsShared() {
		change(a, b, 11, DrawerCount.skipped(a, a));
		change(b, c, 13, counted(346, 350, b));
		closed(450, 445);
		assertEquals(Arrays.asList("A+B -4.0", "C -1.0"), parts(-5));
		assertTrue(split(true).getParts().get(0).isShared());
	}

	@Test
	@DisplayName("The responsible then counts 345: B's -1 stays, -2 after the closing on B, who closed; the same count adds"
			+ " no part; a total without a row is read")
	void afterTheClosing() {
		change(a, b, 12, counted(298, 300, a));
		closed(350, 347);
		verified(345);
		assertEquals(Arrays.asList("A -2.0", "B -1.0", "B -2.0 after"), parts(-5));
		db.createQuery("DELETE FROM SessionCashCount WHERE counterType = :r").setParameter("r", CounterType.RESPONSIBLE)
				.executeUpdate();
		session.setResponsibleClosureCash(347.0);
		assertEquals(Arrays.asList("A -2.0", "B -1.0"), parts(-3));
		session.setResponsibleClosureCash(349.5);
		assertEquals(Arrays.asList("A -2.0", "B -1.0", "B 2.5 after"), parts(-0.5));
	}

	@Test
	@DisplayName("A's cash ticket of 20 changed to card after A's count: the correction on A, B's part does not move, the"
			+ " frozen line neither; back to cash: as before")
	void paymentChangedAfterTheCount() throws Exception {
		Payment ofA = paid(20, 0, cash, 10);
		paid(80, 0, cash, 11);
		change(a, b, 12, counted(298, 300, a));
		paid(50, 0, cash, 13);
		closed(350, 347);
		assertEquals(350, expectedNow(), 1e-9);
		assertEquals(Arrays.asList("A -2.0", "B -1.0"), parts(-3));

		changed(ofA, card, 0, 14);
		assertEquals(330, expectedNow(), 1e-9);
		session.setRealCash(330.0); // as recalculateRealCashForClosedSession
		assertEquals(Arrays.asList("A 18.0", "B -1.0"), parts(17));
		assertEquals(300.0, db.createQuery("SELECT c.expectedCash FROM CashierChange c WHERE c.expectedCash IS NOT NULL",
				Double.class).getSingleResult(), "never rewritten");

		changed(ofA, cash, 0, 15);
		session.setRealCash(expectedNow());
		assertEquals(Arrays.asList("A -2.0", "B -1.0"), parts(-3));
	}

	@Test
	@DisplayName("No count in the session: one part with everybody who held it, the whole difference, the clôture's once"
			+ " done; a session without a line: its cashier; nothing while it is open")
	void withoutACount() {
		change(a, b, 11, null);
		assertNull(split(true));
		closed(350, 347);
		assertEquals(Arrays.asList("A+B -3.0"), parts(-3));
		assertFalse(split(true).isCounted());
		assertNull(differences.ofClosing(session, 350, 347), "the closing is checked on the whole session");
		verified(345);
		assertEquals(Arrays.asList("A+B -5.0"), parts(-5));
		db.createQuery("DELETE FROM CashierChange").executeUpdate();
		assertEquals(Arrays.asList("B -5.0"), parts(-5));
	}

	// ─── The other cases ─────────────────────────────────────────────

	@Test
	@DisplayName("The change given counts too, from cash and to cash; a change made before the count, or of a ticket paid"
			+ " after it, corrects nothing")
	void paymentChangesAndTheChangeGiven() throws Exception {
		Payment withChange = paid(50, 30, cash, 9); // 20 in the drawer
		Payment byCard = paid(40, 0, card, 9.5);
		Payment before = paid(10, 0, card, 10);
		changed(before, cash, 0, 11); // known by the count
		double expected = expectedNow();
		assertEquals(230, expected, 1e-9);
		change(a, b, 12, counted(230, expected, a));
		Payment ofB = paid(5, 0, cash, 13);

		changed(withChange, card, 0, 14);
		changed(byCard, cash, 0, 14.5);
		double atTheCount = expectedNow() - 5; // without B's ticket
		changed(ofB, card, 0, 15);
		closed(expectedNow(), expectedNow());
		assertEquals(250, atTheCount, 1e-9);
		assertEquals(Arrays.asList("A -20.0", "B 20.0"), parts(0));
	}

	@Test
	@DisplayName("Missing then counted by the next one: on who left; the same cashier back: one stretch, theirs alone; a"
			+ " cashier who counts, comes back and closes: their last part only at the closing")
	void missingAndBack() {
		db.persist(CashierChange.leave(session, a, a, at(9), DrawerCount.missing()));
		db.persist(CashierChange.take(session, a, a, at(10), null));
		db.persist(CashierChange.leave(session, a, a, at(11), DrawerCount.missing()));
		db.persist(CashierChange.take(session, b, b, at(12), DrawerCount.counted(296, 300, b, a)));
		change(b, a, 14, counted(345, 350, b));
		db.flush();
		HolderDifferences.Closing closing = differences.ofClosing(session, 360, 354.5);
		assertEquals(Arrays.asList("A"), closing.getPart().names());
		assertEquals(-0.5, closing.getPart().getDifference(), 1e-9);
		assertEquals(355.0, closing.getExpected(), 1e-9);
		closed(360, 354.5);
		assertEquals(Arrays.asList("A -4.0", "B -1.0", "A -0.5"), parts(-5.5));
	}

	@Test
	@DisplayName("Counted once, then a skip until the closing: who skipped and who closes share the last part")
	void sharedClosing() {
		change(a, b, 11, counted(300, 300, a));
		change(b, c, 13, DrawerCount.skipped(b, b));
		db.flush();
		assertEquals(Arrays.asList("B", "C"), differences.ofClosing(session, 400, 397).getPart().names());
		closed(400, 397);
		assertEquals(Arrays.asList("A 0.0", "B+C -3.0"), parts(-3));
	}

	@Test
	@DisplayName("To the millime, the parts add up; without \"Voir montants session\" nothing until the clôture")
	void millimesAndHidden() {
		change(a, b, 11, counted(299.9, 300.033, a));
		change(b, c, 13, counted(349.955, 350.1, b));
		closed(400.201, 400.004);
		assertEquals(Arrays.asList("A -0.133", "B -0.012", "C -0.052"), parts(-0.197));
		assertNull(split(false));
		verified(400.004);
		assertEquals(3, split(false).getParts().size());
	}

	// ─── The screens and the exports (step 6 B5), "À surveiller" (B6) ─

	/** "Écarts de caisse" over the same database; {@code split} false: as before B5. */
	private CashDifferencesDTO page(boolean split, Long cashierId, boolean amountsVisible) {
		db.flush();
		JpaRepositoryFactory jpa = new JpaRepositoryFactory(db);
		CashierChangeRepository changes = jpa.getRepository(CashierChangeRepository.class);
		SessionPosMachineService machines = new SessionPosMachineService(null,
				jpa.getRepository(SessionPosMachineRepository.class), null, null);
		DrawerHandoverService handover = new DrawerHandoverService(null, jpa.getRepository(OpeningFloatRepository.class),
				machines, jpa.getRepository(OpeningUnverifiedRepository.class));
		SessionFiguresRepository figures = jpa.getRepository(SessionFiguresRepository.class);
		SessionFiguresService sessionFigures = new SessionFiguresService();
		set(sessionFigures, "figures", figures);
		set(sessionFigures, "sessionPosMachineService", machines);
		set(sessionFigures, "drawerHandoverService", handover);
		set(sessionFigures, "sessionCashiers", new SessionCashiers(changes, differences));
		CashDifferencesService service = new CashDifferencesService();
		set(service, "figures", figures);
		set(service, "sessionFigures", sessionFigures);
		set(service, "drawerHandoverService", handover);
		set(service, "watchRepository", jpa.getRepository(CashWatchRepository.class));
		set(service, "sessionOpeners", new SessionOpeners(changes));
		if (split) {
			set(service, "holderDifferences", differences);
		}
		LocalDate day = at(8).toLocalDate();
		return service.all(new CashDifferencesService.Filter(day, day, null, cashierId, true), amountsVisible);
	}

	private SessionCashiersDTO details(Double closingTotal, Double finalTotal) {
		db.flush();
		return new SessionCashiers(new JpaRepositoryFactory(db).getRepository(CashierChangeRepository.class), differences)
				.details(session, new ArrayList<>(), new ArrayList<>(), closingTotal, finalTotal);
	}

	private SessionCashiersDTO ticket(boolean amountsVisible) {
		db.flush();
		return new SessionCashiers(new JpaRepositoryFactory(db).getRepository(CashierChangeRepository.class), differences)
				.ticket(session, new ArrayList<>(), new ArrayList<>(), amountsVisible);
	}

	/** "CASHIER A -2.0/-2.0 >A": the kind, who, the closing's and the clôture's part, who it counts for. */
	private static List<String> dtos(List<DifferencePartDTO> parts) {
		return parts.stream().map(p -> p.getKind() + " " + String.join("+", p.getCashiers()) + " "
				+ p.getClosingDifference() + "/" + p.getFinalClosingDifference() + " >" + p.getCashierName())
				.collect(Collectors.toList());
	}

	private static List<String> perCashier(CashDifferencesDTO page) {
		return page.getCashiers().stream().map(r -> r.getCashierName() + " " + r.getSessions() + " " + r.getClosingTotal()
				+ "/" + r.getFinalClosingTotal()).collect(Collectors.toList());
	}

	/** Nothing of a session's line or of the total moved; the parts add up to the line. */
	private void sameTotals(CashDifferencesDTO before, CashDifferencesDTO after) {
		assertEquals(before.getTotal(), after.getTotal());
		assertEquals(before.getWatchTotal(), after.getWatchTotal());
		assertEquals(before.getPeriodSessions(), after.getPeriodSessions());
		for (int i = 0; i < before.getContent().size(); i++) {
			Line line = after.getContent().get(i);
			assertEquals(before.getContent().get(i).getClosingDifference(), line.getClosingDifference());
			assertEquals(before.getContent().get(i).getFinalClosingDifference(), line.getFinalClosingDifference());
			if (line.getClosingDifference() != null) {
				assertEquals(line.getClosingDifference(), line.getDifferenceParts().stream()
						.mapToDouble(DifferencePartDTO::getClosingDifference).sum(), 1e-9);
			}
			if (line.getFinalClosingDifference() != null) {
				assertEquals(line.getFinalClosingDifference(), line.getDifferenceParts().stream()
						.mapToDouble(DifferencePartDTO::getFinalClosingDifference).sum(), 1e-9);
			}
		}
	}

	/** A -2, B -1, the cards -5; the clôture 2 below the closing. */
	private void aMinus2bMinus1cardMinus5() {
		paid(100, 0, cash, 10);
		change(a, b, 12, counted(298, 300, a));
		paid(50, 0, cash, 13);
		paid(505, 0, card, 14);
		closed(350, 347);
	}

	@Test
	@DisplayName("Écarts de caisse: the line's total as before, its parts (the cards shared, after the closing apart), \"Par"
			+ " caissier\" by the parts, the total the same")
	void cashDifferencesPage() {
		aMinus2bMinus1cardMinus5();
		CashDifferencesDTO closing = page(true, null, true);
		sameTotals(page(false, null, true), closing);
		assertEquals(-8.0, closing.getContent().get(0).getClosingDifference());
		assertEquals(Arrays.asList("CASHIER A -2.0/null >A", "CASHIER B -1.0/null >B", "OTHER_METHODS A+B -5.0/null >B"),
				dtos(closing.getContent().get(0).getDifferenceParts()));
		assertEquals(Arrays.asList("A 1 -2.0/0.0", "B 1 -6.0/0.0"), perCashier(closing));
		assertEquals(Arrays.asList("A", "B"), closing.getContent().get(0).getSharedCashiers(), "the cards are");

		verified(345);
		CashDifferencesDTO verified = page(true, null, true);
		sameTotals(page(false, null, true), verified);
		assertEquals(Arrays.asList("CASHIER A -2.0/-2.0 >A", "CASHIER B -1.0/-1.0 >B", "AFTER_CLOSING B 0.0/-2.0 >B",
				"OTHER_METHODS A+B -5.0/-5.0 >B"), dtos(verified.getContent().get(0).getDifferenceParts()));
		assertEquals(Arrays.asList("A 1 -2.0/-2.0", "B 1 -6.0/-8.0"), perCashier(verified));
	}

	@Test
	@DisplayName("The filter: every session the cashier held, in Écarts de caisse and the Sessions list; the line whole, the"
			+ " summary theirs")
	void filterByHolder() {
		aMinus2bMinus1cardMinus5();
		CashDifferencesDTO ofA = page(true, a.getId(), true);
		assertEquals(-8.0, ofA.getContent().get(0).getClosingDifference());
		assertEquals(Arrays.asList("A 1 -2.0/0.0"), perCashier(ofA));
		assertEquals(-2.0, ofA.getTotal().getClosingTotal());
		assertEquals(1, ofA.getWatch().size());
		assertEquals(-6.0, page(true, b.getId(), true).getTotal().getClosingTotal());
		assertEquals(1, page(true, c.getId(), true).getPeriodSessions(), "C opened it only: their opening part");
		assertEquals(0, page(true, c.getId(), true).getListedSessions());
		assertEquals(1, held(a));
		assertEquals(1, held(b));
		assertEquals(0, held(c), "opening is not holding");
	}

	private int held(UserAccount user) {
		CriteriaBuilder cb = db.getCriteriaBuilder();
		CriteriaQuery<CashierSession> query = cb.createQuery(CashierSession.class);
		Root<CashierSession> root = query.from(CashierSession.class);
		query.select(root).where(SessionCashiers.heldBy(root, user.getId(), query, cb));
		return db.createQuery(query).getResultList().size();
	}

	@Test
	@DisplayName("A -2 and B +2: the session, right on the whole, is listed with its parts; the totals stay 0")
	void missingAndExtraListed() {
		paid(100, 0, cash, 10);
		change(a, b, 12, counted(298, 300, a));
		paid(500, 0, card, 13);
		closed(300, 300);
		verified(300);
		assertEquals(0, page(false, null, true).getListedSessions());
		CashDifferencesDTO page = page(true, null, true);
		assertEquals(1, page.getListedSessions());
		assertEquals(0.0, page.getContent().get(0).getClosingDifference());
		assertNull(page.getContent().get(0).getSharedCashiers());
		assertEquals(Arrays.asList("A 1 -2.0/-2.0", "B 1 2.0/2.0"), perCashier(page));
		assertEquals(0.0, page.getTotal().getClosingTotal());
		assertEquals(0.0, page.getTotal().getClosingShortage());
	}

	@Test
	@DisplayName("A shared session nobody counted: the page, the details and the ticket exactly as before")
	void notCountedAsBefore() {
		ObjectMapper json = new ObjectMapper().findAndRegisterModules();
		paid(150, 0, cash, 10);
		change(a, b, 12, null);
		paid(505, 0, card, 13);
		closed(350, 347);
		verified(345);
		assertEquals(json.valueToTree(page(false, null, true)).toString(), json.valueToTree(page(true, null, true)).toString());
		JsonNode details = json.valueToTree(details(-8.0, -10.0));
		assertFalse(details.has("differenceParts"));
		assertFalse(details.get("cashiers").get(0).has("cashDifference"));
		for (JsonNode change : details.get("changes")) {
			assertEquals(5, change.size(), "the five fields of step 5");
		}
		assertFalse(json.valueToTree(ticket(true)).has("differenceParts"));
	}

	@Test
	@DisplayName("A, B, then A again without a count: the shared part counts for A, the last of the stretch")
	void lastOfTheStretch() {
		change(a, b, 10, DrawerCount.skipped(a, a));
		change(b, a, 11, DrawerCount.skipped(b, b));
		change(a, c, 12, counted(196, 200, a));
		paid(500, 0, card, 13);
		closed(200, 196);
		CashDifferencesDTO page = page(true, null, true);
		assertEquals(Arrays.asList("CASHIER A+B -4.0/null >A", "CASHIER C 0.0/null >C"),
				dtos(page.getContent().get(0).getDifferenceParts()));
		assertEquals(Arrays.asList("A 1 -4.0/0.0", "B 0 0.0/0.0", "C 1 0.0/0.0"), perCashier(page));
	}

	@Test
	@DisplayName("Without \"Voir montants session\": no part on the page nor on the ticket until the clôture; the details"
			+ " keep the states and the names without an amount")
	void hiddenUntilTheClosure() {
		aMinus2bMinus1cardMinus5();
		CashDifferencesDTO page = page(true, null, false);
		assertNull(page.getContent().get(0).getDifferenceParts());
		assertTrue(page.getContent().get(0).isClosingDifferenceHidden());
		assertNull(ticket(false).getDifferenceParts());
		assertNull(ticket(false).getCashiers().get(0).getCashDifference());
		assertEquals(2, ticket(true).getDifferenceParts().size(), "the cash only: the cards are the CONTRÔLE's");

		SessionCashiersDTO hidden = details(-8.0, null).hideAmounts();
		JsonNode json = new ObjectMapper().findAndRegisterModules().valueToTree(hidden);
		assertFalse(json.has("differenceParts"));
		JsonNode change = json.get("changes").get(2);
		assertEquals("COUNTED", change.get("countState").asText());
		assertEquals("A", change.get("countedByName").asText());
		assertFalse(json.toString().contains("countedCash") || json.toString().contains("countExpectedCash")
				|| json.toString().contains("countDifference") || json.toString().contains("cashDifference"));

		verified(345);
		assertNotNull(page(true, null, false).getContent().get(0).getDifferenceParts());
		assertEquals(3, ticket(false).getDifferenceParts().size());
	}

	@Test
	@DisplayName("The details: each count on its line (skipped; missing, then counted by the next one; expected and"
			+ " difference since the count before), each cashier's own difference; one cashier alone who counted is told too")
	void sessionDetails() {
		change(a, b, 10, counted(198, 200, a));
		change(b, c, 11, DrawerCount.skipped(b, b));
		db.persist(CashierChange.leave(session, c, c, at(12), DrawerCount.missing()));
		db.persist(CashierChange.take(session, a, a, at(13), DrawerCount.counted(195, 200, a, c)));
		session.setCashier(a);
		closed(200, 196);
		SessionCashiersDTO details = details(-4.0, null);
		assertEquals(Arrays.asList("null null null null null", "null null null null null", "COUNTED false A 200.0 -2.0",
				"SKIPPED null null null null", "MISSING null null null null", "COUNTED true A 198.0 -3.0"),
				details.getChanges().stream().map(x -> x.getCountState() + " " + x.getCountedByNext() + " "
						+ x.getCountedByName() + " " + x.getCountExpectedCash() + " " + x.getCountDifference())
						.collect(Collectors.toList()));
		assertEquals("C", details.getChanges().get(5).getCountedForName());
		assertEquals(195.0, details.getChanges().get(5).getCountedCash());
		assertEquals(Arrays.asList("A -1.0", "B null", "C null"), details.getCashiers().stream()
				.map(x -> x.getName() + " " + x.getCashDifference()).collect(Collectors.toList()), "A: -2 and +1");
		assertEquals(Arrays.asList("CASHIER A -2.0/null >A", "CASHIER B+C -3.0/null >C", "CASHIER A 1.0/null >A"),
				dtos(details.getDifferenceParts()));

		db.createQuery("DELETE FROM CashierChange").executeUpdate();
		db.persist(CashierChange.take(session, a, a, at(8), null));
		assertNull(details(-4.0, null), "one cashier, no count: as before");
		db.persist(CashierChange.leave(session, a, a, at(9), counted(199, 200, a)));
		assertEquals(1, details(-4.0, null).getCashiers().size());
		assertEquals(0, details(-4.0, null).getPassations());
		assertNull(ticket(true), "a ticket has no block for one cashier");
	}

	@Test
	@DisplayName("Who opened the session and held it before another one: found once under their filter, with the opening gap")
	void openerWhoHeld() {
		OpeningFloat opening = new OpeningFloat();
		opening.setSessionId(session.getId());
		opening.setSession(session);
		opening.setProposedFloat(205.0);
		opening.setOpeningGap(-5.0);
		db.persist(opening);
		change(a, c, 10, counted(200, 200, a));
		change(c, b, 11, counted(197, 200, c));
		paid(500, 0, card, 12);
		closed(200, 197);
		CashDifferencesDTO ofC = page(true, c.getId(), true);
		assertEquals(1, ofC.getPeriodSessions());
		assertEquals(1, ofC.getListedSessions());
		assertEquals(Arrays.asList("C 1 -3.0/0.0"), perCashier(ofC));
		assertEquals(-5.0, ofC.getTotal().getOpeningGapTotal());
		assertEquals(0.0, page(true, b.getId(), true).getTotal().getOpeningGapTotal());
		sameTotals(page(false, null, true), page(true, null, true));
	}

	@Test
	@DisplayName("The last count of a drawer (Caisse en direct): the last one counted, whatever came after")
	void lastCount() {
		SessionOpeners openers = new SessionOpeners(new JpaRepositoryFactory(db).getRepository(CashierChangeRepository.class));
		List<Long> ids = Collections.singletonList(session.getId());
		db.flush();
		assertNull(openers.lastChanges(ids).get(session.getId()).getCountedAt());
		change(a, b, 10, counted(200, 200, a));
		change(b, c, 11, DrawerCount.skipped(b, b));
		db.flush();
		assertEquals(at(10), openers.lastChanges(ids).get(session.getId()).getCountedAt());
		assertEquals(at(11), openers.lastChanges(ids).get(session.getId()).getAt());
	}

	@Test
	@DisplayName("Excel: the sheet \"Écarts par caissier\" when a listed session has a count, none else; the first sheet as"
			+ " before")
	void excel() throws Exception {
		aMinus2bMinus1cardMinus5();
		verified(345);
		try (XSSFWorkbook before = new XSSFWorkbook(new ByteArrayInputStream(CashDifferencesExcel.of(page(false, null, true))));
				XSSFWorkbook now = new XSSFWorkbook(new ByteArrayInputStream(CashDifferencesExcel.of(page(true, null, true))))) {
			assertNull(before.getSheet("Écarts par caissier"));
			assertEquals(cells(before.getSheetAt(0)), cells(now.getSheetAt(0)));
			List<String> rows = cells(now.getSheet("Écarts par caissier"));
			assertTrue(rows.contains("Espèces|A|A|-2.0|-2.0"), rows.toString());
			assertTrue(rows.contains("Espèces|B|B|-1.0|-1.0"));
			assertTrue(rows.contains("Après la fermeture|B|B||-2.0"));
			assertTrue(rows.contains("Autres moyens de paiement (partagé)|A, B|B|-5.0|-5.0"));
		}
	}

	/** The rows' cells; those of the parts without their session and hour. */
	private static List<String> cells(Sheet sheet) {
		List<String> rows = new ArrayList<>();
		for (Row row : sheet) {
			List<String> cells = new ArrayList<>();
			row.forEach(cell -> cells.add(cell.toString()));
			rows.add(String.join("|", "S1".equals(cells.get(0)) && cells.size() == 7 ? cells.subList(2, 7) : cells));
		}
		return rows;
	}

	@Test
	@DisplayName("À surveiller, no count in the session: each ticket, cancelled ticket, discount, return, cash movement and"
			+ " refused scan for its own user, the session's cashier without one; the total is everybody's")
	void watchPerOwnUser() {
		paid(100, 0, cash, 9).getSalesHeader().setDiscountAmount(4.0); // A
		paid(30, 0, cash, 9.5).getSalesHeader().setStatus(TransactionStatus.CANCELLED); // A
		change(a, b, 12, null);
		paid(50, 0, cash, 13); // B
		paid(20, 0, cash, 13).getSalesHeader().setCreatedByUser(null); // nobody: B's, the session's cashier
		ReturnHeader back = new ReturnHeader();
		back.setReturnNumber("R1");
		back.setCashierSession(session);
		back.setReturnType(ReturnType.RETURN_VOUCHER);
		back.setTotalReturnAmount(7.0);
		back.setCreatedByUser(a);
		db.persist(back);
		CashMovement expense = new CashMovement();
		expense.setNumber("M1");
		expense.setCashierSession(session);
		expense.setType(CashMovementType.DEPENSE);
		expense.setAmount(6.0);
		expense.setDoneBy(a);
		expense.setAuthorisedBy(c);
		expense.setGrantedBy(GrantedBy.values()[0]);
		expense.setMovedAt(at(10));
		db.persist(expense);
		for (UserAccount user : Arrays.asList(a, a, c)) {
			BadgeScanLog refused = new BadgeScanLog();
			refused.setScannedBy(user);
			refused.setFunctionality(BadgePermission.values()[0]);
			refused.setSuccess(false);
			refused.setSessionId(session.getId());
			db.persist(refused);
		}
		CashDifferencesDTO page = page(true, null, true);
		assertEquals(Arrays.asList("A 1 1/30.0 1/7.0 1/4.0 1/6.0 2", "B 2 0/0.0 0/0.0 0/0.0 0/0.0 0",
				"C 0 0/0.0 0/0.0 0/0.0 0/0.0 1"), page.getWatch().stream().map(this::watch).collect(Collectors.toList()));
		assertEquals("null 3 1/30.0 1/7.0 1/4.0 1/6.0 3", watch(page.getWatchTotal()));
		assertEquals(Collections.singletonList(session.getId()), page.getWatchTotal().getSessionIds());
		CashDifferencesDTO ofA = page(true, a.getId(), true);
		assertEquals(1, ofA.getWatch().size());
		assertEquals("null 1 1/30.0 1/7.0 1/4.0 1/6.0 2", watch(ofA.getWatchTotal()));
	}

	private String watch(WatchRow r) {
		return r.getCashierName() + " " + r.getTickets() + " " + r.getCancelledCount() + "/" + r.getCancelledAmount() + " "
				+ r.getReturnsCount() + "/" + r.getReturnsAmount() + " " + r.getDiscountTickets() + "/" + r.getDiscountAmount()
				+ " " + r.getExpenseCount() + "/" + r.getExpenseAmount() + " " + r.getRefusedAuthorisations();
	}
}
