package com.digithink.zsretail.store.cashdifference;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.store.cashdifference.CashDifferencesDTO.CashierRow;
import com.digithink.zsretail.store.service.SessionAmounts;
import com.digithink.zsretail.store.cashdifference.CashDifferencesDTO.Line;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.cashierchange.dto.DifferencePartDTO;
import com.digithink.zsretail.store.cashierchange.service.DifferenceParts;
import com.digithink.zsretail.store.cashierchange.service.HolderDifferences;
import com.digithink.zsretail.store.cashierchange.service.SessionOpeners;
import com.digithink.zsretail.store.cashmovement.dto.OpeningUnverifiedDTO;
import com.digithink.zsretail.store.cashmovement.service.DrawerHandoverService;
import com.digithink.zsretail.store.dto.SessionDashboardDTO;
import com.digithink.zsretail.store.repository.SessionFiguresRepository;
import com.digithink.zsretail.store.service.SessionFiguresService;

/**
 * 3.2.0, the differences, step B: the page "Écarts de caisse" (docs/modules/cash-sessions.md, "Cash differences"). Read
 * only, nothing stored, no rule of its own: each session's numbers are the Sessions list's line
 * (SessionFiguresService.dashboards, SessionDashboardDTO.fromEntity), the écart d'ouverture the list's, the opening
 * without the previous session finally closed the row kept at that opening (cashier_session_opening_unverified).
 */
@Service
public class CashDifferencesService {

	/** A difference below half a millime is none (the values are rounded to the millime; the list's rule for the écart). */
	static final double ZERO = 0.0005;

	@Autowired
	private SessionFiguresRepository figures;

	@Autowired
	private SessionFiguresService sessionFigures;

	@Autowired(required = false)
	private DrawerHandoverService drawerHandoverService;

	/** 3.9.0: who opened a session for its POS machine; null: each cashier opened his own. */
	@Autowired(required = false)
	private SessionOpeners sessionOpeners;

	/** 3.9.0, step 6 B5: whose a difference is; null: never split. */
	@Autowired(required = false)
	private HolderDifferences holderDifferences;

	/** Step C: the block "À surveiller" (cancelled tickets, discounts, refused authorisations). */
	@Autowired
	private CashWatchRepository watchRepository;

	/** The period and filters (from and to both included, as the Sessions list's dates). */
	public static final class Filter {
		final LocalDate from;
		final LocalDate to;
		final Long posMachineId;
		final Long cashierId;
		/**
		 * The switch "Afficher les sessions en attente de clôture" (off by default): off, a session whose only reason
		 * is to wait for its clôture is not listed (a customer that never does the clôture would see every session).
		 */
		final boolean showPending;

		public Filter(LocalDate from, LocalDate to, Long posMachineId, Long cashierId) {
			this(from, to, posMachineId, cashierId, false);
		}

		public Filter(LocalDate from, LocalDate to, Long posMachineId, Long cashierId, boolean showPending) {
			this.from = from;
			this.to = to;
			this.posMachineId = posMachineId;
			this.cashierId = cashierId;
			this.showPending = showPending;
		}
	}

	/** Every listed line and the summary of the period (no paging: the Excel file and the page's numbers). */
	public CashDifferencesDTO all(Filter filter, boolean amountsVisible) {
		List<CashierSession> sessions = figures.openedBetween(filter.from.atStartOfDay(), filter.to.atTime(23, 59, 59),
				filter.cashierId, filter.posMachineId);
		// the figures read once for the lines and the block "À surveiller" (step C)
		Map<Long, SessionFiguresService.Figures> sessionsFigures = sessionFigures
				.of(sessions.stream().map(CashierSession::getId).collect(Collectors.toList()));
		List<SessionDashboardDTO> dashboards = sessionFigures.dashboards(sessions, sessionsFigures);
		// 3.9.0: with a filter on a cashier, the sessions he opened and does not hold too: their opening part alone
		List<CashierSession> openedForOthers = sessionOpeners == null || filter.cashierId == null ? new ArrayList<>()
				: sessionOpeners.openedForOthers(filter.from.atStartOfDay(), filter.to.atTime(23, 59, 59), filter.cashierId,
						filter.posMachineId);
		// a session he opened and held before another cashier is in the first list already, his opening part with it
		Set<Long> held = sessions.stream().map(CashierSession::getId).collect(Collectors.toSet());
		openedForOthers = openedForOthers.stream().filter(s -> !held.contains(s.getId())).collect(Collectors.toList());
		Map<Long, HolderDifferences.Split> splits = holderDifferences == null ? new HashMap<>()
				: holderDifferences.of(sessions, amountsVisible);
		Map<Long, CashierSession> sessionsById = sessions.stream().collect(Collectors.toMap(CashierSession::getId, s -> s));
		List<SessionDashboardDTO> othersDashboards = openedForOthers.isEmpty() ? new ArrayList<>()
				: sessionFigures.dashboards(openedForOthers, sessionFigures
						.of(openedForOthers.stream().map(CashierSession::getId).collect(Collectors.toList())));
		List<Long> ids = Stream.concat(sessions.stream(), openedForOthers.stream()).map(CashierSession::getId)
				.collect(Collectors.toList());
		Map<Long, UserAccount> openers = sessionOpeners == null ? new HashMap<>() : sessionOpeners.of(ids);
		Map<Long, OpeningUnverifiedDTO> unverified = new HashMap<>();
		if (drawerHandoverService != null) {
			for (List<Long> chunk : SessionFiguresService.chunks(ids)) {
				unverified.putAll(drawerHandoverService.unverifiedBySession(chunk));
			}
		}
		CashDifferencesDTO result = new CashDifferencesDTO();
		result.setFrom(filter.from);
		result.setTo(filter.to);
		result.setPosMachineId(filter.posMachineId);
		result.setCashierId(filter.cashierId);
		result.setPeriodSessions(ids.size());
		result.setAmountsHidden(!amountsVisible);
		List<Line> lines = new ArrayList<>();
		for (SessionDashboardDTO dashboard : dashboards) {
			Line line = openedBy(line(dashboard, unverified.get(dashboard.getId()), amountsVisible,
					DifferenceParts.all(sessionsById.get(dashboard.getId()), splits.get(dashboard.getId()),
							dashboard.getCashDifference(), dashboard.getResponsibleDifference())),
					openers.get(dashboard.getId()));
			if (line != null && filter.cashierId != null && line.getOpenedById() != null
					&& !filter.cashierId.equals(line.getOpenedById())) {
				line = holderPart(line); // another user opened it: the opening part is not this cashier's
			}
			if (line != null) {
				lines.add(line);
			}
		}
		for (SessionDashboardDTO dashboard : othersDashboards) {
			Line line = openedBy(line(dashboard, unverified.get(dashboard.getId()), amountsVisible, null),
					openers.get(dashboard.getId()));
			if (line != null && (line = openingPart(line)) != null) {
				lines.add(line);
			}
		}
		if (!othersDashboards.isEmpty()) {
			lines.sort(Comparator.comparing(Line::getOpenedAt).thenComparing(Line::getSessionId).reversed());
		}
		// the switch off: the sessions waiting for their clôture with no other reason are left out of the lines only; the
		// summary keeps them (their counts; they add nothing to a sum: no difference, no écart)
		List<Line> listed = filter.showPending ? lines
				: lines.stream().filter(CashDifferencesService::hasOtherReason).collect(Collectors.toList());
		result.setShowPending(filter.showPending);
		result.setContent(listed);
		result.setListedSessions(listed.size());
		result.setTotalElements(listed.size());
		result.setHiddenClosingDifferences(lines.stream().filter(Line::isClosingDifferenceHidden).count());
		result.setHiddenOpeningGaps(lines.stream().filter(Line::isOpeningGapHidden).count()); // 3.2.0
		long shared = listed.stream().filter(line -> line.getSharedCashiers() != null).count(); // 3.9.0, step 5
		result.setSharedClosingDifferences(shared > 0 ? shared : null);
		summary(result, lines, listed, filter.cashierId);
		CashWatch.fill(result, dashboards, sessionsFigures, watchRepository, amountsVisible, filter.cashierId);
		// "Par caissier" has every cashier of the period, a row of zeros for one with nothing
		addCashiersWithNothing(result, cashiersOf(result, dashboards, splits, filter.cashierId));
		return result;
	}

	/**
	 * Who has a row in "Par caissier" whatever they have: the sessions' cashiers and, 3.9.0, those a count names; with a
	 * filter, its cashier alone ("À surveiller" knows their name).
	 */
	private static Map<Long, String> cashiersOf(CashDifferencesDTO result, List<SessionDashboardDTO> dashboards,
			Map<Long, HolderDifferences.Split> splits, Long onlyCashier) {
		Map<Long, String> names = new LinkedHashMap<>();
		if (onlyCashier != null) {
			result.getWatch().forEach(row -> names.put(row.getCashierId(), row.getCashierName()));
			return names;
		}
		// a session without a cashier makes no row of zeros without a name
		dashboards.stream().filter(d -> d.getCashierId() != null)
				.forEach(d -> names.putIfAbsent(d.getCashierId(), d.getCashierFullName()));
		splits.values().stream().filter(HolderDifferences.Split::isCounted).flatMap(s -> s.getParts().stream())
				.flatMap(p -> p.getCashiers().stream()).forEach(c -> names.putIfAbsent(c.getId(), SessionOpeners.name(c)));
		return names;
	}

	/** The period's cashiers missing from "Par caissier" (no line with a reason), with zeros, in the rows' order. */
	static void addCashiersWithNothing(CashDifferencesDTO result, Map<Long, String> names) {
		List<CashierRow> rows = new ArrayList<>(result.getCashiers());
		names.forEach((id, name) -> {
			if (rows.stream().noneMatch(r -> Objects.equals(r.getCashierId(), id))) {
				CashierRow row = new CashierRow();
				row.setCashierId(id);
				row.setCashierName(name);
				rows.add(row);
			}
		});
		rows.sort(CASHIER_ORDER);
		result.setCashiers(rows);
	}

	/** By name (case ignored), then id: the order of "Par caissier" and "À surveiller". */
	static final Comparator<CashierRow> CASHIER_ORDER = Comparator
			.comparing((CashierRow r) -> r.getCashierName() == null ? "" : r.getCashierName(), String.CASE_INSENSITIVE_ORDER)
			.thenComparing(r -> r.getCashierId() == null ? 0L : r.getCashierId());

	/** One page of the lines (newest first), with the summary of the whole period. */
	public CashDifferencesDTO page(Filter filter, boolean amountsVisible, int page, int size) {
		CashDifferencesDTO result = all(filter, amountsVisible);
		int pageSize = Math.max(1, size);
		int pageNumber = Math.max(0, page);
		List<Line> lines = result.getContent();
		int start = Math.min(lines.size(), pageNumber * pageSize);
		result.setContent(new ArrayList<>(lines.subList(start, Math.min(lines.size(), start + pageSize))));
		result.setNumber(pageNumber);
		result.setSize(pageSize);
		result.setTotalPages((int) Math.ceil(lines.size() / (double) pageSize));
		return result;
	}

	/**
	 * The session's line, or null when it has none of the five reasons: a difference at the fermeture, a difference at the
	 * clôture, an écart d'ouverture, opened without the previous session finally closed, closed and not yet finally
	 * closed. Without "Voir montants session" the fermeture's difference of a session not finally closed is hidden (the
	 * Sessions list masks it until the responsible's blind count); the session stays listed (a CLOSED one always is).
	 * 3.9.0: a session whose parts are not all 0 is listed too, its own difference 0 (-2 of one, +2 of the next).
	 *
	 * @param parts its differences in their parts; null: no count, or hidden
	 */
	static Line line(SessionDashboardDTO dashboard, OpeningUnverifiedDTO unverified, boolean amountsVisible,
			List<DifferencePartDTO> parts) {
		boolean pending = dashboard.getStatus() == SessionStatus.CLOSED;
		boolean hidden = SessionAmounts.hidden(amountsVisible, dashboard.getStatus());
		// 3.2.0: the écart d'ouverture of a session not finally closed is hidden without the right (the opening cash enters
		// the expected cash) and, as the hidden fermeture difference, is no reason: listing an OPENED session for it alone
		// would tell that it is not 0
		Double openingGap = hidden ? null : dashboard.getOpeningGap();
		boolean listed = nonZero(dashboard.getCashDifference()) || nonZero(dashboard.getResponsibleDifference())
				|| nonZero(openingGap) || unverified != null || pending || differs(parts);
		if (!listed) {
			return null;
		}
		Line line = new Line();
		line.setSessionId(dashboard.getId());
		line.setSessionNumber(dashboard.getSessionNumber());
		line.setOpenedAt(dashboard.getOpenedAt());
		line.setClosedAt(dashboard.getClosedAt());
		line.setCashierId(dashboard.getCashierId());
		line.setCashierName(dashboard.getCashierFullName());
		line.setPosMachineName(dashboard.getPosMachineName());
		line.setStatus(dashboard.getStatus());
		if (hidden && dashboard.getCashDifference() != null) {
			line.setClosingDifferenceHidden(true);
		} else {
			line.setClosingDifference(dashboard.getCashDifference());
		}
		line.setFinalClosingDifference(dashboard.getResponsibleDifference());
		line.setOpeningGap(openingGap);
		line.setOpeningGapHidden(hidden && dashboard.getOpeningGap() != null);
		line.setOpenedWithoutFinalClosing(unverified);
		line.setPendingFinalClosing(pending);
		if (nonZero(line.getClosingDifference()) || nonZero(line.getFinalClosingDifference())
				|| line.isClosingDifferenceHidden()) {
			line.setSharedCashiers(dashboard.getCashierNames()); // 3.9.0, step 5: null with one cashier
		}
		if (parts != null) { // step 6: those who share a part, not the whole session
			line.setDifferenceParts(parts);
			List<String> sharing = parts.stream().filter(p -> p.isShared() && !p.isNothing())
					.flatMap(p -> p.getCashiers().stream()).distinct().collect(Collectors.toList());
			line.setSharedCashiers(sharing.isEmpty() ? null : sharing);
		}
		return line;
	}

	private static boolean differs(List<DifferencePartDTO> parts) {
		return parts != null && parts.stream().anyMatch(p -> !p.isNothing());
	}

	/**
	 * A reason other than waiting for the clôture. A fermeture difference hidden (without "Voir montants session") is
	 * not one: listing only the waiting sessions whose hidden difference is not 0 would tell the responsible which
	 * drawers are off before his blind count.
	 */
	static boolean hasOtherReason(Line line) {
		return nonZero(line.getClosingDifference()) || nonZero(line.getFinalClosingDifference())
				|| nonZero(line.getOpeningGap()) || line.getOpenedWithoutFinalClosing() != null
				|| differs(line.getDifferenceParts());
	}

	// ─── 3.9.0: a session opened by another user than its cashier ────

	/** The line with its opener, when he is not the session's cashier (else as it is). */
	static Line openedBy(Line line, UserAccount opener) {
		if (line != null && opener != null && !Objects.equals(opener.getId(), line.getCashierId())) {
			line.setOpenedById(opener.getId());
			line.setOpenedByName(SessionOpeners.name(opener));
		}
		return line;
	}

	/** What is the opener's of a line: the écart d'ouverture and the opening without the previous clôture; null: neither. */
	static Line openingPart(Line line) {
		Line part = copy(line);
		part.setClosingDifference(null);
		part.setClosingDifferenceHidden(false);
		part.setFinalClosingDifference(null);
		part.setPendingFinalClosing(false);
		part.setSharedCashiers(null);
		part.setDifferenceParts(null);
		return nonZero(part.getOpeningGap()) || part.getOpenedWithoutFinalClosing() != null ? part : null;
	}

	/** What is the holder's of a line another user opened: the closing's numbers; null: nothing. */
	static Line holderPart(Line line) {
		Line part = copy(line);
		part.setOpeningGap(null);
		part.setOpeningGapHidden(false);
		part.setOpenedWithoutFinalClosing(null);
		part.setOpenedById(null);
		part.setOpenedByName(null);
		return nonZero(part.getClosingDifference()) || part.isClosingDifferenceHidden()
				|| nonZero(part.getFinalClosingDifference()) || part.isPendingFinalClosing()
				|| differs(part.getDifferenceParts()) ? part : null;
	}

	private static Line copy(Line line) {
		Line copy = new Line();
		BeanUtils.copyProperties(line, copy);
		return copy;
	}

	/**
	 * Step 6 B5: a line with a count, cut for each user its parts count for: their differences added, so one user has one
	 * value per session; the opening and the waiting for the clôture stay with its last cashier.
	 */
	private static List<Line> partsPerUser(Line line) {
		Map<Long, Line> users = new LinkedHashMap<>();
		Function<Long, Line> user = id -> users.computeIfAbsent(id, none -> {
			Line part = copy(line);
			part.setClosingDifference(line.getClosingDifference() == null ? null : Double.valueOf(0));
			part.setFinalClosingDifference(line.getFinalClosingDifference() == null ? null : Double.valueOf(0));
			if (!Objects.equals(id, line.getCashierId())) {
				part.setCashierId(id);
				part.setOpeningGap(null);
				part.setOpenedWithoutFinalClosing(null);
				part.setPendingFinalClosing(false);
			}
			part.setDifferenceParts(null);
			return part;
		});
		user.apply(line.getCashierId());
		for (DifferencePartDTO p : line.getDifferenceParts()) {
			Line part = user.apply(p.getCashierId());
			part.setCashierName(p.getCashierId() == null ? part.getCashierName() : p.getCashierName());
			part.setClosingDifference(plus(part.getClosingDifference(), p.getClosingDifference()));
			part.setFinalClosingDifference(plus(part.getFinalClosingDifference(), p.getFinalClosingDifference()));
		}
		return users.values().stream().filter(p -> hasOtherReason(p) || p.isPendingFinalClosing())
				.collect(Collectors.toList());
	}

	private static Double plus(Double sum, Double part) {
		return sum == null || part == null ? sum : Double.valueOf(Quantities.roundAmount(sum + part));
	}

	/**
	 * The lines of each user of "Par caissier", by user id: a line another user opened is cut in its two parts, one with a
	 * count by its parts.
	 */
	private static Map<Long, List<Line>> byUser(List<Line> lines, Map<Long, String> names) {
		Map<Long, List<Line>> byUser = new LinkedHashMap<>();
		for (Line line : lines) {
			Line holders = line.getOpenedById() == null ? line : holderPart(line);
			for (Line part : holders == null ? Collections.<Line>emptyList()
					: holders.getDifferenceParts() == null ? Collections.singletonList(holders) : partsPerUser(holders)) {
				byUser.computeIfAbsent(part.getCashierId(), id -> new ArrayList<>()).add(part);
				names.putIfAbsent(part.getCashierId(), part.getCashierName());
			}
			Line openers = line.getOpenedById() == null ? null : openingPart(line);
			if (openers != null) {
				byUser.computeIfAbsent(line.getOpenedById(), id -> new ArrayList<>()).add(openers);
				names.putIfAbsent(line.getOpenedById(), line.getOpenedByName());
			}
		}
		return byUser;
	}

	static boolean nonZero(Double value) {
		return value != null && Math.abs(value) >= ZERO;
	}

	/**
	 * One row per cashier of the lines (by name, then id), and the total: the signed sums and the shortages alone, the
	 * counts of every line with a reason (the waiting ones too, whatever the switch); "sessions" counts the listed ones.
	 * With a filter on a cashier ({@code onlyCashier}), their row alone and their total: a session they held with others is
	 * listed whole, what is the others' is not summed.
	 */
	static void summary(CashDifferencesDTO result, List<Line> lines, List<Line> listed, Long onlyCashier) {
		Map<Long, String> names = new HashMap<>();
		Map<Long, List<Line>> listedByUser = byUser(listed, names);
		Map<Long, List<Line>> linesByUser = byUser(lines, names);
		if (onlyCashier != null) {
			linesByUser.keySet().retainAll(Collections.singleton(onlyCashier));
		}
		List<CashierRow> rows = linesByUser.entrySet().stream().map(user -> {
			CashierRow row = row(user.getValue());
			row.setCashierId(user.getKey());
			row.setCashierName(names.get(user.getKey()));
			return row;
		}).sorted(Comparator.comparing((CashierRow r) -> r.getCashierName() == null ? "" : r.getCashierName(),
						String.CASE_INSENSITIVE_ORDER).thenComparing(r -> r.getCashierId() == null ? 0L : r.getCashierId()))
				.collect(Collectors.toList());
		// distinct: who opened a session and held it later has two parts of it
		rows.forEach(r -> r.setSessions(listedByUser.getOrDefault(r.getCashierId(), new ArrayList<>()).stream()
				.map(Line::getSessionId).distinct().count()));
		result.setCashiers(rows);
		CashierRow total = row(onlyCashier == null ? lines : linesByUser.getOrDefault(onlyCashier, new ArrayList<>()));
		total.setPendingFinalClosing(lines.stream().filter(Line::isPendingFinalClosing).count());
		total.setSessions(listed.size());
		result.setTotal(total);
	}

	private static CashierRow row(List<Line> lines) {
		CashierRow row = new CashierRow();
		row.setSessions(lines.size());
		row.setClosingTotal(sum(lines, Line::getClosingDifference, false));
		row.setClosingShortage(sum(lines, Line::getClosingDifference, true));
		row.setFinalClosingTotal(sum(lines, Line::getFinalClosingDifference, false));
		row.setFinalClosingShortage(sum(lines, Line::getFinalClosingDifference, true));
		row.setOpeningGapTotal(sum(lines, Line::getOpeningGap, false));
		row.setOpeningGapShortage(sum(lines, Line::getOpeningGap, true));
		row.setOpenedWithoutFinalClosing(lines.stream().filter(l -> l.getOpenedWithoutFinalClosing() != null).count());
		row.setPendingFinalClosing(lines.stream().filter(Line::isPendingFinalClosing).count());
		return row;
	}

	/** The values' sum to the millime (BigDecimal: no 0.1 + 0.2), or of the negative ones alone. */
	private static double sum(List<Line> lines, Function<Line, Double> field, boolean negativeOnly) {
		BigDecimal sum = BigDecimal.ZERO;
		for (Line line : lines) {
			Double value = field.apply(line);
			if (nonZero(value) && (!negativeOnly || value < 0)) {
				sum = sum.add(BigDecimal.valueOf(value));
			}
		}
		return sum.setScale(3, RoundingMode.HALF_UP).doubleValue();
	}
}
