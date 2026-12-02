package com.digithink.zsretail.store.holink.scheduler;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

import javax.annotation.PreDestroy;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TriggerContext;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.store.holink.dto.LinkJobDTO;
import com.digithink.zsretail.store.holink.dto.LinkJobRun;
import com.digithink.zsretail.store.holink.service.LinkExchangeLog;
import com.digithink.zsretail.store.holink.service.LinkJobService;
import com.digithink.zsretail.store.holink.service.SalesCopyFinder;

import lombok.extern.log4j.Log4j2;

/**
 * Runs the jobs of the head office link (task 2.6) on one thread, ho-link-1: the jobs never run at the same time, and
 * only this thread calls the head office; no request, sale or session waits for it. Each job: first run after its
 * first delay, then its frequency (saved or default, read at each run) after the end of the previous run (a "Run now"
 * included), or {@link #CATCH_UP_DELAY} while it has more to do, or (3.1.0) {@link #RETRY_DELAY} after a failure on a
 * timeout or an I/O error, at most {@link #MAX_RETRIES} times in a row. Each run is recorded (last run, result, message, duration) and the
 * exchange log is purged when due.
 * <p>
 * The thread pool is deliberately not a bean: a TaskScheduler bean would replace Spring Boot's default one, and the
 * existing {@code @Scheduled} jobs (ERP) would move onto it.
 */
@Component
@ConditionalOnInstallation(Installation.LINKED_TO_HEAD_OFFICE)
@Log4j2
public class LinkJobScheduler {

	static final Duration CATCH_UP_DELAY = Duration.ofSeconds(5);

	/** 3.1.0: the next run after a failure worth a retry (a timeout or an I/O error, {@link LinkJobRun#isRetryable}). */
	static final Duration RETRY_DELAY = Duration.ofSeconds(10);

	/** 3.1.0: retries after consecutive retryable failures; the next failure goes back to the frequency. */
	static final int MAX_RETRIES = 3;

	/** 3.6.0, U2: the shortest gap between two early runs of a job ({@link #runSoon}): one a minute at most. */
	public static final Duration EARLY_RUN_SPACING = Duration.ofSeconds(60);

	/** Longest wait of "Run now": a run in progress plus its own. */
	static final Duration RUN_NOW_TIMEOUT = Duration.ofSeconds(30);

	private final List<LinkJob> jobs;
	private final LinkJobService jobService;
	private final LinkExchangeLog exchangeLog;

	private final Map<String, Boolean> catchingUp = new ConcurrentHashMap<>();
	/** 3.1.0: consecutive retryable failures per job; absent after any other run. */
	private final Map<String, Integer> failures = new ConcurrentHashMap<>();
	/** 3.1.0: the next run is a retry ({@link #RETRY_DELAY}). */
	private final Map<String, Boolean> retrying = new ConcurrentHashMap<>();
	private final Map<String, ScheduledFuture<?>> futures = new ConcurrentHashMap<>();
	/** 3.6.0, U2: the early runs of each job ({@link #runSoon}). */
	private final Map<String, EarlyRunPlan> earlyPlans = new ConcurrentHashMap<>();
	/** {@link #EARLY_RUN_SPACING}; shorter in the tests. */
	Duration earlySpacing = EARLY_RUN_SPACING;
	private ThreadPoolTaskScheduler taskScheduler;
	private Instant startedAt;

	/** The jobs in their {@code @Order}. */
	public LinkJobScheduler(List<LinkJob> jobs, LinkJobService jobService, LinkExchangeLog exchangeLog) {
		this.jobs = Collections.unmodifiableList(new ArrayList<>(jobs));
		this.jobService = jobService;
		this.exchangeLog = exchangeLog;
	}

	@EventListener(ApplicationReadyEvent.class)
	public synchronized void start() {
		if (taskScheduler != null) {
			return;
		}
		ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
		scheduler.setPoolSize(1);
		scheduler.setThreadNamePrefix("ho-link-");
		scheduler.setDaemon(true);
		scheduler.initialize();
		taskScheduler = scheduler;
		startedAt = Instant.now();
		for (LinkJob job : jobs) {
			schedule(job, startedAt.plus(job.getFirstDelay()));
		}
		log.info("Head office link: jobs on ho-link-1: {}", jobs.stream()
				.map(job -> job.getCode() + " every " + jobService.intervalSeconds(job) + " s").collect(Collectors.joining(", ")));
	}

	@PreDestroy
	public synchronized void stop() {
		if (taskScheduler != null) {
			taskScheduler.shutdown();
			taskScheduler = null;
			futures.clear();
			earlyPlans.clear();
		}
	}

	public List<LinkJob> getJobs() {
		return jobs;
	}

	public Optional<LinkJob> job(String code) {
		return jobs.stream().filter(job -> job.getCode().equalsIgnoreCase(code == null ? "" : code.trim())).findFirst();
	}

	/** First run at {@code firstRun}, then {@link #nextRun}. */
	private void schedule(LinkJob job, Instant firstRun) {
		futures.put(job.getCode(), taskScheduler.schedule(() -> execute(job), context -> nextRun(job, context, firstRun)));
	}

	Date nextRun(LinkJob job, TriggerContext context, Instant firstRun) {
		Date last = context.lastCompletionTime();
		if (last == null) {
			return Date.from(firstRun);
		}
		return new Date(last.getTime() + nextDelay(job).toMillis());
	}

	/**
	 * The retry delay after a retryable failure (at most {@link #MAX_RETRIES} in a row), the catch-up delay while the
	 * job has more to do, otherwise its frequency in force.
	 */
	Duration nextDelay(LinkJob job) {
		if (Boolean.TRUE.equals(retrying.get(job.getCode()))) {
			return RETRY_DELAY;
		}
		if (Boolean.TRUE.equals(catchingUp.get(job.getCode()))) {
			return CATCH_UP_DELAY;
		}
		try {
			return Duration.ofSeconds(jobService.intervalSeconds(job));
		} catch (RuntimeException e) {
			return Duration.ofSeconds(job.getDefaultIntervalSeconds());
		}
	}

	/** One run of a job, recorded. Never throws: a job that throws is recorded as an ERROR run. */
	LinkJobRun execute(LinkJob job) {
		return execute(job, false);
	}

	/** One run of a job, recorded; manual: asked from the Jobs page ({@link LinkJob#runNow()}, 3.3.0). */
	LinkJobRun execute(LinkJob job, boolean manual) {
		LocalDateTime at = LocalDateTime.now();
		long started = System.nanoTime();
		LinkJobRun run;
		try {
			run = manual ? job.runNow() : job.run();
			if (run == null) {
				run = LinkJobRun.error("no result");
			}
		} catch (RuntimeException e) {
			run = LinkJobRun.error("job failed (" + SalesCopyFinder.cause(e) + ")");
			log.warn("Head office link: job {} failed, next run at its usual time ({})", job.getCode(),
					SalesCopyFinder.cause(e));
		}
		catchingUp.put(job.getCode(), run.isRunAgainSoon());
		run = retryOrNot(job, run);
		jobService.recordRun(job.getCode(), run, at, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
		exchangeLog.afterRun(job.getCode(), run.getResult(), LocalDateTime.now()); // step 5: one row when it works again
		exchangeLog.purgeIfDue(LocalDateTime.now());
		return run;
	}

	/**
	 * 3.1.0: after a retryable failure (a timeout or an I/O error), the next run {@link #RETRY_DELAY} later, up to
	 * {@link #MAX_RETRIES} in a row, the message saying so ("retry in 10 s (1/3)"); the failure after them goes back to
	 * the frequency, with one WARN line, and the count starts again. Any other run resets the count (its next run as
	 * before: the catch-up delay or the frequency).
	 */
	private LinkJobRun retryOrNot(LinkJob job, LinkJobRun run) {
		String code = job.getCode();
		if (!run.isRetryable()) {
			failures.remove(code);
			retrying.remove(code);
			return run;
		}
		int failed = failures.merge(code, 1, Integer::sum);
		if (failed <= MAX_RETRIES) {
			retrying.put(code, true);
			return run.withMessage(run.getMessage() + ", retry in " + RETRY_DELAY.getSeconds() + " s (" + failed + "/"
					+ MAX_RETRIES + ")");
		}
		failures.remove(code);
		retrying.remove(code);
		long frequency = nextDelay(job).getSeconds();
		log.warn("Head office link: {} failed {} times in a row, retries stopped; next run at its frequency ({} s): {}",
				code, failed, frequency, run.getMessage());
		return run.withMessage(run.getMessage() + ", " + MAX_RETRIES + " retries failed, next run at the frequency ("
				+ frequency + " s)");
	}

	/**
	 * "Run now": one run of the job on the ho-link thread, queued behind a run in progress, waited for up to
	 * {@link #RUN_NOW_TIMEOUT}. Returns false when the wait ended first or the jobs are not started (no run then from
	 * the request thread). Then, on the ho-link thread even when the wait ended first, the job's next run comes from the
	 * end of this one, as after a scheduled run: {@link #CATCH_UP_DELAY} when it has more to do, else its frequency.
	 */
	public boolean runNow(LinkJob job) {
		ThreadPoolTaskScheduler scheduler;
		synchronized (this) {
			scheduler = taskScheduler;
		}
		if (scheduler == null) {
			return false;
		}
		try {
			scheduler.submit(() -> {
				execute(job, true);
				scheduleFromNow(job);
			}).get(RUN_NOW_TIMEOUT.getSeconds(), TimeUnit.SECONDS);
			return true;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (ExecutionException | TimeoutException | RejectedExecutionException e) {
			log.debug("Head office link: run now of {} did not complete ({})", job.getCode(), e.toString());
		}
		return false;
	}

	/**
	 * 3.6.0, conventions step 6, U2: one run of the job soon, {@code delay} from now at the earliest, without waiting for
	 * its frequency; never blocks and never throws (the caller is a sale, after its commit). Returns false when nothing
	 * could be planned (the jobs not started, or stopped). At most one early run pending per job and two early runs at
	 * least {@link #EARLY_RUN_SPACING} apart; an ask the pending run is too early for gets the next one
	 * ({@link EarlyRunPlan}). The run is an ordinary run of the job on ho-link-1 (recorded, queued behind a run in
	 * progress, its retries on failure), and the job's next scheduled run comes from its end, as after "Run now".
	 */
	public boolean runSoon(LinkJob job, Duration delay) {
		try {
			ThreadPoolTaskScheduler scheduler;
			synchronized (this) {
				scheduler = taskScheduler;
			}
			if (scheduler == null) {
				return false;
			}
			EarlyRunPlan plan = earlyPlans.computeIfAbsent(job.getCode(), code -> new EarlyRunPlan(earlySpacing));
			Instant at = plan.ask(Instant.now().plus(delay));
			return at == null || scheduleEarly(scheduler, job, plan, at);
		} catch (RuntimeException e) {
			log.debug("Head office link: early run of {} not planned ({})", job.getCode(), e.toString());
			return false;
		}
	}

	private boolean scheduleEarly(ThreadPoolTaskScheduler scheduler, LinkJob job, EarlyRunPlan plan, Instant at) {
		try {
			scheduler.schedule(() -> earlyRun(job, plan), Date.from(at));
			return true;
		} catch (RuntimeException e) { // stopped meanwhile: the next ask plans again, the frequency does the job
			plan.notScheduled();
			log.debug("Head office link: early run of {} not scheduled ({})", job.getCode(), e.toString());
			return false;
		}
	}

	/** On ho-link-1: the next early run planned first when an ask waits for it, then the run, then the frequency. */
	void earlyRun(LinkJob job, EarlyRunPlan plan) {
		Instant next = plan.started(Instant.now());
		if (next != null) {
			ThreadPoolTaskScheduler scheduler;
			synchronized (this) {
				scheduler = taskScheduler;
			}
			if (scheduler == null) {
				plan.notScheduled();
			} else {
				scheduleEarly(scheduler, job, plan, next);
			}
		}
		log.info("Head office link: early run of {}{}", job.getCode(), next == null ? ""
				: ", the next one at " + LocalDateTime.ofInstant(next, java.time.ZoneId.systemDefault()).toLocalTime()
						.withNano(0));
		execute(job, false);
		scheduleFromNow(job);
	}

	/** After a frequency change: the next run comes one new frequency from now. */
	public synchronized void reschedule(LinkJob job) {
		catchingUp.remove(job.getCode());
		failures.remove(job.getCode());
		retrying.remove(job.getCode());
		scheduleFromNow(job);
	}

	/** The job's schedule replaced: its next run {@link #nextDelay} from now (a run in progress finishes). */
	private synchronized void scheduleFromNow(LinkJob job) {
		if (taskScheduler == null) {
			return;
		}
		ScheduledFuture<?> current = futures.remove(job.getCode());
		if (current != null) {
			current.cancel(false); // a run in progress finishes
		}
		schedule(job, Instant.now().plus(nextDelay(job)));
	}

	/** The jobs list of the page, in order. */
	public List<LinkJobDTO> views() {
		return jobs.stream().map(this::view).collect(Collectors.toList());
	}

	public LinkJobDTO view(LinkJob job) {
		LinkJobService.Memory state = jobService.state(job.getCode());
		ScheduledFuture<?> future = futures.get(job.getCode());
		LocalDateTime nextRunAt = future == null || future.isCancelled() ? null
				: LocalDateTime.now().plusNanos(TimeUnit.MILLISECONDS.toNanos(Math.max(0, future.getDelay(TimeUnit.MILLISECONDS))));
		return new LinkJobDTO(job.getCode(), jobService.intervalSeconds(job), job.getDefaultIntervalSeconds(),
				state.getIntervalSeconds() != null, LinkJobService.MIN_INTERVAL_SECONDS,
				LinkJobService.MAX_INTERVAL_SECONDS, state.getLastRunAt(), state.getLastResult(), state.getLastMessage(),
				state.getLastDurationMs(), nextRunAt);
	}
}
