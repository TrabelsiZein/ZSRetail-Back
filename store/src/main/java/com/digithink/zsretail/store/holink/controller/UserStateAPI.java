package com.digithink.zsretail.store.holink.controller;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.security.SystemRoles;
import com.digithink.zsretail.core.storeuser.StoreUserRefusal;
import com.digithink.zsretail.store.holink.service.CopiesDownPuller;
import com.digithink.zsretail.store.holink.service.UsersDownHandler;

import lombok.extern.log4j.Log4j2;

/**
 * 3.13.0: GET /user-account/head-office-state (read:admin-users or read:admin-roles), on a store whose users are the head office's
 * only: whether it has the head office's users and roles ({@link UsersDownHandler#state}).
 * <p>
 * POST /user-account/head-office-state/confirm: the store's administrator (the role ADMIN, with write:admin-users) confirms the list
 * held, the one that switches off every user of the head office here; it is then asked again and applied. 409
 * STORE_USER_NOTHING_HELD when no list is held. Answers the state.
 */
@Log4j2
@RestController
@RequestMapping("user-account")
@ConditionalOnInstallation(Installation.USERS_FROM_HEAD_OFFICE)
public class UserStateAPI {

	private static final String USERS = "read:admin-users";
	private static final String ROLES = "read:admin-roles";

	private static final String WRITE = "write:admin-users";

	private final UsersDownHandler handler;
	private final CurrentUserProvider users;
	private final ObjectProvider<CopiesDownPuller> puller;

	public UserStateAPI(UsersDownHandler handler, CurrentUserProvider users, ObjectProvider<CopiesDownPuller> puller) {
		this.handler = handler;
		this.users = users;
		this.puller = puller;
	}

	@GetMapping("/head-office-state")
	public ResponseEntity<?> state() {
		return users.currentUserHasPermission(USERS) || users.currentUserHasPermission(ROLES) ? ResponseEntity.ok(handler.state())
				: ResponseEntity.status(HttpStatus.FORBIDDEN).body(StoreUserRefusal.forbidden(USERS).body());
	}

	@PostMapping("/head-office-state/confirm")
	public ResponseEntity<?> confirm() {
		if (!users.currentUserHasPermission(WRITE) || !SystemRoles.isAdmin(users.getCurrentUser())) {
			Map<String, Object> refused = new LinkedHashMap<>(StoreUserRefusal.forbidden(WRITE).body());
			refused.put("error", "Only the store's administrator confirms a held list of users.");
			return ResponseEntity.status(HttpStatus.FORBIDDEN).body(refused);
		}
		if (!handler.confirmHeld(users.getCurrentUserName())) {
			StoreUserRefusal nothing = StoreUserRefusal.conflict(StoreUserRefusal.NOTHING_HELD, "No list of the head office is held.");
			return ResponseEntity.status(nothing.getStatus()).body(nothing.body());
		}
		try { // now when the head office answers; else at the next heartbeat
			CopiesDownPuller pull = puller.getIfAvailable();
			if (pull != null) {
				pull.runDomain(DataDomain.USERS);
			}
		} catch (RuntimeException e) {
			log.warn("Head office link: the confirmed list of users not pulled at once ({}), it is at the next heartbeat",
					e.getClass().getSimpleName());
		}
		return ResponseEntity.ok(handler.state());
	}
}
