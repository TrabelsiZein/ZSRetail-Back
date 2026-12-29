package com.digithink.zsretail.core.security;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.model.UserAccount;

import lombok.extern.log4j.Log4j2;

/**
 * 3.12.0 (docs/modules/sign-in.md, "The factory passwords"): the passwords the installations of every customer were given, today's and
 * those of the versions of before. They are public: whoever still has one chooses another at their next sign-in with a password
 * ({@link JWTAuthenticationFilter}, NewPasswordAPI, the till's PosIdentification). The cashier's account is only shown on the
 * Users page: several people may share it, and the first one would lock out the others.
 */
@Component
@Log4j2
public class FactoryPasswords {

	/** The code of the refusal of a sign-in until the new password is chosen. */
	public static final String CHANGE_REQUIRED = "PASSWORD_CHANGE_REQUIRED";

	public static final String CHANGE_REQUIRED_TEXT = "Ce compte a encore le mot de passe qui lui a été donné : choisissez le vôtre à la"
			+ " page de connexion. / This account still has the password it was given: choose your own on the sign-in page."
			+ " / لا يزال هذا الحساب يستعمل كلمة المرور التي أُعطيت له: اختر كلمة مرورك في صفحة تسجيل الدخول.";

	/** The one user of a new installation, and its password until the first sign-in. */
	public static final String ADMIN = "admin";
	public static final String OF_ADMIN = "P@ssw0rd";

	private static final String RESPONSIBLE = "responsible";
	private static final String CASHIER = "cashier";

	static final int SHORTEST = 6;

	private static final Map<String, List<String>> GIVEN = new HashMap<>();
	static {
		GIVEN.put(ADMIN, Arrays.asList(OF_ADMIN, "Admin@123", "admin123"));
		GIVEN.put(RESPONSIBLE, Arrays.asList("123.0", "admin@123.0", "Resp@123"));
		GIVEN.put(CASHIER, Arrays.asList("cashier", "Cashier@123"));
	}

	/** Why a new password is refused: {@code {"error", "code"}}, the front's serverErrors.&lt;code&gt;. */
	public enum Refusal {

		PASSWORD_FACTORY("Ce mot de passe est celui donné à l'installation : choisissez-en un autre.",
				"This is the password given at the installation: choose another one.",
				"هذه كلمة المرور المعطاة عند التثبيت: اختر كلمة أخرى."),
		PASSWORD_SHORT("Le mot de passe doit avoir au moins " + SHORTEST + " caractères.",
				"The password must have at least " + SHORTEST + " characters.",
				"يجب أن تتكون كلمة المرور من " + SHORTEST + " أحرف على الأقل."),
		PASSWORD_IS_LOGIN("Le mot de passe ne peut pas être l'identifiant.", "The password cannot be the username.",
				"لا يمكن أن تكون كلمة المرور هي اسم المستخدم."),
		/** 3.13.0: the one they were given, typed again. */
		PASSWORD_SAME("Choisissez un autre mot de passe que celui qui vous a été donné.",
				"Choose another password than the one you were given.", "اختر كلمة مرور غير التي أُعطيت لك.");

		private final String text;

		Refusal(String french, String english, String arabic) {
			this.text = french + " / " + english + " / " + arabic;
		}

		public String getText() {
			return text;
		}
	}

	private final boolean kept;
	private final PasswordEncoder encoder;

	/** The answers of {@link #stillHas}, by the password's hash: a check costs a fifth of a second. */
	private final Map<String, Boolean> known = new ConcurrentHashMap<>();

	/** {@code kept}: signin.factory-passwords, the line of a developer's machine and of the tests. */
	public FactoryPasswords(@Value("${signin.factory-passwords:false}") boolean kept, PasswordEncoder encoder) {
		this.kept = kept;
		this.encoder = encoder;
		if (kept) {
			log.warn("signin.factory-passwords=true: the passwords given at the installation are accepted. Never at a customer's");
		}
	}

	/**
	 * This user just gave {@code typed}, their right password: another one is needed before anything else. 3.13.0: also while the
	 * head office asked it of them (UserAccount.passwordToChoose, docs/modules/store-users.md), whoever they are and whatever
	 * signin.factory-passwords says.
	 */
	public boolean mustChange(UserAccount user, String typed) {
		if (Boolean.TRUE.equals(user.getPasswordToChoose())) {
			return true;
		}
		String login = login(user.getUsername());
		return !kept && !CASHIER.equals(login) && given(login).contains(typed);
	}

	/** For the Users page: the password given at the installation was never changed. */
	public boolean stillHas(UserAccount user) {
		String hash = user.getPassword();
		List<String> given = given(login(user.getUsername()));
		return !kept && hash != null && !given.isEmpty()
				&& known.computeIfAbsent(hash, one -> given.stream().anyMatch(password -> encoder.matches(password, one)));
	}

	/** One of the passwords given at the installations, whoever takes it. */
	public boolean isOne(String password) {
		return !kept && GIVEN.values().stream().anyMatch(given -> given.contains(password));
	}

	/** Why this user may not choose {@code password}; null: they may. */
	public Refusal refusalOf(String username, String password) {
		if (isOne(password)) {
			return Refusal.PASSWORD_FACTORY;
		}
		if (password == null || password.trim().length() < SHORTEST) {
			return Refusal.PASSWORD_SHORT;
		}
		return login(password).equals(login(username)) ? Refusal.PASSWORD_IS_LOGIN : null;
	}

	private static List<String> given(String login) {
		return GIVEN.getOrDefault(login, Arrays.asList());
	}

	/** As the database compares two logins. */
	private static String login(String username) {
		return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
	}
}
