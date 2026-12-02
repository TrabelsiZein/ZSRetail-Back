package com.digithink.zsretail.store.holink.scheduler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.store.holink.service.ConventionEarlyPush;

/**
 * 3.6.0, conventions step 6, U2: the early runs' plan. Times in seconds from 0; a sale at t is ready at t + 35
 * (ConventionEarlyPush.DELAY: the push's settle delay and a margin); early runs at least 60 s apart.
 */
class EarlyRunPlanTest {

	private static final Instant T0 = Instant.parse("2026-12-02T10:00:00Z");
	private static final long READY = ConventionEarlyPush.DELAY.getSeconds();

	private final EarlyRunPlan plan = new EarlyRunPlan(LinkJobScheduler.EARLY_RUN_SPACING);

	private static Instant at(long seconds) {
		return T0.plusSeconds(seconds);
	}

	/** A sale at {@code t}: the run the plan asks to schedule, or null. */
	private Instant sale(long t) {
		return plan.ask(at(t + READY));
	}

	@Test
	@DisplayName("The delay is the push's settle delay (30 s) plus a margin, from the constant: 35 s")
	void delay() {
		assertEquals(35, READY);
		assertEquals(Duration.ofSeconds(60), LinkJobScheduler.EARLY_RUN_SPACING);
	}

	@Test
	@DisplayName("One sale: one run at its ready time")
	void oneSale() {
		assertEquals(at(35), sale(0));
		assertEquals(at(35), plan.pending());
		assertNull(plan.started(at(35)), "nothing more asked");
		assertNull(plan.pending());
	}

	@Test
	@DisplayName("A sale whose ready time the pending run reaches: covered, nothing more")
	void coveredByThePendingRun() {
		assertEquals(at(35), sale(0));
		// a sale at the same second: same ready time, covered
		assertNull(sale(0));
		assertNull(plan.started(at(35)));
	}

	@Test
	@DisplayName("Two sales 20 s apart: the first at 35 s, the second at the first run plus 60 s (95 s): 75 s for it")
	void twoSalesTwentySecondsApart() {
		assertEquals(at(35), sale(0));
		assertNull(sale(20), "its ready time (55 s) is after the pending run: kept, not scheduled now");
		Instant next = plan.started(at(35));
		assertEquals(at(95), next, "the later of 55 s and 35 + 60 s");
		assertNull(plan.started(at(95)));
	}

	@Test
	@DisplayName("A sale right after an early run: at that run plus 60 s, never left to the frequency")
	void saleAfterARun() {
		assertEquals(at(35), sale(0));
		assertNull(plan.started(at(35)));
		assertEquals(at(95), sale(36), "ready at 71 s, but one a minute: 95 s");
		assertNull(plan.started(at(95)));
		assertEquals(at(400), sale(365), "long after: at its ready time");
	}

	@Test
	@DisplayName("Many sales inside a minute: one run more, for the last ready time; at most one run a minute")
	void manySales() {
		assertEquals(at(35), sale(0));
		assertNull(sale(5));
		assertNull(sale(10));
		assertNull(sale(30));
		assertEquals(at(95), plan.started(at(35)), "the later of 65 s (the last sale) and 95 s");
		assertNull(sale(50), "ready at 85 s: the pending run at 95 s covers it");
		assertNull(sale(70), "ready at 105 s: after the pending run, kept");
		assertEquals(at(155), plan.started(at(95)));
	}

	@Test
	@DisplayName("A run that starts late (behind a run in progress) covers the asks it has passed")
	void lateStartCovers() {
		assertEquals(at(35), sale(0));
		assertNull(sale(20)); // ready at 55 s
		assertNull(plan.started(at(56)), "the run started at 56 s: the sale of 20 s is old enough, covered");
	}

	@Test
	@DisplayName("The longest wait, every second after a first sale at 0 (its run at 35 s): 94 s, for the sale one second"
			+ " after it (ready at 36 s, just too late for 35 s, then one a minute: 95 s); under 35 + 60 s always")
	void longestWait() {
		long worst = 0;
		long worstAt = -1;
		for (long t = 0; t <= 300; t++) {
			EarlyRunPlan p = new EarlyRunPlan(LinkJobScheduler.EARLY_RUN_SPACING);
			Instant first = p.ask(at(READY)); // the first sale, at 0
			Instant run;
			if (at(t).isBefore(first)) { // asked while the first run is pending
				Instant own = p.ask(at(t + READY));
				Instant next = p.started(first);
				run = own != null ? own : next != null ? next : first;
			} else { // asked after the first run started
				p.started(first);
				run = p.ask(at(t + READY));
			}
			assertTrue(!run.isBefore(at(t + READY)), "never before its ready time: " + t);
			long wait = Duration.between(at(t), run).getSeconds();
			if (wait > worst) {
				worst = wait;
				worstAt = t;
			}
		}
		assertEquals(94, worst);
		assertEquals(1, worstAt);
		assertTrue(worst < READY + LinkJobScheduler.EARLY_RUN_SPACING.getSeconds());
	}

	@Test
	@DisplayName("Not scheduled (the jobs stopped): forgotten, the next ask plans again")
	void notScheduled() {
		assertEquals(at(35), sale(0));
		plan.notScheduled();
		assertEquals(at(45), sale(10));
	}
}
