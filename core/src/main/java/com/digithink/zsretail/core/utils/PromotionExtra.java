package com.digithink.zsretail.core.utils;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.digithink.zsretail.core.model.Promotion;

/**
 * 3.11.0 (ZEN, docs/modules/promotion.md, "Remise supplémentaire"): the one place where a promotion's extra percentage is
 * worked out, always as one total discount for the line, the extra taken on what the promotion leaves. Nothing is rounded
 * between the two: 33 % then 15 % is 43.05 % exactly; a fixed amount is rounded once, at the end.
 */
public final class PromotionExtra {

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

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
}
