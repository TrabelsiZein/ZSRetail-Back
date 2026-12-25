package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.support.JpaContext;
import com.digithink.zsretail.headoffice.model.HoDownChange;

/**
 * Stock points (speed): the JDBC write of many codes, one statement for many (3.12.0): on H2, the statement SQL Server runs.
 * Through CopiesDownFeed, the numbers are those of the JPA path.
 */
class JdbcDownChangeBatchTest {

	private static AnnotationConfigApplicationContext context;

	@BeforeAll
	static void start() {
		context = JpaContext.start("down-change-batch", "headoffice", Collections.emptyMap());
	}

	@AfterAll
	static void stop() {
		context.close();
	}

	private static JdbcDownChangeBatch batch() {
		return new JdbcDownChangeBatch(context.getBean(JdbcTemplate.class));
	}

	private static List<String> stored(DataDomain domain) {
		return context.getBean(JdbcTemplate.class).query("select record_code, store_id, change_version, active, created_by from"
				+ " ho_down_change where domain = ? and created_at is not null and updated_at is not null order by record_code,"
				+ " store_id", (rs, i) -> rs.getString(1) + " " + rs.getString(2) + " " + rs.getLong(3) + " " + rs.getBoolean(4) + " "
						+ rs.getString(5), domain.name());
	}

	@Test
	@DisplayName("Updated where the store has a row, inserted where it has none, with the code's number; the rows of another"
			+ " store, of every store and of another domain untouched; the every-store rows apart")
	void updateOrInsert() {
		JdbcDownChangeBatch batch = batch();
		Map<String, Long> first = new LinkedHashMap<>();
		first.put("ITEM:A", 11L);
		first.put("BARCODE:1", 12L);
		batch.write(DataDomain.CATALOGUE, 7, first);
		batch.write(DataDomain.CATALOGUE, 8, Collections.singletonMap("ITEM:A", 13L));
		batch.write(DataDomain.CUSTOMERS, 7, Collections.singletonMap("ITEM:A", 1L));
		batch.writeEveryStore(DataDomain.CATALOGUE, Collections.singletonMap("ITEM:A", 14L));
		Map<String, Long> second = new LinkedHashMap<>();
		second.put("ITEM:A", 21L);
		second.put("ITEM:B", 22L);
		batch.write(DataDomain.CATALOGUE, 7, second);
		batch.writeEveryStore(DataDomain.CATALOGUE, second);
		assertEquals(Arrays.asList("BARCODE:1 7 12 true System", "ITEM:A null 21 true System", "ITEM:A 7 21 true System",
				"ITEM:A 8 13 true System", "ITEM:B null 22 true System", "ITEM:B 7 22 true System"), stored(DataDomain.CATALOGUE));
		assertEquals(Arrays.asList("ITEM:A 7 1 true System"), stored(DataDomain.CUSTOMERS));
	}

	@Test
	@DisplayName("More codes than one statement takes: every one with its number")
	void severalStatements() {
		Map<String, Long> versions = new LinkedHashMap<>();
		for (long i = 0; i < JdbcDownChangeBatch.BATCH * 2 + 3; i++) {
			versions.put(String.format("ITEM:%05d", i), i + 1);
		}
		batch().write(DataDomain.SUPPLY, 7, versions);
		List<String> rows = stored(DataDomain.SUPPLY);
		assertEquals(versions.size(), rows.size());
		assertEquals("ITEM:01002 7 1003 true System", rows.get(1002));
	}

	@Test
	@DisplayName("Another number of rows than of codes: stopped, the caller's transaction is undone; the casts are in the statement")
	void wrongCount() {
		JdbcTemplate jdbc = mock(JdbcTemplate.class);
		assertThrows(IllegalStateException.class, () -> new JdbcDownChangeBatch(jdbc).write(DataDomain.CATALOGUE, 7,
				Collections.singletonMap("ITEM:A", 1L)));
		String sql = JdbcDownChangeBatch.statement(2, true);
		assertTrue(sql.contains("(CAST(? AS varchar(100)), CAST(? AS bigint)), (CAST") && sql.contains("CAST(? AS varchar(20))")
				&& sql.contains("h.store_id IS NULL"), sql);
	}

	@Test
	@DisplayName("Through the feed: the same numbers as the JPA path, in the order given, one sequence update")
	void sameNumbers() {
		InMemoryDownTables jpa = new InMemoryDownTables();
		CopiesDownFeed jpaFeed = jpa.feed(Collections.emptyList());
		jpa.sequences.put(DataDomain.CATALOGUE, 100L);
		jpaFeed.recordChangesForStore(DataDomain.CATALOGUE, Arrays.asList("ITEM:A", "ITEM:B", "ITEM:A", ""), 7);

		InMemoryDownTables jdbcTables = new InMemoryDownTables();
		CopiesDownFeed jdbcFeed = jdbcTables.feed(Collections.emptyList());
		jdbcTables.sequences.put(DataDomain.CATALOGUE, 100L);
		JdbcDownChangeBatch batch = mock(JdbcDownChangeBatch.class);
		jdbcFeed.setBatch(batch);
		jdbcFeed.recordChangesForStore(DataDomain.CATALOGUE, Arrays.asList("ITEM:A", "ITEM:B", "ITEM:A", ""), 7);

		Map<String, Long> expected = new LinkedHashMap<>();
		for (HoDownChange change : jpa.changes) {
			expected.put(change.getRecordCode(), change.getChangeVersion());
		}
		assertEquals(2, expected.size());
		assertEquals(Long.valueOf(101), expected.get("ITEM:A"));
		verify(batch).write(DataDomain.CATALOGUE, 7, expected);
		assertEquals(Long.valueOf(102), jdbcTables.sequences.get(DataDomain.CATALOGUE));
		assertEquals(0, jdbcTables.changes.size(), "the batch wrote the rows, not JPA");
	}

	@Test
	@DisplayName("3.1.1, every store through the feed: the same rows and numbers as one recordChange per code, one"
			+ " sequence update; with the batch, its every-store write")
	void everyStoreThroughTheFeed() {
		InMemoryDownTables one = new InMemoryDownTables();
		CopiesDownFeed perCode = one.feed(Collections.emptyList());
		one.sequences.put(DataDomain.CATALOGUE, 100L);
		perCode.recordChange(DataDomain.CATALOGUE, "ITEM:A", StoreTargets.all()); // a row already there
		for (String code : Arrays.asList("ITEM:A", "ITEM:B", "ITEM:C")) {
			perCode.recordChange(DataDomain.CATALOGUE, code, StoreTargets.all());
		}

		InMemoryDownTables bulk = new InMemoryDownTables();
		CopiesDownFeed bulkFeed = bulk.feed(Collections.emptyList());
		bulk.sequences.put(DataDomain.CATALOGUE, 100L);
		bulkFeed.recordChange(DataDomain.CATALOGUE, "ITEM:A", StoreTargets.all());
		bulkFeed.recordChanges(DataDomain.CATALOGUE, Arrays.asList("ITEM:A", "ITEM:B", "", "ITEM:C", "ITEM:B"),
				StoreTargets.all());

		assertEquals(rows(one), rows(bulk));
		assertEquals(Arrays.asList("ITEM:A every 102", "ITEM:B every 103", "ITEM:C every 104"), rows(bulk));
		assertEquals(Long.valueOf(104), bulk.sequences.get(DataDomain.CATALOGUE));

		InMemoryDownTables jdbcTables = new InMemoryDownTables();
		CopiesDownFeed jdbcFeed = jdbcTables.feed(Collections.emptyList());
		jdbcTables.sequences.put(DataDomain.CATALOGUE, 100L);
		JdbcDownChangeBatch batch = mock(JdbcDownChangeBatch.class);
		jdbcFeed.setBatch(batch);
		jdbcFeed.recordChanges(DataDomain.CATALOGUE, Arrays.asList("ITEM:A", "ITEM:B"), StoreTargets.all());
		Map<String, Long> expected = new LinkedHashMap<>();
		expected.put("ITEM:A", 101L);
		expected.put("ITEM:B", 102L);
		verify(batch).writeEveryStore(DataDomain.CATALOGUE, expected);
		assertEquals(0, jdbcTables.changes.size(), "the batch wrote the rows, not JPA");
	}

	/** "code store number" of every row, sorted ("every" for the every-store row). */
	private static List<String> rows(InMemoryDownTables tables) {
		List<String> rows = new java.util.ArrayList<>();
		for (HoDownChange change : tables.changes) {
			rows.add(change.getRecordCode() + " " + (change.getStoreId() == null ? "every" : change.getStoreId()) + " "
					+ change.getChangeVersion());
		}
		Collections.sort(rows);
		return rows;
	}
}
