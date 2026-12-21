package com.digithink.zsretail.store.dto;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import com.digithink.zsretail.core.dto.PromotionOfItemDTO;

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
}
