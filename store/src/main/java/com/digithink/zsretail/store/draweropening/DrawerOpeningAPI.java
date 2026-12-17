package com.digithink.zsretail.store.draweropening;

import java.util.Collections;
import java.util.Map;

import javax.servlet.http.HttpServletRequest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.store.controller.CashierSessionAPI;
import com.digithink.zsretail.store.posmachine.DrawerRuleException;

import lombok.extern.log4j.Log4j2;

/**
 * 3.9.0, the button "Ouvrir le tiroir": POST /cashier-session/{id}/drawer-opening {from: CLOSING | FINAL_CLOSING |
 * CASHIER_CHANGE} (docs/modules/drawer-opening.md). 200 the slip to print, its event written; 409 {error, code, params} refused; 404 no such
 * session; 400 another place. No right of its own: CLOSING and CASHIER_CHANGE for who holds the open session, FINAL_CLOSING for who may open
 * the session details (the popup's right, read:admin-sessions-history; 403).
 */
@RestController
@RequestMapping("cashier-session")
@Log4j2
public class DrawerOpeningAPI {

	private final DrawerOpening opening;
	private final CurrentUserProvider currentUser;

	public DrawerOpeningAPI(DrawerOpening opening, CurrentUserProvider currentUser) {
		this.opening = opening;
		this.currentUser = currentUser;
	}

	@PostMapping("/{id}/drawer-opening")
	public ResponseEntity<?> open(@PathVariable Long id, @RequestBody Map<String, Object> body, HttpServletRequest request) {
		DrawerOpening.From from;
		try {
			from = DrawerOpening.From.valueOf(String.valueOf(body.get("from")));
		} catch (IllegalArgumentException e) {
			return error(400, "from is CLOSING, FINAL_CLOSING or CASHIER_CHANGE");
		}
		if (from == DrawerOpening.From.FINAL_CLOSING
				&& !currentUser.currentUserHasPermission(CashierSessionAPI.SESSIONS_PERMISSION)) {
			return error(403, "The final closing needs the right " + CashierSessionAPI.SESSIONS_PERMISSION);
		}
		try {
			return opening.open(id, from, currentUser.getCurrentUser(), request.getRemoteAddr())
					.<ResponseEntity<?>>map(ResponseEntity::ok).orElseGet(() -> error(404, "Session not found: " + id));
		} catch (DrawerRuleException e) {
			log.info("DrawerOpeningAPI::open refused: {}", e.getMessage());
			return ResponseEntity.status(409).body(e.body());
		}
	}

	private static ResponseEntity<?> error(int status, String message) {
		return ResponseEntity.status(status).body(Collections.singletonMap("error", message));
	}
}
