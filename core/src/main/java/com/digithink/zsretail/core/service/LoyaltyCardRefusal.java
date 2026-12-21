package com.digithink.zsretail.core.service;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 3.7.0, loyalty members step 2a: why a loyalty card number typed or imported is refused (LoyaltyCardCheck). The code
 * is the front's serverErrors.&lt;code&gt; (fr, en, ar), the English message stays beside it; params: the card and, for
 * the length, the maximum. status: 400 for the card's form, 409 when the number is already something else, 503 when
 * the head office must answer and did not.
 */
public final class LoyaltyCardRefusal {

	public static final String TOO_LONG = "LOYALTY_CARD_TOO_LONG";
	public static final String INVALID = "LOYALTY_CARD_INVALID";
	public static final String LOYALTY_RANGE = "LOYALTY_CARD_LOYALTY_RANGE";
	public static final String SELLER_RANGE = "LOYALTY_CARD_SELLER_RANGE";
	public static final String DUPLICATE = "LOYALTY_CARD_DUPLICATE";
	public static final String TAKEN = "LOYALTY_CARD_TAKEN";
	public static final String MERGED = "LOYALTY_CARD_MERGED";
	public static final String CONVENTION = "LOYALTY_CARD_CONVENTION";
	public static final String ITEM_CODE = "LOYALTY_CARD_ITEM_CODE";
	public static final String BARCODE = "LOYALTY_CARD_BARCODE";
	public static final String BADGE = "LOYALTY_CARD_BADGE";
	public static final String IMMUTABLE = "LOYALTY_CARD_IMMUTABLE";
	public static final String NEEDS_HEAD_OFFICE = "LOYALTY_CARD_NEEDS_HEAD_OFFICE";
	/** 3.11.0: the programme's card numbers are automatic (LoyaltyService.createMember; never the import's check). */
	public static final String AUTOMATIC = "LOYALTY_CARD_AUTOMATIC";

	private final int status;
	private final String code;
	private final String message;
	private final String card;
	private final Map<String, Object> params;

	private LoyaltyCardRefusal(int status, String code, String message, String card, Map<String, Object> params) {
		this.status = status;
		this.code = code;
		this.message = message;
		this.card = card;
		this.params = Collections.unmodifiableMap(params);
	}

	static LoyaltyCardRefusal of(int status, String code, String message, String card) {
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("card", card == null ? "" : card);
		return new LoyaltyCardRefusal(status, code, message, card, params);
	}

	static LoyaltyCardRefusal tooLong(String card, int max) {
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("card", card);
		params.put("max", max);
		return new LoyaltyCardRefusal(400, TOO_LONG, "A card number holds at most " + max + " characters.", card, params);
	}

	/**
	 * The refusal a head office sent back for a card: its code (none for a rejection that is not about the card, e.g.
	 * "lastName is required": the message alone is shown) and its message.
	 */
	public static LoyaltyCardRefusal fromHeadOffice(String code, String message, String card) {
		return of(409, code, message == null ? "The head office refused the card " + card + "." : message, card);
	}

	public static LoyaltyCardRefusal immutable(String card) {
		return of(409, IMMUTABLE, "A member's card number never changes after the member is created.", card);
	}

	public static LoyaltyCardRefusal automatic(String card) {
		return of(400, AUTOMATIC, "The card numbers are made by the application: leave the field empty.", card);
	}

	public static LoyaltyCardRefusal needsHeadOffice(String card, String why) {
		return of(503, NEEDS_HEAD_OFFICE, "The head office must answer for a card number typed here (" + why + "): leave"
				+ " the field empty to get a number made here.", card);
	}

	public int getStatus() {
		return status;
	}

	public String getCode() {
		return code;
	}

	public String getMessage() {
		return message;
	}

	public String getCard() {
		return card;
	}

	public Map<String, Object> getParams() {
		return params;
	}

	@Override
	public String toString() {
		return code + ": " + message;
	}
}
