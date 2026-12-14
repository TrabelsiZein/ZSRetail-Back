package com.digithink.zsretail.core.service;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import javax.annotation.PreDestroy;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.repository.LoyaltyProgramRepository;

import lombok.Data;
import lombok.extern.log4j.Log4j2;

/**
 * 3.8.0, loyalty levels B5 (docs/modules/loyalty.md, "The night run (B5)"): the run of the levels, each night at the
 * hour of {@value #HOUR_KEY} (default {@value #DEFAULT_HOUR}) or at once by "run now" (LoyaltyLevelsAPI). Modelled on
 * EventLogCleanup: one run at a time (the night and the button alike), its own thread, the last result kept.
 * <ul>
 * <li><b>Where:</b> where the loyalty is kept: a head office, a store with its own loyalty. Never at a store whose
 * loyalty the head office holds (LoyaltyNetworkHooks.levelsHeldByHeadOffice): the head office's run reaches it by the
 * copies down. Levels off or no active programme: nothing.</li>
 * <li><b>The rules:</b> the active programme's levels read once ({@link LoyaltyLevels.Settings#atNightRun}): validity
 * more than 0, no purchase for N months (or none at all) gives the level of the balance, up or down; no level or a name
 * not in the list gives the level of the balance, in both modes; a purchase inside the N months keeps the level.</li>
 * <li><b>Reclassification:</b> the programme's levels_reclass_requested_at set (a change of the levels, a new
 * programme): every member gets the level of its balance; cleared at the end of a complete run, only when it still
 * holds the time the run read. A run cut short leaves it: the next run does everyone again (each member written once:
 * the ones already done no longer change).</li>
 * <li><b>The writes:</b> the members read by id in chunks of {@value #CHUNK}; the ones whose level changes written in
 * one JDBC batch per chunk, each its transaction, each update guarded by the balance and the level read (a sale
 * between the read and the write wins: that member waits for the next run); then the installation's hook (a head
 * office: one record of the copies down). Only level_name: never the balance, the ledger, the last purchase, the first
 * conversion.</li>
 * <li><b>The event:</b> LOYALTY_LEVELS_UPDATED when at least one member changed (who, the counts).</li>
 * </ul>
 */
@Component
@Log4j2
public class LoyaltyLevelsRun {

	static final int CHUNK = 2000;
	public static final String HOUR_KEY = "loyalty.levels.night-hour";
	static final int DEFAULT_HOUR = 2;

	/** Why a run did nothing. */
	public static final String HELD_BY_HEAD_OFFICE = "HELD_BY_HEAD_OFFICE";
	public static final String LEVELS_OFF = "LEVELS_OFF";

	private final JdbcTemplate jdbc;
	private final TransactionTemplate transactions;
	private final LoyaltyProgramRepository programs;
	private final ObjectProvider<LoyaltyNetworkHooks> network;
	private final ObjectProvider<LoyaltyLevelsHooks> hooks;
	private final ObjectProvider<AdminEvents> events;
	private final int nightHour;

	private final AtomicBoolean running = new AtomicBoolean();
	/** Its own thread: never the scheduler's (shared with the ERP sync), never a request's. */
	private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
		Thread thread = new Thread(r, "loyalty-levels");
		thread.setDaemon(true);
		return thread;
	});
	private Executor runner = worker;
	private Supplier<LocalDateTime> clock = LocalDateTime::now;
	private volatile Result last;

	@Autowired
	public LoyaltyLevelsRun(JdbcTemplate jdbc, PlatformTransactionManager transactionManager,
			LoyaltyProgramRepository programs, ObjectProvider<LoyaltyNetworkHooks> network,
			ObjectProvider<LoyaltyLevelsHooks> hooks, ObjectProvider<AdminEvents> events, Environment environment) {
		this.jdbc = jdbc;
		this.transactions = new TransactionTemplate(transactionManager);
		this.programs = programs;
		this.network = network;
		this.hooks = hooks;
		this.events = events;
		this.nightHour = nightHour(environment.getProperty(HOUR_KEY));
	}

	/** Tests: their runner (the caller's thread) and clock. */
	void testing(Executor runner, Supplier<LocalDateTime> clock) {
		this.runner = runner;
		this.clock = clock;
	}

	/**
	 * The hour of the night run: absent or blank, {@value #DEFAULT_HOUR}; a whole number 0 to 23; anything else stops
	 * the start, naming the key.
	 */
	static int nightHour(String value) {
		if (value == null || value.trim().isEmpty()) {
			return DEFAULT_HOUR;
		}
		try {
			int hour = Integer.parseInt(value.trim());
			if (hour >= 0 && hour <= 23) {
				return hour;
			}
		} catch (NumberFormatException e) {
			// below
		}
		throw new IllegalStateException(HOUR_KEY + "=" + value.trim() + ": the hour of the loyalty levels' night run is"
				+ " a whole number from 0 to 23 (empty or absent: " + DEFAULT_HOUR + ")");
	}

	/** A run: what it checked and changed; skipped (and why) when it had nothing to do; error when it stopped. */
	@Data
	public static class Result {
		private LocalDateTime startedAt;
		private LocalDateTime endedAt;
		/** The login of "run now"; null: the night run. */
		private String by;
		private int checked;
		private int changed;
		private boolean reclassification;
		/** Every member was checked (a reclassification asked is then cleared). */
		private boolean completed;
		/** HELD_BY_HEAD_OFFICE or LEVELS_OFF: nothing was done. */
		private String skipped;
		private String error;
	}

	/** What the page reads: a run going on, the last result, whether a reclassification waits, the night's hour. */
	@Data
	public static class Status {
		private boolean running;
		private boolean heldByHeadOffice;
		private boolean levelsEnabled;
		private boolean reclassificationPending;
		private int nightHour;
		private Result last;
	}

	public boolean isRunning() {
		return running.get();
	}

	public int getNightHour() {
		return nightHour;
	}

	/** True at a store whose loyalty the head office holds: no run there. */
	public boolean heldByHeadOffice() {
		LoyaltyNetworkHooks h = network.getIfAvailable();
		return h != null && h.levelsHeldByHeadOffice();
	}

	/** The active programme (null: none). */
	private LoyaltyProgram activeProgram() {
		return programs.findCurrentActivePrograms(clock.get().toLocalDate()).stream().findFirst().orElse(null);
	}

	/** The reclassification asked on a programme, as stored (null: none). */
	private Timestamp reclassRequested(long programId) {
		List<Timestamp> found = jdbc.queryForList("select levels_reclass_requested_at from loyalty_program where id = ?",
				Timestamp.class, programId);
		return found.isEmpty() ? null : found.get(0);
	}

	public Status status() {
		Status s = new Status();
		s.running = running.get();
		s.heldByHeadOffice = heldByHeadOffice();
		s.nightHour = nightHour;
		s.last = last;
		if (!s.heldByHeadOffice) {
			LoyaltyProgram program = activeProgram();
			s.levelsEnabled = LoyaltyLevels.enabled(program);
			s.reclassificationPending = s.levelsEnabled && reclassRequested(program.getId()) != null;
		}
		return s;
	}

	/**
	 * "Run now" and the night: the run started in its own thread; false when one is already running. The run is taken
	 * here, before the thread starts: two calls at once never both start.
	 */
	public boolean start(UserAccount by) {
		if (!running.compareAndSet(false, true)) {
			return false;
		}
		try {
			runner.execute(() -> {
				try {
					runTaken(by);
				} catch (RuntimeException e) {
					log.warn("Loyalty levels: the run failed ({})", e.toString());
				} finally {
					running.set(false);
				}
			});
		} catch (RuntimeException e) {
			running.set(false);
			throw e;
		}
		return true;
	}

	/** Each hour on the hour: the run at the night's hour (a run going on: this night's is skipped). */
	@Scheduled(cron = "0 0 * * * *")
	public void nightly() {
		if (clock.get().getHour() == nightHour) {
			start(null);
		}
	}

	/** The run, in the caller's thread; null when one is already running. {@code by}: null for the night run. */
	public Result run(UserAccount by) {
		if (!running.compareAndSet(false, true)) {
			return null;
		}
		try {
			return runTaken(by);
		} finally {
			running.set(false);
		}
	}

	/** The run, the flag already taken by the caller (who gives it back). */
	private Result runTaken(UserAccount by) {
		Result result = new Result();
		result.startedAt = clock.get();
		result.by = by == null ? null : by.getUsername();
		try {
			if (heldByHeadOffice()) {
				result.skipped = HELD_BY_HEAD_OFFICE;
				return result;
			}
			LoyaltyProgram program = activeProgram();
			LoyaltyLevels.Settings levels = LoyaltyLevels.Settings.of(program);
			if (!levels.isEnabled()) {
				result.skipped = LEVELS_OFF;
				return result;
			}
			Timestamp requested = reclassRequested(program.getId());
			result.reclassification = requested != null;
			classify(levels, result);
			if (requested != null) {
				jdbc.update("update loyalty_program set levels_reclass_requested_at = null where id = ? and"
						+ " levels_reclass_requested_at = ?", program.getId(), requested);
			}
			result.completed = true;
			log.info("Loyalty levels run by {}: {} members checked, {} changed{}", who(by), result.checked,
					result.changed, result.reclassification ? " (every member reclassified)" : "");
			return result;
		} catch (RuntimeException e) {
			result.error = e.toString();
			log.error("Loyalty levels run by {}: stopped after {} members checked, {} changed", who(by), result.checked,
					result.changed, e);
			return result;
		} finally {
			result.endedAt = clock.get();
			AdminEvents adminEvents = events.getIfAvailable();
			if (adminEvents != null && result.changed > 0) { // a run that changed nobody: no event
				adminEvents.loyaltyLevelsUpdated(by, result.checked, result.changed, result.reclassification);
			}
			last = result;
		}
	}

	private static String who(UserAccount by) {
		return by == null ? "the night job" : by.getUsername();
	}

	private static final class Row {
		long id;
		String card;
		int points;
		String level;
		String target;
	}

	/** Every member, by id, chunk by chunk: the level the rules give; the changes written. */
	private void classify(LoyaltyLevels.Settings levels, Result result) {
		LocalDateTime now = clock.get();
		LoyaltyLevelsHooks hook = hooks.getIfAvailable();
		long lastId = 0;
		while (true) {
			List<Row> rows = jdbc.query("select id, card_number, loyalty_points, level_name, last_purchase_at from"
					+ " loyalty_member where id > ? order by id offset 0 rows fetch next ? rows only", (rs, i) -> {
						Row r = new Row();
						r.id = rs.getLong(1);
						r.card = rs.getString(2);
						r.points = rs.getInt(3);
						r.level = rs.getString(4);
						Timestamp purchase = rs.getTimestamp(5);
						r.target = levels.atNightRun(r.level, r.points, purchase == null ? null : purchase.toLocalDateTime(),
								now, result.reclassification);
						return r;
					}, lastId, CHUNK);
			if (rows.isEmpty()) {
				return;
			}
			lastId = rows.get(rows.size() - 1).id;
			result.checked += rows.size();
			List<Row> changes = new ArrayList<>();
			for (Row r : rows) {
				if (!Objects.equals(r.target, r.level)) {
					changes.add(r);
				}
			}
			if (!changes.isEmpty()) {
				Integer written = transactions.execute(status -> write(changes, hook));
				result.changed += written == null ? 0 : written;
			}
		}
	}

	/**
	 * One chunk's changes: each update guarded by the balance and the level read (a member changed meanwhile is left);
	 * the hook with the members written. Returns how many.
	 */
	private int write(List<Row> changes, LoyaltyLevelsHooks hook) {
		int[] counts = jdbc.batchUpdate("update loyalty_member set level_name = ? where id = ? and"
				+ " coalesce(loyalty_points, 0) = ? and coalesce(level_name, '') = ?", new BatchPreparedStatementSetter() {
					@Override
					public void setValues(PreparedStatement ps, int i) throws SQLException {
						Row r = changes.get(i);
						ps.setString(1, r.target);
						ps.setLong(2, r.id);
						ps.setInt(3, r.points);
						ps.setString(4, r.level == null ? "" : r.level);
					}

					@Override
					public int getBatchSize() {
						return changes.size();
					}
				});
		List<String> cards = new ArrayList<>(changes.size());
		for (int i = 0; i < changes.size(); i++) {
			if (counts[i] > 0 || counts[i] == Statement.SUCCESS_NO_INFO) {
				cards.add(changes.get(i).card);
			}
		}
		if (hook != null && !cards.isEmpty()) {
			hook.levelsChanged(cards);
		}
		return cards.size();
	}

	@PreDestroy
	void stop() {
		worker.shutdownNow();
	}
}
