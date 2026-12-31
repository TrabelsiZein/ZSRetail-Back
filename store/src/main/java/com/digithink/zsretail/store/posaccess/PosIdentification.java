package com.digithink.zsretail.store.posaccess;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.repository.UserAccountRepository;
import com.digithink.zsretail.core.security.FactoryPasswords;
import com.digithink.zsretail.core.service.BadgeService;

/**
 * Who a person at a POS machine is, by password or by badge: the checks of POST /pos-access (3.6.0, "Gestion"), shared
 * since 3.9.0 with the taking of a drawer ("passation de caisse"). It looks, it counts nothing and writes no event: the
 * caller does, with its own {@link PosAccessTries}. The password and the badge's code are never logged.
 */
public final class PosIdentification {

	/** Who was tried (null: the login or the badge is nobody's) and why he is refused (null: he is who he says). */
	public static final class Result {

		private final UserAccount user;
		private final PosAccessRefusal refusal;

		private Result(UserAccount user, PosAccessRefusal refusal) {
			this.user = user;
			this.refusal = refusal;
		}

		public UserAccount getUser() {
			return user;
		}

		public PosAccessRefusal getRefusal() {
			return refusal;
		}
	}

	private final UserAccountRepository users;
	private final PasswordEncoder passwordEncoder;
	/** The badge's dates are the server's local time, as BadgeService reads them. */
	private final Supplier<LocalDateTime> clock;
	/** A hash no password matches: a login that is nobody's costs the time of a real check. */
	private final String nobodysHash;

	/** 3.12.0: who must choose their own password first (null, by hand in a test: nobody). */
	private FactoryPasswords factoryPasswords;

	public void setFactoryPasswords(FactoryPasswords factoryPasswords) {
		this.factoryPasswords = factoryPasswords;
	}

	/** 3.13.0: who the head office switched off, their session closed since: as inactive (null: a store that decides itself). */
	private java.util.function.Predicate<UserAccount> switchedOff;

	public void setSwitchedOff(java.util.function.Predicate<UserAccount> switchedOff) {
		this.switchedOff = switchedOff;
	}

	public PosIdentification(UserAccountRepository users, PasswordEncoder passwordEncoder, Supplier<LocalDateTime> clock) {
		this.users = users;
		this.passwordEncoder = passwordEncoder;
		this.clock = clock;
		this.nobodysHash = passwordEncoder.encode("pos-access:" + System.nanoTime());
	}

	/** By the login typed and the password; a login that is nobody's and a wrong password are one refusal. */
	public Result byPassword(String login, String password) {
		return byPassword(login == null ? null : users.findByUsername(login.trim()).orElse(null), password);
	}

	/** By the password of this user (null: the login is nobody's). */
	public Result byPassword(UserAccount entering, String password) {
		boolean hasPassword = entering != null && entering.getPassword() != null;
		// always one check, so that a login that is nobody's is not answered faster than a wrong password
		boolean matches = passwordEncoder.matches(password, hasPassword ? entering.getPassword() : nobodysHash);
		if (!hasPassword || !matches) {
			return new Result(entering, forbidden(PosAccessRefusal.WRONG_CREDENTIALS, "Incorrect login or password."));
		}
		if (factoryPasswords != null && Boolean.TRUE.equals(entering.getActive()) && factoryPasswords.mustChange(entering, password)) {
			return new Result(entering, forbidden(FactoryPasswords.CHANGE_REQUIRED, FactoryPasswords.CHANGE_REQUIRED_TEXT));
		}
		return checked(entering);
	}

	/** Whose badge it is: known, not revoked, not past its date (the rules of a badge scan at the till, BadgeService). */
	public Result byBadge(String badgeCode) {
		UserAccount owner = users.findByBadgeCode(BadgeService.trimmed(badgeCode)).orElse(null);
		if (owner == null) {
			return new Result(null, forbidden(PosAccessRefusal.BADGE_UNKNOWN, "This badge is not known."));
		}
		if (Boolean.TRUE.equals(owner.getBadgeRevoked())) {
			return new Result(owner, forbidden(PosAccessRefusal.BADGE_REVOKED, "This badge was revoked."));
		}
		if (owner.getBadgeExpirationDate() != null && clock.get().isAfter(owner.getBadgeExpirationDate())) {
			return new Result(owner, forbidden(PosAccessRefusal.BADGE_EXPIRED, "This badge is past its date."));
		}
		return checked(owner);
	}

	/** The password or the badge is his: what is said now names nothing a stranger could not already see. */
	private Result checked(UserAccount user) {
		return new Result(user, Boolean.TRUE.equals(user.getActive()) && (switchedOff == null || !switchedOff.test(user)) ? null
				: forbidden(PosAccessRefusal.ACCOUNT_INACTIVE, "This account is deactivated."));
	}

	private static PosAccessRefusal forbidden(String code, String message) {
		return new PosAccessRefusal(HttpStatus.FORBIDDEN, code, message);
	}

	/** The refusal of a call made while its address is blocked (429, the minutes and the seconds left). */
	public static PosAccessRefusal whileBlocked(PosAccessTries.Run block, Instant at) {
		long minutes = block.minutesLeft(at);
		return new PosAccessRefusal(HttpStatus.TOO_MANY_REQUESTS, PosAccessRefusal.BLOCKED,
				"Too many refusals from this POS: the access is blocked for " + minutes + " minute(s).", "minutes", minutes,
				"seconds", block.secondsLeft(at));
	}

	/** The refusal as it is answered: itself, or, when it is the one that blocks the address, with blocked: true and the time. */
	public static PosAccessRefusal counted(PosAccessRefusal refusal, PosAccessTries.Run run, Instant at) {
		if (run.getBlockedUntil() == null) {
			return refusal;
		}
		List<Object> params = new ArrayList<>();
		for (Map.Entry<String, Object> param : refusal.getParams().entrySet()) {
			params.add(param.getKey());
			params.add(param.getValue());
		}
		params.add("blocked");
		params.add(Boolean.TRUE);
		params.add("minutes");
		params.add(run.minutesLeft(at));
		params.add("seconds");
		params.add(run.secondsLeft(at));
		return new PosAccessRefusal(refusal.getStatus(), refusal.getCode(), refusal.getMessage(), params.toArray());
	}
}
