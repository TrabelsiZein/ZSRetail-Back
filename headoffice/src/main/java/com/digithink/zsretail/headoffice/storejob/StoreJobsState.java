package com.digithink.zsretail.headoffice.storejob;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.digithink.zsretail.core.erp.enumeration.ErpSyncJobType;
import com.digithink.zsretail.core.erp.util.JobSchedule;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.storejob.StoreJobOrder;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.storejob.model.HoStoreJobOrder;
import com.digithink.zsretail.headoffice.storejob.model.HoStoreJobReport;
import com.digithink.zsretail.headoffice.storesetting.StoreSettingsState;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 3.14.0: the ERP jobs of one store as it last told them, and where it is with the last order of each value. An order is compared with
 * the store's value as a setting is ({@link StoreSettingsState}).
 */
@Getter
public final class StoreJobsState {

	/** The first version of a store that tells its jobs and takes orders. */
	private static final int[] FROM_VERSION = { 3, 14, 0 };
	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static final TypeReference<Map<String, Long>> COUNTS = new TypeReference<Map<String, Long>>() {
	};

	public enum State {
		/** The store never called the head office. */
		NOT_CONNECTED,
		/** Older than 3.14.0: it tells nothing and takes no order. */
		TOO_OLD,
		/** It did not tell its jobs yet (at its next heartbeats). */
		NOT_TOLD,
		/** It has no ERP, and no job. */
		NO_ERP,
		/** At least one order refused. */
		REFUSED,
		/** None refused, at least one value the store changed since. */
		DIFFERENT,
		/** At least one order not received yet; nothing else. */
		WAITING,
		/** Every order is applied; or none was ever sent. */
		UP_TO_DATE;

		/** The store told its jobs: an order can be sent to it. */
		boolean known() {
			return ordinal() > NO_ERP.ordinal();
		}
	}

	public enum OrderState {
		APPLIED, WAITING, REFUSED, DIFFERENT
	}

	public enum RunState {
		/** Not received yet, for 15 minutes at most; then expired. */
		WAITING,
		RUNNING,
		/** With its result. */
		DONE,
		/** The store stopped before the end. */
		INTERRUPTED,
		REFUSED,
		/** Not received in time, never given to the store; or the store received it and could not say it yet: it then says it. */
		EXPIRED
	}

	/** The last run asked for from here. */
	@Getter
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public static final class Run {
		private RunState state;
		private LocalDateTime sentAt;
		private String sentBy;
		/** Refused: as {@link Order}. */
		private String reason;
		private String message;
		private Map<String, Object> params;
		/** Done: its end (the store's clock), its status (as lastStatus), an export: the documents that still wait after it. */
		private String at;
		private String status;
		private Long waiting;
	}

	/** The last order of one value. */
	@Getter
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public static final class Order {
		private String value;
		private LocalDateTime sentAt;
		private String sentBy;
		private OrderState state;
		/** Refused: StoreJobRefusal's code, its English text, {job, value}. */
		private String reason;
		private String message;
		private Map<String, Object> params;
	}

	@Getter
	public static final class Job {
		private ErpSyncJobType job;
		private boolean export;
		/** Null, as the schedule: an order was sent for it and the store does not have it any more. */
		private Boolean enabled;
		private String schedule;
		/** The store's clock; null: never ran. */
		private String lastRunAt;
		/** SUCCESS, "WARNING: ...", "ERROR: ...". */
		private String lastStatus;
		/** An export: the documents it would send now; null: not an export, or not counted. */
		private Long waiting;
		/** The last order for on or off, for the schedule; null: never sent. */
		private Order enabledOrder;
		private Order scheduleOrder;
		/** Null: no run was ever asked for from here. */
		private Run run;
		/** Why it cannot be run now from here (HoStoreJobRefusal); null: it can. */
		private String cannotRun;
	}

	/** The memory of the store's Tomcat (HeadOfficeHeartbeatDTO.Memory) and when it was told. */
	@Getter
	@AllArgsConstructor
	public static final class Memory {
		private final Long usedMb;
		private final Long maxMb;
		private final LocalDateTime at;
	}

	private final Long storeId;
	private final String code;
	private final String name;
	private final boolean active;
	/** Active and heard lately, as on the Stores page (headoffice.offline-after-seconds). */
	private final boolean online;
	private final LocalDateTime lastContact;
	private final State state;
	/** When the store told its jobs last (it tells them only when something changed: a run too). */
	private LocalDateTime toldAt;
	/** False: erp.sync.enabled is not true in the store's file: no job runs by itself. */
	private Boolean schedulerOn;
	/** When the documents waiting were counted. */
	private LocalDateTime waitingAt;
	private Memory memory;
	private final List<Job> jobs = new ArrayList<>();

	/** {@code row}: null when the store told nothing yet. A run is no value of the store: it says nothing of {@link #state}. */
	StoreJobsState(Store store, Collection<HoStoreJobOrder> all, HoStoreJobReport row, boolean online, LocalDateTime now) {
		List<HoStoreJobOrder> orders = all.stream().filter(order -> !StoreJobOrder.isRun(order.getCode())).collect(Collectors.toList());
		this.online = online;
		this.storeId = store.getId();
		this.code = store.getCode();
		this.name = store.getName();
		this.active = Boolean.TRUE.equals(store.getActive());
		this.lastContact = store.getLastContact();
		StoreSettingsState sent = new StoreSettingsState(store, orders, row == null ? null : row.getReport(),
				row == null ? null : row.getReportedAt(), FROM_VERSION, (code, here, there) -> StoreJobOrder.isSchedule(code)
						? JobSchedule.same(here, there) : here.equals(there));
		State found = State.valueOf(sent.getState().name());
		HeadOfficeHeartbeatDTO.StoreJobs told = found.known() ? read(row.getReport()) : null;
		if (row != null && row.getMemoryAt() != null) {
			memory = new Memory(row.getMemoryUsedMb(), row.getMemoryMaxMb(), row.getMemoryAt());
		}
		if (told != null) {
			toldAt = row.getReportedAt();
			schedulerOn = told.getSchedulerOn();
			if (Boolean.FALSE.equals(told.getErp())) {
				found = State.NO_ERP;
			} else {
				waitingAt = row.getWaitingAt();
				add(told, counts(row.getWaiting()), orders(orders, sent));
				for (Job job : jobs) {
					job.run = all.stream().filter(order -> StoreJobOrder.runCode(job.job).equals(order.getCode())).findFirst()
							.map(order -> run(order, job.job, told, now)).orElse(null);
					job.cannotRun = cannotRun(job);
				}
			}
		}
		this.state = found;
	}

	private void add(HeadOfficeHeartbeatDTO.StoreJobs told, Map<String, Long> waiting, Map<String, Order> orders) {
		for (ErpSyncJobType type : ErpSyncJobType.values()) {
			String enabled = told.getValues() == null ? null : told.getValues().get(StoreJobOrder.enabledCode(type));
			Job job = new Job();
			job.job = type;
			job.export = type.isExport();
			job.enabledOrder = orders.get(StoreJobOrder.enabledCode(type));
			job.scheduleOrder = orders.get(StoreJobOrder.scheduleCode(type));
			if (enabled != null) {
				job.enabled = Boolean.valueOf(enabled);
				job.schedule = told.getValues().get(StoreJobOrder.scheduleCode(type));
				job.waiting = waiting.get(type.name());
				HeadOfficeHeartbeatDTO.JobRun run = told.getRuns() == null ? null : told.getRuns().get(type.name());
				job.lastRunAt = run == null ? null : run.getAt();
				job.lastStatus = run == null ? null : run.getStatus();
			}
			if (enabled != null || job.enabledOrder != null || job.scheduleOrder != null) {
				jobs.add(job);
			}
		}
	}

	private static Run run(HoStoreJobOrder order, ErpSyncJobType job, HeadOfficeHeartbeatDTO.StoreJobs told, LocalDateTime now) {
		Run run = new Run();
		run.sentAt = order.getSentAt();
		run.sentBy = order.getSentBy();
		Long received = told.getReceived() == null ? null : told.getReceived().get(order.getCode());
		HeadOfficeHeartbeatDTO.Refusal refusal = told.getRefused() == null ? null : told.getRefused().get(order.getCode());
		HeadOfficeHeartbeatDTO.OrderedRun ordered = told.getOrdered() == null ? null : told.getOrdered().get(job.name());
		if (received == null || received < order.getRevision()) {
			run.state = HoStoreJobs.expired(order, now) ? RunState.EXPIRED : RunState.WAITING;
		} else if (refusal != null) {
			run.state = RunState.REFUSED;
			run.reason = refusal.getReason();
			run.message = refusal.getMessage();
			run.params = refusal.getParams();
		} else if (ordered == null || ordered.getRevision() < order.getRevision()) {
			run.state = RunState.INTERRUPTED; // received, and its end is not known
		} else {
			run.state = HeadOfficeHeartbeatDTO.OrderedRun.DONE.equals(ordered.getState()) ? RunState.DONE
					: HeadOfficeHeartbeatDTO.OrderedRun.RUNNING.equals(ordered.getState()) ? RunState.RUNNING : RunState.INTERRUPTED;
			run.at = ordered.getAt();
			run.status = ordered.getStatus();
			run.waiting = ordered.getWaiting();
		}
		return run;
	}

	private String cannotRun(Job job) {
		if (!active) {
			return HoStoreJobRefusal.STORE_INACTIVE;
		}
		if (job.enabled == null) {
			return HoStoreJobRefusal.JOB_ABSENT;
		}
		if (!online) {
			return HoStoreJobRefusal.OFFLINE;
		}
		if (!job.enabled || job.enabledOrder != null && job.enabledOrder.state == OrderState.WAITING
				&& "false".equals(job.enabledOrder.value)) {
			return HoStoreJobRefusal.JOB_OFF;
		}
		return job.run != null && (job.run.state == RunState.WAITING || job.run.state == RunState.RUNNING) ? HoStoreJobRefusal.RUN_ASKED
				: null;
	}

	private static Map<String, Order> orders(Collection<HoStoreJobOrder> rows, StoreSettingsState sent) {
		Map<String, Order> orders = new LinkedHashMap<>();
		for (HoStoreJobOrder row : rows) {
			Order order = new Order();
			order.value = row.getValue();
			order.sentAt = row.getSentAt();
			order.sentBy = row.getSentBy();
			order.state = has(sent.getRefused(), row) ? OrderState.REFUSED : has(sent.getDifferent(), row) ? OrderState.DIFFERENT
					: has(sent.getWaiting(), row) ? OrderState.WAITING : OrderState.APPLIED;
			sent.getRefused().stream().filter(line -> line.getCode().equals(row.getCode())).forEach(line -> {
				order.reason = line.getReason();
				order.message = line.getMessage();
				order.params = line.getParams();
			});
			orders.put(row.getCode(), order);
		}
		return orders;
	}

	private static boolean has(List<StoreSettingsState.Line> lines, HoStoreJobOrder order) {
		return lines.stream().anyMatch(line -> line.getCode().equals(order.getCode()));
	}

	/** The job of this store as it told it; null: it has none. */
	Job present(ErpSyncJobType type) {
		return jobs.stream().filter(job -> job.job == type && job.enabled != null).findFirst().orElse(null);
	}

	/** The last order of a value (StoreJobOrder's code); null: never sent. */
	Order order(ErpSyncJobType type, boolean schedule) {
		return jobs.stream().filter(job -> job.job == type).findFirst().map(job -> schedule ? job.scheduleOrder : job.enabledOrder)
				.orElse(null);
	}

	private static HeadOfficeHeartbeatDTO.StoreJobs read(String text) {
		try {
			return MAPPER.readValue(text, HeadOfficeHeartbeatDTO.StoreJobs.class);
		} catch (JsonProcessingException e) {
			throw new IllegalStateException(e); // read once already, by StoreSettingsState
		}
	}

	private static Map<String, Long> counts(String text) {
		try {
			return text == null ? new LinkedHashMap<>() : MAPPER.readValue(text, COUNTS);
		} catch (JsonProcessingException e) {
			return new LinkedHashMap<>();
		}
	}
}
