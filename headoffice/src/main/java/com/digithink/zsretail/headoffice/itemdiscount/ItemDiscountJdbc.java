package com.digithink.zsretail.headoffice.itemdiscount;

import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountFile.key;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountPlan.Article;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountPlan.Catalogue;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountPlan.Change;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountPlan.Row;
import com.digithink.zsretail.headoffice.itemdiscount.model.HoItemDiscountChange;

/**
 * 3.12.0 (ZEN): every read and write of the changes of the discounts per item, in plain SQL (SQL Server, and H2 in the tests),
 * by lists of {@value #CHUNK} values and JDBC batches. The item's text columns are varchar: a value is cast to it (the driver
 * sends nvarchar, which would scan the index); item_discount and the history are nvarchar.
 */
final class ItemDiscountJdbc {

	static final int CHUNK = 1000;

	private static final String ITEM = "select i.id, i.item_code, i.nav_item_no, i.name, i.variant_description, i.unit_price,"
			+ " i.defaultvat, i.active, i.type";

	private static final String ROWS = "select d.id, d.code, d.percentage, d.start_date, d.end_date, d.file_name,"
			+ " coalesce(d.updated_by, d.created_by), coalesce(d.updated_at, d.created_at)";

	/** What counts on a day (its three parameters): the row in force of each code, and the ones that start later. */
	static final String LIVE = "(d.start_date > ? or ((d.end_date is null or d.end_date >= ?) and not exists (select 1 from"
			+ " item_discount o where o.code = d.code and o.start_date > d.start_date and o.start_date <= ?)))";

	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

	private final JdbcTemplate jdbc;

	ItemDiscountJdbc(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	// ─── The discounts ───────────────────────────────────────────────

	/** The rows that count from the day on; codes null: of every code. */
	List<Row> live(LocalDate day, Collection<String> codes) {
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

	private static LocalDate day(ResultSet rs, int column) throws SQLException {
		Date day = rs.getDate(column);
		return day == null ? null : day.toLocalDate();
	}

	// ─── The items ───────────────────────────────────────────────────

	/** The items of these values, each an ERP item number, else an item code, else a barcode. */
	Catalogue catalogue(Collection<String> values) {
		Catalogue catalogue = new Catalogue();
		Map<Long, Article> all = new HashMap<>();
		Map<String, String> left = new LinkedHashMap<>();
		values.forEach(v -> left.putIfAbsent(key(v), v));
		numbers(new ArrayList<>(left.values()), catalogue, all);
		left.keySet().removeIf(k -> catalogue.byNumber.getOrDefault(k, Collections.emptyList()).stream()
				.anyMatch(a -> a.targetable));

		items(ITEM + " from item i where i.item_code in (", left.keySet().stream().filter(k -> !catalogue.byCode.containsKey(k))
				.map(left::get).collect(Collectors.toList()), all, (a, rs) -> catalogue.byCode.put(key(a.code), a));
		left.keySet().removeIf(catalogue.byCode::containsKey);
		items(ITEM + ", b.barcode from item_barcode b join item i on i.id = b.item_id where (b.active is null or b.active = 1)"
				+ " and b.barcode in (", left.values(), all, (a, rs) -> catalogue.byBarcode.putIfAbsent(key(rs.getString(10)), a));

		// An item whose code is its own ERP item number is that number, with its variants
		Set<String> own = new LinkedHashSet<>();
		all.values().stream().filter(a -> a.number != null && key(a.number).equals(key(a.code))
				&& !catalogue.byNumber.containsKey(key(a.number))).forEach(a -> own.add(a.number));
		numbers(own, catalogue, all);
		catalogue.byNumber.values().forEach(variants -> variants.sort(Comparator.comparingLong(a -> a.id)));
		clearance(all);
		return catalogue;
	}

	private void numbers(Collection<String> numbers, Catalogue catalogue, Map<Long, Article> all) {
		items(ITEM + " from item i where i.nav_item_no in (", numbers, all, (a, rs) -> {
			catalogue.byNumber.computeIfAbsent(key(a.number), k -> new ArrayList<>()).add(a);
			catalogue.byCode.putIfAbsent(key(a.code), a);
		});
	}

	private interface Found {
		void accept(Article article, ResultSet rs) throws SQLException;
	}

	private void items(String sql, Collection<String> values, Map<Long, Article> all, Found found) {
		for (List<String> chunk : chunks(values)) {
			jdbc.query(sql + marks(chunk.size(), "cast(? as varchar(255))") + ")", rs -> {
				Article article = all.get(rs.getLong(1));
				if (article == null) {
					article = article(rs);
					all.put(article.id, article);
				}
				found.accept(article, rs);
			}, chunk.toArray());
		}
	}

	private static Article article(ResultSet rs) throws SQLException {
		Article article = new Article();
		article.id = rs.getLong(1);
		article.code = rs.getString(2);
		article.number = rs.getString(3) == null || rs.getString(3).trim().isEmpty() ? null : rs.getString(3);
		article.name = rs.getString(4);
		article.variant = rs.getString(5);
		double price = rs.getDouble(6);
		int vat = rs.getInt(7); // null: 0
		article.price = Article.price(price, vat);
		boolean inactive = !rs.getBoolean(8) && !rs.wasNull();
		article.targetable = !inactive && !"PACKAGE".equals(rs.getString(9));
		return article;
	}

	/** The items sold at a clearance price at a point de stock (StockPointPrice's rule); of a few items, read by item. */
	private void clearance(Map<Long, Article> items) {
		String sql = "select distinct r.item_id from ho_stock_point_item r where r.clearance = 1 and r.clearance_price > 0 and"
				+ " (r.active is null or r.active = 1)";
		if (items.isEmpty()) {
			return;
		}
		boolean few = items.size() <= CHUNK;
		jdbc.query(few ? sql + " and r.item_id in (" + marks(items.size(), "?") + ")" : sql, rs -> {
			Article article = items.get(rs.getLong(1));
			if (article != null) {
				article.inClearance = true;
			}
		}, few ? items.keySet().toArray() : new Object[0]);
	}

	// ─── The writes ──────────────────────────────────────────────────

	/**
	 * The rows of the codes changed, from the start date on: the old one ends the day before, the new one starts. The rows
	 * touched are kept first, as they were, for a cancellation of the change.
	 */
	void write(long changeId, List<Change> changes, LocalDate start, String fileName, String login, LocalDateTime now) {
		List<Long> deleted = new ArrayList<>();
		List<Change> ended = new ArrayList<>();
		List<Change> overwritten = new ArrayList<>();
		List<Change> inserted = new ArrayList<>();
		for (Change change : changes) {
			change.plannedDeleted.forEach(r -> deleted.add(r.id));
			boolean startsThatDay = change.before != null && change.before.start.equals(start);
			if (startsThatDay) {
				if (change.percentage == null) {
					deleted.add(change.before.id);
				} else {
					overwritten.add(change);
				}
				continue;
			}
			if (change.before != null && !same(change, start)) {
				ended.add(change);
			}
			if (change.percentage != null && !same(change, start)) {
				inserted.add(change);
			}
		}
		List<Long> touched = new ArrayList<>(deleted);
		ended.forEach(c -> touched.add(c.before.id));
		overwritten.forEach(c -> touched.add(c.before.id));
		for (List<Long> chunk : chunks(touched)) {
			List<Object> parameters = new ArrayList<>(List.of(changeId));
			parameters.addAll(chunk);
			jdbc.update("insert into ho_item_discount_change_row (change_id, " + COLUMNS + ") select cast(? as bigint), " + COLUMNS
					+ " from item_discount where id in (" + marks(chunk.size(), "?") + ")", parameters.toArray());
		}
		Timestamp at = Timestamp.valueOf(now);
		jdbc.batchUpdate("delete from item_discount where id = ?", deleted, CHUNK, (ps, id) -> ps.setLong(1, id));
		jdbc.batchUpdate("update item_discount set end_date = ? where id = ?", ended, CHUNK, (ps, c) -> {
			ps.setDate(1, Date.valueOf(start.minusDays(1)));
			ps.setLong(2, c.before.id);
		});
		jdbc.batchUpdate("update item_discount set percentage = ?, end_date = ?, file_name = ?, updated_at = ?, updated_by = ?"
				+ " where id = ?", overwritten, CHUNK, (ps, c) -> {
					ps.setBigDecimal(1, c.percentage);
					day(ps, 2, c.end);
					ps.setString(3, fileName);
					ps.setTimestamp(4, at);
					ps.setString(5, login);
					ps.setLong(6, c.before.id);
				});
		jdbc.batchUpdate("insert into item_discount (active, created_at, created_by, updated_at, updated_by, code, percentage,"
				+ " start_date, end_date, origin, file_name) values (?, ?, ?, ?, ?, ?, ?, ?, ?, 'LOCAL', ?)", inserted, CHUNK,
				(ps, c) -> {
					ps.setBoolean(1, true);
					ps.setTimestamp(2, at);
					ps.setString(3, login);
					ps.setTimestamp(4, at);
					ps.setString(5, login);
					ps.setString(6, c.code);
					ps.setBigDecimal(7, c.percentage);
					ps.setDate(8, Date.valueOf(start));
					day(ps, 9, c.end);
					ps.setString(10, fileName);
				});
	}

	/** Only the percentages planned after it go: the row in force stays as it is. */
	private static boolean same(Change change, LocalDate start) {
		return change.before != null && change.percentage != null && change.before.percentage.compareTo(change.percentage) == 0
				&& Objects.equals(change.before.end, change.end);
	}

	private static void day(PreparedStatement ps, int index, LocalDate day) throws SQLException {
		if (day == null) {
			ps.setNull(index, Types.DATE);
		} else {
			ps.setDate(index, Date.valueOf(day));
		}
	}

	// ─── The history ─────────────────────────────────────────────────

	/** The change and its codes; its id. */
	long history(HoItemDiscountChange c, List<Change> changes) {
		long id = change(c);
		jdbc.batchUpdate("insert into ho_item_discount_change_line (change_id, code, old_percentage, old_start_date, old_end_date,"
				+ " new_percentage, new_start_date, new_end_date, planned_deleted, line_code) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
				changes, CHUNK, (ps, change) -> {
					ps.setLong(1, id);
					ps.setString(2, change.code);
					ps.setBigDecimal(3, change.before == null ? null : change.before.percentage);
					day(ps, 4, change.before == null ? null : change.before.start);
					day(ps, 5, change.beforeEnd);
					ps.setBigDecimal(6, change.percentage);
					day(ps, 7, change.percentage == null ? null : same(change, c.getStartDate()) ? change.before.start
							: c.getStartDate());
					day(ps, 8, change.end);
					ps.setInt(9, change.plannedDeleted.size());
					ps.setString(10, change.lineCode);
				});
		return id;
	}

	private long change(HoItemDiscountChange c) {
		KeyHolder key = new GeneratedKeyHolder();
		jdbc.update(connection -> {
			PreparedStatement ps = connection.prepareStatement("insert into ho_item_discount_change (active, created_at,"
					+ " created_by, updated_at, updated_by, kind, user_name, file_name, start_date, end_date, mode, codes_changed,"
					+ " lines_read, lines_new, lines_changed, lines_unchanged, lines_removed, lines_refused, lines_repeated,"
					+ " stopped_not_in_file, codes_cancelled, cancels_id) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,"
					+ " ?, ?, ?, 0, ?)",
					new String[] { "id" });
			ps.setBoolean(1, true);
			ps.setTimestamp(2, Timestamp.valueOf(c.getCreatedAt()));
			ps.setString(3, c.getCreatedBy());
			ps.setTimestamp(4, Timestamp.valueOf(c.getCreatedAt()));
			ps.setString(5, c.getCreatedBy());
			ps.setString(6, c.getKind());
			ps.setString(7, c.getUserName());
			ps.setString(8, c.getFileName());
			ps.setDate(9, Date.valueOf(c.getStartDate()));
			day(ps, 10, c.getEndDate());
			ps.setString(11, c.getMode());
			int i = 12;
			for (Integer count : new Integer[] { c.getCodesChanged(), c.getLinesRead(), c.getLinesNew(), c.getLinesChanged(),
					c.getLinesUnchanged(), c.getLinesRemoved(), c.getLinesRefused(), c.getLinesRepeated(),
					c.getStoppedNotInFile() }) {
				ps.setInt(i++, count == null ? 0 : count);
			}
			ps.setObject(i, c.getCancelsId(), Types.BIGINT);
			return ps;
		}, key);
		return key.getKey().longValue();
	}

	// ─── The cancellation ────────────────────────────────────────────

	/** A row of item_discount as a cancellation gives it back. */
	private static final String COLUMNS = "active, created_at, created_by, updated_at, updated_by, code, percentage, start_date,"
			+ " end_date, origin, file_name";
	private static final Date NO_END = Date.valueOf("9999-12-31");

	/**
	 * What is cancelled: the codes of a change not cancelled yet, all of them or the ones of one of its lines (an ERP item number
	 * with the variants it stopped or set).
	 */
	static final class Scope {
		final HoItemDiscountChange change;
		private final String where;
		private final Object[] parameters;

		Scope(HoItemDiscountChange change, String lineCode) {
			this.change = change;
			this.where = "l.change_id = ? and l.cancelled_id is null" + (lineCode == null ? "" : " and l.line_code = ?");
			this.parameters = lineCode == null ? new Object[] { change.getId() } : new Object[] { change.getId(), lineCode };
		}

		private Object[] after(Object... first) {
			List<Object> all = new ArrayList<>(java.util.Arrays.asList(first));
			all.addAll(java.util.Arrays.asList(parameters));
			return all.toArray();
		}
	}

	/** Null: there is none. */
	HoItemDiscountChange change(long id) {
		return jdbc.query("select id, kind, file_name, start_date, mode, codes_changed, codes_cancelled from ho_item_discount_change"
				+ " where id = ?", (rs, i) -> {
					HoItemDiscountChange change = new HoItemDiscountChange();
					change.setId(rs.getLong(1));
					change.setKind(rs.getString(2));
					change.setFileName(rs.getString(3));
					change.setStartDate(day(rs, 4));
					change.setMode(rs.getString(5));
					change.setCodesChanged(rs.getInt(6));
					change.setCodesCancelled(rs.getObject(7) == null ? null : rs.getInt(7));
					return change;
				}, id).stream().findFirst().orElse(null);
	}

	/**
	 * The last change, not cancelled, that touched this code from this day: [its id, the code of the line that did it]; the
	 * code's own line first. Null: none.
	 */
	Object[] lastChange(String code, LocalDate start) {
		Object[] own = lastChange("l.line_code", code, start);
		Object[] touched = lastChange("l.code", code, start);
		return own == null || touched != null && (Long) touched[0] > (Long) own[0] ? touched : own;
	}

	/** One column at a time: each has its index, an "or" would read the whole history. */
	private Object[] lastChange(String column, String code, LocalDate start) {
		return jdbc.query("select l.change_id, l.line_code from ho_item_discount_change_line l join ho_item_discount_change c on"
				+ " c.id = l.change_id where c.start_date = ? and c.kind <> 'CANCEL' and l.cancelled_id is null and " + column
				+ " = ? order by l.change_id desc", (rs, i) -> new Object[] { rs.getLong(1), rs.getString(2) }, Date.valueOf(start),
				code).stream().findFirst().orElse(null);
	}

	List<String> codes(Scope scope) {
		return jdbc.queryForList("select l.code from ho_item_discount_change_line l where " + scope.where + " order by l.id",
				String.class, scope.parameters);
	}

	/** The rows planned after its start date that come back. */
	int plannedKept(Scope scope) {
		return jdbc.queryForObject("select count(*) from ho_item_discount_change_row r join ho_item_discount_change_line l on"
				+ " l.change_id = r.change_id and l.code = r.code where r.start_date > ? and " + scope.where, Integer.class,
				scope.after(Date.valueOf(scope.change.getStartDate())));
	}

	/**
	 * How many of the codes have a percentage again once cancelled, on the later of today and the change's start date: their own
	 * row given back, or, a variant without one, its ERP item number's. Computed before anything is written.
	 */
	int codesBack(Scope scope, LocalDate start) {
		LocalDate today = LocalDate.now();
		LocalDate day = start.isBefore(today) ? today : start;
		Map<String, String> numberOf = new LinkedHashMap<>();
		jdbc.query("select l.code, i.nav_item_no from ho_item_discount_change_line l left join item i on i.item_code ="
				+ " cast(l.code as varchar(255)) where " + scope.where, rs -> {
					numberOf.put(key(rs.getString(1)), rs.getString(2) == null ? "" : key(rs.getString(2)));
				}, scope.parameters);
		// The row of each code that starts last, not after the day: [its start, its end]
		Map<String, LocalDate[]> last = new HashMap<>();
		Set<String> given = new HashSet<>();
		jdbc.query("select r.code, r.start_date, r.end_date from ho_item_discount_change_row r join ho_item_discount_change_line l on"
				+ " l.change_id = r.change_id and l.code = r.code where " + scope.where, rs -> {
					String code = key(rs.getString(1));
					given.add(code + "|" + day(rs, 2));
					last(last, code, day(rs, 2), day(rs, 3), day);
				}, scope.parameters);
		String rows = "select d.code, d.start_date, d.end_date from item_discount d where d.start_date <= ? and d.code in (select ";
		String of = " from ho_item_discount_change_line l";
		List<Object> parameters = new ArrayList<>(List.of(scope.after(Date.valueOf(day))));
		parameters.addAll(List.of(scope.after(Date.valueOf(day))));
		jdbc.query(rows + "l.code" + of + " where " + scope.where + ") union " + rows + "i.nav_item_no" + of
				+ " join item i on i.item_code = cast(l.code as varchar(255)) where " + scope.where + ")", rs -> {
					String code = key(rs.getString(1));
					LocalDate from = day(rs, 2);
					// The cancellation deletes the row the change wrote, and puts the ones kept in the place of theirs
					if (!numberOf.containsKey(code) || !from.equals(start) && !given.contains(code + "|" + from)) {
						last(last, code, from, day(rs, 3), day);
					}
				}, parameters.toArray());
		return (int) numberOf.entrySet().stream().filter(c -> inForce(last.get(c.getKey()), day) || inForce(last.get(c.getValue()),
				day)).count();
	}

	private static void last(Map<String, LocalDate[]> last, String code, LocalDate from, LocalDate to, LocalDate day) {
		if (!from.isAfter(day)) {
			last.merge(code, new LocalDate[] { from, to }, (a, b) -> b[0].isAfter(a[0]) ? b : a);
		}
	}

	private static boolean inForce(LocalDate[] row, LocalDate day) {
		return row != null && (row[1] == null || !row[1].isBefore(day));
	}

	/** The codes no longer as the change left them: changed again since, or a row that is not the one it wrote. */
	Set<String> changedSince(Scope scope) {
		Set<String> codes = new java.util.TreeSet<>(jdbc.queryForList("select distinct l.code from ho_item_discount_change_line l"
				+ " join ho_item_discount_change_line o on o.code = l.code and o.change_id > l.change_id and o.cancelled_id is null"
				+ " join ho_item_discount_change c on c.id = o.change_id and c.kind <> 'CANCEL' where " + scope.where, String.class,
				scope.parameters));
		Date start = Date.valueOf(scope.change.getStartDate());
		// The row it started that day, or none
		codes.addAll(jdbc.queryForList("select l.code from ho_item_discount_change_line l left join item_discount d on d.code ="
				+ " l.code and d.start_date = ? where ((l.new_start_date = ? and (d.id is null or d.percentage <> l.new_percentage"
				+ " or coalesce(d.end_date, ?) <> coalesce(l.new_end_date, ?))) or ((l.new_start_date is null or l.new_start_date <>"
				+ " ?) and d.id is not null)) and " + scope.where, String.class,
				scope.after(start, start, NO_END, NO_END, start)));
		// The rows it ended the day before, and the planned ones it deleted
		codes.addAll(jdbc.queryForList("select l.code from ho_item_discount_change_row r join ho_item_discount_change_line l on"
				+ " l.change_id = r.change_id and l.code = r.code left join item_discount d on d.code = r.code and d.start_date ="
				+ " r.start_date where ((r.start_date < ? and (d.id is null or d.percentage <> r.percentage or"
				+ " coalesce(d.end_date, ?) <> ?)) or (r.start_date > ? and d.id is not null)) and " + scope.where, String.class,
				scope.after(start, NO_END, Date.valueOf(scope.change.getStartDate().minusDays(1)), start)));
		return codes;
	}

	/** Gives these codes back the rows they had just before the change, and marks them; the id of the cancellation. */
	long cancel(HoItemDiscountChange cancellation, Scope scope) {
		long id = change(cancellation);
		jdbc.update("insert into ho_item_discount_change_line (change_id, code, line_code, old_percentage, old_start_date,"
				+ " old_end_date, new_percentage, new_start_date, new_end_date, planned_deleted) select cast(? as bigint), l.code,"
				+ " l.line_code, l.new_percentage, l.new_start_date, l.new_end_date, l.old_percentage, l.old_start_date,"
				+ " l.old_end_date, 0 from ho_item_discount_change_line l where " + scope.where + " order by l.id", scope.after(id));
		int codes = jdbc.update("update ho_item_discount_change_line set cancelled_id = ? where id in (select l.id from"
				+ " ho_item_discount_change_line l where " + scope.where + ")", scope.after(id));
		jdbc.update("update ho_item_discount_change set codes_cancelled = codes_cancelled + ? where id = ?", codes,
				scope.change.getId());
		String cancelled = "l.change_id = ? and l.cancelled_id = ?";
		jdbc.update("delete from item_discount where id in (select d.id from item_discount d join ho_item_discount_change_line l on"
				+ " l.code = d.code where d.start_date = ? and " + cancelled + ")", Date.valueOf(scope.change.getStartDate()),
				scope.change.getId(), id);
		String kept = " from ho_item_discount_change_row r join ho_item_discount_change_line l on l.change_id = r.change_id and"
				+ " l.code = r.code";
		jdbc.update("delete from item_discount where id in (select d.id" + kept + " join item_discount d on d.code = r.code and"
				+ " d.start_date = r.start_date where " + cancelled + ")", scope.change.getId(), id);
		jdbc.update("insert into item_discount (" + COLUMNS + ") select r." + COLUMNS.replace(", ", ", r.") + kept + " where "
				+ cancelled, scope.change.getId(), id);
		return id;
	}

	/** Its codes as the cancellation changes them: what they have now, what comes back. */
	Map<String, Object> cancelLines(Scope scope, int size) {
		return named(page("select l.code as \"code\", l.new_percentage as \"oldPercentage\", l.new_start_date as \"oldStartDate\","
				+ " l.new_end_date as \"oldEndDate\", l.old_percentage as \"newPercentage\", l.old_start_date as \"newStartDate\","
				+ " l.old_end_date as \"newEndDate\"", " from ho_item_discount_change_line l where " + scope.where, " order by l.id",
				0, size, scope.parameters));
	}

	// ─── The history, read ───────────────────────────────────────────

	private static final String CHANGE = "c.id as \"id\", c.created_at as \"at\", c.created_by as \"by\", c.user_name as \"userName\","
			+ " c.kind as \"kind\", c.file_name as \"fileName\", c.start_date as \"startDate\", c.end_date as \"endDate\", c.mode as \"mode\","
			+ " c.codes_changed as \"codesChanged\", c.codes_cancelled as \"codesCancelled\", c.cancels_id as \"cancelsId\","
			+ " x.created_at as \"cancelledAt\", x.user_name as \"cancelledByName\"";
	/** With its last cancellation. */
	private static final String LAST_CANCEL = " left join ho_item_discount_change x on x.id = (select max(y.id) from"
			+ " ho_item_discount_change y where y.cancels_id = c.id)";
	private static final String LINE = "l.code as \"code\", l.old_percentage as \"oldPercentage\", l.old_start_date as \"oldStartDate\","
			+ " l.old_end_date as \"oldEndDate\", l.new_percentage as \"newPercentage\", l.new_start_date as \"newStartDate\","
			+ " l.new_end_date as \"newEndDate\", l.planned_deleted as \"plannedDeleted\","
			+ " l.cancelled_id as \"cancelledByChangeId\"";

	/** The changes, the last first. */
	Map<String, Object> changes(int page, int size) {
		return marked(page("select " + CHANGE + ", c.lines_read as \"linesRead\", c.lines_new as \"linesNew\","
				+ " c.lines_changed as \"linesChanged\", c.lines_unchanged as \"linesUnchanged\", c.lines_removed as \"linesRemoved\","
				+ " c.lines_refused as \"linesRefused\", c.lines_repeated as \"linesRepeated\", c.stopped_not_in_file as \"stoppedNotInFile\"",
				" from ho_item_discount_change c" + LAST_CANCEL, " order by c.id desc", page, size));
	}

	/** Each change: cancelled (all its codes are), cancellable (some are not, and what they had before was kept). */
	private static Map<String, Object> marked(Map<String, Object> changes) {
		for (Map<String, Object> change : content(changes)) {
			Integer codes = (Integer) change.get("codesCancelled");
			boolean cancelled = codes != null && codes >= (Integer) change.get("codesChanged");
			change.put("cancelled", cancelled);
			change.put("cancellable", codes != null && !cancelled && !"CANCEL".equals(change.get("kind")));
		}
		return changes;
	}

	/** The codes of a change, in the order written, with their items' names. */
	Map<String, Object> changeLines(long changeId, int page, int size) {
		return named(page("select " + LINE, " from ho_item_discount_change_line l where l.change_id = ?", " order by l.id", page,
				size, changeId));
	}

	private Map<String, Object> named(Map<String, Object> lines) {
		List<Map<String, Object>> content = content(lines);
		Catalogue items = catalogue(content.stream().map(l -> (String) l.get("code")).collect(Collectors.toList()));
		for (Map<String, Object> line : content) {
			ItemDiscountPlan.Target item = items.target((String) line.get("code"));
			line.put("itemNumber", item != null && item.number);
			line.put("name", item == null ? null : item.articles.get(0).name);
			line.put("variant", item == null || item.number ? null : item.articles.get(0).variant);
		}
		return lines;
	}

	/** The history of these codes (an ERP item number and its variants, or one item), the last first. */
	Map<String, Object> changesOf(Collection<String> codes, int page, int size) {
		// SQL Server takes 2,100 parameters: an item number has a few dozen variants
		List<String> asked = new ArrayList<>(new HashSet<>(codes)).subList(0, Math.min(2000, new HashSet<>(codes).size()));
		return marked(page("select " + CHANGE + ", " + LINE, " from ho_item_discount_change_line l join ho_item_discount_change c on"
				+ " c.id = l.change_id" + LAST_CANCEL + " where l.code in (" + marks(asked.size(), "?") + ")",
				" order by c.id desc, l.id", page, size, asked.toArray()));
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> content(Map<String, Object> page) {
		return (List<Map<String, Object>>) page.get("content");
	}

	private Map<String, Object> page(String select, String from, String order, int page, int size, Object... parameters) {
		int s = Math.max(1, Math.min(size, 200));
		int p = Math.max(0, page);
		Integer total = jdbc.queryForObject("select count(*)" + from, Integer.class, parameters);
		List<Object> all = new ArrayList<>(List.of(parameters));
		all.add(p * s);
		all.add(s);
		List<Map<String, Object>> content = jdbc.query(select + from + order + " offset ? rows fetch next ? rows only", (rs, i) -> {
			Map<String, Object> row = new LinkedHashMap<>();
			for (int c = 1; c <= rs.getMetaData().getColumnCount(); c++) {
				row.put(rs.getMetaData().getColumnLabel(c), value(rs.getObject(c)));
			}
			return row;
		}, all.toArray());
		Map<String, Object> answer = new LinkedHashMap<>();
		answer.put("content", content);
		answer.put("page", p);
		answer.put("size", s);
		answer.put("totalElements", total);
		return answer;
	}

	private static Object value(Object value) {
		if (value instanceof BigDecimal) {
			return ItemDiscountPlan.plain((BigDecimal) value);
		}
		if (value instanceof Date) {
			return ((Date) value).toLocalDate().toString();
		}
		return value instanceof Timestamp ? ((Timestamp) value).toLocalDateTime().format(TIME) : value;
	}

	// ─── Helpers ─────────────────────────────────────────────────────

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
