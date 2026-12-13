package com.digithink.zsretail.headoffice.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.VoucherSnapshotDTO;
import com.digithink.zsretail.core.link.dto.VoucherUseRequestDTO;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.service.ForeignReturnRefusal;
import com.digithink.zsretail.headoffice.service.HoForeignVouchersService;
import com.digithink.zsretail.headoffice.service.HoVoucherRegistry;

/**
 * 3.7.0, exchange step 3, part 3c (docs/roadmap/exchange.md "Part 3c"): the vouchers between stores. Under /ho/**, as
 * the other live calls: the store's key authenticates it (the asking store is the principal, never a parameter).
 * <ul>
 * <li>GET /ho/vouchers/{number}: 200 ForeignVoucherDTO; 403, 404, 409 {error, code, params}.</li>
 * <li>POST /ho/vouchers/{number}/hold {salesNumber, amount}: 200 ForeignVoucherDTO with the use; 400, 403, 404, 409.</li>
 * <li>POST /ho/vouchers/{number}/release {salesNumber}: 200 ForeignVoucherDTO (useStatus RELEASED, or NONE); 400, 409.</li>
 * <li>POST /ho/vouchers/snapshot (VoucherSnapshotDTO): 200 {received, closed}; 400 {error}.</li>
 * </ul>
 * The codes: HoForeignVouchersService. No store calls the first three before part 3d.
 */
@RestController
@RequestMapping("ho/vouchers")
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
public class HeadOfficeForeignVouchersAPI {

	private final HoForeignVouchersService service;
	private final HoVoucherRegistry registry;

	public HeadOfficeForeignVouchersAPI(HoForeignVouchersService service, HoVoucherRegistry registry) {
		this.service = service;
		this.registry = registry;
	}

	/** A number may hold a dot (a store code typed with one): the whole path segment is the number. */
	@GetMapping("/{number:.+}")
	public ResponseEntity<?> voucher(@AuthenticationPrincipal Store store, @PathVariable String number) {
		try {
			return ResponseEntity.ok(service.voucher(store, number));
		} catch (ForeignReturnRefusal refusal) {
			return ResponseEntity.status(refusal.getStatus()).body(refusal.body());
		}
	}

	@PostMapping("/{number}/hold")
	public ResponseEntity<?> hold(@AuthenticationPrincipal Store store, @PathVariable String number,
			@RequestBody(required = false) VoucherUseRequestDTO request) {
		try {
			return ResponseEntity.ok(service.hold(store, number, request));
		} catch (ForeignReturnRefusal refusal) {
			return ResponseEntity.status(refusal.getStatus()).body(refusal.body());
		}
	}

	@PostMapping("/{number}/release")
	public ResponseEntity<?> release(@AuthenticationPrincipal Store store, @PathVariable String number,
			@RequestBody(required = false) VoucherUseRequestDTO request) {
		try {
			return ResponseEntity.ok(service.release(store, number, request));
		} catch (ForeignReturnRefusal refusal) {
			return ResponseEntity.status(refusal.getStatus()).body(refusal.body());
		}
	}

	@PostMapping("/snapshot")
	public ResponseEntity<?> snapshot(@AuthenticationPrincipal Store store,
			@RequestBody(required = false) VoucherSnapshotDTO snapshot) {
		try {
			return ResponseEntity.ok(registry.fromSnapshot(store, snapshot));
		} catch (IllegalArgumentException invalid) {
			return ResponseEntity.badRequest().body(java.util.Collections.singletonMap("error", invalid.getMessage()));
		}
	}
}
