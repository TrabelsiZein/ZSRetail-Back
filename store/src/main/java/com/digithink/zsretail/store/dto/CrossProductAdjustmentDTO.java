package com.digithink.zsretail.store.dto;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One "buy N of A, benefit on B" the cart gives, for the till's messages only (3.12.0): the benefit itself is in B's own
 * answer (CartCalculateResponseDTO.lineResults: its free pieces, or its amount), which holds the line's one winner. So the
 * pieces to apply are 0 here for every B of the cart: a till of before, which applied this list, adds nothing.
 */
@Data
@NoArgsConstructor
public class CrossProductAdjustmentDTO {

	private Long promotionId;
	private String promotionName;
	private String promotionCode;

	/** PERCENTAGE_DISCOUNT | FIXED_DISCOUNT | FREE_QUANTITY */
	private String benefitType;

	// ── Get item (benefit target) ────────────────────────────────────────────
	private Long getItemId;
	private String getItemCode;
	private String getItemName;
	/** Base unit price excluding VAT (a till of before 3.1.0 builds its auto-added free line with it). */
	private Double getItemUnitPrice;
	private Integer getItemDefaultVat;

	/** floor(buyLineQty / minimumQuantity), summed over all matching buy lines. */
	private Integer entitledUnits;

	/**
	 * FREE_QUANTITY only: entitledUnits × freeQuantity, the free pieces of Y the buy lines give, whether Y is in the cart
	 * or not. Kept with this meaning for a till of before 3.1.0 still running (it adds them as a line on top).
	 */
	private Integer freeUnits;

	/**
	 * FREE_QUANTITY only: 0 since 3.12.0 (before: the free pieces among the pieces of Y in the cart, now in Y's line).
	 */
	private Integer freeQuantity;

	/**
	 * FREE_QUANTITY only: the free pieces of Y still to scan (freeUnits less those given), for a hint; 0 when a "buy N, get M free"
	 * has Y's line: the piece would not be free.
	 */
	private Integer freeQuantityAvailable;

	/** PERCENTAGE_DISCOUNT only: percentage applied per entitled unit. */
	private Double discountPercentage;

	/** FIXED_DISCOUNT only: TND amount applied per entitled unit. */
	private Double discountAmount;

	/**
	 * 3.1.0 (ZEN): the benefit on any variant of this ERP item number (getItemId then null; getItemName the name of
	 * one of them).
	 */
	private String getNavItemNo;

	/**
	 * 3.1.0, FREE_QUANTITY: the benefit items in the cart (item id → pieces). 3.12.0: always 0. Empty when none is in the cart.
	 */
	private java.util.Map<Long, Integer> freeByItemId = new java.util.LinkedHashMap<>();

	/**
	 * 3.1.0, PERCENTAGE / FIXED: the benefit items in the cart (item id → units). 3.12.0: always 0. Empty when none is in the cart.
	 */
	private java.util.Map<Long, Integer> entitledByItemId = new java.util.LinkedHashMap<>();
}
