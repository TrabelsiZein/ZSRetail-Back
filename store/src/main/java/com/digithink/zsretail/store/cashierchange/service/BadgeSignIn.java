package com.digithink.zsretail.store.cashierchange.service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.repository.UserAccountRepository;
import com.digithink.zsretail.core.security.JwtTokens;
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
 * The token is a work day's (JwtTokens.workDay). It is the user's own, with their rights: that a responsible who signs in
 * with a badge stays on the till is the front's rule (its till mode), the admin pages ask "Gestion" again.
 */
@Service
@Log4j2
public class BadgeSignIn {

	private final CashierChangeSetting setting;
	private final SessionPosMachineService machines;
	private final BadgeSignInEvents events;
	private final PosAccessTries tries;
	private final PosIdentification identification;

	@Autowired
	public BadgeSignIn(CashierChangeSetting setting, SessionPosMachineService machines, BadgeSignInEvents events,
			UserAccountRepository users, PasswordEncoder passwordEncoder) {
		this(setting, machines, events, users, passwordEncoder, new PosAccessTries());
	}

	/** With the count of the refusals given: used by the tests. */
	BadgeSignIn(CashierChangeSetting setting, SessionPosMachineService machines, BadgeSignInEvents events,
			UserAccountRepository users, PasswordEncoder passwordEncoder, PosAccessTries tries) {
		this.setting = setting;
		this.machines = machines;
		this.events = events;
		this.tries = tries;
		this.identification = new PosIdentification(users, passwordEncoder, LocalDateTime::now);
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
	public PosAccessAnswer signIn(String badgeCode, String issuer, String address) {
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
		return PosAccessAnswer.of(user, JwtTokens.workDay(issuer, user.getUsername()).getToken());
	}

	private Optional<PosMachine> activeMachine(String address) {
		return machines.machineAt(address).filter(machine -> Boolean.TRUE.equals(machine.getActive()));
	}
}
