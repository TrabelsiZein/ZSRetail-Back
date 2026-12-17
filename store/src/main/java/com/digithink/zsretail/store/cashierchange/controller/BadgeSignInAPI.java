package com.digithink.zsretail.store.cashierchange.controller;

import java.util.LinkedHashMap;
import java.util.Map;

import javax.servlet.http.HttpServletRequest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.store.cashierchange.service.BadgeSignIn;
import com.digithink.zsretail.store.posaccess.PosAccessRefusal;
import com.digithink.zsretail.store.posmachine.DrawerRuleException;

/**
 * 3.9.0, "passation de caisse" step 4b (docs/modules/cashier-change.md): the badge at the login page. Public, under
 * /login/** (SecurityConfig; the login by password, POST /login, is the filter's and does not change). A store only.
 * Refused: {error, code, params}, 409 for the setting or the PC, 400, 403 or 429 for the badge, never 401. The body is
 * never logged.
 * <ul>
 * <li>POST /login/badge {badgeCode}: BadgeSignedIn, the fields of a login, its login name, and the drawer taken with it;</li>
 * <li>GET /login/badge: {offered, blocked, seconds, minutes}, whether this PC takes a badge, and is blocked now.</li>
 * </ul>
 */
@RestController
@RequestMapping("login/badge")
public class BadgeSignInAPI {

	private final BadgeSignIn badgeSignIn;

	public BadgeSignInAPI(BadgeSignIn badgeSignIn) {
		this.badgeSignIn = badgeSignIn;
	}

	@PostMapping
	public ResponseEntity<?> signIn(@RequestBody Map<String, Object> body, HttpServletRequest request) {
		Object badge = body.get("badgeCode");
		try {
			return ResponseEntity.ok(badgeSignIn.signIn(badge == null ? null : badge.toString(), request.getRequestURI(),
					request.getRemoteAddr()));
		} catch (PosAccessRefusal e) {
			return ResponseEntity.status(e.getStatus()).body(e.body());
		} catch (DrawerRuleException e) {
			return ResponseEntity.status(409).body(e.body());
		}
	}

	@GetMapping
	public Map<String, Object> offered(HttpServletRequest request) {
		boolean offered = badgeSignIn.offeredAt(request.getRemoteAddr());
		long seconds = offered ? badgeSignIn.blockedSeconds(request.getRemoteAddr()) : 0;
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("offered", offered);
		body.put("blocked", seconds > 0);
		body.put("seconds", seconds);
		body.put("minutes", (seconds + 59) / 60);
		return body;
	}
}
