package com.digithink.zsretail.headoffice.controller;

import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.Map;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatAnswerDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.model.enumeration.DataOwner;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.paymentmethod.HoPaymentMethodLists;
import com.digithink.zsretail.headoffice.security.StoreApiKeyFilter;
import com.digithink.zsretail.headoffice.seller.HoSellerLists;
import com.digithink.zsretail.headoffice.storeuser.HoStoreUserLists;
import com.digithink.zsretail.headoffice.service.StoreService;
import com.digithink.zsretail.headoffice.storejob.HoStoreJobs;
import com.digithink.zsretail.headoffice.storesetting.HoCompanyInfos;
import com.digithink.zsretail.headoffice.storesetting.HoStoreSettings;

import lombok.extern.log4j.Log4j2;

/**
 * Head office plan, task 1.4: the store's heartbeat. Head office only. The store is the principal set by
 * {@link StoreApiKeyFilter}; lastContact (head office clock) and the version sent are written by id through
 * {@link StoreService#recordContact}, never by saving the principal. Answers like GET /ho/ping. Task 3.6: also what
 * the store owns (ownership, sales upstreams), in the same update; a store that sends nothing is unknown.
 * <p>
 * 3.1.1: a head office with headoffice.supply.source=NONE supplies no store. A store that reports
 * ownership.supply=HEAD_OFFICE is refused after its contact is recorded (the Stores page shows what it reported): 409
 * {"error": {@link #SUPPLY_NONE_REFUSAL}}, which the store writes to its Communications log.
 */
@RestController
@RequestMapping("ho")
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
@Log4j2
public class HeadOfficeHeartbeatAPI {

	/** 3.1.1: the answer to a store whose goods come from a head office that supplies no store. */
	public static final String SUPPLY_NONE_REFUSAL = "This head office supplies no store"
			+ " (headoffice.supply.source=NONE), but this store gets its goods from the head office"
			+ " (ownership.supply=HEAD_OFFICE). Set ownership.supply=LOCAL in this store's file and restart the store.";

	private final StoreService storeService;

	/** 3.1.1: headoffice.supply.source=NONE (ApplicationModeService.isSupplyNone()). */
	private final boolean supplyNone;

	@Autowired
	public HeadOfficeHeartbeatAPI(StoreService storeService, ApplicationModeService mode) {
		this(storeService, mode.isSupplyNone());
	}

	/** 3.7.0, exchange 3f: the copies down, for the last changes announced to the store (absent in hand-built tests). */
	@org.springframework.beans.factory.annotation.Autowired(required = false)
	private com.digithink.zsretail.headoffice.service.CopiesDownFeed copiesDownFeed;

	/** 3.12.0: the version of the payment methods' list; null without paymentmethod.enabled=true: the stores are told so. */
	@Autowired(required = false)
	private HoPaymentMethodLists paymentMethods;

	/** 3.12.0: the settings sent to the stores; null without storesettings.enabled=true: nothing asked, nothing told. */
	@Autowired(required = false)
	private HoStoreSettings storeSettings;

	/** 3.13.0: the company information sent to the stores; null without companyinfo.enabled=true: nothing asked, nothing told. */
	@Autowired(required = false)
	private HoCompanyInfos companyInfos;

	/** 3.14.0: the ERP jobs of the stores; null without storejobs.enabled=true: nothing asked, nothing told, nothing kept. */
	@Autowired(required = false)
	private HoStoreJobs storeJobs;

	/** 3.12.0: the sellers of the stores; null without seller.enabled=true: the stores that ask for them are told so. */
	@Autowired(required = false)
	private HoSellerLists sellers;

	/** 3.13.0: the users and the roles of the stores; null without user.enabled=true: the stores that ask for them are told so. */
	@Autowired(required = false)
	private HoStoreUserLists users;

	/** A head office that supplies its stores (any supply source but NONE). Used by the tests. */
	public HeadOfficeHeartbeatAPI(StoreService storeService) {
		this(storeService, false);
	}

	/** supplyNone as above. Used by the tests. */
	public HeadOfficeHeartbeatAPI(StoreService storeService, boolean supplyNone) {
		this.storeService = storeService;
		this.supplyNone = supplyNone;
	}

	/**
	 * Step 4: the answer also carries the store's loyalty rights (null in a row made before step 4: false). Step 6: and
	 * its catalogue rights, mayChangePrices and canPurchase (null: false). 3.1.1: {@link SupplyRefused} (409) on a head
	 * office that supplies no store, for a store whose goods come from the head office. 3.5.0: and whether the head office
	 * manages its ticket templates (ticketTemplatesManaged).
	 */
	@PostMapping("/heartbeat")
	public HeadOfficeHeartbeatAnswerDTO heartbeat(@AuthenticationPrincipal Store store,
			@RequestBody(required = false) HeadOfficeHeartbeatDTO body) {
		OffsetDateTime now = OffsetDateTime.now();
		storeService.recordContact(store.getId(), body, now.toLocalDateTime());
		if (supplyNone && suppliedByHeadOffice(body)) {
			log.warn("Heartbeat of store {} refused: it reports ownership.supply=HEAD_OFFICE, this head office supplies no"
					+ " store (headoffice.supply.source=NONE)", store.getCode());
			throw new SupplyRefused();
		}
		HeadOfficeHeartbeatAnswerDTO answer = new HeadOfficeHeartbeatAnswerDTO(store.getCode(),
				now.format(HeadOfficePingAPI.SERVER_TIME),
				Boolean.TRUE.equals(store.getCanEditMembers()), Boolean.TRUE.equals(store.getCanAdjustPoints()),
				Boolean.TRUE.equals(store.getRedeemRequiresOnline()), Boolean.TRUE.equals(store.getEnrolRequiresOnline()),
				Boolean.TRUE.equals(store.getMayChangePrices()), Boolean.TRUE.equals(store.getCanPurchase()));
		// 3.5.0, ticket templates step 5: the head office manages its ticket templates (null: false)
		answer.setTicketTemplatesManaged(Boolean.TRUE.equals(store.getManagesTicketTemplates()));
		// 3.6.0, conventions S1: the "online only" switch of the conventions with limits (null: false)
		answer.setConventionRequiresOnline(Boolean.TRUE.equals(store.getConventionRequiresOnline()));
		// 3.7.0, exchange 2a: the store takes part in the exchanges between stores (null: false)
		answer.setForeignReturns(Boolean.TRUE.equals(store.getForeignReturns()));
		// 3.7.0, exchange 3a: the store accepts the vouchers of the other stores (null: false)
		answer.setForeignVouchers(Boolean.TRUE.equals(store.getForeignVouchers()));
		// 3.7.0, exchange 3f: the last use of its vouchers confirmed elsewhere to copy down (absent when none)
		if (copiesDownFeed != null) {
			answer.setVoucherUsesVersion(told(store, "uses of its vouchers",
					() -> copiesDownFeed.lastVersionForStore(DataDomain.VOUCHER_USES, store.getId())));
			// 3.12.0: the last change of the discounts per item (absent when there never was one)
			answer.setItemDiscountsVersion(told(store, "discounts per item",
					() -> copiesDownFeed.lastVersion(DataDomain.ITEM_DISCOUNTS)));
		}
		// 3.12.0: the version of the payment methods, told to a store that asks for them only (absent until validated)
		if (ownedByHeadOffice(body, DataDomain.PAYMENT_METHODS)) {
			if (paymentMethods != null) {
				answer.setPaymentMethodsVersion(told(store, "payment methods", paymentMethods::version));
			} else {
				answer.setPaymentMethodsOff(true);
			}
		}
		// 3.12.0: the same for the sellers, one list per store; what a store that decides again told before is forgotten
		if (ownedByHeadOffice(body, DataDomain.SELLERS)) {
			answer.setSellers(sellers != null ? sellers.heartbeat(store.getId(), body.getSellers())
					: new HeadOfficeHeartbeatAnswerDTO.Sellers(null, null, true));
		} else if (sellers != null) {
			sellers.forget(store.getId());
		}
		// 3.13.0: the same for the users and the roles
		if (ownedByHeadOffice(body, DataDomain.USERS)) {
			answer.setUsers(users != null ? users.heartbeat(store.getId(), body.getUsers())
					: new HeadOfficeHeartbeatAnswerDTO.Users(null, null, true));
		} else if (users != null) {
			users.forget(store.getId());
		}
		// 3.12.0: the settings sent to the stores: what the store told is kept first, then told back by its mark
		if (storeSettings != null) {
			storeSettings.reported(store.getId(), body == null ? null : body.getStoreSettings());
			answer.setStoreSettings(storeSettings.answer(store.getId()));
		}
		// 3.13.0: the same for the company information
		if (companyInfos != null) {
			companyInfos.reported(store.getId(), body == null ? null : body.getCompanyInfo());
			answer.setCompanyInfo(companyInfos.answer(store.getId()));
		}
		// 3.14.0: the same for the ERP jobs, with the documents waiting and the memory
		if (storeJobs != null) {
			storeJobs.reported(store.getId(), body == null ? null : body.getStoreJobs(), body == null ? null : body.getMemory());
			answer.setStoreJobs(storeJobs.answer(store.getId()));
		}
		return answer;
	}

	/**
	 * 3.12.0: a version read for the answer. It cannot be read: not told (null), logged, and the heartbeat works; the store then
	 * pulls nothing of it and keeps what it has, until the next heartbeat.
	 */
	private static <T> T told(Store store, String what, Supplier<T> version) {
		try {
			return version.get();
		} catch (RuntimeException e) {
			log.warn("Heartbeat of store {}: the version of the {} could not be read, not told this time ({})", store.getCode(), what,
					e.getMessage());
			return null;
		}
	}

	/** 3.1.1: 409 {"error"} for a refused heartbeat. */
	@ExceptionHandler(SupplyRefused.class)
	public ResponseEntity<Map<String, String>> supplyRefused() {
		return ResponseEntity.status(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_JSON)
				.body(Collections.singletonMap("error", SUPPLY_NONE_REFUSAL));
	}

	/** The store reports SUPPLY owned by HEAD_OFFICE (read leniently, like the owners saved); false for an older store. */
	static boolean suppliedByHeadOffice(HeadOfficeHeartbeatDTO body) {
		return ownedByHeadOffice(body, DataDomain.SUPPLY);
	}

	/** The store reports this domain owned by HEAD_OFFICE; false for a store that does not name it. */
	static boolean ownedByHeadOffice(HeadOfficeHeartbeatDTO body, DataDomain domain) {
		if (body == null || body.getOwnership() == null) {
			return false;
		}
		String owner = body.getOwnership().get(domain.name());
		return owner != null && DataOwner.HEAD_OFFICE.name().equalsIgnoreCase(owner.trim());
	}

	/** 3.1.1: a heartbeat refused because this head office supplies no store. */
	public static final class SupplyRefused extends RuntimeException {

		private static final long serialVersionUID = 1L;

		SupplyRefused() {
			super(SUPPLY_NONE_REFUSAL);
		}
	}
}
