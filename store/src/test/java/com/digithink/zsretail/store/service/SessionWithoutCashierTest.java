package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import javax.persistence.Entity;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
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
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.store.dto.SessionDashboardDTO;
import com.digithink.zsretail.store.livecash.LiveCashRepository;
import com.digithink.zsretail.store.posmachine.model.PosMachine;
import com.digithink.zsretail.store.posmachine.model.SessionPosMachine;
import com.digithink.zsretail.store.posmachine.repository.SessionPosMachineRepository;
import com.digithink.zsretail.store.repository.SessionFiguresRepository;

/**
 * 3.9.0, "passation de caisse" (docs/modules/cashier-change.md): a session may have no cashier (a drawer that waits). No
 * service makes one yet; this test writes one by hand and reads it by every query that joins the session's cashier, on
 * H2: the session, its tickets and its POS machine are never silently left out. Session S1 has amira, S2 nobody; one
 * ticket in each, made by amira.
 */
class SessionWithoutCashierTest {

	private static final LocalDate DAY = LocalDate.of(2026, 12, 16);

	private static SessionFactory sessions;
	private static Session session;
	private static Long waitingId;
	private static Long ticketId;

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
		sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:withoutcashier;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
		session = sessions.openSession();
		session.beginTransaction();
		UserAccount amira = new UserAccount();
		amira.setUsername("amira");
		amira.setPassword("-");
		amira.setFullName("Amira Ben Salem");
		session.persist(amira);
		CashierSession held = till("S1", amira, 8);
		CashierSession waiting = till("S2", null, 9);
		PosMachine machine = new PosMachine();
		machine.setName("Caisse 2");
		machine.setIpAddress("10.0.0.2");
		session.persist(machine);
		session.persist(new SessionPosMachine(waiting, machine));
		ticket("T1", held, amira, 10.0);
		ticketId = ticket("T2", waiting, amira, 20.0).getId();
		waitingId = waiting.getId();
		session.getTransaction().commit();
	}

	@AfterAll
	static void close() {
		session.close();
		sessions.close();
	}

	@BeforeEach
	void readAgain() {
		session.clear();
	}

	private static CashierSession till(String number, UserAccount cashier, int hour) {
		CashierSession till = new CashierSession();
		till.setSessionNumber(number);
		till.setCashier(cashier);
		till.setOpenedAt(DAY.atTime(hour, 0));
		till.setOpeningCash(200.0);
		session.persist(till);
		return till;
	}

	private static SalesHeader ticket(String number, CashierSession till, UserAccount user, double total) {
		SalesHeader ticket = new SalesHeader();
		ticket.setSalesNumber(number);
		ticket.setSalesDate(DAY.atTime(10, 0));
		ticket.setStatus(TransactionStatus.COMPLETED);
		ticket.setCashierSession(till);
		ticket.setCreatedByUser(user);
		ticket.setTotalAmount(total);
		session.persist(ticket);
		return ticket;
	}

	private static <T> T repository(Class<T> type) {
		return new JpaRepositoryFactory(session).getRepository(type);
	}

	private static void inject(Object target, String field)
			throws Exception {
		Field em = target.getClass().getDeclaredField(field);
		em.setAccessible(true);
		em.set(target, session);
	}

	private static List<String> numbers(List<CashierSession> found) {
		return found.stream().map(CashierSession::getSessionNumber).sorted().collect(Collectors.toList());
	}

	@Test
	@DisplayName("Read by its id, by its status, through its ticket and its POS machine: the session is there, its cashier null")
	void read() {
		CashierSessionRepository repository = repository(CashierSessionRepository.class);
		CashierSession waiting = repository.findById(waitingId).orElseThrow(AssertionError::new);
		assertNull(waiting.getCashier());
		assertNull(SessionDashboardDTO.fromEntity(waiting, 0L, 0.0).getCashierFullName());
		session.clear();
		session.beginTransaction();
		boolean locked = repository.findByIdForUpdate(waitingId).isPresent();
		session.getTransaction().rollback();
		assertTrue(locked);
		session.clear();
		assertEquals(Arrays.asList("S1", "S2"), numbers(repository.findByStatus(SessionStatus.OPENED)));
		session.clear();
		SalesHeader ticket = repository(SalesHeaderRepository.class).findById(ticketId).orElseThrow(AssertionError::new);
		assertNotNull(ticket.getCashierSession());
		assertEquals("S2", ticket.getCashierSession().getSessionNumber());
		session.clear();
		assertTrue(repository(SessionPosMachineRepository.class).findById(waitingId).isPresent());
	}

	@Test
	@DisplayName("Nobody's open session: a missing user never gets the drawer that waits")
	void openSessionOfNobody() {
		CashierSessionRepository repository = repository(CashierSessionRepository.class);
		assertFalse(repository.findByCashierAndStatus(null, SessionStatus.OPENED).isPresent());
		assertTrue(repository.findByCashier(null).isEmpty());
		UserAccount amira = repository(SalesHeaderRepository.class).findById(ticketId).get().getCreatedByUser();
		assertEquals("S1", repository.findByCashierAndStatus(amira, SessionStatus.OPENED).get().getSessionNumber());
		assertEquals(Arrays.asList("S1"), numbers(repository.findByCashier(amira)));
	}

	@Test
	@DisplayName("Caisse en direct, the sessions of a period (Écarts de caisse): with it; filtered on a cashier: without it")
	void liveAndDifferences() {
		LiveCashRepository live = repository(LiveCashRepository.class);
		assertEquals(2, live.openSessions(SessionStatus.OPENED).size());
		List<Object[]> latest = live.latestSessionOfEachMachine();
		assertEquals(1, latest.size());
		assertEquals("S2", latest.get(0)[2]);
		SessionFiguresRepository figures = repository(SessionFiguresRepository.class);
		assertEquals(Arrays.asList("S1", "S2"),
				numbers(figures.openedBetween(DAY.atStartOfDay(), DAY.atTime(23, 59), null, null)));
		Long amira = repository(SalesHeaderRepository.class).findById(ticketId).get().getCreatedByUser().getId();
		assertEquals(Arrays.asList("S1"),
				numbers(figures.openedBetween(DAY.atStartOfDay(), DAY.atTime(23, 59), amira, null)));
	}

	@Test
	@DisplayName("The tickets history and its export, the sales and sessions reports: its ticket counted, for its own user")
	void ticketsAndReports() throws Exception {
		TicketsHistoryExport export = new TicketsHistoryExport();
		inject(export, "entityManager");
		assertEquals(2, export.export(SalesHeaderService.ticketsHistorySpec(null, null, null, null, null, null, null, null,
				null, null, null, null), false, 10).getTotalTickets());
		SalesReportService report = new SalesReportService();
		inject(report, "em");
		assertEquals(1, report.getSessionReport(DAY, DAY, "CASHIER").size());
		assertEquals(2L, report.getSessionReport(DAY, DAY, "CASHIER").get(0).getNbSessions());
		assertEquals(30.0, report.getSessionReport(DAY, DAY, "CASHIER").get(0).getTotalAmount(), 0.0005);
	}

	@Test
	@DisplayName("db/3.9.0/update.sql: cashier_id accepts NULL, on every database with the table (store and head office)")
	void script() throws Exception {
		String whole;
		try (InputStream in = getClass().getResourceAsStream("/db/3.9.0/update.sql")) {
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		String section = whole.substring(whole.indexOf("-- >>> section session-without-cashier"),
				whole.indexOf("-- <<< section session-without-cashier")).replaceAll("(?m)--.*$", "").replaceAll("\\s+", " ");
		assertTrue(section.contains("ALTER TABLE cashier_session ALTER COLUMN cashier_id bigint NULL;"));
		assertFalse(section.contains("quick_quantity"), "not a store's table only");
	}
}
