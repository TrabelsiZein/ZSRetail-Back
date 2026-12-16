package com.digithink.zsretail.store.cashierchange;

import java.util.Locale;

/**
 * 3.9.0, "passation de caisse" (docs/modules/cashier-change.md): the General setup choice CASHIER_CHANGE of a store, may
 * the cashier of an open session change during the day, with or without a count of the drawer.
 */
public enum CashierChangeMode {

	/** The default, the behaviour of before: a session keeps the cashier who opened it. */
	OFF,
	/** The cashier changes, the drawer is not counted. */
	WITHOUT_COUNT,
	/** The new cashier counts the drawer first. Not offered yet: its step is not built ({@link #isOffered()}). */
	WITH_COUNT;

	/** The choices General setup offers, as its row keeps them (general_setup.config_options). */
	public static final String OPTIONS = "OFF,WITHOUT_COUNT";

	/** True for a value an admin may choose today. */
	public boolean isOffered() {
		return this != WITH_COUNT;
	}

	/** The value written, in any case; null when it is none of them. */
	public static CashierChangeMode parse(String value) {
		String wanted = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
		for (CashierChangeMode mode : values()) {
			if (mode.name().equals(wanted)) {
				return mode;
			}
		}
		return null;
	}

	/** The setting read: none, blank or unknown is OFF. */
	public static CashierChangeMode of(String value) {
		CashierChangeMode mode = parse(value);
		return mode == null ? OFF : mode;
	}
}
