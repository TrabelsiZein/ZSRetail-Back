package com.digithink.zsretail.store.posaccess;

import javax.servlet.http.HttpServletRequest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 3.6.0, "Gestion" from a POS machine (docs/modules/pos-management-access.md): POST /pos-access, the one way from a
 * POS machine to the admin pages. A store only (a head office has no till). Called with the token of the POS
 * machine's user (not public: without a token Spring Security answers 403), body {mode: "PASSWORD", username
 * (optional: absent, the POS machine's own user), password}. 200: {@link PosAccessAnswer} (sameUser true: the "Retour à
 * l'administration" of before; false: a visit and its token). Refused: {error, code, params} with 400 or 403, never
 * 401 ({@link PosAccessRefusal}). The body is never logged.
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
}
