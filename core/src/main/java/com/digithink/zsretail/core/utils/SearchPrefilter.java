package com.digithink.zsretail.core.utils;

import java.util.Locale;

/**
 * 3.12.0 (speed with a large catalogue): a first, cheap test before a LIKE that ignores case or accents. Such a LIKE costs
 * SQL Server about 2 microseconds a value: 0.75 s of a processor for the names and codes of ZEN's 172,641 items; this test
 * first, 0.3 s, whatever the word. It only leaves out rows: the LIKE of before still decides on those it keeps, so no row
 * can be found that was not.
 * <p>
 * The text is converted to a code page without accented Latin letters ({@link #COLLATION}): SQL Server writes each accented
 * letter without its accent, and "?" for a character it cannot write (œ, ß, ², º...). A row passes when its converted text
 * holds the word, or a "?" (replaced by the word: the LIKE then says whether that character is the one typed). Checked on SQL Server 2019 for the 255
 * characters of the databases' code page (1252), 2026-12-24: every character equal to a letter or a figure under
 * Latin1_General_CI_AI or French_CI_AS is converted to it or to "?".
 * <p>
 * Only for a <b>varchar</b> text of a collation that check was made under: an nvarchar text is not converted (its "Crème"
 * would be refused for "creme"). A search asks {@code core.repository.SearchPrefilterColumns} first, and sends the LIKE
 * alone when the answer is no.
 */
public final class SearchPrefilter {

	/** Cyrillic: its code page (1251) has no accented Latin letter; binary, so the word is found by its characters. */
	static final String COLLATION = "Cyrillic_General_BIN2";

	private SearchPrefilter() {
	}

	/**
	 * The word as the converted texts hold it (capitals, no accent), the value of the test's parameter; null when it has a
	 * character this test cannot follow (œ, an Arabic letter, "?"...): then only the LIKE is asked.
	 */
	public static String word(String typed) {
		String word = SearchText.fold(typed).toUpperCase(Locale.ROOT);
		if (word.isEmpty()) {
			return null;
		}
		for (char character : word.toCharArray()) {
			if (character < ' ' || character > '~' || character == '?') {
				return null;
			}
		}
		return word;
	}

	/**
	 * "The first test, then the condition", for SQL Server: text, a varchar expression holding every text the condition reads
	 * (each apart by CHAR(1), so that no word is found across two); word, the parameter of {@link #word}, written twice. A
	 * CASE, because SQL Server may evaluate the two sides of an AND in any order.
	 */
	public static String sql(String text, String word, String condition) {
		String value = "CAST(" + word + " AS VARCHAR(255)) COLLATE " + COLLATION;
		return "CASE WHEN CHARINDEX(" + value + ", UPPER(REPLACE((" + text + ") COLLATE " + COLLATION + ", '?', " + value
				+ "))) > 0 THEN CASE WHEN " + condition + " THEN 1 ELSE 0 END ELSE 0 END = 1";
	}
}
