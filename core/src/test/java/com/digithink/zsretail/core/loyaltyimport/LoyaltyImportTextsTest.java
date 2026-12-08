package com.digithink.zsretail.core.loyaltyimport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.service.LoyaltyCardRefusal;

/**
 * 3.7.0, loyalty members step 2b: every reason a line or an import may be refused or warned about has its text in
 * French, English and Arabic, with the same values in each.
 */
class LoyaltyImportTextsTest {

	private static final Pattern VALUE = Pattern.compile("\\{(\\w+)\\}");
	private static final Pattern ARABIC = Pattern.compile("[\\u0600-\\u06FF]");

	private static List<String> codes(Class<?> type, String prefix) throws IllegalAccessException {
		List<String> codes = new ArrayList<>();
		for (Field f : type.getDeclaredFields()) {
			if (Modifier.isStatic(f.getModifiers()) && f.getType() == String.class && Modifier.isPublic(f.getModifiers())) {
				String value = (String) f.get(null);
				if (value.startsWith(prefix)) {
					codes.add(value);
				}
			}
		}
		return codes;
	}

	private static Set<String> values(String text) {
		Set<String> keys = new TreeSet<>();
		Matcher m = VALUE.matcher(text);
		while (m.find()) {
			keys.add(m.group(1));
		}
		return keys;
	}

	@Test
	@DisplayName("Every line code, whole-import code and card check code an import gives has its three texts")
	void everyCodeHasThreeTexts() throws Exception {
		List<String> codes = new ArrayList<>();
		codes.addAll(codes(LoyaltyImportTexts.class, "LOYALTY_IMPORT_"));
		codes.addAll(codes(LoyaltyImportException.class, "LOYALTY_IMPORT_"));
		for (String card : new String[] { LoyaltyCardRefusal.TOO_LONG, LoyaltyCardRefusal.INVALID,
				LoyaltyCardRefusal.LOYALTY_RANGE, LoyaltyCardRefusal.SELLER_RANGE, LoyaltyCardRefusal.DUPLICATE,
				LoyaltyCardRefusal.TAKEN, LoyaltyCardRefusal.MERGED, LoyaltyCardRefusal.CONVENTION,
				LoyaltyCardRefusal.ITEM_CODE, LoyaltyCardRefusal.BARCODE, LoyaltyCardRefusal.BADGE }) {
			codes.add(card);
		}
		codes.add("LOYALTY_IMPORT_INTERRUPTED");
		codes.add(LoyaltyImportTexts.REFUSED);
		codes.add(LoyaltyImportTexts.WARNING);
		for (int c = 1; c <= LoyaltyImportFile.COLUMNS; c++) {
			codes.add("COLUMN_" + c);
		}
		assertTrue(codes.size() > 45, "codes found: " + codes.size());
		Map<String, String[]> all = LoyaltyImportTexts.all();
		for (String code : codes) {
			String[] texts = all.get(code);
			assertTrue(texts != null, "no text for " + code);
			assertEquals(3, texts.length, code);
			for (String t : texts) {
				assertFalse(t == null || t.trim().isEmpty(), code);
			}
			assertTrue(ARABIC.matcher(texts[2]).find(), code + ": the Arabic text is Arabic");
			assertEquals(values(texts[0]), values(texts[1]), code + ": the same values in French and English");
			assertEquals(values(texts[0]), values(texts[2]), code + ": the same values in French and Arabic");
		}
	}

	@Test
	@DisplayName("A text with its values in place, in the language asked (fr by default)")
	void textWithValues() {
		Map<String, Object> p = LoyaltyImportChecks.params("phone", "22123456", "firstRow", 4);
		assertEquals("The phone 22123456 is already on row 4 of the file.",
				LoyaltyImportTexts.text("en", LoyaltyImportTexts.PHONE_DUPLICATE, p));
		assertTrue(LoyaltyImportTexts.text(null, LoyaltyImportTexts.PHONE_DUPLICATE, p).contains("22123456"));
		assertFalse(LoyaltyImportTexts.text("ar", LoyaltyImportTexts.PHONE_DUPLICATE, p).contains("{"));
		assertEquals("en", LoyaltyImportTexts.language("en-GB"));
		assertEquals("ar", LoyaltyImportTexts.language("AR"));
		assertEquals("fr", LoyaltyImportTexts.language("de"));
		assertEquals("fr", LoyaltyImportTexts.language(null));
		assertEquals("Numéro de carte", LoyaltyImportTexts.column("fr", 1));
		assertEquals("UNKNOWN_CODE", LoyaltyImportTexts.text("fr", "UNKNOWN_CODE"));
	}

	@Test
	@DisplayName("A refusal of the whole file says to split it, with the limits (100 MB, 500,000 lines)")
	void limitsSaid() {
		assertTrue(LoyaltyImportException.tooBig().getMessage().contains("100 MB"));
		assertTrue(LoyaltyImportException.tooBig().getMessage().contains("split"));
		assertTrue(LoyaltyImportException.tooManyRows().getMessage().contains("500000"));
		assertTrue(LoyaltyImportTexts.text("fr", LoyaltyImportException.TOO_MANY_ROWS,
				LoyaltyImportException.tooManyRows().getParams()).contains("découpez"));
	}
}
