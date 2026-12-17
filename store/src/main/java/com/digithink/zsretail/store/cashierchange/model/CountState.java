package com.digithink.zsretail.store.cashierchange.model;

/** 3.9.0, "passation de caisse" step 6: what became of the count asked on a line of cashier_change (null: none asked). */
public enum CountState {

	/** The cash was counted (counted_cash, expected_cash, counted_by_id, counted_for_id). */
	COUNTED,
	/** Who had to count chose not to: the cashier who gave up the drawer, or the next one in their place. */
	SKIPPED,
	/** The drawer was released, its cashier not in front of it: the count is due by the next cashier. */
	MISSING;
}
