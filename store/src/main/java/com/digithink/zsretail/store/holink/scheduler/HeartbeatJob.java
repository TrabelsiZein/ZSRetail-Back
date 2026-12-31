package com.digithink.zsretail.store.holink.scheduler;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatAnswerDTO.StoreSettings;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.dto.HeadOfficeCallResult;
import com.digithink.zsretail.store.holink.dto.LinkJobRun;
import com.digithink.zsretail.store.holink.enumeration.ExchangeDirection;
import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;
import com.digithink.zsretail.store.holink.enumeration.LinkJobResult;
import com.digithink.zsretail.store.holink.service.CatalogueRights;
import com.digithink.zsretail.store.holink.service.ConventionRequiresOnline;
import com.digithink.zsretail.store.holink.service.ForeignReturns;
import com.digithink.zsretail.store.holink.service.ForeignVouchers;
import com.digithink.zsretail.store.holink.service.VoucherSnapshot;
import com.digithink.zsretail.store.holink.service.CompanyInfoDownHandler;
import com.digithink.zsretail.store.holink.service.CopiesDownPuller;
import com.digithink.zsretail.store.holink.service.HeadOfficeLinkStatus;
import com.digithink.zsretail.store.holink.service.ItemDiscountDownHandler;
import com.digithink.zsretail.store.holink.service.PaymentMethodsDownHandler;
import com.digithink.zsretail.store.holink.service.SellersDownHandler;
import com.digithink.zsretail.store.holink.service.SentValuesDownHandler;
import com.digithink.zsretail.store.holink.service.UsersDownHandler;
import com.digithink.zsretail.store.holink.service.StoreJobsDownHandler;
import com.digithink.zsretail.store.holink.service.StoreSettingsDownHandler;
import com.digithink.zsretail.store.holink.service.LinkExchangeLog;
import com.digithink.zsretail.store.holink.service.LoyaltySwitches;
import com.digithink.zsretail.store.holink.service.TicketTemplatesManaged;

import lombok.extern.log4j.Log4j2;

/**
 * The heartbeat to the head office (task 1.4), a job of the head office link since task 2.6: first run
 * {@link #FIRST_DELAY} after the start, then every headoffice.heartbeat-interval-seconds unless a frequency is saved
 * from the page. Each heartbeat updates the in-memory link status; one INFO line and one exchange log row when the
 * state changes, DEBUG and no row otherwise. 3.5.0, ticket templates step 5: an ONLINE answer while the head office
 * manages the ticket templates also pulls that domain (CopiesDownPuller#runDomain), so the switch turned on and every
 * save or reset at the head office reach the store within this rhythm, not the copies down's (30 min by default); a
 * pull with nothing new writes no exchange row. The other domains keep the copies down's rhythm. 3.6.0, conventions
 * step 6, part D3: every ONLINE answer also pulls CONVENTIONS (a blocked card within this rhythm), where the store has
 * their handler; a failure never changes the heartbeat's result. 3.7.0, exchange step 3 (A1): an ONLINE answer
 * announcing a VOUCHER_USES change the store does not have yet also pulls that domain. 3.12.0: the same for ITEM_DISCOUNTS,
 * PAYMENT_METHODS, SELLERS, USERS and STORE_SETTINGS; 3.13.0: for COMPANY_INFO; 3.14.0: for STORE_JOBS.
 */
@Component
@ConditionalOnInstallation(Installation.LINKED_TO_HEAD_OFFICE)
@Order(1)
@Log4j2
public class HeartbeatJob implements LinkJob {

	/** 2.2.2: the default frequency (heartbeat every 3 min) when none is saved from the Jobs page; a property overrides it. */
	public static final long DEFAULT_INTERVAL_SECONDS = 180;

	public static final String CODE = "HEARTBEAT";

	static final Duration FIRST_DELAY = Duration.ofSeconds(15);

	private final HeadOfficeClient client;
	private final HeadOfficeLinkStatus status;
	private final LinkExchangeLog exchangeLog;
	private final long defaultIntervalSeconds;

	/** Step 6: the catalogue rights are saved when the catalogue is the head office's; no bean otherwise. */
	@Autowired(required = false)
	private ObjectProvider<CatalogueRights> catalogueRights;

	/** 3.5.0, ticket templates step 5: "the head office manages the ticket templates" saved, on every linked store. */
	@Autowired(required = false)
	private ObjectProvider<TicketTemplatesManaged> ticketTemplates;

	/** 3.5.0, ticket templates step 5: the copies down, for the ticket templates' pull at each heartbeat. */
	@Autowired(required = false)
	private ObjectProvider<CopiesDownPuller> copiesDown;

	/** 3.6.0, conventions S1: the conventions' "online only" switch saved, where the promotions are the head office's. */
	@Autowired(required = false)
	private ObjectProvider<ConventionRequiresOnline> conventionRequiresOnline;

	/** 3.7.0, exchange 2a: "takes part in the exchanges between stores" saved (hol_link_right), on every linked store. */
	@Autowired(required = false)
	private ObjectProvider<ForeignReturns> foreignReturns;

	/** 3.7.0, exchange 3a: "accepts the vouchers of the other stores" saved (hol_link_right), on every linked store. */
	@Autowired(required = false)
	private ObjectProvider<ForeignVouchers> foreignVouchers;

	/** 3.7.0, exchange 3c: the open vouchers sent once when the vouchers switch turns on, on every linked store. */
	@Autowired(required = false)
	private ObjectProvider<VoucherSnapshot> voucherSnapshot;

	/** 3.7.0, exchange 3f: the uses of the store's vouchers copied down, told the head office's last change for it. */
	@Autowired(required = false)
	private ObjectProvider<com.digithink.zsretail.store.holink.service.VoucherUsesDownHandler> voucherUses;

	/** 3.12.0: the discounts per item copied down, where the promotions are the head office's. */
	@Autowired(required = false)
	private ObjectProvider<ItemDiscountDownHandler> itemDiscounts;

	/** 3.12.0: the payment methods copied down, where they are the head office's; no bean elsewhere. */
	@Autowired(required = false)
	private ObjectProvider<PaymentMethodsDownHandler> paymentMethods;

	/** 3.12.0: the settings the head office sends, on every linked store. */
	@Autowired(required = false)
	private ObjectProvider<StoreSettingsDownHandler> storeSettings;

	/** 3.13.0: the company information the head office sends, on every linked store. */
	@Autowired(required = false)
	private ObjectProvider<CompanyInfoDownHandler> companyInfo;

	/** 3.14.0: the ERP jobs of the store, changed from the head office, on every linked store. */
	@Autowired(required = false)
	private ObjectProvider<StoreJobsDownHandler> storeJobs;

	/** 3.12.0: the sellers copied down, where they are the head office's; no bean elsewhere. */
	@Autowired(required = false)
	private ObjectProvider<SellersDownHandler> sellers;

	/** 3.13.0: the users and the roles copied down, where they are the head office's; no bean elsewhere. */
	@Autowired(required = false)
	private ObjectProvider<UsersDownHandler> users;

	/** 3.6.0, L1: the two loyalty switches saved (hol_link_right), on every linked store. */
	@Autowired(required = false)
	private ObjectProvider<LoyaltySwitches> loyaltySwitches;

	public HeartbeatJob(HeadOfficeClient client, HeadOfficeLinkStatus status, LinkExchangeLog exchangeLog,
			@Value("${headoffice.heartbeat-interval-seconds:" + HeartbeatJob.DEFAULT_INTERVAL_SECONDS + "}") long intervalSeconds) {
		this.client = client;
		this.status = status;
		this.exchangeLog = exchangeLog;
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

	/** One heartbeat. INFO and an exchange log row when the state changes, DEBUG otherwise. */
	@Override
	public LinkJobRun run() {
		LocalDateTime at = LocalDateTime.now();
		long started = System.nanoTime();
		HeadOfficeCallResult result = client.heartbeat();
		long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
		HeadOfficeLinkState previous = status.record(result, at);
		boolean online = result.getState() == HeadOfficeLinkState.ONLINE;
		CatalogueRights rights = catalogueRights == null ? null : catalogueRights.getIfAvailable();
		if (online && rights != null) {
			try {
				rights.received(result.getMayChangePrices(), result.getCanPurchase(), at);
			} catch (RuntimeException e) {
				log.warn("Head office link: catalogue rights not saved ({})", e.getMessage());
			}
		}
		TicketTemplatesManaged templates = ticketTemplates == null ? null : ticketTemplates.getIfAvailable();
		if (online && templates != null) {
			try {
				templates.received(result.getTicketTemplatesManaged(), at);
			} catch (RuntimeException e) {
				log.warn("Head office link: the ticket templates switch not saved ({})", e.getMessage());
			}
			pullTicketTemplates(templates);
		}
		LoyaltySwitches loyalty = loyaltySwitches == null ? null : loyaltySwitches.getIfAvailable();
		if (online && loyalty != null) { // 3.6.0, L1: the two loyalty switches saved, so they hold across a restart
			try {
				loyalty.received(result.getRedeemRequiresOnline(), result.getEnrolRequiresOnline(), at);
			} catch (RuntimeException e) {
				log.warn("Head office link: the loyalty switches not saved ({})", e.getMessage());
			}
		}
		ConventionRequiresOnline conventionSwitch = conventionRequiresOnline == null ? null
				: conventionRequiresOnline.getIfAvailable();
		if (online && conventionSwitch != null) { // 3.6.0, conventions S1: saved, so it holds across a restart
			try {
				conventionSwitch.received(result.getConventionRequiresOnline(), at);
			} catch (RuntimeException e) {
				log.warn("Head office link: the conventions' \"online only\" switch not saved ({})", e.getMessage());
			}
		}
		ForeignReturns foreignSwitch = foreignReturns == null ? null : foreignReturns.getIfAvailable();
		if (online && foreignSwitch != null) { // 3.7.0, exchange 2a: saved, so it holds across a restart
			try {
				foreignSwitch.received(result.getForeignReturns(), at);
			} catch (RuntimeException e) {
				log.warn("Head office link: the exchanges between stores switch not saved ({})", e.getMessage());
			}
		}
		ForeignVouchers voucherSwitch = foreignVouchers == null ? null : foreignVouchers.getIfAvailable();
		if (online && voucherSwitch != null) { // 3.7.0, exchange 3a: saved, so it holds across a restart
			try {
				voucherSwitch.received(result.getForeignVouchers(), at);
			} catch (RuntimeException e) {
				log.warn("Head office link: the vouchers between stores switch not saved ({})", e.getMessage());
			}
			com.digithink.zsretail.store.holink.service.VoucherUsesDownHandler usesDown = voucherUses == null ? null
					: voucherUses.getIfAvailable();
			if (usesDown != null) { // 3.7.0, exchange 3f: pulled after the switch is off until this change is in
				usesDown.announced(result.getVoucherUsesVersion());
				pullVoucherUses(usesDown, result.getVoucherUsesVersion());
			}
			VoucherSnapshot snapshot = voucherSnapshot == null ? null : voucherSnapshot.getIfAvailable();
			if (snapshot != null) { // 3.7.0, exchange 3c: until the head office acknowledges it
				try {
					snapshot.afterHeartbeat(voucherSwitch.on());
				} catch (RuntimeException e) {
					log.warn("Head office link: the vouchers snapshot not sent ({})", e.getMessage());
				}
			}
		}
		// Before the conventions: they name the payment methods by code
		boolean more = online && pullPaymentMethods(result);
		if (online) {
			pullConventions();
		}
		more |= online && pullItemDiscounts(result.getItemDiscountsVersion());
		// Before the settings: a seller made mandatory needs the sellers
		more |= online && pullSellers(result);
		more |= pullUsers(online ? result : null);
		more |= online && pullSentValues(storeSettings, result.getStoreSettings());
		more |= online && pullSentValues(companyInfo, result.getCompanyInfo());
		more |= online && pullSentValues(storeJobs, result.getStoreJobs());
		String detail = online ? "head office time " + result.getServerTime() : result.getMessage();
		if (previous != result.getState()) {
			log.info("Head office link: {} -> {} ({})", previous, result.getState(), detail);
			exchangeLog.record(CODE, ExchangeDirection.UP, 0, online ? LinkJobResult.SUCCESS : LinkJobResult.ERROR,
					online ? null : result.getState() + ": " + result.getMessage(), at, durationMs);
		} else {
			log.debug("Head office link: {} ({})", result.getState(), detail);
		}
		return online ? LinkJobRun.of(LinkJobResult.SUCCESS, HeadOfficeLinkState.ONLINE.name(), more)
				: LinkJobRun.error(result.getState() + ": " + result.getMessage());
	}

	/**
	 * 3.6.0, conventions step 6, part D3: after an ONLINE answer, the conventions pulled now (CONVENTIONS only), so a card
	 * blocked at the head office reaches the store within the heartbeat's rhythm (3 min), not the copies down's (30 min).
	 * Only where the store has their handler (its promotions are the head office's): elsewhere runDomain finds none and
	 * does nothing, no request, no query. Skipped while a pull runs (CopiesDownPuller). After the heartbeat's own call
	 * and record: it never changes the heartbeat's state nor its result; a failure is the puller's exchange row, or one
	 * WARN line here.
	 */
	private void pullConventions() {
		CopiesDownPuller puller = copiesDown == null ? null : copiesDown.getIfAvailable();
		if (puller == null) {
			return;
		}
		try {
			puller.runDomain(DataDomain.CONVENTIONS);
		} catch (RuntimeException e) {
			log.warn("Head office link: the conventions not pulled ({})", e.getMessage());
		}
	}

	/**
	 * 3.12.0 (ZEN): the discounts per item pulled now when the head office tells a change this store does not have
	 * (ITEM_DISCOUNTS only): a new discount within the heartbeat's rhythm (3 min), not the copies down's (30 min). Nothing told
	 * (no such discount, or an older head office): no request. True after a pull that worked: the heartbeat then comes again after
	 * the catch-up delay, for the pages still waiting (a big import) or to tell the head office that the store has them all. A
	 * failure never changes the heartbeat's result.
	 */
	private boolean pullItemDiscounts(Long version) {
		ItemDiscountDownHandler discounts = itemDiscounts == null ? null : itemDiscounts.getIfAvailable();
		CopiesDownPuller puller = copiesDown == null ? null : copiesDown.getIfAvailable();
		if (discounts == null || puller == null) {
			return false;
		}
		try {
			discounts.announced(version);
			CopiesDownPuller.DomainRun run = discounts.isBehind() ? puller.runDomain(DataDomain.ITEM_DISCOUNTS) : null;
			return run != null && (run.isMore() || !discounts.isBehind());
		} catch (RuntimeException e) {
			log.warn("Head office link: the discounts per item not pulled ({})", e.getMessage());
			return false;
		}
	}

	/**
	 * 3.12.0 (ZEN): the settings the head office sends (3.13.0: the company information; 3.14.0: the ERP jobs) pulled now when it tells a change this
	 * store does not have. True when the head office does not know the present values of this store: the next heartbeat then comes
	 * after the catch-up delay and tells them, once for the same values. A head office that sends none: no request, no query. A
	 * failure never changes the heartbeat's result.
	 */
	private boolean pullSentValues(ObjectProvider<? extends SentValuesDownHandler> provider, StoreSettings announced) {
		SentValuesDownHandler values = provider == null ? null : provider.getIfAvailable();
		CopiesDownPuller puller = copiesDown == null ? null : copiesDown.getIfAvailable();
		if (values == null || puller == null) {
			return false;
		}
		try {
			values.announced(announced);
			if (values.isBehind()) {
				puller.runDomain(values.getDomain()); // and what the store kept, at its end
			} else if (announced != null) {
				values.retry(); // 3.13.0: the rules of the drawer that wait for the end of the sessions
			}
			return values.tellSoon();
		} catch (RuntimeException e) {
			log.warn("Head office link: {} of the head office not pulled ({})", values.getDomain(), e.getMessage());
			return false;
		}
	}

	/**
	 * 3.12.0 (ZEN): the head office's list of sellers pulled now when it tells a version this store has neither applied nor
	 * refused. True when the head office does not know the present sellers of this store: the next heartbeat then comes after the
	 * catch-up delay and tells them, once for the same sellers. A failure never changes the heartbeat's result.
	 */
	private boolean pullSellers(HeadOfficeCallResult result) {
		SellersDownHandler followed = sellers == null ? null : sellers.getIfAvailable();
		CopiesDownPuller puller = copiesDown == null ? null : copiesDown.getIfAvailable();
		if (followed == null || puller == null) {
			return false;
		}
		try {
			followed.announced(result.getSellers());
			if (followed.isBehind()) {
				puller.runDomain(DataDomain.SELLERS);
			}
			return followed.tellSoon();
		} catch (RuntimeException e) {
			log.warn("Head office link: the sellers of the head office not pulled ({})", e.getMessage());
			return false;
		}
	}

	/**
	 * 3.13.0: the same for the head office's users and roles, after the ones whose session is closed since were switched off, whatever
	 * the head office answered (null: it did not).
	 */
	private boolean pullUsers(HeadOfficeCallResult result) {
		UsersDownHandler followed = users == null ? null : users.getIfAvailable();
		CopiesDownPuller puller = copiesDown == null ? null : copiesDown.getIfAvailable();
		if (followed == null) {
			return false;
		}
		try {
			followed.switchOffWaiting();
			if (result == null || puller == null) {
				return false;
			}
			followed.announced(result.getUsers());
			if (followed.isBehind()) {
				puller.runDomain(DataDomain.USERS);
			}
			return followed.tellSoon();
		} catch (RuntimeException e) {
			log.warn("Head office link: the users of the head office not pulled ({})", e.getClass().getSimpleName());
			return false;
		}
	}

	/**
	 * 3.12.0 (ZEN): the head office's list of payment methods pulled now when it tells a version this store has neither applied nor
	 * refused. True when the list was handled: the next heartbeat then comes after the catch-up delay and tells the head office.
	 * Nothing told: no request. A failure never changes the heartbeat's result.
	 */
	private boolean pullPaymentMethods(HeadOfficeCallResult result) {
		PaymentMethodsDownHandler methods = paymentMethods == null ? null : paymentMethods.getIfAvailable();
		CopiesDownPuller puller = copiesDown == null ? null : copiesDown.getIfAvailable();
		if (methods == null || puller == null) {
			return false;
		}
		try {
			methods.announced(result.getPaymentMethodsVersion(), Boolean.TRUE.equals(result.getPaymentMethodsOff()));
			return methods.isBehind() && puller.runDomain(DataDomain.PAYMENT_METHODS) != null && !methods.isBehind();
		} catch (RuntimeException e) {
			log.warn("Head office link: the payment methods not pulled ({})", e.getMessage());
			return false;
		}
	}

	/**
	 * 3.7.0, exchange step 3, after the screen test (A1): the uses of this store's vouchers confirmed in other stores
	 * pulled now (VOUCHER_USES only) when the head office announces a change the store does not have yet, so the store's
	 * balance of its own vouchers follows within the heartbeat's rhythm (3 min), not the copies down's (30 min): the
	 * balance its offline leniency uses. No version announced (the store takes no part and none is waiting, or an older
	 * head office), or the cursor already there: no request, no query beyond the cursor's. runDomain skips it when the
	 * handler is not active or a pull runs. A failure never changes the heartbeat's result: the puller's exchange row, or
	 * one WARN line here.
	 */
	private void pullVoucherUses(com.digithink.zsretail.store.holink.service.VoucherUsesDownHandler usesDown, Long version) {
		if (version == null) {
			return;
		}
		CopiesDownPuller puller = copiesDown == null ? null : copiesDown.getIfAvailable();
		if (puller == null) {
			return;
		}
		try {
			if (usesDown.cursor() < version) {
				puller.runDomain(DataDomain.VOUCHER_USES);
			}
		} catch (RuntimeException e) {
			log.warn("Head office link: the voucher uses not pulled ({})", e.getMessage());
		}
	}

	/** While managed: the ticket templates pulled now (a failure is the puller's exchange row; the heartbeat stays ONLINE). */
	private void pullTicketTemplates(TicketTemplatesManaged templates) {
		CopiesDownPuller puller = copiesDown == null ? null : copiesDown.getIfAvailable();
		if (puller == null || !templates.managedByHeadOffice()) {
			return;
		}
		try {
			puller.runDomain(DataDomain.TICKET_TEMPLATES);
		} catch (RuntimeException e) {
			log.warn("Head office link: the ticket templates not pulled ({})", e.getMessage());
		}
	}
}
