package com.digithink.zsretail.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import com.digithink.zsretail.core.seller.SellerSettings;

/**
 * 3.7.0, sellers (docs/modules/sellers.md, decision 3): seller.enabled. Absent, blank or false: off. True, trimmed and in
 * any case, on a store: on. Any other value, or true on a head office (decision 1: it never sells): off with one WARN,
 * never a refused start.
 */
class SellerKeyTest {

	private static MockEnvironment store() {
		return new MockEnvironment();
	}

	private static MockEnvironment headOffice() {
		return new MockEnvironment().withProperty("node.type", "HEAD_OFFICE");
	}

	private static ApplicationModeService mode(MockEnvironment env) {
		try {
			ApplicationModeService mode = new ApplicationModeService();
			java.lang.reflect.Field field = ApplicationModeService.class.getDeclaredField("environment");
			field.setAccessible(true);
			field.set(mode, env);
			java.lang.reflect.Method init = ApplicationModeService.class.getDeclaredMethod("initOwnership");
			init.setAccessible(true);
			init.invoke(mode);
			return mode;
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	private static void assertOff(MockEnvironment env) {
		NodeOwnership.resolve(env); // the start goes on
		assertFalse(NodeOwnership.isSellerSet(env));
		assertFalse(Installation.SELLER.isTrue(env));
		assertFalse(mode(env).isSellerEnabled());
	}

	@Test
	@DisplayName("No line, a blank line or false: off, and the start goes on (store and head office)")
	void offByDefault() {
		for (MockEnvironment env : new MockEnvironment[] { store(), headOffice(),
				store().withProperty(NodeOwnership.SELLER_KEY, ""), headOffice().withProperty(NodeOwnership.SELLER_KEY, "  "),
				store().withProperty(NodeOwnership.SELLER_KEY, " FALSE ") }) {
			assertOff(env);
		}
	}

	@Test
	@DisplayName("true, trimmed and in any case, on a store: on")
	void on() {
		for (MockEnvironment env : new MockEnvironment[] { store().withProperty(NodeOwnership.SELLER_KEY, "true"),
				store().withProperty(NodeOwnership.SELLER_KEY, " True ") }) {
			NodeOwnership.resolve(env);
			assertTrue(NodeOwnership.isSellerSet(env));
			assertTrue(Installation.SELLER.isTrue(env));
			assertTrue(mode(env).isSellerEnabled());
		}
	}

	@Test
	@DisplayName("Another value, or true on a head office: the module off with one WARN, never a refused start")
	void wrongValueOrHeadOffice() {
		for (MockEnvironment env : new MockEnvironment[] { store().withProperty(NodeOwnership.SELLER_KEY, "yes"),
				store().withProperty(NodeOwnership.SELLER_KEY, "1"), headOffice().withProperty(NodeOwnership.SELLER_KEY, "true"),
				headOffice().withProperty(NodeOwnership.SELLER_KEY, "ture") }) {
			assertOff(env);
		}
	}

	@Test
	@DisplayName("SELLER_MODE: MANDATORY in any case, anything else (the row absent too) OPTIONAL; the card range VND-")
	void modeAndRange() {
		assertEquals(SellerSettings.MANDATORY, SellerSettings.mode(" Mandatory "));
		assertEquals(SellerSettings.OPTIONAL, SellerSettings.mode(null));
		assertEquals(SellerSettings.OPTIONAL, SellerSettings.mode("OBLIGATOIRE"));
		assertTrue(SellerSettings.inCardRange("VND-000001"));
		assertFalse(SellerSettings.inCardRange("VND000001"));
		assertFalse(SellerSettings.inCardRange(null));
	}
}
