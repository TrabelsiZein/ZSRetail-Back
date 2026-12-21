package com.digithink.zsretail.store.cashierchange.controller;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.servlet.http.HttpServletRequest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.store.cashcount.CashCountRefusal;
import com.digithink.zsretail.store.cashierchange.dto.DrawerTakeRequest;
import com.digithink.zsretail.store.cashierchange.service.DrawerHolders;
import com.digithink.zsretail.store.cashierchange.service.DrawerTaking;
import com.digithink.zsretail.store.posaccess.PosAccessRefusal;
import com.digithink.zsretail.store.posmachine.DrawerRuleException;

import lombok.extern.log4j.Log4j2;

/**
 * 3.9.0, "passation de caisse" step 4a (docs/modules/cashier-change.md): the drawer of the POS machine that calls. A store
 * only. Refused: {error, code, params}, 409 for a rule of the drawer, 400, 403 or 429 for the identification, never 401
 * (the front reads it as "the login is over"). The bodies are never logged.
 * <ul>
 * <li>POST /cashier-session/drawer/take (DrawerTakeRequest): DrawerTaken, with the token of who took it;</li>
 * <li>POST /cashier-session/drawer/leave {sessionId, cartLines, countedCash, cashCountDetail}: "Quitter la caisse", by its
 * holder (the token): 204;</li>
 * <li>POST /cashier-session/drawer/opening: the button "Ouvrir le tiroir" of a count due (DrawerCountOpeningAPI);</li>
 * <li>GET /cashier-session/drawer/block: {blocked, seconds, minutes}, whether this POS machine is blocked now.</li>
 * </ul>
 * countedCash (step 6, here and in DrawerTakeRequest): the cash counted by who holds the drawer, or by who takes it in
 * their place: asked once they are identified (409 DRAWER_COUNT_DUE), the take then sent again with the count, countSkipped or
 * holderAbsent. No answer, no refusal says what was expected nor a difference: the count is blind. cashCountDetail (3.11.0,
 * optional, beside it in both): its notes and coins; refused 400 CASH_COUNT_DETAIL_* (CashCountDetails).
 */
@RestController
@RequestMapping("cashier-session/drawer")
@Log4j2
public class DrawerAPI {

	private final DrawerTaking taking;
	private final DrawerHolders holders;
	private final CurrentUserProvider currentUser;

	public DrawerAPI(DrawerTaking taking, DrawerHolders holders, CurrentUserProvider currentUser) {
		this.taking = taking;
		this.holders = holders;
		this.currentUser = currentUser;
	}

	@PostMapping("take")
	public ResponseEntity<?> take(@RequestBody DrawerTakeRequest body, HttpServletRequest request) {
		try {
			return ResponseEntity.ok(taking.take(body, currentUser.getCurrentUser(), request.getRequestURI(), request.getRemoteAddr()));
		} catch (PosAccessRefusal e) {
			return ResponseEntity.status(e.getStatus()).body(e.body());
		} catch (DrawerRuleException e) {
			return ResponseEntity.status(409).body(e.body());
		} catch (CashCountRefusal e) {
			log.info("DrawerAPI::take refused: {}", e.getMessage());
			return ResponseEntity.badRequest().body(e.body());
		}
	}

	@PostMapping("leave")
	public ResponseEntity<?> leave(@RequestBody Map<String, Object> body) {
		Object session = body.get("sessionId");
		Object lines = body.get("cartLines");
		if (!(session instanceof Number)) {
			return ResponseEntity.badRequest().body(Collections.singletonMap("error", "The session is required"));
		}
		try {
			holders.leave(currentUser.getCurrentUser(), ((Number) session).longValue(),
					lines instanceof Number ? ((Number) lines).intValue() : 0, counted(body.get("countedCash")),
					body.get("cashCountDetail"));
			return ResponseEntity.noContent().build();
		} catch (DrawerRuleException e) {
			log.info("DrawerAPI::leave refused: {}", e.getMessage());
			return ResponseEntity.status(409).body(e.body());
		} catch (CashCountRefusal e) {
			log.info("DrawerAPI::leave refused: {}", e.getMessage());
			return ResponseEntity.badRequest().body(e.body());
		}
	}

	/** The count of the body; null: none. Not a number: NaN, refused where a count is asked (DRAWER_COUNT_INVALID). */
	private static Double counted(Object value) {
		return value == null ? null : value instanceof Number ? ((Number) value).doubleValue() : (Double) Double.NaN;
	}

	@GetMapping("block")
	public Map<String, Object> block(HttpServletRequest request) {
		long seconds = taking.blockedSeconds(request.getRemoteAddr());
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("blocked", seconds > 0);
		body.put("seconds", seconds);
		body.put("minutes", (seconds + 59) / 60);
		return body;
	}
}
