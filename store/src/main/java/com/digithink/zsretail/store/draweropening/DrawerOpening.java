package com.digithink.zsretail.store.draweropening;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.eventlog.EventCode;
import com.digithink.zsretail.core.eventlog.service.AccessEvents;
import com.digithink.zsretail.core.eventlog.service.EventLog;
import com.digithink.zsretail.core.eventlog.service.NewEvent;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.store.cashierchange.service.SessionOpeners;
import com.digithink.zsretail.store.posmachine.DrawerRuleException;
import com.digithink.zsretail.store.posmachine.model.PosMachine;
import com.digithink.zsretail.store.posmachine.service.SessionPosMachineService;

import lombok.extern.log4j.Log4j2;

/**
 * 3.9.0, the button "Ouvrir le tiroir" (docs/modules/drawer-opening.md): records the opening, then gives what its slip
 * prints. The application has no command for the drawer: the printer driver opens it at each print, so the front prints the
 * slip once this has answered, and prints nothing when it refuses. One call, one event.
 */
@Service
@Log4j2
public class DrawerOpening {

	/**
	 * Where the button is: the cashier's "Fermer la session", the responsible's "Clôturer la session", the count of a change
	 * of cashier ("Changer de caissier", "Quitter la caisse").
	 */
	public enum From {
		CLOSING("fermeture de la session"), FINAL_CLOSING("clôture de la session"), CASHIER_CHANGE("passation de caisse");

		private final String label;

		From(String label) {
			this.label = label;
		}
	}

	public static final String BUTTON_OFF = "DRAWER_BUTTON_OFF";
	/** "Fermer la session", or the count of a change of cashier, by somebody who does not hold this open session. */
	public static final String NOT_YOUR_SESSION = "DRAWER_BUTTON_NOT_YOUR_SESSION";
	/** "Clôturer la session" of a session that is not waiting for its clôture. */
	public static final String NOT_WAITING = "DRAWER_BUTTON_NOT_WAITING";
	/** The event could not be written: the drawer stays shut. */
	public static final String NOT_RECORDED = "DRAWER_OPENING_NOT_RECORDED";

	private final DrawerOpenButton button;
	private final CashierSessionRepository sessions;
	private final SessionPosMachineService machines;
	private final EventLog eventLog;

	public DrawerOpening(DrawerOpenButton button, CashierSessionRepository sessions, SessionPosMachineService machines,
			EventLog eventLog) {
		this.button = button;
		this.sessions = sessions;
		this.machines = machines;
		this.eventLog = eventLog;
	}

	/**
	 * @param remoteAddress the PC that prints: its drawer opens, whatever the session's POS machine
	 * @return empty when the session does not exist
	 */
	public Optional<DrawerOpeningSlip> open(Long sessionId, From from, UserAccount user, String remoteAddress) {
		requireOn();
		return sessions.findById(sessionId).map(session -> {
			check(session, from, user);
			return open(session, from.label, user, remoteAddress);
		});
	}

	public void requireOn() {
		if (!button.on()) {
			throw new DrawerRuleException(BUTTON_OFF, "The button \"Open the drawer\" is off (General setup).");
		}
	}

	/**
	 * The drawer opened by the cashier who counts it in the place of the one before, not yet theirs: identified, and the count
	 * due from them, by the caller (cashierchange DrawerCountOpening).
	 */
	public DrawerOpeningSlip openForCount(CashierSession session, UserAccount counter, UserAccount before,
			String remoteAddress) {
		requireOn();
		return open(session, From.CASHIER_CHANGE.label + ", pour compter à la place de " + SessionOpeners.name(before), counter,
				remoteAddress);
	}

	/** The event, then what its slip prints. */
	private DrawerOpeningSlip open(CashierSession session, String from, UserAccount user, String remoteAddress) {
		Optional<PosMachine> here = machines.machineAt(remoteAddress);
		PosMachine machine = here.orElseGet(() -> machines.machineOf(session.getId()).orElse(null));
		LocalDateTime now = LocalDateTime.now();
		record(session, from, user, machine, here.isPresent(), remoteAddress);
		return new DrawerOpeningSlip(now, SessionOpeners.name(user), session.getSessionNumber(),
				machine == null ? null : machine.getName());
	}

	private static void check(CashierSession session, From from, UserAccount user) {
		if (from != From.FINAL_CLOSING) {
			UserAccount holder = session.getCashier();
			if (session.getStatus() != SessionStatus.OPENED || holder == null || user == null
					|| !Objects.equals(holder.getId(), user.getId())) {
				throw new DrawerRuleException(NOT_YOUR_SESSION, "The session " + session.getSessionNumber()
						+ " is not open in your name: the drawer is not opened.", "session", session.getSessionNumber());
			}
		} else if (session.getStatus() != SessionStatus.CLOSED) {
			throw new DrawerRuleException(NOT_WAITING, "The session " + session.getSessionNumber()
					+ " is not waiting for its final closing: the drawer is not opened.", "session", session.getSessionNumber());
		}
	}

	private void record(CashierSession session, String from, UserAccount user, PosMachine machine, boolean onMachine,
			String remoteAddress) {
		NewEvent event = NewEvent.of(EventCode.CASH_DRAWER_OPENED).user(user)
				.subject(session.getId(), session.getSessionNumber()).session(session.getId(), session.getSessionNumber())
				.change(null, from).from(remoteAddress)
				.details("Tiroir-caisse ouvert par " + AccessEvents.who(user) + " avec le bouton « Ouvrir le tiroir » ("
						+ from + ")"
						+ (onMachine ? " sur le poste « " + machine.getName() + " »."
								: ", depuis un PC qui n'est pas un poste de caisse (" + remoteAddress + ")."));
		if (machine != null) {
			event.machine(machine.getId(), machine.getName());
		}
		try {
			eventLog.record(event);
		} catch (RuntimeException e) {
			log.error("Drawer opening of session {} not recorded, nothing printed: {}", session.getSessionNumber(), e.toString());
			throw new DrawerRuleException(NOT_RECORDED,
					"The opening of the drawer could not be recorded in the event log: the drawer is not opened.");
		}
	}
}
