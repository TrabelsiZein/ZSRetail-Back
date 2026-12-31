package com.digithink.zsretail.core.service;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.model.BadgeScanLog;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.BadgePermission;
import com.digithink.zsretail.core.model.enumeration.GrantedBy;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.repository.BadgeScanLogRepository;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.UserAccountRepository;
import com.digithink.zsretail.core.storeuser.StoreUserRules;

import lombok.extern.log4j.Log4j2;

/**
 * The badge (a credential: code, expiry, revoked) and the till rights. Step C (3.1.0): a till right belongs to the
 * role (app_role_permission "till:..." keys, {@link BadgePermission#key()}), never to a user's card: the logged user
 * passes an action when his role holds it ({@link #roleHolds}); otherwise a badge is scanned, and it opens the action
 * when its owner's role holds it. Every pass is logged in badge_scan_log: a scan (grantedBy BADGE, success or the
 * refusal reason) or a pass on the role's right (grantedBy ROLE, no badge code, the owner is the logged user). Step D:
 * for an action the server checks on its request, a scan's success gives a grant (the store's TillGrantService) and its
 * pass is logged when the request uses it ({@link #logBadgePass}), not at the scan.
 */
@Service
@Log4j2
public class BadgeService {

	/** Step S (3.1.0): the failure reason of a scan of a deactivated user's badge. */
	public static final String BADGE_OWNER_INACTIVE = "BADGE_OWNER_INACTIVE";

	/** The length of a badge code given to a user (50: badge_scan_log.scanned_badge_code, till_grant.badge_code). */
	public static final int BADGE_CODE_MIN = 1;
	public static final int BADGE_CODE_MAX = 50;

	/** The refusal of {@link #validateBadgeCode}, in English (the front has its own text for the code BADGE_CODE_FORMAT). */
	public static final String BADGE_CODE_RULE = "Invalid badge code format: " + BADGE_CODE_MIN + " to " + BADGE_CODE_MAX
			+ " characters, Latin letters only (accents and spaces are accepted).";

	/** Step S (3.1.0): the random part of a generated badge code (was java.util.Random, predictable). */
	private static final SecureRandom RANDOM = new SecureRandom();

	@Autowired
	private UserAccountRepository userAccountRepository;

	@Autowired
	private BadgeScanLogRepository badgeScanLogRepository;

	@Autowired
	private CashierSessionRepository cashierSessionRepository;

	/** 3.4.0, event log step 3: TILL_RIGHT_USED (badge passes only) and TILL_RIGHT_REFUSED (a scan refused). */
	@Autowired(required = false)
	private com.digithink.zsretail.core.eventlog.service.AccessEvents accessEvents;

	/**
	 * 3.13.1: the code without the spaces around it, "" for none. The same characters as the front's trim(), the no-break space among
	 * them (String.trim() leaves it): a code is saved as every scan sends it.
	 */
	public static String trimmed(String badgeCode) {
		if (badgeCode == null) {
			return "";
		}
		int from = 0;
		int to = badgeCode.length();
		while (from < to && space(badgeCode.charAt(from))) {
			from++;
		}
		while (to > from && space(badgeCode.charAt(to - 1))) {
			to--;
		}
		return badgeCode.substring(from, to);
	}

	private static boolean space(char c) {
		return c <= ' ' || Character.isSpaceChar(c) || c == '\uFEFF';
	}

	/**
	 * Find user by badge code
	 * Validates expiration and revocation
	 */
	public Optional<UserAccount> findUserByBadgeCode(String badgeCode) {
		if (trimmed(badgeCode).isEmpty()) {
			return Optional.empty();
		}

		Optional<UserAccount> userOpt = userAccountRepository.findByBadgeCode(trimmed(badgeCode));
		if (!userOpt.isPresent()) {
			return Optional.empty();
		}

		UserAccount user = userOpt.get();

		// Check if badge is revoked
		if (isBadgeRevoked(user)) {
			log.warn("Badge scan attempted for revoked badge: {}", badgeCode);
			return Optional.empty();
		}

		// Check if badge is expired
		if (isBadgeExpired(user)) {
			log.warn("Badge scan attempted for expired badge: {}", badgeCode);
			return Optional.empty();
		}

		// Step S (3.1.0): the badge of a deactivated user opens nothing (the close with a cash difference included)
		if (isBadgeOwnerInactive(user)) {
			log.warn("Badge of an inactive user refused: {}", user.getUsername());
			return Optional.empty();
		}

		return Optional.of(user);
	}

	/**
	 * Step C (3.1.0): whether the user's role holds the till right of the action (app_role_permission
	 * {@link BadgePermission#key()}). False without a user, a role or an action. The one rule of the server: the logged
	 * user's own right, and what a scanned badge opens (its owner's role).
	 */
	public boolean roleHolds(UserAccount user, BadgePermission action) {
		return user != null && action != null && user.getAppRole() != null && user.getAppRole().getPermissions() != null
				&& user.getAppRole().getPermissions().contains(action.key());
	}

	/**
	 * Step C: the id of the user's open cashier session, logged with a pass (null without one, e.g. an admin page, or
	 * when it cannot be read: the log never stops a scan).
	 */
	public Long openSessionId(UserAccount user) {
		if (user == null || cashierSessionRepository == null) {
			return null;
		}
		try {
			return cashierSessionRepository.findByCashierAndStatus(user, SessionStatus.OPENED)
					.map(CashierSession::getId).orElse(null);
		} catch (RuntimeException e) {
			log.warn("Open session of {} not read for the badge log: {}", user.getUsername(), e.getMessage());
			return null;
		}
	}

	/**
	 * Scan badge and validate permission
	 * Returns scan result with validation
	 */
	@Transactional
	public BadgeScanResult scanBadge(String badgeCode, BadgePermission permission, UserAccount scannedBy, Long sessionId) {
		return scanBadge(badgeCode, permission, scannedBy, sessionId, false);
	}

	/**
	 * 3.6.0: the same, for a scan whose pass a request will log ({@code passLoggedByRequest}): an action not checked on
	 * a request of its own (EMPTY_CART) that one request does all the same (a pending ticket cancelled). A successful
	 * scan then writes no row, as for an action checked on its request; a refused one is logged as ever.
	 */
	@Transactional
	public BadgeScanResult scanBadge(String scanned, BadgePermission permission, UserAccount scannedBy, Long sessionId,
			boolean passLoggedByRequest) {
		String badgeCode = trimmed(scanned);
		BadgeScanResult result = new BadgeScanResult();
		result.setBadgeCode(badgeCode);
		result.setPermission(permission);

		// Find user by badge code
		Optional<UserAccount> userOpt = userAccountRepository.findByBadgeCode(badgeCode);
		if (!userOpt.isPresent()) {
			result.setSuccess(false);
			result.setFailureReason("BADGE_NOT_EXISTS");
			logBadgeScan(result, scannedBy, sessionId);
			return result;
		}

		UserAccount user = userOpt.get();
		result.setScannedUser(user);

		// Check if badge is revoked
		if (isBadgeRevoked(user)) {
			result.setSuccess(false);
			result.setFailureReason("BADGE_REVOKED");
			logBadgeScan(result, scannedBy, sessionId);
			return result;
		}

		// Check if badge is expired
		if (isBadgeExpired(user)) {
			result.setSuccess(false);
			result.setFailureReason("BADGE_EXPIRED");
			logBadgeScan(result, scannedBy, sessionId);
			return result;
		}

		// Step S (3.1.0): the owner's account is deactivated
		if (isBadgeOwnerInactive(user)) {
			result.setSuccess(false);
			result.setFailureReason(BADGE_OWNER_INACTIVE);
			logBadgeScan(result, scannedBy, sessionId);
			return result;
		}

		// Step C (3.1.0): the badge opens the action when its owner's role holds the right
		if (!roleHolds(user, permission)) {
			result.setSuccess(false);
			result.setFailureReason("BADGE_NO_ACCESS");
			logBadgeScan(result, scannedBy, sessionId);
			return result;
		}

		// Success. Step D (3.1.0): for an action the server checks on its request, the pass is logged when the request
		// uses the scan's grant (logBadgePass), not here: a scan whose action never happens leaves no pass
		result.setSuccess(true);
		result.setHasPermission(true);
		if (!permission.checkedOnRequest() && !passLoggedByRequest) {
			logBadgeScan(result, scannedBy, sessionId);
		}

		return result;
	}

	/**
	 * Step C (3.1.0): logs a pass on the logged user's own role right (grantedBy ROLE): no badge code, the owner is the
	 * user himself, his open session. The caller checked {@link #roleHolds} first.
	 */
	public void logRolePass(UserAccount actor, BadgePermission action) {
		logRolePass(actor, action, openSessionId(actor));
	}

	/** Step D: the same, in the session of the request that does the action. */
	public void logRolePass(UserAccount actor, BadgePermission action, Long sessionId) {
		logPass(actor, actor, null, action, sessionId, GrantedBy.ROLE, "ROLE");
	}

	/**
	 * Step D (3.1.0): logs a pass on a badge's grant, when the request doing the action uses it (grantedBy BADGE): the
	 * user who scanned, the badge's owner and code, the request's session.
	 */
	public void logBadgePass(UserAccount scannedBy, UserAccount owner, String badgeCode, BadgePermission action,
			Long sessionId) {
		logPass(scannedBy, owner, badgeCode, action, sessionId, GrantedBy.BADGE, "SCAN");
	}

	private void logPass(UserAccount actor, UserAccount owner, String badgeCode, BadgePermission action, Long sessionId,
			GrantedBy grantedBy, String scanType) {
		try {
			BadgeScanLog row = new BadgeScanLog();
			row.setScannedBy(actor);
			row.setScannedUser(owner);
			row.setScannedBadgeCode(badgeCode);
			row.setFunctionality(action);
			row.setSuccess(true);
			row.setGrantedBy(grantedBy);
			row.setSessionId(sessionId);
			row.setTimestamp(LocalDateTime.now());
			row.setScanType(scanType);
			badgeScanLogRepository.save(row);
		} catch (Exception e) {
			log.error("Error logging a till pass ({}): {}", grantedBy, e.getMessage(), e);
		}
		if (accessEvents != null && grantedBy == GrantedBy.BADGE) accessEvents.badgeUsed(actor, owner, action, sessionId); // 3.4.0
	}

	/**
	 * Generate unique badge code
	 */
	public String generateBadgeCode(UserAccount user) {
		String prefix = user.getUsername().toUpperCase().replaceAll("[^A-Z0-9]", "");
		if (prefix.length() > 10) {
			prefix = prefix.substring(0, 10);
		}

		String badgeCode;
		boolean exists = true;
		int attempts = 0;

		do {
			int randomNum = 1000 + RANDOM.nextInt(9000); // 4-digit random number (step S: SecureRandom)
			badgeCode = prefix + "-" + randomNum;
			exists = userAccountRepository.findByBadgeCode(badgeCode).isPresent();
			attempts++;
		} while (exists && attempts < 100);

		if (exists) {
			// Fallback: use timestamp
			badgeCode = prefix + "-" + System.currentTimeMillis();
		}

		return badgeCode;
	}

	/**
	 * 3.13.1: what a code given to a user may be, the spaces around it apart: not empty, 50 characters at most, only characters its
	 * column keeps (another alphabet would come back as "????"). Asked when a code is given only, never at a scan.
	 */
	public boolean validateBadgeCode(String badgeCode) {
		String code = trimmed(badgeCode);
		return !code.isEmpty() && code.length() <= BADGE_CODE_MAX && StoreUserRules.latin(code);
	}

	/**
	 * Revoke badge
	 */
	@Transactional
	public void revokeBadge(UserAccount user, UserAccount revokedBy, String reason) {
		if (user == null) {
			throw new IllegalArgumentException("User cannot be null");
		}

		user.setBadgeRevoked(true);
		user.setBadgeRevokedAt(LocalDateTime.now());
		user.setBadgeRevokedBy(revokedBy);
		user.setBadgeRevokeReason(reason);

		userAccountRepository.save(user);
		log.info("Badge revoked for user: {} by: {} reason: {}", user.getUsername(),
				revokedBy != null ? revokedBy.getUsername() : "System", reason);
	}

	/**
	 * Reactivate revoked badge
	 */
	@Transactional
	public void reactivateBadge(UserAccount user) {
		if (user == null) {
			throw new IllegalArgumentException("User cannot be null");
		}

		user.setBadgeRevoked(false);
		user.setBadgeRevokedAt(null);
		user.setBadgeRevokedBy(null);
		user.setBadgeRevokeReason(null);

		userAccountRepository.save(user);
		log.info("Badge reactivated for user: {}", user.getUsername());
	}

	/**
	 * Check if badge is expired
	 */
	public boolean isBadgeExpired(UserAccount user) {
		if (user == null || user.getBadgeExpirationDate() == null) {
			return false; // No expiration date means never expires
		}
		return LocalDateTime.now().isAfter(user.getBadgeExpirationDate());
	}

	/**
	 * Step S (3.1.0): whether the badge's owner is a deactivated user (active false; null is read as active, as the users
	 * list reads it). Such a badge is refused, BADGE_OWNER_INACTIVE at a scan.
	 */
	public boolean isBadgeOwnerInactive(UserAccount user) {
		return user != null && Boolean.FALSE.equals(user.getActive());
	}

	/**
	 * Check if badge is revoked
	 */
	public boolean isBadgeRevoked(UserAccount user) {
		if (user == null) {
			return false;
		}
		return Boolean.TRUE.equals(user.getBadgeRevoked());
	}

	/**
	 * Log badge scan attempt
	 */
	private void logBadgeScan(BadgeScanResult result, UserAccount scannedBy, Long sessionId) {
		try {
			BadgeScanLog log = new BadgeScanLog();
			log.setScannedBy(scannedBy);
			log.setScannedBadgeCode(result.getBadgeCode());
			log.setScannedUser(result.getScannedUser());
			log.setFunctionality(result.getPermission());
			log.setSuccess(result.isSuccess());
			log.setFailureReason(result.getFailureReason());
			log.setSessionId(sessionId);
			log.setTimestamp(LocalDateTime.now());
			log.setGrantedBy(GrantedBy.BADGE);
			// scanType is kept for backward compatibility but not used
			log.setScanType("SCAN");

			badgeScanLogRepository.save(log);
		} catch (Exception e) {
			log.error("Error logging badge scan: {}", e.getMessage(), e);
		}
		if (accessEvents != null) { // 3.4.0, event log: a scan's pass (the customer list) or its refusal
			if (result.isSuccess()) accessEvents.badgeUsed(scannedBy, result.getScannedUser(), result.getPermission(), sessionId);
			else accessEvents.badgeRefused(scannedBy, result.getScannedUser(), result.getPermission(), result.getFailureReason(), sessionId);
		}
	}

	/**
	 * BadgeScanResult - inner class to hold scan result
	 */
	public static class BadgeScanResult {
		private String badgeCode;
		private BadgePermission permission;
		private UserAccount scannedUser;
		private boolean success;
		private boolean hasPermission;
		private String failureReason;

		// Getters and setters
		public String getBadgeCode() {
			return badgeCode;
		}

		public void setBadgeCode(String badgeCode) {
			this.badgeCode = badgeCode;
		}

		public BadgePermission getPermission() {
			return permission;
		}

		public void setPermission(BadgePermission permission) {
			this.permission = permission;
		}

		public UserAccount getScannedUser() {
			return scannedUser;
		}

		public void setScannedUser(UserAccount scannedUser) {
			this.scannedUser = scannedUser;
		}

		public boolean isSuccess() {
			return success;
		}

		public void setSuccess(boolean success) {
			this.success = success;
		}

		public boolean isHasPermission() {
			return hasPermission;
		}

		public void setHasPermission(boolean hasPermission) {
			this.hasPermission = hasPermission;
		}

		public String getFailureReason() {
			return failureReason;
		}

		public void setFailureReason(String failureReason) {
			this.failureReason = failureReason;
		}
	}
}
