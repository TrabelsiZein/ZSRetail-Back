package com.digithink.zsretail.headoffice.storejob;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.erp.enumeration.ErpSyncJobType;
import com.digithink.zsretail.core.erp.util.JobSchedule;
import com.digithink.zsretail.core.storejob.StoreJobOrder;
import com.digithink.zsretail.headoffice.storejob.HoStoreJobHistory.StoreLine;
import com.digithink.zsretail.headoffice.storejob.model.HoStoreJobChange;
import com.digithink.zsretail.headoffice.storejob.model.HoStoreJobChange.Action;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.Getter;

/**
 * 3.14.0: what a head office may do with the ERP jobs of its stores (docs/modules/store-jobs.md): turn one on or off, give it another
 * schedule, send the last order again, for one store or for every active store that has the job; copy the jobs of another store; run one
 * job of one store now. One action: one transaction, one line of history. Refused ({@link HoStoreJobRefusal}): nothing is sent.
 */
@Service
@ConditionalOnInstallation(Installation.STORE_JOBS)
public class HoStoreJobActions {

	/** The minutes between two stores at an hour of the day, when the request does not say. */
	static final int DEFAULT_GAP = 10;
	static final int MAX_GAP = 12 * 60;
	/** Not on the head office's page (they do nothing at the customers that have it): never changed by a copy, which would not be seen. */
	private static final Set<ErpSyncJobType> NOT_SHOWN = EnumSet.of(ErpSyncJobType.IMPORT_SALES_PRICES_AND_DISCOUNTS,
			ErpSyncJobType.SYNC_ERP_DELETIONS);

	/** The body of every action; each one reads its own fields. */
	@Data
	public static class Form {
		private Boolean enabled;
		private String schedule;
		/** Between two stores, an hour of the day sent to all of them; absent: {@link #DEFAULT_GAP}. */
		private Integer gapMinutes;
		/** One store; or {@code allStores}. The store that receives a copy. */
		private Long storeId;
		/** Every active store that has the job. */
		private Boolean allStores;
		/** A copy: the store its jobs come from. */
		private Long fromStoreId;
		/** An export is turned on, or run now: the user saw the stores and the documents that will leave. */
		private Boolean confirmed;
		/** True: nothing is sent, the answer says what each store would get and who is left out. Never refused for a confirmation. */
		private Boolean preview;
		/** The stores of the preview the user saw: refused when this would send to others (STORES_CHANGED). Absent: not checked. */
		private List<Long> shownStoreIds;
	}

	/** An active store that every store's action leaves out, and why (StoreJobsState.State, JOB_ABSENT, NEVER_SENT). */
	@Getter
	@AllArgsConstructor
	public static final class Skipped {
		private final Long storeId;
		private final String code;
		private final String name;
		private final String reason;
	}

	@Getter
	@AllArgsConstructor
	public static final class Outcome {
		private final List<StoreLine> sent;
		private final List<Skipped> skipped;
	}

	private static final Logger log = LoggerFactory.getLogger(HoStoreJobActions.class);

	private final HoStoreJobs jobs;
	private final HoStoreJobHistory history;
	private final TransactionTemplate transaction;

	public HoStoreJobActions(HoStoreJobs jobs, HoStoreJobHistory history, PlatformTransactionManager transactions) {
		this.jobs = jobs;
		this.history = history;
		this.transaction = new TransactionTemplate(transactions);
	}

	// ─── The actions ─────────────────────────────────────────────────

	public Outcome enable(String jobName, Form form, String user) {
		ErpSyncJobType job = job(jobName);
		if (form.getEnabled() == null) {
			throw new HoStoreJobRefusal(HttpStatus.BAD_REQUEST, HoStoreJobRefusal.WRONG_VALUE, "Say whether the job " + job
					+ " is on or off: enabled is true or false.").with("job", job.name());
		}
		return locked(() -> {
			List<Skipped> skipped = new ArrayList<>();
			Map<StoreJobsState, Map<String, String>> values = new LinkedHashMap<>();
			targets(form, job, skipped).forEach(store -> values.put(store,
					one(StoreJobOrder.enabledCode(job), form.getEnabled().toString())));
			return send(change(form.getEnabled() ? Action.SWITCHED_ON : Action.SWITCHED_OFF, job), values, skipped, form, user);
		});
	}

	/** For every store: {@link ScheduleSpread}. The schedule itself: StoreJobRefusal WRONG_SCHEDULE, as a store would refuse it. */
	public Outcome schedule(String jobName, Form form, String user) {
		ErpSyncJobType job = job(jobName);
		String asked = StoreJobOrder.read(StoreJobOrder.scheduleCode(job), form.getSchedule()).getSchedule();
		int gap = form.getGapMinutes() == null ? DEFAULT_GAP : form.getGapMinutes();
		if (gap < 0 || gap > MAX_GAP) {
			throw new HoStoreJobRefusal(HttpStatus.BAD_REQUEST, HoStoreJobRefusal.WRONG_GAP, "The gap between two stores is from 0 to "
					+ MAX_GAP + " minutes.").with("gapMinutes", gap).with("max", MAX_GAP);
		}
		return locked(() -> {
			List<Skipped> skipped = new ArrayList<>();
			List<StoreJobsState> targets = targets(form, job, skipped);
			List<String> schedules = ScheduleSpread.of(asked, targets.size(), gap);
			Map<StoreJobsState, Map<String, String>> values = new LinkedHashMap<>();
			for (int i = 0; i < targets.size(); i++) {
				values.put(targets.get(i), one(StoreJobOrder.scheduleCode(job), schedules.get(i)));
			}
			HoStoreJobChange change = change(Action.SCHEDULED, job);
			change.setSchedule(asked);
			change.setGapMinutes(targets.size() > 1 && ScheduleSpread.hourOfTheDay(asked) ? gap : null);
			return send(change, values, skipped, form, user);
		});
	}

	/** One run now, never of several stores: only where the page offers it ({@link StoreJobsState.Job#getCannotRun}). */
	public Outcome run(String jobName, Form form, String user) {
		ErpSyncJobType job = job(jobName);
		if (form.getStoreId() == null || Boolean.TRUE.equals(form.getAllStores())) {
			throw targetRequired("A job is run in one store at a time: choose the store.");
		}
		return locked(() -> {
			StoreJobsState store = able(store(jobs.states(), form.getStoreId()), job);
			String reason = store.present(job).getCannotRun();
			if (reason != null) {
				throw unable(store, reason, job);
			}
			Map<StoreJobsState, Map<String, String>> values = new LinkedHashMap<>();
			values.put(store, one(StoreJobOrder.runCode(job), StoreJobOrder.NOW));
			return send(change(Action.RUN, job), values, new ArrayList<>(), form, user);
		});
	}

	/** The last order of one value once more, over what the store changed since; each store its own. */
	public Outcome sendAgain(String jobName, boolean schedule, Form form, String user) {
		ErpSyncJobType job = job(jobName);
		return locked(() -> {
			List<Skipped> skipped = new ArrayList<>();
			Map<StoreJobsState, Map<String, String>> values = new LinkedHashMap<>();
			for (StoreJobsState store : targets(form, job, skipped)) {
				StoreJobsState.Order last = store.order(job, schedule);
				if (last != null) {
					values.put(store, one(schedule ? StoreJobOrder.scheduleCode(job) : StoreJobOrder.enabledCode(job), last.getValue()));
				} else if (form.getStoreId() != null) {
					throw new HoStoreJobRefusal(HttpStatus.CONFLICT, HoStoreJobRefusal.NEVER_SENT, "Nothing was sent to the store "
							+ store.getCode() + " for this value of the job " + job + " yet.").with("store", store.getCode())
							.with("job", job.name());
				} else {
					skipped.add(new Skipped(store.getStoreId(), store.getCode(), store.getName(), HoStoreJobRefusal.NEVER_SENT));
				}
			}
			if (values.isEmpty()) {
				throw noStore(job, skipped);
			}
			return send(change(Action.SENT_AGAIN, job), values, skipped, form, user);
		});
	}

	/** On or off and the schedule, as the other store last told them, of each job both have; never an export nor {@link #NOT_SHOWN}. */
	public Outcome copy(Form form, String user) {
		if (form.getStoreId() == null || form.getFromStoreId() == null) {
			throw targetRequired("Choose the store to copy and the store that receives its jobs.");
		}
		if (form.getStoreId().equals(form.getFromStoreId())) {
			throw new HoStoreJobRefusal(HttpStatus.BAD_REQUEST, HoStoreJobRefusal.SAME_STORE, "Choose another store to copy.");
		}
		return locked(() -> {
			List<StoreJobsState> stores = jobs.states();
			StoreJobsState from = store(stores, form.getFromStoreId());
			if (!from.getState().known()) { // an inactive one can still be copied
				throw unable(from, from.getState().name(), null);
			}
			StoreJobsState to = able(store(stores, form.getStoreId()), null);
			Map<String, String> values = new LinkedHashMap<>();
			for (ErpSyncJobType job : ErpSyncJobType.values()) {
				StoreJobsState.Job model = from.present(job);
				if (job.isExport() || NOT_SHOWN.contains(job) || model == null || to.present(job) == null) {
					continue;
				}
				values.put(StoreJobOrder.enabledCode(job), model.getEnabled().toString());
				values.put(StoreJobOrder.scheduleCode(job), StoreJobOrder.read(StoreJobOrder.scheduleCode(job), model.getSchedule())
						.getSchedule());
			}
			if (values.isEmpty()) {
				throw new HoStoreJobRefusal(HttpStatus.CONFLICT, HoStoreJobRefusal.NOTHING_TO_COPY, "The stores " + from.getCode()
						+ " and " + to.getCode() + " have no job in common but exports.").with("from", from.getCode())
						.with("store", to.getCode());
			}
			HoStoreJobChange change = change(Action.COPIED, null);
			change.setFromStore(from.getCode());
			Map<StoreJobsState, Map<String, String>> sent = new LinkedHashMap<>();
			sent.put(to, values);
			return send(change, sent, new ArrayList<>(), form, user);
		});
	}

	// ─── What they share ─────────────────────────────────────────────

	private Outcome locked(java.util.function.Supplier<Outcome> action) {
		return transaction.execute(status -> {
			jobs.lock();
			return action.get();
		});
	}

	/** Every action ends here: whatever it is, an export is turned on or run only once confirmed. */
	private Outcome send(HoStoreJobChange change, Map<StoreJobsState, Map<String, String>> values, List<Skipped> skipped, Form form,
			String user) {
		List<StoreLine> lines = new ArrayList<>();
		List<Map<String, Object>> leaving = new ArrayList<>();
		Map<Long, Map<String, String>> orders = new LinkedHashMap<>();
		values.forEach((store, sent) -> {
			StoreLine line = new StoreLine();
			line.setStoreId(store.getStoreId());
			line.setCode(store.getCode());
			line.setName(store.getName());
			line.setValues(sent);
			sent.forEach((code, value) -> {
				StoreJobOrder order = StoreJobOrder.read(code, value);
				boolean run = StoreJobOrder.isRun(code);
				if (order.getJob().isExport() && (run || Boolean.TRUE.equals(order.getEnabled()))) {
					StoreJobsState.Job job = store.present(order.getJob());
					Map<String, Object> shown = leaving(store, job);
					if (run) { // now, whatever its schedule
						shown.remove("notBefore");
					}
					line.setWaiting(job.getWaiting());
					line.setNotBefore(Boolean.TRUE.equals(form.getPreview()) ? (String) shown.get("notBefore") : null);
					leaving.add(shown);
				}
			});
			lines.add(line);
			orders.put(store.getStoreId(), sent);
		});
		if (Boolean.TRUE.equals(form.getPreview())) {
			return new Outcome(lines, skipped);
		}
		if (form.getShownStoreIds() != null && !new HashSet<>(form.getShownStoreIds()).equals(orders.keySet())) {
			throw new HoStoreJobRefusal(HttpStatus.CONFLICT, HoStoreJobRefusal.STORES_CHANGED, "The stores are not the ones shown any more:"
					+ " look at them again.");
		}
		if (!leaving.isEmpty() && !Boolean.TRUE.equals(form.getConfirmed())) {
			long documents = lines.stream().map(StoreLine::getWaiting).filter(Objects::nonNull).mapToLong(Long::longValue).sum();
			throw new HoStoreJobRefusal(HttpStatus.CONFLICT, HoStoreJobRefusal.CONFIRM_EXPORT, "The export " + change.getJob()
					+ " would send " + documents + " document(s) of " + leaving.size() + " store(s) to the ERP: confirm it.")
					.with("job", change.getJob().name()).with("documents", documents).with("stores", leaving);
		}
		jobs.send(orders, user);
		history.add(change, lines, user);
		log.info("ERP jobs of the stores: {} {} by {}, sent to {}", change.getAction(), change.getJob() == null
				? "from " + change.getFromStore() : change.getJob(), user, lines.stream().map(line -> line.getCode() + " " + line.getValues())
				.collect(Collectors.joining(", ")));
		return new Outcome(lines, skipped);
	}

	/** What the user confirms for one store; the schedule on its way before the one the store told. */
	private static Map<String, Object> leaving(StoreJobsState store, StoreJobsState.Job job) {
		StoreJobsState.Order order = job.getScheduleOrder();
		Map<String, Object> line = new LinkedHashMap<>();
		line.put("storeId", store.getStoreId());
		line.put("code", store.getCode());
		line.put("name", store.getName());
		line.put("enabled", job.getEnabled());
		String schedule = order != null && order.getState() == StoreJobsState.OrderState.WAITING ? order.getValue() : job.getSchedule();
		line.put("schedule", schedule);
		line.put("notBefore", notBefore(schedule, LocalDateTime.now()));
		line.put("waiting", job.getWaiting());
		line.put("waitingAt", store.getWaitingAt());
		return line;
	}

	/** The next run with this schedule when it is more than 24 hours away ("once a year"): nothing leaves before it; else null. */
	static String notBefore(String schedule, LocalDateTime now) {
		LocalDateTime next = JobSchedule.next(schedule, now);
		return next.isAfter(now.plusHours(24)) ? next.truncatedTo(ChronoUnit.SECONDS).toString() : null;
	}

	/** The one store asked for, or every active one that can be sent an order for this job; the others in {@code skipped}. */
	private List<StoreJobsState> targets(Form form, ErpSyncJobType job, List<Skipped> skipped) {
		boolean all = Boolean.TRUE.equals(form.getAllStores());
		if (all == (form.getStoreId() != null)) {
			throw targetRequired("Choose one store, or every store.");
		}
		List<StoreJobsState> stores = jobs.states();
		if (!all) {
			return Arrays.asList(able(store(stores, form.getStoreId()), job));
		}
		List<StoreJobsState> targets = new ArrayList<>();
		for (StoreJobsState store : stores) {
			String reason = reason(store, job);
			if (reason == null) {
				targets.add(store);
			} else if (store.isActive()) {
				skipped.add(new Skipped(store.getStoreId(), store.getCode(), store.getName(), reason));
			}
		}
		if (targets.isEmpty()) {
			throw noStore(job, skipped);
		}
		return targets;
	}

	private static StoreJobsState store(List<StoreJobsState> stores, Long id) {
		return stores.stream().filter(store -> store.getStoreId().equals(id)).findFirst().orElseThrow(() -> new HoStoreJobRefusal(
				HttpStatus.NOT_FOUND, HoStoreJobRefusal.UNKNOWN_STORE, "There is no store " + id + ".").with("storeId", id));
	}

	/** {@code job} null: any. */
	private static StoreJobsState able(StoreJobsState store, ErpSyncJobType job) {
		String reason = reason(store, job);
		if (reason != null) {
			throw unable(store, reason, job);
		}
		return store;
	}

	/** Why this store cannot be sent an order; null: it can. */
	private static String reason(StoreJobsState store, ErpSyncJobType job) {
		return !store.isActive() ? HoStoreJobRefusal.STORE_INACTIVE : !store.getState().known() ? store.getState().name()
				: job != null && store.present(job) == null ? HoStoreJobRefusal.JOB_ABSENT : null;
	}

	private static HoStoreJobRefusal unable(StoreJobsState store, String reason, ErpSyncJobType job) {
		return new HoStoreJobRefusal(HttpStatus.CONFLICT, reason, "The store " + store.getCode() + " cannot be used: " + reason + ".")
				.with("store", store.getCode()).with("job", job == null ? null : job.name());
	}

	private static HoStoreJobRefusal targetRequired(String message) {
		return new HoStoreJobRefusal(HttpStatus.BAD_REQUEST, HoStoreJobRefusal.TARGET_REQUIRED, message);
	}

	private static HoStoreJobRefusal noStore(ErpSyncJobType job, List<Skipped> skipped) {
		return new HoStoreJobRefusal(HttpStatus.CONFLICT, HoStoreJobRefusal.NO_STORE, "No active store can be sent this for the job "
				+ job + ".").with("job", job.name()).with("skipped", skipped);
	}

	private static ErpSyncJobType job(String name) {
		return Arrays.stream(ErpSyncJobType.values()).filter(job -> job.name().equals(name)).findFirst()
				.orElseThrow(() -> new HoStoreJobRefusal(HttpStatus.NOT_FOUND, HoStoreJobRefusal.UNKNOWN_JOB, "Unknown ERP job " + name
						+ ".").with("job", name));
	}

	private static HoStoreJobChange change(Action action, ErpSyncJobType job) {
		HoStoreJobChange change = new HoStoreJobChange();
		change.setAction(action);
		change.setJob(job);
		return change;
	}

	private static Map<String, String> one(String code, String value) {
		Map<String, String> values = new LinkedHashMap<>();
		values.put(code, value);
		return values;
	}
}
