package com.digithink.zsretail.core.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.11.0: the offer of the promotion form while it is typed (POST /promotion/example), each field optional. The two kinds are
 * read as text and the quantities as numbers, so that a draft not finished is never an error: a value that means nothing
 * gives no example.
 */
@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class PromotionExampleRequestDTO {

	/** SIMPLE_DISCOUNT, QUANTITY_PROMOTION or CART_DISCOUNT. */
	private String promotionType;
	/** PERCENTAGE_DISCOUNT, FIXED_DISCOUNT, FREE_QUANTITY or, 3.12.0, PROGRESSIVE_DISCOUNT. */
	private String benefitType;
	private Double discountPercentage;
	private Double discountAmount;
	/** 3.12.0, topic 4c: the fixed amount is taken on each piece of the line; read with a fixed amount on the items only. */
	private Boolean discountPerPiece;
	private Double minimumQuantity;
	private Double freeQuantity;
	private Double minimumAmount;
	/** The benefit goes to another item ("buy N of A, get B"); read on a quantity promotion only, as the save does. */
	private Boolean otherItem;
	private Double extraDiscountPercentage;
	/** 3.12.0, topic 3: a progressive promotion's steps ("2:10;3:30;4:40") and what follows the last piece (NEW_CYCLE, KEEP_LAST). */
	private String progressiveSteps;
	private String progressiveAfterLast;
}
