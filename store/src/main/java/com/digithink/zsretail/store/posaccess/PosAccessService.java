package com.digithink.zsretail.store.posaccess;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;

import org.springframework.beans.factory.annotation.Autowired;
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
import com.digithink.zsretail.core.security.FactoryPasswords;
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
	private final GeneralSetupService generalSetupService;
	private final PosAccessTries tries;
	private final PosAccessEvents events;
	/** 3.9.0: who he is, shared with the taking of a drawer ("passation de caisse"). */
	private final PosIdentification identification;
	private final JwtTokens tokens;

	public PosAccessService(CurrentUserProvider currentUserProvider, UserAccountRepository users,
			PasswordEncoder passwordEncoder, GeneralSetupService generalSetupService, PosAccessTries tries,
			PosAccessEvents events, JwtTokens tokens) {
		this.currentUserProvider = currentUserProvider;
		this.users = users;
		this.generalSetupService = generalSetupService;
		this.tries = tries;
		this.events = events;
		this.tokens = tokens;
		this.identification = new PosIdentification(users, passwordEncoder, LocalDateTime::now);
	}

	/** 3.12.0: the password given at the installation is not accepted here either. */
	@Autowired(required = false)
	void setFactoryPasswords(FactoryPasswords factoryPasswords) {
		identification.setFactoryPasswords(factoryPasswords);
	}

	/** 3.13.0: who the head office switched off (absent on a store that decides its own users). */
	@Autowired(required = false)
	void setSwitchOff(com.digithink.zsretail.store.storeuser.UserSwitchOff switchOff) {
		identification.setSwitchedOff(switchOff::refuses);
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
			throw PosIdentification.whileBlocked(block, at);
		}

		// From the right password or a valid badge on, what is said names nothing a stranger could not already see
		PosIdentification.Result found = byBadge ? identification.byBadge(badgeCode)
				: request.getUsername() == null || request.getUsername().trim().isEmpty()
						? identification.byPassword(host, password)
						: identification.byPassword(request.getUsername(), password);
		UserAccount entering = found.getUser();
		if (found.getRefusal() != null) {
			throw counted(address, host, via, entering, found.getRefusal());
		}
		if (isCashier(entering)) {
			throw counted(address, host, via, entering, new PosAccessRefusal(HttpStatus.FORBIDDEN,
					PosAccessRefusal.CASHIER_ROLE, "A cashier role has no access to the admin pages.", "role",
					roleLabel(entering.getAppRole())));
		}

		if (sameUser(host, entering)) {
			tries.succeeded(address);
			// by badge: it proves who he is, no more; he keeps the token he holds
			PosAccessAnswer answer = PosAccessAnswer.of(entering,
					byBadge ? null : tokens.login(issuer, entering).getToken());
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
		JwtTokens.Issued issued = tokens.visit(issuer, entering, host.getUsername(), via);
		PosAccessAnswer answer = PosAccessAnswer.of(entering, issued.getToken());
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
		JwtTokens.Visit visit = tokens.visitOf(authorization);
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
		return PosIdentification.counted(refusal, run, at);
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
