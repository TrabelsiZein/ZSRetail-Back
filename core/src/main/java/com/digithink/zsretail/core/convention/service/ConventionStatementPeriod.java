package com.digithink.zsretail.core.convention.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

import org.springframework.http.HttpStatus;

import com.digithink.zsretail.core.convention.ConventionException;

/**
 * 3.6.0, conventions step 5, part B1 (docs/modules/conventions.md, "The Relevé (part B1, store)"): the period of a
 * convention's statement, two calendar days, both included. Both absent: the current month (its first to its last day,
 * the server's date); one absent: the month of the other (from its first day, or to its last). At most
 * {@value #MAX_DAYS} days. Refused (400 {@value #INVALID}, param {@code reason}): a day that is not yyyy-MM-dd
 * ({@code FORMAT}), the end before the start ({@code ORDER}), a longer period ({@code TOO_LONG}, param {@code max}).
 * <p>
 * The tickets are taken by their completed date in [{@link #start()}, {@link #end()}): the calendar days of the payment,
 * as the limits count them; a return is given back to the period of its sale, whatever its own date.
 */
public final class ConventionStatementPeriod {

	public static final int MAX_DAYS = 366;
	public static final String INVALID = "CONVENTION_STATEMENT_PERIOD_INVALID";

	private final LocalDate from;
	private final LocalDate to;

	private ConventionStatementPeriod(LocalDate from, LocalDate to) {
		this.from = from;
		this.to = to;
	}

	/** The period asked ("yyyy-MM-dd" each, blank for none), today the server's date. */
	public static ConventionStatementPeriod of(String from, String to, LocalDate today) {
		LocalDate start = day(from, "from");
		LocalDate end = day(to, "to");
		if (start == null && end == null) {
			YearMonth month = YearMonth.from(today);
			start = month.atDay(1);
			end = month.atEndOfMonth();
		} else if (start == null) {
			start = end.withDayOfMonth(1);
		} else if (end == null) {
			end = YearMonth.from(start).atEndOfMonth();
		}
		if (end.isBefore(start)) {
			throw refused("ORDER", "the period ends before it starts: " + start + " to " + end, "from", start, "to", end);
		}
		if (ChronoUnit.DAYS.between(start, end) + 1 > MAX_DAYS) {
			throw refused("TOO_LONG", "the period is longer than " + MAX_DAYS + " days: " + start + " to " + end, "max",
					MAX_DAYS);
		}
		return new ConventionStatementPeriod(start, end);
	}

	private static LocalDate day(String value, String name) {
		if (value == null || value.trim().isEmpty()) {
			return null;
		}
		try {
			return LocalDate.parse(value.trim());
		} catch (DateTimeParseException e) {
			throw refused("FORMAT", name + " is not a day (yyyy-MM-dd): " + value, "field", name, "value", value);
		}
	}

	private static ConventionException refused(String reason, String message, Object... params) {
		Object[] all = new Object[params.length + 2];
		all[0] = "reason";
		all[1] = reason;
		System.arraycopy(params, 0, all, 2, params.length);
		return new ConventionException(HttpStatus.BAD_REQUEST.value(), INVALID, message, all);
	}

	/** The first day, included. */
	public LocalDate getFrom() {
		return from;
	}

	/** The last day, included. */
	public LocalDate getTo() {
		return to;
	}

	/** The first day at 00:00 (included). */
	public LocalDateTime start() {
		return from.atStartOfDay();
	}

	/** The day after the last at 00:00 (excluded). */
	public LocalDateTime end() {
		return to.plusDays(1).atStartOfDay();
	}
}
