package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.persistence.Index;
import javax.persistence.Table;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import com.digithink.zsretail.headoffice.model.HoConventionColumnsTest;
import com.digithink.zsretail.headoffice.model.HoReturn;
import com.digithink.zsretail.headoffice.model.HoReturnLine;
import com.digithink.zsretail.headoffice.model.HoTicket;
import com.digithink.zsretail.headoffice.model.HoTicketLine;
import com.digithink.zsretail.headoffice.model.HoTicketPayment;

/**
 * 3.6.0, conventions step 5, part H1: the head office's history indexes. SQL Server's sys.indexes is not in H2: the
 * bean's statements are compared with db/3.6.0/update.sql, their guards read, its runs recorded, and the entities'
 * {@code @Index} read (the live checks: the script twice on pos_headoffice, and at ZEN's size in a scratch database).
 */
class HoHistoryIndexesTest {

	@Test
	@DisplayName("Each statement is in the script, whole, word for word (spaces and case aside)")
	void theScriptsStatements() throws Exception {
		String script = normalised(script());
		for (String statement : statements()) {
			assertTrue(script.contains(normalised(statement)), "in the script: " + statement);
		}
		assertEquals(5, statements().size());
		assertTrue(script.indexOf("ix_ho_ticket_convention_date") < script.indexOf("ix_ho_ticket_sales_date"),
				"after step 5 B2's blocks");
	}

	@Test
	@DisplayName("Guarded on the table, the key column and the definition: rebuilt when it differs, else nothing")
	void guardedOnTheDefinition() {
		String line = normalised(HoHistoryIndexes.TICKET_LINE_INDEX);
		assertTrue(line.startsWith("if object_id(n'ho_ticket_line', n'u') is not null and col_length(n'ho_ticket_line',"
				+ " n'ticket_id') is not null and not exists (select 1 from sys.indexes i where"
				+ " i.name = n'ix_ho_ticket_line_ticket'"), line);
		assertTrue(line.contains("i.has_filter = 0"), "guard: no filter");
		assertTrue(line.contains("index_col(n'ho_ticket_line', i.index_id, 1) = n'ticket_id' and"
				+ " index_col(n'ho_ticket_line', i.index_id, 2) is null"), "guard: the key column alone");
		assertTrue(line.endsWith(" begin if exists (select 1 from sys.indexes where name = n'ix_ho_ticket_line_ticket'"
				+ " and object_id = object_id(n'ho_ticket_line')) exec(n'drop index ix_ho_ticket_line_ticket on"
				+ " ho_ticket_line'); exec(n'create index ix_ho_ticket_line_ticket on ho_ticket_line (ticket_id)'); end"),
				"dropped when there, made again");
		assertTrue(normalised(HoHistoryIndexes.TICKET_PAYMENT_INDEX)
				.contains("create index ix_ho_ticket_payment_ticket on ho_ticket_payment (ticket_id)'"));
		assertTrue(normalised(HoHistoryIndexes.RETURN_LINE_INDEX)
				.contains("create index ix_ho_return_line_return on ho_return_line (return_id)'"));
		String ticket = normalised(HoHistoryIndexes.TICKET_DATE_INDEX);
		assertTrue(ticket.contains("index_col(n'ho_ticket', i.index_id, 1) = n'sales_date'"), ticket);
		assertTrue(ticket.contains("ic.is_included_column = 1 and c.name in (n'store_id', n'status', n'session_number',"
				+ " n'sales_number')) = 4)"), "guard: the four filter columns included");
		assertTrue(ticket.contains("create index ix_ho_ticket_sales_date on ho_ticket (sales_date)"
				+ " include (store_id, status, session_number, sales_number)'"), ticket);
		String ret = normalised(HoHistoryIndexes.RETURN_DATE_INDEX);
		assertTrue(ret.contains("index_col(n'ho_return', i.index_id, 1) = n'return_date'"), ret);
		assertTrue(ret.contains("c.name in (n'store_id', n'status', n'session_number', n'return_number')) = 4)"), ret);
		assertTrue(ret.contains("create index ix_ho_return_return_date on ho_return (return_date)"
				+ " include (store_id, status, session_number, return_number)'"), ret);
	}

	@Test
	@DisplayName("The entities declare the five (Hibernate makes them on a new database; the bean gives the final form)")
	void theEntitiesDeclareThem() {
		assertIndex(HoTicketLine.class, "ho_ticket_line", "ix_ho_ticket_line_ticket", "ticket_id");
		assertIndex(HoTicketPayment.class, "ho_ticket_payment", "ix_ho_ticket_payment_ticket", "ticket_id");
		assertIndex(HoReturnLine.class, "ho_return_line", "ix_ho_return_line_return", "return_id");
		assertIndex(HoTicket.class, "ho_ticket", "ix_ho_ticket_sales_date", "sales_date");
		assertIndex(HoReturn.class, "ho_return", "ix_ho_return_return_date", "return_date");
		// the copies' natural keys stay as they were
		assertEquals("uk_ho_ticket_store_number", HoTicket.class.getAnnotation(Table.class).uniqueConstraints()[0].name());
		assertEquals("uk_ho_return_store_number", HoReturn.class.getAnnotation(Table.class).uniqueConstraints()[0].name());
	}

	@Test
	@DisplayName("Hibernate makes the five on their columns (an @Index names a column by its logical name: the start fails else)")
	void hibernateMakesThem() throws Exception {
		List<String> ddl = HoConventionColumnsTest.hibernateDdl();
		for (String index : new String[] { "create index ix_ho_ticket_line_ticket on ho_ticket_line (ticket_id)",
				"create index ix_ho_ticket_payment_ticket on ho_ticket_payment (ticket_id)",
				"create index ix_ho_return_line_return on ho_return_line (return_id)",
				"create index ix_ho_ticket_sales_date on ho_ticket (sales_date)",
				"create index ix_ho_return_return_date on ho_return (return_date)" }) {
			assertTrue(ddl.contains(index + ";") || ddl.contains(index), index + " in " + ddl.stream()
					.filter(s -> s.startsWith("create index ix_ho_")).collect(java.util.stream.Collectors.toList()));
		}
		// the two date columns keep Hibernate's form of before (explicit names now, the same column)
		assertTrue(ddl.stream().anyMatch(s -> s.startsWith("create table ho_ticket ") && s.contains(" sales_date datetime2,")));
		assertTrue(ddl.stream().anyMatch(s -> s.startsWith("create table ho_return ") && s.contains(" return_date datetime2,")));
	}

	@Test
	@DisplayName("Each statement runs on its own: one refused is logged, the others still run, the start goes on")
	void oneFailingNeverStopsTheOthers() throws Exception {
		JdbcTemplate jdbc = mock(JdbcTemplate.class);
		List<String> run = new ArrayList<>();
		doAnswer(call -> {
			String sql = call.getArgument(0);
			run.add(sql);
			if (sql.contains("ix_ho_ticket_line_ticket")) {
				throw new org.springframework.jdbc.UncategorizedSQLException("create", sql, new java.sql.SQLException("refused"));
			}
			return null;
		}).when(jdbc).execute(anyString());
		new HoHistoryIndexes(jdbc).ensure();
		assertEquals(statements(), run, "the five, in their order");
	}

	private static void assertIndex(Class<?> entity, String table, String name, String column) {
		Table annotation = entity.getAnnotation(Table.class);
		assertEquals(table, annotation.name());
		List<String> found = new ArrayList<>();
		for (Index index : annotation.indexes()) {
			found.add(index.name() + "(" + index.columnList() + ")");
		}
		// 3.6.0 (ZEN): ho_ticket_payment also has ix_ho_ticket_payment_method (the accepted payment methods' choices)
		assertTrue(found.contains(name + "(" + column + ")"), entity.getSimpleName() + ": " + found);
		boolean inBean = false;
		for (String[] statement : HoHistoryIndexes.STATEMENTS) {
			inBean |= statement[0].equals(name) && statement[1].contains("CREATE INDEX " + name + " ON " + table
					+ " (" + column + ")");
		}
		assertTrue(inBean, "the bean makes " + name + " on " + table + " (" + column + ")");
	}

	private static List<String> statements() {
		List<String> sql = new ArrayList<>();
		for (String[] statement : HoHistoryIndexes.STATEMENTS) {
			sql.add(statement[1]);
		}
		return sql;
	}

	private static String normalised(String sql) {
		return sql.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
	}

	private static String script() throws Exception {
		try (InputStream in = HoHistoryIndexesTest.class.getResourceAsStream("/db/3.6.0/update.sql")) {
			assertTrue(in != null, "db/3.6.0/update.sql on the class path");
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}
}
