package com.digithink.zsretail.core.repository;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 3.1.0: the till's search query (PosItemSearchRepository). Native SQL Server (COLLATE), so its text is checked here; it
 * was run on the local copies of a Happyness store and store B (2026-10-13). The cheap test of 3.12.0 is not known to H2:
 * no test runs it, so what is sent with and without it is read here, word for word.
 */
class PosItemSearchRepositoryTest {

	private final String[] sql = new String[1];
	private final Object[][] args = new Object[1][];
	private final List<String> columnsAsked = new ArrayList<>();

	private final JdbcTemplate jdbc = new JdbcTemplate() {
		@Override
		@SuppressWarnings("unchecked")
		public <T> List<T> queryForList(String query, Class<T> type, Object... values) {
			sql[0] = query;
			args[0] = values;
			return (List<T>) Arrays.asList(4L, 2L);
		}
	};

	/** The columns' answer, without a database: what was asked is kept. */
	private SearchPrefilterColumns columns(boolean checked) {
		return new SearchPrefilterColumns(null) {
			@Override
			public boolean checked(String table, String... columns) {
				columnsAsked.add(table + ": " + String.join(", ", columns));
				return checked;
			}
		};
	}

	@Test
	@DisplayName("One condition per word on name or code, a row limit, by name; each word: the cheap test, then its LIKE patterns")
	void queryAndParameters() {
		List<Long> ids = new PosItemSearchRepository(jdbc, columns(true)).findIds(Arrays.asList("vanil", "1l"), 31);

		assertEquals(Arrays.asList(4L, 2L), ids);
		assertEquals(Arrays.asList("item: name, item_code"), columnsAsked, "the two columns the search reads");
		assertTrue(sql[0].startsWith("SELECT TOP (?) i.id FROM item i"), sql[0]);
		assertTrue(sql[0].endsWith(" ORDER BY i.name, i.id"), sql[0]);
		assertEquals(4, sql[0].split("COLLATE Latin1_General_CI_AI LIKE \\? ESCAPE", -1).length - 1,
				"name and code for each of the 2 words");
		assertEquals(2, sql[0].split("CASE WHEN CHARINDEX\\(CAST\\(\\? AS VARCHAR\\(255\\)\\)", -1).length - 1,
				"the cheap test of each word");
		assertArrayEquals(new Object[] { 31, "VANIL", "VANIL", "%vanil%", "%vanil%", "1L", "1L", "%1l%", "%1l%" }, args[0]);
	}

	@Test
	@DisplayName("The name or the code is not a varchar of a checked collation (nvarchar): no cheap test, the LIKE alone decides")
	void noCheapTestOnOtherColumns() {
		List<Long> ids = new PosItemSearchRepository(jdbc, columns(false)).findIds(Arrays.asList("creme", "1l"), 31);

		assertEquals(Arrays.asList(4L, 2L), ids);
		assertEquals(PosItemSearchRepository.SELECT + " AND " + PosItemSearchRepository.WORD + " AND "
				+ PosItemSearchRepository.WORD + " ORDER BY i.name, i.id", sql[0]);
		assertFalse(sql[0].contains("CHARINDEX"), sql[0]);
		assertFalse(sql[0].contains("Cyrillic"), sql[0]);
		assertArrayEquals(new Object[] { 31, "%creme%", "%creme%", "%1l%", "%1l%" }, args[0]);

		new PosItemSearchRepository(jdbc, null).findIds(Arrays.asList("creme"), 31);
		assertFalse(sql[0].contains("CHARINDEX"), "built by hand, nothing known of the columns: the LIKE alone");
	}

	@Test
	@DisplayName("The cheap test reads the name and the code as they are stored, in the test's own collation, and holds the LIKE")
	void cheapTestText() {
		assertEquals("CASE WHEN CHARINDEX(CAST(? AS VARCHAR(255)) COLLATE Cyrillic_General_BIN2, UPPER(REPLACE((i.name + CHAR(1)"
				+ " + i.item_code) COLLATE Cyrillic_General_BIN2, '?', CAST(? AS VARCHAR(255)) COLLATE Cyrillic_General_BIN2))) > 0"
				+ " THEN CASE WHEN " + PosItemSearchRepository.WORD + " THEN 1 ELSE 0 END ELSE 0 END = 1",
				PosItemSearchRepository.FILTERED_WORD);
		assertEquals("(i.name COLLATE Latin1_General_CI_AI LIKE ? ESCAPE '\\' OR i.item_code COLLATE Latin1_General_CI_AI"
				+ " LIKE ? ESCAPE '\\')", PosItemSearchRepository.WORD);
	}

	@Test
	@DisplayName("A word the cheap test cannot follow (\u0153): the collation alone, as before; accents typed: tested without them")
	void wordsWithoutTest() {
		List<Object> args = new ArrayList<>();
		String sql = PosItemSearchRepository.sql(Arrays.asList("b\u0153uf_1", "\u00E9t\u00E9"), args, true);
		assertEquals(Arrays.asList("%b\u0153uf\\_1%", "%b\u0153uf\\_1%", "ETE", "ETE", "%\u00E9t\u00E9%", "%\u00E9t\u00E9%"), args);
		assertTrue(sql.contains(" AND " + PosItemSearchRepository.WORD + " AND " + PosItemSearchRepository.FILTERED_WORD), sql);
	}

	@Test
	@DisplayName("The items of the grid: the conditions of ItemService.listedInPos and of findPosGridLevels (active sub-family or none)")
	void gridConditions() {
		String sql = PosItemSearchRepository.sql(Arrays.asList("robe"), new ArrayList<>(), true);
		assertEquals(sql.replace(PosItemSearchRepository.FILTERED_WORD, PosItemSearchRepository.WORD),
				PosItemSearchRepository.sql(Arrays.asList("robe"), new ArrayList<>(), false), "the same without the cheap test");
		assertTrue(sql.contains("(i.active IS NULL OR i.active = 1)"), sql);
		assertTrue(sql.contains("(i.show_in_pos IS NULL OR i.show_in_pos = 1)"), sql);
		assertTrue(sql.contains("i.unit_price > 0"), sql);
		assertTrue(sql.contains("(sf.id IS NULL OR sf.active IS NULL OR sf.active = 1)"), sql);
		assertTrue(ItemRepository.POS_SUB_FAMILIES_WITH_ITEMS.contains("(sf.active is null or sf.active = true)"));
	}

	@Test
	@DisplayName("3.13.0, the articles: the words on the name and the ERP item number, outside the grouping; the items without a number with the conditions of before")
	void articles() {
		List<PosItemSearchRepository.ArticleHit> found = new PosItemSearchRepository(new JdbcTemplate() {
			@Override
			public <T> List<T> query(String query, org.springframework.jdbc.core.RowMapper<T> mapper, Object... values) {
				sql[0] = query;
				args[0] = values;
				return new ArrayList<>();
			}
		}, columns(true)).findArticles(Arrays.asList("robe", "b\u0153uf"), 31);

		assertTrue(found.isEmpty());
		assertEquals(Arrays.asList("item: name, nav_item_no", "item: name, item_code"), columnsAsked);
		assertArrayEquals(new Object[] { 31, 31, "ROBE", "ROBE", "%robe%", "%robe%", "%b\u0153uf%", "%b\u0153uf%", 31, "ROBE", "ROBE",
				"%robe%", "%robe%", "%b\u0153uf%", "%b\u0153uf%" }, args[0]);
		assertEquals(args[0].length, sql[0].chars().filter(c -> c == '?').count() - 2, "one value per parameter (and the '?' of each cheap test)");
		String grouping = sql[0].substring(sql[0].indexOf("(SELECT TOP (2147483647)"), sql[0].indexOf(") g WHERE"));
		assertFalse(grouping.contains("LIKE"), "a word is tested once per article: " + grouping);
		String grid = PosItemSearchRepository.SELECT.substring(PosItemSearchRepository.SELECT.indexOf(" FROM item i"));
		assertEquals(3, sql[0].split(java.util.regex.Pattern.quote(grid), -1).length, "the grid's conditions on both parts");
		assertTrue(sql[0].endsWith(" ORDER BY x.name, x.nav_item_no, x.id"), sql[0]);
	}

	@Test
	@DisplayName("A typed % _ [ or \\ is searched as itself, never as a wildcard")
	void wildcardsEscaped() {
		assertEquals("10\\%", PosItemSearchRepository.escapeLike("10%"));
		assertEquals("a\\_b", PosItemSearchRepository.escapeLike("a_b"));
		assertEquals("\\[x]", PosItemSearchRepository.escapeLike("[x]"));
		assertEquals("c\\\\d", PosItemSearchRepository.escapeLike("c\\d"));
		assertEquals("vanille", PosItemSearchRepository.escapeLike("vanille"));
	}
}
