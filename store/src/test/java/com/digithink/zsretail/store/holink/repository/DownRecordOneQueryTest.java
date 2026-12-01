package com.digithink.zsretail.store.holink.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;

import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.store.holink.enumeration.DownRecordStatus;
import com.digithink.zsretail.store.holink.model.DownRecord;

/**
 * 3.6.0, conventions step 6, D4: the read of one record of hol_down_record, native, the domain and the code cast to the
 * columns' varchar (a seek on SQL Server: the plan checked on store D). Run as it is through a Spring Data repository
 * over an in-memory H2 database: the right row, by domain and code, nothing for another domain or code.
 */
class DownRecordOneQueryTest {

	private static SessionFactory sessions;

	@BeforeAll
	static void database() {
		Configuration configuration = new Configuration().addAnnotatedClass(DownRecord.class);
		configuration.setPhysicalNamingStrategy(new SpringPhysicalNamingStrategy());
		configuration.setImplicitNamingStrategy(new SpringImplicitNamingStrategy());
		sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:downrecordone;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
		try (Session session = sessions.openSession()) {
			session.beginTransaction();
			session.persist(row(DataDomain.PROMOTIONS, "P1", "Summer"));
			session.persist(row(DataDomain.CONVENTIONS, "P1", "Same code, another domain"));
			session.persist(row(DataDomain.CONVENTIONS, "CARD:MIN-00001", "MIN-00001"));
			session.getTransaction().commit();
		}
	}

	@AfterAll
	static void close() {
		sessions.close();
	}

	private static DownRecord row(DataDomain domain, String code, String name) {
		DownRecord row = new DownRecord();
		row.setDomain(domain);
		row.setRecordCode(code);
		row.setRecordName(name);
		row.setStatus(DownRecordStatus.APPLIED);
		return row;
	}

	@Test
	@DisplayName("The domain and the code cast to varchar; the row of that domain and code, none for another")
	void oneRecordByDomainAndCode() {
		assertTrue(DownRecordRepository.ONE_RECORD.contains("r.domain = cast(:domain as varchar(20))"));
		assertTrue(DownRecordRepository.ONE_RECORD.contains("r.record_code = cast(:code as varchar(100))"));
		try (Session session = sessions.openSession()) {
			DownRecordRepository repository = new JpaRepositoryFactory(session).getRepository(DownRecordRepository.class);
			assertEquals("Summer", repository.findByDomainAndRecordCode(DataDomain.PROMOTIONS, "P1").get().getRecordName());
			assertEquals("Same code, another domain",
					repository.findByDomainAndRecordCode(DataDomain.CONVENTIONS, "P1").get().getRecordName());
			assertEquals("MIN-00001",
					repository.findByDomainAndRecordCode(DataDomain.CONVENTIONS, "CARD:MIN-00001").get().getRecordName());
			assertFalse(repository.findByDomainAndRecordCode(DataDomain.CATALOGUE, "P1").isPresent());
			assertFalse(repository.findByDomainAndRecordCode(DataDomain.PROMOTIONS, "P2").isPresent());
		}
	}
}
