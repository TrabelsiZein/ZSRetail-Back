package com.digithink.zsretail.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/**
 * 3.12.0: promotion.new-offers.enabled, a store and a head office alike. Absent or blank: on since 3.14.0; true, trimmed
 * and in any case: on. False, and any other value: off, the latter with one WARN, never a refused start.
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
	@DisplayName("On with true (trimmed, any case); 3.14.0: without the line or blank too; off with false or a wrong value, the start goes on")
	void values() {
		check(true, "true");
		check(true, " True ");
		check(true, null);
		check(true, "");
		check(true, "  ");
		for (String off : new String[] { "false", " FALSE ", "yes", "1", "ture" }) {
			check(false, off);
		}
	}
}
