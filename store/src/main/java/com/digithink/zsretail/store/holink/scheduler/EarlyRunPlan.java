package com.digithink.zsretail.store.holink.scheduler;

import java.time.Duration;
import java.time.Instant;

/**
 * 3.6.0, conventions step 6, U2: when the early runs of one job happen ({@link LinkJobScheduler#runSoon}). Pure: the
 * scheduler gives it the times and schedules what it answers. The rules:
 * <ul>
 * <li>at most one early run pending; two early runs start at least {@code spacing} apart (one a minute);</li>
 * <li>an ask is ready at {@code readyAt} (a sale: its commit plus the push's settle delay and a margin). A pending
 * run at or after it covers it: nothing more. A pending run before it is too early for it: the ask is kept, and when
 * that run starts the next one is planned at the later of the ask's {@code readyAt} and that start plus
 * {@code spacing};</li>
 * <li>without a pending run: at {@code readyAt}, or the last early run's start plus {@code spacing} when that is
 * later.</li>
 * </ul>
 * So an ask never waits for the job's frequency: its run starts at most {@code spacing} plus the delay of its
 * {@code readyAt} after it (a pending run just before its {@code readyAt}, then the spacing). Thread-safe: asks come from
 * the request threads, starts from the ho-link thread.
 */
final class EarlyRunPlan {

	private final Duration spacing;

	/** The early run scheduled and not started; null when none. */
	private Instant pending;

	/** The latest {@code readyAt} the pending run is too early for; null when none. */
	private Instant wanted;

	/** The start of the last early run; null before the first. */
	private Instant lastStart;

	EarlyRunPlan(Duration spacing) {
		this.spacing = spacing;
	}

	/** An ask ready at {@code readyAt}: the time of a run to schedule, or null when a pending run covers it or will plan it. */
	synchronized Instant ask(Instant readyAt) {
		if (pending != null) {
			if (pending.isBefore(readyAt) && (wanted == null || wanted.isBefore(readyAt))) {
				wanted = readyAt;
			}
			return null;
		}
		pending = lastStart == null ? readyAt : later(readyAt, lastStart.plus(spacing));
		return pending;
	}

	/**
	 * The pending run starts at {@code at}: the time of the next run to schedule for an ask it is too early for, or null.
	 * An ask whose {@code readyAt} has passed by now is covered by this run.
	 */
	synchronized Instant started(Instant at) {
		lastStart = at;
		pending = null;
		Instant ask = wanted;
		wanted = null;
		if (ask == null || !ask.isAfter(at)) {
			return null;
		}
		pending = later(ask, at.plus(spacing));
		return pending;
	}

	/** The run planned could not be scheduled (the jobs stopped): forgotten, the next ask plans again. */
	synchronized void notScheduled() {
		pending = null;
		wanted = null;
	}

	synchronized Instant pending() {
		return pending;
	}

	private static Instant later(Instant a, Instant b) {
		return a.isAfter(b) ? a : b;
	}
}
