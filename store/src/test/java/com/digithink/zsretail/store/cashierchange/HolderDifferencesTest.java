package com.digithink.zsretail.store.cashierchange;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import javax.persistence.Entity;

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

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.CounterType;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.store.cashierchange.model.CashierChange;
import com.digithink.zsretail.store.cashierchange.model.DrawerCount;
import com.digithink.zsretail.store.cashierchange.repository.CashierChangeRepository;
import com.digithink.zsretail.store.cashierchange.service.HolderDifferences;
import com.digithink.zsretail.store.cashierchange.service.HolderDifferences.Part;
import com.digithink.zsretail.store.cashierchange.service.HolderDifferences.Split;
import com.digithink.zsretail.store.model.PaymentChangeLog;
import com.digithink.zsretail.store.model.SessionCashCount;
import com.digithink.zsretail.store.repository.ExpectedCashRepository;
import com.digithink.zsretail.store.repository.PaymentChangeLogRepository;
import com.digithink.zsretail.store.repository.SessionCashCountRepository;
import com.digithink.zsretail.store.service.ExpectedCashSums;
import com.digithink.zsretail.store.service.SqlExpectedCashSums;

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
}
