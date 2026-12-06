package com.digithink.zsretail.core.convention;

import java.util.Locale;
import java.util.regex.Pattern;

import com.digithink.zsretail.core.service.LoyaltyCardNumbers;

/**
 * 3.6.0, conventions (decision 6): the characters of a convention code, a card prefix and a card number: A-Z, 0-9 and
 * "-", trimmed and upper-cased in code (SQL Server's collation ignores case, the tests' H2 does not). The lengths are
 * the columns'.
 */
public final class ConventionNumbers {

	private static final Pattern CHARACTERS = Pattern.compile("[A-Z0-9-]+");

	private ConventionNumbers() {
	}

	/** Trimmed and upper-cased; null when empty. */
	public static String normalise(String value) {
		if (value == null) {
			return null;
		}
		String trimmed = value.trim();
		return trimmed.isEmpty() ? null : trimmed.toUpperCase(Locale.ROOT);
	}

	/** Only A-Z, 0-9 and "-" (a normalised value; null is not). */
	public static boolean wellFormed(String normalised) {
		return normalised != null && CHARACTERS.matcher(normalised).matches();
	}

	/**
	 * Step 3, C1: a number of the loyalty cards' range (LYL-...), never a convention card's. The server numbers every
	 * loyalty card there by itself (nobody types one), so a convention card in it could one day be the next loyalty card
	 * made: kept for the loyalty cards, refused by the hand-added card and the import (a normalised value).
	 */
	public static boolean inLoyaltyRange(String normalised) {
		return LoyaltyCardNumbers.inRange(normalised);
	}

	/** Three bullets (U+2022), the hidden part of a masked card number. */
	private static final String HIDDEN = new String(new char[] { (char) 0x2022, (char) 0x2022, (char) 0x2022 });

	/**
	 * Step 3, C1: a card number partly hidden, for the till's badge (and later the ticket and the event log): three
	 * bullets and its last 4 characters ("MIN-SANTE-00001" gives "•••0001"), half of a number shorter than 8 (rounded
	 * down: "AB12" gives "•••12"). Null for null.
	 */
	public static String masked(String number) {
		if (number == null) {
			return null;
		}
		int shown = Math.min(4, number.length() / 2);
		return HIDDEN + number.substring(number.length() - shown);
	}

	/**
	 * 3.7.0, sellers: a number of the seller cards' range (VND-...), never a convention card's: the till reads a scanned
	 * VND-... as a seller's card before anything else (SellerSettings.CARD_START). A normalised value.
	 */
	public static boolean inSellerRange(String normalised) {
		return com.digithink.zsretail.core.seller.SellerSettings.inCardRange(normalised);
	}

	/** 3.7.0: a prefix whose generated numbers (prefix + "-" + digits) would be in the seller cards' range. */
	public static boolean prefixInSellerRange(String prefix) {
		String normalised = normalise(prefix);
		return normalised != null && inSellerRange(normalised + "-");
	}

	/** Step 3, C1: a prefix whose generated numbers (prefix + "-" + digits) would be in the loyalty cards' range. */
	public static boolean prefixInLoyaltyRange(String prefix) {
		String normalised = normalise(prefix);
		return normalised != null && inLoyaltyRange(normalised + "-");
	}
}
