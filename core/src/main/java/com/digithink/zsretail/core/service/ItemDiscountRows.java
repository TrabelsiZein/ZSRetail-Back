package com.digithink.zsretail.core.service;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 3.12.0 (ZEN): the rows of item_discount that count from a day on, in plain SQL (SQL Server, and H2 in the tests), by lists of
 * {@value #CHUNK} values. The item's text columns are varchar: a value is cast to it (the driver sends nvarchar, which would scan
 * the index); item_discount is nvarchar.
 */
public final class ItemDiscountRows {

	private static final int CHUNK = 1000;

	private static final String ROWS = "select d.id, d.code, d.percentage, d.start_date, d.end_date, d.file_name,"
			+ " coalesce(d.updated_by, d.created_by), coalesce(d.updated_at, d.created_at)";

	/** What counts on a day (its three parameters): the row in force of each code, and the ones that start later. */
	private static final String LIVE = "(d.start_date > ? or ((d.end_date is null or d.end_date >= ?) and not exists (select 1 from"
			+ " item_discount o where o.code = d.code and o.start_date > d.start_date and o.start_date <= ?)))";

	private final JdbcTemplate jdbc;

	public ItemDiscountRows(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** A row of item_discount. */
	public static final class Row {
		public final long id;
		public final String code;
		public final BigDecimal percentage;
		public final LocalDate start;
		public final LocalDate end;
		// Who set it, for the item card
		String fileName;
		String by;
		LocalDateTime at;

		Row(long id, String code, BigDecimal percentage, LocalDate start, LocalDate end) {
			this.id = id;
			this.code = code;
			this.percentage = percentage;
			this.start = start;
			this.end = end;
		}
	}

	/** The rows of one code that count from D on: the one in force that day, and the ones planned after it. */
	public static final class Live {
		public final String code;
		public Row current;
		/** By start date. */
		public final List<Row> planned = new ArrayList<>();

		Live(String code) {
			this.code = code;
		}

		/** The end cut by the next row planned: the later start always wins. */
		public LocalDate until(LocalDate end) {
			LocalDate last = planned.isEmpty() ? null : planned.get(0).start.minusDays(1);
			return last == null || end != null && end.isBefore(last) ? end : last;
		}
	}

	/** By code. The rows: at most one per code starting on D or before (in force on D), in any order. */
	public static Map<String, Live> live(List<Row> rows, LocalDate day) {
		Map<String, Live> live = new HashMap<>();
		for (Row row : rows) {
			Live of = live.computeIfAbsent(key(row.code), k -> new Live(row.code));
			if (row.start.isAfter(day)) {
				of.planned.add(row);
			} else {
				of.current = row;
			}
		}
		live.values().forEach(l -> l.planned.sort((a, b) -> a.start.compareTo(b.start)));
		return live;
	}

	/** A code as SQL Server compares it: any case, no space around. */
	public static String key(String code) {
		return code == null ? null : code.trim().toLowerCase(Locale.ROOT);
	}

	/** 20, not 20.00000000 nor 2E+1. */
	public static BigDecimal plain(BigDecimal value) {
		BigDecimal stripped = value == null ? null : value.stripTrailingZeros();
		return stripped == null || stripped.scale() >= 0 ? stripped : stripped.setScale(0);
	}

	// ─── The reads ───────────────────────────────────────────────────

	/** The rows that count from the day on; codes null: of every code. */
	public List<Row> live(LocalDate day, Collection<String> codes) {
		List<Row> rows = new ArrayList<>();
		String sql = ROWS + " from item_discount d where " + LIVE;
		Object[] days = { Date.valueOf(day), Date.valueOf(day), Date.valueOf(day) };
		if (codes == null) {
			jdbc.query(sql, rs -> {
				rows.add(row(rs));
			}, days);
			return rows;
		}
		for (List<String> chunk : chunks(codes)) {
			List<Object> parameters = new ArrayList<>(List.of(days));
			parameters.addAll(chunk);
			jdbc.query(sql + " and d.code in (" + marks(chunk.size(), "?") + ")", rs -> {
				rows.add(row(rs));
			}, parameters.toArray());
		}
		return rows;
	}

	/** The rows of the variants of these ERP item numbers that count from the day on; numberOf gets each one's number. */
	List<Row> liveOfVariants(LocalDate day, Collection<String> numbers, boolean activeOnly, Map<String, String> numberOf) {
		List<Row> rows = new ArrayList<>();
		for (List<String> chunk : chunks(numbers)) {
			List<Object> parameters = new ArrayList<>(List.of(Date.valueOf(day), Date.valueOf(day), Date.valueOf(day)));
			parameters.addAll(chunk);
			jdbc.query(ROWS + ", i.nav_item_no from item i join item_discount d on d.code = i.item_code where " + LIVE
					+ (activeOnly ? " and (i.active is null or i.active = 1)" : "") + " and i.nav_item_no in ("
					+ marks(chunk.size(), "cast(? as varchar(255))") + ")", rs -> {
						Row row = row(rs);
						rows.add(row);
						numberOf.put(key(row.code), key(rs.getString(9)));
					}, parameters.toArray());
		}
		return rows;
	}

	/** The codes with a percentage in force on the day, or planned. */
	int codesNotEnded(LocalDate day) {
		return jdbc.queryForObject("select count(distinct code) from item_discount where end_date is null or end_date >= ?",
				Integer.class, Date.valueOf(day));
	}

	private static Row row(ResultSet rs) throws SQLException {
		Row row = new Row(rs.getLong(1), rs.getString(2), rs.getBigDecimal(3), day(rs, 4), day(rs, 5));
		row.fileName = rs.getString(6);
		row.by = rs.getString(7);
		row.at = rs.getTimestamp(8) == null ? null : rs.getTimestamp(8).toLocalDateTime();
		return row;
	}

	private static LocalDate day(ResultSet rs, int column) throws SQLException {
		Date day = rs.getDate(column);
		return day == null ? null : day.toLocalDate();
	}

	private static String marks(int n, String mark) {
		return String.join(", ", Collections.nCopies(n, mark));
	}

	private static <T> List<List<T>> chunks(Collection<T> values) {
		List<T> all = new ArrayList<>(values);
		List<List<T>> chunks = new ArrayList<>();
		for (int from = 0; from < all.size(); from += CHUNK) {
			chunks.add(all.subList(from, Math.min(all.size(), from + CHUNK)));
		}
		return chunks;
	}
}
