package com.digithink.zsretail.core.convention;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.LocalDate;
import java.time.LocalDateTime;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.convention.service.ConventionStatementPeriod;

/** 3.6.0, conventions step 5, part B1: the Relevé's period (the current month by default, two days, at most 366). */
class ConventionStatementPeriodTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 12, 3);

	@Test
	@DisplayName("Nothing given: the current month, its first day 00:00 to the next month's first day (excluded)")
	void currentMonth() {
		ConventionStatementPeriod p = ConventionStatementPeriod.of(null, " ", TODAY);
		assertEquals(LocalDate.of(2026, 12, 1), p.getFrom());
		assertEquals(LocalDate.of(2026, 12, 31), p.getTo());
		assertEquals(LocalDateTime.of(2026, 12, 1, 0, 0), p.start());
		assertEquals(LocalDateTime.of(2027, 1, 1, 0, 0), p.end());
	}

	@Test
	@DisplayName("Two days, both included; one alone: the month of the other")
	void givenDays() {
		ConventionStatementPeriod p = ConventionStatementPeriod.of("2026-11-15", "2026-11-15", TODAY);
		assertEquals(LocalDateTime.of(2026, 11, 15, 0, 0), p.start());
		assertEquals(LocalDateTime.of(2026, 11, 16, 0, 0), p.end());
		assertEquals(LocalDate.of(2026, 2, 28), ConventionStatementPeriod.of("2026-02-10", null, TODAY).getTo());
		assertEquals(LocalDate.of(2026, 2, 1), ConventionStatementPeriod.of(null, "2026-02-10", TODAY).getFrom());
	}

	@Test
	@DisplayName("366 days at most (a leap year whole); refused: 367, the end before the start, a day not yyyy-MM-dd")
	void refusals() {
		assertEquals(LocalDate.of(2028, 12, 31), ConventionStatementPeriod.of("2028-01-01", "2028-12-31", TODAY).getTo());
		assertEquals("TOO_LONG", reason(() -> ConventionStatementPeriod.of("2026-01-01", "2027-01-02", TODAY)));
		assertEquals("ORDER", reason(() -> ConventionStatementPeriod.of("2026-11-02", "2026-11-01", TODAY)));
		assertEquals("FORMAT", reason(() -> ConventionStatementPeriod.of("02/11/2026", null, TODAY)));
	}

	private static String reason(org.junit.jupiter.api.function.Executable call) {
		ConventionException e = assertThrows(ConventionException.class, call);
		assertEquals(400, e.getStatus());
		assertEquals(ConventionStatementPeriod.INVALID, e.body().get("code"));
		@SuppressWarnings("unchecked")
		java.util.Map<String, Object> params = (java.util.Map<String, Object>) e.body().get("params");
		return (String) params.get("reason");
	}
}
