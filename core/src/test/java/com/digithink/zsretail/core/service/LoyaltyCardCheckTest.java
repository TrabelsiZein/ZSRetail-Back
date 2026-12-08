package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.service.LoyaltyCardPlaces.Place;
import com.digithink.zsretail.core.support.InMemoryLoyalty;

/**
 * 3.7.0, loyalty members step 2a: LoyaltyCardCheck, the one check of a typed or imported loyalty card number (the
 * member form now, the Excel import of step 2b with a whole list). Each refusal with its own code.
 */
class LoyaltyCardCheckTest {

	private final InMemoryLoyalty db = new InMemoryLoyalty(1);
	private final LoyaltyCardCheck check = new LoyaltyCardCheck(db.cardPlaces());

	private String code(String card) {
		LoyaltyCardRefusal refusal = check.refusalOf(card);
		return refusal == null ? null : refusal.getCode();
	}

	@Test
	@DisplayName("Empty or blank: no card (made by the application), nothing looked up; a card is trimmed")
	void empty() {
		assertNull(check.refusalOf(null));
		assertNull(check.refusalOf(""));
		assertNull(check.refusalOf("   "));
		assertTrue(db.placeLookups.isEmpty(), "nothing to look up");
		assertNull(LoyaltyCardCheck.normalise(" \t "));
		assertEquals("ZEN00012345", LoyaltyCardCheck.normalise("  ZEN00012345 "));
		assertNull(check.refusalOf("  ZEN00012345 "), "free everywhere");
	}

	@Test
	@DisplayName("At most 50 characters (the column's): 51 refused, LOYALTY_CARD_TOO_LONG with the maximum")
	void tooLong() {
		String fifty = repeat('9', 50);
		assertNull(check.refusalOf(fifty));
		LoyaltyCardRefusal refusal = check.refusalOf(fifty + "9");
		assertEquals(LoyaltyCardRefusal.TOO_LONG, refusal.getCode());
		assertEquals(400, refusal.getStatus());
		assertEquals(50, refusal.getParams().get("max"));
	}

	@Test
	@DisplayName("A blank or a control character inside (a space, a tab, a no-break space, a scanner's GS): INVALID")
	void invalid() {
		for (String card : Arrays.asList("ZEN 0001", "ZEN\t0001", "ZEN 0001", "0104\u001D21ABC", "ZEN\n1")) {
			assertEquals(LoyaltyCardRefusal.INVALID, code(card), card);
		}
	}

	@Test
	@DisplayName("Every LYL- number, any case (the application's: LYL-000001, LYL-HO-..., LYL-<store>-..., and any other"
			+ " LYL-): LOYALTY_RANGE; VND-, any case: SELLER_RANGE; both before any query")
	void ranges() {
		for (String card : Arrays.asList("LYL-000251", "lyl-000001", "LYL-HO-000012", "Lyl-Store-B-000001", "LYL-ABC",
				"LYL-")) {
			assertEquals(LoyaltyCardRefusal.LOYALTY_RANGE, code(card), card);
		}
		assertEquals(LoyaltyCardRefusal.SELLER_RANGE, code("VND-000001"));
		assertEquals(LoyaltyCardRefusal.SELLER_RANGE, code("vnd-12"));
		assertTrue(db.placeLookups.isEmpty(), "refused by their form alone");
		assertNull(code("LYLA-0001"), "LYL without its dash is not the range");
	}

	@Test
	@DisplayName("Already read as something else, any case: a member's card (inactive too) TAKEN, a merged card MERGED,"
			+ " a convention card, an item code, an item barcode, a user's badge, each its code (409)")
	void places() {
		db.member("ZEN00012345", "Sami", "Ben Ali", "22111222", false, null);
		db.holdElsewhere(Place.ALIAS, "ZEN00077777");
		db.holdElsewhere(Place.CONVENTION, "CNV-0001");
		db.holdElsewhere(Place.ITEM_CODE, "ART0001");
		db.holdElsewhere(Place.BARCODE, "6191234567890");
		db.holdElsewhere(Place.BADGE, "BDG0001");
		assertEquals(LoyaltyCardRefusal.TAKEN, code("zen00012345"));
		assertEquals(LoyaltyCardRefusal.MERGED, code("ZEN00077777"));
		assertEquals(LoyaltyCardRefusal.CONVENTION, code("cnv-0001"));
		assertEquals(LoyaltyCardRefusal.ITEM_CODE, code("art0001"));
		assertEquals(LoyaltyCardRefusal.BARCODE, code("6191234567890"));
		assertEquals(LoyaltyCardRefusal.BADGE, code("bdg0001"));
		LoyaltyCardRefusal taken = check.refusalOf("zen00012345");
		assertEquals(409, taken.getStatus());
		assertEquals("zen00012345", taken.getParams().get("card"), "the card as typed");
		LoyaltyCardException thrown = assertThrows(LoyaltyCardException.class, () -> check.require("ZEN00012345"));
		assertEquals(LoyaltyCardRefusal.TAKEN, thrown.getRefusal().getCode());
	}

	@Test
	@DisplayName("A list (an import): each line its refusal or null, in order; the same card twice (any case): the later"
			+ " lines DUPLICATE; one lookup per place for the whole list")
	void list() {
		db.member("ZEN00012345", "Sami", "Ben Ali", "22111222", true, null);
		db.holdElsewhere(Place.ITEM_CODE, "ART0001");
		List<LoyaltyCardRefusal> refusals = check.check(Arrays.asList("ZEN1", "zen1", "", "ZEN00012345", "ART0001",
				"LYL-000001", "ZEN2", null, "ZEN1 "));
		assertNull(refusals.get(0));
		assertEquals(LoyaltyCardRefusal.DUPLICATE, refusals.get(1).getCode());
		assertNull(refusals.get(2), "an empty line: no card, made by the application");
		assertEquals(LoyaltyCardRefusal.TAKEN, refusals.get(3).getCode());
		assertEquals(LoyaltyCardRefusal.ITEM_CODE, refusals.get(4).getCode());
		assertEquals(LoyaltyCardRefusal.LOYALTY_RANGE, refusals.get(5).getCode());
		assertNull(refusals.get(6));
		assertNull(refusals.get(7));
		assertEquals(LoyaltyCardRefusal.DUPLICATE, refusals.get(8).getCode(), "trimmed, the same card");
		assertEquals(Place.values().length, db.placeLookups.size(), "one lookup per place: " + db.placeLookups);
	}

	private static String repeat(char c, int n) {
		StringBuilder s = new StringBuilder();
		for (int i = 0; i < n; i++) {
			s.append(c);
		}
		return s.toString();
	}
}
