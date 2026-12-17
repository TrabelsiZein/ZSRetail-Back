package com.digithink.zsretail.store.support;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.stream.Collectors;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.store.cashierchange.model.CashierChange;
import com.digithink.zsretail.store.cashierchange.model.CashierChangeType;
import com.digithink.zsretail.store.cashierchange.repository.CashierChangeRepository;
import com.digithink.zsretail.store.cashierchange.service.HolderDifferences;
import com.digithink.zsretail.store.cashierchange.service.SessionCashiers;
import com.digithink.zsretail.store.repository.PaymentChangeLogRepository;
import com.digithink.zsretail.store.repository.SessionCashCountRepository;

/** 3.9.0, "passation de caisse" step 5: cashier_change in memory, its lines in the order they are added. */
public final class InMemoryCashierChanges {

	public final List<CashierChange> lines = new ArrayList<>();

	public final CashierChangeRepository repository = proxy(CashierChangeRepository.class, (m, a) -> {
		switch (m) {
			case "linesOf":
				return lines.stream().filter(c -> ((Collection<?>) a[0]).contains(c.getSession().getId()))
						.map(c -> new Object[] { c.getSession().getId(), c.getType(), c.getChangedAt(), c.getOldCashier(),
								c.getNewCashier(), c.getCountState(), c.getCountedCash(), c.getExpectedCash() })
						.collect(Collectors.toList());
			case "findBySessionIdOrderByChangedAtAscIdAsc":
				return lines.stream().filter(c -> a[0].equals(c.getSession().getId())).collect(Collectors.toList());
			default:
				return UNHANDLED;
		}
	});

	/** Step 6: no payment method changed, no count row (a closing's count is the session's posUserClosureCash, all cash). */
	public final HolderDifferences differences = new HolderDifferences(repository,
			proxy(PaymentChangeLogRepository.class, (m, a) -> "methodChangesOf".equals(m) ? new ArrayList<>() : UNHANDLED),
			proxy(SessionCashCountRepository.class, (m, a) -> "countRowsOf".equals(m) ? new ArrayList<>() : UNHANDLED));

	public final SessionCashiers cashiers = new SessionCashiers(repository, differences);

	/** One line, an hour after the one before: the drawer goes from a cashier to another (null: nobody). */
	public InMemoryCashierChanges add(CashierSession session, CashierChangeType type, UserAccount from, UserAccount to,
			UserAccount by) {
		LocalDateTime at = LocalDateTime.of(2026, 12, 17, 8, 0).plusHours(lines.size());
		switch (type) {
			case OPEN:
				lines.add(CashierChange.open(session, by, at));
				break;
			case TAKE:
				lines.add(CashierChange.take(session, to, by, at, null));
				break;
			case CHANGE:
				lines.add(CashierChange.change(session, from, to, by, at, null));
				break;
			default:
				lines.add(CashierChange.leave(session, from, by, at, null));
		}
		return this;
	}
}
