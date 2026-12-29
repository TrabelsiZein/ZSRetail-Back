package com.digithink.zsretail.core.config;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

/** 3.13.0 (docs/modules/store-users.md): user.enabled at a head office, ownership.users=HEAD_OFFICE at a store; nothing without them. */
class UserKeyTest {

	private static MockEnvironment store() {
		return new MockEnvironment().withProperty("headoffice.url", "http://ho/api").withProperty("headoffice.api-key", "k");
	}

	private static MockEnvironment headOffice() {
		return new MockEnvironment().withProperty("node.type", "HEAD_OFFICE");
	}

	private static ApplicationModeService mode(MockEnvironment env) {
		ApplicationModeService mode = new ApplicationModeService();
		ReflectionTestUtils.setField(mode, "environment", env);
		ReflectionTestUtils.invokeMethod(mode, "initOwnership");
		return mode;
	}

	private static void assertOff(MockEnvironment env) {
		assertFalse(mode(env).isHeadOfficeUsersEnabled());
		assertFalse(Installation.HEAD_OFFICE_USERS.isTrue(env));
		assertFalse(mode(env).isUsersOwnedByHeadOffice());
		assertFalse(Installation.USERS_FROM_HEAD_OFFICE.isTrue(env));
	}

	@Test
	@DisplayName("No line, a blank line, false or another word: off, and the start goes on; user.enabled on a store means nothing")
	void off() {
		for (MockEnvironment env : new MockEnvironment[] { store(), headOffice(), headOffice().withProperty("user.enabled", " "),
				headOffice().withProperty("user.enabled", "FALSE"), headOffice().withProperty("user.enabled", "yes"),
				store().withProperty("user.enabled", "true"), store().withProperty("ownership.users", " "),
				store().withProperty("ownership.users", "LOCAL") }) {
			assertOff(env);
		}
	}

	@Test
	@DisplayName("On: user.enabled=true at a head office; ownership.users=HEAD_OFFICE at a store, without another line")
	void on() {
		MockEnvironment office = headOffice().withProperty("user.enabled", " True ");
		assertTrue(mode(office).isHeadOfficeUsersEnabled());
		assertTrue(Installation.HEAD_OFFICE_USERS.isTrue(office));
		assertFalse(mode(office).isUsersOwnedByHeadOffice(), "its own users stay its own");
		MockEnvironment follows = store().withProperty("ownership.users", "head_office");
		assertTrue(mode(follows).isUsersOwnedByHeadOffice());
		assertTrue(Installation.USERS_FROM_HEAD_OFFICE.isTrue(follows));
		assertFalse(mode(follows).isHeadOfficeUsersEnabled());
	}
}
