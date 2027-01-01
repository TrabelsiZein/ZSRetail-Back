package com.digithink.zsretail.core.erp.scheduler;

import java.time.LocalDateTime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.erp.model.ErpSyncJob;
import com.digithink.zsretail.core.erp.service.ErpJobRuns;
import com.digithink.zsretail.core.erp.service.ErpSyncJobService;

import lombok.RequiredArgsConstructor;

/**
 * Runs the ERP jobs that are on and due, one after the other. 3.14.0: each job is read again just before its turn: the jobs before
 * it may have run for minutes, and one turned off, or planned again, meanwhile does not run in this pass. One already running (its
 * page's button, an order of the head office; {@link ErpJobRuns}) is left as it is: that run plans the next one at its end.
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
	private final ErpJobRuns runs;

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
			} else if (due(job, now)) {
				runJob(job);
			}
		}
	}

	private static boolean due(ErpSyncJob job, LocalDateTime now) {
		return Boolean.TRUE.equals(job.getEnabled()) && job.getNextRunAt() != null && !job.getNextRunAt().isAfter(now);
	}

	private void runJob(ErpSyncJob found) {
		try (ErpJobRuns.Turn turn = runs.take(found.getId())) {
			if (turn == null) {
				LOGGER.info("ERP sync job {} is already running: nothing done, looked at again at the next pass", found.getJobType());
				return;
			}
			// Read again: a run that ended between the two has planned the next one
			turn.job().filter(job -> due(job, LocalDateTime.now())).ifPresent(turn::run);
		}
	}
}
