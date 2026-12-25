package com.digithink.zsretail.core.utils;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;

/**
 * 3.11.0 (ZEN, docs/modules/promotion.md, "Remise supplémentaire"): the one place where a promotion's extra percentage is
 * worked out, always as one total discount for the line, the extra taken on what the promotion leaves. Nothing is rounded
 * between the two: 33 % then 15 % is 43.05 % exactly; a fixed amount is rounded once, at the end.
 */
public final class PromotionExtra {

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
	/** One millime: how far the two parts may be from the line's discount (its own rounding). */
	private static final double MILLIME = 0.001;

	private PromotionExtra() {
	}

	/** The promotion's extra percentage that day (its first and last day included; no end: with the promotion); else null. */
	public static Double on(Promotion promotion, LocalDate day) {
		Double extra = promotion.getExtraDiscountPercentage();
		if (extra == null || extra <= 0 || promotion.getExtraStartDate() == null
				|| day.isBefore(promotion.getExtraStartDate())
				|| promotion.getExtraEndDate() != null && day.isAfter(promotion.getExtraEndDate())) {
			return null;
		}
		return extra;
	}

	/** 50 then 20: 60. A percentage of 100 or more leaves nothing to take: unchanged. */
	public static double totalPercentage(double percentage, double extra) {
		if (percentage >= 100) {
			return percentage;
		}
		BigDecimal left = HUNDRED.subtract(BigDecimal.valueOf(percentage)).multiply(HUNDRED.subtract(BigDecimal.valueOf(extra)));
		return HUNDRED.subtract(left.movePointLeft(2)).doubleValue();
	}

	/**
	 * A fixed amount for the line then the extra on the rest of what the line pays (gross, VAT included, its paid pieces
	 * only), to the millime: 30 then 20 % on 200 is 64. An amount that takes the whole line: unchanged.
	 */
	public static double totalAmount(double amount, double extra, double gross) {
		return amount >= gross ? amount : Quantities.roundAmount(amount + (gross - amount) * extra / 100);
	}

	/**
	 * What the extra took in a sale line's discount, to the millime: 50 then 20 % on 100 is 10 of the 60. gross: what the
	 * line pays before its discount, VAT included, its paid pieces only; discount: the line's whole discount in money. Null
	 * when the promotion's part and the extra's do not add up to that discount (1 millime), or there is no extra's part.
	 */
	public static Double partOf(Promotion promotion, double extra, double gross, double discount) {
		return partOf(promotion, extra, gross, discount, null);
	}

	/** 3.12.0, topic 4c: paid, the line's paid pieces: a fixed amount per piece is taken on each of them. */
	public static Double partOf(Promotion promotion, double extra, double gross, double discount, BigDecimal paid) {
		if (promotion == null || extra <= 0 || extra >= 100) {
			return null;
		}
		double own;
		if (promotion.getBenefitType() == PromotionBenefitType.PERCENTAGE_DISCOUNT) {
			own = LineDiscounts.money(gross, promotion.getDiscountPercentage(), null);
		} else if (promotion.getBenefitType() == PromotionBenefitType.FIXED_DISCOUNT) {
			own = LineDiscounts.money(gross, null, Promotion.isPerPiece(promotion)
					? (Double) PromotionOffer.amountPerPiece(promotion.getDiscountAmount(), paid) : promotion.getDiscountAmount());
		} else {
			return null;
		}
		double part = (gross - own) * extra / 100;
		double rounded = Quantities.roundAmount(part);
		return rounded > 0 && Math.abs(own + part - discount) <= MILLIME + 1e-9 ? rounded : null;
	}
}
