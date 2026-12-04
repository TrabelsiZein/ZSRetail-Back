package com.digithink.zsretail.store.posaccess;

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
 * 3.6.0, "Gestion" from a POS machine (docs/modules/pos-management-access.md): the rules of POST /pos-access, password
 * mode (step B2). The call is made with the token of the POS machine's user, the host; the server decides what the
 * access is:
 * <ol>
 * <li>a host with a cashier role while POS_MANAGEMENT_FOR_CASHIERS is not true: refused before anything is checked;</li>
 * <li>the mode and the password are there;</li>
 * <li>who enters: the login given, or the host when none is given; a login that is nobody's and a wrong password get
 * the same answer;</li>
 * <li>only after the right password: a deactivated account, then a cashier role (the host himself included: a cashier
 * has no admin pages) are refused;</li>
 * <li>who enters is the host: the "Retour à l'administration" of before, a login's token and ADMIN_RETURN_VERIFIED;</li>
 * <li>someone else: a visit, when he has a role; a visit token (JwtTokens.visit: the visitor as subject, the claims
 * visit, host, via; four hours), the host's own login untouched.</li>
 * </ol>
 * The events: a refused password or a deactivated account is a LOGIN_REFUSED "(retour à l'administration)", counted with
 * the login's refusals; the visit's own events (started, ended, refused) come with step B4.
 */
@Service
@Log4j2
public class PosAccessService {

	public static final String MODE_PASSWORD = "PASSWORD";

	private final CurrentUserProvider currentUserProvider;
	private final UserAccountRepository users;
	private final PasswordEncoder passwordEncoder;
	private final GeneralSetupService generalSetupService;
	/** A hash no password matches: a login that is nobody's costs the time of a real check. */
	private final String nobodysHash;

	private AccessEvents accessEvents;

	public PosAccessService(CurrentUserProvider currentUserProvider, UserAccountRepository users,
			PasswordEncoder passwordEncoder, GeneralSetupService generalSetupService) {
		this.currentUserProvider = currentUserProvider;
		this.users = users;
		this.passwordEncoder = passwordEncoder;
		this.generalSetupService = generalSetupService;
		this.nobodysHash = passwordEncoder.encode("pos-access:" + System.nanoTime());
	}

	/** The event log's writer (absent: no event, the answers are the same). */
	@Autowired(required = false)
	void setAccessEvents(AccessEvents accessEvents) {
		this.accessEvents = accessEvents;
	}

	/**
	 * @param issuer the request's URI (the token's issuer, as the login's)
	 * @param address the request's address, for the events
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
		if (!MODE_PASSWORD.equalsIgnoreCase(mode)) {
			throw new PosAccessRefusal(HttpStatus.BAD_REQUEST, PosAccessRefusal.MODE_INVALID,
					"The access mode must be " + MODE_PASSWORD + ".", "mode", mode);
		}
		String password = request.getPassword();
		if (password == null || password.isEmpty()) {
			throw new PosAccessRefusal(HttpStatus.BAD_REQUEST, PosAccessRefusal.PASSWORD_REQUIRED,
					"The password is required.");
		}

		String typedLogin = request.getUsername() == null ? "" : request.getUsername().trim();
		UserAccount entering = typedLogin.isEmpty() ? host : users.findByUsername(typedLogin).orElse(null);
		boolean hasPassword = entering != null && entering.getPassword() != null;
		// always one check, so that a login that is nobody's is not answered faster than a wrong password
		boolean matches = passwordEncoder.matches(password, hasPassword ? entering.getPassword() : nobodysHash);
		if (!hasPassword || !matches) {
			refusedEvent(typedLogin.isEmpty() ? host.getUsername() : typedLogin,
					new BadCredentialsException("Bad credentials"), address);
			throw new PosAccessRefusal(HttpStatus.FORBIDDEN, PosAccessRefusal.WRONG_CREDENTIALS,
					"Incorrect login or password.");
		}

		// From here the password is the user's: what is said names nothing a stranger could not already see
		if (!Boolean.TRUE.equals(entering.getActive())) {
			refusedEvent(entering.getUsername(), new DisabledException("User is disabled"), address);
			throw new PosAccessRefusal(HttpStatus.FORBIDDEN, PosAccessRefusal.ACCOUNT_INACTIVE,
					"This account is deactivated.");
		}
		if (isCashier(entering)) {
			throw new PosAccessRefusal(HttpStatus.FORBIDDEN, PosAccessRefusal.CASHIER_ROLE,
					"A cashier role has no access to the admin pages.", "role", roleLabel(entering.getAppRole()));
		}

		if (sameUser(host, entering)) {
			verifiedEvent(entering, address);
			PosAccessAnswer answer = answer(entering, JwtTokens.login(issuer, entering.getUsername()).getToken());
			answer.setSameUser(true);
			return answer;
		}

		if (entering.getAppRole() == null) {
			throw new PosAccessRefusal(HttpStatus.FORBIDDEN, PosAccessRefusal.NO_ROLE,
					"This account has no role: it has no page to open.");
		}
		JwtTokens.Issued issued = JwtTokens.visit(issuer, entering.getUsername(), host.getUsername(),
				JwtTokens.VIA_PASSWORD);
		PosAccessAnswer answer = answer(entering, issued.getToken());
		answer.setSameUser(false);
		PosAccessAnswer.Visit visit = new PosAccessAnswer.Visit();
		visit.setHost(host.getUsername());
		visit.setVia(JwtTokens.VIA_PASSWORD);
		visit.setExpiresAt(issued.getExpiresAt().getTime());
		visit.setIdleMinutes(settings.getIdleMinutes());
		answer.setVisit(visit);
		log.info("POS access: {} visits the admin pages from the POS of {} (password), until {}", entering.getUsername(),
				host.getUsername(), issued.getExpiresAt());
		return answer;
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

	/** The user's fields, as the login answers them. */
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

	/** The refusal's event; never the reason of another answer than the refusal. */
	private void refusedEvent(String login, Exception failure, String address) {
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
