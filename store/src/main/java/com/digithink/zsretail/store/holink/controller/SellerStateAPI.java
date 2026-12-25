package com.digithink.zsretail.store.holink.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.seller.SellerRefusal;
import com.digithink.zsretail.core.seller.SellerSettings;
import com.digithink.zsretail.store.holink.service.SellersDownHandler;

/**
 * 3.12.0 (ZEN): GET /sellers/head-office-state (read:admin-sellers), on a store whose sellers are the head office's only: whether it
 * has the head office's list ({@link SellersDownHandler#state}).
 */
@RestController
@RequestMapping("sellers")
@ConditionalOnInstallation(Installation.SELLERS_FROM_HEAD_OFFICE)
public class SellerStateAPI {

	private final SellersDownHandler handler;
	private final CurrentUserProvider users;

	public SellerStateAPI(SellersDownHandler handler, CurrentUserProvider users) {
		this.handler = handler;
		this.users = users;
	}

	@GetMapping("/head-office-state")
	public ResponseEntity<?> state() {
		return users.currentUserHasPermission(SellerSettings.READ) ? ResponseEntity.ok(handler.state())
				: ResponseEntity.status(HttpStatus.FORBIDDEN).body(SellerRefusal.forbidden(SellerSettings.READ).body());
	}
}
