package com.digithink.zsretail.store.cashierchange.controller;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.ZZDataInitializer;
import com.digithink.zsretail.store.posmachine.DrawerRuleException;
import com.digithink.zsretail.store.service.CashierSessionService;

import lombok.extern.log4j.Log4j2;

/**
 * 3.9.0, "passation de caisse" step 3 (docs/modules/cashier-change.md): a responsible opens the session of a POS machine
 * chosen from a list ("Caisse en direct"), its drawer held by nobody. The right write:open-machine-session on both calls,
 * else 403; the rules of the opening answer 409 with their code (DrawerRuleException). A store only.
 * <ul>
 * <li>GET /cashier-session/open-machine/proposal?posMachineId=: the amount proposed and where it comes from
 * (OpeningFloatDTO), {} when none;</li>
 * <li>POST /cashier-session/open-machine {posMachineId, openingCash}: {sessionId, sessionNumber, openingCash}.</li>
 * </ul>
 */
@RestController
@RequestMapping("cashier-session/open-machine")
@Log4j2
public class MachineSessionAPI {

	private final CashierSessionService sessions;
	private final CurrentUserProvider currentUser;

	public MachineSessionAPI(CashierSessionService sessions, CurrentUserProvider currentUser) {
		this.sessions = sessions;
		this.currentUser = currentUser;
	}

	@GetMapping("/proposal")
	public ResponseEntity<?> proposal(@RequestParam Long posMachineId) {
		if (!allowed()) {
			return forbidden();
		}
		try {
			return ResponseEntity.ok(sessions.machineOpeningProposal(posMachineId).<Object>map(p -> p)
					.orElse(Collections.emptyMap()));
		} catch (DrawerRuleException e) {
			return ResponseEntity.status(409).body(e.body());
		} catch (Exception e) {
			log.error("MachineSessionAPI::proposal:error: " + e.getMessage(), e);
			return ResponseEntity.status(500).body(error(e.getMessage()));
		}
	}

	@PostMapping
	public ResponseEntity<?> open(@RequestBody Map<String, Object> request) {
		if (!allowed()) {
			return forbidden();
		}
		Object machine = request.get("posMachineId");
		Object amount = request.get("openingCash");
		if (!(machine instanceof Number)) {
			return ResponseEntity.badRequest().body(error("The POS machine is required"));
		}
		if (!(amount instanceof Number) || !(((Number) amount).doubleValue() >= 0)) {
			return ResponseEntity.badRequest().body(error("Opening cash must be a positive number"));
		}
		try {
			CashierSession opened = sessions.openMachineSession(currentUser.getCurrentUser(),
					((Number) machine).longValue(), ((Number) amount).doubleValue());
			Map<String, Object> answer = new LinkedHashMap<>();
			answer.put("sessionId", opened.getId());
			answer.put("sessionNumber", opened.getSessionNumber());
			answer.put("openingCash", opened.getOpeningCash());
			return ResponseEntity.ok(answer);
		} catch (DrawerRuleException e) {
			log.info("MachineSessionAPI::open refused: {}", e.getMessage());
			return ResponseEntity.status(409).body(e.body());
		} catch (IllegalStateException e) {
			return ResponseEntity.badRequest().body(error(e.getMessage()));
		} catch (Exception e) {
			log.error("MachineSessionAPI::open:error: " + e.getMessage(), e);
			return ResponseEntity.status(500).body(error(e.getMessage()));
		}
	}

	private boolean allowed() {
		return currentUser.currentUserHasPermission(ZZDataInitializer.OPEN_MACHINE_SESSION_PERMISSION);
	}

	private static ResponseEntity<?> forbidden() {
		return ResponseEntity.status(403).body(error("Opening the session of a POS machine needs the right "
				+ ZZDataInitializer.OPEN_MACHINE_SESSION_PERMISSION));
	}

	private static Map<String, Object> error(String message) {
		return Collections.singletonMap("error", message);
	}
}
