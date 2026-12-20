package com.digithink.zsretail.core.model.enumeration;

/**
 * 3.10.0 (ZEN, docs/modules/promotion.md, "Soldé condition"): the articles of its target a promotion is for, by the price
 * they are sold at (LoyaltyEligibility.clearancePrice: the price the till shows with the public price struck through).
 * ALL is stored as null, as every promotion of before.
 */
public enum PromotionClearance {
	ALL, CLEARANCE_ONLY, NOT_CLEARANCE
}
