package com.digithink.zsretail.core.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 3.12.0: the cheap test before a LIKE (SearchPrefilter); its SQL runs on SQL Server only (COLLATE): read here as text. */
class SearchPrefilterTest {

	@Test
	@DisplayName("The word as the converted texts hold it: capitals, no accent")
	void word() {
		assertEquals("ROBE", SearchPrefilter.word("robe"));
		assertEquals("ETE", SearchPrefilter.word("\u00C9t\u00E9"));
		assertEquals("17ZLA6905~001", SearchPrefilter.word("17zla6905~001"));
		assertEquals("10%_[A", SearchPrefilter.word("10%_[a"), "found as itself: CHARINDEX has no wildcard");
		assertEquals("E", SearchPrefilter.word("e\u0301"), "an accent typed apart");
		assertEquals("STRASSE", SearchPrefilter.word("stra\u00DFe"), "as the LIKE reads it");
	}

	@Test
	@DisplayName("No test for a word with a character it cannot follow: the LIKE alone")
	void noWord() {
		for (String typed : new String[] { "b\u0153uf", "\u00E6", "\u00FE", "\u00F8", "m\u00B2", "quoi?", "\u0642\u0645\u064A\u0635",
				"5\u20AC", "", null }) {
			assertNull(SearchPrefilter.word(typed), typed);
		}
	}

	@Test
	@DisplayName("The condition is asked only when the converted text holds the word or a character it could not convert")
	void sql() {
		String sql = SearchPrefilter.sql("i.name", "?", "i.name LIKE ?");
		assertEquals("CASE WHEN CHARINDEX(CAST(? AS VARCHAR(255)) COLLATE Cyrillic_General_BIN2, UPPER(REPLACE((i.name) COLLATE"
				+ " Cyrillic_General_BIN2, '?', CAST(? AS VARCHAR(255)) COLLATE Cyrillic_General_BIN2))) > 0"
				+ " THEN CASE WHEN i.name LIKE ? THEN 1 ELSE 0 END ELSE 0 END = 1", sql);
	}
}
