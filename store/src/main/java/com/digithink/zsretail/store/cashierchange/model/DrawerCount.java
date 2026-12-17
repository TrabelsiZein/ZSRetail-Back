package com.digithink.zsretail.store.cashierchange.model;

import com.digithink.zsretail.core.model.UserAccount;

import lombok.Getter;

/** 3.9.0, "passation de caisse" step 6: the count a line of cashier_change keeps ({@link CashierChange}). */
@Getter
public final class DrawerCount {

	private final CountState state;
	private final Double counted;
	private final Double expected;
	private final UserAccount countedBy;
	private final UserAccount countedFor;

	private DrawerCount(CountState state, Double counted, Double expected, UserAccount countedBy, UserAccount countedFor) {
		this.state = state;
		this.counted = counted;
		this.expected = expected;
		this.countedBy = countedBy;
		this.countedFor = countedFor;
	}

	/**
	 * @param expected the whole session's expected cash at that moment
	 * @param countedFor who carries the difference
	 */
	public static DrawerCount counted(double counted, double expected, UserAccount countedBy, UserAccount countedFor) {
		if (countedBy == null || countedFor == null) {
			throw new IllegalArgumentException("A count needs who counted and for whom.");
		}
		return new DrawerCount(CountState.COUNTED, counted, expected, countedBy, countedFor);
	}

	public static DrawerCount skipped() {
		return new DrawerCount(CountState.SKIPPED, null, null, null, null);
	}

	public static DrawerCount missing() {
		return new DrawerCount(CountState.MISSING, null, null, null, null);
	}
}
