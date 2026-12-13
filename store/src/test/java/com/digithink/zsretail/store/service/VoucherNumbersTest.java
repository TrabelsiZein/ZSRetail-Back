package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.store.model.NumberCounter;
import com.digithink.zsretail.store.repository.NumberCounterRepository;

/**
 * 3.7.0, exchange step 3, part 3b (docs/roadmap/exchange.md): the voucher numbers with the store code. The real
 * NumberCounterRepository (its JPQL as it is) over Hibernate on an in-memory H2 database (row locks, as SQL Server's
 * update): the switch off gives no number and touches nothing; the number's form; a new month from 1; a store code
 * that cannot go in a barcode; the row made when missing; a return rolled back gives its number back; two returns at
 * the same time, the second waits for the first and both get their numbers.
 */
class VoucherNumbersTest {

	private static SessionFactory sessions;

	private boolean takesPart = true;
	private String storeCode = "STORE-B";
	private LocalDate today = LocalDate.of(2026, 12, 13);

	@BeforeAll
	static void database() {
		Configuration configuration = new Configuration().addAnnotatedClass(NumberCounter.class);
		configuration.setPhysicalNamingStrategy(new SpringPhysicalNamingStrategy());
		configuration.setImplicitNamingStrategy(new SpringImplicitNamingStrategy());
		sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
				.setProperty("hibernate.connection.url",
						"jdbc:h2:mem:numbercounter;DB_CLOSE_DELAY=-1;MODE=MSSQLServer;LOCK_TIMEOUT=20000")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
	}

	@AfterAll
	static void close() {
		sessions.close();
	}

	/** The table as the db script leaves it: the row VOU, no number taken. */
	@BeforeEach
	void scriptRow() {
		try (Session session = sessions.openSession()) {
			session.beginTransaction();
			session.createQuery("delete from NumberCounter").executeUpdate();
			session.persist(new NumberCounter(VoucherNumbers.SERIES, "", 0));
			session.getTransaction().commit();
		}
	}

	private VoucherNumbers numbers(Session session) {
		return new VoucherNumbers(new JpaRepositoryFactory(session).getRepository(NumberCounterRepository.class),
				() -> takesPart, () -> storeCode, () -> today, Runnable::run);
	}

	/** One voucher number in its own committed transaction (a return that succeeds). */
	private String committed() {
		try (Session session = sessions.openSession()) {
			session.beginTransaction();
			String number = numbers(session).next();
			session.getTransaction().commit();
			return number;
		}
	}

	private Object[] row() {
		try (Session session = sessions.openSession()) {
			List<?> rows = session.createQuery("select c.counterMonth, c.lastValue from NumberCounter c").getResultList();
			assertEquals(1, rows.size(), "one row");
			return (Object[]) rows.get(0);
		}
	}

	@Test
	@DisplayName("Switch off: no number (the caller keeps today's), the counter untouched")
	void offGivesNothing() {
		takesPart = false;
		assertNull(committed());
		Object[] row = row();
		assertEquals("", row[0]);
		assertEquals(0L, row[1]);
	}

	@Test
	@DisplayName("VOU-<store code>-<yyyyMM>-<NNNNNN>, from 1 in the store and the month; a new month starts again at 1")
	void formAndMonths() {
		assertEquals("VOU-STORE-B-202612-000001", committed());
		assertEquals("VOU-STORE-B-202612-000002", committed());
		today = LocalDate.of(2027, 1, 2);
		assertEquals("VOU-STORE-B-202701-000001", committed());
		assertEquals("VOU-STORE-B-202701-000002", committed());
		assertEquals("VOU-STORE-B-202701-000002".length(), 25, "25 characters with a 7-character store code");
		Object[] row = row();
		assertEquals("202701", row[0]);
		assertEquals(2L, row[1]);
	}

	@Test
	@DisplayName("A store code that cannot go in a barcode: no number (today's kept), the counter untouched")
	void storeCodeChecked() {
		for (String code : new String[] { null, "", "STORE B", "MAGASIN-É", "A/B" }) {
			storeCode = code;
			assertNull(committed(), "code: " + code);
		}
		assertEquals(0L, row()[1]);
		storeCode = "PV-GREMDA_2.0";
		assertEquals("VOU-PV-GREMDA_2.0-202612-000001", committed());
	}

	@Test
	@DisplayName("No row (a new database): made, then the first number")
	void rowMadeWhenMissing() {
		try (Session session = sessions.openSession()) {
			session.beginTransaction();
			session.createQuery("delete from NumberCounter").executeUpdate();
			session.getTransaction().commit();
		}
		assertEquals("VOU-STORE-B-202612-000001", committed());
		assertEquals("VOU-STORE-B-202612-000002", committed());
		assertEquals(2L, row()[1]);
	}

	@Test
	@DisplayName("A return rolled back gives its number back: the next return gets the same number")
	void rollbackGivesItBack() {
		assertEquals("VOU-STORE-B-202612-000001", committed());
		try (Session session = sessions.openSession()) {
			session.beginTransaction();
			assertEquals("VOU-STORE-B-202612-000002", numbers(session).next());
			session.getTransaction().rollback(); // the return failed after its voucher number
		}
		assertEquals("VOU-STORE-B-202612-000002", committed(), "the number given back");
		// a new month rolled back: the month and the value both come back
		today = LocalDate.of(2027, 1, 1);
		try (Session session = sessions.openSession()) {
			session.beginTransaction();
			assertEquals("VOU-STORE-B-202701-000001", numbers(session).next());
			session.getTransaction().rollback();
		}
		Object[] row = row();
		assertEquals("202612", row[0]);
		assertEquals(2L, row[1]);
		assertEquals("VOU-STORE-B-202701-000001", committed());
	}

	@Test
	@DisplayName("Two returns at the same time: the second waits for the first's end, both succeed, the next numbers")
	void twoAtTheSameTime() throws Exception {
		ExecutorService other = Executors.newSingleThreadExecutor();
		try (Session first = sessions.openSession()) {
			first.beginTransaction();
			assertEquals("VOU-STORE-B-202612-000001", numbers(first).next());
			Future<String> second = other.submit(this::committed); // another till, its own transaction
			assertThrows(TimeoutException.class, () -> second.get(700, TimeUnit.MILLISECONDS),
					"the second waits: the row is locked until the first return ends");
			first.getTransaction().commit();
			assertEquals("VOU-STORE-B-202612-000002", second.get(20, TimeUnit.SECONDS));
		} finally {
			other.shutdownNow();
		}
		assertEquals(2L, row()[1]);
		assertEquals("VOU-STORE-B-202612-000003", committed());
	}

	@Test
	@DisplayName("Only on a store linked to a head office (the switch is only there)")
	void condition() {
		assertEquals(Installation.LINKED_TO_HEAD_OFFICE,
				VoucherNumbers.class.getAnnotation(ConditionalOnInstallation.class).value());
		assertTrue(VoucherNumbers.STORE_CODE.matcher("STORE-B").matches());
	}
}
