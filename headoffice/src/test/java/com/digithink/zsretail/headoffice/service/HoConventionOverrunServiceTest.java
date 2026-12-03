package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;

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

import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.headoffice.dto.ConventionOverrunDTO;
import com.digithink.zsretail.headoffice.model.HoReturn;
import com.digithink.zsretail.headoffice.model.HoTicket;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;

/**
 * 3.6.0, conventions step 6, part R1: the overruns, over H2 (MSSQLServer mode) with the real native SQL (the plan and
 * the page reads are checked live on SQL Server; the decimal rule proved there against Quantities.roundExactSum). Stores
 * D and E take the head office's promotions, B owns its own (LOCAL), N has not reported. SANTE: 2 uses a day, 3 a month,
 * 300.000 a month; FREE: no limit.
 */
class HoConventionOverrunServiceTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 12, 2);
	private static SessionFactory sessions;

	private Session session;
	private HoConventionOverrunService service;
	private Store d;
	private Store e;
	private Store b;
	private Store n;
	private Convention sante;
	private Convention free;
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
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:hoconventionoverrun;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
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
		service = new HoConventionOverrunService(session, repositories.getRepository(StoreRepository.class), () -> TODAY);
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
		sante = convention("SANTE", 2, 3, 300.0);
		free = convention("FREE", null, null, null);
		card(sante, "SANTE-001", "Amina Ben Salah");
		card(sante, "SANTE-002", null);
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
			store.setName("Name " + code);
			store.setOwnerPromotions(ownerPromotions);
			store.setApiKeyHash("hash-" + code);
			session.persist(store);
			return store;
		});
	}

	private Convention convention(String code, Integer perDay, Integer perMonth, Double amount) {
		return tx(() -> {
			Convention c = new Convention();
			c.setCode(code);
			c.setName("Convention " + code);
			c.setOrganisation("Org " + code);
			c.setStartDate(LocalDate.of(2026, 1, 1));
			c.setStatus(ConventionStatus.ACTIVE);
			c.setMaxUsesPerDay(perDay);
			c.setMaxUsesPerMonth(perMonth);
			c.setMaxAmountPerMonth(amount);
			session.persist(c);
			return c;
		});
	}

	private void card(Convention convention, String number, String holder) {
		tx(() -> {
			ConventionCard card = new ConventionCard();
			card.setConvention(session.getReference(Convention.class, convention.getId()));
			card.setCardNumber(number);
			card.setStatus(ConventionCardStatus.ACTIVE);
			card.setHolderName(holder);
			session.persist(card);
			return null;
		});
	}

	private void sold(Store store, String code, String card, LocalDateTime at, Boolean use, Double amount) {
		tx(() -> {
			HoTicket t = new HoTicket();
			t.setStore(session.getReference(Store.class, store.getId()));
			t.setSalesNumber(store.getCode() + "-T" + (++numbers));
			t.setSalesDate(at.minusMinutes(1));
			t.setCompletedDate(at);
			t.setStatus("COMPLETED");
			t.setConventionCode(code);
			t.setConventionCardNumber(card);
			t.setConventionUse(use);
			t.setConventionAmount(amount);
			session.persist(t);
			return null;
		});
	}

	private void sold(Store store, String card, LocalDateTime at, double amount) {
		sold(store, "SANTE", card, at, true, amount);
	}

	private void returned(Store store, String card, LocalDateTime originalAt, LocalDateTime at, double amount) {
		tx(() -> {
			HoReturn r = new HoReturn();
			r.setStore(session.getReference(Store.class, store.getId()));
			r.setReturnNumber(store.getCode() + "-R" + (++numbers));
			r.setReturnDate(at);
			r.setStatus("COMPLETED");
			r.setConventionCode("SANTE");
			r.setConventionCardNumber(card);
			r.setOriginalCompletedDate(originalAt);
			r.setConventionAmount(amount);
			session.persist(r);
			return null;
		});
	}

	private static LocalDateTime on(int month, int day, int hour) {
		return LocalDateTime.of(2026, month, day, hour, 0);
	}

	@SuppressWarnings("unchecked")
	private List<ConventionOverrunDTO> rows(String month, Long conventionId, Long storeId, String search) {
		return (List<ConventionOverrunDTO>) tx(() -> service.list(month, conventionId, storeId, search, 0, 100))
				.get("content");
	}

	private List<ConventionOverrunDTO> rows() {
		return rows("2026-12", null, null, null);
	}

	private static ConventionOverrunDTO only(List<ConventionOverrunDTO> rows, String limit) {
		List<ConventionOverrunDTO> found = rows.stream().filter(r -> limit.equals(r.getLimit()))
				.collect(Collectors.toList());
		assertEquals(1, found.size(), limit + " rows: " + rows);
		return found.get(0);
	}

	private static void figures(ConventionOverrunDTO row, String max, String actual, String over) {
		assertEquals(0, new BigDecimal(max).compareTo(row.getMax()), "max " + row.getMax());
		assertEquals(0, new BigDecimal(actual).compareTo(row.getActual()), "actual " + row.getActual());
		assertEquals(0, new BigDecimal(over).compareTo(row.getOver()), "over " + row.getOver());
	}

	// ─── The three limits ────────────────────────────────────────────

	@Test
	@DisplayName("Uses per day: 3 on a day over 2 is a row (the day, each store's part); exactly 2 is not")
	void usesPerDay() {
		sold(d, "SANTE-001", on(12, 2, 9), 10.0);
		sold(d, "SANTE-001", on(12, 2, 10), 10.0);
		sold(e, "SANTE-001", on(12, 2, 11), 10.0);
		sold(d, "SANTE-002", on(12, 2, 9), 10.0);
		sold(e, "SANTE-002", on(12, 2, 10), 10.0); // SANTE-002: exactly 2
		List<ConventionOverrunDTO> rows = rows();
		assertEquals(1, rows.size(), rows.toString());
		ConventionOverrunDTO row = only(rows, "USES_PER_DAY");
		assertEquals("SANTE-001", row.getCardNumber());
		assertEquals("Amina Ben Salah", row.getHolderName());
		assertEquals("2026-12-02", row.getDay());
		assertEquals("2026-12", row.getMonth());
		assertEquals("Convention SANTE", row.getConventionName());
		figures(row, "2", "3", "1");
		assertEquals(2, row.getStores().size());
		assertEquals("STORE-D", row.getStores().get(0).getCode());
		assertEquals(2, row.getStores().get(0).getUses());
		assertEquals(0, new BigDecimal("20.000").compareTo(row.getStores().get(0).getAmount()));
		assertEquals(1, row.getStores().get(1).getUses());
	}

	@Test
	@DisplayName("Uses per month: 4 on four days over 3 is a row, without a day; exactly 3 is not")
	void usesPerMonth() {
		for (int day = 1; day <= 4; day++) {
			sold(day % 2 == 0 ? d : e, "SANTE-001", on(12, day, 10), 10.0);
		}
		for (int day = 1; day <= 3; day++) {
			sold(d, "SANTE-002", on(12, day, 10), 10.0);
		}
		ConventionOverrunDTO row = only(rows(), "USES_PER_MONTH");
		assertEquals("SANTE-001", row.getCardNumber());
		assertNull(row.getDay());
		figures(row, "3", "4", "1");
		assertEquals(2, row.getStores().size());
	}

	@Test
	@DisplayName("Amount per month: 300.001 over 300 is a row, the excess 0.001 exact; exactly 300.000 is not")
	void amountPerMonth() {
		sold(d, "SANTE-001", on(12, 1, 10), 150.0005);
		sold(e, "SANTE-001", on(12, 5, 10), 150.0005);
		sold(d, "SANTE-002", on(12, 1, 10), 100.1);
		sold(e, "SANTE-002", on(12, 6, 10), 199.9);
		ConventionOverrunDTO row = only(rows(), "AMOUNT_PER_MONTH");
		assertEquals("SANTE-001", row.getCardNumber());
		figures(row, "300.000", "300.001", "0.001");
		assertEquals(1, rows().size(), "SANTE-002 at exactly 300.000 is no overrun");
	}

	@Test
	@DisplayName("A2's half millime in the network: 384.925 + 643.17408 less 384.925 x 3.28 / 4 + 643.17408 is 69.287")
	void halfMillime() {
		Convention a2 = convention("A2", null, null, 69.286);
		card(a2, "A2-001", null);
		sold(d, "A2", "A2-001", on(12, 2, 10), true, 384.925 + 643.17408);
		tx(() -> {
			HoReturn r = new HoReturn();
			r.setStore(session.getReference(Store.class, d.getId()));
			r.setReturnNumber("A2-R");
			r.setReturnDate(on(12, 3, 10));
			r.setStatus("COMPLETED");
			r.setConventionCode("A2");
			r.setConventionCardNumber("A2-001");
			r.setOriginalCompletedDate(on(12, 2, 10));
			r.setConventionAmount(384.925 * 3.28 / 4 + 643.17408);
			session.persist(r);
			return null;
		});
		ConventionOverrunDTO row = only(rows(), "AMOUNT_PER_MONTH");
		figures(row, "69.286", "69.287", "0.001");
	}

	// ─── The returns ─────────────────────────────────────────────────

	@Test
	@DisplayName("A full return brings the uses back under the limit (the ticket's use 0, as the store sends it again)")
	void fullReturn() {
		sold(d, "SANTE-001", on(12, 2, 9), 10.0);
		sold(d, "SANTE-001", on(12, 2, 10), 10.0);
		sold(e, "SANTE", "SANTE-001", on(12, 2, 11), false, 10.0); // fully returned: no longer a use
		returned(e, "SANTE-001", on(12, 2, 11), on(12, 2, 12), 10.0);
		assertTrue(rows().isEmpty(), rows().toString());
	}

	@Test
	@DisplayName("A partial return brings the amount back under: 350 less 50 is 300.000, less 49.999 is 300.001")
	void partialReturn() {
		sold(d, "SANTE-001", on(12, 1, 10), 350.0);
		returned(d, "SANTE-001", on(12, 1, 10), on(12, 3, 10), 50.0);
		assertTrue(rows().isEmpty(), rows().toString());
		sold(d, "SANTE-002", on(12, 1, 10), 350.0);
		returned(d, "SANTE-002", on(12, 1, 10), on(12, 3, 10), 49.999);
		figures(only(rows(), "AMOUNT_PER_MONTH"), "300.000", "300.001", "0.001");
	}

	@Test
	@DisplayName("A return made in the next month gives back to the month of the sale (November under; December untouched)")
	void returnInTheNextMonth() {
		sold(d, "SANTE-001", on(11, 28, 10), 320.0);
		returned(d, "SANTE-001", on(11, 28, 10), on(12, 2, 10), 30.0);
		sold(d, "SANTE-001", on(12, 1, 10), 301.0);
		assertTrue(rows("2026-11", null, null, null).isEmpty(), "November: 320 less 30 is 290");
		figures(only(rows(), "AMOUNT_PER_MONTH"), "300.000", "301.000", "1.000");
	}

	@Test
	@DisplayName("A return made at another store: counted at the store that made it (its part negative)")
	void returnAtAnotherStore() {
		sold(d, "SANTE-001", on(12, 1, 10), 200.0);
		sold(d, "SANTE-001", on(12, 2, 10), 200.0);
		returned(e, "SANTE-001", on(12, 2, 10), on(12, 3, 10), 50.0);
		ConventionOverrunDTO row = only(rows(), "AMOUNT_PER_MONTH");
		figures(row, "300.000", "350.000", "50.000");
		assertEquals(0, new BigDecimal("-50.000").compareTo(row.getStores().get(1).getAmount()));
		assertEquals("STORE-E", row.getStores().get(1).getCode());
	}

	// ─── Which stores, which conventions ─────────────────────────────

	@Test
	@DisplayName("A LOCAL store's copies and a store that has not reported are ignored")
	void localStoreIgnored() {
		sold(d, "SANTE-001", on(12, 2, 9), 10.0);
		sold(d, "SANTE-001", on(12, 2, 10), 10.0);
		sold(b, "SANTE-001", on(12, 2, 11), 290.0);
		sold(n, "SANTE-001", on(12, 2, 12), 290.0);
		assertTrue(rows().isEmpty(), rows().toString());
	}

	@Test
	@DisplayName("A convention without limits never appears")
	void noLimits() {
		for (int i = 0; i < 6; i++) {
			sold(d, "FREE", "FREE-001", on(12, 2, 8 + i), true, 500.0);
		}
		assertTrue(rows().isEmpty(), rows().toString());
	}

	// ─── Filters, order, paging, count ───────────────────────────────

	private void threeOverruns() {
		for (int i = 0; i < 4; i++) { // SANTE-001: 4 on Dec 2 (day 2) and 4 in the month (3), 40.0
			sold(i < 3 ? d : e, "SANTE-001", on(12, 2, 8 + i), 10.0);
		}
		sold(e, "SANTE-002", on(12, 3, 9), 310.0); // SANTE-002: amount only (store E alone)
	}

	@Test
	@DisplayName("The order: convention, card, limit (day, month uses, amount); paging in the query; the count the same")
	void orderPagingCount() {
		threeOverruns();
		List<ConventionOverrunDTO> all = rows();
		assertEquals(3, all.size());
		assertEquals("USES_PER_DAY", all.get(0).getLimit());
		assertEquals("USES_PER_MONTH", all.get(1).getLimit());
		assertEquals("SANTE-002", all.get(2).getCardNumber());
		Map<String, Object> first = tx(() -> service.list("2026-12", null, null, null, 0, 2));
		Map<String, Object> second = tx(() -> service.list("2026-12", null, null, null, 1, 2));
		assertEquals(3L, first.get("totalElements"));
		assertEquals(2, first.get("totalPages"));
		assertEquals(2, ((List<?>) first.get("content")).size());
		assertEquals(1, ((List<?>) second.get("content")).size());
		assertEquals("SANTE-002", ((ConventionOverrunDTO) ((List<?>) second.get("content")).get(0)).getCardNumber());
		assertEquals(3L, tx(() -> service.count("2026-12")).get("count"));
		assertEquals(0L, tx(() -> service.count("2026-11")).get("count"));
	}

	@Test
	@DisplayName("Filters: the convention, the store that took part, the card number and the holder's name")
	void filters() {
		threeOverruns();
		Convention other = convention("OTHER", 1, null, null);
		card(other, "OTHER-001", null);
		sold(d, "OTHER", "OTHER-001", on(12, 2, 9), true, 1.0);
		sold(d, "OTHER", "OTHER-001", on(12, 2, 10), true, 1.0);
		assertEquals(4, rows().size());
		assertEquals(3, rows("2026-12", sante.getId(), null, null).size());
		assertEquals(3, rows("2026-12", null, d.getId(), null).size(), "D: SANTE-001's two, OTHER-001");
		assertEquals(3, rows("2026-12", null, e.getId(), null).size(), "E: SANTE-001's two, SANTE-002");
		assertEquals(0, rows("2026-12", null, b.getId(), null).size());
		assertEquals(2, rows("2026-12", null, null, "nte-001").size(), "part of the card number");
		assertEquals(2, rows("2026-12", null, null, "ben salah").size(), "the holder's name");
		assertEquals(0, rows("2026-12", null, null, "%").size(), "LIKE's characters are text");
		long count = (Long) tx(() -> service.list("2026-12", null, e.getId(), null, 0, 1)).get("totalElements");
		assertEquals(3L, count, "the total with the filters");
	}

	@Test
	@DisplayName("Step 5, B2: the month's queries say convention_code is not null (the re-filtered indexes); their rows are"
			+ " R1's own, filter for filter (a card copy without a code, never sent by a store, never counted either way)")
	void sameRowsWithTheCodeCondition() {
		threeOverruns();
		returned(e, "SANTE-002", on(12, 3, 9), on(12, 4, 10), 5.0);
		sold(d, null, "SANTE-001", on(12, 2, 15), true, 99.0);
		sold(d, null, "SANTE-001", on(12, 2, 16), true, 99.0);
		String now = HoConventionOverrunService.SELECT_ROWS + HoConventionOverrunService.FROM_ROWS
				+ " order by c.code, g.card, g.row_kind, g.on_day";
		String before = now.replace(" and t.convention_code is not null", "").replace(" and r.convention_code is not null",
				"");
		assertEquals(4, (now.length() - now.replace("convention_code is not null", "").length())
				/ "convention_code is not null".length(), "the two day-use groupings, the tickets' and the returns' amounts");
		java.util.List<Long> network = java.util.Arrays.asList(d.getId(), e.getId());
		for (Long store : new Long[] { null, d.getId(), e.getId() }) {
			for (String search : new String[] { null, "ben salah" }) {
				HoConventionOverrunService.Filters f = new HoConventionOverrunService.Filters(java.time.YearMonth.of(2026, 12),
						null, store, search, network);
				List<?> rowsBefore = tx(() -> f.bind(session.createNativeQuery(before)).getResultList());
				List<?> rowsNow = tx(() -> f.bind(session.createNativeQuery(now)).getResultList());
				assertEquals(rowsBefore.stream().map(r -> java.util.Arrays.deepToString((Object[]) r))
						.collect(Collectors.toList()), rowsNow.stream().map(r -> java.util.Arrays.deepToString((Object[]) r))
								.collect(Collectors.toList()), "store " + store + ", search " + search);
			}
		}
		assertEquals(3, rows().size(), "the three overruns of R1, nothing from the copies without a code");
	}

	@Test
	@DisplayName("Every column of the two result sets has its own name (SQL Server leaves an expression unnamed:"
			+ " Hibernate refuses two empty names; H2 names them, so only this check catches it)")
	void namedColumns() {
		for (String sql : new String[] { HoConventionOverrunService.SELECT_ROWS + "from",
				HoConventionOverrunService.PARTS }) {
			String list = sql.substring("select ".length(), sql.indexOf(" from"));
			java.util.Set<String> names = new java.util.HashSet<>();
			for (String item : list.split(",(?![^(]*\\))")) {
				String trimmed = item.trim();
				String name = trimmed.matches("[a-z]+\\.[a-z_]+") ? trimmed.substring(trimmed.indexOf('.') + 1)
						: trimmed.matches(".*\\) [a-z_]+") ? trimmed.substring(trimmed.lastIndexOf(' ') + 1) : null;
				assertTrue(name != null, "a name for " + trimmed);
				assertTrue(names.add(name), "a single " + name);
			}
		}
	}

	@Test
	@DisplayName("The month: the current one when absent; not yyyy-MM: 400 CONVENTION_OVERRUN_MONTH_INVALID")
	void month() {
		assertEquals("2026-12", tx(() -> service.list(null, null, null, null, 0, 20)).get("month"));
		ConventionException bad = assertThrows(ConventionException.class, () -> service.list("12/2026", null, null, null,
				0, 20));
		assertEquals(400, bad.getStatus());
		assertEquals(HoConventionOverrunService.MONTH_INVALID, bad.getCode());
	}
}
