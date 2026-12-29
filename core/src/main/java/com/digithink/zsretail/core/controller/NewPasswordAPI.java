package com.digithink.zsretail.core.controller;

import java.util.HashMap;
import java.util.Map;

import javax.servlet.http.HttpServletRequest;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.eventlog.service.AccessEvents;
import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.repository.UserAccountRepository;
import com.digithink.zsretail.core.security.FactoryPasswords;

import lombok.RequiredArgsConstructor;
import lombok.extern.log4j.Log4j2;

/**
 * 3.12.0 (docs/modules/sign-in.md): POST /login/password {username, password, newPassword}, without a sign-in: the current password
 * is the check. Only for an account that still has the password given at the installation, or (3.13.0) the first one the head office
 * gave them (docs/modules/store-users.md): it gets no sign-in before it (PASSWORD_CHANGE_REQUIRED). 204: the user signs in with the new one, as anybody. The passwords are never logged.
 */
@RestController
@RequiredArgsConstructor
@Log4j2
public class NewPasswordAPI {

	private static final String WRONG = "Identifiant ou mot de passe incorrect. / Incorrect login or password."
			+ " / اسم المستخدم أو كلمة المرور غير صحيحة.";

	private static final String NOT_FACTORY = "Ce compte a déjà son propre mot de passe : connectez-vous. / This account already has its"
			+ " own password: sign in. / لهذا الحساب كلمة مرور خاصة به: سجّل الدخول.";

	private final UserAccountRepository users;
	private final PasswordEncoder encoder;
	private final FactoryPasswords factory;
	private final AccessEvents accessEvents;
	private final AdminEvents adminEvents;

	@PostMapping("/login/password")
	public ResponseEntity<?> change(@RequestBody Map<String, String> body, HttpServletRequest request) {
		String username = body.get("username"), password = body.get("password"), chosen = body.get("newPassword");
		UserAccount user = username == null ? null : users.findByUsername(username.trim()).orElse(null);
		boolean right = false;
		if (user == null) {
			// takes as long as a check: the answer does not say which logins exist
			encoder.encode("nobody");
		} else {
			right = password != null && encoder.matches(password, user.getPassword());
		}
		if (!right || !Boolean.TRUE.equals(user.getActive())) {
			log.warn("New password refused from {}: wrong login or password", request.getRemoteAddr());
			accessEvents.loginRefused(username, new BadCredentialsException("wrong"), request.getRemoteAddr());
			return refused(HttpStatus.FORBIDDEN, null, WRONG);
		}
		if (!factory.mustChange(user, password)) {
			return refused(HttpStatus.CONFLICT, "PASSWORD_NOT_FACTORY", NOT_FACTORY);
		}
		FactoryPasswords.Refusal refusal = factory.refusalOf(user.getUsername(), chosen);
		if (refusal != null) {
			return refused(HttpStatus.BAD_REQUEST, refusal.name(), refusal.getText());
		}
		if (chosen.equals(password)) {
			return refused(HttpStatus.BAD_REQUEST, FactoryPasswords.Refusal.PASSWORD_SAME.name(),
					FactoryPasswords.Refusal.PASSWORD_SAME.getText());
		}
		boolean given = Boolean.TRUE.equals(user.getPasswordToChoose());
		user.setPassword(encoder.encode(chosen));
		user.setPasswordToChoose(null);
		user.setUpdatedBy(user.getUsername());
		users.save(user);
		log.info("The user '{}' has their own password now (it was the one {})", user.getUsername(),
				given ? "the head office gave them" : "given at the installation");
		adminEvents.ownPasswordChosen(user, given, request.getRemoteAddr());
		return ResponseEntity.noContent().build();
	}

	private static ResponseEntity<?> refused(HttpStatus status, String code, String text) {
		Map<String, String> answer = new HashMap<>();
		answer.put("error", text);
		if (code != null) {
			answer.put("code", code);
		}
		return ResponseEntity.status(status).body(answer);
	}
}
