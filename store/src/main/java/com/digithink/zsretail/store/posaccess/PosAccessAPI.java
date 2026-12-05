package com.digithink.zsretail.store.posaccess;

import java.util.LinkedHashMap;
import java.util.Map;

import javax.servlet.http.HttpServletRequest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.security.SecurityParams;

/**
 * 3.6.0, "Gestion" from a POS machine (docs/modules/pos-management-access.md). A store only (a head office has no
 * till). Not public: without a token Spring Security answers 403. Refused: {error, code, params} with 400, 403 or 429,
 * never 401 ({@link PosAccessRefusal}). The bodies are never logged.
 * <ul>
 * <li>POST /pos-access: the one way from a POS machine to the admin pages. Called with the token of the POS machine's
 * user, body {mode: "PASSWORD", username (optional: absent, the POS machine's own user), password} or {mode: "BADGE",
 * badgeCode}. 200: {@link PosAccessAnswer} (sameUser true: the "Retour à l'administration" of before; false: a visit
 * and its token).</li>
 * <li>POST /pos-access/end (step B4): the visit is over. Called with the visit's token, body {reason: MANUAL, IDLE,
 * EXPIRED or REOPENED}. 204; it writes the event of the visit's end, nothing else.</li>
 * <li>GET /pos-access/block (3.6.0 test round): whether the POS machine calling is blocked now, {blocked, seconds,
 * minutes} (seconds and minutes left, rounded up; 0 when not blocked). Read only: nothing counted, no event.</li>
 * </ul>
 */
@RestController
@RequestMapping("pos-access")
public class PosAccessAPI {

	private final PosAccessService service;

	public PosAccessAPI(PosAccessService service) {
		this.service = service;
	}

	@PostMapping
	public ResponseEntity<?> open(@RequestBody(required = false) PosAccessRequest body, HttpServletRequest request) {
		try {
			return ResponseEntity.ok(service.open(body, request.getRequestURI(), request.getRemoteAddr()));
		} catch (PosAccessRefusal e) {
			return ResponseEntity.status(e.getStatus()).body(e.body());
		}
	}

	@GetMapping("block")
	public Map<String, Object> block(HttpServletRequest request) {
		long seconds = service.blockedSeconds(request.getRemoteAddr());
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("blocked", seconds > 0);
		body.put("seconds", seconds);
		body.put("minutes", (seconds + 59) / 60);
		return body;
	}

	@PostMapping("end")
	public ResponseEntity<?> end(@RequestBody(required = false) PosAccessEndRequest body, HttpServletRequest request) {
		try {
			service.end(request.getHeader(SecurityParams.JWT_HEADER_NAME), body == null ? null : body.getReason(),
					request.getRemoteAddr());
			return ResponseEntity.noContent().build();
		} catch (PosAccessRefusal e) {
			return ResponseEntity.status(e.getStatus()).body(e.body());
		}
	}
}
