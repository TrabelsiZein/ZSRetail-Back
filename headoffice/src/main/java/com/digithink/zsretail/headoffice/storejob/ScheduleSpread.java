package com.digithink.zsretail.headoffice.storejob;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;

/**
 * 3.14.0: one schedule for several stores, so that they do not all call the ERP at the same minute (docs/modules/store-jobs.md, "One
 * schedule for every store"). An hour of the day: a gap between two stores. A minute of several hours ("every hour", "from 8 to 20"): the stores
 * spread evenly over the 60 minutes. Any other one ("every 15 minutes", which counts from the last run): the same for all.
 */
final class ScheduleSpread {

	private static final int DAY = 24 * 60;
	private static final Pattern NUMBER = Pattern.compile("\\d+");
	private static final Pattern STEP = Pattern.compile("\\*/\\d+");

	private ScheduleSpread() {
	}

	/** One hour of the day: the gap applies. {@code cron}: a valid one (JobSchedule.valid). */
	static boolean hourOfTheDay(String cron) {
		String[] parts = parts(cron);
		return number(parts[1]) && number(parts[2]);
	}

	/** The schedule of each store, the first one as asked. {@link HoStoreJobRefusal} GAP_TOO_LARGE. */
	static List<String> of(String cron, int stores, int gapMinutes) {
		String[] parts = parts(cron);
		List<String> all = new ArrayList<>();
		if (hourOfTheDay(cron)) {
			int first = Integer.parseInt(parts[2]) * 60 + Integer.parseInt(parts[1]);
			boolean everyDay = every(parts[3]) && every(parts[4]) && every(parts[5]);
			// Every day, 23:50 then 00:00 is ten minutes later; on Sundays only, 00:00 would be the day before
			int room = DAY - 1 - (everyDay ? 0 : first);
			if ((stores - 1L) * gapMinutes > room) {
				int max = room / (stores - 1);
				throw new HoStoreJobRefusal(HttpStatus.BAD_REQUEST, HoStoreJobRefusal.GAP_TOO_LARGE, stores + " stores with "
						+ gapMinutes + " minutes between two of them do not fit " + (everyDay ? "in one day" : "before midnight")
						+ ": " + max + " minutes at most.").with("gapMinutes", gapMinutes).with("stores", stores).with("max", max);
			}
			for (int i = 0; i < stores; i++) {
				int at = (first + i * gapMinutes) % DAY;
				all.add(i == 0 ? cron.trim() : at(parts, String.valueOf(at % 60), String.valueOf(at / 60)));
			}
		} else {
			boolean hourly = number(parts[1]) && !STEP.matcher(parts[2]).matches();
			for (int i = 0; i < stores; i++) {
				all.add(i == 0 || !hourly ? cron.trim()
						: at(parts, String.valueOf((Integer.parseInt(parts[1]) + i * 60 / stores) % 60), parts[2]));
			}
		}
		return all;
	}

	private static String at(String[] parts, String minute, String hour) {
		return String.join(" ", parts[0], minute, hour, parts[3], parts[4], parts[5]);
	}

	private static String[] parts(String cron) {
		return cron.trim().split("\\s+");
	}

	private static boolean number(String part) {
		return NUMBER.matcher(part).matches();
	}

	private static boolean every(String part) {
		return part.equals("*") || part.equals("?");
	}
}
