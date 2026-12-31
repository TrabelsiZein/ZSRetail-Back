package com.digithink.zsretail.store.holink.scheduler;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.store.holink.dto.DownApplyResult;
import com.digithink.zsretail.store.holink.dto.LinkJobRun;
import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;
import com.digithink.zsretail.store.holink.enumeration.LinkJobResult;
import com.digithink.zsretail.store.holink.service.CopiesDownPuller;
import com.digithink.zsretail.store.holink.service.SalesCopyFinder;

import lombok.extern.log4j.Log4j2;

/**
 * The pull of copies down (step 3), a job of the head office link after the sales push. Exists only when the store
 * pulls something from its head office (headoffice.url set and at least one domain owned by the head office). First
 * run {@link #FIRST_DELAY} after the start, then headoffice.pull.interval-seconds (default 60) unless a frequency is
 * saved from the page; while a domain has more pages waiting, the next run comes after the catch-up delay.
 */
@Component
// 3.5.0, ticket templates step 5: on every linked store (the ticket templates come to any of them, its switch on)
@ConditionalOnInstallation(Installation.LINKED_TO_HEAD_OFFICE)
@Order(3)
@Log4j2
public class CopiesDownJob implements LinkJob {

	/** 2.2.2: the default frequency (copies from the head office every 30 min) when none is saved from the Jobs page; a property overrides it. */
	public static final long DEFAULT_INTERVAL_SECONDS = 1800;

	public static final String CODE = "COPIES_DOWN";

	static final Duration FIRST_DELAY = Duration.ofSeconds(25);

	private final CopiesDownPuller puller;
	private final long defaultIntervalSeconds;

	/** Failure of the last run per domain, null when it was delivered; read and written by the ho-link thread only. */
	private final Map<DataDomain, String> lastFailure = new EnumMap<>(DataDomain.class);

	public CopiesDownJob(CopiesDownPuller puller, @Value("${headoffice.pull.interval-seconds:" + CopiesDownJob.DEFAULT_INTERVAL_SECONDS + "}") long intervalSeconds) {
		this.puller = puller;
		this.defaultIntervalSeconds = intervalSeconds;
	}

	@Override
	public String getCode() {
		return CODE;
	}

	@Override
	public long getDefaultIntervalSeconds() {
		return defaultIntervalSeconds;
	}

	@Override
	public Duration getFirstDelay() {
		return FIRST_DELAY;
	}

	/** One cycle over every domain, its log lines and run result. Never throws. */
	@Override
	public LinkJobRun run() {
		CopiesDownPuller.Cycle cycle;
		try {
			cycle = puller.runCycle();
		} catch (RuntimeException e) {
			String cause = SalesCopyFinder.cause(e);
			log.warn("Head office copies down: cycle failed, retried at the next cycle ({})", cause);
			return LinkJobRun.error("cycle failed (" + cause + ")");
		}
		if (cycle.getRuns().isEmpty()) {
			return LinkJobRun.success("no domain to pull");
		}
		LinkJobResult result = LinkJobResult.SUCCESS;
		List<String> messages = new ArrayList<>();
		boolean retryable = false;
		for (CopiesDownPuller.DomainRun run : cycle.getRuns()) {
			report(run);
			messages.add(run.getDomain() + ": " + message(run));
			if (run.getFailure() != null) {
				result = LinkJobResult.ERROR;
				retryable |= transientFailure(run);
			} else if (result == LinkJobResult.SUCCESS
					&& run.getPulled().getProblems() + run.getRetried().getProblems() > 0) {
				result = LinkJobResult.WARNING;
			}
		}
		String message = String.join("; ", messages);
		// 3.1.0: a timeout or an I/O error: the scheduler retries in 10 s, up to 3 times, before the frequency
		return retryable ? LinkJobRun.retryable(result, message) : LinkJobRun.of(result, message, cycle.isMore());
	}

	/**
	 * 3.1.0: the pull itself failed on a read timeout or an I/O error (the head office slow or not reachable). 3.7.0,
	 * loyalty members step 2c: or on an answer of status 500 or more (a page that failed on the head office's side,
	 * e.g. a transaction timed out): tried again in 10 s rather than at the next cycle (30 minutes).
	 */
	static boolean transientFailure(CopiesDownPuller.DomainRun run) {
		return run.getFailure() != null
				&& (run.getState() == HeadOfficeLinkState.TIMEOUT || run.getState() == HeadOfficeLinkState.OFFLINE
						|| run.isServerError());
	}

	private static String message(CopiesDownPuller.DomainRun run) {
		String local = run.getLocalDeactivated() > 0 ? run.getLocalDeactivated() + " local set inactive; " : "";
		if (run.getFailure() != null) {
			return local + run.getFailure();
		}
		if (run.isPreparing()) {
			return local + "the head office is preparing this store's records, asked again in a few seconds";
		}
		DownApplyResult total = total(run);
		if (run.getRecords() + run.getRemovedCodes() == 0 && total.isEmpty()) {
			return local + nothingNew(run.getDomain());
		}
		return local + counts(total);
	}

	/**
	 * A domain's run that brought nothing. 3.6.0: the conventions are also pulled at each heartbeat's ONLINE answer
	 * (HeartbeatJob, every 3 minutes by default), so this job usually finds them already received: said, not to read
	 * "nothing new" as "the change did not arrive". 3.12.0: the discounts per item, the settings and the sellers too; 3.13.0: the
	 * company information; 3.14.0: the ERP jobs.
	 */
	static String nothingNew(DataDomain domain) {
		return domain == DataDomain.CONVENTIONS ? "nothing new (conventions also arrive with each heartbeat)"
				: domain == DataDomain.ITEM_DISCOUNTS || domain == DataDomain.STORE_SETTINGS || domain == DataDomain.SELLERS
						|| domain == DataDomain.COMPANY_INFO || domain == DataDomain.USERS || domain == DataDomain.STORE_JOBS
						? "nothing new (they also arrive with each heartbeat)" : "nothing new";
	}

	private static DownApplyResult total(CopiesDownPuller.DomainRun run) {
		DownApplyResult total = DownApplyResult.none();
		total.add(run.getPulled());
		total.add(run.getRetried());
		return total;
	}

	private static String counts(DownApplyResult result) {
		return result.getApplied() + " applied, " + result.getUnchanged() + " unchanged, " + result.getRemoved()
				+ " removed, " + result.getWaiting() + " waiting, " + result.getErrors() + " in error";
	}

	/**
	 * INFO when a pull brought something, when a retry applied or removed something, and when delivery comes back; WARN
	 * when delivery fails (3.1.0; INFO before); DEBUG otherwise (a record still waiting, the same failure again, are not
	 * repeated every cycle).
	 */
	private void report(CopiesDownPuller.DomainRun run) {
		DataDomain domain = run.getDomain();
		String previous = lastFailure.get(domain);
		if (run.getFailure() != null) {
			if (!run.getFailure().equals(previous)) {
				log.warn("Head office copies down: {} {}", domain, run.getFailure());
			} else {
				log.debug("Head office copies down: {} still {}", domain, run.getFailure());
			}
		} else if (previous != null) {
			log.info("Head office copies down: {} delivered again", domain);
		}
		lastFailure.put(domain, run.getFailure());
		if (run.getLocalDeactivated() > 0) {
			log.info("Head office copies down: {} {} local records set inactive (owned by the head office)", domain,
					run.getLocalDeactivated());
		}
		DownApplyResult retried = run.getRetried();
		if (run.getRecords() + run.getRemovedCodes() > 0 || retried.getApplied() + retried.getRemoved() > 0) {
			log.info("Head office copies down: {} {} records and {} removed codes received; {}", domain,
					run.getRecords(), run.getRemovedCodes(), counts(total(run)));
		} else {
			log.debug("Head office copies down: {} nothing new", domain);
		}
	}
}
