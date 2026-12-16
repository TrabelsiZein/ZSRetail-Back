package com.digithink.zsretail.store.posaccess;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 3.6.0, "Gestion" from a POS machine, step B3: the refusals of POST /pos-access in a row, per address, in memory (lost
 * at a restart, which only gives the tries back). Password and badge tries count together: the address is the POS
 * machine, whoever tries and however.
 * <ul>
 * <li>A run starts at a refusal and ends at an access given from that address, or after {@link #RUN_ENDS_AFTER} without a
 * refusal: a wrong password a day never adds up.</li>
 * <li>The {@link #BLOCK_AFTER}th refusal of a run blocks the address for {@link #BLOCK_FOR}: until then every call is
 * refused before its password or badge is looked at (the right one included), and is not counted. When the block ends
 * the run is over: the tries are given back.</li>
 * </ul>
 * Bounded: past {@link #MAX_RUNS} addresses the ended runs go, then all.
 */
@Component
public class PosAccessTries {

	/** The refusal of a run that blocks its address. */
	public static final int BLOCK_AFTER = 5;

	public static final Duration BLOCK_FOR = Duration.ofMinutes(5);

	static final Duration RUN_ENDS_AFTER = Duration.ofMinutes(15);

	static final int MAX_RUNS = 10_000;

	/** A run of refusals from one address, as it is after a call. */
	public static final class Run {

		private final String address;
		private final int count;
		private final Instant first;
		private final Instant last;
		private final Instant blockedUntil;

		Run(String address, int count, Instant first, Instant last, Instant blockedUntil) {
			this.address = address;
			this.count = count;
			this.first = first;
			this.last = last;
			this.blockedUntil = blockedUntil;
		}

		/** The refusals counted in the run. */
		public int getCount() {
			return count;
		}

		/** The run's first refusal. */
		public Instant getFirst() {
			return first;
		}

		/** The end of the block; null while the address is not blocked. */
		public Instant getBlockedUntil() {
			return blockedUntil;
		}

		/** The run's name: its address and its first refusal (the events of one run share it; at most 60 characters). */
		public String groupKey() {
			return "P" + address + "@" + first.toEpochMilli();
		}

		/** The minutes left of the block at {@code now}, rounded up (at least 1 while blocked). */
		public long minutesLeft(Instant now) {
			if (blockedUntil == null || !blockedUntil.isAfter(now)) {
				return 0;
			}
			return Math.max(1, (Duration.between(now, blockedUntil).getSeconds() + 59) / 60);
		}

		/**
		 * The seconds left of the block at {@code now}, rounded up (at least 1 while blocked): the screens add them to
		 * their own clock, so every refusal of one block shows the same end (3.6.0 test round, point 5).
		 */
		public long secondsLeft(Instant now) {
			if (blockedUntil == null || !blockedUntil.isAfter(now)) {
				return 0;
			}
			return Math.max(1, (Duration.between(now, blockedUntil).toMillis() + 999) / 1000);
		}
	}

	private final Map<String, Run> runs = new HashMap<>();
	private final Supplier<Instant> clock;

	@Autowired
	public PosAccessTries() {
		this(Instant::now);
	}

	/** With the clock given: used by the tests. */
	public PosAccessTries(Supplier<Instant> clock) {
		this.clock = clock;
	}

	/** The clock the tries are counted on. */
	public Instant now() {
		return clock.get();
	}

	/** The run that blocks this address now; null when it is not blocked. */
	public synchronized Run blocked(String address) {
		Run run = runs.get(key(address));
		if (run == null || run.blockedUntil == null) {
			return null;
		}
		if (!run.blockedUntil.isAfter(clock.get())) {
			runs.remove(key(address)); // the block is over: the tries are given back
			return null;
		}
		return run;
	}

	/** Counts one refusal from this address; the run after it (blocked from its {@link #BLOCK_AFTER}th refusal). */
	public synchronized Run refused(String address) {
		Instant now = clock.get();
		if (runs.size() >= MAX_RUNS) {
			runs.values().removeIf(run -> ended(run, now));
			if (runs.size() >= MAX_RUNS) {
				runs.clear();
			}
		}
		String key = key(address);
		Run before = runs.get(key);
		int count = before == null || ended(before, now) ? 1 : before.count + 1;
		Instant first = count == 1 ? now : before.first;
		Run after = new Run(key, count, first, now, count >= BLOCK_AFTER ? now.plus(BLOCK_FOR) : null);
		runs.put(key, after);
		return after;
	}

	/** An access given from this address: its run ends. */
	public synchronized void succeeded(String address) {
		runs.remove(key(address));
	}

	private static boolean ended(Run run, Instant now) {
		if (run.blockedUntil != null) {
			return !run.blockedUntil.isAfter(now);
		}
		return run.last.plus(RUN_ENDS_AFTER).isBefore(now);
	}

	private static String key(String address) {
		return address == null ? "" : address.trim();
	}
}
