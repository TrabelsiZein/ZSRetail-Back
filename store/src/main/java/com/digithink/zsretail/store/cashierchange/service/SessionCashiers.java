package com.digithink.zsretail.store.cashierchange.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.store.cashierchange.dto.SessionCashiersDTO;
import com.digithink.zsretail.store.cashierchange.repository.CashierChangeRepository;
import com.digithink.zsretail.store.dto.SessionDashboardDTO;
import com.digithink.zsretail.store.service.SessionFiguresService;

/**
 * 3.9.0, "passation de caisse" step 5: who held the drawer of a session, from its lines of cashier_change. The one place
 * that says whether a session is shared, so that every screen and ticket agrees: shared = its drawer came at least once
 * to another cashier (a passation). A first take, or a cashier who leaves the drawer and takes it back, is none: such a
 * session is shown everywhere as before 3.9.0, and so is a session without any line (the setting off).
 */
@Component
public class SessionCashiers {

	private final CashierChangeRepository changes;

	public SessionCashiers(CashierChangeRepository changes) {
		this.changes = changes;
	}

	/** The cashiers of one session, in the order they first held its drawer, and its passations. */
	public static final class Holders {

		private final Map<Long, UserAccount> cashiers = new LinkedHashMap<>();
		private UserAccount last;
		private int passations;

		private void held(UserAccount cashier) {
			if (cashier == null) {
				return;
			}
			if (last != null && !Objects.equals(last.getId(), cashier.getId())) {
				passations++;
			}
			last = cashier;
			cashiers.putIfAbsent(cashier.getId(), cashier);
		}

		public boolean isShared() {
			return passations > 0;
		}

		public int getPassations() {
			return passations;
		}

		/** Who holds the drawer, or held it last. */
		public UserAccount getLast() {
			return last;
		}

		public List<String> names() {
			return cashiers.values().stream().map(SessionOpeners::name).collect(Collectors.toList());
		}
	}

	/** The holders of these sessions, by session id; a session without a line is not in it. */
	public Map<Long, Holders> of(Collection<Long> sessionIds) {
		Map<Long, Holders> all = new HashMap<>();
		for (List<Long> chunk : SessionFiguresService.chunks(sessionIds)) {
			for (Object[] row : changes.linesOf(chunk)) {
				Holders holders = all.computeIfAbsent(((Number) row[0]).longValue(), id -> new Holders());
				holders.held((UserAccount) row[3]);
				holders.held((UserAccount) row[4]);
			}
		}
		return all;
	}

	public Holders of(Long sessionId) {
		return of(Collections.singletonList(sessionId)).getOrDefault(sessionId, new Holders());
	}

	/** A line of the Sessions list: the cashiers of a shared session, the last one of a drawer nobody holds. */
	public static void fill(SessionDashboardDTO line, Holders holders) {
		if (holders == null) {
			return;
		}
		if (holders.isShared()) {
			line.setCashierNames(holders.names());
		}
		if (line.getCashierId() == null) {
			line.setLastCashierName(SessionOpeners.name(holders.getLast()));
		}
	}

	/**
	 * What each cashier of a shared session did; null when it is not shared. A document counts for its own user
	 * (created_by_user), for the session's cashier without one, as the Journal and the sales report. The amounts add up to
	 * the session's totals.
	 * @param sales the session's tickets that count (neither pending nor cancelled)
	 */
	public SessionCashiersDTO figures(CashierSession session, List<SalesHeader> sales, List<ReturnHeader> returns) {
		Holders holders = of(session.getId());
		if (!holders.isShared()) {
			return null;
		}
		Map<Long, Sum> sums = new LinkedHashMap<>();
		holders.cashiers.forEach((id, cashier) -> sums.put(id, new Sum(cashier)));
		for (SalesHeader sale : sales) {
			sumOf(sums, sale.getCreatedByUser(), session).sale(sale.getTotalAmount());
		}
		for (ReturnHeader ret : returns) {
			sumOf(sums, ret.getCreatedByUser(), session).ret(ret.getTotalReturnAmount());
		}
		SessionCashiersDTO result = new SessionCashiersDTO();
		result.setPassations(holders.getPassations());
		sums.forEach((id, sum) -> result.getCashiers().add(sum.figures()));
		return result;
	}

	/** The same with every change of the session, for its details. */
	public SessionCashiersDTO details(CashierSession session, List<SalesHeader> sales, List<ReturnHeader> returns) {
		SessionCashiersDTO result = figures(session, sales, returns);
		if (result != null) {
			result.setChanges(changes.findBySessionIdOrderByChangedAtAscIdAsc(session.getId()).stream()
					.map(c -> new SessionCashiersDTO.Change(c.getChangedAt(), c.getType(), SessionOpeners.name(c.getOldCashier()),
							SessionOpeners.name(c.getNewCashier()), SessionOpeners.name(c.getRecordedBy())))
					.collect(Collectors.toCollection(ArrayList::new)));
		}
		return result;
	}

	private static Sum sumOf(Map<Long, Sum> sums, UserAccount user, CashierSession session) {
		UserAccount cashier = user != null ? user : session.getCashier();
		return sums.computeIfAbsent(cashier == null ? null : cashier.getId(), id -> new Sum(cashier));
	}

	private static final class Sum {

		private final UserAccount cashier;
		private long tickets;
		private long returns;
		private BigDecimal sold = BigDecimal.ZERO;
		private BigDecimal returned = BigDecimal.ZERO;

		Sum(UserAccount cashier) {
			this.cashier = cashier;
		}

		void sale(Double amount) {
			tickets++;
			sold = sold.add(amount == null ? BigDecimal.ZERO : BigDecimal.valueOf(amount));
		}

		void ret(Double amount) {
			returns++;
			returned = returned.add(amount == null ? BigDecimal.ZERO : BigDecimal.valueOf(amount));
		}

		SessionCashiersDTO.Figures figures() {
			return new SessionCashiersDTO.Figures(cashier == null ? null : cashier.getId(), SessionOpeners.name(cashier), tickets,
					millimes(sold), returns, millimes(returned));
		}

		private static Double millimes(BigDecimal value) {
			return value.setScale(3, RoundingMode.HALF_UP).doubleValue();
		}
	}
}
