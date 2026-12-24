package com.digithink.zsretail.core.repository;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 3.1.0: the till's search query (PosItemSearchRepository). Native SQL Server (COLLATE), so its text is checked here; it
 * was run on the local copies of a Happyness store and store B (2026-10-13).
 */
class PosItemSearchRepositoryTest {

	@Test
	@DisplayName("One condition per word on name or code, a row limit, by name; each word: the cheap test, then its LIKE patterns")
	void queryAndParameters() {
		String[] sql = new String[1];
		Object[][] args = new Object[1][];
		JdbcTemplate jdbc = new JdbcTemplate() {
			@Override
			@SuppressWarnings("unchecked")
			public <T> List<T> queryForList(String query, Class<T> type, Object... values) {
				sql[0] = query;
				args[0] = values;
				return (List<T>) Arrays.asList(4L, 2L);
			}
		};

		List<Long> ids = new PosItemSearchRepository(jdbc).findIds(Arrays.asList("vanil", "1l"), 31);

		assertEquals(Arrays.asList(4L, 2L), ids);
		assertTrue(sql[0].startsWith("SELECT TOP (?) i.id FROM item i"), sql[0]);
		assertTrue(sql[0].endsWith(" ORDER BY i.name, i.id"), sql[0]);
		assertEquals(4, sql[0].split("COLLATE Latin1_General_CI_AI LIKE \\? ESCAPE", -1).length - 1,
				"name and code for each of the 2 words");
		assertEquals(2, sql[0].split("CASE WHEN CHARINDEX\\(CAST\\(\\? AS VARCHAR\\(255\\)\\)", -1).length - 1,
				"the cheap test of each word");
		assertArrayEquals(new Object[] { 31, "VANIL", "VANIL", "%vanil%", "%vanil%", "1L", "1L", "%1l%", "%1l%" }, args[0]);
	}

	@Test
	@DisplayName("A word the cheap test cannot follow (\u0153): the collation alone, as before; accents typed: tested without them")
	void wordsWithoutTest() {
		List<Object> args = new ArrayList<>();
		String sql = PosItemSearchRepository.sql(Arrays.asList("b\u0153uf_1", "\u00E9t\u00E9"), args);
		assertEquals(Arrays.asList("%b\u0153uf\\_1%", "%b\u0153uf\\_1%", "ETE", "ETE", "%\u00E9t\u00E9%", "%\u00E9t\u00E9%"), args);
		assertTrue(sql.contains(" AND " + PosItemSearchRepository.WORD + " AND " + PosItemSearchRepository.FILTERED_WORD), sql);
	}

	@Test
	@DisplayName("The items of the grid: the conditions of ItemService.listedInPos and of findPosGridLevels (active sub-family or none)")
	void gridConditions() {
		String sql = PosItemSearchRepository.sql(Arrays.asList("robe"), new ArrayList<>());
		assertTrue(sql.contains("(i.active IS NULL OR i.active = 1)"), sql);
		assertTrue(sql.contains("(i.show_in_pos IS NULL OR i.show_in_pos = 1)"), sql);
		assertTrue(sql.contains("i.unit_price > 0"), sql);
		assertTrue(sql.contains("(sf.id IS NULL OR sf.active IS NULL OR sf.active = 1)"), sql);
		assertTrue(ItemRepository.POS_SUB_FAMILIES_WITH_ITEMS.contains("(sf.active is null or sf.active = true)"));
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
