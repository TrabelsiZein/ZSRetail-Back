package com.digithink.zsretail.core.utils;

/**
 * 3.6.0, conventions step 2, part B2: the discount of a sale line in money, from its percentage or its fixed amount.
 * The formula of the sale save (SalesHeaderService.applyDecimalLineAmounts) and of the till (ItemSelection): a
 * percentage of the line's gross amount including VAT, else the fixed amount (an amount for the whole line, VAT
 * included), never more than the gross. The engine compares a line's public and reserved prices with it.
 */
public final class LineDiscounts {

	private LineDiscounts() {
	}

	/** The line's discount in money: percentage > 0 first, else the amount > 0 at most the gross; 0 without either. */
	public static double money(double grossTtc, Double percentage, Double amount) {
		if (percentage != null && percentage > 0) {
			return grossTtc * (percentage / 100);
		}
		if (amount != null && amount > 0) {
			return Math.min(amount, grossTtc);
		}
		return 0.0;
	}
}
