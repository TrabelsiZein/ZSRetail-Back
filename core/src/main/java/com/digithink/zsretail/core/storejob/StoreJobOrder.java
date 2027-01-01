package com.digithink.zsretail.core.storejob;

import java.util.Arrays;

import com.digithink.zsretail.core.erp.enumeration.ErpSyncJobType;
import com.digithink.zsretail.core.erp.util.JobSchedule;

/**
 * 3.14.0: one order of a head office for an ERP job of a store (docs/modules/store-jobs.md): on or off, its schedule, or one run now. They
 * are separate values, each with its code on the copies down STORE_JOBS: "EXPORT_TICKETS.enabled" (true / false) and
 * "EXPORT_TICKETS.schedule" (a cron expression), also told in the heartbeat; "EXPORT_TICKETS.run" ({@link #NOW}), which is no value of the
 * job: it is done once. Read by both sides with the same rules.
 */
public final class StoreJobOrder {

	private static final String ENABLED = ".enabled";
	private static final String SCHEDULE = ".schedule";
	private static final String RUN = ".run";
	/** The value of an order to run the job. */
	public static final String NOW = "now";

	private final ErpSyncJobType job;
	/** Null: the order is not about on or off. */
	private final Boolean enabled;
	/** Null: the order is not about the schedule. Both null: one run now. */
	private final String schedule;

	private StoreJobOrder(ErpSyncJobType job, Boolean enabled, String schedule) {
		this.job = job;
		this.enabled = enabled;
		this.schedule = schedule;
	}

	public static String enabledCode(ErpSyncJobType job) {
		return job.name() + ENABLED;
	}

	public static String scheduleCode(ErpSyncJobType job) {
		return job.name() + SCHEDULE;
	}

	public static String runCode(ErpSyncJobType job) {
		return job.name() + RUN;
	}

	public static boolean isSchedule(String code) {
		return code != null && code.endsWith(SCHEDULE);
	}

	public static boolean isRun(String code) {
		return code != null && code.endsWith(RUN);
	}

	/** {@link StoreJobRefusal} UNKNOWN_JOB, WRONG_VALUE or WRONG_SCHEDULE. */
	public static StoreJobOrder read(String code, String value) {
		String text = value == null ? "" : value.trim();
		for (ErpSyncJobType job : ErpSyncJobType.values()) {
			if (enabledCode(job).equals(code)) {
				if (!Arrays.asList("true", "false").contains(text)) {
					throw new StoreJobRefusal(StoreJobRefusal.WRONG_VALUE, "The job " + job + " is turned on or off with true or"
							+ " false, not '" + text + "'.", job.name(), text);
				}
				return new StoreJobOrder(job, Boolean.valueOf(text), null);
			}
			if (scheduleCode(job).equals(code)) {
				if (!JobSchedule.valid(text)) {
					throw new StoreJobRefusal(StoreJobRefusal.WRONG_SCHEDULE, "The schedule '" + text + "' of the job " + job
							+ " cannot be read, or never comes.", job.name(), text);
				}
				return new StoreJobOrder(job, null, text);
			}
			if (runCode(job).equals(code)) {
				if (!NOW.equals(text)) {
					throw new StoreJobRefusal(StoreJobRefusal.WRONG_VALUE, "The job " + job + " is run with '" + NOW + "', not '" + text
							+ "'.", job.name(), text);
				}
				return new StoreJobOrder(job, null, null);
			}
		}
		throw new StoreJobRefusal(StoreJobRefusal.UNKNOWN_JOB, "This version knows no ERP job '" + code + "'.", code, text);
	}

	public ErpSyncJobType getJob() {
		return job;
	}

	public Boolean getEnabled() {
		return enabled;
	}

	public String getSchedule() {
		return schedule;
	}
}
