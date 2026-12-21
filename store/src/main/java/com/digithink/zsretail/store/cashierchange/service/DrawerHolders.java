package com.digithink.zsretail.store.cashierchange.service;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import javax.persistence.EntityManager;
import javax.persistence.PersistenceContext;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.store.cashcount.service.CashCountDetails;
import com.digithink.zsretail.store.cashierchange.CashierChangeMode;
import com.digithink.zsretail.store.cashierchange.model.CashierChange;
import com.digithink.zsretail.store.cashierchange.model.CountState;
import com.digithink.zsretail.store.cashierchange.model.DrawerCount;
import com.digithink.zsretail.store.cashierchange.repository.CashierChangeRepository;
import com.digithink.zsretail.store.posmachine.DrawerRuleException;
import com.digithink.zsretail.store.posmachine.model.PosMachine;
import com.digithink.zsretail.store.posmachine.service.SessionPosMachineService;

/**
 * 3.9.0, "passation de caisse" step 4a (docs/modules/cashier-change.md): who holds the drawer of an open session, the
 * session's cashier. The one place that changes it ({@link #take}, {@link #leave}), each change one line of
 * cashier_change, and that refuses who does not hold it ({@link #refusalFor} before a sale, a return or a cash movement,
 * {@link #requireHolder} at the closing). Everything here asks the setting first: off, nothing is refused and nothing
 * changes hands.
 */
@Service
public class DrawerHolders {

	/** Nobody holds it: it must be taken first (posMachine, session). */
	public static final String WAITING = "DRAWER_WAITING";
	/** Another cashier holds it (posMachine, session, cashier). */
	public static final String TAKEN_OVER = "DRAWER_TAKEN_OVER";
	/** No session is open on this POS machine (posMachine), or the user holds none. */
	public static final String NO_SESSION = "DRAWER_NO_SESSION";
	/** The drawer changed hands since the caller read who holds it (posMachine, session, cashier: "" when nobody). */
	public static final String CHANGED = "DRAWER_CHANGED";
	/** "Quitter la caisse" with lines in the cart (count). */
	public static final String CART_NOT_EMPTY = "DRAWER_LEAVE_CART_NOT_EMPTY";

	/** A drawer taken: its session, who held it before, and the POS machine whose drawer the cashier gave up for it. */
	public static final class Taken {

		private final CashierSession session;
		private final UserAccount before;
		private final boolean changed;
		private final String releasedMachine;

		Taken(CashierSession session, UserAccount before, boolean changed, String releasedMachine) {
			this.session = session;
			this.before = before;
			this.changed = changed;
			this.releasedMachine = releasedMachine;
		}

		public CashierSession getSession() {
			return session;
		}

		/** Who held it; null: nobody. */
		public UserAccount getBefore() {
			return before;
		}

		/** False: the cashier held it already, nothing was written. */
		public boolean isChanged() {
			return changed;
		}

		/** The POS machine whose drawer was released, its session waiting for a cashier; null: none. */
		public String getReleasedMachine() {
			return releasedMachine;
		}
	}

	private final CashierSessionRepository sessions;
	private final CashierChangeRepository changes;
	private final SessionPosMachineService machines;
	private final CashierChangeSetting setting;
	private final DrawerLock lock;
	private final DrawerEvents events;
	private final DrawerCounts counts;

	@PersistenceContext
	private EntityManager em;

	/** 3.11.0: the notes and coins of a count; a service built without it (a unit test) keeps none. */
	@Autowired(required = false)
	private CashCountDetails cashCountDetails;

	public DrawerHolders(CashierSessionRepository sessions, CashierChangeRepository changes,
			SessionPosMachineService machines, CashierChangeSetting setting, DrawerLock lock, DrawerEvents events,
			DrawerCounts counts) {
		this.sessions = sessions;
		this.changes = changes;
		this.machines = machines;
		this.setting = setting;
		this.lock = lock;
		this.events = events;
		this.counts = counts;
	}

	public boolean isOn() {
		return setting.mode() != CashierChangeMode.OFF;
	}

	public void requireOn() {
		if (!isOn()) {
			throw off();
		}
	}

	static DrawerRuleException off() {
		return new DrawerRuleException("CASHIER_CHANGE_OFF", "The change of cashier is off (General setup): a session"
				+ " keeps the cashier who opened it.");
	}

	/**
	 * The drawer of this POS machine's open session to this cashier, identified and allowed on it by the caller
	 * (DrawerTaking). {@code expectedHolderId}: who the caller believes holds it (null: nobody); somebody else does, or
	 * the session is another one: refused CHANGED, nothing written. The cashier holds it already: nothing to change,
	 * whatever was expected (an answer lost on the way, asked again). Another drawer the cashier holds is released in the
	 * same transaction.
	 * <p>
	 * Step 6: {@code given} is the count that comes with it, the holder's or, for one who is not there, the next cashier's
	 * (DrawerCounts.ofTake); the count and the new holder are one line, so a take refused keeps neither. 3.11.0: nor its notes
	 * and coins ({@link #detailOf}).
	 */
	@Transactional(rollbackFor = Exception.class)
	public Taken take(UserAccount cashier, PosMachine machine, Long sessionId, Long expectedHolderId,
			GivenCount given) {
		requireOn();
		lock.lock();
		CashierSession session = machines.openSessionOn(machine.getId()).filter(this::stillOpen)
				.orElseThrow(() -> noSession(machine));
		UserAccount before = session.getCashier();
		if (same(before, cashier)) {
			return new Taken(session, before, false, null);
		}
		if (!session.getId().equals(sessionId)
				|| !Objects.equals(before == null ? null : before.getId(), expectedHolderId)) {
			throw changed(session, before, machine);
		}
		DrawerCount count = counts.ofTake(session, before, cashier, given);
		CashCountDetails.Checked detail = detailOf(count, given.getDetail());
		LocalDateTime now = LocalDateTime.now();
		String released = null;
		for (CashierSession other : sessions.findAllHeldBy(cashier, SessionStatus.OPENED)) {
			if (stillOpen(other) && same(other.getCashier(), cashier)) {
				DrawerCount notCounted = counts.ofReleased();
				holder(other, null, cashier, now);
				changes.save(CashierChange.leave(other, cashier, cashier, now, notCounted));
				PosMachine left = machines.machineOf(other.getId()).orElse(null);
				released = left == null ? other.getSessionNumber() : left.getName();
				events.released(other, cashier, left, machine, notCounted);
			}
		}
		countEvent(session, cashier, machine, count);
		holder(session, cashier, cashier, now);
		CashierChange line = changes.save(before == null ? CashierChange.take(session, cashier, cashier, now, count)
				: CashierChange.change(session, before, cashier, cashier, now, count));
		saveDetail(line, detail);
		events.taken(session, before, cashier, machine, count);
		return new Taken(session, before, true, released);
	}

	/**
	 * Step 6: the cashier in whose place this one, identified and allowed here by the caller, must count the drawer before
	 * taking it. A read: nothing is written, the drawer stays whose it is.
	 *
	 * @throws DrawerRuleException CHANGED, as {@link #take}; DRAWER_COUNT_NOT_DUE: no count is due from them
	 */
	public UserAccount countDueFrom(UserAccount cashier, PosMachine machine, Long sessionId, Long expectedHolderId,
			GivenCount given) {
		CashierSession session = machines.openSessionOn(machine.getId()).orElseThrow(() -> noSession(machine));
		UserAccount holder = session.getCashier();
		if (!session.getId().equals(sessionId)
				|| !Objects.equals(holder == null ? null : holder.getId(), expectedHolderId)) {
			throw changed(session, holder, machine);
		}
		UserAccount before = counts.dueFrom(session, holder, cashier, given);
		if (before == null) {
			throw new DrawerRuleException(DrawerCounts.NOT_DUE, "No count of the drawer of the POS machine '"
					+ machine.getName() + "' is due from you: the drawer is not opened.", "posMachine", machine.getName());
		}
		return before;
	}

	/**
	 * "Quitter la caisse": the drawer to nobody, the session open. Only by its holder; refused while the cart has lines
	 * ({@code cartLines}, what the screen says: the cart is never on the server before the sale). {@code counted}: the cash
	 * they counted, null without (step 6, DrawerCounts).
	 */
	@Transactional(rollbackFor = Exception.class)
	public CashierSession leave(UserAccount cashier, Long sessionId, int cartLines, Double counted) {
		return leave(cashier, sessionId, cartLines, counted, null);
	}

	/** {@link #leave(UserAccount, Long, int, Double)}, with the notes and coins of {@code counted}, as sent; null: none. */
	@Transactional(rollbackFor = Exception.class)
	public CashierSession leave(UserAccount cashier, Long sessionId, int cartLines, Double counted, Object cashCountDetail) {
		requireOn();
		if (cartLines > 0) {
			throw new DrawerRuleException(CART_NOT_EMPTY, "The cart has " + cartLines + " line(s): finish the sale or"
					+ " empty the cart before leaving the drawer.", "count", cartLines);
		}
		lock.lock();
		CashierSession session = sessions.findById(sessionId).filter(this::stillOpen)
				.orElseThrow(() -> noSession(null));
		PosMachine machine = machines.machineOf(session.getId()).orElse(null);
		if (!same(session.getCashier(), cashier)) {
			throw notHolder(session, session.getCashier(), machine);
		}
		DrawerCount count = counts.ofHolder(session, cashier, counted);
		CashCountDetails.Checked detail = detailOf(count, cashCountDetail);
		countEvent(session, null, machine, count);
		LocalDateTime now = LocalDateTime.now();
		holder(session, null, cashier, now);
		saveDetail(changes.save(CashierChange.leave(session, cashier, cashier, now, count)), detail);
		events.left(session, cashier, machine);
		return session;
	}

	/**
	 * 3.11.0: the notes and coins of a count that DrawerCounts accepted, checked against its amount before anything is
	 * written (CashCountRefusal). No count kept (none asked, skipped): what was sent is not looked at.
	 */
	private CashCountDetails.Checked detailOf(DrawerCount count, Object sent) {
		return cashCountDetails == null || count == null || count.getState() != CountState.COUNTED ? null
				: cashCountDetails.check(sent, count.getCounted());
	}

	private void saveDetail(CashierChange line, CashCountDetails.Checked detail) {
		if (cashCountDetails != null) {
			cashCountDetails.saveChange(line, detail);
		}
	}

	/** The event of a count done or skipped, before its line is written (DrawerCounts.lastGap reads the lines). */
	private void countEvent(CashierSession session, UserAccount next, PosMachine machine, DrawerCount count) {
		if (count != null) {
			events.counted(session, next, machine, count, () -> counts.lastGap(session));
		}
	}

	/**
	 * Why this user may not sell, return or move cash from this PC: the drawer is another cashier's, nobody's, or there is
	 * none. Empty: the setting is off, or the user holds a drawer (whether of this PC is PosMachineSellingGuard's other
	 * question).
	 */
	public Optional<DrawerRuleException> refusalFor(UserAccount user, String remoteAddress) {
		if (user == null || !isOn() || !sessions.findAllHeldBy(user, SessionStatus.OPENED).isEmpty()) {
			return Optional.empty();
		}
		PosMachine machine = machines.machineAt(remoteAddress).orElse(null);
		// read whole by its id: the guard asks before the request has its database session, where the link gives a session
		// whose number cannot be read any more
		CashierSession open = machine == null ? null
				: machines.openSessionOn(machine.getId()).map(CashierSession::getId).flatMap(sessions::findById).orElse(null);
		return Optional.of(open == null ? noSession(machine)
				: notHolder(open, sessions.findHolder(open.getId()).orElse(null), machine));
	}

	/**
	 * The closing of a session: only by who holds its drawer. Called with the session's row locked; who holds it is read
	 * from the table, not from the session loaded before the lock. Nothing while the setting is off.
	 */
	public void requireHolder(CashierSession session, UserAccount user) {
		if (!isOn()) {
			return;
		}
		UserAccount holder = sessions.findHolder(session.getId()).orElse(null);
		if (!same(holder, user)) {
			throw notHolder(session, holder, machines.machineOf(session.getId()).orElse(null));
		}
	}

	/** The session's row locked (the closing waits), then read again: the request may have loaded it before the lock. */
	private boolean stillOpen(CashierSession session) {
		sessions.findByIdForUpdate(session.getId());
		em.refresh(session);
		return session.getStatus() == SessionStatus.OPENED;
	}

	private void holder(CashierSession session, UserAccount cashier, UserAccount by, LocalDateTime at) {
		session.setCashier(cashier);
		session.setUpdatedBy(by.getUsername());
		session.setUpdatedAt(at);
		sessions.save(session);
	}

	private static boolean same(UserAccount holder, UserAccount user) {
		return holder != null && user != null && holder.getId().equals(user.getId());
	}

	static DrawerRuleException noSession(PosMachine machine) {
		String name = name(machine);
		return new DrawerRuleException(NO_SESSION, machine == null ? "You hold no drawer: no session is open for you."
				: "No session is open on the POS machine '" + name + "': a responsible must open one.", "posMachine", name);
	}

	private static DrawerRuleException notHolder(CashierSession session, UserAccount holder, PosMachine machine) {
		String name = name(machine);
		String number = session.getSessionNumber();
		if (holder == null) {
			return new DrawerRuleException(WAITING, "Nobody holds the drawer of the POS machine '" + name + "' (session "
					+ number + "): it must be taken first.", "posMachine", name, "session", number);
		}
		String who = SessionOpeners.name(holder);
		return new DrawerRuleException(TAKEN_OVER, "The drawer of the POS machine '" + name + "' (session " + number
				+ ") is held by " + who + ".", "posMachine", name, "session", number, "cashier", who);
	}

	private static DrawerRuleException changed(CashierSession session, UserAccount holder, PosMachine machine) {
		String who = holder == null ? "" : SessionOpeners.name(holder);
		return new DrawerRuleException(CHANGED, "The drawer of the POS machine '" + machine.getName()
				+ "' changed hands meanwhile: " + (holder == null ? "nobody holds it now." : who + " holds it now."),
				"posMachine", machine.getName(), "session", session.getSessionNumber(), "cashier", who);
	}

	private static String name(PosMachine machine) {
		return machine == null ? "—" : machine.getName();
	}
}
