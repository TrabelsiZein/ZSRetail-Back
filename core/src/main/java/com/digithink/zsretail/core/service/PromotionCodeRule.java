package com.digithink.zsretail.core.service;

import java.util.Objects;

import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.model.Promotion;

/**
 * 3.13.1: a promotion's code has {@value #MAX} characters at most, what Business Central keeps of it (the column holds more).
 * Asked of a new promotion and of a code that changes: a longer one stored before stays and is saved as it is. Refused with
 * PROMOTION_CODE_TOO_LONG (max, length). Read by PromotionService.save only: a promotion received from the headoffice
 * ({@code saveReceived}) is never refused for its code's length.
 */
public final class PromotionCodeRule {

	public static final int MAX = 20;

	private PromotionCodeRule() {
	}

	/** Before a save; stored: the promotion as saved before, null for a new one. */
	public static void check(Promotion sent, Promotion stored) {
		String code = trimmed(sent.getCode());
		if (code.length() <= MAX || stored != null && Objects.equals(code, trimmed(stored.getCode()))) {
			return;
		}
		throw ConventionException.refused("PROMOTION_CODE_TOO_LONG", "A promotion's code has at most " + MAX
				+ " characters.", "max", MAX, "length", code.length());
	}

	private static String trimmed(String code) {
		return code == null ? "" : code.trim();
	}
}
