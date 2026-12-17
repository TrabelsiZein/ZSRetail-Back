package com.digithink.zsretail.store.cashierchange.service;

import java.util.function.DoubleSupplier;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.eventlog.EventCode;
import com.digithink.zsretail.core.eventlog.service.AccessEvents;
import com.digithink.zsretail.core.eventlog.service.EventLog;
import com.digithink.zsretail.core.eventlog.service.NewEvent;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.security.JwtTokens;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.cashierchange.model.CountState;
import com.digithink.zsretail.store.cashierchange.model.DrawerCount;
import com.digithink.zsretail.store.eventlog.TillEvents;
import com.digithink.zsretail.store.posaccess.PosAccessRefusal;
import com.digithink.zsretail.store.posaccess.PosAccessTries;
import com.digithink.zsretail.store.posmachine.model.PosMachine;

import lombok.extern.log4j.Log4j2;

/**
 * 3.9.0, "passation de caisse" step 4a: the events of a drawer that changes hands (docs/modules/event-log.md), in
 * sentences a store owner reads. The user is who took or left it, the session and the POS machine are the drawer's. What
 * was done is written after its transaction commits, a refusal at once. As PosAccessEvents: off, nothing is made; a
 * mistake is one WARN; never a password, a login that is nobody's or a badge's code.
 */
@Component
@Log4j2
public class DrawerEvents {

	private final EventLog eventLog;

	public DrawerEvents(EventLog eventLog) {
		this.eventLog = eventLog;
	}

	/** Taken from nobody (DRAWER_TAKEN) or from another cashier (CASHIER_CHANGED). */
	void taken(CashierSession session, UserAccount before, UserAccount cashier, PosMachine machine, DrawerCount count) {
		EventCode code = before == null ? EventCode.DRAWER_TAKEN : EventCode.CASHIER_CHANGED;
		run(code, () -> eventLog.write(of(code, session, machine).user(cashier)
				.change(SessionOpeners.name(before), SessionOpeners.name(cashier))
				.details(before == null
						? "Caisse" + on(machine) + " prise par " + AccessEvents.who(cashier) + " ; personne ne la tenait."
						: "Changement de caissier" + on(machine) + " : " + AccessEvents.who(cashier)
								+ " prend la caisse tenue par " + AccessEvents.who(before) + "."
								+ (count != null && count.isByNext() ? " Passation faite en l'absence de "
										+ AccessEvents.who(before) + "." : ""))));
	}

	/**
	 * Step 6: the cash counted by the cashier who gives up the drawer, or by the next one in their place, or the count
	 * skipped; nothing for a count that is missing (the release says it). The user is who counted or skipped.
	 * The difference is since the count before ({@code lastGap}), so each is said once; above 0.01, as at the closing, it is an Alert.
	 *
	 * @param next who takes the drawer; null: nobody
	 */
	void counted(CashierSession session, UserAccount next, PosMachine machine, DrawerCount count, DoubleSupplier lastGap) {
		UserAccount by = count.getBy();
		String towards = count.isByNext() ? " à la place de " + AccessEvents.who(count.getHolder()) + " avant de prendre la caisse"
				: next == null ? " avant de quitter la caisse" : " avant de passer la caisse à " + AccessEvents.who(next);
		if (count.getState() == CountState.SKIPPED) {
			run(EventCode.DRAWER_COUNT_SKIPPED, () -> eventLog.write(of(EventCode.DRAWER_COUNT_SKIPPED, session, machine)
					.user(by).details("Tiroir" + on(machine) + " non compté : " + AccessEvents.who(by)
							+ " a choisi de ne pas compter" + towards + ".")));
		} else if (count.getState() == CountState.COUNTED) {
			run(EventCode.DRAWER_COUNTED, () -> {
				double gap = lastGap.getAsDouble();
				double expected = Quantities.roundAmount(count.getExpected() + gap);
				double difference = Quantities.roundAmount(count.getCounted() - expected);
				boolean differs = Math.abs(difference) > TillEvents.DIFFERENCE;
				EventCode code = differs ? EventCode.DRAWER_COUNTED_WITH_DIFFERENCE
						: count.isByNext() ? EventCode.DRAWER_COUNTED_BY_NEXT : EventCode.DRAWER_COUNTED;
				eventLog.write(of(code, session, machine).user(by).change(TillEvents.money(expected), TillEvents.money(count.getCounted()))
								.amount(differs ? difference : count.getCounted())
								.details("Tiroir" + on(machine) + " compté par " + AccessEvents.who(by) + towards
										+ " : espèces attendues " + TillEvents.money(expected) + ", comptées "
										+ TillEvents.money(count.getCounted())
										+ (differs ? ", écart " + TillEvents.signed(difference)
												+ (difference < 0 ? " (manquant)" : " (excédent)")
												+ " depuis le dernier comptage ou l'ouverture"
												+ (count.isByNext() ? ", pour " + AccessEvents.who(count.getHolder()) : "")
												+ "." : ", sans écart.")));
			});
		}
	}

	private static boolean missing(DrawerCount count) {
		return count != null && count.getState() == CountState.MISSING;
	}

	void left(CashierSession session, UserAccount cashier, PosMachine machine) {
		run(EventCode.DRAWER_LEFT, () -> eventLog.write(of(EventCode.DRAWER_LEFT, session, machine).user(cashier)
				.change(SessionOpeners.name(cashier), null).details("Caisse" + on(machine) + " quittée par "
						+ AccessEvents.who(cashier) + " : la session reste ouverte, en attente d'un caissier.")));
	}

	/** The drawer the cashier held, given up because {@code taken}'s was taken. */
	void released(CashierSession session, UserAccount cashier, PosMachine machine, PosMachine taken, DrawerCount count) {
		run(EventCode.DRAWER_RELEASED, () -> eventLog.write(of(EventCode.DRAWER_RELEASED, session, machine)
				.user(cashier).change(SessionOpeners.name(cashier), null)
				.details("Caisse" + on(machine) + " libérée : " + AccessEvents.who(cashier) + " a pris la caisse" + on(taken)
						+ ". La session reste ouverte, en attente d'un caissier."
						+ (missing(count) ? " Tiroir non compté." : ""))));
	}

	/**
	 * A take refused.
	 * @param tried whose login or badge it was; null when it is nobody's
	 * @param code the refusal's code
	 * @param run the run it was counted in (blocked from its 5th: the event is then the Alert); null: not counted
	 */
	void refused(CashierSession session, PosMachine machine, String via, UserAccount tried, String code, String reason,
			PosAccessTries.Run run, long minutesBlocked, String address) {
		boolean blocks = run != null && run.getBlockedUntil() != null;
		EventCode event = blocks ? EventCode.DRAWER_TAKE_BLOCKED : EventCode.DRAWER_TAKE_REFUSED;
		run(event, () -> {
			NewEvent refused = of(event, session, machine).from(address).change(null, code);
			if (tried != null) {
				refused.user(tried);
				if (JwtTokens.VIA_BADGE.equals(via)) {
					refused.badgeOwner(tried);
				}
			} else {
				refused.user(null, null, null, null);
			}
			String text = "Prise de la caisse" + on(machine) + " refusée (par " + proof(via) + ") : " + reason + ".";
			if (run != null) {
				refused.group(run.groupKey());
				if (run.getCount() > 1) {
					text += " " + run.getCount() + "e refus de suite depuis ce poste"
							+ (blocks ? " : prise bloquée " + minutesBlocked + " min." : ".");
				}
				if (blocks) {
					refused.amount((double) run.getCount());
				}
			}
			eventLog.writeNow(refused.details(text));
		});
	}

	/** A call refused because its address is blocked: nothing was looked at, nobody is named. */
	void refusedWhileBlocked(CashierSession session, PosMachine machine, String via, PosAccessTries.Run run,
			long minutesLeft, String address) {
		run(EventCode.DRAWER_TAKE_BLOCKED, () -> eventLog.writeNow(of(EventCode.DRAWER_TAKE_BLOCKED, session, machine)
				.from(address).change(null, PosAccessRefusal.BLOCKED).user(null, null, null, null).group(run.groupKey())
				.amount((double) run.getCount())
				.details("Prise de la caisse" + on(machine) + " refusée (par " + proof(via) + ") : bloquée encore "
						+ minutesLeft + " min après " + run.getCount() + " refus de suite.")));
	}

	private static NewEvent of(EventCode code, CashierSession session, PosMachine machine) {
		NewEvent event = NewEvent.of(code).subject(session.getId(), session.getSessionNumber()).session(session.getId(),
				session.getSessionNumber());
		return machine == null ? event : event.machine(machine.getId(), machine.getName());
	}

	private static String on(PosMachine machine) {
		return machine == null ? "" : " du poste « " + machine.getName() + " »";
	}

	private static String proof(String via) {
		return JwtTokens.VIA_BADGE.equals(via) ? "badge" : "mot de passe";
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
