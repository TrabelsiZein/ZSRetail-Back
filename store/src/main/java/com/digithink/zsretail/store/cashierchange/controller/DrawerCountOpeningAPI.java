package com.digithink.zsretail.store.cashierchange.controller;

import javax.servlet.http.HttpServletRequest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.store.cashierchange.dto.DrawerTakeRequest;
import com.digithink.zsretail.store.cashierchange.service.DrawerCountOpening;
import com.digithink.zsretail.store.posaccess.PosAccessRefusal;
import com.digithink.zsretail.store.posmachine.DrawerRuleException;

import lombok.extern.log4j.Log4j2;

/**
 * 3.9.0, "passation de caisse" step 6: POST /cashier-session/drawer/opening, the body of the take without a count
 * ({@link DrawerCountOpening}). 200: the slip to print, its event written; refused as the take (409, 400, 403 or 429, never
 * 401). The body is never logged.
 */
@RestController
@RequestMapping("cashier-session/drawer")
@Log4j2
public class DrawerCountOpeningAPI {

	private final DrawerCountOpening opening;
	private final CurrentUserProvider currentUser;

	public DrawerCountOpeningAPI(DrawerCountOpening opening, CurrentUserProvider currentUser) {
		this.opening = opening;
		this.currentUser = currentUser;
	}

	@PostMapping("opening")
	public ResponseEntity<?> open(@RequestBody DrawerTakeRequest body, HttpServletRequest request) {
		try {
			return ResponseEntity.ok(opening.open(body, currentUser.getCurrentUser(), request.getRemoteAddr()));
		} catch (PosAccessRefusal e) {
			return ResponseEntity.status(e.getStatus()).body(e.body());
		} catch (DrawerRuleException e) {
			log.info("DrawerCountOpeningAPI::open refused: {}", e.getMessage());
			return ResponseEntity.status(409).body(e.body());
		}
	}
}
