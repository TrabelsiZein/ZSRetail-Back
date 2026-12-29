package com.digithink.zsretail.store.cashierchange.service;

import java.time.Instant;
import java.time.LocalDateTime;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.repository.UserAccountRepository;
import com.digithink.zsretail.core.security.FactoryPasswords;
import com.digithink.zsretail.core.security.JwtTokens;
import com.digithink.zsretail.store.cashierchange.dto.DrawerTakeRequest;
import com.digithink.zsretail.store.cashierchange.dto.DrawerTaken;
import com.digithink.zsretail.store.posaccess.PosAccessAnswer;
import com.digithink.zsretail.store.posaccess.PosAccessEvents;
import com.digithink.zsretail.store.posaccess.PosAccessRefusal;
import com.digithink.zsretail.store.posaccess.PosAccessService;
import com.digithink.zsretail.store.posaccess.PosAccessTries;
import com.digithink.zsretail.store.posaccess.PosIdentification;
import com.digithink.zsretail.store.posmachine.DrawerRuleException;
import com.digithink.zsretail.store.posmachine.model.PosMachine;
import com.digithink.zsretail.store.posmachine.service.SessionPosMachineService;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.extern.log4j.Log4j2;

/**
 * 3.9.0, "passation de caisse" step 4a (docs/modules/cashier-change.md): a cashier takes the drawer of the POS machine
 * they stand at, as the first one or in the place of another. In this order:
 * <ol>
 * <li>the setting is on, the request comes from an active POS machine, its session is open, the body is well made;</li>
 * <li>the address is not blocked, then who comes, by badge or by login and password: the checks of "Gestion"
 * ({@link PosIdentification}), refused and counted the same way: five in a row block the address for five minutes. Its
 * own count ({@link PosAccessTries}): a block of one never closes the other;</li>
 * <li>the role has the cashier interface and the POS machine is not for other users only: refused, not counted (they are
 * who they say);</li>
 * <li>the drawer passes to them (DrawerHolders.take, in one transaction);</li>
 * <li>their own token, a sign-in like the login page's (JwtTokens.login): the tickets carry their name.</li>
 * </ol>
 * The token of the call is only asked to be somebody's: it may be the old cashier's, whose screen it is; a count sent
 * with the take is theirs only then, else who takes the drawer counts in their place (step 6, DrawerCounts).
 */
@Service
@Log4j2
public class DrawerTaking {

	static final String CASHIER_INTERFACE = "read:cashier-interface";

	/** 400: the login is asked here, the screen's own user is not the one who comes. */
	public static final String LOGIN_REQUIRED = "DRAWER_LOGIN_REQUIRED";
	/** 403, role: the role has no cashier interface. */
	public static final String ROLE_NOT_CASHIER = "DRAWER_ROLE_NOT_CASHIER";
	/** 403, cashier, posMachine: the POS machine is for other users only. */
	public static final String USER_NOT_ALLOWED = "DRAWER_USER_NOT_ALLOWED";
	/** 409, address: this PC is no active POS machine. */
	public static final String NO_POS_MACHINE = "DRAWER_NO_POS_MACHINE";

	private final SessionPosMachineService machines;
	private final DrawerHolders holders;
	private final DrawerEvents events;
	private final PosAccessTries tries;
	private final PosIdentification identification;
	private final JwtTokens tokens;

	@Autowired
	public DrawerTaking(SessionPosMachineService machines, DrawerHolders holders, DrawerEvents events,
			UserAccountRepository users, PasswordEncoder passwordEncoder, JwtTokens tokens) {
		this(machines, holders, events, users, passwordEncoder, tokens, new PosAccessTries());
	}

	/** With the count of the refusals given: used by the tests. */
	DrawerTaking(SessionPosMachineService machines, DrawerHolders holders, DrawerEvents events,
			UserAccountRepository users, PasswordEncoder passwordEncoder, JwtTokens tokens, PosAccessTries tries) {
		this.machines = machines;
		this.holders = holders;
		this.events = events;
		this.tries = tries;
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

	/** Who stands at this POS machine, identified and allowed to hold its drawer, and its open session. */
	@Getter
	@AllArgsConstructor
	static final class Comer {

		private final PosMachine machine;
		private final CashierSession session;
		private final UserAccount cashier;
		private final String via;
	}

	/**
	 * Who comes to the drawer of the POS machine of this address, steps 1 to 3 above: the take, and the drawer opened to
	 * count it before the take (DrawerCountOpening), with the same refusals, events and block.
	 */
	Comer identify(DrawerTakeRequest request, String address) {
		holders.requireOn();
		PosMachine machine = machines.machineAt(address).filter(m -> Boolean.TRUE.equals(m.getActive()))
				.orElseThrow(() -> noPosMachine(address));
		CashierSession session = machines.openSessionOn(machine.getId())
				.orElseThrow(() -> DrawerHolders.noSession(machine));

		String mode = request.getMode() == null ? "" : request.getMode().trim();
		boolean byBadge = PosAccessService.MODE_BADGE.equalsIgnoreCase(mode);
		String via = byBadge ? JwtTokens.VIA_BADGE : JwtTokens.VIA_PASSWORD;
		if (!byBadge && !PosAccessService.MODE_PASSWORD.equalsIgnoreCase(mode)) {
			throw bad(PosAccessRefusal.MODE_INVALID, "The mode must be PASSWORD or BADGE.", "mode", mode);
		}
		if (byBadge && blank(request.getBadgeCode())) {
			throw bad(PosAccessRefusal.BADGE_REQUIRED, "The badge is required.");
		}
		if (!byBadge && blank(request.getUsername())) {
			throw bad(LOGIN_REQUIRED, "The login is required.");
		}
		if (!byBadge && (request.getPassword() == null || request.getPassword().isEmpty())) {
			throw bad(PosAccessRefusal.PASSWORD_REQUIRED, "The password is required.");
		}

		PosAccessTries.Run block = tries.blocked(address);
		if (block != null) {
			Instant at = tries.now();
			events.refusedWhileBlocked(session, machine, via, block, block.minutesLeft(at), address);
			throw PosIdentification.whileBlocked(block, at);
		}
		PosIdentification.Result found = byBadge ? identification.byBadge(request.getBadgeCode().trim())
				: identification.byPassword(request.getUsername(), request.getPassword());
		UserAccount cashier = found.getUser();
		if (found.getRefusal() != null) {
			PosAccessTries.Run run = tries.refused(address);
			Instant at = tries.now();
			log.warn("Drawer of '{}' refused from {} ({}): {} (refusal {} in a row)", machine.getName(), address,
					via.toLowerCase(), found.getRefusal().getCode(), run.getCount());
			events.refused(session, machine, via, cashier, found.getRefusal().getCode(),
					PosAccessEvents.reason(found.getRefusal(), cashier), run, run.minutesLeft(at), address);
			throw PosIdentification.counted(found.getRefusal(), run, at);
		}

		PosAccessRefusal notForThem = notACashierHere(machines, machine, cashier);
		if (notForThem != null) { // they are who they say, the drawer is not for them: the event, no count
			log.info("Drawer of '{}' refused to {}: {}", machine.getName(), cashier.getUsername(), notForThem.getMessage());
			events.refused(session, machine, via, cashier, notForThem.getCode(), reason(notForThem, cashier), null, 0,
					address);
			throw notForThem;
		}
		return new Comer(machine, session, cashier, via);
	}

	/**
	 * @param screenUser the user of the call's token: a count in the body is theirs, when they hold the drawer
	 * @param issuer the request's URI (the token's issuer, as the login's)
	 * @throws DrawerRuleException 409: a rule of the drawer
	 * @throws PosAccessRefusal its own status: the body, the block, who comes, their role
	 * @throws com.digithink.zsretail.store.cashcount.CashCountRefusal 400: the notes and coins of the count; like the
	 *         count's own refusals, not a try refused (no event)
	 */
	public DrawerTaken take(DrawerTakeRequest request, UserAccount screenUser, String issuer, String address) {
		Comer comer = identify(request, address);
		PosMachine machine = comer.getMachine();
		CashierSession session = comer.getSession();
		UserAccount cashier = comer.getCashier();
		String via = comer.getVia();

		DrawerHolders.Taken taken;
		try {
			taken = holders.take(cashier, machine, request.getSessionId(), request.getHolderId(),
					new GivenCount(screenUser, request.getCountedCash(), request.isCountSkipped(), request.isHolderAbsent(),
							request.getCashCountDetail()));
		} catch (DrawerRuleException e) {
			log.info("Drawer of '{}' refused to {}: {}", machine.getName(), cashier.getUsername(), e.getMessage());
			if (DrawerCounts.refusedBy(e)) {
				throw e; // the count is asked in the window: not a try refused
			}
			events.refused(session, machine, via, cashier, e.getCode(), DrawerHolders.CHANGED.equals(e.getCode())
					? "la caisse a changé de main entre-temps" : "la session n'est plus ouverte", null, 0, address);
			throw e;
		}
		tries.succeeded(address);
		JwtTokens.Issued issued = tokens.login(issuer, cashier);
		log.info("Drawer of '{}' (session {}) {} by {} ({}){}", machine.getName(), taken.getSession().getSessionNumber(),
				taken.isChanged() ? "taken" : "already held", cashier.getUsername(), via.toLowerCase(),
				taken.getReleasedMachine() == null ? "" : ", the drawer of '" + taken.getReleasedMachine() + "' released");
		PosAccessAnswer login = PosAccessAnswer.of(cashier, issued.getToken());
		login.setSameUser(!taken.isChanged());
		DrawerTaken answer = new DrawerTaken();
		answer.setLogin(login);
		answer.setExpiresAt(issued.getExpiresAt().getTime());
		answer.setSessionId(taken.getSession().getId());
		answer.setSessionNumber(taken.getSession().getSessionNumber());
		answer.setPosMachineName(machine.getName());
		answer.setPreviousCashierName(taken.isChanged() ? SessionOpeners.name(taken.getBefore()) : null);
		answer.setReleasedPosMachineName(taken.getReleasedMachine());
		return answer;
	}

	/** The seconds left of this address's block, 0 when it is not blocked: a read, nothing is counted. */
	public long blockedSeconds(String address) {
		PosAccessTries.Run block = tries.blocked(address);
		return block == null ? 0 : block.secondsLeft(tries.now());
	}

	static DrawerRuleException noPosMachine(String address) {
		return new DrawerRuleException(NO_POS_MACHINE, "This PC (address " + address + ") is not an active POS machine:"
				+ " there is no drawer to take here.", "address", address);
	}

	/** Why this user, known, cannot hold the drawer of this POS machine: their role, its list of users; null: they can. */
	static PosAccessRefusal notACashierHere(SessionPosMachineService machines, PosMachine machine, UserAccount user) {
		if (!hasCashierInterface(user.getAppRole())) {
			String role = roleLabel(user.getAppRole());
			return new PosAccessRefusal(HttpStatus.FORBIDDEN, ROLE_NOT_CASHIER,
					"The role " + role + " has no access to the cashier interface.", "role", role);
		}
		if (!machines.userMayUse(machine, user)) {
			String who = SessionOpeners.name(user);
			return new PosAccessRefusal(HttpStatus.FORBIDDEN, USER_NOT_ALLOWED, who + " is not among the users of the POS"
					+ " machine '" + machine.getName() + "'.", "cashier", who, "posMachine", machine.getName());
		}
		return null;
	}

	/** The reason of {@link #notACashierHere} as the journal says it. */
	static String reason(PosAccessRefusal notACashierHere, UserAccount user) {
		String who = SessionOpeners.name(user);
		return ROLE_NOT_CASHIER.equals(notACashierHere.getCode())
				? "le rôle de " + who + " (" + roleLabel(user.getAppRole()) + ") n'a pas l'interface caissier"
				: who + " n'est pas parmi les utilisateurs de ce poste";
	}

	private static boolean hasCashierInterface(AppRole role) {
		return role != null && role.getPermissions() != null && role.getPermissions().contains(CASHIER_INTERFACE);
	}

	private static String roleLabel(AppRole role) {
		return role == null ? "—" : role.getLabel() != null ? role.getLabel() : role.getName();
	}

	private static PosAccessRefusal bad(String code, String message, Object... params) {
		return new PosAccessRefusal(HttpStatus.BAD_REQUEST, code, message, params);
	}

	private static boolean blank(String text) {
		return text == null || text.trim().isEmpty();
	}
}
