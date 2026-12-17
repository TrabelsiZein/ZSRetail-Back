package com.digithink.zsretail.store.cashierchange.model;

import com.digithink.zsretail.core.model.UserAccount;

import lombok.Getter;

/** 3.9.0, "passation de caisse" step 6: the count a line of cashier_change keeps ({@link CashierChange}). */
@Getter
public final class DrawerCount {

	private final CountState state;
	private final Double counted;
	private final Double expected;
	/** Who counted, or chose not to; null when MISSING. */
	private final UserAccount by;
	/** Whose drawer it was, who carries the difference; null when MISSING. */
	private final UserAccount holder;

	private DrawerCount(CountState state, Double counted, Double expected, UserAccount by, UserAccount holder) {
		this.state = state;
		this.counted = counted;
		this.expected = expected;
		this.by = by;
		this.holder = holder;
	}

	/** Counted, or skipped, by the next cashier in the place of the holder. */
	public boolean isByNext() {
		return by != null && !by.getId().equals(holder.getId());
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

	public static DrawerCount skipped(UserAccount by, UserAccount holder) {
		return new DrawerCount(CountState.SKIPPED, null, null, by, holder);
	}

	public static DrawerCount missing() {
		return new DrawerCount(CountState.MISSING, null, null, null, null);
	}
}
