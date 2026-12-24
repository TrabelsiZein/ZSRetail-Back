package com.digithink.zsretail.core.utils;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

import com.digithink.zsretail.erp.api.ErpQuantities;

/**
 * Quantities with up to 3 decimals (2.2.1: bulk items sold by the litre or the kilo, 0.2 or 0.058 at the till). The
 * columns are DECIMAL(18,3) ({@link #PRECISION}, {@link #SCALE}); a whole quantity keeps travelling and printing as
 * before: {@link #normalize} writes 2.000 as 2, so JSON carries "2", never "2.000".
 */
public final class Quantities {

	/** Digits of a quantity column. */
	public static final int PRECISION = 18;

	/**
	 * Decimals of a quantity column, and the most a quantity may carry. Code cleanup step 5: from ErpQuantities
	 * (erp-api).
	 */
	public static final int SCALE = ErpQuantities.SCALE;

	private static final MathContext FIFTEEN_DIGITS = new MathContext(15, RoundingMode.HALF_UP);

	private Quantities() {
	}

	/** The quantity without trailing zeros, never in exponent form: 2.000 is 2, 0.200 is 0.2, 100 stays 100. */
	public static BigDecimal normalize(BigDecimal quantity) {
		if (quantity == null) {
			return null;
		}
		BigDecimal stripped = quantity.stripTrailingZeros();
		return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
	}

	public static BigDecimal of(int quantity) {
		return BigDecimal.valueOf(quantity);
	}

	public static BigDecimal of(Integer quantity) {
		return quantity == null ? null : BigDecimal.valueOf(quantity);
	}

	/** True when the quantity has no decimal part (2.000 is whole). Null is whole: there is nothing to refuse. */
	public static boolean isWhole(BigDecimal quantity) {
		return quantity == null || quantity.scale() <= 0 || quantity.signum() == 0 || quantity.stripTrailingZeros().scale() <= 0;
	}

	/** Decimals the quantity really carries (0.050 carries 2). Code cleanup step 5: ErpQuantities (erp-api). */
	public static int decimals(BigDecimal quantity) {
		return ErpQuantities.decimals(quantity);
	}

	/** The plain writing, without trailing zeros: "2", "0.2", "0.058"; empty for null. */
	public static String plain(BigDecimal quantity) {
		return quantity == null ? "" : normalize(quantity).toPlainString();
	}

	/**
	 * A place not converted to decimal quantities yet: the quantity as a whole number, or an exception naming the place
	 * when it has decimals (never a silent truncation). Null stays null.
	 */
	public static Integer wholeOrFail(BigDecimal quantity, String place) {
		if (quantity == null) {
			return null;
		}
		if (!isWhole(quantity)) {
			throw new IllegalStateException(place + ": quantity " + plain(quantity)
					+ " is not a whole number, and decimal quantities are not supported here yet");
		}
		return quantity.stripTrailingZeros().intValueExact();
	}

	/**
	 * The same for a value read from a query row (an int column gives an Integer or a Long, a quantity column a
	 * BigDecimal): a long, or an exception naming the place when the value has decimals. Null stays null.
	 */
	public static Long wholeLongOrFail(Object value, String place) {
		if (value == null) {
			return null;
		}
		if (value instanceof BigDecimal) {
			BigDecimal quantity = (BigDecimal) value;
			if (!isWhole(quantity)) {
				throw new IllegalStateException(place + ": quantity " + plain(quantity)
						+ " is not a whole number, and decimal quantities are not supported here yet");
			}
			return quantity.stripTrailingZeros().longValueExact();
		}
		return ((Number) value).longValue();
	}

	/** {@link #wholeLongOrFail} as an int (row values of quantities and stocks). */
	public static Integer wholeIntOrFail(Object value, String place) {
		Long whole = wholeLongOrFail(value, place);
		return whole == null ? null : Math.toIntExact(whole);
	}

	/**
	 * An amount rounded to 3 decimals (millimes), half up. The product is first read to 15 significant digits so that
	 * 1.0005 stored as 1.000499... still rounds up. The till rounds with the same steps (src/libs/quantity.js), so both
	 * sides find the same double.
	 */
	public static double roundAmount(double amount) {
		double x = amount * 1000;
		double below = Math.floor(x);
		// Away from a half, the 15 digits change nothing (12 before the point, 3 after): the nearest whole number, without BigDecimal
		if (Math.abs(x) < 1e11 && Math.abs(x - below - 0.5) > 0.001) {
			return ((x - below < 0.5 ? below : below + 1) + 0.0) / 1000;
		}
		return roundByDigits(amount);
	}

	static double roundByDigits(double amount) {
		BigDecimal milli = new BigDecimal(amount * 1000).round(FIFTEEN_DIGITS).setScale(0, RoundingMode.HALF_UP);
		return milli.doubleValue() / 1000;
	}

	/** {@link #roundAmount} for a stored amount that may be null (3.1.0, test log I-07). */
	public static Double roundAmountOrNull(Double amount) {
		return amount == null ? null : roundAmount(amount);
	}

	/**
	 * 3.6.0, conventions step 6, N1: amounts kept as floats (each a sum or a share, unrounded) added and taken away
	 * exactly, then rounded once to the millime: each value read as the decimal it prints as ({@link BigDecimal#valueOf}),
	 * added exactly, the floats' noise cut at 9 decimals, then half up to 3. Summed as doubles, a half-millime tie
	 * (69.2865) can come out a millime low; this gives the store's own count (ConventionUsage) to the millime. Nulls are
	 * skipped.
	 */
	public static double roundExactSum(Iterable<Double> added, Iterable<Double> takenAway) {
		BigDecimal total = BigDecimal.ZERO;
		for (Double amount : added) {
			if (amount != null) {
				total = total.add(BigDecimal.valueOf(amount));
			}
		}
		for (Double amount : takenAway) {
			if (amount != null) {
				total = total.subtract(BigDecimal.valueOf(amount));
			}
		}
		return total.setScale(9, RoundingMode.HALF_UP).setScale(3, RoundingMode.HALF_UP).doubleValue();
	}

	/**
	 * The one place where a unit amount is multiplied by a quantity for a sale line. A whole quantity gives exactly the
	 * product of 2.2.0 (unit amount times the whole number, not rounded); a decimal quantity gives the product rounded to
	 * 3 decimals.
	 */
	public static double lineAmount(double unitAmount, BigDecimal quantity) {
		double product = unitAmount * quantity.doubleValue();
		return isWhole(quantity) ? product : roundAmount(product);
	}

	/**
	 * 2.2.1, step 5: the refusal of a writer not converted yet (invoices, purchases, compositions, until 3.1.0 the stock
	 * adjustments, the head office's own BLs and supply invoices) when it meets a quantity with decimals: it names the
	 * item and the place, and nothing is written (never a rounded value).
	 */
	public static String notSupportedYet(String itemCode, String itemName, BigDecimal quantity, String where) {
		return "Item " + itemLabel(itemCode, itemName) + ": the quantity " + plain(quantity) + " has decimals, and decimal"
				+ " quantities are not supported in " + where + " yet.";
	}

	/** An item as the messages name it: "CODE (Name)", "CODE" without a name, "?" without a code. */
	public static String itemLabel(String itemCode, String itemName) {
		String item = itemCode == null ? "?" : itemCode;
		if (itemName != null && !itemName.trim().isEmpty()) {
			item += " (" + itemName.trim() + ")";
		}
		return item;
	}

	/**
	 * 2.2.2: a line sold with decimals while the store no longer allows them (General Setup): it cannot be returned, the
	 * whole of it or a part (no rest left that could never be returned).
	 */
	public static String notAllowedInStore(String itemCode, String itemName, BigDecimal quantity) {
		return "Item " + itemLabel(itemCode, itemName) + ": the quantity " + plain(quantity) + " has decimals, and"
				+ " decimal quantities are not allowed in this store (General Setup, Allow decimal quantities).";
	}

	/**
	 * 2.2.2: the part of a sold line's amount for a quantity returned when a decimal is involved: the line amount over
	 * the quantity sold, times the quantity returned, rounded once to 3 decimals ({@link #roundAmount}). The till
	 * computes the same steps (src/libs/quantity.js, returnShareOf).
	 */
	public static double shareOf(double lineAmount, BigDecimal sold, BigDecimal part) {
		return roundAmount(lineAmount / sold.doubleValue() * part.doubleValue());
	}
}
