package com.digithink.zsretail.store.posaccess;

import java.time.LocalDateTime;
import java.util.HashSet;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.dto.PosManagementConfigDTO;
import com.digithink.zsretail.core.eventlog.service.AccessEvents;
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
 * password (step B2) or by badge (step B3). The call is made with the token of the POS machine's user, the host; the
 * server decides what the access is:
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
 * visit, host, via; four hours), the host's own login untouched.</li>
 * </ol>
 * Every refusal from point 4 on is counted, and an access given ends the count. The events: a refused password or a
 * deactivated account is a LOGIN_REFUSED "(retour à l'administration)"; the visit's own events (started, ended,
 * refused, blocked) come with step B4, until then a refusal by badge and a block leave a server log line.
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
	/** A hash no password matches: a login that is nobody's costs the time of a real check. */
	private final String nobodysHash;

	private AccessEvents accessEvents;

	public PosAccessService(CurrentUserProvider currentUserProvider, UserAccountRepository users,
			PasswordEncoder passwordEncoder, GeneralSetupService generalSetupService, PosAccessTries tries) {
		this.currentUserProvider = currentUserProvider;
		this.users = users;
		this.passwordEncoder = passwordEncoder;
		this.generalSetupService = generalSetupService;
		this.tries = tries;
		this.nobodysHash = passwordEncoder.encode("pos-access:" + System.nanoTime());
	}

	/** The event log's writer (absent: no event, the answers are the same). */
	@Autowired(required = false)
	void setAccessEvents(AccessEvents accessEvents) {
		this.accessEvents = accessEvents;
	}

	/**
	 * @param issuer the request's URI (the token's issuer, as the login's)
	 * @param address the request's address: the POS machine, for the tries and the events
	 * @throws PosAccessRefusal the access is refused
	 */
	public PosAccessAnswer open(PosAccessRequest request, String issuer, String address) {
		UserAccount host = host();
		PosManagementConfigDTO settings = PosManagementSettings.read(generalSetupService::findValueByCode);

		if (isCashier(host) && !settings.isForCashiers()) {
			throw new PosAccessRefusal(HttpStatus.FORBIDDEN, PosAccessRefusal.OFF_FOR_CASHIERS,
					"The access to the admin pages from a cashier's POS is off on this store.");
		}
		String mode = request == null || request.getMode() == null ? "" : request.getMode().trim();
		boolean byBadge = MODE_BADGE.equalsIgnoreCase(mode);
		if (!byBadge && !MODE_PASSWORD.equalsIgnoreCase(mode)) {
			throw new PosAccessRefusal(HttpStatus.BAD_REQUEST, PosAccessRefusal.MODE_INVALID,
					"The access mode must be " + MODE_PASSWORD + " or " + MODE_BADGE + ".", "mode", mode);
		}
		if (byBadge && !settings.isBadge()) {
			throw new PosAccessRefusal(HttpStatus.FORBIDDEN, PosAccessRefusal.BADGE_NOT_ACCEPTED,
					"This store accepts the password only: a badge does not open the admin pages.");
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
			long minutes = block.minutesLeft(tries.now());
			log.warn("POS access refused from {} on the POS of {}: blocked for {} more minute(s)", address,
					host.getUsername(), minutes);
			throw new PosAccessRefusal(HttpStatus.TOO_MANY_REQUESTS, PosAccessRefusal.BLOCKED,
					"Too many refusals from this POS: the access is blocked for " + minutes + " minute(s).", "minutes",
					minutes);
		}

		String via = byBadge ? JwtTokens.VIA_BADGE : JwtTokens.VIA_PASSWORD;
		UserAccount entering = byBadge ? byBadge(badgeCode, host, address)
				: byPassword(request.getUsername(), password, host, address);

		// From here the password or the badge is the user's: what is said names nothing a stranger could not already see
		if (!Boolean.TRUE.equals(entering.getActive())) {
			if (!byBadge) {
				refusedLoginEvent(entering.getUsername(), new DisabledException("User is disabled"), address);
			}
			throw counted(address, host, via, new PosAccessRefusal(HttpStatus.FORBIDDEN,
					PosAccessRefusal.ACCOUNT_INACTIVE, "This account is deactivated."));
		}
		if (isCashier(entering)) {
			throw counted(address, host, via, new PosAccessRefusal(HttpStatus.FORBIDDEN, PosAccessRefusal.CASHIER_ROLE,
					"A cashier role has no access to the admin pages.", "role", roleLabel(entering.getAppRole())));
		}

		if (sameUser(host, entering)) {
			tries.succeeded(address);
			PosAccessAnswer answer;
			if (byBadge) {
				// his badge proves who he is, no more: he keeps the token he holds
				answer = answer(entering, null);
				log.info("POS access: {} returns to the admin pages from his own POS (badge)", entering.getUsername());
			} else {
				verifiedEvent(entering, address);
				answer = answer(entering, JwtTokens.login(issuer, entering.getUsername()).getToken());
			}
			answer.setSameUser(true);
			return answer;
		}

		if (entering.getAppRole() == null) {
			throw counted(address, host, via, new PosAccessRefusal(HttpStatus.FORBIDDEN, PosAccessRefusal.NO_ROLE,
					"This account has no role: it has no page to open."));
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
		return answer;
	}

	/** Who the login and the password are; a login that is nobody's and a wrong password are one refusal. */
	private UserAccount byPassword(String username, String password, UserAccount host, String address) {
		String typedLogin = username == null ? "" : username.trim();
		UserAccount entering = typedLogin.isEmpty() ? host : users.findByUsername(typedLogin).orElse(null);
		boolean hasPassword = entering != null && entering.getPassword() != null;
		// always one check, so that a login that is nobody's is not answered faster than a wrong password
		boolean matches = passwordEncoder.matches(password, hasPassword ? entering.getPassword() : nobodysHash);
		if (!hasPassword || !matches) {
			refusedLoginEvent(typedLogin.isEmpty() ? host.getUsername() : typedLogin,
					new BadCredentialsException("Bad credentials"), address);
			throw counted(address, host, JwtTokens.VIA_PASSWORD, new PosAccessRefusal(HttpStatus.FORBIDDEN,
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
			throw counted(address, host, JwtTokens.VIA_BADGE, new PosAccessRefusal(HttpStatus.FORBIDDEN,
					PosAccessRefusal.BADGE_UNKNOWN, "This badge is not known."));
		}
		if (Boolean.TRUE.equals(owner.getBadgeRevoked())) {
			throw counted(address, host, JwtTokens.VIA_BADGE, new PosAccessRefusal(HttpStatus.FORBIDDEN,
					PosAccessRefusal.BADGE_REVOKED, "This badge was revoked."));
		}
		if (owner.getBadgeExpirationDate() != null && now().isAfter(owner.getBadgeExpirationDate())) {
			throw counted(address, host, JwtTokens.VIA_BADGE, new PosAccessRefusal(HttpStatus.FORBIDDEN,
					PosAccessRefusal.BADGE_EXPIRED, "This badge is past its date."));
		}
		return owner;
	}

	/** The badge's dates are the server's local time, as BadgeService reads them. */
	LocalDateTime now() {
		return LocalDateTime.now();
	}

	/**
	 * Counts the refusal on its address and gives it back to be thrown; the refusal that blocks the address says so
	 * (blocked: true, minutes).
	 */
	private PosAccessRefusal counted(String address, UserAccount host, String via, PosAccessRefusal refusal) {
		PosAccessTries.Run run = tries.refused(address);
		log.warn("POS access refused from {} on the POS of {} ({}): {} (refusal {} in a row)", address,
				host.getUsername(), via.toLowerCase(), refusal.getCode(), run.getCount());
		if (run.getBlockedUntil() == null) {
			return refusal;
		}
		long minutes = run.minutesLeft(tries.now());
		log.warn("POS access blocked from {} for {} minute(s) after {} refusals in a row", address, minutes,
				run.getCount());
		Object[] params = new Object[refusal.getParams().size() * 2 + 4];
		int i = 0;
		for (java.util.Map.Entry<String, Object> param : refusal.getParams().entrySet()) {
			params[i++] = param.getKey();
			params[i++] = param.getValue();
		}
		params[i++] = "blocked";
		params[i++] = Boolean.TRUE;
		params[i++] = "minutes";
		params[i] = minutes;
		return new PosAccessRefusal(refusal.getStatus(), refusal.getCode(), refusal.getMessage(), params);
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

	/** ADMIN_RETURN_VERIFIED, as the login request marked TILL_ADMIN_RETURN wrote it before 3.6.0. */
	private void verifiedEvent(UserAccount user, String address) {
		if (accessEvents == null) {
			return;
		}
		try {
			accessEvents.loginOk(user, address, AccessEvents.TILL_ADMIN_RETURN);
		} catch (RuntimeException e) {
			log.warn("PosAccessService: event not written ({})", e.toString());
		}
	}

	/** A password refusal's event; it never changes the answer. */
	private void refusedLoginEvent(String login, Exception failure, String address) {
		if (accessEvents == null) {
			return;
		}
		try {
			accessEvents.loginRefused(login, failure, address, AccessEvents.TILL_ADMIN_RETURN);
		} catch (RuntimeException e) {
			log.warn("PosAccessService: refusal event not written ({})", e.toString());
		}
	}
}
