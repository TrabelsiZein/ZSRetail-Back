package com.digithink.zsretail.store.cashierchange.service;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.eventlog.EventCode;
import com.digithink.zsretail.core.eventlog.service.AccessEvents;
import com.digithink.zsretail.core.eventlog.service.EventLog;
import com.digithink.zsretail.core.eventlog.service.NewEvent;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.store.posaccess.PosAccessEvents;
import com.digithink.zsretail.store.posaccess.PosAccessRefusal;
import com.digithink.zsretail.store.posaccess.PosAccessTries;
import com.digithink.zsretail.store.posmachine.model.PosMachine;

import lombok.extern.log4j.Log4j2;

/**
 * 3.9.0, "passation de caisse" step 4b: the events of the badge at the login page, those of a login (LOGIN_OK,
 * LOGIN_REFUSED, and LOGIN_REFUSED_REPEATED from the refusal that blocks) with the badge and the POS machine said. As
 * PosAccessEvents: off, nothing is made; a mistake is one WARN; never a badge's code.
 */
@Component
@Log4j2
public class BadgeSignInEvents {

	private final EventLog eventLog;

	public BadgeSignInEvents(EventLog eventLog) {
		this.eventLog = eventLog;
	}

	void signedIn(PosMachine machine, UserAccount user, String address) {
		run(EventCode.LOGIN_OK, () -> eventLog.writeNow(of(EventCode.LOGIN_OK, machine, address)
				.subject(user.getId(), user.getUsername()).user(user).badgeOwner(user).details(AccessEvents.sentence(
						"Connexion de " + AccessEvents.who(user) + " par badge" + on(machine)))));
	}

	/**
	 * @param owner whose badge it is; null when it is nobody's
	 * @param run the run it was counted in (blocked from its 5th: the event is then the Alert); null: not counted
	 */
	void refused(PosMachine machine, UserAccount owner, String code, String reason, PosAccessTries.Run run,
			long minutesBlocked, String address) {
		boolean blocks = run != null && run.getBlockedUntil() != null;
		EventCode event = blocks ? EventCode.LOGIN_REFUSED_REPEATED : EventCode.LOGIN_REFUSED;
		run(event, () -> {
			NewEvent refused = of(event, machine, address).change(null, code);
			if (owner != null) {
				refused.subject(owner.getId(), owner.getUsername()).user(owner).badgeOwner(owner);
			} else {
				refused.subject(null, PosAccessEvents.UNKNOWN_BADGE).user(null, null, null, null);
			}
			String text = "Connexion par badge refusée" + on(machine) + " : " + reason + ".";
			if (run != null) {
				refused.group(run.groupKey());
				if (run.getCount() > 1) {
					text += " " + run.getCount() + "e refus de suite depuis ce poste"
							+ (blocks ? " : connexion par badge bloquée " + minutesBlocked + " min." : ".");
				}
				if (blocks) {
					refused.amount((double) run.getCount());
				}
			}
			eventLog.writeNow(refused.details(text));
		});
	}

	/** A call refused because its address is blocked: nothing was looked at, nobody is named. */
	void refusedWhileBlocked(PosMachine machine, PosAccessTries.Run run, long minutesLeft, String address) {
		run(EventCode.LOGIN_REFUSED_REPEATED, () -> eventLog.writeNow(of(EventCode.LOGIN_REFUSED_REPEATED, machine, address)
				.change(null, PosAccessRefusal.BLOCKED).subject(null, PosAccessEvents.NOT_LOOKED_UP)
				.user(null, null, null, null).group(run.groupKey()).amount((double) run.getCount())
				.details("Connexion par badge refusée" + on(machine) + " : bloquée encore " + minutesLeft + " min après "
						+ run.getCount() + " refus de suite.")));
	}

	private static NewEvent of(EventCode code, PosMachine machine, String address) {
		return NewEvent.of(code).from(address).machine(machine.getId(), machine.getName());
	}

	private static String on(PosMachine machine) {
		return " au poste « " + machine.getName() + " »";
	}

	private void run(EventCode what, Runnable making) {
		try {
			if (eventLog.isOn()) {
				making.run();
			}
		} catch (RuntimeException e) {
			log.warn("Event log: {} not made ({})", what, e.toString());
		}
	}
}
