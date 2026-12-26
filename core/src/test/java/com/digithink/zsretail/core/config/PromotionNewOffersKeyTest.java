package com.digithink.zsretail.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/**
 * 3.12.0: promotion.new-offers.enabled, a store and a head office alike. Absent, blank or false: off. True, trimmed and in any
 * case: on. Any other value: off with one WARN, never a refused start.
 */
class PromotionNewOffersKeyTest {

	private static void check(boolean on, String value) {
		for (String type : new String[] { "STORE", "HEAD_OFFICE" }) {
			MockEnvironment env = new MockEnvironment().withProperty("node.type", type);
			if (value != null) {
				env.setProperty(NodeOwnership.PROMOTION_NEW_OFFERS_KEY, value);
			}
			NodeOwnership ownership = NodeOwnership.resolve(env); // the start goes on
			assertEquals(on, NodeOwnership.isPromotionNewOffersSet(env), type + " " + value);
			assertEquals(on, InstallationSummary.summary(env, ownership).contains(", new promotion offers on, "), type + " " + value);
		}
	}

	@Test
	@DisplayName("True only (trimmed, any case); no line, blank, false or a wrong value: off, the start goes on")
	void values() {
		check(true, "true");
		check(true, " True ");
		check(false, null);
		for (String off : new String[] { "", "  ", " FALSE ", "yes", "1", "ture" }) {
			check(false, off);
		}
	}
}
