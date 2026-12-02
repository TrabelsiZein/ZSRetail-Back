package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.function.Supplier;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;

import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.link.dto.ConventionUsageAnswerDTO;
import com.digithink.zsretail.headoffice.model.HoReturn;
import com.digithink.zsretail.headoffice.model.HoTicket;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.HoReturnRepository;
import com.digithink.zsretail.headoffice.repository.HoTicketRepository;
import com.digithink.zsretail.headoffice.repository.StoreRepository;

/**
 * 3.6.0, conventions step 6, part N1: the head office's answer to a store's question about a card, over H2 (MSSQLServer
 * mode) with the real repositories and their native queries (the Index Seek is checked live on SQL Server). Stores D, E
 * and F own nothing of the promotions (HEAD_OFFICE), B owns its own (LOCAL), N has not reported yet (null).
 */
class HoConventionUsageServiceTest {

	private static final String CODE = "D2-SANTE";
	private static final String CARD = "D2-SANTE-00011";
	private static final LocalDate DAY = LocalDate.of(2026, 12, 2);

	private static SessionFactory sessions;

	private Session session;
	private HoConventionUsageService service;
	private Store d;
	private Store e;
	private Store f;
	private Store b;
	private Store n;
	private int numbers;

	@BeforeAll
	static void database() {
		Configuration configuration = new Configuration();
		org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider scan =
				new org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider(false);
		scan.addIncludeFilter(new org.springframework.core.type.filter.AnnotationTypeFilter(javax.persistence.Entity.class));
		for (String base : new String[] { "com.digithink.zsretail.core.model", "com.digithink.zsretail.core.convention.model",
				"com.digithink.zsretail.headoffice.model" }) {
			for (org.springframework.beans.factory.config.BeanDefinition entity : scan.findCandidateComponents(base)) {
				try {
					configuration.addAnnotatedClass(Class.forName(entity.getBeanClassName()));
				} catch (ClassNotFoundException missing) {
					throw new IllegalStateException(missing);
				}
			}
		}
		configuration.setPhysicalNamingStrategy(new SpringPhysicalNamingStrategy());
		configuration.setImplicitNamingStrategy(new SpringImplicitNamingStrategy());
		sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:hoconventionusage;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
	}

	@AfterAll
	static void close() {
		sessions.close();
	}

	@BeforeEach
	void setUp() {
		session = sessions.openSession();
		JpaRepositoryFactory repositories = new JpaRepositoryFactory(session);
		service = new HoConventionUsageService(repositories.getRepository(ConventionRepository.class),
				repositories.getRepository(ConventionCardRepository.class),
				repositories.getRepository(StoreRepository.class), repositories.getRepository(HoTicketRepository.class),
				repositories.getRepository(HoReturnRepository.class));
		tx(() -> {
			for (String entity : new String[] { "HoReturnLine", "HoReturn", "HoTicketLine", "HoTicketPayment", "HoTicket",
					"Store", "ConventionCard", "Convention" }) {
				session.createQuery("delete from " + entity).executeUpdate();
			}
			return null;
		});
		d = store("STORE-D", "HEAD_OFFICE");
		e = store("STORE-E", "HEAD_OFFICE");
		f = store("STORE-F", "HEAD_OFFICE");
		b = store("STORE-B", "LOCAL");
		n = store("STORE-N", null);
		Convention sante = convention(CODE, ConventionStatus.ACTIVE);
		card(sante, CARD, ConventionCardStatus.ACTIVE);
		card(sante, "D2-SANTE-00007", ConventionCardStatus.BLOCKED);
		Convention suspended = convention("SUSP", ConventionStatus.SUSPENDED);
		card(suspended, "SUSP-00001", ConventionCardStatus.ACTIVE);
		convention("EMPTY", ConventionStatus.ACTIVE);
	}

	@AfterEach
	void tearDown() {
		session.close();
	}

	private <T> T tx(Supplier<T> work) {
		session.beginTransaction();
		try {
			T result = work.get();
			session.getTransaction().commit();
			return result;
		} finally {
			session.clear();
		}
	}

	private Store store(String code, String ownerPromotions) {
		return tx(() -> {
			Store store = new Store();
			store.setCode(code);
			store.setName(code);
			store.setOwnerPromotions(ownerPromotions);
			store.setApiKeyHash("hash-" + code);
			session.persist(store);
			return store;
		});
	}

	private Convention convention(String code, ConventionStatus status) {
		return tx(() -> {
			Convention convention = new Convention();
			convention.setCode(code);
			convention.setName(code);
			convention.setOrganisation("Org " + code);
			convention.setStartDate(LocalDate.of(2026, 1, 1));
			convention.setStatus(status);
			session.persist(convention);
			return convention;
		});
	}

	private void card(Convention convention, String number, ConventionCardStatus status) {
		tx(() -> {
			ConventionCard card = new ConventionCard();
			card.setConvention(session.getReference(Convention.class, convention.getId()));
			card.setCardNumber(number);
			card.setStatus(status);
			session.persist(card);
			return null;
		});
	}

	/** A ticket copy of {@code store}: the card, its use, its amount, completed at {@code at}. */
	private void ticket(Store store, String code, String card, LocalDateTime at, Boolean use, Double amount,
			String status) {
		tx(() -> {
			HoTicket ticket = new HoTicket();
			ticket.setStore(session.getReference(Store.class, store.getId()));
			ticket.setSalesNumber(store.getCode() + "-T" + (++numbers));
			ticket.setSalesDate(at.minusMinutes(1));
			ticket.setCompletedDate(at);
			ticket.setStatus(status);
			ticket.setConventionCode(code);
			ticket.setConventionCardNumber(card);
			ticket.setConventionUse(use);
			ticket.setConventionAmount(amount);
			session.persist(ticket);
			return null;
		});
	}

	private void sold(Store store, LocalDateTime at, Boolean use, Double amount) {
		ticket(store, CODE, CARD, at, use, amount, "COMPLETED");
	}

	/** A return copy of {@code store} giving {@code amount} back to the sale completed at {@code originalAt}. */
	private void returned(Store store, LocalDateTime originalAt, LocalDateTime at, Double amount, String status) {
		tx(() -> {
			HoReturn row = new HoReturn();
			row.setStore(session.getReference(Store.class, store.getId()));
			row.setReturnNumber(store.getCode() + "-R" + (++numbers));
			row.setReturnDate(at);
			row.setStatus(status);
			row.setConventionCode(CODE);
			row.setConventionCardNumber(CARD);
			row.setOriginalCompletedDate(originalAt);
			row.setConventionAmount(amount);
			session.persist(row);
			return null;
		});
	}

	private ConventionUsageAnswerDTO ask(Store asking, LocalDate day) {
		return tx(() -> service.usage(asking, CODE, CARD, day));
	}

	private static LocalDateTime on(int month, int day, int hour, int minute) {
		return LocalDateTime.of(2026, month, day, hour, minute);
	}

	private static void figures(ConventionUsageAnswerDTO answer, long today, long month, double amount) {
		assertEquals(today, answer.getUsesToday(), "uses today");
		assertEquals(month, answer.getUsesThisMonth(), "uses this month");
		assertEquals(amount, answer.getAmountThisMonth(), 0.0, "amount this month");
	}

	// ─── Which stores ────────────────────────────────────────────────

	@Test
	@DisplayName("Only the other stores whose promotions are the head office's: the asking store, a LOCAL owner and a"
			+ " store that has not reported are left out")
	void otherStoresOnly() {
		sold(d, on(12, 2, 10, 0), true, 95.2);
		sold(e, on(12, 2, 11, 0), true, 20.0);
		sold(f, on(12, 1, 9, 0), true, 30.0);
		sold(b, on(12, 2, 9, 0), true, 21.42); // its own convention codes are never counted
		sold(n, on(12, 2, 9, 0), true, 7.0);

		ConventionUsageAnswerDTO asD = ask(d, DAY);
		assertTrue(asD.isFound());
		figures(asD, 1, 2, 50.0); // E today, F this month
		figures(ask(e, DAY), 1, 2, 125.2); // D today, F
		figures(ask(f, DAY), 2, 2, 115.2); // D and E today
		figures(ask(b, DAY), 2, 3, 145.2, "a LOCAL store asking: the three others, never itself");
	}

	private static void figures(ConventionUsageAnswerDTO answer, long today, long month, double amount, String why) {
		assertEquals(today, answer.getUsesToday(), why);
		assertEquals(month, answer.getUsesThisMonth(), why);
		assertEquals(amount, answer.getAmountThisMonth(), 0.0, why);
	}

	@Test
	@DisplayName("No other store: zeros, the card found")
	void noOtherStore() {
		sold(d, on(12, 2, 10, 0), true, 95.2);
		tx(() -> {
			session.createQuery("update Store s set s.ownerPromotions = 'LOCAL' where s.id <> :d")
					.setParameter("d", d.getId()).executeUpdate();
			return null;
		});
		ConventionUsageAnswerDTO answer = ask(d, DAY);
		assertTrue(answer.isFound());
		figures(answer, 0, 0, 0.0);
	}

	// ─── Uses and amounts ────────────────────────────────────────────

	@Test
	@DisplayName("A full return: the ticket's use given back (0), its amount given back: nothing counts")
	void fullReturn() {
		sold(e, on(12, 2, 10, 0), false, 95.2);
		returned(e, on(12, 2, 10, 0), on(12, 2, 10, 5), 95.2, "COMPLETED");
		figures(ask(d, DAY), 0, 0, 0.0);
	}

	@Test
	@DisplayName("A partial return: the use stays, half the amount given back (190.4 - 95.2)")
	void partialReturn() {
		sold(e, on(12, 2, 10, 0), true, 190.4);
		returned(e, on(12, 2, 10, 0), on(12, 2, 10, 5), 95.2, "COMPLETED");
		figures(ask(d, DAY), 1, 1, 95.2);
	}

	@Test
	@DisplayName("A return in the next month gives back to the month of the original sale, never to its own month")
	void returnInTheNextMonth() {
		sold(e, on(11, 30, 18, 0), true, 190.4);
		sold(e, on(12, 1, 9, 0), true, 10.0);
		returned(e, on(11, 30, 18, 0), on(12, 2, 10, 0), 95.2, "COMPLETED");
		figures(ask(d, LocalDate.of(2026, 11, 30)), 1, 1, 95.2, "November: 190.4 less the December return");
		figures(ask(d, DAY), 0, 1, 10.0, "December: its own sale only, nothing taken from it");
	}

	@Test
	@DisplayName("Sold tickets only (COMPLETED, REFUNDED; not PENDING nor CANCELLED); COMPLETED returns only")
	void statuses() {
		ticket(e, CODE, CARD, on(12, 2, 10, 0), true, 10.0, "REFUNDED");
		ticket(e, CODE, CARD, on(12, 2, 10, 1), true, 20.0, "CANCELLED");
		ticket(e, CODE, CARD, on(12, 2, 10, 2), true, 40.0, "PENDING");
		returned(e, on(12, 2, 10, 0), on(12, 2, 11, 0), 5.0, "PENDING");
		figures(ask(d, DAY), 1, 1, 10.0);
	}

	@Test
	@DisplayName("Another card, or the same number under another convention code: not counted")
	void otherCards() {
		ticket(e, CODE, "D2-SANTE-00012", on(12, 2, 10, 0), true, 10.0, "COMPLETED");
		ticket(e, "OTHER", CARD, on(12, 2, 10, 0), true, 20.0, "COMPLETED");
		ticket(e, null, null, on(12, 2, 10, 0), null, null, "COMPLETED");
		figures(ask(d, DAY), 0, 0, 0.0);
	}

	@Test
	@DisplayName("The day and the month of the store's day: 30 Nov 23:59:59.999 and 1 Dec 00:00:00 fall in their own day"
			+ " and month; 31 Dec and 1 Jan in their own year")
	void edges() {
		sold(e, LocalDateTime.of(2026, 11, 30, 23, 59, 59, 999_000_000), true, 10.0);
		sold(e, LocalDateTime.of(2026, 12, 1, 0, 0, 0), true, 20.0);
		sold(e, LocalDateTime.of(2026, 12, 31, 23, 59, 59), true, 40.0);
		sold(e, LocalDateTime.of(2027, 1, 1, 0, 0, 0), true, 80.0);
		figures(ask(d, LocalDate.of(2026, 11, 30)), 1, 1, 10.0, "30 Nov");
		figures(ask(d, LocalDate.of(2026, 12, 1)), 1, 2, 60.0, "1 Dec: 00:00 is today, 30 Nov is not this month");
		figures(ask(d, LocalDate.of(2026, 12, 31)), 1, 2, 60.0, "31 Dec: 1 Jan is not this month");
		figures(ask(d, LocalDate.of(2027, 1, 1)), 1, 1, 80.0, "1 Jan");
	}

	@Test
	@DisplayName("The half-millime tie of A2: 384.925 + 643.17408 sold, 315.6385 and 643.17408 given back: 69.287 (the"
			+ " store's count), not the doubles' 69.286")
	void halfMillimeTie() {
		sold(e, on(12, 2, 10, 0), true, 384.925 + 643.17408);
		returned(e, on(12, 2, 10, 0), on(12, 2, 11, 0), 384.925 * 3.28 / 4, "COMPLETED");
		returned(e, on(12, 2, 10, 0), on(12, 2, 11, 0), 643.17408, "COMPLETED");
		figures(ask(d, DAY), 1, 1, 69.287);
	}

	// ─── Statuses and not found ──────────────────────────────────────

	@Test
	@DisplayName("Not found: an unknown convention (no status), a card unknown in a known convention, a card of another"
			+ " convention: found false, which one, no figure")
	void notFound() {
		ConventionUsageAnswerDTO noConvention = tx(() -> service.usage(d, "NOPE", CARD, DAY));
		assertFalse(noConvention.isFound());
		assertEquals(ConventionUsageAnswerDTO.NO_CONVENTION, noConvention.getNotFound());
		assertNull(noConvention.getUsesThisMonth());
		assertNull(noConvention.getAmountThisMonth());
		assertNull(noConvention.getConventionStatus());
		assertNull(noConvention.getCardStatus());

		ConventionUsageAnswerDTO noCard = tx(() -> service.usage(d, CODE, "D2-SANTE-99999", DAY));
		assertFalse(noCard.isFound());
		assertEquals(ConventionUsageAnswerDTO.NO_CARD, noCard.getNotFound());
		assertEquals("ACTIVE", noCard.getConventionStatus());
		assertNull(noCard.getCardStatus());
		assertNull(noCard.getUsesToday());

		ConventionUsageAnswerDTO otherConvention = tx(() -> service.usage(d, "EMPTY", CARD, DAY));
		assertEquals(ConventionUsageAnswerDTO.NO_CARD, otherConvention.getNotFound());
	}

	@Test
	@DisplayName("A blocked card: its figures and BLOCKED; a suspended convention: SUSPENDED; codes trimmed, upper-cased")
	void statusesAtTheHeadOffice() {
		ticket(e, CODE, "D2-SANTE-00007", on(12, 2, 10, 0), true, 10.0, "COMPLETED");
		ConventionUsageAnswerDTO blocked = tx(() -> service.usage(d, " d2-sante ", " d2-sante-00007 ", DAY));
		assertTrue(blocked.isFound());
		assertEquals("BLOCKED", blocked.getCardStatus());
		assertEquals("ACTIVE", blocked.getConventionStatus());
		assertEquals("D2-SANTE-00007", blocked.getCardNumber());
		figures(blocked, 1, 1, 10.0);

		ConventionUsageAnswerDTO suspended = tx(() -> service.usage(d, "SUSP", "SUSP-00001", DAY));
		assertTrue(suspended.isFound());
		assertEquals("SUSPENDED", suspended.getConventionStatus());
		assertEquals("ACTIVE", suspended.getCardStatus());
		figures(suspended, 0, 0, 0.0);
	}

	@Test
	@DisplayName("A parameter missing: IllegalArgumentException (400 at the API)")
	void required() {
		assertThrows(IllegalArgumentException.class, () -> service.usage(d, null, CARD, DAY));
		assertThrows(IllegalArgumentException.class, () -> service.usage(d, CODE, " ", DAY));
		assertThrows(IllegalArgumentException.class, () -> service.usage(d, CODE, CARD, null));
	}

	@Test
	@DisplayName("Read only: the question writes nothing")
	void readOnly() {
		sold(e, on(12, 2, 10, 0), true, 95.2);
		long before = tx(() -> (Long) session.createQuery("select count(t) from HoTicket t").uniqueResult());
		ask(d, DAY);
		ConventionCard card = tx(() -> session.createQuery("from ConventionCard c where c.cardNumber = :n",
				ConventionCard.class).setParameter("n", CARD).uniqueResult());
		assertEquals(before, tx(() -> (Long) session.createQuery("select count(t) from HoTicket t").uniqueResult()));
		assertEquals(ConventionCardStatus.ACTIVE, card.getStatus());
	}
}
