package com.digithink.zsretail.core.model;

import java.io.IOException;
import java.math.BigDecimal;

import com.digithink.zsretail.core.exception.LoyaltyLevelRefusal;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;

/**
 * 3.8.0, loyalty member levels: the JSON reading of a level's starting points and of the programme's validity in
 * months, whole numbers. Jackson alone reads 10.5 into an Integer as 10 without a word; here a number with a fraction,
 * or a text that is not a whole number, is refused with its code (LoyaltyLevelRefusal, answered 400 by LoyaltyAPI).
 * Accepted: a whole number (1000, 1000.0), a text of digits ("1000"). Null stays null; an empty text is null for the
 * starting points (refused later as missing) and 0 for the validity ("empty means 0"). This is the type of the field,
 * checked whether levels are on or off.
 */
public final class LoyaltyLevelNumbers {

	private LoyaltyLevelNumbers() {
	}

	/** A whole number that fits an int, or null when the value is not one. */
	static Integer whole(BigDecimal value) {
		if (value == null) {
			return null;
		}
		try {
			BigDecimal stripped = value.stripTrailingZeros();
			if (stripped.scale() > 0) {
				return null;
			}
			return stripped.intValueExact();
		} catch (ArithmeticException e) {
			return null;
		}
	}

	/** The value read: a whole number, or emptyText for an empty text; anything else is refused. */
	private static Integer read(JsonParser p, Integer emptyText, Refuse refuse) throws IOException {
		JsonToken token = p.currentToken();
		if (token == JsonToken.VALUE_NUMBER_INT || token == JsonToken.VALUE_NUMBER_FLOAT) {
			Integer value = whole(p.getDecimalValue());
			if (value == null) {
				throw refuse.of(p.getText());
			}
			return value;
		}
		if (token == JsonToken.VALUE_STRING) {
			String text = p.getText().trim();
			if (text.isEmpty()) {
				return emptyText;
			}
			Integer value;
			try {
				value = whole(new BigDecimal(text));
			} catch (NumberFormatException e) {
				value = null;
			}
			if (value == null) {
				throw refuse.of(p.getText());
			}
			return value;
		}
		throw refuse.of(p.getText());
	}

	private interface Refuse {
		LoyaltyLevelRefusal of(String value);
	}

	/** LoyaltyProgramLevel.minPoints. */
	public static final class MinPoints extends StdDeserializer<Integer> {

		private static final long serialVersionUID = 1L;

		public MinPoints() {
			super(Integer.class);
		}

		@Override
		public Integer deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
			return read(p, null, value -> new LoyaltyLevelRefusal(LoyaltyLevelRefusal.MIN_POINTS_INVALID,
					"A level's starting points must be a whole number of 0 or more: '" + value + "'", "value", value));
		}
	}

	/** LoyaltyProgram.levelValidityMonths. */
	public static final class ValidityMonths extends StdDeserializer<Integer> {

		private static final long serialVersionUID = 1L;

		public ValidityMonths() {
			super(Integer.class);
		}

		@Override
		public Integer deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
			return read(p, 0, value -> new LoyaltyLevelRefusal(LoyaltyLevelRefusal.VALIDITY_INVALID,
					"The levels' validity must be a whole number of months, 0 or more: '" + value + "'", "value", value));
		}
	}
}
