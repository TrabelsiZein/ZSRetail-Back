package com.digithink.zsretail.store.cashierchange;

import java.util.Locale;

/**
 * 3.9.0, "passation de caisse" step 6 (docs/modules/cashier-change.md): the General setup choice CASHIER_CHANGE_COUNT of a
 * store, whether the cashier who gives up the drawer counts its cash. Read only while the change of cashier is on.
 */
public enum CashierChangeCount {

	/** The default: no count at a change of cashier. */
	NEVER,
	/** The count is asked; the cashier may skip it, which is kept. */
	OPTIONAL,
	/** Nobody lets go of the drawer without counting it. */
	MANDATORY;

	/** The choices General setup offers, as its row keeps them (general_setup.config_options). */
	public static final String OPTIONS = "NEVER,OPTIONAL,MANDATORY";

	/** The value written, in any case; null when it is none of them. */
	public static CashierChangeCount parse(String value) {
		String wanted = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
		for (CashierChangeCount choice : values()) {
			if (choice.name().equals(wanted)) {
				return choice;
			}
		}
		return null;
	}

	/** The setting read: none, blank or unknown is NEVER. */
	public static CashierChangeCount of(String value) {
		CashierChangeCount choice = parse(value);
		return choice == null ? NEVER : choice;
	}
}
