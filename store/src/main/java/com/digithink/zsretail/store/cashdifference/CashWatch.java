package com.digithink.zsretail.store.cashdifference;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.store.cashdifference.CashDifferencesDTO.WatchRow;
import com.digithink.zsretail.store.service.SessionAmounts;
import com.digithink.zsretail.store.cashmovement.service.CashMovementTotals;
import com.digithink.zsretail.store.dto.SessionDashboardDTO;
import com.digithink.zsretail.store.service.SessionFiguresService;
import com.digithink.zsretail.store.service.SessionReportService;

/**
 * 3.2.0, the differences, step C: the block "À surveiller" of the page "Écarts de caisse" (docs/modules/cash-sessions.md,
 * "Cash differences"): per cashier of the period's sessions (every session, whatever the switch showPending), what a
 * responsible watches even when the drawer is right. 3.9.0 ("passation de caisse"): each ticket, return, cash movement
 * and refused scan counts for its own user, the session's cashier without one; the total is the same. Numbers only, no
 * threshold. Each from the definition the
 * Sessions list, the Journal and the tickets X / Z already use:
 * <ul>
 * <li>tickets, returns: SessionFiguresService (the Sessions list's: tickets neither PENDING nor CANCELLED, every return,
 * their totalReturnAmount), the Journal's TICKET / RETURN;</li>
 * <li>cancelled tickets: status CANCELLED (the Journal's CANCELLED, the X / Z's cancelledCount), their stored total;</li>
 * <li>discounts: as the X / Z's REMISES, SessionReportService.ticketXzLineDiscount of each line plus the ticket
 * discount (loyalty apart, as there), and the MANUAL part (discount_source of the line or the ticket);</li>
 * <li>dépenses and prélèvements: CashMovementTotals (the X / Z's MOUVEMENTS DE CAISSE);</li>
 * <li>refused authorisations: BadgeScanLog success false, by the session the scanning user had open.</li>
 * </ul>
 * Without "Voir montants session" the amounts that enter the expected cash (returns, dépenses, prélèvements) of a
 * session not finally closed are neither sent nor summed, as the fermeture difference of step B; their counts are.
 * Grouped queries for the whole set of sessions, by chunks of ids.
 */
public final class CashWatch {

	static final String MANUAL = "MANUAL";

	private CashWatch() {
	}

	/** One session's numbers. */
	static final class Session {
		long tickets;
		long cancelledCount;
		BigDecimal cancelledAmount = BigDecimal.ZERO;
		long returnsCount;
		BigDecimal returnsAmount = BigDecimal.ZERO;
		final Set<Long> discountTickets = new HashSet<>();
		BigDecimal discountAmount = BigDecimal.ZERO;
		final Set<Long> manualTickets = new HashSet<>();
		BigDecimal manualAmount = BigDecimal.ZERO;
		long expenseCount;
		BigDecimal expenseAmount = BigDecimal.ZERO;
		long withdrawalCount;
		BigDecimal withdrawalAmount = BigDecimal.ZERO;
		long refused;
		boolean hidden;

		private void add(Session other) {
			tickets += other.tickets;
			cancelledCount += other.cancelledCount;
			cancelledAmount = cancelledAmount.add(other.cancelledAmount);
			returnsCount += other.returnsCount;
			returnsAmount = returnsAmount.add(other.returnsAmount);
			discountTickets.addAll(other.discountTickets);
			discountAmount = discountAmount.add(other.discountAmount);
			manualTickets.addAll(other.manualTickets);
			manualAmount = manualAmount.add(other.manualAmount);
			expenseCount += other.expenseCount;
			expenseAmount = expenseAmount.add(other.expenseAmount);
			withdrawalCount += other.withdrawalCount;
			withdrawalAmount = withdrawalAmount.add(other.withdrawalAmount);
			refused += other.refused;
			hidden |= other.hidden;
		}
	}

	/** {@code onlyCashier}: the page's filter: their row alone, the total theirs; null: everybody. */
	static void fill(CashDifferencesDTO result, List<SessionDashboardDTO> dashboards,
			Map<Long, SessionFiguresService.Figures> figures, CashWatchRepository repository, boolean amountsVisible,
			Long onlyCashier) {
		Map<Long, Map<Long, Session>> all = byUser(dashboards, figures, repository, amountsVisible);
		Map<Long, Map<Long, Session>> byCashier = new LinkedHashMap<>(); // user -> session -> their numbers
		all.forEach((sessionId, users) -> users.forEach((userId, numbers) -> {
			if (onlyCashier == null || onlyCashier.equals(userId)) {
				byCashier.computeIfAbsent(userId, id -> new LinkedHashMap<>()).put(sessionId, numbers);
			}
		}));
		if (onlyCashier != null && !all.isEmpty()) {
			byCashier.computeIfAbsent(onlyCashier, id -> new LinkedHashMap<>()); // held a drawer and did nothing
		}
		Map<Long, String> names = names(dashboards, byCashier.keySet(), repository);
		List<WatchRow> rows = new ArrayList<>();
		byCashier.forEach((cashierId, sessions) -> {
			WatchRow row = row(new ArrayList<>(sessions.values()));
			row.setCashierId(cashierId);
			row.setCashierName(names.get(cashierId));
			row.setSessionIds(new ArrayList<>(sessions.keySet())); // 3.4.0
			rows.add(row);
		});
		rows.sort(java.util.Comparator
				.comparing((WatchRow r) -> r.getCashierName() == null ? "" : r.getCashierName(), String.CASE_INSENSITIVE_ORDER)
				.thenComparing(r -> r.getCashierId() == null ? 0L : r.getCashierId()));
		result.setWatch(rows);
		Map<Long, Session> sessions = onlyCashier == null ? whole(all)
				: byCashier.getOrDefault(onlyCashier, new LinkedHashMap<>());
		WatchRow total = row(new ArrayList<>(sessions.values()));
		total.setSessionIds(new ArrayList<>(sessions.keySet())); // 3.4.0, event log step 7: the links
		result.setWatchTotal(total);
		result.setWatchHiddenSessions(sessions.values().stream().filter(s -> s.hidden).count());
	}

	/** The names of these users: the sessions' cashiers as the lines say them, the others read. */
	private static Map<Long, String> names(List<SessionDashboardDTO> dashboards, Set<Long> ids,
			CashWatchRepository repository) {
		Map<Long, String> names = new HashMap<>();
		dashboards.stream().filter(d -> d.getCashierId() != null)
				.forEach(d -> names.putIfAbsent(d.getCashierId(), d.getCashierFullName()));
		List<Long> others = ids.stream().filter(id -> id != null && !names.containsKey(id)).collect(Collectors.toList());
		for (List<Long> chunk : SessionFiguresService.chunks(others)) {
			for (Object[] row : repository.userNames(chunk)) {
				names.put(id(row[0]), (String) (row[1] != null ? row[1] : row[2]));
			}
		}
		return names;
	}

	/** The numbers of each whole session: its users' together. */
	private static Map<Long, Session> whole(Map<Long, Map<Long, Session>> all) {
		Map<Long, Session> out = new LinkedHashMap<>();
		all.forEach((sessionId, users) -> {
			Session whole = new Session();
			users.values().forEach(whole::add);
			out.put(sessionId, whole);
		});
		return out;
	}

	/**
	 * 3.2.0, "Caisse en direct": the block's numbers of each session alone, by session id (the same counting as the
	 * page; the amounts of a hidden session left out as there).
	 */
	public static Map<Long, WatchRow> perSession(List<SessionDashboardDTO> dashboards,
			Map<Long, SessionFiguresService.Figures> figures, CashWatchRepository repository, boolean amountsVisible) {
		Map<Long, WatchRow> out = new LinkedHashMap<>();
		whole(byUser(dashboards, figures, repository, amountsVisible))
				.forEach((id, session) -> {
					WatchRow row = row(java.util.Collections.singletonList(session));
					row.getSessionIds().add(id); // 3.4.0, event log step 7: the links
					out.put(id, row);
				});
		return out;
	}

	/** The numbers of each user of one session; its cashier always has some, zeros when nothing. */
	private static final class Users {

		private final Map<Long, Session> numbers = new LinkedHashMap<>();
		private final Long cashierId;
		private final boolean hidden;

		Users(SessionDashboardDTO session, boolean amountsVisible) {
			cashierId = session.getCashierId();
			hidden = SessionAmounts.hidden(amountsVisible, session.getStatus());
			of(cashierId);
		}

		private Session of(Object userId) {
			return numbers.computeIfAbsent(userId == null ? cashierId : id(userId), id -> {
				Session s = new Session();
				s.hidden = hidden;
				return s;
			});
		}
	}

	/** Each session's numbers per user, by session id (every session of the dashboards). */
	private static Map<Long, Map<Long, Session>> byUser(List<SessionDashboardDTO> dashboards,
			Map<Long, SessionFiguresService.Figures> figures, CashWatchRepository repository, boolean amountsVisible) {
		Map<Long, Users> out = new LinkedHashMap<>();
		for (SessionDashboardDTO d : dashboards) {
			Users users = new Users(d, amountsVisible);
			out.put(d.getId(), users);
			SessionFiguresService.Figures whole = figures.get(d.getId());
			(whole == null ? new LinkedHashMap<Long, SessionFiguresService.Figures>() : whole.byUser(d.getCashierId()))
					.forEach((userId, f) -> {
				Session s = users.of(userId);
				s.tickets = f.salesCount();
				s.returnsCount = f.returnsCount();
				s.returnsAmount = bd(f.totalReturns());
				CashMovementTotals movements = f.movementTotals();
				s.expenseCount = movements.getDepenseCount();
				s.expenseAmount = movements.getDepenseTotal();
				s.withdrawalCount = movements.getPrelevementCount();
				s.withdrawalAmount = movements.getPrelevementTotal();
			});
		}
		List<TransactionStatus> excluded = java.util.Arrays.asList(TransactionStatus.PENDING, TransactionStatus.CANCELLED);
		for (List<Long> chunk : SessionFiguresService.chunks(out.keySet())) {
			for (Object[] row : repository.cancelledTickets(chunk, TransactionStatus.CANCELLED)) {
				Session s = out.get(id(row[0])).of(row[3]);
				s.cancelledCount += ((Number) row[1]).longValue();
				s.cancelledAmount = s.cancelledAmount.add(bd(row[2]));
			}
			for (Object[] row : repository.discountedLines(chunk, excluded)) {
				Session s = out.get(id(row[1])).of(row[9]);
				BigDecimal amount = bd(SessionReportService.ticketXzLineDiscount(line(row)));
				addDiscount(s, id(row[0]), amount, (String) row[3]);
			}
			for (Object[] row : repository.discountedTickets(chunk, excluded)) {
				addDiscount(out.get(id(row[1])).of(row[4]), id(row[0]), bd(row[2]), (String) row[3]);
			}
			for (Object[] row : repository.refusedAuthorisations(chunk)) {
				out.get(id(row[0])).of(row[2]).refused += ((Number) row[1]).longValue();
			}
		}
		Map<Long, Map<Long, Session>> result = new LinkedHashMap<>();
		out.forEach((sessionId, users) -> result.put(sessionId, users.numbers));
		return result;
	}

	private static void addDiscount(Session s, Long saleId, BigDecimal amount, String source) {
		if (amount.signum() == 0) {
			return;
		}
		s.discountTickets.add(saleId);
		s.discountAmount = s.discountAmount.add(amount);
		if (MANUAL.equals(source)) {
			s.manualTickets.add(saleId);
			s.manualAmount = s.manualAmount.add(amount);
		}
	}

	/** The row of some sessions: counts added; the amounts of a hidden session left out (its counts stay). */
	static WatchRow row(List<Session> sessions) {
		WatchRow row = new WatchRow();
		BigDecimal cancelled = BigDecimal.ZERO;
		BigDecimal returns = BigDecimal.ZERO;
		BigDecimal discount = BigDecimal.ZERO;
		BigDecimal manual = BigDecimal.ZERO;
		BigDecimal expense = BigDecimal.ZERO;
		BigDecimal withdrawal = BigDecimal.ZERO;
		for (Session s : sessions) {
			row.setTickets(row.getTickets() + s.tickets);
			row.setCancelledCount(row.getCancelledCount() + s.cancelledCount);
			cancelled = cancelled.add(s.cancelledAmount);
			row.setReturnsCount(row.getReturnsCount() + s.returnsCount);
			row.setDiscountTickets(row.getDiscountTickets() + s.discountTickets.size());
			discount = discount.add(s.discountAmount);
			row.setManualDiscountTickets(row.getManualDiscountTickets() + s.manualTickets.size());
			manual = manual.add(s.manualAmount);
			row.setExpenseCount(row.getExpenseCount() + s.expenseCount);
			row.setWithdrawalCount(row.getWithdrawalCount() + s.withdrawalCount);
			row.setRefusedAuthorisations(row.getRefusedAuthorisations() + s.refused);
			if (s.hidden) {
				row.setHiddenSessions(row.getHiddenSessions() + 1);
			} else {
				returns = returns.add(s.returnsAmount);
				expense = expense.add(s.expenseAmount);
				withdrawal = withdrawal.add(s.withdrawalAmount);
			}
		}
		row.setCancelledAmount(millimes(cancelled));
		row.setReturnsAmount(millimes(returns));
		row.setDiscountAmount(millimes(discount));
		row.setManualDiscountAmount(millimes(manual));
		row.setExpenseAmount(millimes(expense));
		row.setWithdrawalAmount(millimes(withdrawal));
		return row;
	}

	/** A line of discountedLines as a SalesLine, for SessionReportService.ticketXzLineDiscount. */
	static SalesLine line(Object[] row) {
		SalesLine line = new SalesLine();
		line.setDiscountAmount(row[2] != null ? ((Number) row[2]).doubleValue() : null);
		line.setDiscountSource((String) row[3]);
		line.setLineTotalIncludingVat(row[4] != null ? ((Number) row[4]).doubleValue() : null);
		line.setDiscountPercentage(row[5] != null ? ((Number) row[5]).doubleValue() : null);
		line.setUnitPriceIncludingVat(row[6] != null ? ((Number) row[6]).doubleValue() : null);
		line.setQuantity(row[7] instanceof BigDecimal ? (BigDecimal) row[7]
				: row[7] != null ? BigDecimal.valueOf(((Number) row[7]).doubleValue()) : null);
		if (row[8] != null) {
			Item item = new Item();
			item.setItemCode((String) row[8]);
			line.setItem(item);
		}
		return line;
	}

	private static Long id(Object value) {
		return value == null ? null : ((Number) value).longValue();
	}

	private static BigDecimal bd(Object value) {
		return value instanceof Number ? BigDecimal.valueOf(((Number) value).doubleValue()) : BigDecimal.ZERO;
	}

	private static double millimes(BigDecimal value) {
		return value.setScale(3, RoundingMode.HALF_UP).doubleValue();
	}
}
