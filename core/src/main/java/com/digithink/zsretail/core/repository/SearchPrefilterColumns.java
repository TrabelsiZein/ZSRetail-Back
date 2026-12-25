package com.digithink.zsretail.core.repository;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.utils.ErrorTexts;
import com.digithink.zsretail.core.utils.SearchPrefilter;

import lombok.extern.log4j.Log4j2;

/**
 * 3.12.0: whether the cheap test of {@link SearchPrefilter} may be asked before a LIKE on some columns. Only where it was
 * checked on SQL Server that it never refuses a row the LIKE finds: <b>varchar</b> columns under {@link #CHECKED_COLLATIONS}.
 * Anywhere else the search asks the LIKE alone, as before 3.12.0: the same rows, slower on a large catalogue.
 * <p>
 * Why not everywhere. The test reads the text converted to a code page without accented letters. An nvarchar text is not
 * converted, so "Crème" is refused for "creme". Cast to varchar first, it is converted with replacements the LIKE does not
 * know: an accent stored as a character of its own ("cre" + U+0300 + "me") becomes "cre`me", refused for "creme", which the
 * LIKE finds (SQL Server 2019, 2026-12-25). And a collation may hold two letters equal to one (German_PhoneBook: "ae" and
 * "ä"), which the test cannot follow. So the columns are read once ({@link #COLUMNS}), and the test is asked only for the
 * cases checked one character at a time.
 * <p>
 * The answer of a table is kept for the life of the application (a column does not change its type under it); a read that
 * fails answers "not checked" and is asked again by the next search.
 */
@Component
@Log4j2
public class SearchPrefilterColumns {

	/**
	 * The collations of a varchar column the test was checked under (the 255 characters of their code page, 1252, against
	 * every typed character and pair of letters, and as a character between two letters): those of the ZS Retail databases.
	 */
	static final Set<String> CHECKED_COLLATIONS = Collections
			.unmodifiableSet(new HashSet<>(Arrays.asList("french_ci_as", "sql_latin1_general_cp1_ci_as")));

	/**
	 * The type and the collation of a table's columns: [COLUMN_NAME, DATA_TYPE, COLLATION_NAME]. The table is found by its
	 * name alone (OBJECT_ID), as the search's own statement finds it, whatever the schema of the connection's user.
	 */
	static final String COLUMNS = "SELECT c.name AS COLUMN_NAME, TYPE_NAME(c.system_type_id) AS DATA_TYPE,"
			+ " c.collation_name AS COLLATION_NAME FROM sys.columns c WHERE c.object_id = OBJECT_ID(?)";

	private final JdbcTemplate jdbc;

	/** "table: column, column" to its answer. */
	private final Map<String, Boolean> answers = new ConcurrentHashMap<>();

	public SearchPrefilterColumns(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** True when the cheap test may be asked on these columns of this table: all of them varchar, under a checked collation. */
	public boolean checked(String table, String... columns) {
		String key = table + ": " + String.join(", ", columns);
		Boolean known = answers.get(key);
		if (known != null) {
			return known;
		}
		String refusal;
		try {
			refusal = refusal(jdbc.queryForList(COLUMNS, table), columns);
		} catch (RuntimeException e) {
			log.warn("Search: the columns of {} could not be read, the LIKE alone is asked for this search ({})", table,
					ErrorTexts.cause(e));
			return false;
		}
		if (refusal != null) {
			log.info("Search on {}: the quick test before the LIKE is not asked ({}); the search finds the same rows, as before"
					+ " 3.12.0, slower on a large catalogue", key, refusal);
		}
		answers.put(key, refusal == null);
		return refusal == null;
	}

	/** Why the test may not be asked on these columns, from the rows of {@link #COLUMNS}; null when it may. */
	static String refusal(List<Map<String, Object>> rows, String... columns) {
		Map<String, Map<String, Object>> byName = new HashMap<>();
		for (Map<String, Object> row : rows) {
			byName.put(lower(row.get("COLUMN_NAME")), row);
		}
		for (String column : columns) {
			Map<String, Object> row = byName.get(lower(column));
			if (row == null) {
				return column + " was not found";
			}
			if (!"varchar".equals(lower(row.get("DATA_TYPE")))) {
				return column + " is " + row.get("DATA_TYPE") + ", not varchar";
			}
			if (!CHECKED_COLLATIONS.contains(lower(row.get("COLLATION_NAME")))) {
				return column + " is under " + row.get("COLLATION_NAME") + ", a collation the test was not checked under";
			}
		}
		return null;
	}

	private static String lower(Object value) {
		return value == null ? "" : value.toString().trim().toLowerCase(Locale.ROOT);
	}
}
