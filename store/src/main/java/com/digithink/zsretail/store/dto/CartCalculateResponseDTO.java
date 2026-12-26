package com.digithink.zsretail.store.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.ArrayList;
import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Response body for POST /cart-calculate
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CartCalculateResponseDTO {

	/** ID of the applied cart promotion — use this to persist promotion_id on the sales header. */
	private Long promotionId;

	/** Name of the applied cart promotion (null if none). */
	private String promotionName;

	/** Code of the applied cart promotion (null if none). */
	private String promotionCode;

	/** Monetary discount applied to the cart total (TTC). 0.0 if no promotion matched. */
	private Double cartDiscountAmount = 0.0;

	/** Percentage rate used if benefitType is PERCENTAGE_DISCOUNT. Null otherwise. */
	private Double discountPercentage;

	/** Cart total after applying the cart promotion. Equals cartTotal - cartDiscountAmount. */
	private Double finalTotal;

	/**
	 * Cross-product benefits triggered by the current cart lines
	 * ("buy N of A → benefit on Z"). Empty when none apply.
	 * Independent of the CART-scope promotion above.
	 */
	private List<CrossProductAdjustmentDTO> crossProductAdjustments = new ArrayList<>();

	/**
	 * 3.1.0 (rule 6a): every line of the cart, priced with the cart around it (by itemId; acrossLines tells whether it
	 * differs from the line priced alone); a cart of one item: its line priced alone (acrossLines false). A till of
	 * before ignores it.
	 */
	private List<PriceCalculateResponseDTO> lineResults = new ArrayList<>();

	/** 3.10.0, F2: true when the ticket discount above is a promotion for loyalty members; else absent. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Boolean memberPrice;

	// 3.6.0, conventions step 2, part B2: each field only when set (a call without a card answers the JSON of before)

	/** The ticket discount above is a promotion reserved to this convention (it beat the public one). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Long conventionId;
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String conventionCode;
	/** The convention of the card sent, when resolved. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private ConventionPriceInfoDTO convention;
	/** Why the card sent gives nothing (the cart priced as without it). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private ConventionRefusalDTO conventionRefusal;

	/**
	 * 3.6.0, limits L2: the card against its convention's configured limits (none configured: absent): reached (the
	 * cart priced public, the card kept), or AMOUNT_CAPPED (the convention lines and a reserved ticket discount given the
	 * share g of their benefit; the lines' conventionAmount add up to what was left).
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private ConventionLimitDTO conventionLimit;

	/**
	 * 3.12.0, the linked offers the cart buys ("for N pieces of A, one piece of B"): what each gave, what is still to add, what
	 * holds a gift back. Absent without one: the answer of before.
	 */
	@JsonInclude(JsonInclude.Include.NON_EMPTY)
	private List<LinkedOfferDTO> linkedOffers;
}
