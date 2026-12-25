package com.digithink.zsretail.core.model.enumeration;

/**
 * 3.12.0, the linked offers (docs/modules/promotion.md, "Linked offers"): what a part of the offer is: the articles to buy
 * (BUY), the articles the gift is taken from (GIFT). Offer 5, "A + B gives C free": BUY is A, BUY_2 is B (a piece of each is
 * needed), GIFT is C; an offer with a BUY_2 row is one of that kind. The constant name is what the database stores
 * (promotion_part.part).
 */
public enum PromotionPartRole {
	BUY, BUY_2, GIFT
}
