package com.digithink.zsretail.store.cashierchange.service;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.store.cashierchange.CashierChangeCount;
import com.digithink.zsretail.store.cashierchange.model.CashierChange;
import com.digithink.zsretail.store.cashierchange.model.CashierChangeType;
import com.digithink.zsretail.store.cashierchange.model.CountState;
import com.digithink.zsretail.store.cashierchange.model.DrawerCount;
import com.digithink.zsretail.store.cashierchange.repository.CashierChangeRepository;
import com.digithink.zsretail.store.posmachine.DrawerRuleException;
import com.digithink.zsretail.store.service.CashierSessionService;

/**
 * 3.9.0, "passation de caisse" step 6 (docs/modules/cashier-change.md): the count of the cash by the cashier who gives up
 * the drawer, or by the next one in their place, as CASHIER_CHANGE_COUNT asks it. Blind: neither the
 * expected cash nor a difference is ever in a refusal or an answer. Called by {@link DrawerHolders}, with the session's row locked and nothing written yet. NEVER: no count is
 * kept and what was sent is not looked at.
 */
@Component
public class DrawerCounts {

	/** MANDATORY, and no count came (cashier: who must count). */
	public static final String REQUIRED = "DRAWER_COUNT_REQUIRED";
	/**
	 * Who takes the drawer, identified, must count it for the cashier before them, or may choose not to when {@code
	 * skippable} (cashier: that cashier).
	 */
	public static final String DUE = "DRAWER_COUNT_DUE";
	/** The count is not an amount: below 0, or more than 3 decimals. */
	public static final String INVALID = "DRAWER_COUNT_INVALID";
	/** The drawer is asked open to count it in the place of the cashier before, and no such count is due. */
	public static final String NOT_DUE = "DRAWER_COUNT_NOT_DUE";

	private final CashierChangeSetting setting;
	private final CashierChangeRepository changes;
	private final CashierSessionService sessions;
	private final HolderDifferences differences;

	/** Lazy: CashierSessionService asks DrawerHolders who holds a drawer. */
	public DrawerCounts(CashierChangeSetting setting, CashierChangeRepository changes,
			@Lazy CashierSessionService sessions, HolderDifferences differences) {
		this.setting = setting;
		this.changes = changes;
		this.sessions = sessions;
		this.differences = differences;
	}

	/**
	 * The count of a drawer its holder gives up, themselves ("Quitter la caisse") or to another cashier from their own
	 * screen.
	 *
	 * @param counted what they counted; null: nothing
	 * @return null: no count is asked
	 * @throws DrawerRuleException REQUIRED, INVALID
	 */
	DrawerCount ofHolder(CashierSession session, UserAccount holder, Double counted) {
		CashierChangeCount asked = setting.count();
		if (asked == CashierChangeCount.NEVER) {
			return null;
		}
		if (counted != null) {
			return counted(session, counted, holder, holder);
		}
		if (asked == CashierChangeCount.MANDATORY) {
			String who = SessionOpeners.name(holder);
			throw new DrawerRuleException(REQUIRED, "The cash of the drawer must be counted by " + who
					+ " before the drawer is given up.", "cashier", who);
		}
		return DrawerCount.skipped(holder, holder);
	}

	/**
	 * The count of a drawer that is taken. Held: its holder's, as {@link #ofHolder}, or the next cashier's when the holder
	 * is not there ("Le caissier est absent", or a screen that is not theirs). Held by nobody: the next cashier's when the
	 * one before could not count (MISSING), unless it is the same one who comes back: their period goes on.
	 *
	 * @param holder who holds it; null: nobody
	 * @param next who takes it, identified, not the holder
	 * @return null: no count is asked
	 * @throws DrawerRuleException REQUIRED, DUE, INVALID
	 */
	DrawerCount ofTake(CashierSession session, UserAccount holder, UserAccount next, GivenCount given) {
		UserAccount before = dueFrom(session, holder, next, given);
		if (before != null) {
			return byNext(session, before, next, given);
		}
		return holder == null ? null : ofHolder(session, holder, given.getCounted());
	}

	/**
	 * The cashier in whose place {@code next} must count the drawer before taking it, as {@link #ofTake} says; null: none, no
	 * count is due from them.
	 */
	UserAccount dueFrom(CashierSession session, UserAccount holder, UserAccount next, GivenCount given) {
		if (setting.count() == CashierChangeCount.NEVER || same(holder, next)) {
			return null;
		}
		if (holder != null) {
			return given.isHolderAbsent() || !same(holder, given.getScreenUser()) ? holder : null;
		}
		List<CashierChange> lines = changes.findBySessionIdOrderByChangedAtAscIdAsc(session.getId());
		CashierChange last = lines.isEmpty() ? null : lines.get(lines.size() - 1);
		if (last == null || last.getType() != CashierChangeType.LEAVE || last.getCountState() != CountState.MISSING
				|| same(last.getOldCashier(), next)) {
			return null;
		}
		return last.getOldCashier();
	}

	/** The next cashier counts in the place of the one before, who carries the difference. */
	private DrawerCount byNext(CashierSession session, UserAccount before, UserAccount next, GivenCount given) {
		if (given.getCounted() != null) {
			return counted(session, given.getCounted(), next, before);
		}
		boolean skippable = setting.count() == CashierChangeCount.OPTIONAL;
		if (skippable && given.isSkipped()) {
			return DrawerCount.skipped(next, before);
		}
		String who = SessionOpeners.name(before);
		throw new DrawerRuleException(DUE, "The cash of the drawer was not counted by " + who + ": it must be counted before"
				+ " the drawer is taken.", "cashier", who, "skippable", skippable);
	}

	private DrawerCount counted(CashierSession session, Double amount, UserAccount by, UserAccount holder) {
		if (!isAmount(amount)) {
			throw new DrawerRuleException(INVALID, "The cash counted must be an amount, 0 or more, with at most 3 decimals.");
		}
		return DrawerCount.counted(amount, sessions.getExpectedCash(session.getId()), by, holder);
	}

	private static boolean same(UserAccount one, UserAccount other) {
		return one != null && other != null && one.getId().equals(other.getId());
	}

	/** A drawer released because its cashier took another one: they are not in front of it. */
	DrawerCount ofReleased() {
		return setting.count() == CashierChangeCount.NEVER ? null : DrawerCount.missing();
	}

	/** Whether this refusal is the count's: a step of the window, not a try at the drawer. */
	static boolean refusedBy(DrawerRuleException e) {
		return REQUIRED.equals(e.getCode()) || DUE.equals(e.getCode()) || INVALID.equals(e.getCode());
	}

	/**
	 * The gap of the session's last count ({@link HolderDifferences#lastGap}). Read before the new line is written.
	 */
	double lastGap(CashierSession session) {
		return differences.lastGap(session);
	}

	private static boolean isAmount(Double value) {
		return !value.isNaN() && value >= 0 && value < 1_000_000_000d
				&& BigDecimal.valueOf(value).stripTrailingZeros().scale() <= 3;
	}
}
