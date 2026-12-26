package com.digithink.zsretail.core.model.enumeration;

import com.digithink.zsretail.core.model.Promotion;

/**
 * 3.12.0: the kinds of promotion that their type does not name clearly: a progressive promotion is stored as a
 * QUANTITY_PROMOTION, a linked offer by its scope. One definition for the filter of the promotions list, the promotions
 * report and the event log. Null: any other promotion, named by its type.
 */
public enum PromotionKind {
	PROGRESSIVE("Remise progressive par pièce"),
	LINKED("Avantage sur d'autres articles");

	/** Its name in the event log, the one of the promotion form's card. */
	private final String label;

	PromotionKind(String label) {
		this.label = label;
	}

	public String getLabel() {
		return label;
	}

	public static PromotionKind of(Promotion promotion) {
		return promotion == null ? null : of(promotion.getPromotionType(), promotion.getBenefitType());
	}

	public static PromotionKind of(PromotionType type, PromotionBenefitType benefit) {
		return type == PromotionType.LINKED_OFFER ? LINKED : benefit == PromotionBenefitType.PROGRESSIVE_DISCOUNT ? PROGRESSIVE : null;
	}
}
