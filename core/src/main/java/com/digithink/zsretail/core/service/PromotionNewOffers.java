package com.digithink.zsretail.core.service;

import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.model.Promotion;

/**
 * 3.12.0: the kinds of promotion that promotion.new-offers.enabled opens (docs/modules/promotion.md, "The switch of the new
 * offers"). Off, PromotionService refuses with 400 {error, code PROMOTION_NEW_OFFERS_OFF, params {kind}} the save of one, but the
 * one that only stops it. A deletion and a promotion received from the headoffice never ask.
 */
public final class PromotionNewOffers {

	public static final String OFF = "PROMOTION_NEW_OFFERS_OFF";

	private PromotionNewOffers() {
	}

	/** PROGRESSIVE, LINKED or PER_PIECE, as the save would store it; null: a kind of 3.11.0. */
	public static String kindOf(Promotion promotion) {
		return promotion == null ? null
				: PromotionLinkedRule.wanted(promotion) ? "LINKED"
						: PromotionStepsRule.progressive(promotion) ? "PROGRESSIVE"
								: PromotionPerPieceRule.wanted(promotion) != null ? "PER_PIECE" : null;
	}

	static ConventionException refused(String kind) {
		return ConventionException.refused(OFF, "This kind of promotion is not switched on here: it can only be deactivated or"
				+ " deleted.", "kind", kind);
	}
}
