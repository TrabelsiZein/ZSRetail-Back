package com.digithink.zsretail.store.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.12.0, topic 3 (docs/modules/promotion.md, "The progressive promotion"): so many pieces of a line at one percentage of
 * its progressive promotion (PriceCalculateResponseDTO.promotionSteps), for the screen only: the line's discount is its
 * discountAmount.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PromotionStepDTO {

	/** The percentage these pieces have; 0: counted by the promotion, at full price. */
	private double percentage;
	private int pieces;
}
