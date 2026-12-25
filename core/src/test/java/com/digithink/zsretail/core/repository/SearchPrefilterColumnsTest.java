package com.digithink.zsretail.core.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 3.12.0: where the search's cheap test may be asked (SearchPrefilterColumns). The columns' rows are those SQL Server
 * answers to its statement (run on the local databases, 2026-12-25: [name, varchar, French_CI_AS]...).
 */
class SearchPrefilterColumnsTest {

	private final List<String> read = new ArrayList<>();
	private List<Map<String, Object>> rows = new ArrayList<>();
	private RuntimeException failure;

	private final SearchPrefilterColumns columns = new SearchPrefilterColumns(new JdbcTemplate() {
		@Override
		public List<Map<String, Object>> queryForList(String sql, Object... args) {
			assertEquals(SearchPrefilterColumns.COLUMNS, sql);
			read.add((String) args[0]);
			if (failure != null) {
				throw failure;
			}
			return rows;
		}
	});

	private static Map<String, Object> column(String name, String type, String collation) {
		Map<String, Object> row = new LinkedHashMap<>();
		row.put("COLUMN_NAME", name);
		row.put("DATA_TYPE", type);
		row.put("COLLATION_NAME", collation);
		return row;
	}

	@Test
	@DisplayName("Varchar columns under French_CI_AS or SQL_Latin1_General_CP1_CI_AS: the test may be asked; read once")
	void checkedColumns() {
		rows = Arrays.asList(column("id", "bigint", null), column("name", "varchar", "French_CI_AS"),
				column("ITEM_CODE", "VARCHAR", "SQL_Latin1_General_CP1_CI_AS"), column("note", "nvarchar", "French_CI_AS"));
		assertTrue(columns.checked("item", "name", "item_code"));
		assertTrue(columns.checked("item", "name", "item_code"));
		assertEquals(Arrays.asList("item"), read, "kept for the life of the application");
		assertTrue(columns.checked("item", "name"), "another list of columns: its own answer");
		assertEquals(2, read.size());
	}

	@Test
	@DisplayName("An nvarchar column, another collation, a column not found: the test is not asked, and the reason is said")
	void refusedColumns() {
		rows = Arrays.asList(column("name", "nvarchar", "French_CI_AS"), column("item_code", "varchar", "French_CI_AS"),
				column("barcode", "varchar", "Arabic_CI_AS"), column("old_code", "char", "French_CI_AS"),
				column("german", "varchar", "German_PhoneBook_CI_AS"), column("exact", "varchar", "French_CS_AS"));
		assertEquals("name is nvarchar, not varchar", SearchPrefilterColumns.refusal(rows, "item_code", "name"));
		assertEquals("barcode is under Arabic_CI_AS, a collation the test was not checked under",
				SearchPrefilterColumns.refusal(rows, "barcode"));
		assertEquals("german is under German_PhoneBook_CI_AS, a collation the test was not checked under",
				SearchPrefilterColumns.refusal(rows, "german"));
		assertEquals("exact is under French_CS_AS, a collation the test was not checked under",
				SearchPrefilterColumns.refusal(rows, "exact"));
		assertEquals("old_code is char, not varchar", SearchPrefilterColumns.refusal(rows, "old_code"));
		assertEquals("nav_item_no was not found", SearchPrefilterColumns.refusal(rows, "item_code", "nav_item_no"));
		assertNull(SearchPrefilterColumns.refusal(rows, "item_code"));

		assertFalse(columns.checked("item", "name", "item_code"));
		assertFalse(columns.checked("item", "name", "item_code"));
		assertEquals(Arrays.asList("item"), read, "a refusal is an answer too: read once");
		assertTrue(columns.checked("item", "item_code"));
	}

	@Test
	@DisplayName("A table that is not found (no row): not checked")
	void unknownTable() {
		assertEquals("name was not found", SearchPrefilterColumns.refusal(new ArrayList<>(), "name"));
		assertFalse(columns.checked("item", "name"));
	}

	@Test
	@DisplayName("The columns cannot be read: the LIKE alone for this search, and the next search asks again")
	void failedRead() {
		rows = Arrays.asList(column("name", "varchar", "French_CI_AS"));
		failure = new DataAccessResourceFailureException("no connection");
		assertFalse(columns.checked("item", "name"));
		failure = null;
		assertTrue(columns.checked("item", "name"));
		assertEquals(Arrays.asList("item", "item"), read);
	}

	@Test
	@DisplayName("The statement reads the table as the search's statement finds it (its name alone), the name as a parameter")
	void statement() {
		assertEquals("SELECT c.name AS COLUMN_NAME, TYPE_NAME(c.system_type_id) AS DATA_TYPE, c.collation_name AS COLLATION_NAME"
				+ " FROM sys.columns c WHERE c.object_id = OBJECT_ID(?)", SearchPrefilterColumns.COLUMNS);
		assertEquals(2, SearchPrefilterColumns.CHECKED_COLLATIONS.size());
	}
}
