package com.digithink.zsretail.core.service;

import java.util.Objects;

import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionAfterLast;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.utils.PromotionSteps;

/**
 * 3.12.0, topic 3 (docs/modules/promotion.md, "The progressive promotion"): what the save asks of a progressive promotion
 * (benefitType PROGRESSIVE_DISCOUNT), and what it sets itself. Refused with 400 {error, code, params}:
 * <ul>
 * <li>PROMOTION_STEPS (reason: EMPTY, FORMAT, MISSING_STEP with piece: the piece number expected, PERCENTAGE, NO_DISCOUNT,
 * TOO_MANY with most: the last piece number allowed): the steps are not "every piece from the 2nd to the last one with its
 * percentage, 0 allowed, one above 0" (PromotionSteps);</li>
 * <li>PROMOTION_STEPS_KIND (kind: CART, CROSS_PRODUCT, or the promotion type sent): never a discount on the whole ticket,
 * never on another item ("buy A, get B"), always a quantity promotion.</li>
 * </ul>
 * A convention, the loyalty members and the remise supplémentaire refuse the kind in their own rules
 * (CONVENTION_PROMOTION_KIND, PROMOTION_MEMBERS_KIND, PROMOTION_EXTRA_KIND: kind PROGRESSIVE_DISCOUNT).
 * <p>
 * Set by the save: the steps in their stored writing, "a new cycle" when nothing says what follows the last piece, the minimum
 * quantity (the first piece with a percentage above 0: below it the promotion takes no line), no percentage, amount nor free
 * quantity. Any other promotion keeps neither steps nor what follows them.
 */
public final class PromotionStepsRule {

	public static final String STEPS = "PROMOTION_STEPS";
	public static final String KIND = "PROMOTION_STEPS_KIND";

	private PromotionStepsRule() {
	}

	public static boolean progressive(Promotion promotion) {
		return promotion != null && promotion.getBenefitType() == PromotionBenefitType.PROGRESSIVE_DISCOUNT;
	}

	/** At the save, once the promotion is normalised. */
	public static void apply(Promotion promotion) {
		if (!progressive(promotion)) {
			promotion.setProgressiveSteps(null);
			promotion.setProgressiveAfterLast(null);
			return;
		}
		if (promotion.getScope() == PromotionScope.CART || promotion.getPromotionType() == PromotionType.CART_DISCOUNT) {
			throw ConventionException.refused(KIND, "A discount on the whole ticket cannot be progressive.", "kind", "CART");
		}
		if (promotion.getGetItem() != null || promotion.getGetNavItemNo() != null) {
			throw ConventionException.refused(KIND, "A promotion on another item (buy A, get B) cannot be progressive.", "kind",
					"CROSS_PRODUCT");
		}
		if (promotion.getPromotionType() != PromotionType.QUANTITY_PROMOTION) {
			throw ConventionException.refused(KIND, "A progressive promotion is a quantity promotion.", "kind",
					String.valueOf(promotion.getPromotionType()));
		}
		String text = promotion.getProgressiveSteps();
		PromotionSteps.Refusal refusal = PromotionSteps.refusalOf(text);
		if (refusal == PromotionSteps.Refusal.MISSING_STEP) {
			int piece = PromotionSteps.missingPieceOf(text);
			throw ConventionException.refused(STEPS, "The steps of a progressive promotion name every piece from the 2nd to the"
					+ " last one: piece " + piece + " has no step.", "reason", refusal.name(), "piece", piece);
		}
		if (refusal == PromotionSteps.Refusal.TOO_MANY) {
			throw ConventionException.refused(STEPS, "The steps of a progressive promotion stop at piece "
					+ PromotionSteps.LAST_PIECE_MOST + " at most.", "reason", refusal.name(), "most", PromotionSteps.LAST_PIECE_MOST);
		}
		if (refusal != null) {
			throw ConventionException.refused(STEPS, message(refusal), "reason", refusal.name());
		}
		PromotionAfterLast after = promotion.getProgressiveAfterLast() == null ? PromotionAfterLast.NEW_CYCLE
				: promotion.getProgressiveAfterLast();
		PromotionSteps steps = PromotionSteps.parse(text, after);
		promotion.setProgressiveSteps(steps.text());
		promotion.setProgressiveAfterLast(after);
		promotion.setMinimumQuantity(steps.first());
		promotion.setDiscountPercentage(null);
		promotion.setDiscountAmount(null);
		promotion.setFreeQuantity(null);
	}

	private static String message(PromotionSteps.Refusal refusal) {
		switch (refusal) {
			case EMPTY:
				return "A progressive promotion needs its steps: the percentage of each piece from the 2nd one.";
			case FORMAT:
				return "The steps of a progressive promotion are written piece:percentage, separated by ';' (2:10;3:30).";
			case PERCENTAGE:
				return "A step's percentage is between 0 and 100, with 2 decimals at most.";
			default:
				return "A progressive promotion needs one step with a percentage above 0.";
		}
	}

	// ─── A promotion already used in a sale (PromotionService.validateUpdateAllowed) ─────────────

	/** The steps as the save would store them; null: none, or not readable (the save then refuses them). */
	public static String wantedSteps(Promotion promotion) {
		PromotionSteps steps = progressive(promotion) ? PromotionSteps.parse(promotion.getProgressiveSteps(), null) : null;
		return steps == null ? null : steps.text();
	}

	/** What follows the last piece, as the save would store it; null for any other promotion. */
	public static PromotionAfterLast wantedAfterLast(Promotion promotion) {
		return !progressive(promotion) ? null
				: promotion.getProgressiveAfterLast() == null ? PromotionAfterLast.NEW_CYCLE : promotion.getProgressiveAfterLast();
	}

	/** The minimum quantity as the save would store it: the steps' own for a progressive promotion, else the one sent. */
	public static Integer wantedMinimum(Promotion promotion) {
		PromotionSteps steps = progressive(promotion) ? PromotionSteps.parse(promotion.getProgressiveSteps(), null) : null;
		return steps == null ? promotion.getMinimumQuantity() : (Integer) steps.first();
	}

	/** The steps and what follows them are the same on both, as the save would store them. */
	public static boolean same(Promotion stored, Promotion updated) {
		return Objects.equals(wantedSteps(stored), wantedSteps(updated))
				&& wantedAfterLast(stored) == wantedAfterLast(updated);
	}
}
