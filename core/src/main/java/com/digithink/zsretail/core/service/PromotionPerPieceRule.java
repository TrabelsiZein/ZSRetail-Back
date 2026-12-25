package com.digithink.zsretail.core.service;

import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;

/**
 * 3.12.0, topic 4c (docs/modules/promotion.md, "A fixed amount per piece"): what the save asks of a fixed amount taken on each
 * piece (discountPerPiece), and what it sets itself. Kept only on a fixed amount (benefitType FIXED_DISCOUNT): any other
 * promotion, and a fixed amount without it, store null: once for the line, as before. Refused with 400 {error, code, params}:
 * <ul>
 * <li>PROMOTION_PER_PIECE_KIND (kind: CART): a discount on the whole ticket has no pieces;</li>
 * <li>PROMOTION_PER_PIECE_KIND (kind: CROSS_PRODUCT): the amount of a promotion on another item ("buy A, get B") is taken on
 * each piece of B already.</li>
 * </ul>
 * The loyalty members, a convention and the remise supplémentaire take it as any fixed amount.
 */
public final class PromotionPerPieceRule {

	public static final String KIND = "PROMOTION_PER_PIECE_KIND";

	private PromotionPerPieceRule() {
	}

	/** At the save, once the promotion is normalised. */
	public static void apply(Promotion promotion) {
		if (wanted(promotion) == null) {
			promotion.setDiscountPerPiece(null);
			return;
		}
		if (promotion.getScope() == PromotionScope.CART || promotion.getPromotionType() == PromotionType.CART_DISCOUNT) {
			throw ConventionException.refused(KIND, "A discount on the whole ticket cannot be an amount per piece.", "kind", "CART");
		}
		if (promotion.getGetItem() != null || promotion.getGetNavItemNo() != null) {
			throw ConventionException.refused(KIND, "A promotion on another item (buy A, get B) takes its amount on each piece"
					+ " already.", "kind", "CROSS_PRODUCT");
		}
		promotion.setDiscountPerPiece(Boolean.TRUE);
	}

	/** What the save would store: true for a fixed amount asked per piece, else null (PromotionService.validateUpdateAllowed). */
	public static Boolean wanted(Promotion promotion) {
		return promotion.getBenefitType() == PromotionBenefitType.FIXED_DISCOUNT
				&& Boolean.TRUE.equals(promotion.getDiscountPerPiece()) ? Boolean.TRUE : null;
	}
}
