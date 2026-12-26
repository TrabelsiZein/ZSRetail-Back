package com.digithink.zsretail.core.repository;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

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

	private final List<String> asked = new ArrayList<>();
	private final List<Object[]> values = new ArrayList<>();

	/** findArticles over these answers: the articles {a variant, its number}, the items without a number, both in order. */
	private List<PosItemSearchRepository.ArticleHit> articles(Object[][] articles, List<Long> others, List<Long> ordered, int limit) {
		return new PosItemSearchRepository(new JdbcTemplate() {
			@Override
			public <T> List<T> query(String query, RowMapper<T> mapper, Object... args) {
				asked.add(query);
				values.add(args);
				List<T> rows = new ArrayList<>();
				for (Object[] article : articles) {
					ResultSet row = mock(ResultSet.class);
					try {
						when(row.getLong(1)).thenReturn((Long) article[0]);
						when(row.getString(2)).thenReturn((String) article[1]);
						rows.add(mapper.mapRow(row, rows.size()));
					} catch (SQLException e) {
						throw new IllegalStateException(e);
					}
				}
				return rows;
			}

			@Override
			@SuppressWarnings("unchecked")
			public <T> List<T> queryForList(String query, Class<T> type, Object... args) {
				asked.add(query);
				values.add(args);
				return (List<T>) (query.contains("i.id IN (") ? ordered : others);
			}
		}, columns(true)).findArticles(Arrays.asList("robe", "b\u0153uf"), limit);
	}

	private static PosItemSearchRepository.ArticleHit hit(String navItemNo, Long itemId) {
		return new PosItemSearchRepository.ArticleHit(navItemNo, itemId);
	}

	@Test
	@DisplayName("3.13.0, the articles: the words on the name and the ERP item number, outside the grouping; the items without a number with the conditions of before")
	void articles() {
		assertTrue(articles(new Object[0][], Arrays.asList(), null, 31).isEmpty());

		assertEquals(Arrays.asList("item: name, nav_item_no", "item: name, item_code"), columnsAsked);
		Object[] words = { 31, "ROBE", "ROBE", "%robe%", "%robe%", "%b\u0153uf%", "%b\u0153uf%" };
		assertEquals(2, asked.size());
		for (int q = 0; q < 2; q++) {
			assertArrayEquals(words, values.get(q));
			assertEquals(words.length, asked.get(q).chars().filter(c -> c == '?').count() - 1,
					"one value per parameter (and the '?' of the cheap test)");
			assertTrue(asked.get(q).contains(PosItemSearchRepository.SELECT.substring(PosItemSearchRepository.SELECT.indexOf(" FROM item i"))),
					"the grid's conditions on both: " + asked.get(q));
		}
		String grouping = asked.get(0).substring(asked.get(0).indexOf("(SELECT TOP (2147483647)"), asked.get(0).indexOf(") g WHERE"));
		assertFalse(grouping.contains("LIKE"), "a word is tested once per article: " + grouping);
		assertTrue(asked.get(1).contains(" AND (i.nav_item_no IS NULL OR i.nav_item_no = '')"), asked.get(1));
	}

	@Test
	@DisplayName("The memory requested: the read of every article sorts nothing and is alone in its statement (beside it SQL Server 2019 asked for 66 MB for the sort of the others); no hint, which an older version refuses")
	void articlesAskForLittleMemory() {
		articles(new Object[][] { { 7L, "A1" } }, Arrays.asList(3L), Arrays.asList(3L, 7L), 31);

		assertEquals(3, asked.size());
		String articles = asked.get(0);
		assertFalse(articles.contains("UNION"), articles);
		assertFalse(articles.contains("(i.nav_item_no IS NULL"), "the items without a number are asked apart: " + articles);
		assertTrue(articles.contains(" GROUP BY name, nav_item_no ORDER BY name, nav_item_no) g WHERE"), "grouped in the index's order: " + articles);
		assertTrue(articles.endsWith(" ORDER BY g.name, g.nav_item_no"), "and answered in it, nothing to sort: " + articles);
		assertFalse(asked.get(1).contains("GROUP BY"), asked.get(1));
		assertTrue(asked.get(1).endsWith(" ORDER BY i.name, i.id"), asked.get(1));
		assertEquals("SELECT i.id FROM item i WHERE i.id IN (?, ?) ORDER BY i.name, NULLIF(i.nav_item_no, ''), i.id", asked.get(2),
				"only the rows found are sorted");
		asked.forEach(query -> assertFalse(query.contains("OPTION") || query.contains("MAX_GRANT"), query));
	}

	@Test
	@DisplayName("One list found alone: as it came, no third query; both: the database's order, cut at the limit")
	void articlesAndOtherItemsInOrder() {
		Object[][] two = { { 7L, "A1" }, { 5L, "B2" } };
		assertEquals(Arrays.asList(hit("A1", null), hit("B2", null)), articles(two, Arrays.asList(), null, 31));
		assertEquals(Arrays.asList(hit(null, 9L), hit(null, 2L)), articles(new Object[0][], Arrays.asList(9L, 2L), null, 31));
		assertEquals(4, asked.size());

		assertEquals(Arrays.asList(hit("A1", null), hit(null, 9L), hit("B2", null)),
				articles(two, Arrays.asList(9L, 2L), Arrays.asList(7L, 9L, 5L, 2L), 3));
		assertArrayEquals(new Object[] { 7L, 5L, 9L, 2L }, values.get(6));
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
