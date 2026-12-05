package com.digithink.zsretail.store.posaccess;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 3.6.0, "Gestion" from a POS machine, B3: the refusals in a row per address, the block and its end. */
class PosAccessTriesTest {

	private static final String POS_1 = "192.168.1.20";
	private static final String POS_2 = "192.168.1.21";

	private Instant now = Instant.parse("2026-12-04T10:00:00Z");
	private final PosAccessTries tries = new PosAccessTries(() -> now);

	private void later(Duration time) {
		now = now.plus(time);
	}

	@Test
	@DisplayName("Five refusals in a row block the address for five minutes; the first four do not")
	void theFifthRefusalBlocks() {
		assertEquals(5, PosAccessTries.BLOCK_AFTER);
		assertEquals(Duration.ofMinutes(5), PosAccessTries.BLOCK_FOR);
		Instant first = now;
		for (int n = 1; n <= 4; n++) {
			PosAccessTries.Run run = tries.refused(POS_1);
			assertEquals(n, run.getCount());
			assertNull(run.getBlockedUntil(), "refusal " + n);
			assertEquals(first, run.getFirst());
			assertNull(tries.blocked(POS_1), "not blocked after refusal " + n);
			later(Duration.ofSeconds(10));
		}
		PosAccessTries.Run fifth = tries.refused(POS_1);
		assertEquals(5, fifth.getCount());
		assertEquals(now.plus(Duration.ofMinutes(5)), fifth.getBlockedUntil());
		assertEquals(5, fifth.minutesLeft(now));
		assertNotNull(tries.blocked(POS_1));
	}

	@Test
	@DisplayName("The minutes left are rounded up, and the block ends by itself: the tries are given back")
	void theBlockEnds() {
		for (int n = 1; n <= 5; n++) {
			tries.refused(POS_1);
		}
		later(Duration.ofSeconds(1));
		assertEquals(5, tries.blocked(POS_1).minutesLeft(now), "4 min 59 s left is said 5 minutes");
		assertEquals(299, tries.blocked(POS_1).secondsLeft(now), "the seconds are exact");
		later(Duration.ofMillis(500));
		assertEquals(299, tries.blocked(POS_1).secondsLeft(now), "298.5 s left is said 299");
		later(Duration.ofMillis(-500));
		later(Duration.ofMinutes(4));
		assertEquals(1, tries.blocked(POS_1).minutesLeft(now), "59 s left is said 1 minute");
		later(Duration.ofSeconds(58));
		assertNotNull(tries.blocked(POS_1), "one second before the end");
		later(Duration.ofSeconds(1));
		assertNull(tries.blocked(POS_1), "at the end the address is free");

		PosAccessTries.Run again = tries.refused(POS_1);
		assertEquals(1, again.getCount(), "a new run: five tries again");
		assertNull(again.getBlockedUntil());
	}

	@Test
	@DisplayName("An access given ends the run: four refusals, a success, four refusals never block")
	void aSuccessEndsTheRun() {
		for (int n = 1; n <= 4; n++) {
			tries.refused(POS_1);
		}
		tries.succeeded(POS_1);
		for (int n = 1; n <= 4; n++) {
			PosAccessTries.Run run = tries.refused(POS_1);
			assertEquals(n, run.getCount());
			assertNull(run.getBlockedUntil());
		}
		tries.succeeded("an address without a run"); // nothing to end, no error
	}

	@Test
	@DisplayName("A run without a refusal for more than 15 minutes starts again: a wrong password a day never adds up")
	void anOldRunStartsAgain() {
		for (int n = 1; n <= 4; n++) {
			tries.refused(POS_1);
		}
		later(Duration.ofMinutes(15));
		assertEquals(5, tries.refused(POS_1).getCount(), "15 minutes exactly: still the same run");
		tries.succeeded(POS_1);

		for (int n = 1; n <= 4; n++) {
			tries.refused(POS_1);
		}
		later(Duration.ofMinutes(15).plusSeconds(1));
		PosAccessTries.Run fresh = tries.refused(POS_1);
		assertEquals(1, fresh.getCount());
		assertEquals(now, fresh.getFirst());
	}

	@Test
	@DisplayName("Each address has its own run: one blocked POS never blocks another")
	void addressesAreApart() {
		for (int n = 1; n <= 5; n++) {
			tries.refused(POS_1);
		}
		assertNotNull(tries.blocked(POS_1));
		assertNull(tries.blocked(POS_2));
		assertEquals(1, tries.refused(POS_2).getCount());
		tries.succeeded(POS_2);
		assertNotNull(tries.blocked(POS_1), "a success elsewhere does not free it");
	}

	@Test
	@DisplayName("No address (never the case behind Tomcat) is one address of its own, not an error")
	void noAddress() {
		assertEquals(1, tries.refused(null).getCount());
		assertEquals(2, tries.refused(" ").getCount());
		assertEquals(3, tries.refused("").getCount());
		assertNull(tries.blocked(null));
	}

	@Test
	@DisplayName("The run's name is the same for all its refusals, new for the next run, and fits the group key column")
	void groupKey() {
		String key = tries.refused(POS_1).groupKey();
		later(Duration.ofSeconds(30));
		assertEquals(key, tries.refused(POS_1).groupKey());
		assertNotEquals(key, tries.refused(POS_2).groupKey());
		tries.succeeded(POS_1);
		later(Duration.ofSeconds(30));
		assertNotEquals(key, tries.refused(POS_1).groupKey(), "another run");

		String longest = tries.refused("2001:0db8:85a3:0000:0000:8a2e:0370:7334").groupKey();
		assertTrue(longest.length() <= 80, longest.length() + ": " + longest);
	}

	@Test
	@DisplayName("The table is bounded: full of live runs it is emptied (tries given back), full of ended ones only they go")
	void bounded() {
		for (int n = 1; n <= 5; n++) {
			tries.refused(POS_1);
		}
		later(Duration.ofMinutes(1));
		for (int n = 0; n < PosAccessTries.MAX_RUNS; n++) {
			tries.refused("10.0." + (n / 250) + "." + (n % 250));
		}
		assertNull(tries.blocked(POS_1), "emptied: 10,000 live addresses is no store, the memory comes first");
		assertEquals(1, tries.refused("10.0.0.0").getCount(), "counted again from one");

		// full of runs that ended: only they go, a live one is kept
		later(Duration.ofMinutes(16));
		for (int n = 0; n < PosAccessTries.MAX_RUNS - 1; n++) {
			tries.refused("10.1." + (n / 250) + "." + (n % 250));
		}
		assertEquals(2, tries.refused("10.1.0.0").getCount(), "the live runs were kept when the two ended ones went");
	}
}
