package com.digithink.zsretail.core.convention;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 3.6.0 (ZEN): a convention's accepted payment methods (docs/modules/conventions.md, "Accepted payment methods"). Codes,
 * never ids, so the list survives the copy from the head office to the stores. One rule for the save of a convention,
 * its copy, the till's card answer and the sale check:
 * <ul>
 * <li>a code is compared trimmed, case ignored (payment_method.code is unique in SQL Server's case-insensitive
 * collation);</li>
 * <li>an empty list accepts every method (every convention of before);</li>
 * <li>loyalty points are no payment method: never judged here (Zein, 2026-12-04, decision A).</li>
 * </ul>
 */
public final class ConventionPaymentMethods {

	private ConventionPaymentMethods() {
	}

	/** The comparison key of a code: trimmed, upper-cased; null when blank. */
	public static String key(String code) {
		if (code == null) {
			return null;
		}
		String trimmed = code.trim();
		return trimmed.isEmpty() ? null : trimmed.toUpperCase(Locale.ROOT);
	}

	/**
	 * The codes as kept: trimmed, the blank ones dropped, each code once whatever its case (the first spelling kept),
	 * sorted case ignored. Never null.
	 */
	public static List<String> normalise(Collection<String> codes) {
		if (codes == null || codes.isEmpty()) {
			return new ArrayList<>();
		}
		Map<String, String> byKey = new LinkedHashMap<>();
		for (String code : codes) {
			String key = key(code);
			if (key != null) {
				byKey.putIfAbsent(key, code.trim());
			}
		}
		List<String> kept = new ArrayList<>(byKey.values());
		kept.sort(String.CASE_INSENSITIVE_ORDER);
		return kept;
	}

	/** Whether a method of this code may pay: the list empty (every method), or the code in it, case ignored. */
	public static boolean accepts(Collection<String> accepted, String methodCode) {
		if (accepted == null || accepted.isEmpty()) {
			return true;
		}
		String key = key(methodCode);
		if (key == null) {
			return false;
		}
		for (String code : accepted) {
			if (key.equals(key(code))) {
				return true;
			}
		}
		return false;
	}

	/** The codes sorted, never null (a view's and a copy's list, a new list each time). */
	public static List<String> sorted(Collection<String> codes) {
		return normalise(codes);
	}
}
