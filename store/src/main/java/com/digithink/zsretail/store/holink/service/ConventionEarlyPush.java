package com.digithink.zsretail.store.holink.service;

import java.time.Duration;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;
import com.digithink.zsretail.store.holink.scheduler.LinkJobScheduler;
import com.digithink.zsretail.store.holink.scheduler.SalesPushJob;

import lombok.extern.log4j.Log4j2;

/**
 * 3.6.0, conventions step 6, part U2 (decision 9; docs/modules/conventions.md, "The early push"): a sale that counts
 * toward a card whose convention has a limit asks for an early sales push, so the head office's counts of the other
 * stores (N1) see it within about a minute and a half, not at the next push (30 minutes by default).
 * <ul>
 * <li>Only a store whose promotions (and so conventions) are the head office's (this bean's condition: a linked store);
 * a store owning its own (store B) has no bean, and its save does what it did.</li>
 * <li>Only a ticket with a convention benefit (sales_header.convention_use set by the save: a counted line or a reserved
 * ticket discount) whose convention has at least one limit; no card, no benefit, no limit: nothing.</li>
 * <li>After the commit of the sale ({@link TransactionSynchronization#afterCommit}), never inside it; a sale rolled
 * back asks nothing. Never throws, never blocks: {@link LinkJobScheduler#runSoon} only plans the run on ho-link-1.</li>
 * <li>{@link #DELAY} after the commit: the push leaves a document changed less than {@link SalesCopyFinder#SETTLE_DELAY}
 * ago, plus a margin.</li>
 * <li>Asked only while the link is ONLINE (the last heartbeat): a head office known down is not called for nothing,
 * the push's own cycle sends the sale later. A failure of the early run is a failure of the push (its own retries,
 * one exchange row), nothing reaches the sale.</li>
 * </ul>
 * Returns: no early push (a give-back that comes late only makes the other stores' limit stricter for a while).
 */
@Component
@ConditionalOnInstallation(Installation.PROMOTIONS_FROM_HEAD_OFFICE)
@Log4j2
public class ConventionEarlyPush {

	/** The push's settle delay and a margin: the sale is old enough to be sent when the run starts. */
	public static final Duration DELAY = SalesCopyFinder.SETTLE_DELAY.plusSeconds(5);

	private final ConventionRepository conventions;
	private final ObjectProvider<LinkJobScheduler> scheduler;
	private final ObjectProvider<SalesPushJob> push;
	private final ObjectProvider<HeadOfficeLinkStatus> link;

	public ConventionEarlyPush(ConventionRepository conventions, ObjectProvider<LinkJobScheduler> scheduler,
			ObjectProvider<SalesPushJob> push, ObjectProvider<HeadOfficeLinkStatus> link) {
		this.conventions = conventions;
		this.scheduler = scheduler;
		this.push = push;
		this.link = link;
	}

	/**
	 * Called by the completing save once the ticket's use is stamped, inside its transaction: registers the ask for
	 * after the commit (no query, nothing written here). Without a transaction (a test by hand), asks at once.
	 */
	public void saleCounted(SalesHeader ticket) {
		try {
			if (ticket == null || ticket.getConventionUse() == null || ticket.getConventionId() == null) {
				return;
			}
			Long conventionId = ticket.getConventionId();
			if (!TransactionSynchronizationManager.isSynchronizationActive()) {
				ask(conventionId);
				return;
			}
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCommit() {
					ask(conventionId);
				}
			});
		} catch (RuntimeException e) {
			log.debug("Conventions: early push not asked ({})", e.toString());
		}
	}

	/** After the commit: the convention's limits (one read by its key), the link, then the plan. Never throws. */
	void ask(Long conventionId) {
		try {
			SalesPushJob job = push.getIfAvailable();
			LinkJobScheduler jobs = scheduler.getIfAvailable();
			if (job == null || jobs == null || !online()) {
				return;
			}
			Convention convention = conventions.findById(conventionId).orElse(null);
			if (convention == null || !hasLimit(convention)) {
				return;
			}
			jobs.runSoon(job, DELAY);
		} catch (RuntimeException e) {
			log.debug("Conventions: early push not asked ({})", e.toString());
		}
	}

	private boolean online() {
		HeadOfficeLinkStatus status = link.getIfAvailable();
		return status != null && status.get().getState() == HeadOfficeLinkState.ONLINE;
	}

	/** At least one limit configured: uses per day, uses per month or amount per month. */
	static boolean hasLimit(Convention convention) {
		return convention.getMaxUsesPerDay() != null || convention.getMaxUsesPerMonth() != null
				|| convention.getMaxAmountPerMonth() != null;
	}
}
