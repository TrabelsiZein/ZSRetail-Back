package com.digithink.zsretail.core.controller;

import java.util.HashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.dto.CreateUserRequestDTO;
import com.digithink.zsretail.core.dto.UserAccountDTO;
import com.digithink.zsretail.core.exception.RoleChangeRefusedException;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.security.FactoryPasswords;
import com.digithink.zsretail.core.security.SystemRoles;
import com.digithink.zsretail.core.service.BadgeService;
import com.digithink.zsretail.core.service.OpenSessionOfUser;
import com.digithink.zsretail.core.service.UserAccountService;
import com.digithink.zsretail.core.storeuser.StoreUserRefusal;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.Collectors;

import lombok.extern.log4j.Log4j2;

/**
 * The users, behind the permissions of the Users pages: without them any logged user read every badge code, set any password
 * and generated any badge, the administrator's included. Two calls stay open to any logged user: /cashiers (names, for the
 * history filters) and /current (one's own account).
 */
@RestController
@RequestMapping("user-account")
@Log4j2
public class UserAccountAPI {

	static final String READ_USERS = "read:admin-users";
	static final String WRITE_USERS = "write:admin-users";
	static final String DELETE_USERS = "delete:admin-users";

	/** The head office's Users page has this one key, for reading and for its actions. */
	static final String HEAD_OFFICE_USERS = "read:admin-headoffice-users";

	@Autowired
	private UserAccountService userAccountService;

	@Autowired
	private BadgeService badgeService;

	/** 3.4.0, event log step 9: the administrator's gestures (absent in the hand-built tests: nothing written). */
	@Autowired(required = false)
	private com.digithink.zsretail.core.eventlog.service.AdminEvents adminEvents;

	@Autowired
	private CurrentUserProvider currentUserProvider;

	@Autowired
	private ApplicationModeService applicationModeService;

	@Autowired
	private com.digithink.zsretail.core.repository.UserAccountRepository accountRepository;

	/** 3.12.0: the passwords given at the installation (absent in the hand-built tests: none refused). */
	@Autowired(required = false)
	private FactoryPasswords factoryPasswords;

	/** 3.13.0: the open session of a user, on a store only (absent on a head office and in the hand-built tests: never asked). */
	@Autowired(required = false)
	private OpenSessionOfUser openSessions;

	static final String USER_HAS_OPEN_SESSION = "USER_HAS_OPEN_SESSION";
	/** In the body of the update: the person saw that a session is open and switches the user off all the same. */
	static final String OPEN_SESSION_CONFIRMED = "openSessionConfirmed";

	/** 3.13.0: 409, the session the user holds and what becomes of it: params, the words of the Users page. */
	private static ResponseEntity<?> openSession(UserAccount user, OpenSessionOfUser.Held held) {
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("username", user.getUsername());
		params.put("session", held.getSessionNumber());
		params.put("openedAt", held.getOpenedAt() == null ? null : held.getOpenedAt().truncatedTo(ChronoUnit.SECONDS).toString());
		params.put("posMachine", held.getPosMachine());
		params.put("drawerTakeable", held.isDrawerTakeable());
		params.put("machineHeld", held.isMachineHeld());
		Map<String, Object> answer = new LinkedHashMap<>();
		answer.put("error", "The user '" + user.getUsername() + "' has an open session, " + held.getSessionNumber()
				+ ". To switch them off all the same, send " + OPEN_SESSION_CONFIRMED + ": true.");
		answer.put("code", USER_HAS_OPEN_SESSION);
		answer.put("params", params);
		return ResponseEntity.status(HttpStatus.CONFLICT).body(answer);
	}

	/** The value of "active" sent; null: not sent, or nothing readable (the user stays as they are). */
	private static Boolean activeSent(Map<String, Object> request) {
		Object active = request.get("active");
		return active instanceof Boolean ? (Boolean) active : active instanceof String ? Boolean.valueOf((String) active) : null;
	}

	/** 3.12.0: 400 for a password everybody knows, the one given at an installation; null: another one. */
	private ResponseEntity<?> refusedFactoryPassword(String password) {
		if (factoryPasswords == null || !factoryPasswords.isOne(password)) {
			return null;
		}
		Map<String, String> answer = new HashMap<>(createErrorResponse(
				FactoryPasswords.Refusal.PASSWORD_FACTORY.getText()));
		answer.put("code", FactoryPasswords.Refusal.PASSWORD_FACTORY.name());
		return ResponseEntity.badRequest().body(answer);
	}

	/**
	 * 3.13.0 (docs/modules/store-users.md): 409 at a store whose users are the head office's, for a new user (null) and for one of the
	 * head office's; null: allowed. The administrator and the store's own old users stay the store's to change and to switch off.
	 */
	private ResponseEntity<?> headOfficeDecides(UserAccount user) {
		if (!applicationModeService.isUsersOwnedByHeadOffice() || (user != null && user.getHeadOfficeKey() == null)) {
			return null;
		}
		log.warn("UserAccountAPI: refused, the users of this store are managed at the head office");
		StoreUserRefusal refusal = user == null
				? StoreUserRefusal.conflict(StoreUserRefusal.HEAD_OFFICE_DECIDES, "The users of this store are created at the head office.")
				: StoreUserRefusal.conflict(StoreUserRefusal.HEAD_OFFICE_DECIDES,
						"The user '" + user.getUsername() + "' is changed at the head office.", "username", user.getUsername());
		return ResponseEntity.status(refusal.getStatus()).body(refusal.body());
	}

	static final String ADMIN_ACCOUNT_ADMIN_ONLY = "ADMIN_ACCOUNT_ADMIN_ONLY";

	/**
	 * 3.13.0: 403 for who changes an account with the role ADMIN (its password, role, badge, active, or deletes it) without having
	 * that role: with write:admin-users alone, they could give the administrator another password or badge and sign in as them.
	 * null: allowed.
	 */
	private ResponseEntity<?> adminAccountRefused(UserAccount target) {
		if (!SystemRoles.isAdmin(target) || SystemRoles.isAdmin(currentUserProvider.getCurrentUser())) {
			return null;
		}
		log.warn("UserAccountAPI: refused, the account {} has the role ADMIN and who changes it has not", target.getUsername());
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("username", target.getUsername());
		Map<String, Object> answer = new LinkedHashMap<>();
		answer.put("error", "The account '" + target.getUsername() + "' is an administrator's: only an administrator changes it.");
		answer.put("code", ADMIN_ACCOUNT_ADMIN_ONLY);
		answer.put("params", params);
		return ResponseEntity.status(HttpStatus.FORBIDDEN).body(answer);
	}

	/** The 403 of a logged user whose role lacks the key; null when it holds it. */
	private ResponseEntity<?> refusedWithout(String key) {
		if (currentUserProvider.currentUserHasPermission(key) || (applicationModeService.isHeadOffice()
				&& currentUserProvider.currentUserHasPermission(HEAD_OFFICE_USERS))) {
			return null;
		}
		log.warn("UserAccountAPI: refused without the right {}", key);
		return ResponseEntity.status(HttpStatus.FORBIDDEN).body(createErrorResponse("The users need the right " + key + "."));
	}

	/**
	 * Get minimal cashier list (id + names) — accessible to ADMIN and RESPONSIBLE for filter dropdowns
	 */
	@GetMapping("/cashiers")
	public ResponseEntity<?> getCashierList() {
		try {
			List<Map<String, Object>> result = accountRepository.findAll().stream()
				.filter(u -> !Boolean.FALSE.equals(u.getActive()))
				.map(u -> {
					Map<String, Object> m = new HashMap<>();
					m.put("id", u.getId());
					m.put("username", u.getUsername());
					m.put("fullName", u.getFullName());
					m.put("appRoleName", u.getAppRole() != null ? u.getAppRole().getName() : null); // step E: no enum
					return m;
				})
				.collect(Collectors.toList());
			return ResponseEntity.ok(result);
		} catch (Exception e) {
			log.error("UserAccountAPI::getCashierList:error: " + e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(e.getMessage()));
		}
	}

	/**
	 * Get all users (admin only)
	 */
	@GetMapping
	public ResponseEntity<?> getAllUsers() {
		ResponseEntity<?> refused = refusedWithout(READ_USERS);
		if (refused != null) {
			return refused;
		}
		try {
			log.info("UserAccountAPI::getAllUsers");
			return ResponseEntity.ok(userAccountService.getAllUsers());
		} catch (Exception e) {
			log.error("UserAccountAPI::getAllUsers:error: " + e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * Get user by ID (admin only)
	 */
        @GetMapping("/{id}")
        public ResponseEntity<?> getUserById(@PathVariable Long id) {
            ResponseEntity<?> refused = refusedWithout(READ_USERS);
            if (refused != null) {
                return refused;
            }
            try {
                log.info("UserAccountAPI::getUserById: " + id);
                UserAccountDTO user = userAccountService.getUserById(id);
                return ResponseEntity.ok(user);
            } catch (Exception e) {
                log.error("UserAccountAPI::getUserById:error: " + e.getMessage(), e);
                return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                        .body(createErrorResponse(getDetailedMessage(e)));
            }
        }

	static final String BADGE_CODE_FORMAT = "BADGE_CODE_FORMAT";
	static final String BADGE_CODE_TAKEN = "BADGE_CODE_TAKEN";

	/**
	 * The refusal (400, coded) of a badge code for {@code user} (null: a new user), or null when it may be given: none, the code
	 * they already have (the form sends it back at each save), or a valid code no other user holds. The add popup and the edit
	 * popup check it alike.
	 */
	private ResponseEntity<?> badgeRefusal(String badgeCode, UserAccount user) {
		String code = badgeCode == null ? "" : badgeCode.trim();
		if (code.isEmpty() || (user != null && code.equals(user.getBadgeCode()))) {
			return null;
		}
		if (!badgeService.validateBadgeCode(code)) {
			Map<String, Object> rule = new LinkedHashMap<>();
			rule.put("min", BadgeService.BADGE_CODE_MIN);
			rule.put("max", BadgeService.BADGE_CODE_MAX);
			return refusedBadge(BADGE_CODE_FORMAT, "Invalid badge code format: " + BadgeService.BADGE_CODE_MIN + " to "
					+ BadgeService.BADGE_CODE_MAX + " characters, letters without accents, digits and signs, no space.", rule);
		}
		UserAccount holder = accountRepository.findByBadgeCode(code).orElse(null);
		if (holder != null && (user == null || !holder.getId().equals(user.getId()))) {
			Map<String, Object> taken = new LinkedHashMap<>();
			taken.put("username", holder.getUsername());
			return refusedBadge(BADGE_CODE_TAKEN, "Badge code already exists: it is the badge of the user '"
					+ holder.getUsername() + "'.", taken);
		}
		return null;
	}

	private static ResponseEntity<?> refusedBadge(String code, String text, Map<String, Object> params) {
		Map<String, Object> answer = new LinkedHashMap<>();
		answer.put("error", text);
		answer.put("code", code);
		answer.put("params", params);
		return ResponseEntity.badRequest().body(answer);
	}

	/**
	 * Create new user (admin only)
	 */
	@PostMapping
	public ResponseEntity<?> createUser(@RequestBody CreateUserRequestDTO request) {
		ResponseEntity<?> refused = refusedWithout(WRITE_USERS);
		if (refused == null) {
			refused = headOfficeDecides(null);
		}
		if (refused != null) {
			return refused;
		}
		try {
			log.info("UserAccountAPI::createUser");

			// Validate request
			if (request.getUsername() == null || request.getUsername().trim().isEmpty()) {
				return ResponseEntity.badRequest().body(createErrorResponse("Username is required"));
			}
			if (request.getPassword() == null || request.getPassword().trim().isEmpty()) {
				return ResponseEntity.badRequest().body(createErrorResponse("Password is required"));
			}
			ResponseEntity<?> known = refusedFactoryPassword(request.getPassword());
			if (known != null) {
				return known;
			}
			if (request.getAppRoleId() == null) {
				return ResponseEntity.badRequest().body(createErrorResponse("Role is required"));
			}
			// 3.4.0: the badge typed in the add popup, checked as an update checks it (it was dropped)
			ResponseEntity<?> badgeRefused = badgeRefusal(request.getBadgeCode(), null);
			if (badgeRefused != null) {
				return badgeRefused;
			}
			if (request.getBadgeExpirationDate() != null && !request.getBadgeExpirationDate().trim().isEmpty()) {
				try {
					LocalDateTime.parse(request.getBadgeExpirationDate().trim());
				} catch (java.time.format.DateTimeParseException e) {
					return ResponseEntity.badRequest().body(createErrorResponse("Invalid badge expiration date."));
				}
			}

			// I-21: only an administrator creates an Administrateur
			userAccountService.checkRoleChange(currentUserProvider.getCurrentUser(), new UserAccount(),
					request.getAppRoleId());

			UserAccountDTO createdUser = userAccountService.createUser(request);
			return ResponseEntity.status(HttpStatus.CREATED).body(createdUser);
		} catch (RoleChangeRefusedException e) {
			log.warn("UserAccountAPI::createUser:refused: {}", e.getMessage());
			return ResponseEntity.status(HttpStatus.FORBIDDEN).body(createErrorResponse(e.getMessage()));
		} catch (RuntimeException e) {
			log.error("UserAccountAPI::createUser:error: " + e.getMessage(), e);
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			log.error("UserAccountAPI::createUser:error: " + e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * Update user (admin only). 3.13.0: a user switched off while they hold an open session is refused 409 USER_HAS_OPEN_SESSION,
	 * nothing changed, until the body says openSessionConfirmed: true. The deletion needs no such question: the database
	 * refuses to delete a user who has a session, open or not.
	 * <p>
	 * A user of the head office is changed there (409), but for one thing: one the head office already switched off, who stays
	 * active until their session is closed, may be switched off at once here, with the same question. Nothing else of the body is
	 * read then.
	 */
	@PutMapping("/{id}")
	public ResponseEntity<?> updateUser(@PathVariable Long id, @RequestBody Map<String, Object> request) {
		ResponseEntity<?> refused = refusedWithout(WRITE_USERS);
		if (refused != null) {
			return refused;
		}
		try {
			log.info("UserAccountAPI::updateUser: " + id);
			UserAccount user = userAccountService.findById(id)
					.orElseThrow(() -> new RuntimeException("User not found with id: " + id));
			ResponseEntity<?> decided = headOfficeDecides(user);
			if (decided != null) {
				if (!Boolean.TRUE.equals(user.getSwitchOffWaiting()) || !Boolean.FALSE.equals(activeSent(request))) {
					return decided;
				}
				Map<String, Object> only = new HashMap<>(); // the switch-off the head office asked for, sooner: nothing else
				only.put("active", false);
				only.put(OPEN_SESSION_CONFIRMED, request.get(OPEN_SESSION_CONFIRMED));
				request = only;
			}
			ResponseEntity<?> adminOnly = adminAccountRefused(user);
			if (adminOnly != null) {
				return adminOnly;
			}
			// 3.4.0, event log step 9: the values before (the loaded user is changed in place)
			Map<String, String> before = com.digithink.zsretail.core.eventlog.service.AdminEvents.describe(user);
			OpenSessionOfUser.Held held = openSessions != null && !Boolean.FALSE.equals(user.getActive())
					&& Boolean.FALSE.equals(activeSent(request)) ? openSessions.heldBy(user) : null;
			if (held != null && !Boolean.TRUE.equals(request.get(OPEN_SESSION_CONFIRMED))) {
				log.info("UserAccountAPI::updateUser: {} has the open session {}: to be confirmed", id, held.getSessionNumber());
				return openSession(user, held);
			}
			boolean passwordSet = false;

			// Update fields if provided
			if (request.containsKey("fullName")) {
				user.setFullName((String) request.get("fullName"));
			}
			if (request.containsKey("email")) {
				user.setEmail((String) request.get("email"));
			}
			if (request.containsKey("password")) {
				String password = (String) request.get("password");
				if (password != null && !password.trim().isEmpty()) {
					ResponseEntity<?> known = refusedFactoryPassword(password);
					if (known != null) {
						return known;
					}
					user.setPassword(password);
					user.setPasswordToChoose(null); // 3.13.0: the administrator's, no longer the head office's first one
					passwordSet = true;
				}
			}
			if (request.containsKey("appRoleId")) {
				Object appRoleObj = request.get("appRoleId");
				Long appRoleId = null;
				if (appRoleObj instanceof Number) {
					appRoleId = ((Number) appRoleObj).longValue();
				} else if (appRoleObj instanceof String && !((String) appRoleObj).trim().isEmpty()) {
					appRoleId = Long.valueOf(((String) appRoleObj).trim());
				}
				if (appRoleId != null) {
					// I-21: not one's own role; the Administrateur role given or removed by an administrator only
					userAccountService.checkRoleChange(currentUserProvider.getCurrentUser(), user, appRoleId);
					// Sets the AppRole: the user's role (step E: the enum Role and its "role" field are retired)
					userAccountService.applyAppRole(user, appRoleId);
				}
			}
			if (activeSent(request) != null) {
				user.setActive(activeSent(request));
				user.setSwitchOffWaiting(null); // 3.13.0: decided here
			}

			// Badge fields
			if (request.containsKey("badgeCode")) {
				String badgeCode = (String) request.get("badgeCode");
				String badgeBefore = user.getBadgeCode();
				if (badgeCode != null && !badgeCode.trim().isEmpty()) {
					ResponseEntity<?> badgeRefused = badgeRefusal(badgeCode, user);
					if (badgeRefused != null) {
						return badgeRefused;
					}
					user.setBadgeCode(badgeCode.trim());
				} else {
					user.setBadgeCode(null);
				}
				if (!java.util.Objects.equals(badgeBefore, user.getBadgeCode())) {
					user.setHeadOfficeBadge(null); // 3.13.0: no longer the one the head office gave
				}
			}

			// Step C (3.1.0): no badge permission list any more (the till rights are the role's); one sent is ignored
			if (request.containsKey("badgeExpirationDate")) {
				Object expirationObj = request.get("badgeExpirationDate");
				if (expirationObj == null || expirationObj.toString().trim().isEmpty()) {
					user.setBadgeExpirationDate(null);
				} else if (expirationObj instanceof String) {
					try {
						user.setBadgeExpirationDate(LocalDateTime.parse((String) expirationObj));
					} catch (Exception e) {
						log.warn("Invalid badge expiration date format: {}", expirationObj);
					}
				}
			}

			UserAccount updatedUser = userAccountService.save(user);
			if (adminEvents != null) adminEvents.userUpdated(before, updatedUser, passwordSet, held); // 3.4.0, event log step 9
			return ResponseEntity.ok(UserAccountDTO.fromEntity(updatedUser));
		} catch (RoleChangeRefusedException e) {
			log.warn("UserAccountAPI::updateUser:refused: {}", e.getMessage());
			return ResponseEntity.status(HttpStatus.FORBIDDEN).body(createErrorResponse(e.getMessage()));
		} catch (RuntimeException e) {
			log.error("UserAccountAPI::updateUser:error: " + e.getMessage(), e);
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			log.error("UserAccountAPI::updateUser:error: " + e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * Delete user (admin only)
	 */
	@DeleteMapping("/{id}")
	public ResponseEntity<?> deleteUser(@PathVariable Long id) {
		ResponseEntity<?> refused = refusedWithout(DELETE_USERS);
		if (refused != null) {
			return refused;
		}
		try {
			log.info("UserAccountAPI::deleteUser: " + id);
			UserAccount user = userAccountService.findById(id)
					.orElseThrow(() -> new RuntimeException("User not found with id: " + id));
			ResponseEntity<?> decided = headOfficeDecides(user);
			if (decided == null) {
				decided = adminAccountRefused(user);
			}
			if (decided != null) {
				return decided;
			}

			// Prevent deleting yourself
			UserAccount currentUser = currentUserProvider.getCurrentUser();
			if (user.getId().equals(currentUser.getId())) {
				return ResponseEntity.badRequest().body(createErrorResponse("You cannot delete your own account"));
			}

			userAccountService.deleteById(id);
			if (adminEvents != null) adminEvents.userDeleted(user); // 3.4.0, event log step 9
			return ResponseEntity.ok().body(createSuccessResponse("User deleted successfully"));
		} catch (RuntimeException e) {
			log.error("UserAccountAPI::deleteUser:error: " + e.getMessage(), e);
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			log.error("UserAccountAPI::deleteUser:error: " + e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	// Helper methods
	private String getDetailedMessage(Exception e) {
		return e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
	}

	private Map<String, String> createErrorResponse(String message) {
		return java.util.Map.of("error", message);
	}

	private Map<String, String> createSuccessResponse(String message) {
		return java.util.Map.of("message", message);
	}

	/**
	 * Generate badge code for user
	 * POST /user-account/{id}/badge/generate
	 */
	@PostMapping("/{id}/badge/generate")
	public ResponseEntity<?> generateBadgeCode(@PathVariable Long id) {
		ResponseEntity<?> refused = refusedWithout(WRITE_USERS);
		if (refused != null) {
			return refused;
		}
		try {
			log.info("UserAccountAPI::generateBadgeCode: {}", id);
			UserAccount user = userAccountService.findById(id)
					.orElseThrow(() -> new RuntimeException("User not found with id: " + id));
			ResponseEntity<?> decided = headOfficeDecides(user);
			if (decided == null) {
				decided = adminAccountRefused(user);
			}
			if (decided != null) {
				return decided;
			}

			boolean hadBadge = user.getBadgeCode() != null && !user.getBadgeCode().trim().isEmpty(); // 3.4.0
			String badgeCode = badgeService.generateBadgeCode(user);
			user.setBadgeCode(badgeCode);
			user.setHeadOfficeBadge(null); // 3.13.0: no longer the one the head office gave

			UserAccount updatedUser = userAccountService.save(user);
			if (adminEvents != null) adminEvents.badgeGenerated(updatedUser, hadBadge); // 3.4.0, event log step 9
			
			Map<String, Object> response = new HashMap<>();
			response.put("badgeCode", badgeCode);
			response.put("user", UserAccountDTO.fromEntity(updatedUser));
			
			return ResponseEntity.ok(response);
		} catch (RuntimeException e) {
			log.error("UserAccountAPI::generateBadgeCode:error: {}", e.getMessage(), e);
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			log.error("UserAccountAPI::generateBadgeCode:error: {}", e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * Revoke badge
	 * POST /user-account/{id}/badge/revoke
	 */
	@PostMapping("/{id}/badge/revoke")
	public ResponseEntity<?> revokeBadge(@PathVariable Long id, @RequestBody Map<String, String> request) {
		ResponseEntity<?> refused = refusedWithout(WRITE_USERS);
		if (refused != null) {
			return refused;
		}
		try {
			log.info("UserAccountAPI::revokeBadge: {}", id);
			UserAccount user = userAccountService.findById(id)
					.orElseThrow(() -> new RuntimeException("User not found with id: " + id));
			ResponseEntity<?> decided = headOfficeDecides(user);
			if (decided == null) {
				decided = adminAccountRefused(user);
			}
			if (decided != null) {
				return decided;
			}

			String reason = request.get("reason");
			UserAccount revokedBy = currentUserProvider.getCurrentUser();

			badgeService.revokeBadge(user, revokedBy, reason);
			if (adminEvents != null) adminEvents.badgeRevoked(user, reason); // 3.4.0, event log step 9

			return ResponseEntity.ok(UserAccountDTO.fromEntity(user));
		} catch (RuntimeException e) {
			log.error("UserAccountAPI::revokeBadge:error: {}", e.getMessage(), e);
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			log.error("UserAccountAPI::revokeBadge:error: {}", e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * Reactivate revoked badge
	 * POST /user-account/{id}/badge/reactivate
	 */
	@PostMapping("/{id}/badge/reactivate")
	public ResponseEntity<?> reactivateBadge(@PathVariable Long id) {
		ResponseEntity<?> refused = refusedWithout(WRITE_USERS);
		if (refused != null) {
			return refused;
		}
		try {
			log.info("UserAccountAPI::reactivateBadge: {}", id);
			UserAccount user = userAccountService.findById(id)
					.orElseThrow(() -> new RuntimeException("User not found with id: " + id));
			ResponseEntity<?> decided = headOfficeDecides(user);
			if (decided == null) {
				decided = adminAccountRefused(user);
			}
			if (decided != null) {
				return decided;
			}

			String formerReason = user.getBadgeRevokeReason(); // 3.4.0: wiped by the reactivation
			badgeService.reactivateBadge(user);
			if (adminEvents != null) adminEvents.badgeReactivated(user, formerReason); // 3.4.0, event log step 9

			return ResponseEntity.ok(UserAccountDTO.fromEntity(user));
		} catch (RuntimeException e) {
			log.error("UserAccountAPI::reactivateBadge:error: {}", e.getMessage(), e);
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			log.error("UserAccountAPI::reactivateBadge:error: {}", e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}
}

