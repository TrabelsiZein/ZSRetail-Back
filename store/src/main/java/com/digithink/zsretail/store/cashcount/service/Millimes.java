package com.digithink.zsretail.store.cashcount.service;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** 3.11.0: the amounts of a count in whole millimes: 3 x 0.100 in doubles is 0.30000000000000004. */
final class Millimes {

	/** The highest value of a note (numeric(10,3)). */
	private static final BigDecimal MAX_VALUE = new BigDecimal("9999999.999");

	private Millimes() {
	}

	/** An amount as the closings keep it (a double), to the nearest millime. */
	static long of(double amount) {
		return BigDecimal.valueOf(amount).movePointRight(3).setScale(0, RoundingMode.HALF_UP).longValueExact();
	}

	static long of(BigDecimal value) {
		return value.movePointRight(3).longValueExact();
	}

	/** A note's value as sent (a number, or its text), with 3 decimals; null when it is none, not above 0 or finer than the millime. */
	static BigDecimal value(Object raw) {
		BigDecimal value = number(raw);
		if (value == null || value.signum() <= 0 || value.compareTo(MAX_VALUE) > 0) {
			return null;
		}
		try {
			return value.setScale(3, RoundingMode.UNNECESSARY);
		} catch (ArithmeticException finer) {
			return null;
		}
	}

	static BigDecimal number(Object raw) {
		if (!(raw instanceof Number) && !(raw instanceof String)) {
			return null;
		}
		try {
			return new BigDecimal(raw.toString().trim());
		} catch (NumberFormatException notANumber) {
			return null;
		}
	}
}
