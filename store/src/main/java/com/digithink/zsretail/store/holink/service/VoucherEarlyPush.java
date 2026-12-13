package com.digithink.zsretail.store.holink.service;

import java.time.Duration;
import java.util.function.BooleanSupplier;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;
import com.digithink.zsretail.store.holink.scheduler.LinkJobScheduler;
import com.digithink.zsretail.store.holink.scheduler.SalesPushJob;

import lombok.extern.log4j.Log4j2;

/**
 * 3.7.0, exchange step 3, part 3c (docs/roadmap/exchange.md "Part 3c"): while the store takes part in the vouchers
 * between stores, a new voucher (its return) or a use of one asks for an early sales push, so the head office's registry
 * has it within about a minute, not at the next push (30 minutes by default). As {@link ConventionEarlyPush}:
 * <ul>
 * <li>only after the commit ({@link TransactionSynchronization#afterCommit}); a return or sale rolled back asks nothing;</li>
 * <li>never throws, never blocks the return or the sale: {@link LinkJobScheduler#runSoon} only plans the run on the
 * ho-link thread, {@link #DELAY} later (the push leaves a document changed less than its settle delay ago);</li>
 * <li>only while the link is ONLINE; otherwise, or when the early run fails, the push's own cycle sends it later.</li>
 * </ul>
 * Switch off: nothing asked, the store as before. On a store that pushes its sales only (this bean's condition).
 */
@Component
@ConditionalOnInstallation(Installation.SALES_TO_HEAD_OFFICE)
@Log4j2
public class VoucherEarlyPush {

	/** The push's settle delay and a margin. */
	public static final Duration DELAY = ConventionEarlyPush.DELAY;

	private final BooleanSupplier takesPart;
	private final BooleanSupplier online;
	private final Runnable plan;

	@Autowired
	public VoucherEarlyPush(ObjectProvider<ForeignVouchers> foreignVouchers, ObjectProvider<LinkJobScheduler> scheduler,
			ObjectProvider<SalesPushJob> push, ObjectProvider<HeadOfficeLinkStatus> link) {
		this(() -> {
			ForeignVouchers vouchers = foreignVouchers.getIfAvailable();
			return vouchers != null && vouchers.on();
		}, () -> {
			HeadOfficeLinkStatus status = link.getIfAvailable();
			return status != null && status.get().getState() == HeadOfficeLinkState.ONLINE;
		}, () -> {
			LinkJobScheduler jobs = scheduler.getIfAvailable();
			SalesPushJob job = push.getIfAvailable();
			if (jobs != null && job != null) {
				jobs.runSoon(job, DELAY);
			}
		});
	}

	/** The tests' constructor: the switch, the link and the plan given. */
	public VoucherEarlyPush(BooleanSupplier takesPart, BooleanSupplier online, Runnable plan) {
		this.takesPart = takesPart;
		this.online = online;
		this.plan = plan;
	}

	/**
	 * Inside the transaction of a new voucher's return or of a sale using a voucher: registers the ask for after the
	 * commit (nothing read, nothing written). Without a transaction (a test by hand), asks at once. Never throws.
	 */
	public void voucherChanged() {
		try {
			if (!takesPart.getAsBoolean()) {
				return;
			}
			if (!TransactionSynchronizationManager.isSynchronizationActive()) {
				ask();
				return;
			}
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCommit() {
					ask();
				}
			});
		} catch (RuntimeException e) {
			log.debug("Vouchers: early push not asked ({})", e.toString());
		}
	}

	/** After the commit: the link, then the plan. Never throws. */
	void ask() {
		try {
			if (online.getAsBoolean()) {
				plan.run();
			}
		} catch (RuntimeException e) {
			log.debug("Vouchers: early push not asked ({})", e.toString());
		}
	}
}
