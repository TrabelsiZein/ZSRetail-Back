package com.digithink.zsretail.core.model.enumeration;

/**
 * 3.12.0, the linked offers (docs/modules/promotion.md, "Linked offers"): what a part of the offer is: the articles to buy
 * (BUY), the articles the gift is taken from (GIFT). The constant name is what the database stores (promotion_part.part).
 */
public enum PromotionPartRole {
	BUY, GIFT
}
