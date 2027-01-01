package com.digithink.zsretail.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import com.digithink.zsretail.core.seller.SellerSettings;

/**
 * 3.7.0, sellers (docs/modules/sellers.md, decision 3): seller.enabled. Absent, blank or false: off on a store. True, trimmed and in
 * any case, on a store: on. Any other value: off with one WARN, never a refused start. 3.12.0, true on a head office: the sellers
 * of its stores managed there, another question; it still never sells. 3.14.0: there it is on without the line too.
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
		assertFalse(NodeOwnership.isHeadOfficeSellersSet(env));
		assertFalse(Installation.HEAD_OFFICE_SELLERS.isTrue(env));
	}

	@Test
	@DisplayName("A store: no line, a blank line or false: off, and the start goes on; a head office: false only")
	void offByDefault() {
		for (MockEnvironment env : new MockEnvironment[] { store(), store().withProperty(NodeOwnership.SELLER_KEY, ""),
				store().withProperty(NodeOwnership.SELLER_KEY, " FALSE "),
				headOffice().withProperty(NodeOwnership.SELLER_KEY, " FALSE ") }) {
			assertOff(env);
		}
	}

	@Test
	@DisplayName("3.14.0: a head office without the line, or with a blank one, manages the sellers of its stores; it still never sells")
	void headOfficeByDefault() {
		for (MockEnvironment env : new MockEnvironment[] { headOffice(), headOffice().withProperty(NodeOwnership.SELLER_KEY, "  ") }) {
			NodeOwnership.resolve(env);
			assertTrue(Installation.HEAD_OFFICE_SELLERS.isTrue(env));
			assertTrue(mode(env).isHeadOfficeSellersEnabled());
			assertFalse(Installation.SELLER.isTrue(env));
			assertFalse(mode(env).isSellerEnabled());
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
			assertFalse(mode(env).isHeadOfficeSellersEnabled(), "a store");
		}
		MockEnvironment office = headOffice().withProperty(NodeOwnership.SELLER_KEY, " True ");
		assertFalse(Installation.SELLER.isTrue(office), "a head office never sells");
		assertTrue(Installation.HEAD_OFFICE_SELLERS.isTrue(office));
		assertTrue(mode(office).isHeadOfficeSellersEnabled());
		assertFalse(mode(office).isSellerEnabled());
	}

	@Test
	@DisplayName("3.12.0: ownership.sellers=HEAD_OFFICE on a store with the module on: the head office's; without the module: LOCAL")
	void owner() {
		MockEnvironment follows = store().withProperty("ownership.sellers", "HEAD_OFFICE").withProperty("headoffice.url",
				"http://ho/api").withProperty("headoffice.api-key", "k");
		assertFalse(mode(follows).isSellersOwnedByHeadOffice(), "seller.enabled is not true: ignored, the start goes on");
		assertFalse(Installation.SELLERS_FROM_HEAD_OFFICE.isTrue(follows));
		follows.withProperty(NodeOwnership.SELLER_KEY, "true");
		assertTrue(mode(follows).isSellersOwnedByHeadOffice());
		assertTrue(Installation.SELLERS_FROM_HEAD_OFFICE.isTrue(follows));
		assertFalse(mode(store().withProperty(NodeOwnership.SELLER_KEY, "true")).isSellersOwnedByHeadOffice(), "no line: LOCAL");
	}

	@Test
	@DisplayName("Another value: the module off with one WARN, never a refused start")
	void wrongValue() {
		for (MockEnvironment env : new MockEnvironment[] { store().withProperty(NodeOwnership.SELLER_KEY, "yes"),
				store().withProperty(NodeOwnership.SELLER_KEY, "1"),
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
