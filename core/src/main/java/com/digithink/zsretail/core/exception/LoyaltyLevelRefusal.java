package com.digithink.zsretail.core.exception;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 3.8.0, loyalty member levels: a programme's levels or their validity refused (LoyaltyLevels.normalize, and the JSON
 * reading of a whole number, LoyaltyLevelNumbers), with a code and its values so the programme page writes the sentence
 * in the screen's language (serverErrors.&lt;code&gt;). Always 400, nothing written. An IllegalArgumentException: an
 * endpoint that does not know it still answers 400 with the English message. {@code level} is the level's place in the
 * list as sent, from 1. Codes:
 * <ul>
 * <li>LOYALTY_LEVELS_COUNT (count, min, max): levels on with fewer than 1 or more than 10 levels.</li>
 * <li>LOYALTY_LEVEL_NAME_EMPTY (level): a level without a name (blank, with levels on).</li>
 * <li>LOYALTY_LEVEL_NAME_TOO_LONG (level, max): a name longer than 50 characters.</li>
 * <li>LOYALTY_LEVEL_NAME_DUPLICATE (level, name): two levels with one name, case ignored (levels on).</li>
 * <li>LOYALTY_LEVEL_MIN_POINTS_INVALID (level, value): starting points missing, not a whole number, or below 0 (levels
 * on). From the JSON reading, no level (its place is not known there).</li>
 * <li>LOYALTY_LEVEL_MIN_POINTS_DUPLICATE (level, minPoints): two levels starting at the same points (levels on).</li>
 * <li>LOYALTY_LEVEL_NONE_AT_ZERO: no level starts at 0 points, so a member could have no level (levels on).</li>
 * <li>LOYALTY_LEVEL_VALIDITY_INVALID (value): the validity in months not a whole number, or below 0 (levels on).</li>
 * </ul>
 */
public class LoyaltyLevelRefusal extends IllegalArgumentException implements CodedRefusal {

	private static final long serialVersionUID = 1L;

	public static final String COUNT = "LOYALTY_LEVELS_COUNT";
	public static final String NAME_EMPTY = "LOYALTY_LEVEL_NAME_EMPTY";
	public static final String NAME_TOO_LONG = "LOYALTY_LEVEL_NAME_TOO_LONG";
	public static final String NAME_DUPLICATE = "LOYALTY_LEVEL_NAME_DUPLICATE";
	public static final String MIN_POINTS_INVALID = "LOYALTY_LEVEL_MIN_POINTS_INVALID";
	public static final String MIN_POINTS_DUPLICATE = "LOYALTY_LEVEL_MIN_POINTS_DUPLICATE";
	public static final String NONE_AT_ZERO = "LOYALTY_LEVEL_NONE_AT_ZERO";
	public static final String VALIDITY_INVALID = "LOYALTY_LEVEL_VALIDITY_INVALID";

	private final String code;
	private final Map<String, Object> params = new LinkedHashMap<>();

	public LoyaltyLevelRefusal(String code, String message, Object... keysAndValues) {
		super(message);
		this.code = code;
		for (int i = 0; i + 1 < keysAndValues.length; i += 2) {
			params.put(String.valueOf(keysAndValues[i]), keysAndValues[i + 1]);
		}
	}

	@Override
	public String getCode() {
		return code;
	}

	@Override
	public Map<String, Object> getParams() {
		return params;
	}

	/** The body of the answer: {error, code, params}. */
	public Map<String, Object> body() {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("error", getMessage());
		body.put("code", code);
		body.put("params", params);
		return body;
	}
}
