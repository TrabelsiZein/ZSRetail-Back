package com.digithink.zsretail.core.erp.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import javax.persistence.EntityManager;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.erp.model.ErpSyncJob;
import com.digithink.zsretail.core.erp.repository.ErpSyncJobRepository;
import com.digithink.zsretail.core.erp.util.JobSchedule;
import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.repository._BaseRepository;
import com.digithink.zsretail.core.service.PromotionService;
import com.digithink.zsretail.core.service._BaseService;

import lombok.RequiredArgsConstructor;

/**
 * The ERP jobs of this installation. 3.14.0: what a run writes and what a person changes never overwrite each other: each takes
 * the job's row locked and as it is in the table at that moment, never the one read before the run (an import takes minutes).
 */
@Service
@RequiredArgsConstructor
public class ErpSyncJobService extends _BaseService<ErpSyncJob, Long> {

	/** Length of erp_sync_job.last_status (ErpSyncJob.lastStatus). */
	static final int LAST_STATUS_LENGTH = 100;

	private static final String SYSTEM = "System";

	private final ErpSyncJobRepository jobRepository;
	private final EntityManager entityManager;
	private final AdminEvents events;
	/** A field, so the constructor stays as it is; null in the tests that build the service by hand: every job. */
	@Autowired(required = false)
	private ApplicationModeService mode;

	@Override
	protected _BaseRepository<ErpSyncJob, Long> getRepository() {
		return jobRepository;
	}

	/** The jobs to run by themselves. 3.14.0: without those the connector does nothing for, which nobody can turn off any more. */
	public List<ErpSyncJob> findEnabledJobs() {
		return done(jobRepository.findByEnabledTrueOrderByJobTypeAsc());
	}

	/** 3.14.0: the jobs to show: without those the connector does nothing for ({@link ApplicationModeService#ignoresErpJob}). */
	public List<ErpSyncJob> findShownJobs() {
		return done(jobRepository.findAll());
	}

	private List<ErpSyncJob> done(List<ErpSyncJob> jobs) {
		return jobs.stream().filter(job -> mode == null || !mode.ignoresErpJob(job.getJobType())).collect(Collectors.toList());
	}

	/**
	 * After a run, scheduled or "run now": its end, its status, and the next run counted from its end with the schedule and the
	 * on/off the job has now. Off: no next run. Empty when the job no longer exists.
	 */
	@Transactional
	public Optional<ErpSyncJob> finished(Long jobId, String status, LocalDateTime end) {
		return locked(jobId).map(job -> {
			job.setLastRunAt(end);
			// Cut to the column: a longer status ("ERROR: " + a long message) failed the save (SQL Server 2628), so the
			// status was lost and the other due jobs of that cycle were skipped
			job.setLastStatus(status != null && status.length() > LAST_STATUS_LENGTH ? status.substring(0, LAST_STATUS_LENGTH)
					: status);
			job.setNextRunAt(nextRun(job, end));
			return saved(job, SYSTEM);
		});
	}

	/** The first run of a job that is on and has none planned (as created). */
	@Transactional
	public void planFirstRun(Long jobId, LocalDateTime now) {
		locked(jobId).filter(job -> isOn(job) && job.getNextRunAt() == null).ifPresent(job -> {
			job.setNextRunAt(nextRun(job, now));
			saved(job, SYSTEM);
		});
	}

	/**
	 * A change made in this installation, by the logged user; null: this value stays. The next run is planned from now, never run
	 * at once. One event for each value that changes (ERP_JOB_CHANGED). Empty when there is no such job.
	 */
	@Transactional
	public Optional<ErpSyncJob> change(Long jobId, String description, String cronExpression, Boolean enabled) {
		return locked(jobId).map(job -> {
			if (description != null) {
				job.setDescription(description);
			}
			return changed(job, cronExpression, enabled, currentUserProvider.getCurrentUserName(), false);
		});
	}

	/**
	 * The same change, sent by the head office: its event says so. False when the job already has these values: nothing is written, its
	 * next run stays. Empty when there is no such job.
	 */
	@Transactional
	public Optional<Boolean> changeByHeadOffice(Long jobId, String cronExpression, Boolean enabled) {
		return locked(jobId).map(job -> {
			if ((cronExpression == null || JobSchedule.same(job.getCronExpression(), cronExpression))
					&& (enabled == null || enabled == isOn(job))) {
				return false;
			}
			changed(job, cronExpression, enabled, PromotionService.HEAD_OFFICE_USER, true);
			return true;
		});
	}

	private ErpSyncJob changed(ErpSyncJob job, String cronExpression, Boolean enabled, String user, boolean byHeadOffice) {
		boolean wasOn = isOn(job);
		String before = job.getCronExpression();
		if (cronExpression != null) {
			job.setCronExpression(cronExpression);
		}
		if (enabled != null) {
			job.setEnabled(enabled);
		}
		if (cronExpression != null || enabled != null) {
			job.setNextRunAt(nextRun(job, LocalDateTime.now()));
		}
		ErpSyncJob saved = saved(job, user);
		events.erpJobSwitched(job.getJobType(), wasOn, isOn(job), byHeadOffice);
		events.erpJobPlanned(job.getJobType(), before, job.getCronExpression(), byHeadOffice);
		return saved;
	}

	/** The row locked until the transaction ends, then read again: the request may have loaded the job before the run. */
	private Optional<ErpSyncJob> locked(Long jobId) {
		Optional<ErpSyncJob> job = jobRepository.findByIdForUpdate(jobId);
		job.ifPresent(entityManager::refresh);
		return job;
	}

	private ErpSyncJob saved(ErpSyncJob job, String user) {
		job.setUpdatedAt(LocalDateTime.now());
		job.setUpdatedBy(user);
		return jobRepository.save(job);
	}

	private static LocalDateTime nextRun(ErpSyncJob job, LocalDateTime reference) {
		return isOn(job) ? JobSchedule.next(job.getCronExpression(), reference) : null;
	}

	private static boolean isOn(ErpSyncJob job) {
		return Boolean.TRUE.equals(job.getEnabled());
	}
}
