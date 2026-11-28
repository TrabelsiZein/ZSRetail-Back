package com.digithink.zsretail.core.convention;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 3.6.0, conventions step 3, part C1: the masked card number of the till's badge, and the loyalty cards' range (LYL-...)
 * kept from the convention cards.
 */
class ConventionNumbersTest {

	private static final String DOTS = new String(new char[] { (char) 0x2022, (char) 0x2022, (char) 0x2022 });

	@Test
	@DisplayName("Masked: three bullets and the last 4 characters; half of a number shorter than 8; null for null")
	void masked() {
		assertEquals(DOTS + "0001", ConventionNumbers.masked("MIN-SANTE-00001"));
		assertEquals(DOTS + "0001", ConventionNumbers.masked("PT-000001"));
		assertEquals(DOTS + "4567", ConventionNumbers.masked("12345678901234567"));
		assertEquals(DOTS + "567", ConventionNumbers.masked("1234567"));
		assertEquals(DOTS + "12", ConventionNumbers.masked("AB12"));
		assertEquals(DOTS + "B", ConventionNumbers.masked("AB"));
		assertEquals(DOTS, ConventionNumbers.masked("A"));
		assertNull(ConventionNumbers.masked(null));
	}

	@Test
	@DisplayName("The loyalty range: every number the server gives a loyalty card (LYL-000001, LYL-S01-000001,"
			+ " LYL-HO-000001), not LYLA-1 nor FID-1; a prefix whose numbers would be there (LYL, LYL-HO, any case)")
	void loyaltyRange() {
		assertTrue(ConventionNumbers.inLoyaltyRange("LYL-000001"));
		assertTrue(ConventionNumbers.inLoyaltyRange("LYL-S01-000001"));
		assertTrue(ConventionNumbers.inLoyaltyRange("LYL-HO-000001"));
		assertFalse(ConventionNumbers.inLoyaltyRange("LYLA-1"));
		assertFalse(ConventionNumbers.inLoyaltyRange("FID-1"));
		assertFalse(ConventionNumbers.inLoyaltyRange(null));
		assertTrue(ConventionNumbers.prefixInLoyaltyRange("LYL"));
		assertTrue(ConventionNumbers.prefixInLoyaltyRange(" lyl-ho "));
		assertFalse(ConventionNumbers.prefixInLoyaltyRange("LYLA"));
		assertFalse(ConventionNumbers.prefixInLoyaltyRange("LY"));
		assertFalse(ConventionNumbers.prefixInLoyaltyRange(null));
	}
}
