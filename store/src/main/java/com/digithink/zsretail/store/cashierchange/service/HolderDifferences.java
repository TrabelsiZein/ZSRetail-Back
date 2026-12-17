package com.digithink.zsretail.store.cashierchange.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.CounterType;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.cashierchange.model.CountState;
import com.digithink.zsretail.store.cashierchange.repository.CashierChangeRepository;
import com.digithink.zsretail.store.repository.PaymentChangeLogRepository;
import com.digithink.zsretail.store.repository.SessionCashCountRepository;
import com.digithink.zsretail.store.service.SessionAmounts;
import com.digithink.zsretail.store.service.SessionFiguresService;

/**
 * 3.9.0, "passation de caisse" step 6 (docs/modules/cashier-change.md, "The difference per cashier"): the one place that
 * splits a session's CASH difference between the cashiers who held its drawer. Computed at each read, nothing stored.
 * <p>
 * The gap of a count is counted - expected, both of the whole session; a part is the gap at a count less the gap at the
 * count before it (0 at the opening), so the parts always add up to the session's difference. A stretch without a count
 * (skipped, or missing and never counted) goes on until the next one: its cashiers share one part. The other payment
 * methods are not split.
 * <p>
 * The expected cash a count froze is corrected here, never in the table, by the payment methods changed since on tickets
 * paid before it: the correction stays with who held the drawer when the ticket was paid.
 */
@Component
public class HolderDifferences {

	/** Below half a millime, no difference. */
	private static final double ZERO = 0.0005;

	private final CashierChangeRepository changes;
	private final PaymentChangeLogRepository paymentChanges;
	private final SessionCashCountRepository cashCounts;

	public HolderDifferences(CashierChangeRepository changes, PaymentChangeLogRepository paymentChanges,
			SessionCashCountRepository cashCounts) {
		this.changes = changes;
		this.paymentChanges = paymentChanges;
		this.cashCounts = cashCounts;
	}

	/** A part of the difference: one cashier's, or shared by those of a stretch without a count. */
	public static final class Part {

		private final List<UserAccount> cashiers;
		private final UserAccount last;
		private final double difference;
		private final boolean afterClosing;

		private Part(Collection<UserAccount> cashiers, UserAccount last, double difference, boolean afterClosing) {
			this.cashiers = new ArrayList<>(cashiers);
			this.last = last;
			this.difference = Quantities.roundAmount(difference);
			this.afterClosing = afterClosing;
		}

		/** In the order they held the drawer. */
		public List<UserAccount> getCashiers() {
			return cashiers;
		}

		public List<String> names() {
			return cashiers.stream().map(SessionOpeners::name).collect(Collectors.toList());
		}

		public boolean isShared() {
			return cashiers.size() > 1;
		}

		/** Who held the drawer last in this stretch: who a shared part counts for where one name is needed. */
		public UserAccount getLast() {
			return last;
		}

		/** counted - expected since the count before: below 0, cash is missing. */
		public double getDifference() {
			return difference;
		}

		/** Found by the responsible at the clôture, after the cashier's own closing. */
		public boolean isAfterClosing() {
			return afterClosing;
		}
	}

	/** A session's difference in its parts, in the order of time. */
	public static final class Split {

		private final List<Part> parts;
		private final boolean counted;

		private Split(List<Part> parts, boolean counted) {
			this.parts = parts;
			this.counted = counted;
		}

		public List<Part> getParts() {
			return parts;
		}

		/** The drawer was counted at least once before the closing; false: one part, the whole difference. */
		public boolean isCounted() {
			return counted;
		}

		/** The session's cash difference: the parts' sum. An open session's, as far as its last count. */
		public double getDifference() {
			return Quantities.roundAmount(parts.stream().mapToDouble(Part::getDifference).sum());
		}
	}

	/** The closing cashier's own part, for the check and the event of the closing. */
	public static final class Closing {

		private final Part part;
		private final double expected;

		private Closing(Part part, double expected) {
			this.part = part;
			this.expected = expected;
		}

		public Part getPart() {
			return part;
		}

		/** What the drawer should hold for this part alone: the session's expected cash and the gap of the last count. */
		public double getExpected() {
			return expected;
		}
	}

	/**
	 * The differences of these sessions, by session id, for a user who sees amounts or not ("Voir montants session"): a
	 * session whose amounts are hidden from them (not finally closed, SessionAmounts) is not in it. Nor is an open session
	 * without a count, or a closed one without an expected cash: there is no difference to say.
	 */
	public Map<Long, Split> of(Collection<CashierSession> sessions, boolean amountsVisible) {
		Map<Long, CashierSession> shown = new LinkedHashMap<>();
		sessions.stream().filter(s -> !SessionAmounts.hidden(amountsVisible, s.getStatus()))
				.forEach(s -> shown.put(s.getId(), s));
		Map<Long, Walk> walks = walks(shown.keySet());
		Map<Long, Cash> cash = cash(shown.values().stream().filter(s -> s.getStatus() != SessionStatus.OPENED)
				.map(CashierSession::getId).collect(Collectors.toList()));
		Map<Long, Split> out = new HashMap<>();
		shown.forEach((id, session) -> {
			Split split = split(session, walks.getOrDefault(id, new Walk()), cash.getOrDefault(id, new Cash()));
			if (split != null) {
				out.put(id, split);
			}
		});
		return out;
	}

	private static Split split(CashierSession session, Walk walk, Cash cash) {
		List<Part> parts = new ArrayList<>(walk.parts);
		if (session.getStatus() == SessionStatus.OPENED) {
			return walk.counted ? new Split(parts, true) : null;
		}
		if (session.getRealCash() == null) {
			return null;
		}
		double closing = gap(cash.ofCashier(session), session.getRealCash());
		Double found = session.getStatus() == SessionStatus.TERMINATED ? cash.ofResponsible(session) : null;
		double last = found == null ? closing : gap(found, session.getRealCash());
		if (!walk.counted) {
			parts.add(new Part(walk.holders(session), walk.last(session), last, false));
			return new Split(parts, false);
		}
		parts.add(new Part(walk.holders(session), walk.last(session), closing - walk.gap, false));
		if (Math.abs(last - closing) >= ZERO) {
			parts.add(new Part(alone(session.getCashier()), session.getCashier(), last - closing, true));
		}
		return new Split(parts, true);
	}

	/**
	 * The part of who closes the session now, with what they counted; null when the session has no count: the closing is
	 * then the whole session's, as before 3.9.0.
	 */
	public Closing ofClosing(CashierSession session, double expected, double counted) {
		Walk walk = walks(Collections.singletonList(session.getId())).get(session.getId());
		if (walk == null || !walk.counted) {
			return null;
		}
		return new Closing(new Part(walk.holders(session), walk.last(session), gap(counted, expected) - walk.gap, false),
				Quantities.roundAmount(expected + walk.gap));
	}

	/**
	 * The gap the session had at its last count, 0 without one: what the event of a count takes off, so that it does not
	 * say again the difference of the one before.
	 */
	double lastGap(CashierSession session) {
		Walk walk = walks(Collections.singletonList(session.getId())).get(session.getId());
		return walk == null ? 0 : walk.gap;
	}

	// ─── The lines of cashier_change ─────────────────────────────────

	/** A session's lines read in order: the parts its counts closed, and the stretch that goes on. */
	private static final class Walk {

		private final List<Part> parts = new ArrayList<>();
		private final Map<Long, UserAccount> stretch = new LinkedHashMap<>();
		private UserAccount last;
		private double gap;
		private boolean counted;

		private void line(Object[] row, List<Object[]> methodChanges) {
			held((UserAccount) row[3]);
			if (row[5] == CountState.COUNTED) {
				double now = gap((Double) row[6], (Double) row[7] + moved(methodChanges, (LocalDateTime) row[2]));
				parts.add(new Part(stretch.values(), last, now - gap, false));
				gap = now;
				counted = true;
				stretch.clear();
			}
			held((UserAccount) row[4]);
		}

		private void held(UserAccount cashier) {
			if (cashier != null) {
				stretch.putIfAbsent(cashier.getId(), cashier);
				last = cashier;
			}
		}

		/** Who held the drawer since the last count; a session without a line: its cashier. */
		private Collection<UserAccount> holders(CashierSession session) {
			return stretch.isEmpty() ? alone(session.getCashier()) : stretch.values();
		}

		private UserAccount last(CashierSession session) {
			return stretch.isEmpty() ? session.getCashier() : last;
		}
	}

	private Map<Long, Walk> walks(Collection<Long> sessionIds) {
		Map<Long, List<Object[]>> lines = new HashMap<>();
		List<Long> counted = new ArrayList<>();
		for (List<Long> chunk : SessionFiguresService.chunks(sessionIds)) {
			for (Object[] row : changes.linesOf(chunk)) {
				Long id = ((Number) row[0]).longValue();
				lines.computeIfAbsent(id, none -> new ArrayList<>()).add(row);
				if (row[5] == CountState.COUNTED && !counted.contains(id)) {
					counted.add(id);
				}
			}
		}
		Map<Long, List<Object[]>> methodChanges = new HashMap<>();
		for (List<Long> chunk : SessionFiguresService.chunks(counted)) {
			for (Object[] row : paymentChanges.methodChangesOf(chunk)) {
				methodChanges.computeIfAbsent(((Number) row[0]).longValue(), none -> new ArrayList<>()).add(row);
			}
		}
		Map<Long, Walk> walks = new HashMap<>();
		lines.forEach((id, rows) -> {
			Walk walk = new Walk();
			rows.forEach(row -> walk.line(row, methodChanges.getOrDefault(id, Collections.emptyList())));
			walks.put(id, walk);
		});
		return walks;
	}

	/**
	 * What the payment methods changed after a count moved in the cash expected at that count: the tickets paid before it
	 * only. As CashierSessionService.expectedCash: a cash payment adds its amount, the change given is taken off.
	 */
	private static double moved(List<Object[]> methodChanges, LocalDateTime countedAt) {
		double moved = 0;
		for (Object[] row : methodChanges) {
			LocalDateTime paidAt = (LocalDateTime) row[1];
			LocalDateTime changedAt = (LocalDateTime) row[2];
			if (!paidAt.isAfter(countedAt) && changedAt.isAfter(countedAt)) {
				double amount = amount(row[3]);
				moved += row[5] == PaymentMethodType.CLIENT_ESPECES ? amount : 0;
				moved -= row[4] == PaymentMethodType.CLIENT_ESPECES ? amount : 0;
				moved -= amount(row[7]) - amount(row[6]);
			}
		}
		return moved;
	}

	// ─── The cash counted at the closing and at the clôture ──────────

	/** The cash of a session's count rows: the cash method's and those without a method, as at the closing. */
	private static final class Cash {

		private final Map<CounterType, Double> byCounter = new HashMap<>();

		/** The closing cashier's; nothing counted is 0, as at the closing. */
		private double ofCashier(CashierSession session) {
			return byCounter.getOrDefault(CounterType.POS_USER, amount(session.getPosUserClosureCash()));
		}

		/** The responsible's, from their rows, else the total they gave; null: none. */
		private Double ofResponsible(CashierSession session) {
			return byCounter.getOrDefault(CounterType.RESPONSIBLE, session.getResponsibleClosureCash());
		}
	}

	private Map<Long, Cash> cash(Collection<Long> sessionIds) {
		Map<Long, Cash> out = new HashMap<>();
		for (List<Long> chunk : SessionFiguresService.chunks(sessionIds)) {
			for (Object[] row : cashCounts.countRowsOf(chunk)) {
				boolean cash = row[2] == null || row[3] == PaymentMethodType.CLIENT_ESPECES;
				out.computeIfAbsent(((Number) row[0]).longValue(), none -> new Cash()).byCounter
						.merge((CounterType) row[1], cash ? amount(row[4]) : 0, Double::sum);
			}
		}
		return out;
	}

	private static double gap(double counted, double expected) {
		return Quantities.roundAmount(counted - expected);
	}

	private static double amount(Object value) {
		return value == null ? 0 : ((Number) value).doubleValue();
	}

	private static List<UserAccount> alone(UserAccount cashier) {
		return cashier == null ? Collections.emptyList() : Collections.singletonList(cashier);
	}
}
