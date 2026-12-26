package com.digithink.zsretail.headoffice.dto;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Head office plan, task 3.3: the stores a promotion is addressed to. Request: {"allStores": true} or
 * {"allStores": false, "storeIds": [1, 2]}. Answer: the same plus the promotion and the stores' code and name.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class PromotionTargetsDTO {

	/** promotion.id at the head office; answer only. */
	private Long promotionId;

	/** Promotion code; answer only. */
	private String code;

	/** True: every store, including stores created later. */
	private Boolean allStores;

	/** ho_store ids when not every store, sorted. */
	private List<Long> storeIds = new ArrayList<>();

	/** {id, code, name, active, ownership} of each listed store; answer only (the single promotion view). */
	private List<StoreOptionDTO> stores;

	/**
	 * 3.11.0 (ZEN): of the active stores the promotion is addressed to (every store included), those that receive it without
	 * its extra percentage, too old for it (Store.isPromotionExtraIgnored), by code; answer only (the single promotion view),
	 * only for a promotion with an extra, empty when every store gives it.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private List<StoreWithoutExtraDTO> storesWithoutExtra;

	/**
	 * 3.12.0, topic 3: the active stores the promotion is addressed to that do not receive it, their version too old for a
	 * progressive promotion (HoPromotionService.receivesProgressive), by code; answer only (the single promotion view), only
	 * for a progressive promotion, empty when every store receives it.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private List<StoreWithoutExtraDTO> storesTooOld;

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class StoreWithoutExtraDTO {
		private Long id;
		private String code;
		private String name;
		/** The version it reported last. */
		private String appVersion;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class StoreOptionDTO {
		private Long id;
		private String code;
		private String name;
		private Boolean active;

		/**
		 * Task 3.6: what the store reported it owns (DataDomain to DataOwner); null when unknown. A store whose
		 * PROMOTIONS owner is LOCAL owns its promotions and never pulls them: it is accepted in the list anyway.
		 */
		private Map<String, String> ownership;
	}
}
