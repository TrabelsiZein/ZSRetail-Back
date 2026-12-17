package com.digithink.zsretail.store.cashierchange;

import java.util.Locale;

/**
 * 3.9.0, "passation de caisse" (docs/modules/cashier-change.md): the General setup choice CASHIER_CHANGE of a store, may
 * the cashier of an open session change during the day. Whether the drawer is counted then: {@link CashierChangeCount}.
 */
public enum CashierChangeMode {

	/** The default, the behaviour of before: a session keeps the cashier who opened it. */
	OFF,
	/** On: the cashier changes. The name is of before the count, which is a choice of its own (CASHIER_CHANGE_COUNT). */
	WITHOUT_COUNT;

	/** The choices General setup offers, as its row keeps them (general_setup.config_options). */
	public static final String OPTIONS = "OFF,WITHOUT_COUNT";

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
