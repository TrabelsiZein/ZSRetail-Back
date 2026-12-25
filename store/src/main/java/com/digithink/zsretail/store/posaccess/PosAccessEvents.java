package com.digithink.zsretail.store.posaccess;

import java.util.Optional;
import java.util.function.Function;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.eventlog.EventCode;
import com.digithink.zsretail.core.eventlog.service.AccessEvents;
import com.digithink.zsretail.core.eventlog.service.EventLog;
import com.digithink.zsretail.core.eventlog.service.NewEvent;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.security.FactoryPasswords;
import com.digithink.zsretail.core.security.JwtTokens;

import lombok.extern.log4j.Log4j2;

/**
 * 3.6.0, "Gestion" from a POS machine, step B4: the events of POST /pos-access and POST /pos-access/end, in sentences a
 * store owner reads (docs/modules/pos-management-access.md, "Events"). Like AccessEvents: off, nothing is made, not even
 * a lookup; a mistake is one WARN and the answer is the same; every event is written at once (no transaction to wait).
 * <ul>
 * <li>ADMIN_RETURN_VERIFIED (Step): the POS machine's own user proved who he is, by password or by badge.</li>
 * <li>POS_VISIT_STARTED (Notable), POS_VISIT_ENDED (Step): a visit; the user is the visitor, the session is the POS
 * machine's user's (the cashier's open session, when he has one).</li>
 * <li>POS_ACCESS_REFUSED (Notable): one per refusal; the refusals of one run from one address share a group. The
 * refusal that blocks the address and each call refused while it is blocked: POS_ACCESS_BLOCKED (Alert), same group,
 * the run's count in the amount.</li>
 * </ul>
 * Never written: the password, the login typed when it is nobody's (it may be a password typed in the wrong field), a
 * badge's code. A refusal names a user only when the login or the badge is his.
 */
@Component
@Log4j2
public class PosAccessEvents {

	/** What a refusal whose badge is nobody's shows in place of a user. */
	public static final String UNKNOWN_BADGE = "Badge inconnu";

	/** What a call refused while the address is blocked shows in place of a user: nobody was looked up. */
	public static final String NOT_LOOKED_UP = "Accès bloqué";

	public static final String END_MANUAL = "MANUAL";
	public static final String END_IDLE = "IDLE";
	public static final String END_EXPIRED = "EXPIRED";
	public static final String END_REOPENED = "REOPENED";
	public static final String END_UNKNOWN = "UNKNOWN";

	private final EventLog eventLog;
	private final Function<UserAccount, Optional<CashierSession>> openSessionOf;

	@Autowired
	public PosAccessEvents(EventLog eventLog, CashierSessionRepository sessions) {
		this(eventLog, user -> sessions.findByCashierAndStatus(user, SessionStatus.OPENED));
	}

	/** With the lookup given: used by the tests. */
	PosAccessEvents(EventLog eventLog, Function<UserAccount, Optional<CashierSession>> openSessionOf) {
		this.eventLog = eventLog;
		this.openSessionOf = openSessionOf;
	}

	/** The POS machine's own user went back to his admin pages: his password or his badge was right. */
	public void sameUser(UserAccount host, String via, String address) {
		run("ADMIN_RETURN_VERIFIED", () -> {
			NewEvent event = NewEvent.of(EventCode.ADMIN_RETURN_VERIFIED).subject(host.getId(), host.getUsername())
					.user(host).from(address).details(AccessEvents.sentence("Accès à la gestion — " + proof(via)
							+ " vérifié pour " + AccessEvents.who(host) + from(address)));
			if (badge(via)) {
				event.badgeOwner(host);
			}
			eventLog.writeNow(event);
		});
	}

	/** A visit starts: the visitor enters the admin pages from the host's POS machine. */
	public void visitStarted(UserAccount visitor, UserAccount host, String via, String address) {
		run("POS_VISIT_STARTED", () -> {
			NewEvent event = NewEvent.of(EventCode.POS_VISIT_STARTED).subject(visitor.getId(), visitor.getUsername())
					.user(visitor).from(address).change(null, via);
			CashierSession session = sessionOf(host, event);
			if (badge(via)) {
				event.badgeOwner(visitor);
			}
			eventLog.writeNow(event.details(AccessEvents.sentence("Visite de gestion : " + AccessEvents.who(visitor)
					+ role(visitor) + " entre par " + (badge(via) ? "badge" : "mot de passe") + " sur le poste de "
					+ AccessEvents.who(host) + session(session) + from(address))));
		});
	}

	/**
	 * A visit ends, the POS goes back to its user.
	 * @param host the POS machine's user as the visit token names him; null when his account is gone ({@code hostLogin}
	 * then names him)
	 * @param reason END_MANUAL, END_IDLE, END_EXPIRED, END_REOPENED; anything else is END_UNKNOWN
	 * @param minutes how long the visit lasted; null when the token does not say when it started
	 */
	public void visitEnded(UserAccount visitor, UserAccount host, String hostLogin, String via, String reason,
			Long minutes, String address) {
		run("POS_VISIT_ENDED", () -> {
			String known = endReason(reason);
			NewEvent event = NewEvent.of(EventCode.POS_VISIT_ENDED).subject(visitor.getId(), visitor.getUsername())
					.user(visitor).from(address).change(null, known);
			if (host != null) {
				sessionOf(host, event);
			}
			String of = host != null ? AccessEvents.who(host) : hostLogin != null ? hostLogin : "—";
			eventLog.writeNow(event.details(AccessEvents.sentence("Fin de la visite de gestion de "
					+ AccessEvents.who(visitor) + " sur le poste de " + of + " : " + endText(known)
					+ (minutes != null ? ", après " + minutes + " min" : "") + from(address))));
		});
	}

	/**
	 * POST /pos-access refused.
	 * @param tried whose login or badge it was; null when it is nobody's, or when nothing was looked at
	 * @param run the run of refusals this one was counted in (blocked from its 5th: the event is then the Alert); null
	 * for a refusal that is not counted (a cashier's POS with the button off, a badge body where the password only is
	 * accepted)
	 */
	public void refused(UserAccount host, String via, UserAccount tried, PosAccessRefusal refusal,
			PosAccessTries.Run run, long minutesBlocked, String address) {
		boolean blocks = run != null && run.getBlockedUntil() != null;
		run(blocks ? "POS_ACCESS_BLOCKED" : "POS_ACCESS_REFUSED", () -> {
			NewEvent event = NewEvent.of(blocks ? EventCode.POS_ACCESS_BLOCKED : EventCode.POS_ACCESS_REFUSED)
					.from(address).change(null, refusal.getCode());
			sessionOf(host, event);
			if (tried != null) {
				event.subject(tried.getId(), tried.getUsername()).user(tried);
				if (badge(via)) {
					event.badgeOwner(tried);
				}
			} else {
				event.subject(null, unknown(refusal.getCode(), host)).user(null, null, null, null);
			}
			String text = "Accès à la gestion refusé sur le poste de " + AccessEvents.who(host) + " (par "
					+ (badge(via) ? "badge" : "mot de passe") + ") : " + reason(refusal, tried) + from(address) + ".";
			if (run != null) {
				event.group(run.groupKey());
				if (run.getCount() > 1) {
					text += " " + run.getCount() + "e refus de suite depuis ce poste"
							+ (blocks ? " : accès bloqué " + minutesBlocked + " min." : ".");
				}
				if (blocks) {
					event.amount((double) run.getCount());
				}
			}
			eventLog.writeNow(event.details(text));
		});
	}

	/** A call refused because its address is blocked: nothing was looked at, nobody is named. */
	public void refusedWhileBlocked(UserAccount host, String via, PosAccessTries.Run run, long minutesLeft,
			String address) {
		run("POS_ACCESS_BLOCKED", () -> {
			NewEvent event = NewEvent.of(EventCode.POS_ACCESS_BLOCKED).from(address)
					.change(null, PosAccessRefusal.BLOCKED).subject(null, NOT_LOOKED_UP).user(null, null, null, null)
					.group(run.groupKey()).amount((double) run.getCount());
			sessionOf(host, event);
			eventLog.writeNow(event.details("Accès à la gestion refusé sur le poste de " + AccessEvents.who(host)
					+ " (par " + (badge(via) ? "badge" : "mot de passe") + ") : accès bloqué encore " + minutesLeft
					+ " min après " + run.getCount() + " refus de suite" + from(address) + "."));
		});
	}

	// ─── Texts ───────────────────────────────────────────────────────

	/** The reason as the journal says it; the user is named only when the login or the badge is his. */
	public static String reason(PosAccessRefusal refusal, UserAccount tried) {
		String who = tried != null ? AccessEvents.who(tried) : null;
		switch (refusal.getCode()) {
			case PosAccessRefusal.WRONG_CREDENTIALS:
				return who != null ? "mot de passe incorrect pour " + who : "identifiant inconnu";
			case PosAccessRefusal.BADGE_UNKNOWN:
				return "badge inconnu";
			case PosAccessRefusal.BADGE_REVOKED:
				return "badge" + of(who) + " révoqué";
			case PosAccessRefusal.BADGE_EXPIRED:
				return "badge" + of(who) + " expiré";
			case PosAccessRefusal.ACCOUNT_INACTIVE:
				return "compte" + of(who) + " désactivé";
			case PosAccessRefusal.CASHIER_ROLE:
				return (who != null ? who : "l'utilisateur") + " a un rôle de caissier" + (tried != null ? role(tried) : "");
			case PosAccessRefusal.NO_ROLE:
				return (who != null ? who : "l'utilisateur") + " n'a aucun rôle";
			case FactoryPasswords.CHANGE_REQUIRED:
				return (who != null ? who : "l'utilisateur") + " a encore le mot de passe donné à l'installation";
			case PosAccessRefusal.OFF_FOR_CASHIERS:
				return "l'accès n'est pas ouvert sur les postes des caissiers";
			case PosAccessRefusal.BADGE_NOT_ACCEPTED:
				return "le badge n'est pas accepté (mot de passe seulement)";
			default:
				return refusal.getCode();
		}
	}

	static String endReason(String reason) {
		String given = reason == null ? "" : reason.trim().toUpperCase();
		switch (given) {
			case END_MANUAL:
			case END_IDLE:
			case END_EXPIRED:
			case END_REOPENED:
				return given;
			default:
				return END_UNKNOWN;
		}
	}

	private static String endText(String reason) {
		switch (reason) {
			case END_MANUAL:
				return "retour à la caisse par le visiteur";
			case END_IDLE:
				return "retour automatique après inactivité";
			case END_EXPIRED:
				return "fin de validité de la visite";
			case END_REOPENED:
				return "fin constatée à la réouverture de la page";
			default:
				return "motif non précisé";
		}
	}

	private static String unknown(String code, UserAccount host) {
		if (PosAccessRefusal.WRONG_CREDENTIALS.equals(code)) {
			return AccessEvents.UNKNOWN_LOGIN;
		}
		if (PosAccessRefusal.BADGE_UNKNOWN.equals(code)) {
			return UNKNOWN_BADGE;
		}
		return host.getUsername(); // nobody was tried: the POS machine's user names where it happened
	}

	private static boolean badge(String via) {
		return JwtTokens.VIA_BADGE.equalsIgnoreCase(via);
	}

	private static String proof(String via) {
		return badge(via) ? "badge" : "mot de passe";
	}

	private static String of(String who) {
		return who != null ? " de " + who : "";
	}

	private static String role(UserAccount user) {
		if (user.getAppRole() == null) {
			return "";
		}
		String label = user.getAppRole().getLabel() != null ? user.getAppRole().getLabel() : user.getAppRole().getName();
		return label != null ? " (" + label + ")" : "";
	}

	private static String session(CashierSession session) {
		return session != null && session.getSessionNumber() != null ? " (session " + session.getSessionNumber() + ")"
				: "";
	}

	private static String from(String address) {
		return address != null && !address.isEmpty() ? ", depuis " + address : "";
	}

	/** The POS machine's user's open session on the event (none: nothing; not read: nothing, the event is written). */
	private CashierSession sessionOf(UserAccount host, NewEvent event) {
		try {
			CashierSession session = openSessionOf.apply(host).orElse(null);
			if (session != null) {
				event.session(session.getId(), session.getSessionNumber());
			}
			return session;
		} catch (RuntimeException e) {
			log.debug("Event log: the open session of {} not read ({})", host.getUsername(), e.toString());
			return null;
		}
	}

	/** Runs one event's making: nothing at all when the module is off; a mistake (a missing value) is one WARN. */
	private void run(String what, Runnable making) {
		try {
			if (!eventLog.isOn()) {
				return;
			}
			making.run();
		} catch (RuntimeException e) {
			log.warn("Event log: {} not made ({})", what, e.toString());
		}
	}
}
