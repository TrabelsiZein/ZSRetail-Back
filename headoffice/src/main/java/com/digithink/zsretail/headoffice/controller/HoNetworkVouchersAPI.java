package com.digithink.zsretail.headoffice.controller;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.headoffice.service.HoNetworkVouchers;

/**
 * 3.7.0, exchange step 3, part 3g: GET /admin/headoffice/vouchers, the network's vouchers and their uses for the
 * "Bons du réseau" page (filters storeId, status OPEN / CLOSED, number; page, size). Right
 * {@value HoVoucherHoldsAPI#READ}; without it 403 {@code {error, code: VOUCHER_HOLDS_FORBIDDEN, params: {permission}}}.
 */
@RestController
@RequestMapping("admin/headoffice/vouchers")
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
public class HoNetworkVouchersAPI {

	private final HoNetworkVouchers vouchers;
	private final CurrentUserProvider users;

	public HoNetworkVouchersAPI(HoNetworkVouchers vouchers, CurrentUserProvider users) {
		this.vouchers = vouchers;
		this.users = users;
	}

	@GetMapping
	public ResponseEntity<?> list(@RequestParam(required = false) Long storeId,
			@RequestParam(required = false) String status, @RequestParam(required = false) String number,
			@RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
		if (!users.currentUserHasPermission(HoVoucherHoldsAPI.READ)) {
			Map<String, Object> params = new LinkedHashMap<>();
			params.put("permission", HoVoucherHoldsAPI.READ);
			Map<String, Object> body = new LinkedHashMap<>();
			body.put("error", "Missing right " + HoVoucherHoldsAPI.READ);
			body.put("code", HoVoucherHoldsAPI.FORBIDDEN);
			body.put("params", params);
			return ResponseEntity.status(403).body(body);
		}
		return ResponseEntity.ok(vouchers.page(storeId, status, number, page, size));
	}
}
