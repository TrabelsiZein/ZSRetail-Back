package com.digithink.zsretail.headoffice.service;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import lombok.extern.log4j.Log4j2;

/**
 * 3.6.0, conventions step 5, part H1 (docs/roadmap/conventions.md, "Step 5"): the head office's history indexes, made
 * here at the start in their final form, with db/3.6.0/update.sql's own statements.
 * <ul>
 * <li>{@code ix_ho_ticket_line_ticket}, {@code ix_ho_ticket_payment_ticket}, {@code ix_ho_return_line_return}: a
 * document's lines and payments by their parent (the details, the history's line and payment counts, and every copy
 * received again, which loads the old ones to replace them: without them each read the whole table).</li>
 * <li>{@code ix_ho_ticket_sales_date}, {@code ix_ho_return_return_date}: the tickets and returns history (date range,
 * sorted by date then id, paged) and its count, the dashboard's day. Led by the date: the history's store filter is
 * {@code (:storeId = 0 or store_id = :storeId)}, which no store-led index can seek; the filter columns (store, status,
 * session, number) are included, so the count reads the index alone.</li>
 * </ul>
 * The entities declare the five as {@code @Index} (Hibernate makes them on a new database, the two date ones without
 * their included columns: no annotation can say INCLUDE); each statement is guarded on its definition (the key column
 * alone, no filter, the included columns), so it does nothing on a database the script upgraded, and makes the final
 * form where Hibernate made the bare one (an empty table then). Each runs on its own; a failure is one WARN line, the
 * application works without the index. A head office only: the store's database has no ho_ table since 2.3.
 */
@Component
@Log4j2
public class HoHistoryIndexes {

	static final String TICKET_LINE_INDEX = statement("ho_ticket_line", "ix_ho_ticket_line_ticket", "ticket_id");
	static final String TICKET_PAYMENT_INDEX = statement("ho_ticket_payment", "ix_ho_ticket_payment_ticket", "ticket_id");
	static final String RETURN_LINE_INDEX = statement("ho_return_line", "ix_ho_return_line_return", "return_id");
	static final String TICKET_DATE_INDEX = statement("ho_ticket", "ix_ho_ticket_sales_date", "sales_date",
			"store_id", "status", "session_number", "sales_number");
	static final String RETURN_DATE_INDEX = statement("ho_return", "ix_ho_return_return_date", "return_date",
			"store_id", "status", "session_number", "return_number");

	/** The statements, each with the name of what it makes. */
	static final List<String[]> STATEMENTS = Collections.unmodifiableList(Arrays.asList(
			new String[] { "ix_ho_ticket_line_ticket", TICKET_LINE_INDEX },
			new String[] { "ix_ho_ticket_payment_ticket", TICKET_PAYMENT_INDEX },
			new String[] { "ix_ho_return_line_return", RETURN_LINE_INDEX },
			new String[] { "ix_ho_ticket_sales_date", TICKET_DATE_INDEX },
			new String[] { "ix_ho_return_return_date", RETURN_DATE_INDEX }));

	/**
	 * db/3.6.0/update.sql's H1 statement of one index (word for word, HoHistoryIndexesTest): when the table and the key
	 * column exist and the index is not in this form (missing, another key, filtered, an included column missing), it is
	 * dropped if there and made again.
	 */
	static String statement(String table, String index, String key, String... included) {
		StringBuilder guard = new StringBuilder("IF OBJECT_ID(N'" + table + "', N'U') IS NOT NULL")
				.append(" AND COL_LENGTH(N'").append(table).append("', N'").append(key).append("') IS NOT NULL")
				.append(" AND NOT EXISTS (SELECT 1 FROM sys.indexes i WHERE i.name = N'").append(index).append("'")
				.append(" AND i.object_id = OBJECT_ID(N'").append(table).append("') AND i.has_filter = 0")
				.append(" AND INDEX_COL(N'").append(table).append("', i.index_id, 1) = N'").append(key).append("'")
				.append(" AND INDEX_COL(N'").append(table).append("', i.index_id, 2) IS NULL");
		String create = "CREATE INDEX " + index + " ON " + table + " (" + key + ")";
		if (included.length > 0) {
			StringBuilder names = new StringBuilder();
			for (String column : included) {
				names.append(names.length() == 0 ? "" : ", ").append("N'").append(column).append("'");
			}
			guard.append(" AND (SELECT COUNT(*) FROM sys.index_columns ic JOIN sys.columns c ON c.object_id = ic.object_id")
					.append(" AND c.column_id = ic.column_id WHERE ic.object_id = i.object_id AND ic.index_id = i.index_id")
					.append(" AND ic.is_included_column = 1 AND c.name IN (").append(names).append(")) = ")
					.append(included.length);
			create += " INCLUDE (" + String.join(", ", included) + ")";
		}
		return guard.append(")")
				.append(" BEGIN IF EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'").append(index)
				.append("' AND object_id = OBJECT_ID(N'").append(table).append("'))")
				.append(" EXEC(N'DROP INDEX ").append(index).append(" ON ").append(table).append("');")
				.append(" EXEC(N'").append(create).append("'); END").toString();
	}

	private final JdbcTemplate jdbc;

	public HoHistoryIndexes(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	@EventListener(ApplicationReadyEvent.class)
	public void ensure() {
		for (String[] statement : STATEMENTS) {
			try {
				jdbc.execute(statement[1]);
			} catch (RuntimeException e) {
				log.warn("{} could not be made ({}): run db/3.6.0/update.sql; the application works without it",
						statement[0], e.getMessage());
			}
		}
	}
}
