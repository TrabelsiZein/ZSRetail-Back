package com.digithink.zsretail.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/**
 * 3.12.0 (ZEN): paymentmethod.enabled, a head office only. Absent or blank: on since 3.14.0; true, trimmed and in any case: on.
 * False, and any other value: off with one WARN, never a refused start. A store never reads it.
 */
class PaymentMethodKeyTest {

	private static MockEnvironment headOffice(String value) {
		return new MockEnvironment().withProperty("node.type", "HEAD_OFFICE").withProperty(NodeOwnership.PAYMENT_METHOD_KEY, value);
	}

	private static void check(boolean on, MockEnvironment env) {
		NodeOwnership ownership = NodeOwnership.resolve(env); // the start goes on
		assertEquals(on, NodeOwnership.isPaymentMethodSet(env));
		assertEquals(on, Installation.PAYMENT_METHOD.isTrue(env));
		boolean headOffice = "HEAD_OFFICE".equals(env.getProperty("node.type"));
		assertEquals(on || !headOffice, Installation.PAYMENT_METHOD_PAGES.isTrue(env), "every store has the payment methods' API");
		assertEquals(on, InstallationSummary.summary(env, ownership).contains(", payment methods of the stores on, "));
	}

	@Test
	@DisplayName("A head office: on with true (trimmed, any case); 3.14.0: without the line or blank too; off with false or a wrong value, the start goes on")
	void headOffice() {
		check(true, headOffice("true"));
		check(true, headOffice(" True "));
		check(true, new MockEnvironment().withProperty("node.type", "HEAD_OFFICE"));
		check(true, headOffice(""));
		check(true, headOffice("  "));
		for (String off : new String[] { "false", " FALSE ", "yes", "1", "ture" }) {
			check(false, headOffice(off));
		}
	}

	@Test
	@DisplayName("A store does not read it")
	void store() {
		check(false, new MockEnvironment());
		check(false, new MockEnvironment().withProperty(NodeOwnership.PAYMENT_METHOD_KEY, "true"));
		assertFalse(NodeOwnership.isPaymentMethodSet(new MockEnvironment().withProperty(NodeOwnership.PAYMENT_METHOD_KEY, "x")));
		assertTrue(NodeOwnership.isPaymentMethodSet(headOffice("TRUE")));
	}
}
