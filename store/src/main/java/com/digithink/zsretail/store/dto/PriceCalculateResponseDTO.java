package com.digithink.zsretail.store.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Response body for POST /price-calculate
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PriceCalculateResponseDTO {

	private Long itemId;

	/** Final unit price (HT — excluding VAT). Always set. */
	private Double unitPrice;

	/** Whether the original source price included VAT. */
	private Boolean priceIncludesVat;

	/** Percentage discount to apply on the unit price (0–100). From SalesDiscount or PERCENTAGE_DISCOUNT promotion. */
	private Double discountPercentage;

	/** Fixed monetary discount (HT) to apply per unit. From FIXED_DISCOUNT promotion. */
	private Double discountAmount;

	/**
	 * FREE_QUANTITY promotion: the free pieces among the line's pieces (the quantity asked is all the pieces, the free
	 * ones included; decision of 2026-10-12, a free piece is never added on top), repeated for each group of N + M pieces.
	 * Buy 2 get 1: quantity 2 → 0, 3 → 1, 6 → 2, 9 → 3.
	 */
	private Integer freeQuantity;

	/**
	 * FREE_QUANTITY promotion: the free pieces of the group in progress still to scan, for a hint "1 more piece is free".
	 * Buy 2 get 1: quantity 2 or 5 → 1; 3, 4 or 6 → 0.
	 */
	private Integer freeQuantityAvailable;

	/**
	 * The FREE_QUANTITY promotion of freeQuantity / freeQuantityAvailable: the one applied, or (0 free piece yet, Q = N)
	 * the one that applies from one more piece, while the line is priced without it (promotionId is then another
	 * promotion or none).
	 */
	private Long freePromotionId;
	private String freePromotionName;

	/** ID of the applied promotion — use this to persist promotion_id on the sales line. */
	private Long promotionId;

	/** Name of the applied promotion (null if no promotion applied). */
	private String promotionName;

	/** Code of the applied promotion (null if no promotion applied). */
	private String promotionCode;

	/** Promotion type enum name (SIMPLE_DISCOUNT, QUANTITY_PROMOTION). Null if no promotion. */
	private String promotionType;

	/**
	 * Pricing source:
	 *   "SALES_PRICE"    – price from SalesPrice table (ERP)
	 *   "SALES_DISCOUNT" – base item price with SalesDiscount (ERP)
	 *   "PROMOTION"      – base item price with a configured promotion
	 *   "BASE_PRICE"     – item unit price, no special pricing
	 */
	private String source;

	/**
	 * 3.1.0 (rule 6a): true when this answer depends on the other cart lines (it differs from the line priced alone),
	 * false when it does not; null when the line was priced alone (no cart lines sent).
	 */
	private Boolean acrossLines;

	/**
	 * 3.10.0, F2: true when this price comes from a promotion for loyalty members (the till marks the line); else absent. 3.12.0: on
	 * a line with a gift at a percentage, the price of its other pieces.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Boolean memberPrice;

	// 3.6.0, conventions step 2, part B2: each field only when set (a call without a card answers the JSON of before)

	/**
	 * This line's price comes from a promotion reserved to this convention (run 2 beat the public price). 3.12.0: or, on a line with
	 * a gift at a percentage (promotionId: the offer), the price of its other pieces: the line counts for the card's limit.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Long conventionId;
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String conventionCode;
	/** POST /price-calculate: the convention of the card sent, when resolved (absent in a cart pass's lineResults). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private ConventionPriceInfoDTO convention;
	/** POST /price-calculate: why the card sent gives nothing (the line priced as without it). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private ConventionRefusalDTO conventionRefusal;

	/**
	 * 3.6.0, limits L2, POST /price-calculate: the card against its convention's configured limits (none configured:
	 * absent). A limit reached: the line priced public, the card kept on the ticket.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private ConventionLimitDTO conventionLimit;

	/**
	 * 3.6.0, limits L2, in a cart pass's lineResults: what this line counts toward the card's amount per month (TTC,
	 * after the ticket discount; its share g when capped), for the till to send back with the sale (L3). Only for a
	 * card whose convention has a limit, on a line that counts.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double conventionAmount;

	/**
	 * 3.11.0 (ZEN, "Remise supplémentaire"): the extra percentage of the applied promotion, only when it is in force and
	 * taken on this line; else absent. It is already in the line's one discount (discountPercentage, or discountAmount for
	 * the whole line): never to be applied again, only shown and sent back with the sale.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double promotionExtraPercentage;

	/**
	 * 3.12.0, topic 3: a line a progressive promotion takes: its pieces by percentage, the highest first ("1 piece at 30 %, 1
	 * at 10 %"), for the screen only. The line's discount is discountAmount, one amount for the line, VAT included (absent
	 * when every piece of the line is at 0 %); no discountPercentage. Absent for every other line.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private java.util.List<PromotionStepDTO> promotionSteps;

	/**
	 * 3.12.0, topic 4c: a line at a fixed amount per piece: that amount for one piece, for the screen only ("5 per piece"). The
	 * line's discount is discountAmount, one amount for the line: the amount on each of its paid pieces, the remise
	 * supplémentaire in it. Absent for every other line.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double discountAmountPerPiece;

	/**
	 * 3.12.0, the linked offers: the pieces of this line that are the gift of a linked offer. Free: they are in freeQuantity,
	 * under freePromotionId. At a percentage (giftPercentage): the line's discountAmount holds it, one amount for the line under
	 * the offer's promotionId, with what the line's other pieces take off. Absent for every other line.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Integer giftQuantity;
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double giftPercentage;
}
