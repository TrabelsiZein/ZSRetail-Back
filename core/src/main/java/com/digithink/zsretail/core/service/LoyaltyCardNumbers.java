package com.digithink.zsretail.core.service;

import java.util.Locale;

import com.digithink.zsretail.core.repository.LoyaltyMemberRepository;

/**
 * Head office plan, step 4: card numbers of a shared loyalty register. A head office numbers its cards LYL-HO-000001, a
 * store whose loyalty is owned by its head office LYL-&lt;store code&gt;-000001, each with its own sequence: the highest
 * number of its prefix plus one. 3.7.0 (loyalty members step 1): today's LYL-000001 (loyalty LOCAL, prefix
 * {@link #LOCAL_PREFIX}) is made here too, and the highest number is asked to the database
 * ({@link LoyaltyMemberRepository#findMaxCardSequence}): no card is read into the application any more.
 */
public final class LoyaltyCardNumbers {

	public static final String HEAD_OFFICE_CODE = "HO";

	static final String START = "LYL-";

	/** The cards of loyalty LOCAL: LYL-000001 (only digits after LYL-, so the network's cards never count). */
	public static final String LOCAL_PREFIX = START;

	static final char LIKE_ESCAPE = '!';

	/** The longest sequence read (a BIGINT holds 18 digits); a longer part after the prefix is not a sequence. */
	static final int MAX_SEQUENCE_DIGITS = 18;

	private LoyaltyCardNumbers() {
	}

	/**
	 * 3.6.0, conventions step 3 (C1): true for a number of the loyalty cards' range, LYL-... (a store's LYL-000001, the
	 * network's LYL-&lt;code&gt;-000001 and LYL-HO-000001): every loyalty card number is made by the server in it, so no
	 * convention card may take one (ConventionNumbers.inLoyaltyRange). An uppercase number; null is not.
	 */
	public static boolean inRange(String number) {
		return number != null && number.startsWith(START);
	}

	/** LYL-&lt;code&gt;-, the code trimmed and uppercase. */
	public static String prefixOf(String code) {
		return START + code.trim().toUpperCase(Locale.ROOT) + "-";
	}

	/** The next card number of this prefix, the database's highest sequence of the prefix plus one. */
	public static String next(String prefix, LoyaltyMemberRepository members) {
		return next(prefix, members.findMaxCardSequence(likePattern(prefix), prefix.length()));
	}

	/** The next card number of this prefix: the highest sequence plus one (none: 1), six digits at least. */
	public static String next(String prefix, Long highest) {
		return prefix + String.format("%06d", (highest == null ? 0L : highest) + 1);
	}

	/**
	 * The sequence of a card of this prefix (its part after the prefix, 1 to {@value #MAX_SEQUENCE_DIGITS} digits), or null
	 * for another card: the rule of the database's query, in Java (its test double and its test).
	 */
	public static Long sequenceOf(String prefix, String card) {
		if (card == null || card.length() <= prefix.length()
				|| !card.regionMatches(true, 0, prefix, 0, prefix.length())) {
			return null;
		}
		String suffix = card.substring(prefix.length());
		if (suffix.length() > MAX_SEQUENCE_DIGITS || !suffix.chars().allMatch(c -> c >= '0' && c <= '9')) {
			return null;
		}
		return Long.parseLong(suffix);
	}

	/** A LIKE pattern for every card of the prefix, with '!' escaping the characters LIKE reads (SQL Server: % _ [). */
	public static String likePattern(String prefix) {
		StringBuilder pattern = new StringBuilder();
		for (char c : prefix.toCharArray()) {
			if (c == '%' || c == '_' || c == '[' || c == LIKE_ESCAPE) {
				pattern.append(LIKE_ESCAPE);
			}
			pattern.append(c);
		}
		return pattern.append('%').toString();
	}
}
