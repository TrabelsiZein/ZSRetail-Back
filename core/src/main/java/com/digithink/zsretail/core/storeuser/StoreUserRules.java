package com.digithink.zsretail.core.storeuser;

import java.nio.charset.Charset;
import java.util.Locale;

import com.digithink.zsretail.core.security.FactoryPasswords;
import com.digithink.zsretail.core.security.SystemRoles;

/** 3.13.0: what a user and a role of the stores may be, checked at the head office before they are kept, at the store before it writes. */
public final class StoreUserRules {

	public static final int LOGIN_LENGTH = 50;
	public static final int NAME_LENGTH = 100;
	public static final int ROLE_NAME_LENGTH = 50;
	public static final int KEY_LENGTH = 36;
	/** A bcrypt hash, as UserAccountService recognizes one. */
	private static final String HASH = "\\$2[aby]\\$\\d\\d\\$[./A-Za-z0-9]{53}";

	private StoreUserRules() {
	}

	/** The administrator of each store: never the head office's to create, change or switch off. */
	public static boolean reservedLogin(String login) {
		return FactoryPasswords.ADMIN.equals(lower(login));
	}

	/** ADMIN: never edited nor sent. */
	public static boolean reservedRole(String name) {
		return SystemRoles.ADMIN.equals(upper(name));
	}

	public static boolean hash(String value) {
		return value != null && value.matches(HASH);
	}

	/** The names and logins of a store are kept in columns of Latin letters: another letter would come back as "?". */
	public static boolean latin(String value) {
		return Charset.forName("windows-1252").newEncoder().canEncode(value);
	}

	/** As the database compares two logins. */
	public static String lower(String value) {
		return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
	}

	public static String upper(String value) {
		return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
	}
}
