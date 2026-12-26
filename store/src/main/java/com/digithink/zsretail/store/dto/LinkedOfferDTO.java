package com.digithink.zsretail.store.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.12.0, the linked offers (docs/modules/promotion.md, "Linked offers"): what one offer did with the cart, for the messages
 * of the POS screen. What each line pays is in its own answer (CartCalculateResponseDTO.lineResults: giftQuantity). An offer
 * the cart does not buy is not listed.
 */
@Data
@NoArgsConstructor
public class LinkedOfferDTO {

	private Long promotionId;
	private String promotionName;
	private String promotionCode;

	/** FREE_QUANTITY (the gift is free) or PERCENTAGE_DISCOUNT (the gift at discountPercentage). */
	private String benefitType;
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double discountPercentage;

	/** What the till calls the gift: the promotion's gift label, else its name. */
	private String giftLabel;

	/** The pieces given: free, or at the percentage. */
	private int given;

	/** The gifts the cart has bought and not received: so many more pieces of the gift's articles would be given ("add one"). */
	private int available;

	/** The gifts used on a piece that kept its own price, better than the offer's: nothing to do. */
	private int keptOwnPrice;
	/** The item of the first line that kept its own price, for the message; absent when keptOwnPrice is 0. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Long keptOwnPriceItemId;
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String keptOwnPriceItemName;

	/**
	 * The gifts not given because the cheapest piece is on a line with a discount typed by hand: that discount must be taken
	 * off for the gift to be given. The line's item, for the message.
	 */
	private int typedDiscount;
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Long typedDiscountItemId;
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String typedDiscountItemName;

	/**
	 * An offer by the ticket's amount, with a piece of the gift's articles in the cart: what the ticket still misses for that piece
	 * to be given, in TND ("Encore 20,000 pour ..."). Null: every other case.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double missingAmount;
}
