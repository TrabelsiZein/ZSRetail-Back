package com.digithink.zsretail.store.cashierchange.service;

import com.digithink.zsretail.core.model.UserAccount;

import lombok.Getter;

/** 3.9.0, "passation de caisse" step 6: what a request to take a drawer says of its count ({@link DrawerCounts}). */
@Getter
public final class GivenCount {

	/** Nothing said: the badge of the login page. */
	public static final GivenCount NONE = new GivenCount(null, null, false, false);

	/** The user signed in on the screen: a count is the holder's own only when it is their screen. */
	private final UserAccount screenUser;
	/** The cash counted; null: not counted. */
	private final Double counted;
	/** Who takes the drawer chooses not to count for the cashier before (OPTIONAL). */
	private final boolean skipped;
	/** "Le caissier est absent": who takes the drawer counts, though the screen is still its holder's. */
	private final boolean holderAbsent;
	/** 3.11.0: the notes and coins of the cash counted, as sent; null: none. */
	private final Object detail;

	public GivenCount(UserAccount screenUser, Double counted, boolean skipped, boolean holderAbsent) {
		this(screenUser, counted, skipped, holderAbsent, null);
	}

	public GivenCount(UserAccount screenUser, Double counted, boolean skipped, boolean holderAbsent, Object detail) {
		this.screenUser = screenUser;
		this.counted = counted;
		this.skipped = skipped;
		this.holderAbsent = holderAbsent;
		this.detail = detail;
	}
}
