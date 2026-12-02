package com.digithink.zsretail.headoffice.controller;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.headoffice.service.HoPromotionService;

/**
 * 3.6.0, conventions step 6, part A1: at the head office a promotion reserved to a convention needs no convention right
 * beyond the promotion's own. The promotions API and its service check no convention key (read:admin-conventions,
 * write:admin-conventions) and hold no user check of their own: what the Promotions page needs (its route's right)
 * is all a reserved promotion needs. The reserved promotion's save itself: HoPromotionServiceTest (D4), with no user.
 */
class HoPromotionRightsTest {

	@Test
	@DisplayName("The head office's promotions API and service name no convention right and check no user's right")
	void noConventionRight() throws IOException {
		for (Class<?> type : new Class<?>[] { HoPromotionTargetAPI.class, HoPromotionService.class }) {
			for (Field field : type.getDeclaredFields()) {
				assertFalse(CurrentUserProvider.class.isAssignableFrom(field.getType()),
						type.getSimpleName() + " checks a user's right: " + field.getName());
			}
			String bytecode = bytecode(type);
			assertFalse(bytecode.contains("admin-conventions"), type.getSimpleName() + " names a convention right");
			assertFalse(bytecode.contains("currentUserHasPermission"), type.getSimpleName() + " checks a permission");
		}
		assertTrue(bytecode(HoPromotionService.class).contains("ConventionId"), "the service does handle the reservation");
	}

	/** The class file as text (its constant pool holds the strings and the names of the methods it calls). */
	private static String bytecode(Class<?> type) throws IOException {
		try (InputStream in = type.getResourceAsStream(type.getSimpleName() + ".class")) {
			return new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
		}
	}
}
