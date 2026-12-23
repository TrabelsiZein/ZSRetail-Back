package com.digithink.zsretail.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/**
 * 3.12.0 (ZEN): itemdiscount.enabled, a head office only. Absent, blank or false: off. True, trimmed and in any case: on. Any
 * other value: off with one WARN, never a refused start. A store never reads it.
 */
class ItemDiscountKeyTest {

	private static MockEnvironment headOffice(String value) {
		return new MockEnvironment().withProperty("node.type", "HEAD_OFFICE").withProperty(NodeOwnership.ITEM_DISCOUNT_KEY, value);
	}

	private static void check(boolean on, MockEnvironment env) {
		NodeOwnership ownership = NodeOwnership.resolve(env); // the start goes on
		assertEquals(on, NodeOwnership.isItemDiscountSet(env));
		assertEquals(on, Installation.ITEM_DISCOUNT.isTrue(env));
		assertEquals(on, InstallationSummary.summary(env, ownership).contains(", discounts per item on, "));
	}

	@Test
	@DisplayName("A head office: true only (trimmed, any case); no line, blank, false or a wrong value: off, the start goes on")
	void headOffice() {
		check(true, headOffice("true"));
		check(true, headOffice(" True "));
		check(false, new MockEnvironment().withProperty("node.type", "HEAD_OFFICE"));
		for (String off : new String[] { "", "  ", " FALSE ", "yes", "1", "ture" }) {
			check(false, headOffice(off));
		}
	}

	@Test
	@DisplayName("A store does not read it")
	void store() {
		check(false, new MockEnvironment());
		check(false, new MockEnvironment().withProperty(NodeOwnership.ITEM_DISCOUNT_KEY, "true"));
		assertFalse(NodeOwnership.isItemDiscountSet(new MockEnvironment().withProperty(NodeOwnership.ITEM_DISCOUNT_KEY, "x")));
		assertTrue(NodeOwnership.isItemDiscountSet(headOffice("TRUE")));
	}
}
