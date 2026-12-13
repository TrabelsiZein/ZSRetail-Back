package com.digithink.zsretail.headoffice.controller;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.ZZDataInitializer;
import com.digithink.zsretail.headoffice.service.ForeignReturnRefusal;
import com.digithink.zsretail.headoffice.service.HoVoucherHolds;

/**
 * 3.7.0, exchange step 3, part 3f (docs/roadmap/exchange.md "Part 3f"): the voucher holds never confirmed, for the head
 * office's users, on the "Bons du réseau" page (part 3g).
 * <ul>
 * <li>GET /admin/headoffice/voucher-holds/unconfirmed: the holds still HOLD after
 * headoffice.voucher-hold-unconfirmed-after-hours, oldest first ({@code {afterHours, holds}}); the page's right
 * {@value #READ}.</li>
 * <li>POST /admin/headoffice/voucher-holds/{id}/release: one released by hand; its own right
 * {@value ZZDataInitializer#VOUCHER_HOLDS_RELEASE_PERMISSION}.</li>
 * </ul>
 * Refusals {@code {error, code, params}}: 403 {@value #FORBIDDEN} (params.permission), 404 VOUCHER_HOLD_UNKNOWN, 409
 * FOREIGN_VOUCHER_USE_CONFIRMED.
 */
@RestController
@RequestMapping("admin/headoffice/voucher-holds")
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
public class HoVoucherHoldsAPI {

	/** 3.7.0, part 3g: the right of the "Bons du réseau" page (before 3g: the Stores page's). */
	public static final String READ = "read:admin-headoffice-vouchers";
	static final String FORBIDDEN = "VOUCHER_HOLDS_FORBIDDEN";

	private final HoVoucherHolds holds;
	private final CurrentUserProvider users;

	public HoVoucherHoldsAPI(HoVoucherHolds holds, CurrentUserProvider users) {
		this.holds = holds;
		this.users = users;
	}

	@GetMapping("/unconfirmed")
	public ResponseEntity<?> unconfirmed() {
		if (!users.currentUserHasPermission(READ)) {
			return forbidden(READ);
		}
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("afterHours", holds.getUnconfirmedAfterHours());
		body.put("holds", holds.unconfirmed());
		return ResponseEntity.ok(body);
	}

	@PostMapping("/{id}/release")
	public ResponseEntity<?> release(@PathVariable Long id) {
		if (!users.currentUserHasPermission(ZZDataInitializer.VOUCHER_HOLDS_RELEASE_PERMISSION)) {
			return forbidden(ZZDataInitializer.VOUCHER_HOLDS_RELEASE_PERMISSION);
		}
		try {
			return ResponseEntity.ok(holds.release(id, users.getCurrentUser()));
		} catch (ForeignReturnRefusal refusal) {
			return ResponseEntity.status(refusal.getStatus()).body(refusal.body());
		}
	}

	private static ResponseEntity<?> forbidden(String permission) {
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("permission", permission);
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("error", "Missing right " + permission);
		body.put("code", FORBIDDEN);
		body.put("params", params);
		return ResponseEntity.status(403).body(body);
	}
}
