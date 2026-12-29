package com.digithink.zsretail.store.cashierchange.service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.repository.UserAccountRepository;
import com.digithink.zsretail.core.security.JwtTokens;
import com.digithink.zsretail.store.cashierchange.dto.BadgeSignedIn;
import com.digithink.zsretail.store.posaccess.PosAccessAnswer;
import com.digithink.zsretail.store.posaccess.PosAccessEvents;
import com.digithink.zsretail.store.posaccess.PosAccessRefusal;
import com.digithink.zsretail.store.posaccess.PosAccessTries;
import com.digithink.zsretail.store.posaccess.PosIdentification;
import com.digithink.zsretail.store.posmachine.DrawerRuleException;
import com.digithink.zsretail.store.posmachine.model.PosMachine;
import com.digithink.zsretail.store.posmachine.service.SessionPosMachineService;

import lombok.extern.log4j.Log4j2;

/**
 * 3.9.0, "passation de caisse" step 4b (docs/modules/cashier-change.md): a cashier signs in at the login page with their
 * badge. Only while the change of cashier is on, only at an active POS machine (a badge alone opens nothing from another
 * PC), only for who could take its drawer: a role with the cashier interface, a user of this POS machine. The badge is
 * checked as everywhere ({@link PosIdentification}) with the same refusals; five refusals in a row block the address for
 * five minutes, on a count of its own: neither the login by password, nor the drawer, nor "Gestion" is closed by it.
 * <p>
 * One scan: the session of this POS machine waits for a cashier, the sign-in takes its drawer too, as "Prendre la caisse"
 * would ({@link DrawerHolders#take}: the same rules, the same events). Held by somebody, or no session open: the sign-in
 * alone, and the till's screens of those cases. A drawer that cannot be taken never refuses the sign-in. Step 6: when the
 * cashier before could not count it, the drawer is not taken and the answer says whose count is due.
 * <p>
 * The token is a sign-in's, like the login page's (JwtTokens.login). It is the user's own, with their rights: that a responsible who signs in
 * with a badge stays on the till is the front's rule (its till mode), the admin pages ask "Gestion" again.
 */
@Service
@Log4j2
public class BadgeSignIn {

	private final CashierChangeSetting setting;
	private final SessionPosMachineService machines;
	private final DrawerHolders holders;
	private final BadgeSignInEvents events;
	private final PosAccessTries tries;
	private final PosIdentification identification;
	private final JwtTokens tokens;

	@Autowired
	public BadgeSignIn(CashierChangeSetting setting, SessionPosMachineService machines, DrawerHolders holders,
			BadgeSignInEvents events, UserAccountRepository users, PasswordEncoder passwordEncoder, JwtTokens tokens) {
		this(setting, machines, holders, events, users, passwordEncoder, tokens, new PosAccessTries());
	}

	/** With the count of the refusals given: used by the tests. */
	BadgeSignIn(CashierChangeSetting setting, SessionPosMachineService machines, DrawerHolders holders,
			BadgeSignInEvents events, UserAccountRepository users, PasswordEncoder passwordEncoder, JwtTokens tokens,
			PosAccessTries tries) {
		this.setting = setting;
		this.machines = machines;
		this.holders = holders;
		this.events = events;
		this.tries = tries;
		this.tokens = tokens;
		this.identification = new PosIdentification(users, passwordEncoder, LocalDateTime::now);
	}

	/** 3.13.0: who the head office switched off (absent on a store that decides its own users). */
	@org.springframework.beans.factory.annotation.Autowired(required = false)
	void setSwitchOff(com.digithink.zsretail.store.storeuser.UserSwitchOff switchOff) {
		identification.setSwitchedOff(switchOff::refuses);
	}

	/** This PC takes a badge at the login page: the change of cashier is on and it is an active POS machine. */
	public boolean offeredAt(String address) {
		return setting.badgeSignIn() && activeMachine(address).isPresent();
	}

	/** The seconds left of this address's block, 0 when it is not blocked: a read, nothing is counted. */
	public long blockedSeconds(String address) {
		PosAccessTries.Run block = tries.blocked(address);
		return block == null ? 0 : block.secondsLeft(tries.now());
	}

	/**
	 * @param issuer the request's URI (the token's issuer, as the login's)
	 * @throws DrawerRuleException 409: the setting is off, this PC is no active POS machine
	 * @throws PosAccessRefusal its own status: no badge, the block, the badge, the role
	 */
	public BadgeSignedIn signIn(String badgeCode, String issuer, String address) {
		if (!setting.badgeSignIn()) {
			throw DrawerHolders.off();
		}
		PosMachine machine = activeMachine(address).orElseThrow(() -> DrawerTaking.noPosMachine(address));
		if (badgeCode == null || badgeCode.trim().isEmpty()) {
			throw new PosAccessRefusal(HttpStatus.BAD_REQUEST, PosAccessRefusal.BADGE_REQUIRED, "The badge is required.");
		}
		PosAccessTries.Run block = tries.blocked(address);
		if (block != null) {
			Instant at = tries.now();
			events.refusedWhileBlocked(machine, block, block.minutesLeft(at), address);
			throw PosIdentification.whileBlocked(block, at);
		}
		PosIdentification.Result found = identification.byBadge(badgeCode.trim());
		UserAccount user = found.getUser();
		if (found.getRefusal() != null) {
			PosAccessTries.Run run = tries.refused(address);
			Instant at = tries.now();
			log.warn("Badge sign-in refused from {} ('{}'): {} (refusal {} in a row)", address, machine.getName(),
					found.getRefusal().getCode(), run.getCount());
			events.refused(machine, user, found.getRefusal().getCode(), PosAccessEvents.reason(found.getRefusal(), user), run,
					run.minutesLeft(at), address);
			throw PosIdentification.counted(found.getRefusal(), run, at);
		}
		PosAccessRefusal notForThem = DrawerTaking.notACashierHere(machines, machine, user);
		if (notForThem != null) { // they are who they say: said, not counted
			log.info("Badge sign-in refused to {} on '{}': {}", user.getUsername(), machine.getName(),
					notForThem.getMessage());
			events.refused(machine, user, notForThem.getCode(), DrawerTaking.reason(notForThem, user), null, 0, address);
			throw notForThem;
		}
		tries.succeeded(address);
		log.info("Badge sign-in of {} on '{}' ({})", user.getUsername(), machine.getName(), address);
		events.signedIn(machine, user, address);
		return withWaitingDrawer(user, machine,
				PosAccessAnswer.of(user, tokens.login(issuer, user).getToken()));
	}

	/** The sign-in, with the drawer of this POS machine when its session waits for a cashier, or the count due for it. */
	private BadgeSignedIn withWaitingDrawer(UserAccount user, PosMachine machine, PosAccessAnswer login) {
		CashierSession session = null;
		try {
			session = machines.openSessionOn(machine.getId()).orElse(null);
			if (session == null || session.getCashier() != null) {
				return new BadgeSignedIn(login, null, null);
			}
			DrawerHolders.Taken taken = holders.take(user, machine, session.getId(), null, GivenCount.NONE);
			CashierSession held = taken.getSession();
			log.info("Drawer of '{}' (session {}) taken by {} at the badge sign-in{}", machine.getName(),
					held.getSessionNumber(), user.getUsername(), taken.getReleasedMachine() == null ? ""
							: ", the drawer of '" + taken.getReleasedMachine() + "' released");
			return new BadgeSignedIn(login, new BadgeSignedIn.Drawer(held.getId(), held.getSessionNumber(),
					machine.getName(), taken.getReleasedMachine()), null);
		} catch (DrawerRuleException e) { // somebody else was quicker, or the session was closed: the till says it
			log.info("Drawer of '{}' not taken at the badge sign-in of {}: {}", machine.getName(), user.getUsername(),
					e.getMessage());
			if (DrawerCounts.DUE.equals(e.getCode())) {
				return new BadgeSignedIn(login, null, new BadgeSignedIn.CountDue(session.getId(), session.getSessionNumber(),
						machine.getName(), String.valueOf(e.getParams().get("cashier")),
						Boolean.TRUE.equals(e.getParams().get("skippable"))));
			}
		} catch (RuntimeException e) { // they are signed in all the same: the waiting page offers the drawer
			log.warn("Drawer of '{}' not taken at the badge sign-in of {}", machine.getName(), user.getUsername(), e);
		}
		return new BadgeSignedIn(login, null, null);
	}

	private Optional<PosMachine> activeMachine(String address) {
		return machines.machineAt(address).filter(machine -> Boolean.TRUE.equals(machine.getActive()));
	}
}
