package com.digithink.zsretail.store.posaccess;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HashSet;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.dto.PosManagementConfigDTO;
import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.posaccess.PosManagementSettings;
import com.digithink.zsretail.core.repository.UserAccountRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.security.JwtTokens;
import com.digithink.zsretail.core.service.GeneralSetupService;

import lombok.extern.log4j.Log4j2;

/**
 * 3.6.0, "Gestion" from a POS machine (docs/modules/pos-management-access.md): the rules of POST /pos-access, by
 * password (step B2) or by badge (step B3), and of POST /pos-access/end (step B4). POST /pos-access is called with the
 * token of the POS machine's user, the host; the server decides what the access is:
 * <ol>
 * <li>a host with a cashier role while POS_MANAGEMENT_FOR_CASHIERS is not true: refused before anything is checked;</li>
 * <li>the mode is PASSWORD or BADGE; a badge body while POS_MANAGEMENT_BADGE is false is refused; the password or the
 * badge code is there;</li>
 * <li>the address is not blocked (PosAccessTries: five refusals in a row block it for five minutes, password and badge
 * tries together);</li>
 * <li>who enters. By password: the login given, or the host when none is given; a login that is nobody's and a wrong
 * password get the same answer. By badge: the badge's owner; a badge that is nobody's, revoked or past its date is
 * refused;</li>
 * <li>only after the right password or a valid badge: a deactivated account, then a cashier role (the host himself
 * included: a cashier has no admin pages) are refused;</li>
 * <li>who enters is the host: the "Retour à l'administration" of before. By password: a login's token. By badge: no
 * token at all (he keeps his own: a badge alone never makes a five-month token);</li>
 * <li>someone else: a visit, when he has a role; a visit token (JwtTokens.visit: the visitor as subject, the claims
 * visit, host, via, since; four hours), the host's own login untouched.</li>
 * </ol>
 * Every refusal from point 4 on is counted, and an access given ends the count. The events (PosAccessEvents, step B4):
 * the host's own return, a visit that starts, a visit that ends (POST /pos-access/end), each counted refusal, the two
 * refusals of points 1 and 2 that say the store does not open this way, each call refused while the address is
 * blocked. A body that is not well made (mode, missing password or badge) writes none.
 */
@Service
@Log4j2
public class PosAccessService {

	public static final String MODE_PASSWORD = "PASSWORD";
	public static final String MODE_BADGE = "BADGE";

	private final CurrentUserProvider currentUserProvider;
	private final UserAccountRepository users;
	private final PasswordEncoder passwordEncoder;
	private final GeneralSetupService generalSetupService;
	private final PosAccessTries tries;
	private final PosAccessEvents events;
	/** A hash no password matches: a login that is nobody's costs the time of a real check. */
	private final String nobodysHash;

	public PosAccessService(CurrentUserProvider currentUserProvider, UserAccountRepository users,
			PasswordEncoder passwordEncoder, GeneralSetupService generalSetupService, PosAccessTries tries,
			PosAccessEvents events) {
		this.currentUserProvider = currentUserProvider;
		this.users = users;
		this.passwordEncoder = passwordEncoder;
		this.generalSetupService = generalSetupService;
		this.tries = tries;
		this.events = events;
		this.nobodysHash = passwordEncoder.encode("pos-access:" + System.nanoTime());
	}

	/**
	 * @param issuer the request's URI (the token's issuer, as the login's)
	 * @param address the request's address: the POS machine, for the tries and the events
	 * @throws PosAccessRefusal the access is refused
	 */
	public PosAccessAnswer open(PosAccessRequest request, String issuer, String address) {
		UserAccount host = host();
		PosManagementConfigDTO settings = PosManagementSettings.read(generalSetupService::findValueByCode);
		String mode = request == null || request.getMode() == null ? "" : request.getMode().trim();
		boolean byBadge = MODE_BADGE.equalsIgnoreCase(mode);
		String via = byBadge ? JwtTokens.VIA_BADGE : JwtTokens.VIA_PASSWORD;

		if (isCashier(host) && !settings.isForCashiers()) {
			throw notOpen(address, host, via, new PosAccessRefusal(HttpStatus.FORBIDDEN, PosAccessRefusal.OFF_FOR_CASHIERS,
					"The access to the admin pages from a cashier's POS is off on this store."));
		}
		if (!byBadge && !MODE_PASSWORD.equalsIgnoreCase(mode)) {
			throw new PosAccessRefusal(HttpStatus.BAD_REQUEST, PosAccessRefusal.MODE_INVALID,
					"The access mode must be " + MODE_PASSWORD + " or " + MODE_BADGE + ".", "mode", mode);
		}
		if (byBadge && !settings.isBadge()) {
			throw notOpen(address, host, via, new PosAccessRefusal(HttpStatus.FORBIDDEN,
					PosAccessRefusal.BADGE_NOT_ACCEPTED,
					"This store accepts the password only: a badge does not open the admin pages."));
		}
		String badgeCode = request.getBadgeCode() == null ? "" : request.getBadgeCode().trim();
		String password = request.getPassword();
		if (byBadge && badgeCode.isEmpty()) {
			throw new PosAccessRefusal(HttpStatus.BAD_REQUEST, PosAccessRefusal.BADGE_REQUIRED, "The badge is required.");
		}
		if (!byBadge && (password == null || password.isEmpty())) {
			throw new PosAccessRefusal(HttpStatus.BAD_REQUEST, PosAccessRefusal.PASSWORD_REQUIRED,
					"The password is required.");
		}

		// Nothing is looked at while the address is blocked: not counted either, the block does not grow
		PosAccessTries.Run block = tries.blocked(address);
		if (block != null) {
			Instant at = tries.now();
			long minutes = block.minutesLeft(at);
			log.warn("POS access refused from {} on the POS of {}: blocked for {} more minute(s)", address,
					host.getUsername(), minutes);
			events.refusedWhileBlocked(host, via, block, minutes, address);
			throw new PosAccessRefusal(HttpStatus.TOO_MANY_REQUESTS, PosAccessRefusal.BLOCKED,
					"Too many refusals from this POS: the access is blocked for " + minutes + " minute(s).", "minutes",
					minutes, "seconds", block.secondsLeft(at));
		}

		UserAccount entering = byBadge ? byBadge(badgeCode, host, address)
				: byPassword(request.getUsername(), password, host, address);

		// From here the password or the badge is the user's: what is said names nothing a stranger could not already see
		if (!Boolean.TRUE.equals(entering.getActive())) {
			throw counted(address, host, via, entering, new PosAccessRefusal(HttpStatus.FORBIDDEN,
					PosAccessRefusal.ACCOUNT_INACTIVE, "This account is deactivated."));
		}
		if (isCashier(entering)) {
			throw counted(address, host, via, entering, new PosAccessRefusal(HttpStatus.FORBIDDEN,
					PosAccessRefusal.CASHIER_ROLE, "A cashier role has no access to the admin pages.", "role",
					roleLabel(entering.getAppRole())));
		}

		if (sameUser(host, entering)) {
			tries.succeeded(address);
			// by badge: it proves who he is, no more; he keeps the token he holds
			PosAccessAnswer answer = answer(entering,
					byBadge ? null : JwtTokens.login(issuer, entering.getUsername()).getToken());
			answer.setSameUser(true);
			log.info("POS access: {} returns to the admin pages from his own POS ({})", entering.getUsername(),
					via.toLowerCase());
			events.sameUser(entering, via, address);
			return answer;
		}

		if (entering.getAppRole() == null) {
			throw counted(address, host, via, entering, new PosAccessRefusal(HttpStatus.FORBIDDEN,
					PosAccessRefusal.NO_ROLE, "This account has no role: it has no page to open."));
		}
		tries.succeeded(address);
		JwtTokens.Issued issued = JwtTokens.visit(issuer, entering.getUsername(), host.getUsername(), via);
		PosAccessAnswer answer = answer(entering, issued.getToken());
		answer.setSameUser(false);
		PosAccessAnswer.Visit visit = new PosAccessAnswer.Visit();
		visit.setHost(host.getUsername());
		visit.setVia(via);
		visit.setExpiresAt(issued.getExpiresAt().getTime());
		visit.setIdleMinutes(settings.getIdleMinutes());
		answer.setVisit(visit);
		log.info("POS access: {} visits the admin pages from the POS of {} ({}), until {}", entering.getUsername(),
				host.getUsername(), via.toLowerCase(), issued.getExpiresAt());
		events.visitStarted(entering, host, via, address);
		return answer;
	}

	/**
	 * GET /pos-access/block (3.6.0 test round, point 4): the seconds left of this address's block, 0 when it is not
	 * blocked, so that the popup says the block as soon as it opens. A read only: nothing is counted, no event is
	 * written, the block does not grow.
	 */
	public long blockedSeconds(String address) {
		PosAccessTries.Run block = tries.blocked(address);
		return block == null ? 0 : block.secondsLeft(tries.now());
	}

	/**
	 * POST /pos-access/end:the visit is over, the POS goes back to its user. Called with the visit's own token: who
	 * the visitor and the host are, how he entered and since when are read from it, never from the body. The server
	 * keeps no list of visits: this only writes the event POS_VISIT_ENDED; the token stays accepted until its four
	 * hours (docs/roadmap/open-points.md), the front forgets it.
	 * @param authorization the request's Authorization header
	 * @param reason why the visit ends (PosAccessEvents.END_*); anything else is kept as unknown
	 * @throws PosAccessRefusal NOT_A_VISIT: the call is not made with a visit's token (the host's own, for one)
	 */
	public void end(String authorization, String reason, String address) {
		JwtTokens.Visit visit = JwtTokens.visitOf(authorization);
		if (visit == null) {
			throw new PosAccessRefusal(HttpStatus.BAD_REQUEST, PosAccessRefusal.NOT_A_VISIT,
					"This call is not made with a visit's token: there is no visit to end.");
		}
		Long minutes = visit.getSince() == null ? null
				: Math.max(0, Duration.between(visit.getSince().toInstant(), tries.now()).toMinutes());
		String why = PosAccessEvents.endReason(reason);
		log.info("POS access: the visit of {} from the POS of {} ends ({}, {} min)", visit.getVisitor(),
				visit.getHost(), why.toLowerCase(), minutes);
		UserAccount visitor = users.findByUsername(visit.getVisitor()).orElse(null);
		if (visitor == null) {
			return; // his account was deleted during the visit: the log line above is all there is to say
		}
		UserAccount host = visit.getHost() == null ? null : users.findByUsername(visit.getHost()).orElse(null);
		events.visitEnded(visitor, host, visit.getHost(), visit.getVia(), why, minutes, address);
	}

	/** Who the login and the password are; a login that is nobody's and a wrong password are one refusal. */
	private UserAccount byPassword(String username, String password, UserAccount host, String address) {
		String typedLogin = username == null ? "" : username.trim();
		UserAccount entering = typedLogin.isEmpty() ? host : users.findByUsername(typedLogin).orElse(null);
		boolean hasPassword = entering != null && entering.getPassword() != null;
		// always one check, so that a login that is nobody's is not answered faster than a wrong password
		boolean matches = passwordEncoder.matches(password, hasPassword ? entering.getPassword() : nobodysHash);
		if (!hasPassword || !matches) {
			// the event names the user when the login is his; the answer is the same for all
			throw counted(address, host, JwtTokens.VIA_PASSWORD, entering, new PosAccessRefusal(HttpStatus.FORBIDDEN,
					PosAccessRefusal.WRONG_CREDENTIALS, "Incorrect login or password."));
		}
		return entering;
	}

	/**
	 * Whose badge it is: known, not revoked, not past its date (the rules of a badge scan at the till, BadgeService).
	 * The code is never logged.
	 */
	private UserAccount byBadge(String badgeCode, UserAccount host, String address) {
		UserAccount owner = users.findByBadgeCode(badgeCode).orElse(null);
		if (owner == null) {
			throw counted(address, host, JwtTokens.VIA_BADGE, null, new PosAccessRefusal(HttpStatus.FORBIDDEN,
					PosAccessRefusal.BADGE_UNKNOWN, "This badge is not known."));
		}
		if (Boolean.TRUE.equals(owner.getBadgeRevoked())) {
			throw counted(address, host, JwtTokens.VIA_BADGE, owner, new PosAccessRefusal(HttpStatus.FORBIDDEN,
					PosAccessRefusal.BADGE_REVOKED, "This badge was revoked."));
		}
		if (owner.getBadgeExpirationDate() != null && now().isAfter(owner.getBadgeExpirationDate())) {
			throw counted(address, host, JwtTokens.VIA_BADGE, owner, new PosAccessRefusal(HttpStatus.FORBIDDEN,
					PosAccessRefusal.BADGE_EXPIRED, "This badge is past its date."));
		}
		return owner;
	}

	/** The badge's dates are the server's local time, as BadgeService reads them. */
	LocalDateTime now() {
		return LocalDateTime.now();
	}

	/**
	 * Counts the refusal on its address, writes its event and gives it back to be thrown; the refusal that blocks the
	 * address says so (blocked: true, minutes).
	 * @param tried whose login or badge it was; null when it is nobody's
	 */
	private PosAccessRefusal counted(String address, UserAccount host, String via, UserAccount tried,
			PosAccessRefusal refusal) {
		PosAccessTries.Run run = tries.refused(address);
		log.warn("POS access refused from {} on the POS of {} ({}): {} (refusal {} in a row)", address,
				host.getUsername(), via.toLowerCase(), refusal.getCode(), run.getCount());
		if (run.getBlockedUntil() == null) {
			events.refused(host, via, tried, refusal, run, 0, address);
			return refusal;
		}
		Instant at = tries.now();
		long minutes = run.minutesLeft(at);
		log.warn("POS access blocked from {} for {} minute(s) after {} refusals in a row", address, minutes,
				run.getCount());
		events.refused(host, via, tried, refusal, run, minutes, address);
		Object[] params = new Object[refusal.getParams().size() * 2 + 6];
		int i = 0;
		for (java.util.Map.Entry<String, Object> param : refusal.getParams().entrySet()) {
			params[i++] = param.getKey();
			params[i++] = param.getValue();
		}
		params[i++] = "blocked";
		params[i++] = Boolean.TRUE;
		params[i++] = "minutes";
		params[i++] = minutes;
		params[i++] = "seconds";
		params[i] = run.secondsLeft(at);
		return new PosAccessRefusal(refusal.getStatus(), refusal.getCode(), refusal.getMessage(), params);
	}

	/**
	 * A refusal that says the store does not open this way (a cashier's POS with the setting off, a badge where the
	 * password only is accepted): nothing was tried, so it is not counted; its event is written (no screen of ours
	 * sends such a call).
	 */
	private PosAccessRefusal notOpen(String address, UserAccount host, String via, PosAccessRefusal refusal) {
		log.warn("POS access refused from {} on the POS of {} ({}): {}", address, host.getUsername(), via.toLowerCase(),
				refusal.getCode());
		events.refused(host, via, null, refusal, null, 0, address);
		return refusal;
	}

	/**
	 * The POS machine's user. His account deleted since his login (the token still names him): a coded 403, not the
	 * authentication error Spring Security would turn into an answer of its own.
	 */
	private UserAccount host() {
		try {
			return currentUserProvider.getCurrentUser();
		} catch (UsernameNotFoundException e) {
			throw new PosAccessRefusal(HttpStatus.FORBIDDEN, PosAccessRefusal.HOST_UNKNOWN,
					"The user of this POS machine no longer exists: log in again.");
		}
	}

	/** The user's fields, as the login answers them; {@code token} null: none is given. */
	private static PosAccessAnswer answer(UserAccount user, String token) {
		PosAccessAnswer answer = new PosAccessAnswer();
		answer.setToken(token);
		answer.setUsername(user.getUsername());
		answer.setFullName(user.getFullName());
		AppRole role = user.getAppRole();
		if (role != null) {
			answer.setPermissions(role.getPermissions() != null ? new HashSet<>(role.getPermissions()) : new HashSet<>());
			answer.setAppRoleId(role.getId());
			answer.setAppRoleName(role.getName());
			answer.setAppRoleLabel(role.getLabel());
			answer.setIsPosRole(role.getIsPosRole());
		} else {
			answer.setPermissions(new HashSet<>());
		}
		return answer;
	}

	/** The rule of the login and of the front: the role's isPosRole flag; no role is no cashier. */
	private static boolean isCashier(UserAccount user) {
		return user.getAppRole() != null && Boolean.TRUE.equals(user.getAppRole().getIsPosRole());
	}

	private static boolean sameUser(UserAccount host, UserAccount entering) {
		return host == entering || (host.getId() != null && host.getId().equals(entering.getId()));
	}

	private static String roleLabel(AppRole role) {
		return role.getLabel() != null ? role.getLabel() : role.getName();
	}
}
