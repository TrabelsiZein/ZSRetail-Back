package com.digithink.zsretail.core.seller;

import com.digithink.zsretail.core.convention.ConventionNumbers;

/** What a seller's code and name may be, on a store (SellerService) and at a head office (3.12.0) alike. {@link SellerRefusal}. */
public final class SellerRules {

	public static final int CODE_LENGTH = 20;
	public static final int NAME_LENGTH = 100;
	public static final int CARD_NUMBER_LENGTH = 30;

	private SellerRules() {
	}

	/** Trimmed, upper-cased; A-Z, 0-9 and "-"; at most 20 characters. */
	public static String code(String value) {
		String code = ConventionNumbers.normalise(value);
		if (code == null) {
			throw SellerRefusal.badRequest(SellerRefusal.CODE_REQUIRED, "A seller needs its code.");
		}
		if (code.length() > CODE_LENGTH) {
			throw SellerRefusal.badRequest(SellerRefusal.CODE_TOO_LONG, "A seller's code has at most " + CODE_LENGTH
					+ " characters.", "max", CODE_LENGTH);
		}
		if (!ConventionNumbers.wellFormed(code)) {
			throw SellerRefusal.badRequest(SellerRefusal.CODE_INVALID, "A seller's code may only hold the letters A to Z,"
					+ " the digits 0 to 9 and '-'.", "code", code);
		}
		return code;
	}

	/** Trimmed; required; at most 100 characters. */
	public static String name(String value) {
		String name = value == null ? "" : value.trim();
		if (name.isEmpty()) {
			throw SellerRefusal.badRequest(SellerRefusal.NAME_REQUIRED, "A seller needs its name.");
		}
		if (name.length() > NAME_LENGTH) {
			throw SellerRefusal.badRequest(SellerRefusal.NAME_TOO_LONG, "A seller's name has at most " + NAME_LENGTH
					+ " characters.", "max", NAME_LENGTH);
		}
		return name;
	}
}
