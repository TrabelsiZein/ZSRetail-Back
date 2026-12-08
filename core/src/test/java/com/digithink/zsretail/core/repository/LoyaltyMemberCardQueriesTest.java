package com.digithink.zsretail.core.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;

import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.MemberFunction;
import com.digithink.zsretail.core.support.InMemoryLoyalty;

/**
 * 3.7.0, loyalty members step 2c: the members of a list of cards (the head office's copies down), its native SQL run
 * as written over an in-memory H2 database: each member once, padding and chunks invisible, unknown cards ignored.
 */
class LoyaltyMemberCardQueriesTest {

	private static final int MEMBERS = 1100;

	private static SessionFactory sessions;

	@BeforeAll
	static void database() {
		Configuration configuration = new Configuration().addAnnotatedClass(LoyaltyMember.class)
				.addAnnotatedClass(Customer.class).addAnnotatedClass(MemberFunction.class);
		configuration.setPhysicalNamingStrategy(new SpringPhysicalNamingStrategy());
		configuration.setImplicitNamingStrategy(new SpringImplicitNamingStrategy());
		sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:membercards;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
		try (Session session = sessions.openSession()) {
			session.beginTransaction();
			for (int i = 1; i <= MEMBERS; i++) {
				LoyaltyMember member = new LoyaltyMember();
				member.setCardNumber(card(i));
				member.setFirstName("F" + i);
				member.setLastName("L" + i);
				session.persist(member);
			}
			session.getTransaction().commit();
		}
	}

	@AfterAll
	static void close() {
		sessions.close();
	}

	private static String card(int i) {
		return String.format("C%05d", i);
	}

	/** The cards of the members found, in order. */
	private static List<String> found(List<String> cards) {
		try (Session session = sessions.openSession()) {
			LoyaltyMemberCardQueriesImpl queries = new LoyaltyMemberCardQueriesImpl();
			InMemoryLoyalty.inject(queries, "em", session);
			return queries.findByCardNumberIn(cards).stream().map(LoyaltyMember::getCardNumber).sorted()
					.collect(Collectors.toList());
		}
	}

	@Test
	@DisplayName("The members of the cards asked, each once: a list padded to its size does not repeat its last member,"
			+ " a card asked twice comes once, an unknown card and a null are ignored, an empty list reads nothing")
	void members() {
		assertEquals(Arrays.asList("C00001", "C00007", "C00042"),
				found(Arrays.asList("C00042", "C00001", "NOPE", "C00007", null, "C00001")));
		assertEquals(Collections.singletonList("C00005"), found(Collections.singletonList("C00005")));
		assertEquals(Collections.emptyList(), found(Collections.emptyList()));
		assertEquals(Collections.emptyList(), found(Arrays.asList("NOPE1", "NOPE2")));
	}

	@Test
	@DisplayName("More cards than one statement takes (1,024): read by chunks, every member once")
	void chunks() {
		List<String> cards = IntStream.rangeClosed(1, MEMBERS).mapToObj(LoyaltyMemberCardQueriesTest::card)
				.collect(Collectors.toList());
		cards.add("NOPE");
		List<String> members = found(cards);
		assertEquals(MEMBERS, members.size());
		Set<String> distinct = new TreeSet<>(members);
		assertEquals(MEMBERS, distinct.size(), "no member twice");
		List<String> expected = new ArrayList<>(cards.subList(0, MEMBERS));
		assertEquals(expected, members);
	}

	@Test
	@DisplayName("Sizes: a list is padded to the next of 8, 16 ... 1,024; each value cast to the column's varchar(50)")
	void sizesAndSql() {
		assertEquals(8, LoyaltyMemberCardQueriesImpl.paddedSize(1));
		assertEquals(8, LoyaltyMemberCardQueriesImpl.paddedSize(8));
		assertEquals(16, LoyaltyMemberCardQueriesImpl.paddedSize(9));
		assertEquals(1024, LoyaltyMemberCardQueriesImpl.paddedSize(1000));
		assertEquals(1024, LoyaltyMemberCardQueriesImpl.paddedSize(1024));
		assertThrows(IllegalArgumentException.class, () -> LoyaltyMemberCardQueriesImpl.paddedSize(1025));
		String sql = LoyaltyMemberCardQueriesImpl.sql(16);
		assertEquals(16, sql.split("cast\\(\\?", -1).length - 1, sql);
		assertTrue(sql.contains("(cast(?16 as varchar(50)))") && !sql.contains("?17"), sql);
		assertTrue(sql.contains("select distinct"), "a padded card joins its member once: " + sql);
	}
}
