package com.digithink.zsretail.core.erp.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDateTime;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 3.14.0: the schedule of an ERP job: its next run, and its words (those of ZSRetail-Front tools/erp-jobs-check.mjs). */
class JobScheduleTest {

	private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 31, 10, 7, 42);

	private static void next(String cron, LocalDateTime expected) {
		assertEquals(expected, JobSchedule.next(cron, AT), cron);
	}

	@Test
	@DisplayName("A step counts from the end of the last run, its seconds kept; every other schedule is a time of the clock")
	void next() {
		next("0 */15 * * * *", AT.plusMinutes(15));
		next("*/15 * * * *", AT.plusMinutes(15));
		next("0 15 */2 * * *", AT.plusHours(2));
		next("*/30 * * * * *", AT.plusSeconds(30));
		next("0 0 * * * *", LocalDateTime.of(2026, 12, 31, 11, 0));
		next("0 30 * * * *", LocalDateTime.of(2026, 12, 31, 10, 30));
		next("0 20 2 * * *", LocalDateTime.of(2027, 1, 1, 2, 20));
		next("0 0 0 1 1 *", LocalDateTime.of(2027, 1, 1, 0, 0));
		next("every day", AT.plusMinutes(10));
	}

	@Test
	@DisplayName("Valid: it can be read, comes one day and fits its column")
	void valid() {
		for (String cron : new String[] { "0 */15 * * * *", "0 0 * * * ?", "0 20 2 * * *", "0 0 0 1 1 *", "0 0 8 * * MON-FRI" }) {
			assertTrue(JobSchedule.valid(cron), cron);
		}
		for (String cron : new String[] { null, "", " ", "every day", "*/15 * * * *", "0 60 * * * *", "0 0 0 30 2 *",
				"0 0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24 * * * *" }) {
			assertFalse(JobSchedule.valid(cron), cron);
		}
	}

	@Test
	@DisplayName("The words of the screen")
	void words() {
		String[][] said = { { "0 0 * * * *", "Chaque heure, à la minute 0" }, { "0 30 * * * *", "Chaque heure, à la minute 30" },
				{ "0 05 * * * ?", "Chaque heure, à la minute 5" }, { "30 * * * *", "Chaque heure, à la minute 30" },
				{ "* * * * * *", "Chaque seconde" }, { "0 * * * * *", "Chaque minute" }, { "0 */1 * * * *", "Chaque minute" },
				{ "0 */15 * * * *", "Toutes les 15 minutes" }, { "0 0 */2 * * *", "Toutes les 2 heures" },
				{ "0 15 */2 * * *", "Toutes les 2 heures, à la minute 15" }, { "0 10 */1 * * *", "Chaque heure, à la minute 10" },
				{ "0 20 2 * * *", "Chaque jour à 02:20" }, { "0 0 8 * * 1", "Chaque lundi à 08:00" },
				{ "0 0 8 * * 7", "Chaque dimanche à 08:00" }, { "0 30 6 15 * *", "Chaque mois, le 15 à 06:30" },
				{ "0 0,30 * * * *", "Planification personnalisée (0 0,30 * * * *)" },
				{ "0 0 8-18 * * *", "Planification personnalisée (0 0 8-18 * * *)" },
				{ "0 0 8 * * 1-5", "Planification personnalisée (0 0 8 * * 1-5)" },
				{ "0 0 * * * 1", "Planification personnalisée (0 0 * * * 1)" },
				{ "0 0 0 1 1 *", "Planification personnalisée (0 0 0 1 1 *)" }, { "", "Planification non valide" },
				{ null, "Planification non valide" } };
		for (String[] one : said) {
			assertEquals(one[1], JobSchedule.inFrench(one[0]), one[0]);
		}
	}

	@Test
	@DisplayName("The same schedule written another way is the same")
	void same() {
		assertTrue(JobSchedule.same("0 00 02 * * ?", " 0 0  2 * * *"));
		assertTrue(JobSchedule.same(null, null));
		assertFalse(JobSchedule.same("0 0 2 * * *", "0 0 20 * * *"));
		assertFalse(JobSchedule.same(null, "0 0 2 * * *"));
	}
}
