package com.digithink.zsretail.store.cashierchange.model;

/** 3.9.0, "passation de caisse": what a line of cashier_change tells of the holder of a session's drawer. */
public enum CashierChangeType {

	/** Step 3: the session opened, by the user who recorded the line; nobody holds the drawer yet. */
	OPEN,
	/** A cashier takes a drawer nobody holds (the first of the day, or after a LEAVE): no old holder. */
	TAKE,
	/** A cashier takes over from another. */
	CHANGE,
	/** The holder leaves and nobody takes over: no new holder, the drawer waits. */
	LEAVE
}
