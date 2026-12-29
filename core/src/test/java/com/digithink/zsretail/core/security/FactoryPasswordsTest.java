package com.digithink.zsretail.core.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.security.FactoryPasswords.Refusal;

/** 3.12.0: whose password is still the one of the installation, and what a new one may be. */
class FactoryPasswordsTest {

	private int checks;

	/** "hash:" + the password; counts the checks, each of which costs a fifth of a second in the application. */
	private final PasswordEncoder encoder = new PasswordEncoder() {
		@Override
		public String encode(CharSequence raw) {
			return "hash:" + raw;
		}

		@Override
		public boolean matches(CharSequence raw, String encoded) {
			checks++;
			return encode(raw).equals(encoded);
		}
	};

	private final FactoryPasswords factory = new FactoryPasswords(false, encoder);

	private UserAccount user(String login, String password) {
		UserAccount user = new UserAccount();
		user.setUsername(login);
		user.setPassword(encoder.encode(password));
		return user;
	}

	@Test
	@DisplayName("admin and responsible with a password given at an installation, today's or an older one, must change it; the cashier never")
	void mustChange() {
		assertTrue(factory.mustChange(user("admin", ""), "P@ssw0rd"));
		assertTrue(factory.mustChange(user("Admin", ""), "Admin@123"));
		assertTrue(factory.mustChange(user("responsible", ""), "123.0"));
		assertTrue(factory.mustChange(user("responsible", ""), "Resp@123"));
		assertFalse(factory.mustChange(user("cashier", ""), "cashier"));
		assertFalse(factory.mustChange(user("admin", ""), "123.0"));
		assertFalse(factory.mustChange(user("sami", ""), "P@ssw0rd"), "another user: their administrator gave it");
	}

	@Test
	@DisplayName("3.13.0: whoever the head office asked it of must change it, whatever the password, even with signin.factory-passwords=true")
	void askedByTheHeadOffice() {
		UserAccount sami = user("sami", "Premier-1");
		sami.setPasswordToChoose(true);
		assertTrue(factory.mustChange(sami, "Premier-1"));
		assertTrue(new FactoryPasswords(true, encoder).mustChange(sami, "Premier-1"));
		sami.setPasswordToChoose(false);
		assertFalse(factory.mustChange(sami, "Premier-1"));
	}

	@Test
	@DisplayName("Shown on the Users page: the three of them; each password is checked once")
	void stillHas() {
		assertTrue(factory.stillHas(user("cashier", "cashier")));
		assertTrue(factory.stillHas(user("responsible", "Resp@123")));
		assertFalse(factory.stillHas(user("cashier", "Caisse-77")));
		int before = checks;
		assertTrue(factory.stillHas(user("cashier", "cashier")));
		assertFalse(factory.stillHas(user("cashier", "Caisse-77")));
		assertFalse(factory.stillHas(user("sami", "cashier")));
		assertEquals(before, checks);
	}

	@Test
	@DisplayName("A new password: none of the installations', at least six characters, not the username")
	void newOne() {
		assertEquals(Refusal.PASSWORD_FACTORY, factory.refusalOf("admin", "P@ssw0rd"));
		assertEquals(Refusal.PASSWORD_FACTORY, factory.refusalOf("admin", "cashier"));
		assertEquals(Refusal.PASSWORD_SHORT, factory.refusalOf("admin", "12345"));
		assertEquals(Refusal.PASSWORD_SHORT, factory.refusalOf("admin", "        "));
		assertEquals(Refusal.PASSWORD_SHORT, factory.refusalOf("admin", null));
		assertEquals(Refusal.PASSWORD_IS_LOGIN, factory.refusalOf("responsible", "Responsible"));
		assertNull(factory.refusalOf("admin", "123456"));
	}

	@Test
	@DisplayName("signin.factory-passwords=true: nothing is asked, shown nor refused")
	void kept() {
		FactoryPasswords kept = new FactoryPasswords(true, encoder);
		assertFalse(kept.mustChange(user("admin", ""), "P@ssw0rd"));
		assertFalse(kept.stillHas(user("cashier", "cashier")));
		assertFalse(kept.isOne("cashier"));
	}
}
