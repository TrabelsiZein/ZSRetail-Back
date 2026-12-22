package com.digithink.zsretail.store.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import com.digithink.zsretail.core.dto.PromotionOfItemDTO;

import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.11.0 (ZEN, point 5): the promotions of one item in a store, as the till prices it (POST /price-calculate/explain, the
 * body of the price call; GET /price-calculate/explain/{itemId}, a ticket without anything). docs/modules/promotion.md,
 * "The promotions of an item".
 */
@Data
@NoArgsConstructor
public class ItemPromotionsExplanationDTO {

	private Long itemId;
	private BigDecimal quantity;
	/** The answer of the price call itself (POST /price-calculate with the same body): the winner and the price. */
	private PriceCalculateResponseDTO price;
	/** The promotion that prices the line (price.promotionId when its source is PROMOTION); null: none. */
	private Long appliedPromotionId;
	/** The line before any discount, VAT included: unit price with the item's VAT × quantity, to the millime. */
	private Double lineGross;
	/** The line's discount in money, as the till and the sale save compute it (LineDiscounts); free pieces apart. */
	private Double lineDiscount;
	/** lineGross − lineDiscount: the price after promotion. */
	private Double lineNet;
	/** Every promotion in force or to come that reaches the item: applied first, then by level and priority. */
	private List<PromotionOfItemDTO> promotions = new ArrayList<>();
	/** 3.12.0: the item's own discount in force today (item_discount); left out when it has none. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private ItemDiscountInForce itemDiscount;

	/** 3.12.0: a discount of the item, not a promotion. */
	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class ItemDiscountInForce {
		private BigDecimal percentage;
		private LocalDate startDate;
		/** Its last day; null: permanent. */
		private LocalDate endDate;
		/** It is the discount of the line (price.discountPercentage); false: a promotion or the ERP's discount is. */
		private boolean applied;
	}
}
