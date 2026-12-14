package com.digithink.zsretail.core.loyaltyimport;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

import com.digithink.zsretail.core.loyaltyimport.LoyaltyImportChecks.Issue;
import com.digithink.zsretail.core.loyaltyimport.LoyaltyImportChecks.Member;
import com.digithink.zsretail.core.service.LoyaltyLevels;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.7.0, loyalty members step 2b: every read and write of the members import, in plain SQL (SQL Server, and H2 in the
 * tests): the run's record (loyalty_import_run), its lines (loyalty_import_line), the members and their opening ledger
 * rows in JDBC batches, the phones and cards already there. The card and phone lists are asked by "in" lists of
 * {@value #CHUNK}, each value cast to the column's varchar (a JDBC string is an nvarchar: against a varchar column it
 * would scan the index). SQL Server compares in any case; the cards found are upper-cased here.
 */
public class LoyaltyImportJdbc {

	static final int CHUNK = 1000;
	private static final ObjectMapper JSON = new ObjectMapper();

	private final JdbcTemplate jdbc;

	public LoyaltyImportJdbc(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	// ─── The run's record ────────────────────────────────────────────

	/** A run as read: its columns, camel-cased. */
	public static final class Run {
		public long id;
		public String fileName;
		public Long fileSize;
		public boolean dryRun;
		public String status;
		public String phase;
		public String createdBy;
		public String userName;
		public Long memberFunctionId;
		public String memberFunctionName;
		public LocalDateTime startedAt;
		public LocalDateTime endedAt;
		public int linesRead;
		public int imported;
		public int refused;
		public int warnings;
		public int progressDone;
		public int progressTotal;
		public String errorCode;
		public Map<String, Object> errorParams;
	}

	private static final String RUN_COLUMNS = "id, file_name, file_size, dry_run, status, phase, created_by, user_name,"
			+ " member_function_id, member_function_name, started_at, ended_at, lines_read, imported, refused, warnings,"
			+ " progress_done, progress_total, error_code, error_params";

	private static final RowMapper<Run> RUN = (rs, i) -> {
		Run r = new Run();
		r.id = rs.getLong("id");
		r.fileName = rs.getString("file_name");
		long size = rs.getLong("file_size");
		r.fileSize = rs.wasNull() ? null : size;
		r.dryRun = rs.getBoolean("dry_run");
		r.status = rs.getString("status");
		r.phase = rs.getString("phase");
		r.createdBy = rs.getString("created_by");
		r.userName = rs.getString("user_name");
		long function = rs.getLong("member_function_id");
		r.memberFunctionId = rs.wasNull() ? null : function;
		r.memberFunctionName = rs.getString("member_function_name");
		r.startedAt = time(rs.getTimestamp("started_at"));
		r.endedAt = time(rs.getTimestamp("ended_at"));
		r.linesRead = rs.getInt("lines_read");
		r.imported = rs.getInt("imported");
		r.refused = rs.getInt("refused");
		r.warnings = rs.getInt("warnings");
		r.progressDone = rs.getInt("progress_done");
		r.progressTotal = rs.getInt("progress_total");
		r.errorCode = rs.getString("error_code");
		r.errorParams = fromJson(rs.getString("error_params"));
		return r;
	};

	private static LocalDateTime time(Timestamp t) {
		return t == null ? null : t.toLocalDateTime();
	}

	private static Timestamp stamp(LocalDateTime t) {
		return t == null ? null : Timestamp.valueOf(t);
	}

	public long createRun(String fileName, long fileSize, boolean dryRun, String login, String userName,
			Long functionId, String functionName, LocalDateTime now) {
		KeyHolder key = new GeneratedKeyHolder();
		jdbc.update(c -> {
			PreparedStatement ps = c.prepareStatement("insert into loyalty_import_run (active, created_at, created_by,"
					+ " updated_at, updated_by, file_name, file_size, dry_run, status, phase, user_name, member_function_id,"
					+ " member_function_name, started_at, lines_read, imported, refused, warnings, progress_done,"
					+ " progress_total) values (?, ?, ?, ?, ?, ?, ?, ?, 'RUNNING', 'READING', ?, ?, ?, ?, 0, 0, 0, 0, 0, 0)",
					new String[] { "id" });
			ps.setBoolean(1, true);
			ps.setTimestamp(2, stamp(now));
			ps.setString(3, login);
			ps.setTimestamp(4, stamp(now));
			ps.setString(5, login);
			ps.setString(6, fileName);
			ps.setLong(7, fileSize);
			ps.setBoolean(8, dryRun);
			ps.setString(9, userName);
			if (functionId == null) {
				ps.setNull(10, Types.BIGINT);
			} else {
				ps.setLong(10, functionId);
			}
			ps.setString(11, functionName);
			ps.setTimestamp(12, stamp(now));
			return ps;
		}, key);
		return key.getKey().longValue();
	}

	public void fileSize(long runId, long size) {
		jdbc.update("update loyalty_import_run set file_size = ? where id = ?", size, runId);
	}

	public void phase(long runId, String phase, int done, int total) {
		jdbc.update("update loyalty_import_run set phase = ?, progress_done = ?, progress_total = ?, updated_at = ? where"
				+ " id = ?", phase, done, total, stamp(LocalDateTime.now()), runId);
	}

	public void progress(long runId, int done, int imported, int refused) {
		jdbc.update("update loyalty_import_run set progress_done = ?, imported = ?, refused = ?, updated_at = ? where"
				+ " id = ?", done, imported, refused, stamp(LocalDateTime.now()), runId);
	}

	public void finish(long runId, String status, String errorCode, Map<String, Object> errorParams, int linesRead,
			int imported, int refused, int warnings, LocalDateTime now) {
		jdbc.update("update loyalty_import_run set status = ?, phase = ?, error_code = ?, error_params = ?, lines_read = ?,"
				+ " imported = ?, refused = ?, warnings = ?, ended_at = ?, updated_at = ? where id = ?", status,
				"DONE".equals(status) ? "DONE" : null, errorCode, toJson(errorParams), linesRead, imported, refused,
				warnings, stamp(now), stamp(now), runId);
	}

	/** The start of the application: a run left RUNNING was stopped with the server. */
	public int interruptRunning(LocalDateTime now) {
		return jdbc.update("update loyalty_import_run set status = 'INTERRUPTED', error_code ="
				+ " 'LOYALTY_IMPORT_INTERRUPTED', ended_at = ?, updated_at = ? where status = 'RUNNING'", stamp(now),
				stamp(now));
	}

	/** A run still RUNNING (another process, or this one), or null. */
	public Long runningRun() {
		List<Long> ids = jdbc.queryForList("select id from loyalty_import_run where status = 'RUNNING' order by id",
				Long.class);
		return ids.isEmpty() ? null : ids.get(0);
	}

	public Run run(long id) {
		List<Run> runs = jdbc.query("select " + RUN_COLUMNS + " from loyalty_import_run where id = ?", RUN, id);
		return runs.isEmpty() ? null : runs.get(0);
	}

	/** The last runs, newest first. */
	public List<Run> runs(int limit) {
		return jdbc.query("select " + RUN_COLUMNS + " from loyalty_import_run order by id desc offset 0 rows fetch next ?"
				+ " rows only", RUN, limit);
	}

	/** The start of each run asked (ALREADY_IMPORTED names the run and its date). */
	public Map<Long, LocalDateTime> runStarts(Collection<Long> ids) {
		Map<Long, LocalDateTime> starts = new HashMap<>();
		for (List<Long> chunk : chunks(new ArrayList<>(ids))) {
			jdbc.query("select id, started_at from loyalty_import_run where id in (" + marks(chunk.size(), null) + ")",
					rs -> {
						starts.put(rs.getLong(1), time(rs.getTimestamp(2)));
					}, chunk.toArray());
		}
		return starts;
	}

	// ─── The member functions ────────────────────────────────────────

	/** The active functions (MemberFunctionRepository.countActive's rule: active null or true). */
	public long activeFunctions() {
		Long n = jdbc.queryForObject("select count(*) from member_function where active is null or active = 1",
				Long.class);
		return n == null ? 0 : n;
	}

	/** The name of an active function, or null. */
	public String activeFunctionName(long id) {
		List<String> names = jdbc.queryForList("select name from member_function where id = ? and (active is null or"
				+ " active = 1)", String.class, id);
		return names.isEmpty() ? null : names.get(0);
	}

	// ─── The members already there ───────────────────────────────────

	/** Every phone of the register (normalised by the caller) with its card. */
	public void eachPhone(PhoneSink sink) {
		jdbc.query("select phone, card_number from loyalty_member where phone is not null", rs -> {
			sink.accept(rs.getString(1), rs.getString(2));
		});
	}

	public interface PhoneSink {
		void accept(String phone, String card);
	}

	/** The cards asked that are members' cards: the card (upper case) → its created_by. */
	public Map<String, String> createdBy(Collection<String> cards) {
		Map<String, String> found = new HashMap<>();
		for (List<String> chunk : chunks(new ArrayList<>(cards))) {
			jdbc.query("select card_number, created_by from loyalty_member where card_number in ("
					+ marks(chunk.size(), "varchar(50)") + ")", rs -> {
						found.put(rs.getString(1).toUpperCase(Locale.ROOT), rs.getString(2));
					}, chunk.toArray());
		}
		return found;
	}

	/** The phones asked that a member holds: the phone → the card. */
	public Map<String, String> phonesTaken(Collection<String> phones) {
		Map<String, String> found = new HashMap<>();
		for (List<String> chunk : chunks(new ArrayList<>(phones))) {
			jdbc.query("select phone, card_number from loyalty_member where phone in (" + marks(chunk.size(), "varchar(30)")
					+ ")", rs -> {
						found.put(rs.getString(1), rs.getString(2));
					}, chunk.toArray());
		}
		return found;
	}

	/** The id of each card asked: the card (upper case) → its id. */
	public Map<String, Long> ids(Collection<String> cards) {
		Map<String, Long> found = new HashMap<>();
		for (List<String> chunk : chunks(new ArrayList<>(cards))) {
			jdbc.query("select card_number, id from loyalty_member where card_number in (" + marks(chunk.size(),
					"varchar(50)") + ")", rs -> {
						found.put(rs.getString(1).toUpperCase(Locale.ROOT), rs.getLong(2));
					}, chunk.toArray());
		}
		return found;
	}

	// ─── The writes ──────────────────────────────────────────────────

	/**
	 * The members, as the head office's page makes them (origin none, consent no, active), in one batch. 3.8.0: with the
	 * levels on, each its level for its opening balance (the list's spelling); off, none. No last purchase.
	 */
	public void insertMembers(List<Member> members, Long functionId, String createdBy, LocalDateTime now,
			LocalDateTime convertedAt, LoyaltyLevels.Settings levels) {
		jdbc.batchUpdate("insert into loyalty_member (active, created_at, created_by, updated_at, updated_by, card_number,"
				+ " first_name, last_name, phone, email, birth_date, member_function_id, loyalty_points, total_points_earned,"
				+ " total_points_redeemed, first_conversion_at, message_consent, level_name) values (?, ?, ?, ?, ?, ?, ?, ?, ?,"
				+ " ?, ?, ?, ?, ?, 0, ?, ?, ?)", new BatchPreparedStatementSetter() {
					@Override
					public void setValues(PreparedStatement ps, int i) throws SQLException {
						Member m = members.get(i);
						ps.setBoolean(1, true);
						ps.setTimestamp(2, stamp(m.enrolledAt == null ? now : m.enrolledAt.atStartOfDay()));
						ps.setString(3, createdBy);
						ps.setTimestamp(4, stamp(now));
						ps.setString(5, createdBy);
						ps.setString(6, m.card);
						ps.setString(7, m.firstName);
						ps.setString(8, m.lastName);
						ps.setString(9, m.phone);
						ps.setString(10, m.email);
						if (m.birthDate == null) {
							ps.setNull(11, Types.DATE);
						} else {
							ps.setDate(11, java.sql.Date.valueOf(m.birthDate));
						}
						if (functionId == null) {
							ps.setNull(12, Types.BIGINT);
						} else {
							ps.setLong(12, functionId);
						}
						ps.setInt(13, m.balance);
						ps.setInt(14, m.balance);
						ps.setTimestamp(15, m.converted ? stamp(convertedAt) : null);
						ps.setBoolean(16, false);
						ps.setString(17, levels.levelFor(m.balance)); // null: levels off
					}

					@Override
					public int getBatchSize() {
						return members.size();
					}
				});
	}

	/** One opening row per member with a balance: ADJUSTED, 0 → the balance, "Solde d'ouverture". */
	public void insertOpenings(List<long[]> memberBalances, String createdBy, LocalDateTime now) {
		jdbc.batchUpdate("insert into loyalty_transaction (active, created_at, created_by, updated_at, updated_by,"
				+ " loyalty_member_id, type, points, balance_before, balance_after, description) values (?, ?, ?, ?, ?, ?,"
				+ " 'ADJUSTED', ?, 0, ?, ?)", new BatchPreparedStatementSetter() {
					@Override
					public void setValues(PreparedStatement ps, int i) throws SQLException {
						long[] row = memberBalances.get(i);
						ps.setBoolean(1, true);
						ps.setTimestamp(2, stamp(now));
						ps.setString(3, createdBy);
						ps.setTimestamp(4, stamp(now));
						ps.setString(5, createdBy);
						ps.setLong(6, row[0]);
						ps.setInt(7, (int) row[1]);
						ps.setInt(8, (int) row[1]);
						ps.setString(9, LoyaltyMemberImport.OPENING);
					}

					@Override
					public int getBatchSize() {
						return memberBalances.size();
					}
				});
	}

	public void insertLines(long runId, List<Issue> issues) {
		for (int from = 0; from < issues.size(); from += 2000) {
			List<Issue> part = issues.subList(from, Math.min(issues.size(), from + 2000));
			jdbc.batchUpdate("insert into loyalty_import_line (run_id, excel_row, severity, excel_column, card_number, code,"
					+ " params) values (?, ?, ?, ?, ?, ?, ?)", new BatchPreparedStatementSetter() {
						@Override
						public void setValues(PreparedStatement ps, int i) throws SQLException {
							Issue issue = part.get(i);
							ps.setLong(1, runId);
							ps.setInt(2, issue.row);
							ps.setString(3, issue.level);
							ps.setInt(4, issue.column);
							ps.setString(5, cut(issue.card, 100));
							ps.setString(6, issue.code);
							ps.setString(7, cut(toJson(issue.params), 1000));
						}

						@Override
						public int getBatchSize() {
							return part.size();
						}
					});
		}
	}

	private static final RowMapper<Issue> LINE = (rs, i) -> new Issue(rs.getInt("excel_row"), rs.getString("severity"),
			rs.getInt("excel_column"), rs.getString("card_number"), rs.getString("code"), fromJson(rs.getString("params")));

	/** A page of a run's lines (a severity, or all), in the file's order. */
	public List<Issue> lines(long runId, String severity, int offset, int limit) {
		return severity == null
				? jdbc.query("select excel_row, severity, excel_column, card_number, code, params from loyalty_import_line"
						+ " where run_id = ? order by excel_row, id offset ? rows fetch next ? rows only", LINE, runId, offset,
						limit)
				: jdbc.query("select excel_row, severity, excel_column, card_number, code, params from loyalty_import_line"
						+ " where run_id = ? and severity = ? order by excel_row, id offset ? rows fetch next ? rows only", LINE,
						runId, severity, offset, limit);
	}

	public int countLines(long runId, String severity) {
		Integer n = severity == null
				? jdbc.queryForObject("select count(*) from loyalty_import_line where run_id = ?", Integer.class, runId)
				: jdbc.queryForObject("select count(*) from loyalty_import_line where run_id = ? and severity = ?",
						Integer.class, runId, severity);
		return n == null ? 0 : n;
	}

	/** Every line of a run, in the file's order, one at a time (the report file). */
	public void eachLine(long runId, Consumer<Issue> sink) {
		jdbc.query("select excel_row, severity, excel_column, card_number, code, params from loyalty_import_line where"
				+ " run_id = ? order by excel_row, id", rs -> {
					sink.accept(LINE.mapRow(rs, 0));
				}, runId);
	}

	// ─── Helpers ─────────────────────────────────────────────────────

	/** "?, ?, ?" or, with a type, "cast(? as varchar(50)), ...". */
	static String marks(int n, String type) {
		StringBuilder s = new StringBuilder();
		for (int i = 0; i < n; i++) {
			if (i > 0) {
				s.append(", ");
			}
			s.append(type == null ? "?" : "cast(? as " + type + ")");
		}
		return s.toString();
	}

	static <T> List<List<T>> chunks(List<T> all) {
		List<List<T>> chunks = new ArrayList<>();
		for (int from = 0; from < all.size(); from += CHUNK) {
			chunks.add(all.subList(from, Math.min(all.size(), from + CHUNK)));
		}
		return chunks;
	}

	static Set<String> upper(Collection<String> values) {
		Set<String> set = new HashSet<>();
		values.forEach(v -> set.add(v.toUpperCase(Locale.ROOT)));
		return set;
	}

	private static String cut(String s, int max) {
		return s == null || s.length() <= max ? s : s.substring(0, max);
	}

	static String toJson(Map<String, Object> params) {
		if (params == null || params.isEmpty()) {
			return null;
		}
		try {
			return JSON.writeValueAsString(params);
		} catch (JsonProcessingException e) {
			return null;
		}
	}

	static Map<String, Object> fromJson(String json) {
		if (json == null || json.isEmpty()) {
			return new HashMap<>();
		}
		try {
			return JSON.readValue(json, new TypeReference<Map<String, Object>>() {
			});
		} catch (JsonProcessingException e) {
			return new HashMap<>();
		}
	}
}
