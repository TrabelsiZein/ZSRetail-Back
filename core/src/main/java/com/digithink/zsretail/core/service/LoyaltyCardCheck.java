package com.digithink.zsretail.core.service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.seller.SellerSettings;

/**
 * 3.7.0, loyalty members step 2a: the one check of a loyalty card number typed in the member form or (step 2b) read
 * from an import, for one card or a whole list at once. A card is trimmed (blank: none, the number is made as before);
 * it is refused when
 * <ul>
 * <li>it holds more than {@link #MAX_LENGTH} characters, or a blank or a control character inside;</li>
 * <li>it starts with LYL- (any case): every number the application makes (LYL-000001, LYL-HO-..., LYL-&lt;store&gt;-...),
 * so the numbering never continues after a typed card; or with VND-, the sellers' cards;</li>
 * <li>it appears twice in the list (any case): the later ones;</li>
 * <li>it is already read as something else, in this order: a member's card (active or not), a card merged into another
 * member at the head office, a convention card, an item code, an item barcode, a user's badge
 * ({@link LoyaltyCardPlaces}).</li>
 * </ul>
 * The card is kept as typed; every comparison is in any case, as the database's unique index on the card. The head
 * office runs the same check when a store sends a typed card (HoLoyaltyReceiver); a store whose loyalty is LOCAL runs
 * it alone.
 */
@Component
public class LoyaltyCardCheck {

	/** loyalty_member.card_number is varchar(50). */
	public static final int MAX_LENGTH = 50;

	/** The start of every number the application makes (LoyaltyCardNumbers). */
	public static final String LOYALTY_START = LoyaltyCardNumbers.LOCAL_PREFIX;

	private final LoyaltyCardPlaces places;

	public LoyaltyCardCheck(LoyaltyCardPlaces places) {
		this.places = places;
	}

	/** The card as kept: trimmed; null when empty or blank (the number is then made by the application). */
	public static String normalise(String raw) {
		if (raw == null) {
			return null;
		}
		String card = raw.trim();
		return card.isEmpty() ? null : card;
	}

	static String upper(String card) {
		return card.toUpperCase(Locale.ROOT);
	}

	/** The card's form alone, no query: null when it may be used. The card already normalised. */
	public static LoyaltyCardRefusal formOf(String card) {
		if (card.length() > MAX_LENGTH) {
			return LoyaltyCardRefusal.tooLong(card, MAX_LENGTH);
		}
		for (int i = 0; i < card.length(); i++) {
			char c = card.charAt(i);
			if (Character.isWhitespace(c) || Character.isSpaceChar(c) || Character.isISOControl(c)) {
				return LoyaltyCardRefusal.of(400, LoyaltyCardRefusal.INVALID, "A card number may not hold a space or a"
						+ " control character.", card);
			}
		}
		String upper = upper(card);
		if (upper.startsWith(LOYALTY_START)) {
			return LoyaltyCardRefusal.of(400, LoyaltyCardRefusal.LOYALTY_RANGE, "The numbers starting with " + LOYALTY_START
					+ " are made by the application: leave the field empty to get one.", card);
		}
		if (upper.startsWith(SellerSettings.CARD_START)) {
			return LoyaltyCardRefusal.of(400, LoyaltyCardRefusal.SELLER_RANGE, "The numbers starting with "
					+ SellerSettings.CARD_START + " are the sellers' cards.", card);
		}
		return null;
	}

	/** One card: nothing when it may be used (or is empty), else its refusal thrown. */
	public void require(String card) {
		LoyaltyCardRefusal refusal = refusalOf(card);
		if (refusal != null) {
			throw new LoyaltyCardException(refusal);
		}
	}

	/** One card: its refusal, or null when it may be used (or is empty). */
	public LoyaltyCardRefusal refusalOf(String card) {
		return check(Collections.singletonList(card)).get(0);
	}

	/**
	 * A list of cards (an import's lines): for each, in the same order, its refusal or null (empty, or it may be used).
	 * One lookup per place for the whole list.
	 */
	public List<LoyaltyCardRefusal> check(List<String> cards) {
		List<LoyaltyCardRefusal> refusals = new ArrayList<>(Collections.nCopies(cards.size(), null));
		Map<String, Integer> firstOf = new HashMap<>();
		Map<String, String> toLookUp = new LinkedHashMap<>(); // upper-cased -> as typed (its first line)
		for (int i = 0; i < cards.size(); i++) {
			String card = normalise(cards.get(i));
			if (card == null) {
				continue;
			}
			String upper = upper(card);
			if (firstOf.containsKey(upper)) {
				refusals.set(i, LoyaltyCardRefusal.of(400, LoyaltyCardRefusal.DUPLICATE, "The card " + card
						+ " appears more than once.", card));
				continue;
			}
			firstOf.put(upper, i);
			LoyaltyCardRefusal form = formOf(card);
			if (form != null) {
				refusals.set(i, form);
			} else {
				toLookUp.put(upper, card);
			}
		}
		for (LoyaltyCardPlaces.Place place : LoyaltyCardPlaces.Place.values()) {
			if (toLookUp.isEmpty()) {
				break;
			}
			Set<String> held = places.held(place, new ArrayList<>(toLookUp.values()));
			for (String upper : held) {
				String card = toLookUp.remove(upper);
				if (card != null) {
					refusals.set(firstOf.get(upper), LoyaltyCardRefusal.of(409, place.getCode(), "The number " + card
							+ " is already " + place.getWhat() + ".", card));
				}
			}
		}
		return refusals;
	}
}
