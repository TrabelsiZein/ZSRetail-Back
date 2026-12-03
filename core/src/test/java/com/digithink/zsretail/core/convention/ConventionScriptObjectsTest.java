package com.digithink.zsretail.core.convention;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import com.digithink.zsretail.core.convention.service.ConventionScriptObjects;

/**
 * 3.6.0, conventions step 6 (found in D2): ConventionScriptObjects makes, on a new installation, the objects of
 * db/3.6.0/update.sql that no entity declares, with the script's own statements, each guarded; one failing never stops
 * the others nor the start. (SQL Server's sys.indexes is not in H2: the statements are compared with the script, and
 * the bean's runs recorded; the live check made them on store D, a new installation.)
 */
class ConventionScriptObjectsTest {

	@Test
	@DisplayName("Each statement is the script's, word for word (spaces and case aside), with its guard")
	void theScriptsStatements() throws Exception {
		String script = normalised(script());
		for (String statement : statements()) {
			String sql = normalised(statement);
			assertTrue(sql.startsWith("if "), "guarded: " + sql);
			String ddl = sql.substring(Math.max(sql.indexOf(" exec("), Math.max(sql.indexOf(" create index"),
					sql.indexOf(" alter table"))) + 1);
			assertTrue(script.contains(ddl), "in the script: " + ddl);
		}
		assertTrue(normalised(statements().get(0)).contains("not exists (select 1 from sys.indexes where name = "
				+ "n'ix_sales_header_convention_card'"), "nothing done when the index is there");
		assertTrue(normalised(statements().get(2)).contains("object_id(n'fk_promotion_convention', n'f') is null"));
		// Step 6, U1: the head office's two, guarded by their table, the U1 column and their name
		assertTrue(normalised(statements().get(3)).startsWith("if object_id(n'ho_ticket', n'u') is not null"));
		assertTrue(normalised(statements().get(3)).contains("name = n'ix_ho_ticket_convention_card'"));
		assertTrue(normalised(statements().get(3)).contains("where convention_card_number is not null"), "filtered");
		assertTrue(normalised(statements().get(4)).startsWith("if object_id(n'ho_return', n'u') is not null"));
		assertTrue(normalised(statements().get(4)).contains("name = n'ix_ho_return_convention_card'"));
		// Step 6, R1: the two led by the date (the overruns read a month of every card), in step 5 B2's form: the two
		// figures included, filtered on the convention code, guarded on that definition (rebuilt when it differs)
		for (int i : new int[] { 5, 6 }) {
			String sql = normalised(statements().get(i));
			assertTrue(script.contains(sql), "the whole statement in the script: " + sql);
			assertTrue(sql.contains("i.filter_definition = n'([convention_code] is not null)'"), "guard: the filter");
			assertTrue(sql.contains("ic.is_included_column = 1 and c.name in (n'convention_public_amount',"
					+ " n'convention_paid_amount')) = 2)"), "guard: the two figures included");
			assertTrue(sql.contains(" begin if exists (select 1 from sys.indexes where name = "), "dropped when there");
			assertTrue(sql.contains(" convention_public_amount, convention_paid_amount) where convention_code is not null');"
					+ " end"), "made with the two figures, filtered on the code");
		}
		assertTrue(normalised(statements().get(5)).contains("name = n'ix_ho_ticket_convention_date'"));
		assertTrue(normalised(statements().get(5)).contains("on ho_ticket (completed_date) include"));
		assertTrue(normalised(statements().get(6)).contains("name = n'ix_ho_return_convention_date'"));
		assertTrue(normalised(statements().get(6)).contains("on ho_return (original_completed_date) include"));
		assertTrue(script.indexOf("alter table ho_return add convention_paid_amount") < script.lastIndexOf(
				normalised(statements().get(5))), "in the script, after the columns it includes");
		// Step 5, B1: the Relevé's, led by the convention, filtered on the tickets of a convention (C7 too)
		assertTrue(normalised(statements().get(7)).contains("name = n'ix_sales_header_convention'"));
		assertTrue(normalised(statements().get(7)).contains("on sales_header (convention_id, completed_date) include"));
		assertTrue(normalised(statements().get(7)).contains("where convention_id is not null"), "filtered");
		// Step 5, B5: the head office's history of one convention, the whole statement the script's, guarded on its
		// definition (keys, filter, the four included columns), made last (after the U1 column it filters on)
		String history = normalised(statements().get(8));
		assertTrue(script.contains(history), "the whole statement in the script: " + history);
		assertTrue(history.startsWith("if object_id(n'ho_ticket', n'u') is not null"));
		assertTrue(history.contains("i.filter_definition = n'([convention_code] is not null)'"), "guard: the filter");
		assertTrue(history.contains("index_col(n'ho_ticket', i.index_id, 1) = n'convention_code'")
				&& history.contains("index_col(n'ho_ticket', i.index_id, 2) = n'sales_date'")
				&& history.contains("index_col(n'ho_ticket', i.index_id, 3) is null"), "guard: the two keys alone");
		assertTrue(history.contains("c.name in (n'store_id', n'status', n'session_number', n'sales_number')) = 4)"),
				"guard: the four included");
		assertTrue(history.contains("on ho_ticket (convention_code, sales_date) include (store_id, status, session_number,"
				+ " sales_number) where convention_code is not null'); end"), "made led by the code, filtered");
		assertTrue(script.indexOf("alter table ho_ticket add convention_code") < script.lastIndexOf(history),
				"in the script, after the column");
		assertEquals(9, statements().size());
	}

	@Test
	@DisplayName("Each statement runs on its own: one refused is logged, the others still run, the start goes on")
	void oneFailingNeverStopsTheOthers() throws Exception {
		JdbcTemplate jdbc = mock(JdbcTemplate.class);
		List<String> run = new ArrayList<>();
		doAnswer(call -> {
			String sql = call.getArgument(0);
			run.add(sql);
			if (sql.contains("ix_sales_header_convention_card")) {
				throw new org.springframework.jdbc.UncategorizedSQLException("create", sql, new java.sql.SQLException("refused"));
			}
			return null;
		}).when(jdbc).execute(anyString());
		new ConventionScriptObjects(jdbc).ensure();
		assertEquals(statements(), run, "the nine, in their order");
	}

	@SuppressWarnings("unchecked")
	private static List<String> statements() throws Exception {
		Field field = ConventionScriptObjects.class.getDeclaredField("STATEMENTS");
		field.setAccessible(true);
		List<String> sql = new ArrayList<>();
		for (String[] statement : (List<String[]>) field.get(null)) {
			sql.add(statement[1]);
		}
		return sql;
	}

	private static String normalised(String sql) {
		return sql.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
	}

	private static String script() throws Exception {
		try (InputStream in = ConventionScriptObjectsTest.class.getResourceAsStream("/db/3.6.0/update.sql")) {
			assertTrue(in != null, "db/3.6.0/update.sql on the class path");
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}
}
