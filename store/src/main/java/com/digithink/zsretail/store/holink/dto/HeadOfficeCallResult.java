package com.digithink.zsretail.store.holink.dto;

import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatAnswerDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatAnswerDTO.Sellers;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatAnswerDTO.StoreSettings;
import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.ToString;
import lombok.With;

/** Outcome of one call to the head office (task 1.4). Never carries the API key. */
@Getter
@ToString
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class HeadOfficeCallResult {

	private final HeadOfficeLinkState state;

	/** Why the call failed; null when ONLINE. */
	private final String message;

	/** Head office time sent with the answer (ISO-8601 with offset); only when ONLINE. */
	private final String serverTime;

	/** Step 4: the store's loyalty rights sent with a heartbeat answer; null when not sent (older head office). */
	private final Boolean canEditMembers;
	private final Boolean canAdjustPoints;

	/** Step 5: spending needs a fresh balance; null when not sent. */
	private final Boolean redeemRequiresOnline;

	/** Enrol switch (2026-10-04): an enrol needs the head office answer to its phone check; null when not sent. */
	private final Boolean enrolRequiresOnline;

	/** Step 6: the store's catalogue rights sent with a heartbeat answer; null when not sent (older head office). */
	private final Boolean mayChangePrices;
	private final Boolean canPurchase;

	/** 3.5.0, ticket templates step 5: the head office manages the ticket templates; null when not sent (older one). */
	private final Boolean ticketTemplatesManaged;

	/** 3.6.0, conventions S1: "online only" for the conventions with limits; null when not sent (older head office). */
	private final Boolean conventionRequiresOnline;

	/** 3.7.0, exchange 2a: the store takes part in the exchanges between stores; null when not sent (older one). */
	private final Boolean foreignReturns;

	/** 3.7.0, exchange 3a: the store accepts the vouchers of the other stores; null when not sent (older one). */
	private final Boolean foreignVouchers;

	/** 3.7.0, exchange 3f: the last VOUCHER_USES change for this store at the head office; null when none or not sent. */
	private final Long voucherUsesVersion;

	/** 3.12.0: the last ITEM_DISCOUNTS change at the head office; null when none or not sent (older one). */
	private final Long itemDiscountsVersion;

	/** 3.12.0: the version of the head office's list of payment methods; null when not validated or not sent (older one). */
	private final String paymentMethodsVersion;

	/** 3.12.0: true: the head office does not manage the payment methods this store expects from it; else null. */
	private final Boolean paymentMethodsOff;

	/** 3.12.0: the head office sends settings to its stores: the last change, what it knows of this one; else null. */
	private final StoreSettings storeSettings;

	/** 3.12.0: the head office's sellers: the version of this store's list, what it knows of this one; else null. */
	private final Sellers sellers;

	/** 3.13.0: the head office sends company information to its stores, as storeSettings; else null. */
	@With
	private final StoreSettings companyInfo;

	/** 3.13.0: the same for the head office's users and roles (null: not told to this store, or an older one). */
	@With
	private final HeadOfficeHeartbeatAnswerDTO.Users users;

	/** 3.14.0: the head office wants to know the ERP jobs of its stores and may change them, as storeSettings; else null. */
	@With
	private final StoreSettings storeJobs;

	public static HeadOfficeCallResult online(String serverTime) {
		return new HeadOfficeCallResult(HeadOfficeLinkState.ONLINE, null, serverTime, null, null, null, null, null, null,
				null, null, null, null, null, null, null, null, null, null, null, null, null);
	}

	/** Step 4: a heartbeat answer with the store's loyalty rights. */
	public static HeadOfficeCallResult online(String serverTime, Boolean canEditMembers, Boolean canAdjustPoints) {
		return online(serverTime, canEditMembers, canAdjustPoints, null);
	}

	/** Step 5: a heartbeat answer with the store's loyalty rights and its spending setting. */
	public static HeadOfficeCallResult online(String serverTime, Boolean canEditMembers, Boolean canAdjustPoints,
			Boolean redeemRequiresOnline) {
		return online(serverTime, canEditMembers, canAdjustPoints, redeemRequiresOnline, null);
	}

	/** Enrol switch: a heartbeat answer with the store's rights and its two "requires the head office" settings. */
	public static HeadOfficeCallResult online(String serverTime, Boolean canEditMembers, Boolean canAdjustPoints,
			Boolean redeemRequiresOnline, Boolean enrolRequiresOnline) {
		return new HeadOfficeCallResult(HeadOfficeLinkState.ONLINE, null, serverTime, canEditMembers, canAdjustPoints,
				redeemRequiresOnline, enrolRequiresOnline, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
	}

	/** Step 6: the same answer with the store's catalogue rights (mayChangePrices, canPurchase). */
	public HeadOfficeCallResult withCatalogueRights(Boolean mayChangePrices, Boolean canPurchase) {
		return new HeadOfficeCallResult(state, message, serverTime, canEditMembers, canAdjustPoints, redeemRequiresOnline,
				enrolRequiresOnline, mayChangePrices, canPurchase, ticketTemplatesManaged, conventionRequiresOnline,
				foreignReturns, foreignVouchers, voucherUsesVersion, itemDiscountsVersion, paymentMethodsVersion,
				paymentMethodsOff, storeSettings, sellers, companyInfo, users, storeJobs);
	}

	/** 3.5.0, ticket templates step 5: the same answer with the "the head office manages the templates" switch. */
	public HeadOfficeCallResult withTicketTemplatesManaged(Boolean managed) {
		return new HeadOfficeCallResult(state, message, serverTime, canEditMembers, canAdjustPoints, redeemRequiresOnline,
				enrolRequiresOnline, mayChangePrices, canPurchase, managed, conventionRequiresOnline, foreignReturns,
				foreignVouchers, voucherUsesVersion, itemDiscountsVersion, paymentMethodsVersion,
				paymentMethodsOff, storeSettings, sellers, companyInfo, users, storeJobs);
	}

	/** 3.6.0, conventions S1: the same answer with the "online only" switch of the conventions with limits. */
	public HeadOfficeCallResult withConventionRequiresOnline(Boolean requiresOnline) {
		return new HeadOfficeCallResult(state, message, serverTime, canEditMembers, canAdjustPoints, redeemRequiresOnline,
				enrolRequiresOnline, mayChangePrices, canPurchase, ticketTemplatesManaged, requiresOnline, foreignReturns,
				foreignVouchers, voucherUsesVersion, itemDiscountsVersion, paymentMethodsVersion,
				paymentMethodsOff, storeSettings, sellers, companyInfo, users, storeJobs);
	}

	/** 3.7.0, exchange 2a: the same answer with the "takes part in the exchanges between stores" switch. */
	public HeadOfficeCallResult withForeignReturns(Boolean takesPart) {
		return new HeadOfficeCallResult(state, message, serverTime, canEditMembers, canAdjustPoints, redeemRequiresOnline,
				enrolRequiresOnline, mayChangePrices, canPurchase, ticketTemplatesManaged, conventionRequiresOnline,
				takesPart, foreignVouchers, voucherUsesVersion, itemDiscountsVersion, paymentMethodsVersion,
				paymentMethodsOff, storeSettings, sellers, companyInfo, users, storeJobs);
	}

	/** 3.7.0, exchange 3a: the same answer with the "accepts the vouchers of the other stores" switch. */
	public HeadOfficeCallResult withForeignVouchers(Boolean takesPart) {
		return new HeadOfficeCallResult(state, message, serverTime, canEditMembers, canAdjustPoints, redeemRequiresOnline,
				enrolRequiresOnline, mayChangePrices, canPurchase, ticketTemplatesManaged, conventionRequiresOnline,
				foreignReturns, takesPart, voucherUsesVersion, itemDiscountsVersion, paymentMethodsVersion,
				paymentMethodsOff, storeSettings, sellers, companyInfo, users, storeJobs);
	}

	/** 3.7.0, exchange 3f: the same answer with the last VOUCHER_USES change for this store (null: none, older one). */
	public HeadOfficeCallResult withVoucherUsesVersion(Long version) {
		return new HeadOfficeCallResult(state, message, serverTime, canEditMembers, canAdjustPoints, redeemRequiresOnline,
				enrolRequiresOnline, mayChangePrices, canPurchase, ticketTemplatesManaged, conventionRequiresOnline,
				foreignReturns, foreignVouchers, version, itemDiscountsVersion, paymentMethodsVersion,
				paymentMethodsOff, storeSettings, sellers, companyInfo, users, storeJobs);
	}

	/** 3.12.0: the same answer with the last change of the discounts per item (null: none, older one). */
	public HeadOfficeCallResult withItemDiscountsVersion(Long version) {
		return new HeadOfficeCallResult(state, message, serverTime, canEditMembers, canAdjustPoints, redeemRequiresOnline,
				enrolRequiresOnline, mayChangePrices, canPurchase, ticketTemplatesManaged, conventionRequiresOnline,
				foreignReturns, foreignVouchers, voucherUsesVersion, version, paymentMethodsVersion, paymentMethodsOff, storeSettings, sellers, companyInfo, users, storeJobs);
	}

	/** 3.12.0: the same answer with the version of the list of payment methods (null: not validated, older one). */
	public HeadOfficeCallResult withPaymentMethodsVersion(String version) {
		return new HeadOfficeCallResult(state, message, serverTime, canEditMembers, canAdjustPoints, redeemRequiresOnline,
				enrolRequiresOnline, mayChangePrices, canPurchase, ticketTemplatesManaged, conventionRequiresOnline,
				foreignReturns, foreignVouchers, voucherUsesVersion, itemDiscountsVersion, version, paymentMethodsOff, storeSettings, sellers, companyInfo, users, storeJobs);
	}

	/** 3.12.0: the same answer with "this head office does not manage the payment methods" (null: it does, or an older one). */
	public HeadOfficeCallResult withPaymentMethodsOff(Boolean off) {
		return new HeadOfficeCallResult(state, message, serverTime, canEditMembers, canAdjustPoints, redeemRequiresOnline,
				enrolRequiresOnline, mayChangePrices, canPurchase, ticketTemplatesManaged, conventionRequiresOnline,
				foreignReturns, foreignVouchers, voucherUsesVersion, itemDiscountsVersion, paymentMethodsVersion, off, storeSettings, sellers, companyInfo, users, storeJobs);
	}

	/** 3.12.0: the same answer with the settings sent to the stores (null: this head office sends none, or an older one). */
	public HeadOfficeCallResult withStoreSettings(StoreSettings settings) {
		return new HeadOfficeCallResult(state, message, serverTime, canEditMembers, canAdjustPoints, redeemRequiresOnline,
				enrolRequiresOnline, mayChangePrices, canPurchase, ticketTemplatesManaged, conventionRequiresOnline,
				foreignReturns, foreignVouchers, voucherUsesVersion, itemDiscountsVersion, paymentMethodsVersion, paymentMethodsOff,
				settings, sellers, companyInfo, users, storeJobs);
	}

	/** 3.12.0: the same answer with the head office's sellers (null: not told to this store, or an older one). */
	public HeadOfficeCallResult withSellers(Sellers sellers) {
		return new HeadOfficeCallResult(state, message, serverTime, canEditMembers, canAdjustPoints, redeemRequiresOnline,
				enrolRequiresOnline, mayChangePrices, canPurchase, ticketTemplatesManaged, conventionRequiresOnline,
				foreignReturns, foreignVouchers, voucherUsesVersion, itemDiscountsVersion, paymentMethodsVersion, paymentMethodsOff,
				storeSettings, sellers, companyInfo, users, storeJobs);
	}

	public static HeadOfficeCallResult failure(HeadOfficeLinkState state, String message) {
		return new HeadOfficeCallResult(state, message, null, null, null, null, null, null, null, null, null, null, null, null,
				null, null, null, null, null, null, null, null);
	}
}
