package com.digithink.zsretail.core.service;

import java.time.LocalDate;

import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;

/**
 * 3.11.0 (ZEN): the save rule of a promotion's extra discount, "Remise supplémentaire" (docs/modules/promotion.md), called
 * by PromotionService.save at every save, so it is checked again when the promotion's own dates or kind change. A refusal
 * is a 400 {error, code, params}:
 * <ul>
 * <li>PROMOTION_EXTRA_PERCENTAGE: not above 0 and below 100, or dates without a percentage;</li>
 * <li>PROMOTION_EXTRA_KIND (kind: FREE_QUANTITY, CROSS_PRODUCT, CART);</li>
 * <li>PROMOTION_EXTRA_DATES (reason: START_REQUIRED, END_BEFORE_START, BEFORE_PROMOTION, AFTER_PROMOTION).</li>
 * </ul>
 */
final class PromotionExtraRule {

	private PromotionExtraRule() {
	}

	/**
	 * Before a save, once the promotion is normalised: the three fields set from what was sent and stored (null for a new
	 * promotion), then checked. The percentage absent: the stored extra kept, a date sent alone changing that date; 0: the
	 * extra removed; a percentage sent: its two dates as sent with it, so that an empty end removes the stored one.
	 */
	static void apply(Promotion promotion, Promotion stored) {
		Double percentage = promotion.getExtraDiscountPercentage();
		if (percentage != null && percentage == 0) {
			promotion.setExtraDiscountPercentage(null);
			promotion.setExtraStartDate(null);
			promotion.setExtraEndDate(null);
			return;
		}
		if (percentage == null && stored != null && stored.getExtraDiscountPercentage() != null) {
			percentage = stored.getExtraDiscountPercentage();
			promotion.setExtraDiscountPercentage(percentage);
			if (promotion.getExtraStartDate() == null) {
				promotion.setExtraStartDate(stored.getExtraStartDate());
			}
			if (promotion.getExtraEndDate() == null) {
				promotion.setExtraEndDate(stored.getExtraEndDate());
			}
		}
		if (percentage == null && promotion.getExtraStartDate() == null && promotion.getExtraEndDate() == null) {
			return; // no extra: every promotion of before
		}
		if (percentage == null || !(percentage > 0 && percentage < 100)) {
			throw ConventionException.refused("PROMOTION_EXTRA_PERCENTAGE",
					"The extra discount needs a percentage above 0 and below 100.");
		}
		checkKind(promotion);
		checkDates(promotion);
	}

	private static void checkKind(Promotion promotion) {
		if (promotion.getScope() == PromotionScope.CART || promotion.getPromotionType() == PromotionType.CART_DISCOUNT) {
			throw ConventionException.refused("PROMOTION_EXTRA_KIND",
					"A discount on the whole ticket cannot have an extra discount.", "kind", "CART");
		}
		if (promotion.getBenefitType() == PromotionBenefitType.FREE_QUANTITY) {
			throw ConventionException.refused("PROMOTION_EXTRA_KIND",
					"A free-piece promotion (buy N, get M free) cannot have an extra discount.", "kind", "FREE_QUANTITY");
		}
		if (promotion.getBenefitType() == PromotionBenefitType.PROGRESSIVE_DISCOUNT) { // 3.12.0, topic 3
			throw ConventionException.refused("PROMOTION_EXTRA_KIND", "A progressive promotion cannot have an extra discount.",
					"kind", "PROGRESSIVE_DISCOUNT");
		}
		if (promotion.getGetItem() != null || promotion.getGetNavItemNo() != null) {
			throw ConventionException.refused("PROMOTION_EXTRA_KIND",
					"A promotion on another item (buy A, get B) cannot have an extra discount.", "kind", "CROSS_PRODUCT");
		}
	}

	/** The extra's days are days of the promotion; a promotion without a start or an end sets no limit on that side. */
	private static void checkDates(Promotion promotion) {
		LocalDate start = promotion.getExtraStartDate();
		LocalDate end = promotion.getExtraEndDate();
		LocalDate first = promotion.getStartDate();
		LocalDate last = promotion.getEndDate();
		if (start == null) {
			throw dates("START_REQUIRED", "The extra discount needs a start date.", promotion);
		}
		if (end != null && end.isBefore(start)) {
			throw dates("END_BEFORE_START", "The extra discount ends (" + end + ") before it starts (" + start + ").",
					promotion);
		}
		if (first != null && start.isBefore(first)) {
			throw dates("BEFORE_PROMOTION", "The extra discount starts on " + start + ", before the promotion (" + first
					+ "): change the dates of the extra discount or remove it.", promotion);
		}
		if (last != null && (start.isAfter(last) || end != null && end.isAfter(last))) {
			throw dates("AFTER_PROMOTION", "The extra discount " + (start.isAfter(last) ? "starts on " + start
					: "ends on " + end) + ", after the end of the promotion (" + last
					+ "): change the dates of the extra discount or remove it.", promotion);
		}
	}

	private static ConventionException dates(String reason, String message, Promotion promotion) {
		return ConventionException.refused("PROMOTION_EXTRA_DATES", message, "reason", reason,
				"start", text(promotion.getExtraStartDate()), "end", text(promotion.getExtraEndDate()),
				"promotionStart", text(promotion.getStartDate()), "promotionEnd", text(promotion.getEndDate()));
	}

	private static String text(LocalDate date) {
		return date == null ? null : date.toString();
	}
}
