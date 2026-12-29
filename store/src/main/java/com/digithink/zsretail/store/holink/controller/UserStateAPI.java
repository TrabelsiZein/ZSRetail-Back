package com.digithink.zsretail.store.holink.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.storeuser.StoreUserRefusal;
import com.digithink.zsretail.store.holink.service.UsersDownHandler;

/**
 * 3.13.0: GET /user-account/head-office-state (read:admin-users or read:admin-roles), on a store whose users are the head office's
 * only: whether it has the head office's users and roles ({@link UsersDownHandler#state}).
 */
@RestController
@RequestMapping("user-account")
@ConditionalOnInstallation(Installation.USERS_FROM_HEAD_OFFICE)
public class UserStateAPI {

	private static final String USERS = "read:admin-users";
	private static final String ROLES = "read:admin-roles";

	private final UsersDownHandler handler;
	private final CurrentUserProvider users;

	public UserStateAPI(UsersDownHandler handler, CurrentUserProvider users) {
		this.handler = handler;
		this.users = users;
	}

	@GetMapping("/head-office-state")
	public ResponseEntity<?> state() {
		return users.currentUserHasPermission(USERS) || users.currentUserHasPermission(ROLES) ? ResponseEntity.ok(handler.state())
				: ResponseEntity.status(HttpStatus.FORBIDDEN).body(StoreUserRefusal.forbidden(USERS).body());
	}
}
