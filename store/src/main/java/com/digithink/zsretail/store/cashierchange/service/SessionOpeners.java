package com.digithink.zsretail.store.cashierchange.service;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.store.cashierchange.model.CashierChangeType;
import com.digithink.zsretail.store.cashierchange.model.CountState;
import com.digithink.zsretail.store.cashierchange.repository.CashierChangeRepository;
import com.digithink.zsretail.store.service.SessionFiguresService;

/**
 * 3.9.0, "passation de caisse" step 3: who opened a session, from its OPEN line of cashier_change. The écart d'ouverture
 * is that user's, whoever holds the drawer after. A session without an OPEN line (opened while the change of cashier was
 * off, or before 3.9.0) has no opener here: its cashier opened it.
 */
@Component
public class SessionOpeners {

	private final CashierChangeRepository changes;

	public SessionOpeners(CashierChangeRepository changes) {
		this.changes = changes;
	}

	/** The openers of these sessions, by session id; a session without an OPEN line is not in it. */
	public Map<Long, UserAccount> of(Collection<Long> sessionIds) {
		if (sessionIds == null || sessionIds.isEmpty()) {
			return Collections.emptyMap();
		}
		Map<Long, UserAccount> openers = new HashMap<>();
		for (List<Long> chunk : SessionFiguresService.chunks(sessionIds)) {
			for (Object[] row : changes.recordedBy(CashierChangeType.OPEN, chunk)) {
				openers.put(((Number) row[0]).longValue(), (UserAccount) row[1]);
			}
		}
		return openers;
	}

	/** The opener of a session; null without an OPEN line. */
	public UserAccount of(CashierSession session) {
		return session == null || session.getId() == null ? null
				: of(Collections.singletonList(session.getId())).get(session.getId());
	}

	/**
	 * Step 4a: the last time the drawer of each of these sessions changed hands, by session id: since when its cashier
	 * holds it, or since when nobody does and who held it last. A session with no such line is not in it.
	 */
	public Map<Long, LastChange> lastChanges(Collection<Long> sessionIds) {
		Map<Long, LastChange> last = new HashMap<>();
		if (sessionIds == null || sessionIds.isEmpty()) {
			return last;
		}
		for (List<Long> chunk : SessionFiguresService.chunks(sessionIds)) {
			for (Object[] row : changes.linesOf(chunk)) {
				if (row[1] != CashierChangeType.OPEN) {
					Long id = ((Number) row[0]).longValue();
					LastChange before = last.get(id);
					LocalDateTime at = (LocalDateTime) row[2];
					last.put(id, new LastChange(at, name((UserAccount) row[3]), row[5] == CountState.COUNTED ? at
							: before == null ? null : before.getCountedAt()));
				}
			}
		}
		return last;
	}

	/** When a drawer last changed hands, and who held it before (null: nobody). */
	public static final class LastChange {

		private final LocalDateTime at;
		private final String before;
		private final LocalDateTime countedAt;

		LastChange(LocalDateTime at, String before, LocalDateTime countedAt) {
			this.at = at;
			this.before = before;
			this.countedAt = countedAt;
		}

		/** Step 6 B5: the last time the drawer was counted at a change of cashier; null: never. */
		public LocalDateTime getCountedAt() {
			return countedAt;
		}

		public LocalDateTime getAt() {
			return at;
		}

		public String getBefore() {
			return before;
		}
	}

	/** The full name of a user, else the login; null without a user. */
	public static String name(UserAccount user) {
		if (user == null) {
			return null;
		}
		String full = user.getFullName();
		return full != null && !full.trim().isEmpty() ? full.trim() : user.getUsername();
	}

	/**
	 * The sessions of the period this user opened and does not hold (another cashier's, or nobody's), newest first, on
	 * this POS machine when given.
	 */
	public List<CashierSession> openedForOthers(LocalDateTime from, LocalDateTime to, Long userId, Long posMachineId) {
		return changes.sessionsOpenedForOthers(CashierChangeType.OPEN, from, to, userId, posMachineId);
	}
}
