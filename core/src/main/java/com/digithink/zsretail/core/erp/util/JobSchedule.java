package com.digithink.zsretail.core.erp.util;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Date;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.support.CronSequenceGenerator;

/**
 * The schedule of an ERP job (its cron expression): when it runs next, and how the screen says it in French, for the event
 * of a change. 3.14.0: the next run was written twice, in the scheduler and in the jobs API.
 */
public final class JobSchedule {

	private static final Logger LOGGER = LoggerFactory.getLogger(JobSchedule.class);

	/** erp_sync_job.cron_expression. */
	private static final int MAX_LENGTH = 64;
	private static final Pattern NUMBER = Pattern.compile("\\d+");
	private static final Pattern STEP = Pattern.compile("\\*/(\\d+)");
	private static final String[] DAYS = { "dimanche", "lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi" };

	private JobSchedule() {
	}

	// ─── The next run ────────────────────────────────────────────────

	/**
	 * After {@code reference}. "Every N minutes / hours / seconds" (a step) counts from it, its seconds kept; any other schedule
	 * is a time of the clock ("0 0 * * * *": minute 0 of each hour). An invalid expression: 10 minutes later, logged.
	 */
	public static LocalDateTime next(String cron, LocalDateTime reference) {
		try {
			LocalDateTime afterStep = afterStep(cron, reference);
			if (afterStep != null) {
				return afterStep;
			}
			Date from = Date.from(reference.atZone(ZoneId.systemDefault()).toInstant());
			Instant next = new CronSequenceGenerator(cron).next(from).toInstant();
			return LocalDateTime.ofInstant(next, ZoneId.systemDefault());
		} catch (IllegalArgumentException e) {
			LOGGER.error("ERP job: invalid schedule '{}', next run in 10 minutes ({})", cron, e.getMessage());
			return reference.plusMinutes(10);
		}
	}

	/** Whether a job can be given this schedule: it fits its column, can be read, and comes one day ("30 February" never does). */
	public static boolean valid(String cron) {
		if (cron == null || cron.trim().isEmpty() || cron.length() > MAX_LENGTH) {
			return false;
		}
		try {
			new CronSequenceGenerator(cron).next(new Date());
			return true;
		} catch (IllegalArgumentException e) {
			return false;
		}
	}

	/** Null: not a step. */
	private static LocalDateTime afterStep(String cron, LocalDateTime reference) {
		String[] parts = cron == null ? new String[0] : cron.trim().split("\\s+");
		if (parts.length < 5) {
			return null;
		}
		boolean seconds = parts.length == 6;
		String minute = parts[seconds ? 1 : 0];
		String hour = parts[seconds ? 2 : 1];
		Integer minutes = step(minute);
		if (minutes != null && hour.equals("*")) {
			return reference.plusMinutes(minutes);
		}
		Integer hours = step(hour);
		if (hours != null) {
			return reference.plusHours(hours);
		}
		Integer everySeconds = seconds ? step(parts[0]) : null;
		return everySeconds != null && minute.equals("*") && hour.equals("*") ? reference.plusSeconds(everySeconds) : null;
	}

	private static Integer step(String part) {
		Matcher step = STEP.matcher(part);
		return step.matches() && step.group(1).length() < 6 ? Integer.valueOf(step.group(1)) : null;
	}

	// ─── In words ────────────────────────────────────────────────────

	/** Whether the two say the same schedule: "0 00 02 * * ?" is "0 0 2 * * *". */
	public static boolean same(String one, String other) {
		return normalised(one).equals(normalised(other));
	}

	private static String normalised(String cron) {
		return Arrays.stream((cron == null ? "" : cron.trim()).split("\\s+"))
				.map(part -> part.equals("?") ? "*" : NUMBER.matcher(part).matches() ? part.replaceFirst("^0+(?=\\d)", "") : part)
				.collect(Collectors.joining(" "));
	}

	/**
	 * As the screen says it (ZSRetail-Front src/utils/cronParser.js and the French texts admin.jobSchedule): a sentence only for a
	 * schedule it says exactly, any other one with its expression.
	 */
	public static String inFrench(String cron) {
		String[] parts = normalised(cron).split(" ");
		if (parts.length < 5) {
			return "Planification non valide";
		}
		boolean seconds = parts.length == 6;
		String second = seconds ? parts[0] : "0";
		int at = seconds ? 1 : 0;
		String minute = parts[at];
		String hour = parts[at + 1];
		String day = parts[at + 2];
		String month = parts[at + 3];
		String weekday = parts[at + 4];
		String custom = "Planification personnalisée (" + cron.trim() + ")";

		if (!month.equals("*")) {
			return custom;
		}
		boolean everyDay = day.equals("*") && weekday.equals("*");
		if (second.equals("*")) {
			return everyDay && minute.equals("*") && hour.equals("*") ? "Chaque seconde" : custom;
		}
		if (!number(second)) {
			return custom;
		}
		if (everyDay && hour.equals("*")) {
			Integer minutes = step(minute);
			if (minute.equals("*") || (minutes != null && minutes == 1)) {
				return "Chaque minute";
			}
			return minutes != null ? "Toutes les " + minutes + " minutes"
					: number(minute) ? "Chaque heure, à la minute " + minute : custom;
		}
		if (!number(minute)) {
			return custom;
		}
		Integer hours = step(hour);
		if (everyDay && hours != null) {
			return (hours == 1 ? "Chaque heure" : "Toutes les " + hours + " heures")
					+ (minute.equals("0") ? "" : ", à la minute " + minute);
		}
		if (!number(hour)) {
			return custom;
		}
		String time = two(hour) + ":" + two(minute);
		if (everyDay) {
			return "Chaque jour à " + time;
		}
		if (day.equals("*") && weekday.matches("[0-7]")) {
			return "Chaque " + DAYS[Integer.parseInt(weekday) % 7] + " à " + time;
		}
		return weekday.equals("*") && number(day) ? "Chaque mois, le " + day + " à " + time : custom;
	}

	private static boolean number(String part) {
		return NUMBER.matcher(part).matches();
	}

	private static String two(String part) {
		return part.length() < 2 ? "0" + part : part;
	}
}
