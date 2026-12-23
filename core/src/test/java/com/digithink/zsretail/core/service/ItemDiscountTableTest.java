package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import javax.persistence.PersistenceException;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.Configuration;
import org.hibernate.stat.Statistics;
import org.hibernate.tool.hbm2ddl.SchemaExport;
import org.hibernate.tool.schema.TargetType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.digithink.zsretail.core.dto.PricingResult;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemDiscount;
import com.digithink.zsretail.core.model.enumeration.RecordOrigin;
import com.digithink.zsretail.core.repository.ItemDiscountRepository;

/**
 * 3.12.0 (ZEN), a discount percentage per item: the table (its section of db/3.12.0/update.sql is Hibernate's form), which
 * percentage counts on a day, and the queries of a price, counted, over H2.
 */
class ItemDiscountTableTest {

	private static final LocalDate TODAY = LocalDate.now();

	private SessionFactory sessions;
	private Session session;
	private Statistics statistics;
	private ItemDiscountRepository rows;
	private ItemDiscounts discounts;
	private PricingService pricing;

	@BeforeEach
	void setUp() {
		sessions = new Configuration().addAnnotatedClass(ItemDiscount.class)
				.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:itemdiscount;MODE=MSSQLServer")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.generate_statistics", "true")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
		session = sessions.openSession();
		statistics = sessions.getStatistics();
		rows = new JpaRepositoryFactory(session).getRepository(ItemDiscountRepository.class);
		discounts = new ItemDiscounts(rows);
		pricing = new PricingService(); // the setting off
		ReflectionTestUtils.setField(pricing, "itemDiscounts", discounts);
	}

	@AfterEach
	void tearDown() {
		session.close();
		sessions.close();
	}

	// ─── The table ─────────────────────────────────────────────────

	@Test
	@DisplayName("The section item-discount holds every statement Hibernate writes for the table, word for word, each guarded")
	void scriptIsHibernatesForm() throws Exception {
		String whole;
		try (InputStream in = getClass().getResourceAsStream("/db/3.12.0/update.sql")) {
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		String section = normalised(whole.substring(whole.indexOf("-- >>> section item-discount"),
				whole.indexOf("-- <<< section item-discount")).replaceAll("(?m)--.*$", ""));
		List<String> ddl = hibernateDdl();
		assertEquals(2, ddl.size(), "the table and its unique key: " + ddl);
		for (String statement : ddl) {
			assertTrue(section.contains(normalised(statement)), "not in the section: " + statement);
		}
		assertTrue(section.contains("if object_id(n'item_discount', n'u') is null create table item_discount"));
		assertTrue(section.contains("if object_id(n'uk_item_discount', n'uq') is null alter table item_discount"));
	}

	private static List<String> hibernateDdl() throws Exception {
		StandardServiceRegistry registry = new StandardServiceRegistryBuilder()
				.applySetting(AvailableSettings.DIALECT, "org.hibernate.dialect.SQLServer2012Dialect")
				.applySetting("hibernate.temp.use_jdbc_metadata_defaults", "false").build();
		Path file = Files.createTempFile("item-discount-ddl", ".sql");
		try {
			Metadata metadata = new MetadataSources(registry).addAnnotatedClass(ItemDiscount.class).getMetadataBuilder()
					.applyPhysicalNamingStrategy(new SpringPhysicalNamingStrategy())
					.applyImplicitNamingStrategy(new SpringImplicitNamingStrategy()).build();
			new SchemaExport().setFormat(false).setDelimiter(";").setOutputFile(file.toString())
					.createOnly(EnumSet.of(TargetType.SCRIPT), metadata);
			return Files.readAllLines(file, StandardCharsets.UTF_8).stream().map(line -> line.trim().replaceAll(";$", ""))
					.filter(line -> !line.isEmpty()).collect(Collectors.toList());
		} finally {
			Files.deleteIfExists(file);
			StandardServiceRegistryBuilder.destroy(registry);
		}
	}

	private static String normalised(String sql) {
		return sql.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
	}

	@Test
	@DisplayName("Written and read back: 8 decimals kept, by hand and from this installation when nothing is said")
	void writtenAndReadBack() {
		row("A", "33.38898164", TODAY, null);
		session.clear();
		ItemDiscount read = rows.findAll().get(0);
		assertEquals(new BigDecimal("33.38898164"), read.getPercentage());
		assertEquals(TODAY, read.getStartDate());
		assertNull(read.getEndDate());
		assertNull(read.getFileName());
		assertEquals(RecordOrigin.LOCAL, read.getOrigin());
	}

	@Test
	@DisplayName("Refused: 0, 100, a second row of the same code and start; accepted: the same code from another day")
	void refused() {
		row("A", "20", TODAY, null);
		row("A", "20", TODAY.plusDays(1), null);
		assertThrows(PersistenceException.class, () -> row("A", "30", TODAY, null));
		assertThrows(PersistenceException.class, () -> row("B", "0", TODAY, null));
		assertThrows(PersistenceException.class, () -> row("B", "100", TODAY, null));
	}

	// ─── Which percentage counts on a day ──────────────────────────

	@Test
	@DisplayName("The latest start reached: today 20, 30 from tomorrow; its end day included; an older one never comes back")
	void latestStartReached() {
		row("A", "20", TODAY.minusDays(9), null);
		row("A", "30", TODAY.plusDays(1), TODAY.plusDays(3));
		Item a = item("A", null);
		assertEquals(20.0, on(TODAY, a));
		assertEquals(30.0, on(TODAY.plusDays(1), a));
		assertEquals(30.0, on(TODAY.plusDays(3), a), "its last day");
		assertNull(on(TODAY.plusDays(4), a), "20 % permanent, then 30 % ended: none");
		assertNull(on(TODAY.minusDays(10), a), "before the first one");
	}

	@Test
	@DisplayName("The item's own code first, then its ERP item number: a variant at 30, the others at 20; its own ended: the number's")
	void ownCodeThenErpNumber() {
		row("SHIRT", "20", TODAY, null);
		row("SHIRT-M", "30", TODAY, TODAY.plusDays(2));
		Item m = item("SHIRT-M", "SHIRT");
		assertEquals(30.0, on(TODAY, m));
		assertEquals(20.0, on(TODAY, item("SHIRT-S", "SHIRT")));
		assertEquals(20.0, on(TODAY.plusDays(3), m), "its own is over: its number's");
		assertNull(on(TODAY, item("OTHER", null)));
		assertNull(on(TODAY, item("OTHER", "TROUSERS")));
	}

	@Test
	@DisplayName("Codes compared as the database does: spaces around, small or capital letters")
	void codesInAnyCase() {
		row("SHIRT", "20", TODAY, null);
		ItemDiscount found = rows.findAll().get(0);
		// SQL Server answers the row of SHIRT for shirt; H2 does not: the answer given by hand
		ItemDiscountsOfDay day = new ItemDiscountsOfDay(codes -> Arrays.asList(found));
		assertSame(found, day.of(item(" shirt ", null)));
	}

	// ─── The queries ───────────────────────────────────────────────

	@Test
	@DisplayName("Table empty: one look at the first price, then no query; right after a write and a delete it is known")
	void emptyTableCostsNothing() {
		Item a = item("A", null);
		assertNull(price(a).getDiscountPercentage());
		statistics.clear();
		for (int i = 0; i < 50; i++) {
			assertNull(price(a).getDiscountPercentage());
		}
		assertEquals(0, statistics.getPrepareStatementCount(), "50 prices, the table empty");

		ItemDiscount row = row("A", "20", TODAY, null);
		assertEquals(20.0, price(a).getDiscountPercentage());
		assertTrue(price(a).isFromItemDiscount());
		statistics.clear();
		price(a);
		assertEquals(1, statistics.getPrepareStatementCount(), "the table used: one query per price");

		session.beginTransaction();
		rows.delete(row);
		session.getTransaction().commit();
		assertNull(price(a).getDiscountPercentage());
		statistics.clear();
		price(a);
		assertEquals(0, statistics.getPrepareStatementCount(), "empty again");
	}

	@Test
	@DisplayName("All the lines of a cart in one query, each code once; more than 1,000 codes: by 1,000")
	void oneQueryForACart() {
		row("SHIRT", "20", TODAY, null);
		row("B", "10", TODAY, null);
		discounts.used();
		List<Item> cart = Arrays.asList(item("SHIRT-S", "SHIRT"), item("SHIRT-M", "SHIRT"), item("B", null), item("C", null));
		statistics.clear();
		ItemDiscountsOfDay day = discounts.on(TODAY);
		day.expect(cart);
		assertEquals(0, statistics.getPrepareStatementCount(), "announced, not read yet");
		assertEquals(Arrays.asList(20.0, 20.0, 10.0, null), cart.stream().map(
				i -> pricing.calculateItemPrice(i, null, BigDecimal.ONE, null, day).getDiscountPercentage())
				.collect(Collectors.toList()));
		day.expect(cart); // announced again: read already
		cart.forEach(day::of);
		assertEquals(1, statistics.getPrepareStatementCount());

		statistics.clear();
		ItemDiscountsOfDay large = discounts.on(TODAY);
		large.expect(java.util.stream.IntStream.range(0, 1001).mapToObj(i -> item("X" + i, null))
				.collect(Collectors.toList()));
		large.of(cart.get(0));
		assertEquals(2, statistics.getPrepareStatementCount());
	}

	@Test
	@DisplayName("A write in a transaction is looked at once it ends, one time for all its rows; a batch says it itself")
	void knownAtTheEndOfTheTransaction() {
		assertFalse(discounts.used());
		TransactionSynchronizationManager.initSynchronization();
		try {
			row("A", "20", TODAY, null);
			row("B", "20", TODAY, null);
			assertFalse(discounts.used(), "nobody waits for rows not committed");
			List<TransactionSynchronization> atTheEnd = TransactionSynchronizationManager.getSynchronizations();
			assertEquals(1, atTheEnd.size());
			atTheEnd.get(0).afterCompletion(TransactionSynchronization.STATUS_COMMITTED);
		} finally {
			TransactionSynchronizationManager.clearSynchronization();
		}
		assertTrue(discounts.used());

		session.beginTransaction();
		session.createQuery("delete from ItemDiscount").executeUpdate();
		session.getTransaction().commit();
		assertTrue(discounts.used(), "a bulk delete is not seen by itself");
		ItemDiscounts.written();
		assertFalse(discounts.used());
	}

	// ─── With the ERP's discount ───────────────────────────────────

	@Test
	@DisplayName("The higher of the ERP's discount and the item's; a tie is the item's; the unit price never moves")
	void withTheErpDiscount() {
		ItemDiscount own = new ItemDiscount();
		own.setPercentage(new BigDecimal("20"));
		for (Object[] c : new Object[][] { { null, 20.0, true }, { 10.0, 20.0, true }, { 20.0, 20.0, true }, { 25.0, 25.0, false } }) {
			PricingResult price = PricingService.withItemDiscount(new Item(), new PricingResult(84.0, false, (Double) c[0], "SALES_PRICE"), own);
			assertEquals(c[1], price.getDiscountPercentage());
			assertEquals(c[2], price.isFromItemDiscount());
			assertEquals(84.0, price.getUnitPrice());
			assertEquals("SALES_PRICE", price.getSource());
		}
		PricingResult erp = PricingService.withItemDiscount(new Item(), new PricingResult(84.0, false, 10.0, "ITEM"), null);
		assertEquals(10.0, erp.getDiscountPercentage());
		assertFalse(erp.isFromItemDiscount());
	}

	// ─── Helpers ───────────────────────────────────────────────────

	private Double on(LocalDate day, Item item) {
		ItemDiscount found = discounts.on(day).of(item);
		return found == null ? null : found.getPercentage().doubleValue();
	}

	private PricingResult price(Item item) {
		return pricing.calculateItemPrice(item, null, BigDecimal.ONE, null);
	}

	private static Item item(String code, String navItemNo) {
		Item item = new Item();
		item.setItemCode(code);
		item.setNavItemNo(navItemNo);
		item.setUnitPrice(100.0);
		return item;
	}

	private ItemDiscount row(String code, String percentage, LocalDate start, LocalDate end) {
		ItemDiscount row = new ItemDiscount();
		row.setCode(code);
		row.setPercentage(new BigDecimal(percentage));
		row.setStartDate(start);
		row.setEndDate(end);
		session.beginTransaction();
		try {
			ItemDiscount saved = rows.saveAndFlush(row);
			session.getTransaction().commit();
			return saved;
		} catch (RuntimeException e) {
			session.getTransaction().rollback();
			session.clear();
			throw e;
		}
	}
}
