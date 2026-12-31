package com.digithink.zsretail.core.erp.scheduler;

import java.time.LocalDateTime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.erp.model.ErpSyncJob;
import com.digithink.zsretail.core.erp.service.ErpSyncJobRunner;
import com.digithink.zsretail.core.erp.service.ErpSyncJobService;
import com.digithink.zsretail.erp.api.ErpSyncWarningException;

import lombok.RequiredArgsConstructor;

/**
 * Runs the ERP jobs that are on and due, one after the other. 3.14.0: each job is read again just before its turn: the jobs before
 * it may have run for minutes, and one turned off, or planned again, meanwhile does not run in this pass.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(
	    name = "erp.sync.enabled",
	    havingValue = "true",
	    matchIfMissing = false
	)
public class ErpSyncScheduler {

	private static final Logger LOGGER = LoggerFactory.getLogger(ErpSyncScheduler.class);

	private final ErpSyncJobService jobService;
	private final ErpSyncJobRunner jobRunner;

	@Scheduled(fixedDelayString = "${erp.sync.scheduler.delay:60000}")
	public void pollJobs() {
		for (ErpSyncJob listed : jobService.findEnabledJobs()) {
			ErpSyncJob job = jobService.findById(listed.getId()).orElse(null);
			if (job == null || !Boolean.TRUE.equals(job.getEnabled())) {
				continue;
			}
			LocalDateTime now = LocalDateTime.now();
			if (job.getNextRunAt() == null) {
				jobService.planFirstRun(job.getId(), now);
			} else if (!job.getNextRunAt().isAfter(now)) {
				runJob(job);
			}
		}
	}

	private void runJob(ErpSyncJob job) {
		String statusMessage = "SUCCESS";
		try {
			jobRunner.run(job);
		} catch (ErpSyncWarningException warning) {
			statusMessage = "WARNING: " + warning.getMessage();
			LOGGER.warn("ERP sync job {} skipped: {}", job.getJobType(), warning.getMessage());
		} catch (Exception ex) {
			statusMessage = "ERROR: " + ex.getMessage();
			LOGGER.error("ERP sync job {} failed: {}", job.getJobType(), ex.getMessage(), ex);
		}
		// The next run counts from the end of this one
		jobService.finished(job.getId(), statusMessage, LocalDateTime.now());
	}
}
