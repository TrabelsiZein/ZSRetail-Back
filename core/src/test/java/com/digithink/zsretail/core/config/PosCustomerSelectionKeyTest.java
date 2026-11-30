package com.digithink.zsretail.core.config;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import com.digithink.zsretail.core.support.TestModes;

/**
 * 3.6.0: pos.customer-selection.enabled, the till's "Clients" button, a store module switch as warranty.enabled. Absent,
 * blank or false: off (every sale is the default customer's), the start goes on. True, trimmed and in any case: on, on a
 * store. Any other value stops the start naming the key; so does true on a head office (it has no till).
 */
class PosCustomerSelectionKeyTest {

	private static final String KEY = NodeOwnership.POS_CUSTOMER_SELECTION_KEY;

	private static MockEnvironment store() {
		return new MockEnvironment();
	}

	private static MockEnvironment headOffice() {
		return new MockEnvironment().withProperty("node.type", "HEAD_OFFICE");
	}

	@Test
	@DisplayName("The key's name")
	void name() {
		assertTrue("pos.customer-selection.enabled".equals(KEY), KEY);
	}

	@Test
	@DisplayName("No line, a blank one or false: off, and the start goes on (store and head office)")
	void offByDefault() {
		for (MockEnvironment env : new MockEnvironment[] { store(), headOffice(), store().withProperty(KEY, ""),
				store().withProperty(KEY, "  "), headOffice().withProperty(KEY, ""), store().withProperty(KEY, " FALSE "),
				headOffice().withProperty(KEY, "false") }) {
			NodeOwnership.resolve(env);
			assertFalse(NodeOwnership.isPosCustomerSelectionSet(env));
		}
		assertFalse(TestModes.of(store()).isPosCustomerSelectionEnabled(), "ApplicationModeService: off");
	}

	@Test
	@DisplayName("true, trimmed and in any case: on, on a store")
	void onOnAStore() {
		MockEnvironment env = store().withProperty(KEY, " True ");
		NodeOwnership.resolve(env);
		assertTrue(NodeOwnership.isPosCustomerSelectionSet(env));
		assertTrue(TestModes.of(store().withProperty(KEY, "true")).isPosCustomerSelectionEnabled());
	}

	@Test
	@DisplayName("Another value stops the start naming the key")
	void otherValueRefused() {
		for (String value : new String[] { "yes", "1", "on", "ture" }) {
			MockEnvironment env = store().withProperty(KEY, value);
			IllegalStateException refused = assertThrows(IllegalStateException.class, () -> NodeOwnership.resolve(env));
			assertTrue(refused.getMessage().contains(KEY), refused.getMessage());
		}
	}

	@Test
	@DisplayName("true on a head office stops the start: it has no till")
	void refusedOnAHeadOffice() {
		MockEnvironment env = headOffice().withProperty(KEY, "true");
		IllegalStateException refused = assertThrows(IllegalStateException.class, () -> NodeOwnership.resolve(env));
		assertTrue(refused.getMessage().contains("head office"), refused.getMessage());
		assertThrows(IllegalStateException.class, () -> NodeOwnership.isPosCustomerSelectionSet(env));
	}
}
