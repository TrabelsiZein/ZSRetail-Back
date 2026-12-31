package com.digithink.zsretail.store.holink.service;

import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.erp.model.ErpSyncJob;
import com.digithink.zsretail.core.erp.repository.ErpSyncJobRepository;
import com.digithink.zsretail.core.erp.service.ErpExportJob;
import com.digithink.zsretail.core.erp.service.ErpSyncJobService;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.link.dto.StoreSettingDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.storejob.StoreJobOrder;
import com.digithink.zsretail.core.storejob.StoreJobRefusal;
import com.digithink.zsretail.store.holink.dto.DownApplyResult;
import com.digithink.zsretail.store.holink.repository.DownCursorRepository;
import com.digithink.zsretail.store.holink.repository.DownRecordRepository;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 3.14.0: the store side of its ERP jobs seen and changed from the head office (docs/modules/store-jobs.md), on
 * {@link SentValuesDownHandler}: an order is a value ({@link StoreJobOrder}), each in its transaction, through the locked change of the
 * store's own page (ErpSyncJobService). What the store tells: each job on or off, its schedule, its last run; and, with every heartbeat,
 * how many documents each export would send. A head office that does not ask for the jobs (switch off, or older): nothing told, read or
 * counted.
 */
@Component
@ConditionalOnInstallation(Installation.LINKED_TO_HEAD_OFFICE)
public class StoreJobsDownHandler extends SentValuesDownHandler {

	private static final Logger log = LoggerFactory.getLogger(StoreJobsDownHandler.class);

	private final ErpSyncJobRepository jobs;
	private final ErpSyncJobService service;
	private final ObjectProvider<ErpExportJob> exports;
	private final ApplicationModeService mode;
	private final boolean schedulerOn;
	/** An order was handled and the head office was not told yet. */
	private volatile boolean handled;

	public StoreJobsDownHandler(ErpSyncJobRepository jobs, ErpSyncJobService service, ObjectProvider<ErpExportJob> exports,
			ApplicationModeService mode, @Value("${erp.sync.enabled:false}") boolean schedulerOn, DownRecordLog records,
			DownRecordRepository recordRows, DownCursorRepository cursors, PlatformTransactionManager transactions) {
		super(records, recordRows, cursors, transactions);
		this.jobs = jobs;
		this.service = service;
		this.exports = exports;
		this.mode = mode;
		this.schedulerOn = schedulerOn;
	}

	@Override
	public DataDomain getDomain() {
		return DataDomain.STORE_JOBS;
	}

	@Override
	boolean known(String code) {
		try {
			StoreJobOrder.read(code, StoreJobOrder.isSchedule(code) ? "0 0 * * * *" : "true");
			return true;
		} catch (StoreJobRefusal e) {
			return false;
		}
	}

	// ─── What is told ────────────────────────────────────────────────

	/** The jobs of this store; none without an ERP, whatever its table still holds. */
	private List<ErpSyncJob> present() {
		return mode.hasErp() ? jobs.findAll() : Collections.emptyList();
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
		return told;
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
				try {
					waiting.put(export.jobType().name(), export.waiting());
				} catch (RuntimeException e) {
					log.debug("Head office link: the documents waiting for {} not counted: {}", export.jobType(), e.toString());
				}
			}
		}
		return waiting;
	}

	/** Only after an order: a job runs every few minutes, and its last run goes with the next heartbeat. */
	@Override
	public boolean tellSoon() {
		boolean soon = handled;
		handled = false;
		return soon;
	}

	// ─── What is received ────────────────────────────────────────────

	/**
	 * A schedule before the on or off that came with it: a job turned on never runs with its old one. Throws at the end when one could
	 * not be written (the database): the page is pulled again, the others are not done twice.
	 */
	@Override
	public synchronized DownApplyResult apply(List<JsonNode> page, List<String> removed) {
		DownApplyResult result = DownApplyResult.none();
		List<StoreSettingDTO> orders = new ArrayList<>();
		page.forEach(record -> orders.add(read(record)));
		orders.sort(Comparator.comparing(order -> !StoreJobOrder.isSchedule(order.getCode())));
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
		try {
			boolean changed = Boolean.TRUE.equals(transactions.execute(status -> {
				track(order, value, null);
				return changed(StoreJobOrder.read(order.getCode(), value), order);
			}));
			if (changed) {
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

	/** Whether the job changed. {@link StoreJobRefusal}: nothing written. */
	private boolean changed(StoreJobOrder order, StoreSettingDTO received) {
		String name = order.getJob().name();
		String value = received.getValue();
		if (!mode.hasErp()) {
			throw new StoreJobRefusal(StoreJobRefusal.NO_ERP, "This store has no ERP.", name, value);
		}
		ErpSyncJob job = jobs.findByJobType(order.getJob()).orElseThrow(() -> new StoreJobRefusal(StoreJobRefusal.JOB_ABSENT,
				"This store has no ERP job " + name + ".", name, value));
		if (job.getCreatedAt() != null && received.getRevision() < job.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant()
				.toEpochMilli()) {
			throw new StoreJobRefusal(StoreJobRefusal.NEW_DATABASE, "This order was made before the database of this store: send it"
					+ " again if it is still wanted.", name, value);
		}
		return service.changeByHeadOffice(job.getId(), order.getSchedule(), order.getEnabled()).orElse(false);
	}
}
