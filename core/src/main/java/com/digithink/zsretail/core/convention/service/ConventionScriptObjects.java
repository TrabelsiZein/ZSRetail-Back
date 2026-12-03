package com.digithink.zsretail.core.convention.service;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import lombok.extern.log4j.Log4j2;

/**
 * 3.6.0, conventions step 6 (found in D2; U1 adds two): the objects of db/3.6.0/update.sql that no entity declares, made here
 * at the start when missing, with the script's own statements. A new installation (an empty database) runs no script:
 * its tables come from Hibernate, which cannot declare a filtered index nor a foreign key on a plain id column, so
 * without this bean it never gets them (store D, 2026-12-01). As UserBadgeCodeIndex and StoreOrderDraftIndex do.
 * <ul>
 * <li>{@code ix_sales_header_convention_card}: the counts of a card (ConventionUsage, limits L1-L3), filtered on the
 * tickets with a card;</li>
 * <li>{@code ix_promotion_convention} and {@code fk_promotion_convention}: the promotions reserved to a convention;</li>
 * <li>step 6, U1, a head office only (guarded by the table): {@code ix_ho_ticket_convention_card} and
 * {@code ix_ho_return_convention_card}, a card's counts across the network (part N1), filtered on the copies with a
 * card.</li>
 * <li>step 6, R1, a head office only: {@code ix_ho_ticket_convention_date} and {@code ix_ho_return_convention_date},
 * a month of every card, in step 5 B2's form (the Relevé's two figures included, filtered on the convention code):
 * guarded on that definition, so a head office of R1's first form gets them rebuilt once, then nothing;</li>
 * <li>step 5, B1: {@code ix_sales_header_convention}, a convention's tickets of a period (the Relevé), filtered on the
 * tickets of a convention;</li>
 * <li>step 5, B5, a head office only: {@code ix_ho_ticket_convention_history}, the tickets history of one convention,
 * guarded on its definition.</li>
 * </ul>
 * Each statement is guarded (nothing happens on a database that has the object: every database upgraded by the script),
 * runs on its own, and a failure is one WARN line: the start goes on, the application works without the object (the
 * counts read the tickets without the index, a convention with promotions is refused at its delete by the service). A
 * store and a head office alike (the script runs on both). JDBC sessions have QUOTED_IDENTIFIER and ANSI_NULLS on, which a
 * filtered index needs.
 */
@Component
@Log4j2
public class ConventionScriptObjects {

	static final String SALES_HEADER_CARD_INDEX = "IF OBJECT_ID(N'sales_header', N'U') IS NOT NULL"
			+ " AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_sales_header_convention_card'"
			+ " AND object_id = OBJECT_ID(N'sales_header'))"
			+ " EXEC(N'CREATE INDEX ix_sales_header_convention_card ON sales_header (convention_card_id, completed_date)"
			+ " INCLUDE (status, convention_use) WHERE convention_card_id IS NOT NULL')";

	static final String PROMOTION_CONVENTION_INDEX = "IF COL_LENGTH(N'promotion', N'convention_id') IS NOT NULL"
			+ " AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_promotion_convention'"
			+ " AND object_id = OBJECT_ID(N'promotion'))"
			+ " create index ix_promotion_convention on promotion (convention_id)";

	static final String PROMOTION_CONVENTION_KEY = "IF COL_LENGTH(N'promotion', N'convention_id') IS NOT NULL"
			+ " AND OBJECT_ID(N'convention', N'U') IS NOT NULL AND OBJECT_ID(N'fk_promotion_convention', N'F') IS NULL"
			+ " alter table promotion add constraint fk_promotion_convention foreign key (convention_id)"
			+ " references convention";

	/** Step 6, U1: a card's counts across the network, on the head office's ticket copies (guarded by the table and the U1 column). */
	static final String HO_TICKET_CARD_INDEX = "IF OBJECT_ID(N'ho_ticket', N'U') IS NOT NULL"
			+ " AND COL_LENGTH(N'ho_ticket', N'convention_card_number') IS NOT NULL"
			+ " AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_ho_ticket_convention_card'"
			+ " AND object_id = OBJECT_ID(N'ho_ticket'))"
			+ " EXEC(N'CREATE INDEX ix_ho_ticket_convention_card ON ho_ticket (convention_card_number, convention_code,"
			+ " completed_date) INCLUDE (status, convention_use, convention_amount, store_id)"
			+ " WHERE convention_card_number IS NOT NULL')";

	/** Step 6, U1: the amounts the returns give back, on the head office's return copies. */
	static final String HO_RETURN_CARD_INDEX = "IF OBJECT_ID(N'ho_return', N'U') IS NOT NULL"
			+ " AND COL_LENGTH(N'ho_return', N'convention_card_number') IS NOT NULL"
			+ " AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_ho_return_convention_card'"
			+ " AND object_id = OBJECT_ID(N'ho_return'))"
			+ " EXEC(N'CREATE INDEX ix_ho_return_convention_card ON ho_return (convention_card_number, convention_code,"
			+ " original_completed_date) INCLUDE (status, convention_amount, store_id)"
			+ " WHERE convention_card_number IS NOT NULL')";

	/**
	 * Step 6, R1, in step 5 B2's form: a month of every card (the overruns) and of a convention (B3's Relevé), on the head
	 * office's ticket copies, by the completed date, the Relevé's two figures included, filtered on the convention code.
	 * Guarded on the definition: made when missing, rebuilt when its filter or one of the two figures differs (R1's first
	 * form, of before B2), nothing when it has this form.
	 */
	static final String HO_TICKET_DATE_INDEX = dateIndex("ho_ticket", "ix_ho_ticket_convention_date", "completed_date",
			"convention_card_number, convention_code, status, convention_use, convention_amount, store_id,"
					+ " convention_public_amount, convention_paid_amount");

	/** The same on the return copies, by the original sale's completed date. */
	static final String HO_RETURN_DATE_INDEX = dateIndex("ho_return", "ix_ho_return_convention_date",
			"original_completed_date", "convention_card_number, convention_code, status, convention_amount, store_id,"
					+ " convention_public_amount, convention_paid_amount");

	/** db/3.6.0/update.sql's B2 statement of one table (word for word, ConventionScriptObjectsTest). */
	private static String dateIndex(String table, String index, String key, String included) {
		String exists = "SELECT 1 FROM sys.indexes WHERE name = N'" + index + "' AND object_id = OBJECT_ID(N'" + table + "')";
		return "IF OBJECT_ID(N'" + table + "', N'U') IS NOT NULL"
				+ " AND COL_LENGTH(N'" + table + "', N'convention_paid_amount') IS NOT NULL"
				+ " AND NOT EXISTS (SELECT 1 FROM sys.indexes i WHERE i.name = N'" + index + "'"
				+ " AND i.object_id = OBJECT_ID(N'" + table + "') AND i.filter_definition = N'([convention_code] IS NOT NULL)'"
				+ " AND (SELECT COUNT(*) FROM sys.index_columns ic JOIN sys.columns c ON c.object_id = ic.object_id"
				+ " AND c.column_id = ic.column_id WHERE ic.object_id = i.object_id AND ic.index_id = i.index_id"
				+ " AND ic.is_included_column = 1 AND c.name IN (N'convention_public_amount', N'convention_paid_amount')) = 2)"
				+ " BEGIN IF EXISTS (" + exists + ") EXEC(N'DROP INDEX " + index + " ON " + table + "');"
				+ " EXEC(N'CREATE INDEX " + index + " ON " + table + " (" + key + ") INCLUDE (" + included + ")"
				+ " WHERE convention_code IS NOT NULL'); END";
	}

	/**
	 * Step 5, B1: a convention's tickets of a period (the store's Relevé, ConventionStatement), filtered on the tickets
	 * of a convention (with a card, and C7's member number later).
	 */
	static final String SALES_HEADER_CONVENTION_INDEX = "IF OBJECT_ID(N'sales_header', N'U') IS NOT NULL"
			+ " AND NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_sales_header_convention'"
			+ " AND object_id = OBJECT_ID(N'sales_header'))"
			+ " EXEC(N'CREATE INDEX ix_sales_header_convention ON sales_header (convention_id, completed_date)"
			+ " INCLUDE (convention_card_id, status, convention_use) WHERE convention_id IS NOT NULL')";

	/**
	 * Step 5, B5: the head office's tickets history of one convention (the copies' code), by the code then the sales
	 * date, the list's other filters included, filtered on the convention copies. Guarded on the definition, as H1's
	 * history indexes: made when missing, rebuilt when its keys, filter or included columns differ, nothing otherwise.
	 */
	static final String HO_TICKET_HISTORY_INDEX = "IF OBJECT_ID(N'ho_ticket', N'U') IS NOT NULL"
			+ " AND COL_LENGTH(N'ho_ticket', N'convention_code') IS NOT NULL"
			+ " AND NOT EXISTS (SELECT 1 FROM sys.indexes i WHERE i.name = N'ix_ho_ticket_convention_history'"
			+ " AND i.object_id = OBJECT_ID(N'ho_ticket') AND i.filter_definition = N'([convention_code] IS NOT NULL)'"
			+ " AND INDEX_COL(N'ho_ticket', i.index_id, 1) = N'convention_code'"
			+ " AND INDEX_COL(N'ho_ticket', i.index_id, 2) = N'sales_date'"
			+ " AND INDEX_COL(N'ho_ticket', i.index_id, 3) IS NULL"
			+ " AND (SELECT COUNT(*) FROM sys.index_columns ic JOIN sys.columns c ON c.object_id = ic.object_id"
			+ " AND c.column_id = ic.column_id WHERE ic.object_id = i.object_id AND ic.index_id = i.index_id"
			+ " AND ic.is_included_column = 1"
			+ " AND c.name IN (N'store_id', N'status', N'session_number', N'sales_number')) = 4)"
			+ " BEGIN IF EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_ho_ticket_convention_history'"
			+ " AND object_id = OBJECT_ID(N'ho_ticket'))"
			+ " EXEC(N'DROP INDEX ix_ho_ticket_convention_history ON ho_ticket');"
			+ " EXEC(N'CREATE INDEX ix_ho_ticket_convention_history ON ho_ticket (convention_code, sales_date)"
			+ " INCLUDE (store_id, status, session_number, sales_number) WHERE convention_code IS NOT NULL'); END";

	/** The statements, each with the name of what it makes (step 5's added last). */
	static final List<String[]> STATEMENTS = Collections.unmodifiableList(Arrays.asList(
			new String[] { "ix_sales_header_convention_card", SALES_HEADER_CARD_INDEX },
			new String[] { "ix_promotion_convention", PROMOTION_CONVENTION_INDEX },
			new String[] { "fk_promotion_convention", PROMOTION_CONVENTION_KEY },
			new String[] { "ix_ho_ticket_convention_card", HO_TICKET_CARD_INDEX },
			new String[] { "ix_ho_return_convention_card", HO_RETURN_CARD_INDEX },
			new String[] { "ix_ho_ticket_convention_date", HO_TICKET_DATE_INDEX },
			new String[] { "ix_ho_return_convention_date", HO_RETURN_DATE_INDEX },
			new String[] { "ix_sales_header_convention", SALES_HEADER_CONVENTION_INDEX },
			new String[] { "ix_ho_ticket_convention_history", HO_TICKET_HISTORY_INDEX }));

	private final JdbcTemplate jdbc;

	public ConventionScriptObjects(JdbcTemplate jdbc) {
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
