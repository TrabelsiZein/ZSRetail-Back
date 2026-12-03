package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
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
import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;

import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.convention.dto.ConventionStatementRowDTO;
import com.digithink.zsretail.core.convention.dto.ConventionStatementTicketDTO;
import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.service.ConventionStatementExcel;
import com.digithink.zsretail.core.convention.service.ConventionStatementPeriod;
import com.digithink.zsretail.core.convention.service.ConventionStatementQuery;
import com.digithink.zsretail.core.convention.service.ConventionStatementSource;
import com.digithink.zsretail.core.utils.ExportLabels;
import com.digithink.zsretail.headoffice.dto.ConventionOverrunDTO;
import com.digithink.zsretail.headoffice.model.HoReturn;
import com.digithink.zsretail.headoffice.model.HoTicket;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;

/**
 * 3.6.0, conventions step 5, part B3: the head office's Relevé over H2 (MSSQLServer mode) with the real native SQL (the
 * plans are measured on SQL Server; the store's own Relevé against this one: ConventionStatementRoundTripTest in
 * network-tests, and live on stores D and E). Stores D and E take the head office's promotions, B owns its own
 * (LOCAL), N has not reported. December 2026: SANTE (100.000 a month, for R1's comparison), FREE.
 */
class HoConventionStatementTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 12, 3);
	private static SessionFactory sessions;

	private Session session;
	private StoreRepository storeRepository;
	private HoConventionStatement statement;
	private Store d;
	private Store e;
	private Store b;
	private Store n;
	private Convention sante;
	private Convention free;
	private ConventionCard amina;
	private ConventionCard karim;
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
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:hoconventionstatement;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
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
		storeRepository = new JpaRepositoryFactory(session).getRepository(StoreRepository.class);
		statement = new HoConventionStatement(session, storeRepository);
		tx(() -> {
			for (String entity : new String[] { "HoReturnLine", "HoReturn", "HoTicketLine", "HoTicketPayment", "HoTicket",
					"Store", "ConventionCard", "Convention" }) {
				session.createQuery("delete from " + entity).executeUpdate();
			}
			return null;
		});
		d = store("STORE-D", "HEAD_OFFICE");
		e = store("STORE-E", "HEAD_OFFICE");
		b = store("STORE-B", "LOCAL");
		n = store("STORE-N", null);
		sante = convention("SANTE", 100.0);
		free = convention("FREE", null);
		amina = card(sante, "SANTE-001", "Amina Ben Salah");
		card(sante, "SANTE-002", null);
		karim = card(sante, "SANTE-003", "Karim Trabelsi");
		card(free, "FREE-001", null);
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
			store.setName("Magasin " + code.substring(6));
			store.setOwnerPromotions(ownerPromotions);
			store.setApiKeyHash("hash-" + code);
			session.persist(store);
			return store;
		});
	}

	private Convention convention(String code, Double maxAmount) {
		return tx(() -> {
			Convention c = new Convention();
			c.setCode(code);
			c.setName("Convention " + code);
			c.setOrganisation("Org " + code);
			c.setStartDate(LocalDate.of(2026, 1, 1));
			c.setStatus(ConventionStatus.ACTIVE);
			c.setMaxAmountPerMonth(maxAmount);
			session.persist(c);
			return c;
		});
	}

	private ConventionCard card(Convention convention, String number, String holder) {
		return tx(() -> {
			ConventionCard card = new ConventionCard();
			card.setConvention(session.getReference(Convention.class, convention.getId()));
			card.setCardNumber(number);
			card.setStatus(ConventionCardStatus.ACTIVE);
			card.setHolderName(holder);
			session.persist(card);
			return card;
		});
	}

	/** A ticket copy: its figures as sold (public, paid; null: a store build before B2), its limits' amount. */
	private String sold(Store store, String code, String card, LocalDateTime at, String status, Boolean use, Double pub,
			Double paid, Double lim) {
		return tx(() -> {
			HoTicket t = new HoTicket();
			t.setStore(session.getReference(Store.class, store.getId()));
			t.setSalesNumber(store.getCode() + "-T" + (++numbers));
			t.setSalesDate(at.minusMinutes(1));
			t.setCompletedDate(at);
			t.setStatus(status);
			t.setCashierName("Caissier " + store.getCode().substring(6));
			t.setCashierLogin("login");
			t.setConventionCode(code);
			t.setConventionCardNumber(card);
			t.setConventionUse(use);
			t.setConventionPublicAmount(pub);
			t.setConventionPaidAmount(paid);
			t.setConventionAmount(lim);
			session.persist(t);
			return t.getSalesNumber();
		});
	}

	private String sold(Store store, String card, LocalDateTime at, Boolean use, Double pub, Double paid, Double lim) {
		return sold(store, "SANTE", card, at, "COMPLETED", use, pub, paid, lim);
	}

	/** A return copy made at {@code store} of the ticket {@code original} (completed {@code originalAt}). */
	private String returned(Store store, String card, String original, LocalDateTime originalAt, LocalDateTime at,
			Double pub, Double paid, Double lim) {
		return tx(() -> {
			HoReturn r = new HoReturn();
			r.setStore(session.getReference(Store.class, store.getId()));
			r.setReturnNumber(store.getCode() + "-R" + (++numbers));
			r.setReturnDate(at);
			r.setStatus("COMPLETED");
			r.setOriginalSalesNumber(original);
			r.setConventionCode("SANTE");
			r.setConventionCardNumber(card);
			r.setOriginalCompletedDate(originalAt);
			r.setConventionPublicAmount(pub);
			r.setConventionPaidAmount(paid);
			r.setConventionAmount(lim);
			session.persist(r);
			return r.getReturnNumber();
		});
	}

	private static LocalDateTime dec(int day, int hour) {
		return LocalDateTime.of(2026, 12, day, hour, 0);
	}

	private static ConventionStatementPeriod period(String from, String to) {
		return ConventionStatementPeriod.of(from, to, TODAY);
	}

	private static ConventionStatementPeriod december() {
		return period(null, null); // the current month
	}

	private Map<String, Object> byCard(Long store, String search, int page, int size) {
		return tx(() -> statement.statement(sante, december(),
				ConventionStatementQuery.of("card", store, search, page, size)));
	}

	private Map<String, Object> byStore(Long store, String search) {
		return tx(() -> statement.statement(sante, december(), ConventionStatementQuery.of("store", store, search, 0, 20)));
	}

	private Map<String, Object> tickets(ConventionCard card, Long store, int page, int size) {
		return tx(() -> statement.tickets(sante, card, store, december(), page, size));
	}

	@SuppressWarnings("unchecked")
	private static List<ConventionStatementRowDTO> rows(Map<String, Object> answer) {
		return (List<ConventionStatementRowDTO>) answer.get("content");
	}

	@SuppressWarnings("unchecked")
	private static List<ConventionStatementTicketDTO> ticketList(Map<String, Object> answer) {
		return (List<ConventionStatementTicketDTO>) answer.get("tickets");
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> totals(Map<String, Object> answer) {
		return (Map<String, Object>) answer.get("totals");
	}

	private static void money(String expected, Object actual) {
		assertEquals(0, new BigDecimal(expected).compareTo((BigDecimal) actual), "expected " + expected + ", got " + actual);
	}

	private static void figures(ConventionStatementRowDTO row, long uses, String pub, String paid) {
		assertEquals(uses, row.getTickets(), "uses of " + row);
		money(pub, row.getPublicAmount());
		money(paid, row.getPaidAmount());
		money(new BigDecimal(pub).subtract(new BigDecimal(paid)).toString(), row.getDiscountAmount());
	}

	/** The numbers of December's data (see december data). */
	private String t1;
	private String t2;
	private String t4;

	/**
	 * D: SANTE-001 100 / 90 (limits 40) and 50.500 / 45.450 partly returned at D (10.100 / 9.090); SANTE-002 20 / 18
	 * returned in full on 2 January (its use given back). E: SANTE-001 30 / 27; SANTE-003 a copy of before B2 (no
	 * figures, limits 12). Not taken: store B's (LOCAL, the same code), N's (never reported), November's, a cancelled
	 * one, a card without benefit, another convention.
	 */
	private void decemberData() {
		t1 = sold(d, "SANTE-001", dec(2, 10), true, 100.0, 90.0, 40.0);
		t2 = sold(d, "SANTE-001", dec(5, 10), true, 50.5, 45.45, 45.45);
		returned(d, "SANTE-001", t2, dec(5, 10), dec(6, 11), 10.1, 9.09, 9.09);
		sold(e, "SANTE-001", dec(7, 10), true, 30.0, 27.0, 27.0);
		t4 = sold(d, "SANTE-002", dec(8, 10), false, 20.0, 18.0, 18.0);
		returned(d, "SANTE-002", t4, dec(8, 10), LocalDateTime.of(2027, 1, 2, 9, 0), 20.0, 18.0, 18.0);
		sold(e, "SANTE-003", dec(9, 10), true, null, null, 12.0);
		// Not taken
		sold(b, "SANTE-001", dec(3, 10), true, 999.0, 999.0, 999.0);
		sold(n, "SANTE-001", dec(3, 11), true, 999.0, 999.0, 999.0);
		sold(d, "SANTE-001", LocalDateTime.of(2026, 11, 30, 23, 0), true, 999.0, 999.0, 999.0);
		sold(d, "SANTE", "SANTE-001", dec(4, 10), "CANCELLED", true, 999.0, 999.0, 999.0);
		sold(d, "SANTE-001", dec(4, 11), null, null, null, null);
		sold(d, "FREE", "FREE-001", dec(4, 12), "COMPLETED", true, 999.0, 999.0, 999.0);
	}

	@Test
	@DisplayName("By card: one row per card of the network, net of the returns (one made in January goes back to"
			+ " December), the uses, the holder; an older copy counts its use with 0 and is said; totals over every row")
	void byCard() {
		decemberData();
		Map<String, Object> answer = byCard(null, null, 0, 20);
		List<ConventionStatementRowDTO> rows = rows(answer);
		assertEquals(3, rows.size());
		assertEquals("SANTE-001", rows.get(0).getCardNumber());
		assertEquals(amina.getId(), rows.get(0).getCardId());
		assertEquals("Amina Ben Salah", rows.get(0).getHolderName());
		figures(rows.get(0), 3, "170.400", "153.360");
		assertNull(rows.get(0).getTicketsWithoutFigures());
		assertEquals("SANTE-002", rows.get(1).getCardNumber());
		figures(rows.get(1), 0, "0", "0"); // returned in full on 2 January: nets to exactly 0, the use given back
		assertEquals("SANTE-003", rows.get(2).getCardNumber());
		figures(rows.get(2), 1, "0", "0");
		assertEquals(1L, rows.get(2).getTicketsWithoutFigures());
		Map<String, Object> totals = totals(answer);
		assertEquals(3L, totals.get("cards"));
		assertEquals(4L, totals.get("tickets"));
		money("170.400", totals.get("publicAmount"));
		money("153.360", totals.get("paidAmount"));
		money("17.040", totals.get("discountAmount"));
		assertEquals(1L, totals.get("ticketsWithoutFigures"));
		assertEquals("2026-12-01", answer.get("from"));
		assertEquals("2026-12-31", answer.get("to"));
		// January: the return of 2 January is December's, not January's
		Map<String, Object> january = tx(() -> statement.statement(sante, period("2027-01-01", "2027-01-31"),
				ConventionStatementQuery.byCard(null, 0, 20)));
		assertTrue(rows(january).isEmpty());
		assertEquals(0L, january.get("totalElements"));
	}

	@Test
	@DisplayName("By store: one row per store, a return at the store that made it; by card total = by store total"
			+ " (every store); one store kept: its rows only, the same figures as its own row")
	void byStoreAndTheTwoTotals() {
		decemberData();
		Map<String, Object> answer = byStore(null, null);
		List<ConventionStatementRowDTO> rows = rows(answer);
		assertEquals(2, rows.size());
		assertEquals("STORE-D", rows.get(0).getStoreCode());
		assertEquals(d.getId(), rows.get(0).getStoreId());
		assertEquals("Magasin D", rows.get(0).getStoreName());
		figures(rows.get(0), 2, "140.400", "126.360");
		assertEquals("STORE-E", rows.get(1).getStoreCode());
		figures(rows.get(1), 2, "30.000", "27.000");
		assertEquals(1L, rows.get(1).getTicketsWithoutFigures());
		assertEquals(2L, totals(answer).get("stores"));
		assertEquals(3L, totals(answer).get("cards"));
		sameTotals(totals(byCard(null, null, 0, 20)), totals(answer));
		// One store kept: by card its cards, by store its row; the same totals
		Map<String, Object> onlyD = byCard(d.getId(), null, 0, 20);
		assertEquals(2, rows(onlyD).size());
		figures(rows(onlyD).get(0), 2, "140.400", "126.360");
		figures(rows(onlyD).get(1), 0, "0", "0");
		sameTotals(totals(onlyD), totals(byStore(d.getId(), null)));
		figures(rows(byStore(d.getId(), null)).get(0), 2, "140.400", "126.360");
		// A store not taking the head office's promotions, or unknown: an empty page, no error
		for (Long other : new Long[] { b.getId(), n.getId(), 999L }) {
			assertTrue(rows(byCard(other, null, 0, 20)).isEmpty(), "store " + other);
			assertEquals(0L, totals(byCard(other, null, 0, 20)).get("tickets"));
		}
	}

	private static void sameTotals(Map<String, Object> one, Map<String, Object> other) {
		for (String key : new String[] { "tickets", "publicAmount", "paidAmount", "discountAmount",
				"ticketsWithoutFigures" }) {
			assertEquals(one.get(key), other.get(key), key);
		}
	}

	@Test
	@DisplayName("No store takes the head office's promotions: an empty page and zero totals, no error")
	void noStoreOfTheHeadOffice() {
		decemberData();
		tx(() -> session.createQuery("update Store s set s.ownerPromotions = 'LOCAL'").executeUpdate());
		Map<String, Object> answer = byCard(null, null, 0, 20);
		assertTrue(rows(answer).isEmpty());
		assertEquals(0L, answer.get("totalElements"));
		assertEquals(0, answer.get("totalPages"));
		money("0", totals(answer).get("publicAmount"));
		assertTrue(rows(byStore(null, null)).isEmpty());
		assertTrue(ticketList(tickets(amina, null, 0, 50)).isEmpty());
	}

	@Test
	@DisplayName("A return made at another store (none can be today): by store at the store that made it (E less, D"
			+ " whole), by card netting the ticket; the two totals still equal; in the tickets, under no ticket")
	void aReturnAtAnotherStore() {
		decemberData();
		returned(e, "SANTE-001", t1, dec(2, 10), dec(10, 10), 10.0, 9.0, 4.0);
		figures(rows(byCard(null, null, 0, 20)).get(0), 3, "160.400", "144.360");
		List<ConventionStatementRowDTO> stores = rows(byStore(null, null));
		figures(stores.get(0), 2, "140.400", "126.360");
		figures(stores.get(1), 2, "20.000", "18.000");
		sameTotals(totals(byCard(null, null, 0, 20)), totals(byStore(null, null)));
		ConventionStatementTicketDTO first = ticketList(tickets(amina, null, 0, 50)).get(0);
		assertEquals(t1, first.getSalesNumber());
		assertTrue(first.getReturns().isEmpty(), "D's ticket: E's return is under no ticket");
		money("160.400", totals(tickets(amina, null, 0, 50)).get("publicAmount")); // the sums have it
	}

	@Test
	@DisplayName("The search: the card number or the holder (case ignored); by store the store's code or name; the"
			+ " totals follow the search")
	void search() {
		decemberData();
		Map<String, Object> amina = byCard(null, " AMINA ", 0, 20);
		assertEquals(1, rows(amina).size());
		assertEquals("SANTE-001", rows(amina).get(0).getCardNumber());
		money("170.400", totals(amina).get("publicAmount"));
		assertEquals(1L, totals(amina).get("cards"));
		assertEquals("SANTE-003", rows(byCard(null, "003", 0, 20)).get(0).getCardNumber());
		assertEquals("SANTE-003", rows(byCard(null, "karim", 0, 20)).get(0).getCardNumber());
		assertTrue(rows(byCard(null, "50%", 0, 20)).isEmpty(), "LIKE's characters taken as text");
		Map<String, Object> storeE = byStore(null, "magasin e");
		assertEquals(1, rows(storeE).size());
		assertEquals("STORE-E", rows(storeE).get(0).getStoreCode());
		money("30.000", totals(storeE).get("publicAmount"));
		assertEquals(2L, totals(storeE).get("cards"));
	}

	@Test
	@DisplayName("The page: rows of the page only, totalElements and totalPages of all, the totals over every page")
	void paging() {
		decemberData();
		Map<String, Object> page = byCard(null, null, 1, 1);
		assertEquals(1, rows(page).size());
		assertEquals("SANTE-002", rows(page).get(0).getCardNumber());
		assertEquals(3L, page.get("totalElements"));
		assertEquals(3, page.get("totalPages"));
		assertEquals(1, page.get("number"));
		assertEquals(1, page.get("size"));
		money("170.400", totals(page).get("publicAmount"));
		assertEquals(4L, totals(page).get("tickets"));
		assertTrue(rows(byCard(null, null, 5, 1)).isEmpty(), "past the last page");
		assertEquals(ConventionStatementQuery.MAX_SIZE, byCard(null, null, 0, 1000).get("size"));
	}

	@Test
	@DisplayName("The tickets of a card: by completed date, the store, the cashier, the use, each return, the net, the"
			+ " limits' figure; of a card at one store; of a whole store (no card), paged, the totals over every page")
	void ticketsBehindARow() {
		decemberData();
		Map<String, Object> answer = tickets(amina, null, 0, 50);
		assertEquals("SANTE-001", answer.get("cardNumber"));
		assertEquals("Amina Ben Salah", answer.get("holderName"));
		List<ConventionStatementTicketDTO> list = ticketList(answer);
		assertEquals(3, list.size());
		assertEquals(t1, list.get(0).getSalesNumber());
		assertEquals("STORE-D", list.get(0).getStoreCode());
		assertEquals("Magasin D", list.get(0).getStoreName());
		assertEquals("Caissier D", list.get(0).getCashier());
		assertEquals(Boolean.TRUE, list.get(0).getUse());
		money("40.000", list.get(0).getLimitAmount());
		ConventionStatementTicketDTO partial = list.get(1);
		assertEquals(t2, partial.getSalesNumber());
		assertEquals(1, partial.getReturns().size());
		assertEquals("STORE-D", partial.getReturns().get(0).getStoreCode());
		money("10.100", partial.getReturns().get(0).getPublicAmount());
		money("9.090", partial.getReturns().get(0).getLimitAmount());
		money("40.400", partial.getNetPublicAmount());
		money("36.360", partial.getNetPaidAmount());
		money("4.040", partial.getNetDiscountAmount());
		assertFalse(partial.isReturnedInFull());
		assertEquals("STORE-E", list.get(2).getStoreCode());
		Map<String, Object> totals = totals(answer);
		assertEquals(3L, totals.get("tickets"));
		money("170.400", totals.get("publicAmount"));
		money("103.360", totals.get("limitAmount"));
		assertEquals(3L, answer.get("totalElements"));
		// One card at one store: the overruns page's call (card, month, store)
		List<ConventionStatementTicketDTO> atE = ticketList(tickets(amina, e.getId(), 0, 50));
		assertEquals(1, atE.size());
		assertEquals("STORE-E", atE.get(0).getStoreCode());
		// A whole store, paged by 2: the totals over every page, "rendu" on the ticket returned in January
		Map<String, Object> first = tickets(null, d.getId(), 0, 2);
		assertEquals("STORE-D", first.get("storeCode"));
		assertEquals("Magasin D", first.get("storeName"));
		assertNull(first.get("cardNumber"));
		assertEquals(2, ticketList(first).size());
		assertEquals(3L, first.get("totalElements"));
		assertEquals(2, first.get("totalPages"));
		money("140.400", totals(first).get("publicAmount"));
		assertEquals(2L, totals(first).get("tickets"));
		Map<String, Object> last = tickets(null, d.getId(), 1, 2);
		ConventionStatementTicketDTO rendu = ticketList(last).get(0);
		assertEquals(t4, rendu.getSalesNumber());
		assertEquals(Boolean.FALSE, rendu.getUse());
		assertTrue(rendu.isReturnedInFull());
		assertEquals(LocalDateTime.of(2027, 1, 2, 9, 0), rendu.getReturns().get(0).getReturnDate());
		money("0", rendu.getNetPublicAmount());
		money("140.400", totals(last).get("publicAmount"));
		// The older copy: its use, no figures, said
		ConventionStatementTicketDTO old = ticketList(tickets(karim, null, 0, 50)).get(0);
		assertEquals(Boolean.TRUE, old.getFiguresMissing());
		money("0", old.getPublicAmount());
		money("12.000", old.getLimitAmount());
		assertFalse(old.isReturnedInFull());
		assertEquals(1L, totals(tickets(karim, null, 0, 50)).get("ticketsWithoutFigures"));
		assertEquals(ConventionStatementQuery.TICKETS_MAX_SIZE, tickets(amina, null, 0, 1000).get("size"));
	}

	@Test
	@DisplayName("limitAmount equals what R1 sums: the card's month in the network and each store's part")
	void limitAmountIsR1s() {
		decemberData();
		HoConventionOverrunService overruns = new HoConventionOverrunService(session, storeRepository, () -> TODAY);
		@SuppressWarnings("unchecked")
		List<ConventionOverrunDTO> rows = (List<ConventionOverrunDTO>) tx(
				() -> overruns.list("2026-12", null, null, null, 0, 100)).get("content");
		ConventionOverrunDTO amount = rows.stream()
				.filter(r -> "SANTE-001".equals(r.getCardNumber()) && "AMOUNT_PER_MONTH".equals(r.getLimit()))
				.collect(Collectors.toList()).get(0);
		Map<String, Object> network = tickets(amina, null, 0, 50);
		money(amount.getActual().toString(), totals(network).get("limitAmount"));
		// The listed tickets add up to it too: each ticket's limits' figure less its returns'
		BigDecimal listed = BigDecimal.ZERO;
		for (ConventionStatementTicketDTO t : ticketList(network)) {
			listed = listed.add(t.getLimitAmount());
			for (ConventionStatementTicketDTO.Returned r : t.getReturns()) {
				listed = listed.subtract(r.getLimitAmount());
			}
		}
		money(amount.getActual().toString(), listed);
		for (ConventionOverrunDTO.StorePart part : amount.getStores()) {
			money(part.getAmount().toString(), totals(tickets(amina, part.getStoreId(), 0, 50)).get("limitAmount"));
		}
		assertEquals(2, amount.getStores().size());
	}

	@Test
	@DisplayName("The period: 366 days are read (a whole year), 367 refused; the class the store uses")
	void theCap() {
		decemberData();
		Map<String, Object> year = tx(() -> statement.statement(sante, period("2026-01-01", "2027-01-01"),
				ConventionStatementQuery.byCard(null, 0, 20)));
		money("1169.400", totals(year).get("publicAmount")); // December's 170.400 and November's 999
		ConventionException refused = assertThrows(ConventionException.class, () -> period("2026-01-01", "2027-01-02"));
		assertEquals(ConventionStatementPeriod.INVALID, refused.getCode());
	}

	@Test
	@DisplayName("A bean with the module on only (off: none, the API answers 404 CONVENTION_STATEMENT_UNAVAILABLE)")
	void onlyWithTheModule() {
		ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(HoConventionStatement.class)
				.withInitializer(c -> {
					c.getBeanFactory().registerSingleton("storeRepository", mock(StoreRepository.class));
					c.getBeanFactory().registerSingleton("entityManagerFactory",
							mock(javax.persistence.EntityManagerFactory.class));
				});
		runner.withPropertyValues("convention.enabled=true")
				.run(c -> assertEquals(1, c.getBeansOfType(ConventionStatementSource.class).size()));
		for (String off : new String[] { "convention.enabled=false", "convention.enabled=" }) {
			runner.withPropertyValues(off).run(c -> assertEquals(0, c.getBeansOfType(ConventionStatementSource.class)
					.size(), off));
		}
		runner.run(c -> assertEquals(0, c.getBeansOfType(ConventionStatementSource.class).size(), "no line"));
	}

	@Test
	@DisplayName("Every column of every query has a name of its own (SQL Server names no expression; found live)")
	void everyColumnNamed() {
		String[] queries = { HoConventionStatement.TOTALS + HoConventionStatement.fromCards(true),
				HoConventionStatement.TOTALS + HoConventionStatement.fromStores(true),
				HoConventionStatement.ROWS_BY_CARD + HoConventionStatement.fromCards(false),
				HoConventionStatement.ROWS_BY_STORE + HoConventionStatement.fromStores(false),
				HoConventionStatement.storeViewCards(true), HoConventionStatement.ticketsTotals(true),
				HoConventionStatement.ticketsPage(true), HoConventionStatement.pageReturns(true),
				HoConventionStatement.documents(true), HoConventionStatement.rowsPage(false, true),
				HoConventionStatement.rowsPage(true, true), HoConventionStatement.exportCount(true, true),
				HoConventionStatement.exportTickets(false, true), HoConventionStatement.exportTickets(true, true) };
		for (String sql : queries) {
			List<String> names = new ArrayList<>();
			for (String column : outerColumns(sql)) {
				String c = column.trim();
				Matcher m = Pattern.compile("(?:^[a-z]+\\.([a-z_]+)$)|(?:.*[)\\s]([a-z_]+)$)").matcher(c);
				assertTrue(m.matches() && !c.endsWith(")"), "no name: " + c + " in " + sql);
				names.add(m.group(1) != null ? m.group(1) : m.group(2));
			}
			assertEquals(names.size(), new HashSet<>(names).size(), "a name twice: " + names + " in " + sql);
		}
	}

	// ─── Part B4: the Excel files ────────────────────────────────────

	/** The Relevé's file of December (or a period) for the filters, read back. */
	private XSSFWorkbook export(ConventionStatementPeriod period, String view, Long store, String search, int limit)
			throws IOException {
		ConventionStatementQuery query = ConventionStatementQuery.of(view, store, search, 0, 1);
		try (ConventionStatementExcel excel = new ConventionStatementExcel(sante, period, query, ExportLabels.Lang.FR,
				LocalDateTime.of(2026, 12, 3, 9, 30), limit)) {
			tx(() -> {
				statement.export(sante, period, query, limit, excel);
				return null;
			});
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			excel.write(out);
			return new XSSFWorkbook(new ByteArrayInputStream(out.toByteArray()));
		}
	}

	private XSSFWorkbook export(String view, Long store, String search) throws IOException {
		return export(december(), view, store, search, ConventionStatementExcel.LIMIT);
	}

	/** The first row whose first cell is this text (null: none). */
	private static Row starting(Sheet sheet, String text) {
		for (Row row : sheet) {
			Cell first = row.getCell(0);
			if (first != null && first.getCellType() == CellType.STRING && text.equals(first.getStringCellValue())) {
				return row;
			}
		}
		return null;
	}

	/** The rows under the header row (the one starting with {@code header}) up to the first empty row. */
	private static List<Row> body(Sheet sheet, String header) {
		List<Row> rows = new ArrayList<>();
		int first = starting(sheet, header).getRowNum() + 1;
		for (int r = first; sheet.getRow(r) != null; r++) {
			rows.add(sheet.getRow(r));
		}
		return rows;
	}

	private static void cellMoney(Object expected, Cell cell) {
		BigDecimal value = BigDecimal.valueOf(cell.getNumericCellValue()).setScale(3, java.math.RoundingMode.HALF_UP);
		assertEquals(0, new BigDecimal(expected.toString()).compareTo(value), "expected " + expected + ", got " + value);
	}

	/** Sheet 1's total row against the page's totals, to the millime. */
	private static void sameAsThePage(Sheet sheet, Map<String, Object> totals) {
		Row total = starting(sheet, "Total");
		assertEquals(((Number) totals.get("tickets")).longValue(), (long) total.getCell(2).getNumericCellValue());
		cellMoney(totals.get("publicAmount"), total.getCell(3));
		cellMoney(totals.get("discountAmount"), total.getCell(4));
		cellMoney(totals.get("paidAmount"), total.getCell(5));
	}

	@Test
	@DisplayName("B4, by card: sheet 1's total = the page's to the millime; a row per card (the card as text, the older"
			+ " copy counted); the tickets sheet: each ticket, its store, returns, \"rendu\", net, and its total = sheet 1's")
	void exportByCard() throws IOException {
		decemberData();
		Map<String, Object> page = totals(byCard(null, null, 0, 20));
		try (XSSFWorkbook file = export("card", null, null)) {
			Sheet rows = file.getSheetAt(0);
			sameAsThePage(rows, page);
			assertEquals(Arrays.asList("SANTE-001", "SANTE-002", "SANTE-003"),
					body(rows, "Carte").stream().map(r -> r.getCell(0).getStringCellValue()).collect(Collectors.toList()));
			Row karimRow = starting(rows, "SANTE-003");
			assertEquals("Karim Trabelsi", karimRow.getCell(1).getStringCellValue());
			assertEquals(1.0, karimRow.getCell(6).getNumericCellValue(), 0.0); // the older copy
			assertEquals("Tous les magasins", starting(rows, "Magasin").getCell(1).getStringCellValue());
			assertEquals(LocalDate.of(2026, 12, 1), starting(rows, "Du").getCell(1).getLocalDateTimeCellValue()
					.toLocalDate());
			Sheet tickets = file.getSheet("Tickets");
			List<Row> lines = body(tickets, "Carte");
			assertEquals(5, lines.size());
			Row second = lines.get(1); // SANTE-001's second ticket, partly returned at D
			assertEquals("STORE-D — Magasin D", second.getCell(2).getStringCellValue());
			assertEquals(dec(5, 10), second.getCell(3).getLocalDateTimeCellValue());
			assertEquals(t2, second.getCell(4).getStringCellValue());
			assertEquals("Caissier D", second.getCell(5).getStringCellValue());
			assertTrue(second.getCell(10).getStringCellValue().startsWith("STORE-D-R"));
			cellMoney("10.100", second.getCell(11));
			cellMoney("40.400", second.getCell(14));
			Row t4Row = lines.get(3);
			assertEquals("Non", t4Row.getCell(6).getStringCellValue());
			assertEquals("Oui", t4Row.getCell(13).getStringCellValue()); // rendu (returned on 2 January)
			assertEquals("Oui", lines.get(4).getCell(17).getStringCellValue()); // the older copy: no amounts
			Row total = starting(tickets, "Total");
			assertEquals(((Number) page.get("tickets")).longValue(), (long) total.getCell(6).getNumericCellValue());
			cellMoney(page.get("publicAmount"), total.getCell(14));
			cellMoney(page.get("discountAmount"), total.getCell(15));
			cellMoney(page.get("paidAmount"), total.getCell(16));
		}
	}

	@Test
	@DisplayName("B4, by store and one store: each file's total = its page's; by card total = by store total; the store"
			+ " filter in the header block and only its tickets")
	void exportByStoreAndOneStore() throws IOException {
		decemberData();
		try (XSSFWorkbook stores = export("store", null, null); XSSFWorkbook cards = export("card", null, null);
				XSSFWorkbook oneStore = export("card", d.getId(), null)) {
			sameAsThePage(stores.getSheetAt(0), totals(byStore(null, null)));
			sameAsThePage(cards.getSheetAt(0), totals(byStore(null, null)));
			assertEquals(Arrays.asList("STORE-D", "STORE-E"), body(stores.getSheetAt(0), "Code magasin").stream()
					.map(r -> r.getCell(0).getStringCellValue()).collect(Collectors.toList()));
			assertEquals("Par magasin", starting(stores.getSheetAt(0), "Vue").getCell(1).getStringCellValue());
			sameAsThePage(oneStore.getSheetAt(0), totals(byCard(d.getId(), null, 0, 20)));
			assertEquals("STORE-D — Magasin D", starting(oneStore.getSheetAt(0), "Magasin").getCell(1)
					.getStringCellValue());
			for (Row line : body(oneStore.getSheet("Tickets"), "Carte")) {
				if (line.getCell(2) != null) {
					assertEquals("STORE-D — Magasin D", line.getCell(2).getStringCellValue());
				}
			}
			// The tickets sheet in the view by store: by store code, then date
			List<Row> lines = body(stores.getSheet("Tickets"), "Carte");
			assertEquals("STORE-E — Magasin E", lines.get(3).getCell(2).getStringCellValue());
		}
	}

	@Test
	@DisplayName("B4: the cap (a line at the top of each sheet, sheet 1's total still the page's, no tickets total);"
			+ " the search; an empty period; a card number with leading zeros kept whole")
	void exportCapSearchEmpty() throws IOException {
		decemberData();
		card(sante, "00042", null);
		sold(d, "00042", dec(10, 10), true, 5.0, 4.5, 4.5);
		Map<String, Object> page = totals(byCard(null, null, 0, 20));
		try (XSSFWorkbook cut = export(december(), "card", null, null, 2)) {
			Sheet rows = cut.getSheetAt(0);
			assertEquals("Fichier limité à 2 lignes : les 2 premières sur 4. Resserrez les filtres pour avoir le reste.",
					rows.getRow(1).getCell(0).getStringCellValue());
			assertEquals(2, body(rows, "Carte").size());
			sameAsThePage(rows, page);
			Sheet tickets = cut.getSheet("Tickets");
			assertTrue(tickets.getRow(1).getCell(0).getStringCellValue().contains("sur 6"));
			assertEquals(2, body(tickets, "Carte").size());
			assertNull(starting(tickets, "Total"), "no tickets total when cut");
			Cell zeros = starting(rows, "00042").getCell(0);
			assertEquals(CellType.STRING, zeros.getCellType());
		}
		try (XSSFWorkbook search = export("card", null, "karim")) {
			assertEquals(1, body(search.getSheetAt(0), "Carte").size());
			sameAsThePage(search.getSheetAt(0), totals(byCard(null, "karim", 0, 20)));
			assertEquals("SANTE-003", body(search.getSheet("Tickets"), "Carte").get(0).getCell(0).getStringCellValue());
			assertEquals("karim", starting(search.getSheetAt(0), "Recherche").getCell(1).getStringCellValue());
		}
		try (XSSFWorkbook empty = export(period("2026-10-01", "2026-10-31"), "card", null, null, 20000)) {
			Row total = starting(empty.getSheetAt(0), "Total");
			assertEquals(0.0, total.getCell(3).getNumericCellValue(), 0.0);
			assertNull(starting(empty.getSheetAt(0), "SANTE-001"));
			assertEquals(0.0, starting(empty.getSheet("Tickets"), "Total").getCell(7).getNumericCellValue(), 0.0);
		}
	}

	@Test
	@DisplayName("B4, the overruns' file: R1's rows for the filters (limit, counted, overrun; each store's share in one"
			+ " column), the count as the page's; a month that is not yyyy-MM refused before the file")
	void overrunsFile() throws IOException {
		decemberData();
		HoConventionOverrunService overruns = new HoConventionOverrunService(session, storeRepository, () -> TODAY);
		Map<String, Object> page = tx(() -> overruns.list(null, null, null, null, 0, 20));
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (ConventionOverrunExcel excel = new ConventionOverrunExcel(ExportLabels.Lang.EN)) {
			tx(() -> {
				overruns.export(null, sante.getId(), null, null, excel);
				return null;
			});
			excel.write(out);
		}
		try (XSSFWorkbook file = new XSSFWorkbook(new ByteArrayInputStream(out.toByteArray()))) {
			Sheet sheet = file.getSheetAt(0);
			assertEquals("Overruns", sheet.getSheetName());
			assertEquals("SANTE — Convention SANTE", starting(sheet, "Convention").getCell(1).getStringCellValue());
			List<Row> lines = body(sheet, "Convention code");
			assertEquals(((Number) page.get("totalElements")).longValue(), lines.size());
			Row row = lines.get(0);
			assertEquals("SANTE-001", row.getCell(2).getStringCellValue());
			assertEquals("Amount per month", row.getCell(4).getStringCellValue());
			cellMoney("100.000", row.getCell(6));
			cellMoney("103.360", row.getCell(7));
			cellMoney("3.360", row.getCell(8));
			assertEquals("STORE-D 2 / 76.360 ; STORE-E 1 / 27.000", row.getCell(9).getStringCellValue());
			Row total = starting(sheet, "Total");
			assertEquals(((Number) page.get("totalElements")).longValue(), (long) total.getCell(1).getNumericCellValue());
		}
		ConventionOverrunExcel unused = new ConventionOverrunExcel(ExportLabels.Lang.FR);
		ConventionException refused = assertThrows(ConventionException.class,
				() -> overruns.export("2026-13", null, null, null, unused));
		assertEquals(HoConventionOverrunService.MONTH_INVALID, refused.getCode());
		unused.close();
	}

	/** The select list of the outer query (or of a union's first branch), split on its own commas. */
	private static List<String> outerColumns(String sql) {
		List<String> columns = new ArrayList<>();
		int depth = 0;
		int start = "select ".length();
		for (int i = start; i < sql.length(); i++) {
			char ch = sql.charAt(i);
			if (ch == '(') {
				depth++;
			} else if (ch == ')') {
				depth--;
			} else if (depth == 0 && ch == ',') {
				columns.add(sql.substring(start, i));
				start = i + 1;
			} else if (depth == 0 && sql.startsWith(" from ", i)) {
				columns.add(sql.substring(start, i));
				return columns;
			}
		}
		throw new AssertionError("no from: " + sql);
	}
}
