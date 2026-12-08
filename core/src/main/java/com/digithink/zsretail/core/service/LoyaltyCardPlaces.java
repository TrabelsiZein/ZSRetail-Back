package com.digithink.zsretail.core.service;

import java.util.Collection;
import java.util.Set;

/**
 * 3.7.0, loyalty members step 2a: where a number is already read as something else (LoyaltyCardCheck). Each place
 * answers, among the cards asked, the values it already holds, upper-cased (the comparison is in any case, as the
 * database's unique indexes); a place this installation does not have answers none. JpaLoyaltyCardPlaces is the
 * application's; the tests give their own.
 */
public interface LoyaltyCardPlaces {

	/** In the order of the refusal: the first place holding a card names it. */
	enum Place {
		/** A loyalty member's card (active or not; at a store, the head office's members copied here too). */
		MEMBER(LoyaltyCardRefusal.TAKEN, "a loyalty member's card"),
		/** At a head office: a store's card merged into another member (HoLoyaltyAlias), still read as that member. */
		ALIAS(LoyaltyCardRefusal.MERGED, "a card merged into another member's card"),
		CONVENTION(LoyaltyCardRefusal.CONVENTION, "a convention card"),
		ITEM_CODE(LoyaltyCardRefusal.ITEM_CODE, "an item code"),
		/** The item's own barcode column and its barcodes (item_barcode). */
		BARCODE(LoyaltyCardRefusal.BARCODE, "an item barcode"),
		/** A user's badge, read at the till. */
		BADGE(LoyaltyCardRefusal.BADGE, "a user's badge");

		private final String code;
		private final String what;

		Place(String code, String what) {
			this.code = code;
			this.what = what;
		}

		public String getCode() {
			return code;
		}

		public String getWhat() {
			return what;
		}
	}

	/** The values among these cards (trimmed, not blank) this place holds, upper-cased (Locale.ROOT). */
	Set<String> held(Place place, Collection<String> cards);
}
