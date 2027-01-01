package com.digithink.zsretail.core.erp.service;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.erp.model.ErpSyncJob;
import com.digithink.zsretail.erp.api.ErpSyncWarningException;

import lombok.RequiredArgsConstructor;

/**
 * 3.14.0: one run of an ERP job at a time, whoever asks for it: the schedule, "Run now" of this installation's page, an order of the
 * head office. Two runs of an export together read the same documents and may send them twice. One installation is one application (one
 * JVM): a guard in memory is enough, and a stop lets every job go.
 * <p>
 * The turn is taken first; the job is read after it (the run before may just have written its next run), and the turn is let go only once
 * the end of the run is saved: <code>try (Turn turn = runs.take(id)) { if (turn == null) busy; else ... turn.job() ... }</code>.
 */
@Service
@RequiredArgsConstructor
public class ErpJobRuns {

	private static final Logger LOGGER = LoggerFactory.getLogger(ErpJobRuns.class);

	/** The code of "Run now" refused: the job is already running. */
	public static final String JOB_RUNNING = "JOB_RUNNING";

	private final ErpSyncJobRunner runner;
	private final ErpSyncJobService jobs;

	private final Set<Long> running = ConcurrentHashMap.newKeySet();

	/** Never waits: null when the job is already running. Not tied to a thread: taken in one, it may be closed in another. */
	public Turn take(Long jobId) {
		return running.add(jobId) ? new Turn(jobId) : null;
	}

	public final class Turn implements AutoCloseable {

		private final Long jobId;
		private final AtomicBoolean closed = new AtomicBoolean();

		private Turn(Long jobId) {
			this.jobId = jobId;
		}

		/** The job as it is now. */
		public Optional<ErpSyncJob> job() {
			return jobs.findById(jobId);
		}

		/** One run, its end and its status saved, the next run counted from its end. Its status: SUCCESS, "WARNING: ...", "ERROR: ...". */
		public String run(ErpSyncJob job) {
			String status = "SUCCESS";
			try {
				runner.run(job);
			} catch (ErpSyncWarningException warning) {
				status = "WARNING: " + warning.getMessage();
				LOGGER.warn("ERP sync job {} skipped: {}", job.getJobType(), warning.getMessage());
			} catch (Exception ex) {
				status = "ERROR: " + ex.getMessage();
				LOGGER.error("ERP sync job {} failed: {}", job.getJobType(), ex.getMessage(), ex);
			}
			jobs.finished(jobId, status, LocalDateTime.now());
			return status;
		}

		/** Once only: closed twice, it never lets go the turn of the run after it. */
		@Override
		public void close() {
			if (closed.compareAndSet(false, true)) {
				running.remove(jobId);
			}
		}
	}
}
