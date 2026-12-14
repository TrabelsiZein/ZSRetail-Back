package com.digithink.zsretail.core.controller;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.repository.LoyaltyProgramRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.LoyaltyLevels;
import com.digithink.zsretail.core.service.LoyaltyLevelsRun;
import com.digithink.zsretail.core.service.ZZDataInitializer;

/**
 * 3.8.0, loyalty levels B5: "run now" of the levels (LoyaltyLevelsRun), for the programme page (F1).
 * <ul>
 * <li>{@code GET /loyalty/levels/run}: the state (any logged user): a run going on, the last result (members checked,
 * changed, a reclassification or not, completed, why skipped, the error), whether a reclassification waits, the hour of
 * the night run, whether the levels are held by the head office (a store whose loyalty it owns).</li>
 * <li>{@code POST /loyalty/levels/run}: the same run as the night's, started at once in its own thread: 202 and the
 * state (running). Needs {@value ZZDataInitializer#LOYALTY_LEVELS_RUN_PERMISSION} (403
 * {@code LOYALTY_LEVELS_RUN_FORBIDDEN}); 409 {@code LOYALTY_LEVELS_HELD_BY_HEAD_OFFICE} at a store whose loyalty the
 * head office holds, {@code LOYALTY_LEVELS_OFF} with the levels off or no active programme,
 * {@code LOYALTY_LEVELS_RUN_BUSY} while a run (night or button) is going on. A refusal: {@code {error, code, params}}
 * (the front translates {@code serverErrors.<code>}).</li>
 * </ul>
 */
@RestController
@RequestMapping("loyalty/levels")
public class LoyaltyLevelsAPI {

	public static final String FORBIDDEN = "LOYALTY_LEVELS_RUN_FORBIDDEN";
	public static final String HELD = "LOYALTY_LEVELS_HELD_BY_HEAD_OFFICE";
	public static final String OFF = "LOYALTY_LEVELS_OFF";
	public static final String BUSY = "LOYALTY_LEVELS_RUN_BUSY";

	private final LoyaltyLevelsRun runs;
	private final LoyaltyProgramRepository programs;
	private final CurrentUserProvider users;

	public LoyaltyLevelsAPI(LoyaltyLevelsRun runs, LoyaltyProgramRepository programs, CurrentUserProvider users) {
		this.runs = runs;
		this.programs = programs;
		this.users = users;
	}

	@GetMapping("/run")
	public ResponseEntity<Object> status() {
		return ResponseEntity.ok(runs.status());
	}

	@PostMapping("/run")
	public ResponseEntity<Object> runNow() {
		if (!users.currentUserHasPermission(ZZDataInitializer.LOYALTY_LEVELS_RUN_PERMISSION)) {
			return refusal(403, FORBIDDEN, "You may not run the loyalty levels (right "
					+ ZZDataInitializer.LOYALTY_LEVELS_RUN_PERMISSION + ")", "permission",
					ZZDataInitializer.LOYALTY_LEVELS_RUN_PERMISSION);
		}
		if (runs.heldByHeadOffice()) {
			return refusal(409, HELD, "The loyalty levels are kept by the head office: they run there");
		}
		LoyaltyProgram program = programs.findCurrentActivePrograms(java.time.LocalDate.now()).stream().findFirst()
				.orElse(null);
		if (!LoyaltyLevels.enabled(program)) {
			return refusal(409, OFF, "The loyalty levels are off, or no loyalty programme is active: nothing to run");
		}
		if (!runs.start(users.getCurrentUser())) {
			return refusal(409, BUSY, "A run of the loyalty levels is already going on: wait for its end");
		}
		return ResponseEntity.status(202).body(runs.status());
	}

	private static ResponseEntity<Object> refusal(int status, String code, String error, Object... keyValues) {
		Map<String, Object> params = new LinkedHashMap<>();
		for (int i = 0; i + 1 < keyValues.length; i += 2) {
			params.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
		}
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("error", error);
		body.put("code", code);
		body.put("params", params);
		return ResponseEntity.status(status).body(body);
	}
}
