package com.digithink.zsretail.core.link.dto;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Body of POST /ho/heartbeat (task 1.4), sent by the store's HeadOfficeClient. Task 3.6: also what the store owns, so
 * the head office knows it; a store of an older version sends the version only (the head office shows it as unknown).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class HeadOfficeHeartbeatDTO {

	/** The store's application version (app.version). */
	private String appVersion;

	/** Task 3.6: DataDomain name to DataOwner name, every domain (GET /config "ownership"); absent from older stores. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Map<String, String> ownership;

	/** Task 3.6: SalesUpstream names, empty = nowhere (GET /config "salesUpstreams"); absent from older stores. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private List<String> salesUpstreams;

	/**
	 * 3.10.0: whether the store's loyalty is switched on (LOYALTY_ENABLED): the head office sends the promotions for
	 * loyalty members only to a store that uses them (HoPromotionService.receivesMembers); absent from older stores.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Boolean loyaltyEnabled;

	/**
	 * 3.12.0 (ZEN): where this store is with the head office's list of payment methods; only from a store whose payment methods
	 * are the head office's. An older head office ignores it.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private PaymentMethods paymentMethods;

	/**
	 * 3.12.0 (ZEN): the last change of the discounts per item this store has (its cursor; 0: none yet); only once the head office
	 * told it has some. An older head office ignores it.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Long itemDiscountsVersion;

	/**
	 * 3.12.0 (ZEN): the settings of this store the head office may send, as they are now, and what became of the ones it sent; only
	 * when they are not the ones the head office has (its mark, told in the answer). An older head office ignores it.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private StoreSettings storeSettings;

	/**
	 * 3.12.0 (ZEN): the sellers of this store and where it is with the head office's list; only from a store whose sellers are the
	 * head office's, and only when the head office does not know it yet (its mark, told in the answer). An older one ignores it.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Sellers sellers;

	/**
	 * 3.13.0: the company information of this store the head office may send, told as {@link #storeSettings} is, by the code of
	 * each field (CompanyField); the logo by its mark only, never the image. An older head office ignores it.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private StoreSettings companyInfo;

	/** docs/modules/sellers.md, "What a store tells". */
	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	@JsonInclude(JsonInclude.Include.NON_NULL)
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class Sellers {

		/** The reason of a list the store could not write for a technical cause (its database): it tries again at each heartbeat. */
		public static final String TECHNICAL_ERROR = "TECHNICAL_ERROR";

		/** 16 characters of the content: the head office keeps it and tells it back. */
		private String mark;
		/** The version of the list applied since the store's start; null: none. */
		private String version;
		/** The version of the last list refused, or not written, and why; null: it was not. */
		private String refusedVersion;
		private String reason;
		private Map<String, String> details;
		/** SELLER_MODE is MANDATORY there. */
		private boolean mandatory;
		/** Every seller of the store, by code. */
		private List<SellerRow> rows;
	}

	/** A seller of a store. */
	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	@JsonInclude(JsonInclude.Include.NON_NULL)
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class SellerRow {
		private String code;
		private String name;
		private boolean active;
		/** The head office's seller this one is (SellerListDTO.Seller.key); null: the store's own. */
		private String key;
	}

	/** {@code docs/modules/store-settings.md}, "What a store tells". */
	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class StoreSettings {

		/** The number of a setting the store could not write for a technical cause (its database): it tries again. */
		public static final String TECHNICAL_ERROR = "TECHNICAL_ERROR";
		/** 3.13.0: not refused: a rule of the drawer waits until no session is open in the store, which tries it at each heartbeat. */
		public static final String SESSION_OPEN = "SESSION_OPEN";

		/** 16 characters of the content: the head office keeps it and tells it back. */
		private String mark;
		/** Code to value, the settings of the catalogue this store has. */
		private Map<String, String> values;
		/** Code to the last revision applied or refused. */
		private Map<String, Long> received;
		/** Code to why the last revision was refused; without the ones applied. */
		private Map<String, Refusal> refused;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	@JsonInclude(JsonInclude.Include.NON_NULL)
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class Refusal {
		/** The refusal's code (CodedRefusal), REFUSED without one. */
		private String reason;
		private String message;
		private Map<String, Object> params;
	}

	/** The version of the list the store applied since its start; and, when the last list was refused, its version and why. */
	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	@JsonInclude(JsonInclude.Include.NON_NULL)
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class PaymentMethods {

		/**
		 * The reason of a list the store could not write for a technical cause (its database: a deadlock, a timeout, a
		 * constraint), with {@code details} {kind, error}: not a refusal of the list, the store tries again at each heartbeat.
		 */
		public static final String TECHNICAL_ERROR = "TECHNICAL_ERROR";

		private String version;
		private String refusedVersion;
		/** CODE_OTHER_TYPE, BEHAVIOUR_USED... (docs/modules/payment-methods-head-office.md). */
		private String reason;
		private Map<String, String> details;
		/**
		 * After the review: the code of each fixed method of the store (PaymentMethodType name to code), as it is now. A list of
		 * the head office gives them the head office's codes, the ones the store then sends to the ERP at each closing: the head
		 * office shows which store changes which code. Absent when the store could not read them.
		 */
		private Map<String, String> codes;

		public PaymentMethods(String version, String refusedVersion, String reason, Map<String, String> details) {
			this(version, refusedVersion, reason, details, null);
		}
	}

	/** As sent before 3.10.0. */
	public HeadOfficeHeartbeatDTO(String appVersion, Map<String, String> ownership, List<String> salesUpstreams) {
		this(appVersion, ownership, salesUpstreams, null, null, null, null, null, null);
	}

	/** The version only, as sent before task 3.6. */
	public HeadOfficeHeartbeatDTO(String appVersion) {
		this.appVersion = appVersion;
	}
}
