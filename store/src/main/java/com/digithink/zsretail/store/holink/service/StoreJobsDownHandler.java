package com.digithink.zsretail.store.holink.service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

import javax.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.erp.enumeration.ErpSyncJobType;
import com.digithink.zsretail.core.erp.model.ErpSyncJob;
import com.digithink.zsretail.core.erp.repository.ErpSyncJobRepository;
import com.digithink.zsretail.core.erp.service.ErpExportJob;
import com.digithink.zsretail.core.erp.service.ErpJobRuns;
import com.digithink.zsretail.core.erp.service.ErpSyncJobService;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO.OrderedRun;
import com.digithink.zsretail.core.link.dto.StoreSettingDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.storejob.StoreJobOrder;
import com.digithink.zsretail.core.storejob.StoreJobRefusal;
import com.digithink.zsretail.store.holink.dto.DownApplyResult;
import com.digithink.zsretail.store.holink.repository.DownCursorRepository;
import com.digithink.zsretail.store.holink.repository.DownRecordRepository;
import com.digithink.zsretail.store.holink.scheduler.HeartbeatJob;
import com.digithink.zsretail.store.holink.scheduler.LinkJobScheduler;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 3.14.0: the store side of its ERP jobs seen and changed from the head office (docs/modules/store-jobs.md), on
 * {@link SentValuesDownHandler}: an order is a value ({@link StoreJobOrder}), each in its transaction, through the locked change of the
 * store's own page (ErpSyncJobService). What the store tells: each job on or off, its schedule, its last run; and, with every heartbeat,
 * how many documents each export would send. A head office that does not ask for the jobs (switch off, or older): nothing told, read or
 * counted.
 * <p>
 * An order to run a job now (EXPORT_TICKETS.run) is the store's own "Run now" ({@link ErpJobRuns}: never twice at the same time), in a
 * thread of its own: the link goes on during a long run. "Running" is written before it starts, so an order is run once whatever happens:
 * received again, nothing; the store stopped before its end, interrupted. Both ends are told at once, not with the next heartbeat.
 */
@Component
@ConditionalOnInstallation(Installation.LINKED_TO_HEAD_OFFICE)
public class StoreJobsDownHandler extends SentValuesDownHandler {

	private static final Logger log = LoggerFactory.getLogger(StoreJobsDownHandler.class);
	/** Of an ordered run's status as it is told: its message, longer than erp_sync_job.last_status. */
	private static final int STATUS_LENGTH = 500;

	private final ErpSyncJobRepository jobs;
	private final ErpSyncJobService service;
	private final ObjectProvider<ErpExportJob> exports;
	private final ApplicationModeService mode;
	private final boolean schedulerOn;
	private final ErpJobRuns runs;
	/** Looked up at the call: the link's scheduler has the heartbeat, which has this handler. */
	private final ObjectProvider<LinkJobScheduler> link;
	private final ObjectProvider<HeartbeatJob> heartbeats;
	/** One thread per ordered run; there is at most one run per job. */
	private final ExecutorService threads = Executors.newCachedThreadPool(run -> {
		Thread thread = new Thread(run, "erp-ordered-run");
		thread.setDaemon(true);
		return thread;
	});
	/** Code to the revision of the order this application is running now. Written "running" and not here: the store stopped meanwhile. */
	private final Map<String, Long> started = new ConcurrentHashMap<>();
	/** An order was handled and the head office was not told yet. */
	private volatile boolean handled;

	public StoreJobsDownHandler(ErpSyncJobRepository jobs, ErpSyncJobService service, ObjectProvider<ErpExportJob> exports,
			ApplicationModeService mode, @Value("${erp.sync.enabled:false}") boolean schedulerOn, ErpJobRuns runs,
			ObjectProvider<LinkJobScheduler> link, ObjectProvider<HeartbeatJob> heartbeats, DownRecordLog records,
			DownRecordRepository recordRows, DownCursorRepository cursors, PlatformTransactionManager transactions) {
		super(records, recordRows, cursors, transactions);
		this.jobs = jobs;
		this.service = service;
		this.exports = exports;
		this.mode = mode;
		this.schedulerOn = schedulerOn;
		this.runs = runs;
		this.link = link;
		this.heartbeats = heartbeats;
	}

	@PreDestroy
	void stop() {
		threads.shutdownNow();
	}

	@Override
	public DataDomain getDomain() {
		return DataDomain.STORE_JOBS;
	}

	@Override
	boolean known(String code) {
		try {
			StoreJobOrder.read(code, StoreJobOrder.isSchedule(code) ? "0 0 * * * *" : StoreJobOrder.isRun(code) ? StoreJobOrder.NOW : "true");
			return true;
		} catch (StoreJobRefusal e) {
			return false;
		}
	}

	// ─── What is told ────────────────────────────────────────────────

	/** The jobs of this store; none without an ERP, whatever its table still holds. */
	/** As its own page shows them: without those its connector does nothing for. */
	private List<ErpSyncJob> present() {
		return !mode.hasErp() ? Collections.emptyList() : jobs.findAll().stream().filter(job -> !mode.ignoresErpJob(job.getJobType()))
				.collect(Collectors.toList());
	}

	@Override
	Map<String, String> values() {
		return values(present());
	}

	private static Map<String, String> values(List<ErpSyncJob> present) {
		Map<String, String> values = new TreeMap<>();
		for (ErpSyncJob job : present) {
			values.put(StoreJobOrder.enabledCode(job.getJobType()), String.valueOf(Boolean.TRUE.equals(job.getEnabled())));
			values.put(StoreJobOrder.scheduleCode(job.getJobType()), job.getCronExpression());
		}
		return values;
	}

	@Override
	HeadOfficeHeartbeatDTO.StoreSettings describe() {
		List<ErpSyncJob> present = present();
		HeadOfficeHeartbeatDTO.StoreJobs told = new HeadOfficeHeartbeatDTO.StoreJobs();
		told.setValues(values(present));
		told.setErp(mode.hasErp());
		told.setSchedulerOn(schedulerOn);
		Map<String, HeadOfficeHeartbeatDTO.JobRun> runs = new TreeMap<>();
		for (ErpSyncJob job : present) {
			if (job.getLastRunAt() != null) {
				runs.put(job.getJobType().name(), new HeadOfficeHeartbeatDTO.JobRun(
						job.getLastRunAt().truncatedTo(ChronoUnit.SECONDS).toString(), job.getLastStatus()));
			}
		}
		told.setRuns(runs);
		Map<String, OrderedRun> ordered = ordered();
		told.setOrdered(ordered.isEmpty() ? null : ordered);
		return told;
	}

	/** Job to the last run the head office asked for. */
	private Map<String, OrderedRun> ordered() {
		// Before the rows: a run that ends between the two is written done, never told interrupted
		Map<String, Long> running = new HashMap<>(started);
		Map<String, OrderedRun> ordered = new TreeMap<>();
		runs().forEach((code, run) -> {
			Long now = running.get(code);
			if (OrderedRun.RUNNING.equals(run.getState()) && (now == null || now != run.getRevision())) {
				run.setState(OrderedRun.INTERRUPTED);
			}
			ordered.put(StoreJobOrder.read(code, StoreJobOrder.NOW).getJob().name(), run);
		});
		return ordered;
	}

	/**
	 * For the heartbeat: the jobs when the head office does not know them as they are (their mark), and the documents waiting each
	 * time; null when this head office does not ask for them.
	 */
	public HeadOfficeHeartbeatDTO.StoreJobs heartbeat() {
		if (!asked()) {
			return null;
		}
		HeadOfficeHeartbeatDTO.StoreJobs told = (HeadOfficeHeartbeatDTO.StoreJobs) report();
		if (told == null) {
			told = new HeadOfficeHeartbeatDTO.StoreJobs(); // no mark: the head office keeps the jobs it has
		}
		told.setWaiting(waiting());
		return told;
	}

	/** The documents each export of this store would send now; one that cannot be counted is left out, never an error. */
	private Map<String, Long> waiting() {
		Map<String, Long> waiting = new TreeMap<>();
		if (mode.hasErp()) {
			for (ErpExportJob export : exports) {
				Long count = count(export);
				if (count != null) {
					waiting.put(export.jobType().name(), count);
				}
			}
		}
		return waiting;
	}

	private static Long count(ErpExportJob export) {
		try {
			return export.waiting();
		} catch (RuntimeException e) {
			log.debug("Head office link: the documents waiting for {} not counted: {}", export.jobType(), e.toString());
			return null;
		}
	}

	/** Only after an order (the end of an ordered run: {@link #tellNow}): a job runs every few minutes, its last run goes with the next one. */
	@Override
	public boolean tellSoon() {
		boolean soon = handled;
		handled = false;
		return soon;
	}

	// ─── What is received ────────────────────────────────────────────

	/**
	 * A schedule before the on or off that came with it: a job turned on never runs with its old one; a run last, with both. Throws at the
	 * end when one could not be written (the database): the page is pulled again, the others are not done twice. {@code removed}: a run
	 * the head office no longer gives, expired.
	 */
	@Override
	public synchronized DownApplyResult apply(List<JsonNode> page, List<String> removed) {
		DownApplyResult result = DownApplyResult.none();
		List<StoreSettingDTO> orders = new ArrayList<>();
		page.forEach(record -> orders.add(read(record)));
		orders.sort(Comparator.comparing(order -> StoreJobOrder.isSchedule(order.getCode()) ? 0 : StoreJobOrder.isRun(order.getCode()) ? 2 : 1));
		removed.forEach(failed::remove);
		RuntimeException technical = null;
		for (StoreSettingDTO order : orders) {
			try {
				one(order, result);
				failed.remove(order.getCode());
			} catch (RuntimeException e) {
				if (failed(order.getCode())) { // once while it stays
					handled = true;
					log.error("Head office link: the order {} of the head office could not be written; tried again at each heartbeat",
							order.getCode(), e);
				}
				technical = e;
			}
		}
		if (technical != null) {
			throw technical;
		}
		return result;
	}

	private void one(StoreSettingDTO order, DownApplyResult result) {
		if (handled(order)) {
			result.addUnchanged();
			return;
		}
		String value = order.getValue() == null ? "" : order.getValue().trim();
		boolean run = StoreJobOrder.isRun(order.getCode());
		try {
			boolean changed = run || Boolean.TRUE.equals(transactions.execute(status -> {
				track(order, value, null);
				return changed(StoreJobOrder.read(order.getCode(), value), order);
			}));
			if (run) {
				start(StoreJobOrder.read(order.getCode(), value), order);
				result.addApplied();
			} else if (changed) {
				log.info("Head office link: the ERP job {} is now '{}', sent by the head office", order.getCode(), value);
				result.addApplied();
			} else {
				result.addUnchanged();
			}
		} catch (StoreJobRefusal e) {
			transactions.executeWithoutResult(status -> track(order, value, e));
			log.warn("Head office link: the order {} = '{}' of the head office refused, the store keeps its own ({})", order.getCode(),
					value, e.getMessage());
			result.addError(order.getCode(), e.getMessage());
		}
		handled = true;
	}

	/** {@link StoreJobRefusal}: this store does not have it. */
	private ErpSyncJob job(StoreJobOrder order, StoreSettingDTO received) {
		String name = order.getJob().name();
		if (!mode.hasErp()) {
			throw new StoreJobRefusal(StoreJobRefusal.NO_ERP, "This store has no ERP.", name, received.getValue());
		}
		return jobs.findByJobType(order.getJob()).filter(job -> !mode.ignoresErpJob(job.getJobType())).orElseThrow(() -> new StoreJobRefusal(StoreJobRefusal.JOB_ABSENT,
				"This store has no ERP job " + name + ".", name, received.getValue()));
	}

	/**
	 * One run, started in its own thread once "running" is written. {@link StoreJobRefusal}: nothing started. No comparison of the two
	 * clocks here: the head office gives no order older than 15 minutes of its own clock, and a database made again has every job off.
	 */
	private void start(StoreJobOrder order, StoreSettingDTO received) {
		String name = order.getJob().name();
		ErpJobRuns.Turn turn = runs.take(job(order, received).getId());
		if (turn == null) {
			throw new StoreJobRefusal(StoreJobRefusal.ALREADY_RUNNING, "The ERP job " + name + " is already running.", name,
					received.getValue());
		}
		boolean handedOver = false;
		try {
			if (!turn.job().filter(job -> Boolean.TRUE.equals(job.getEnabled())).isPresent()) {
				throw new StoreJobRefusal(StoreJobRefusal.JOB_OFF, "The ERP job " + name + " is off in this store.", name,
						received.getValue());
			}
			started.put(received.getCode(), received.getRevision());
			OrderedRun running = new OrderedRun();
			running.setRevision(received.getRevision());
			running.setState(OrderedRun.RUNNING);
			transactions.executeWithoutResult(status -> trackRun(received, running));
			threads.execute(() -> run(turn, order.getJob(), received));
			handedOver = true;
			log.info("Head office link: the ERP job {} runs now, asked by the head office", name);
		} finally {
			if (!handedOver) {
				started.remove(received.getCode());
				turn.close();
			}
		}
	}

	/** In its own thread: the run, the documents still waiting, the result written, then told at once. */
	private void run(ErpJobRuns.Turn turn, ErpSyncJobType type, StoreSettingDTO received) {
		OrderedRun done = new OrderedRun();
		done.setRevision(received.getRevision());
		done.setState(OrderedRun.DONE);
		try {
			try {
				done.setStatus(turn.job().map(turn::run).orElse("ERROR: the job is no longer in this store"));
			} catch (RuntimeException e) {
				done.setStatus("ERROR: " + e.getMessage());
				log.error("Head office link: the end of the ERP job {} asked by the head office was not written", type, e);
			} finally {
				turn.close();
			}
			if (done.getStatus().length() > STATUS_LENGTH) { // an ERP may answer a whole page
				done.setStatus(done.getStatus().substring(0, STATUS_LENGTH));
			}
			done.setAt(LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString());
			for (ErpExportJob export : exports) {
				if (export.jobType() == type) {
					done.setWaiting(count(export));
				}
			}
			finished(received, done);
		} catch (RuntimeException e) { // it is then told as interrupted
			log.error("Head office link: the result of the ERP job {} asked by the head office was not written", type, e);
		} finally {
			started.remove(received.getCode(), received.getRevision());
			tellNow();
		}
	}

	/** Never over a later order of the same job, refused meanwhile because this one was running. */
	private synchronized void finished(StoreSettingDTO received, OrderedRun done) {
		transactions.executeWithoutResult(status -> {
			OrderedRun last = runs().get(received.getCode());
			if (last != null && last.getRevision() == received.getRevision()) {
				trackRun(received, done);
			}
		});
	}

	/** A heartbeat on the link's own thread, now (at most one early one a minute); never an error: the next one tells it. */
	private void tellNow() {
		try {
			LinkJobScheduler scheduler = link.getIfAvailable();
			HeartbeatJob heartbeat = heartbeats.getIfAvailable();
			if (scheduler != null && heartbeat != null) {
				scheduler.runSoon(heartbeat, Duration.ZERO);
			}
		} catch (RuntimeException e) { // the application stops
			log.debug("Head office link: the end of an ordered run is told with the next heartbeat ({})", e.toString());
		}
	}

	/** Whether the job changed. {@link StoreJobRefusal}: nothing written. */
	private boolean changed(StoreJobOrder order, StoreSettingDTO received) {
		String name = order.getJob().name();
		String value = received.getValue();
		ErpSyncJob job = job(order, received);
		if (job.getCreatedAt() != null && received.getRevision() < job.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant()
				.toEpochMilli()) {
			throw new StoreJobRefusal(StoreJobRefusal.NEW_DATABASE, "This order was made before the database of this store: send it"
					+ " again if it is still wanted.", name, value);
		}
		return service.changeByHeadOffice(job.getId(), order.getSchedule(), order.getEnabled()).orElse(false);
	}
}
