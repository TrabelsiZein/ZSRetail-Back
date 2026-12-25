package com.digithink.zsretail.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/**
 * 3.12.0 (ZEN): storesettings.enabled, a head office only. Absent, blank or false: off. True, trimmed and in any case: on. Any
 * other value: off with one WARN, never a refused start. A store never reads it.
 */
class StoreSettingsKeyTest {

	private static MockEnvironment headOffice(String value) {
		return new MockEnvironment().withProperty("node.type", "HEAD_OFFICE").withProperty(NodeOwnership.STORE_SETTINGS_KEY, value);
	}

	private static void check(boolean on, MockEnvironment env) {
		NodeOwnership ownership = NodeOwnership.resolve(env); // the start goes on
		assertEquals(on, NodeOwnership.isStoreSettingsSet(env));
		assertEquals(on, Installation.STORE_SETTINGS.isTrue(env));
		assertEquals(on, InstallationSummary.summary(env, ownership).contains(", settings of the stores on, "));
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
		check(false, new MockEnvironment().withProperty(NodeOwnership.STORE_SETTINGS_KEY, "true"));
		assertFalse(NodeOwnership.isStoreSettingsSet(new MockEnvironment().withProperty(NodeOwnership.STORE_SETTINGS_KEY, "x")));
		assertTrue(NodeOwnership.isStoreSettingsSet(headOffice("TRUE")));
	}
}
