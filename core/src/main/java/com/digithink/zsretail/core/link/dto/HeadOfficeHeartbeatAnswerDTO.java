package com.digithink.zsretail.core.link.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * Answer of POST /ho/heartbeat: the fields of GET /ho/ping (storeCode, serverTime) and, since step 4, the store's
 * loyalty rights set on the head office Stores page. A store of an older version reads the first two only.
 */
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class HeadOfficeHeartbeatAnswerDTO extends HeadOfficePingDTO {

	/** Step 4: the store may change members (edit, deactivate) through the head office. */
	private Boolean canEditMembers;

	/** Step 4: the store may adjust points by hand (refused at the store in step 4 whatever the right). */
	private Boolean canAdjustPoints;

	/** Step 5: spending needs a balance refreshed from the head office in the last 2 minutes. */
	private Boolean redeemRequiresOnline;

	/** Enrol switch (2026-10-04): an enrol needs the head office's answer to its phone check. */
	private Boolean enrolRequiresOnline;

	/** Step 6: the store may change the selling price of a head office item. */
	private Boolean mayChangePrices;

	/** Step 6: the store may purchase from its own suppliers and create its own items. */
	private Boolean canPurchase;

	/**
	 * 3.5.0, ticket templates step 5: the head office manages the store's ticket templates (the switch of its row on the
	 * Stores page); null from an older head office (the store keeps what it saved).
	 */
	private Boolean ticketTemplatesManaged;

	/**
	 * 3.6.0, conventions step 6, part S1: "online only" for the conventions with limits (ho_store's switch); null from an
	 * older head office (the store keeps what it saved). An older store ignores it.
	 */
	private Boolean conventionRequiresOnline;

	/**
	 * 3.7.0, exchange step 2, part 2a: the store takes part in the exchanges between stores (ho_store.foreign_returns);
	 * null from an older head office (the store keeps what it saved). An older store ignores it.
	 */
	private Boolean foreignReturns;

	/**
	 * 3.7.0, exchange step 3, part 3a: the store accepts the vouchers of the other stores (ho_store.foreign_vouchers);
	 * null from an older head office (the store keeps what it saved). An older store ignores it.
	 */
	private Boolean foreignVouchers;

	/**
	 * 3.7.0, exchange step 3, part 3f: the number of the last copies-down change VOUCHER_USES for this store (a use of
	 * its vouchers confirmed in another store); absent when it has none. A store whose vouchers switch is off pulls
	 * those changes until its cursor reaches this number. An older store ignores it.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Long voucherUsesVersion;

	/**
	 * 3.12.0: the number of the last copies-down change ITEM_DISCOUNTS; absent while the head office never had a discount per
	 * item, or is older. A store pulls that domain only once it is told a number. An older store ignores it.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Long itemDiscountsVersion;

	/**
	 * 3.12.0: the version of the head office's list of payment methods (PaymentMethodListDTO), told to a store that reports
	 * them owned by the head office; absent while the list is not validated, or from an older head office.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String paymentMethodsVersion;

	/**
	 * 3.12.0: true, to a store that reports its payment methods owned by the head office, when this head office does not manage
	 * them (paymentmethod.enabled is not true): the store keeps its own and its page says why it is read only. Absent otherwise.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Boolean paymentMethodsOff;

	/** 3.12.0 (ZEN): only from a head office with storesettings.enabled=true; an older store ignores it. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private StoreSettings storeSettings;

	/**
	 * 3.13.0: only from a head office with companyinfo.enabled=true, as storeSettings: the last change COMPANY_INFO and the mark of
	 * what it knows of this store's company information; an older store ignores it.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private StoreSettings companyInfo;

	/**
	 * 3.14.0: only from a head office with storejobs.enabled=true: the last change STORE_JOBS, of any store, and the mark of what it knows
	 * of this store's ERP jobs. Absent: the store tells none and counts nothing; an older store ignores it.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private StoreSettings storeJobs;

	/** 3.12.0 (ZEN): only to a store that reports its sellers owned by the head office; absent from an older head office. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Sellers sellers;

	@Data
	@NoArgsConstructor
	@lombok.AllArgsConstructor
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class Sellers {
		/** The version of this store's list (SellerListDTO); null: the list is not validated, or could not be read this time. */
		private String version;
		/** The mark of what the head office knows of this store's sellers (HeadOfficeHeartbeatDTO.Sellers); null: nothing. */
		private String mark;
		/** This head office does not manage the sellers (seller.enabled is not true there): the store keeps its own. */
		private boolean off;
	}

	/** 3.13.0: only to a store that reports its users owned by the head office; absent from an older head office. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Users users;

	/** As {@link Sellers}. The version is told once the store told its users: the head office then knows which password it lacks. */
	@Data
	@NoArgsConstructor
	@lombok.AllArgsConstructor
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class Users {
		private String version;
		private String mark;
		/** This head office does not manage the users of its stores (user.enabled is not true there). */
		private boolean off;
	}

	@Data
	@NoArgsConstructor
	@lombok.AllArgsConstructor
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class StoreSettings {
		/** The number of the last copies-down change STORE_SETTINGS; null while no setting was ever set. */
		private Long version;
		/** The mark of what the head office knows of this store's settings (HeadOfficeHeartbeatDTO.StoreSettings); null: nothing. */
		private String mark;
	}

	public HeadOfficeHeartbeatAnswerDTO(String storeCode, String serverTime, Boolean canEditMembers,
			Boolean canAdjustPoints, Boolean redeemRequiresOnline, Boolean enrolRequiresOnline) {
		this(storeCode, serverTime, canEditMembers, canAdjustPoints, redeemRequiresOnline, enrolRequiresOnline, null,
				null);
	}

	public HeadOfficeHeartbeatAnswerDTO(String storeCode, String serverTime, Boolean canEditMembers,
			Boolean canAdjustPoints, Boolean redeemRequiresOnline, Boolean enrolRequiresOnline, Boolean mayChangePrices,
			Boolean canPurchase) {
		super(storeCode, serverTime);
		this.canEditMembers = canEditMembers;
		this.canAdjustPoints = canAdjustPoints;
		this.redeemRequiresOnline = redeemRequiresOnline;
		this.enrolRequiresOnline = enrolRequiresOnline;
		this.mayChangePrices = mayChangePrices;
		this.canPurchase = canPurchase;
	}
}
