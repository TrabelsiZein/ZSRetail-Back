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
	/** PERCENTAGE_DISCOUNT, FIXED_DISCOUNT or FREE_QUANTITY. */
	private String benefitType;
	private Double discountPercentage;
	private Double discountAmount;
	private Double minimumQuantity;
	private Double freeQuantity;
	private Double minimumAmount;
	/** The benefit goes to another item ("buy N of A, get B"); read on a quantity promotion only, as the save does. */
	private Boolean otherItem;
	private Double extraDiscountPercentage;
}
