package com.digithink.zsretail.store.cashierchange.model;

/** 3.9.0, "passation de caisse" step 6: what became of the count asked on a line of cashier_change (null: none asked). */
public enum CountState {

	/** The cash was counted (counted_cash, expected_cash, counted_by_id, counted_for_id). */
	COUNTED,
	/** The cashier who gave up the drawer chose not to count. */
	SKIPPED,
	/** They could not: their drawer was released, or taken over from a screen that was not theirs. */
	MISSING;
}
