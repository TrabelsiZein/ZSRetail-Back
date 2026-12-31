package com.digithink.zsretail.headoffice.storejob;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.erp.util.JobSchedule;

/** 3.14.0: one schedule for several stores. */
class ScheduleSpreadTest {

	private static void check(String cron, int gap, String... expected) {
		assertEquals(Arrays.asList(expected), ScheduleSpread.of(cron, expected.length, gap));
		for (String one : expected) {
			assertTrue(JobSchedule.valid(one), one);
		}
	}

	@Test
	@DisplayName("An hour of the day: the gap between two stores, over the hour and over midnight; 0: all at once")
	void daily() {
		check("0 20 2 * * *", 10, "0 20 2 * * *", "0 30 2 * * *", "0 40 2 * * *");
		check("0 45 2 * * ?", 10, "0 45 2 * * ?", "0 55 2 * * ?", "0 5 3 * * ?");
		check("0 50 23 * * *", 10, "0 50 23 * * *", "0 0 0 * * *", "0 10 0 * * *");
		check("0 0 2 * * *", 90, "0 0 2 * * *", "0 30 3 * * *");
		check("0 0 2 * * *", 0, "0 0 2 * * *", "0 0 2 * * *");
	}

	@Test
	@DisplayName("One day of the week or of the month: never over midnight, which would be the day before; a day is not long enough"
			+ " either")
	void tooLarge() {
		check("0 0 2 * * 0", 10, "0 0 2 * * 0", "0 10 2 * * 0");
		HoStoreJobRefusal refusal = assertThrows(HoStoreJobRefusal.class, () -> ScheduleSpread.of("0 30 23 * * 0", 5, 10));
		assertEquals("GAP_TOO_LARGE", refusal.getCode());
		assertEquals(7, refusal.getParams().get("max"));
		assertEquals("0 58 23 * * 0", ScheduleSpread.of("0 30 23 * * 0", 5, 7).get(4));
		assertThrows(HoStoreJobRefusal.class, () -> ScheduleSpread.of("0 0 23 1 * *", 7, 10));
		assertEquals("0 50 1 * * *", ScheduleSpread.of("0 0 2 * * *", 144, 10).get(143));
		assertThrows(HoStoreJobRefusal.class, () -> ScheduleSpread.of("0 0 2 * * *", 145, 10));
	}

	@Test
	@DisplayName("Every hour, or a minute of several hours: evenly over the 60 minutes, whatever the gap")
	void hourly() {
		check("0 0 * * * *", 10, "0 0 * * * *", "0 20 * * * *", "0 40 * * * *");
		check("0 50 * * * *", 10, "0 50 * * * *", "0 5 * * * *", "0 20 * * * *", "0 35 * * * *");
		check("0 0 8-20 * * 1-6", 10, "0 0 8-20 * * 1-6", "0 30 8-20 * * 1-6");
		assertEquals(60, ScheduleSpread.of("0 0 * * * *", 60, 10).stream().distinct().count());
		assertEquals(60, ScheduleSpread.of("0 0 * * * *", 130, 10).stream().distinct().count());
	}

	@Test
	@DisplayName("A step counts from the last run of each store, several minutes are left as they are: the same for all")
	void same() {
		for (String cron : new String[] { "0 */15 * * * *", "0 0 */2 * * *", "0 * * * * *", "0 0,30 * * * *" }) {
			assertEquals(Collections.nCopies(3, cron), ScheduleSpread.of(cron, 3, 10));
			assertFalse(ScheduleSpread.hourOfTheDay(cron));
		}
	}
}
