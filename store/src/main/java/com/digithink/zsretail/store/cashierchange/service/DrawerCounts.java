package com.digithink.zsretail.store.cashierchange.service;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.cashierchange.CashierChangeCount;
import com.digithink.zsretail.store.cashierchange.model.CashierChange;
import com.digithink.zsretail.store.cashierchange.model.CountState;
import com.digithink.zsretail.store.cashierchange.model.DrawerCount;
import com.digithink.zsretail.store.cashierchange.repository.CashierChangeRepository;
import com.digithink.zsretail.store.posmachine.DrawerRuleException;
import com.digithink.zsretail.store.service.CashierSessionService;

import lombok.extern.log4j.Log4j2;

/**
 * 3.9.0, "passation de caisse" step 6 (docs/modules/cashier-change.md): the count of the cash by the cashier who gives up
 * the drawer, as CASHIER_CHANGE_COUNT asks it. Blind: neither the expected cash nor a difference is ever in a refusal or
 * an answer. Called by {@link DrawerHolders}, with the session's row locked and nothing written yet. NEVER: no count is
 * kept and what was sent is not looked at.
 */
@Component
@Log4j2
public class DrawerCounts {

	/** MANDATORY, and no count came (cashier: who must count). */
	public static final String REQUIRED = "DRAWER_COUNT_REQUIRED";
	/** The count is not an amount: below 0, or more than 3 decimals. */
	public static final String INVALID = "DRAWER_COUNT_INVALID";

	private final CashierChangeSetting setting;
	private final CashierChangeRepository changes;
	private final CashierSessionService sessions;

	/** Lazy: CashierSessionService asks DrawerHolders who holds a drawer. */
	public DrawerCounts(CashierChangeSetting setting, CashierChangeRepository changes,
			@Lazy CashierSessionService sessions) {
		this.setting = setting;
		this.changes = changes;
		this.sessions = sessions;
	}

	/**
	 * The count of a drawer its holder gives up, themselves ("Quitter la caisse") or to another cashier.
	 *
	 * @param screenUser the user signed in on the screen: the count is the holder's only when it is theirs
	 * @param counted what they counted; null: nothing
	 * @return null: no count is asked
	 * @throws DrawerRuleException REQUIRED, INVALID
	 */
	DrawerCount ofHolder(CashierSession session, UserAccount holder, UserAccount screenUser, Double counted) {
		CashierChangeCount asked = setting.count();
		if (asked == CashierChangeCount.NEVER) {
			return null;
		}
		if (screenUser == null || !holder.getId().equals(screenUser.getId())) {
			if (counted != null) {
				log.warn("Session {}: a count sent from a screen that is not its cashier's is not kept",
						session.getSessionNumber());
			}
			return DrawerCount.missing();
		}
		if (counted != null) {
			if (!isAmount(counted)) {
				throw new DrawerRuleException(INVALID,
						"The cash counted must be an amount, 0 or more, with at most 3 decimals.");
			}
			return DrawerCount.counted(counted, sessions.getExpectedCash(session.getId()), holder, holder);
		}
		if (asked == CashierChangeCount.MANDATORY) {
			String who = SessionOpeners.name(holder);
			throw new DrawerRuleException(REQUIRED, "The cash of the drawer must be counted by " + who
					+ " before the drawer is given up.", "cashier", who);
		}
		return DrawerCount.skipped();
	}

	/** A drawer released because its cashier took another one: they are not in front of it. */
	DrawerCount ofReleased() {
		return setting.count() == CashierChangeCount.NEVER ? null : DrawerCount.missing();
	}

	/** Whether this refusal is the count's: a step of the window, not a try at the drawer. */
	static boolean refusedBy(DrawerRuleException e) {
		return REQUIRED.equals(e.getCode()) || INVALID.equals(e.getCode());
	}

	/**
	 * The gap (counted - expected) the session had at its last count, 0 without one: what an event takes off, so that a
	 * count does not say again the difference of the one before. Read before the new line is written.
	 */
	double lastGap(CashierSession session) {
		List<CashierChange> lines = changes.findBySessionIdOrderByChangedAtAscIdAsc(session.getId());
		double gap = 0;
		for (CashierChange line : lines) {
			if (line.getCountState() == CountState.COUNTED) {
				gap = line.getCountedCash() - line.getExpectedCash();
			}
		}
		return Quantities.roundAmount(gap);
	}

	private static boolean isAmount(Double value) {
		return !value.isNaN() && value >= 0 && value < 1_000_000_000d
				&& BigDecimal.valueOf(value).stripTrailingZeros().scale() <= 3;
	}
}
