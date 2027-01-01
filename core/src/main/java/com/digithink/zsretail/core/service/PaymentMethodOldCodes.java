package com.digithink.zsretail.core.service;

import java.util.ArrayList;
import java.util.List;

import com.digithink.zsretail.core.convention.ConventionPaymentMethods;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.14.0: the codes a payment method had before at the head office (payment_method.old_codes, a JSON list, the oldest first). Its
 * stores know a method without a fixed type by its code only: with these a store finds its own row again and gives it the new
 * code. A fixed method's are not sent (its type says it): they tell the head office what a code kept in a convention means.
 * Written by a head office only (HoPaymentMethods); a store has none.
 */
public final class PaymentMethodOldCodes {

	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static final TypeReference<List<String>> CODES = new TypeReference<List<String>>() {
	};

	private PaymentMethodOldCodes() {
	}

	/** The oldest first; a new list each time, empty: none. */
	public static List<String> of(PaymentMethod method) {
		String stored = method.getOldCodes();
		if (stored == null || stored.trim().isEmpty()) {
			return new ArrayList<>();
		}
		try {
			return new ArrayList<>(MAPPER.readValue(stored, CODES));
		} catch (JsonProcessingException e) {
			throw new IllegalStateException("payment_method.old_codes of " + method.getCode() + " cannot be read", e);
		}
	}

	public static void set(PaymentMethod method, List<String> codes) {
		try {
			method.setOldCodes(codes.isEmpty() ? null : MAPPER.writeValueAsString(codes));
		} catch (JsonProcessingException e) {
			throw new IllegalStateException(e);
		}
	}

	/** Whether the method had this code before, compared as the codes are (trimmed, case ignored). */
	public static boolean has(PaymentMethod method, String code) {
		return of(method).stream().anyMatch(old -> same(old, code));
	}

	/** Two writings of the same code. */
	public static boolean same(String a, String b) {
		String key = ConventionPaymentMethods.key(a);
		return key != null && key.equals(ConventionPaymentMethods.key(b));
	}
}
