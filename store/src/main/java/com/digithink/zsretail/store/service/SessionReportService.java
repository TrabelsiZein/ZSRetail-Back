package com.digithink.zsretail.store.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.CounterType;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.model.enumeration.ReturnType;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.repository.PaymentRepository;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.store.dto.SessionReportTicketDTO;
import com.digithink.zsretail.store.dto.SessionReportTicketDTO.ControlLine;
import com.digithink.zsretail.store.dto.SessionReportTicketDTO.PaymentLine;
import com.digithink.zsretail.store.dto.SessionReportTicketDTO.VatLine;
import com.digithink.zsretail.store.dto.SessionReportTicketDTO.Verification;
import com.digithink.zsretail.store.model.SessionCashCount;
import com.digithink.zsretail.store.repository.PaymentChangeLogRepository;
import com.digithink.zsretail.store.repository.ScannedTicketPaymentRepository;
import com.digithink.zsretail.store.repository.SessionCashCountRepository;
import com.digithink.zsretail.store.cashmovement.repository.CashMovementRepository;
import com.digithink.zsretail.store.cashmovement.service.CashMovementTotals;
import com.digithink.zsretail.store.posmachine.service.SessionPosMachineService;

/**
 * 3.1.0: the session ticket X (session OPENED) and Z (CLOSED or TERMINATED), read-only: nothing is written, and the
 * session methods of CashierSessionService are only called, never changed (docs/modules/cash-sessions.md).
 * <ul>
 * <li>Sales: the tickets of the session, PENDING and CANCELLED left out, as in the session pages.</li>
 * <li>VAT per rate: the lines' TTC per rate times (ticket total - fiscal stamp) / goods TTC of the ticket, so the
 * ticket discount and the loyalty points (never spread on the lines) are spread over the rates; HT = TTC / (1 + rate),
 * VAT = TTC - HT, rounded to the millime so that HT + VAT + stamp = total TTC exactly.</li>
 * <li>Payments: per method; the cash net of the change given on the tickets that had a cash payment.</li>
 * <li>Control: the expected cash is the stored realCash of a closed or terminated session (recomputed when an admin
 * changes a payment method), else calculateRealCash through getExpectedCash; the count is the cashier's (POS_USER
 * rows, the float's rows without method count as cash).</li>
 * </ul>
 */
@Service
public class SessionReportService {

	static final List<TransactionStatus> EXCLUDED = Arrays.asList(TransactionStatus.PENDING,
			TransactionStatus.CANCELLED);

	/** The key of the cash rows when no CLIENT_ESPECES method exists (never on an initialised store). */
	static final String CASH_KEY = "CASH";

	@Autowired
	private CashierSessionRepository cashierSessionRepository;

	@Autowired
	private CashierSessionService cashierSessionService;

	@Autowired
	private SalesHeaderRepository salesHeaderRepository;

	@Autowired
	private SalesLineRepository salesLineRepository;

	@Autowired
	private PaymentRepository paymentRepository;

	@Autowired
	private ReturnHeaderRepository returnHeaderRepository;

	@Autowired
	private SessionCashCountRepository sessionCashCountRepository;

	@Autowired
	private PaymentMethodRepository paymentMethodRepository;

	@Autowired
	private PaymentChangeLogRepository paymentChangeLogRepository;

	@Autowired
	private ScannedTicketPaymentRepository scannedTicketPaymentRepository;

	@Autowired
	private CurrentUserProvider currentUserProvider;

	/** 3.2.0, POS machines step 2: the POS machine of the session, in the ticket's header. */
	@Autowired
	private SessionPosMachineService sessionPosMachineService;

	/**
	 * 3.2.0, POS machines step 5: the session's cash movements. A service built without it (a unit test of another rule)
	 * counts none.
	 */
	@Autowired
	private CashMovementRepository cashMovementRepository;

	/** 3.2.0, the opening amount (a service built without it counts none). */
	@Autowired
	private com.digithink.zsretail.store.cashmovement.service.DrawerHandoverService drawerHandoverService;

	/** 3.9.0, "passation de caisse" step 5: the session's cashiers (a service built without it tells none). */
	@Autowired(required = false)
	private com.digithink.zsretail.store.cashierchange.service.SessionCashiers sessionCashiers;

	/** The block of these totals; null without any movement (the block is absent). */
	public static SessionReportTicketDTO.CashMovements cashMovements(CashMovementTotals totals) {
		if (totals == null || totals.isEmpty()) {
			return null;
		}
		return new SessionReportTicketDTO.CashMovements(totals.getApportCount(), totals.getApportTotal().doubleValue(),
				totals.getPrelevementCount(), totals.getPrelevementTotal().doubleValue(), totals.getDepenseCount(),
				totals.getDepenseTotal().doubleValue(), totals.getIn().doubleValue(), totals.getOut().doubleValue());
	}

	/** The ticket X or Z of a session; IllegalArgumentException when the session does not exist. */
	@Transactional(readOnly = true)
	public SessionReportTicketDTO build(Long sessionId) {
		CashierSession session = cashierSessionRepository.findById(sessionId)
				.orElseThrow(() -> new IllegalArgumentException("Session not found: " + sessionId));
		boolean open = session.getStatus() == SessionStatus.OPENED;

		List<SalesHeader> allSales = salesHeaderRepository.findByCashierSession(session);
		List<SalesHeader> sales = allSales.stream().filter(s -> !EXCLUDED.contains(s.getStatus()))
				.collect(Collectors.toList());
		List<SalesLine> lines = salesLineRepository.findByCashierSession(session, EXCLUDED);
		List<Payment> payments = paymentRepository.findByCashierSession(session, EXCLUDED);
		List<ReturnHeader> returns = returnHeaderRepository.findByCashierSession(session);
		List<SessionCashCount> counts = open ? Collections.emptyList()
				: sessionCashCountRepository.findByCashierSession(session);
		PaymentMethod cashMethod = paymentMethodRepository.findByType(PaymentMethodType.CLIENT_ESPECES).orElse(null);

		SessionReportTicketDTO dto = new SessionReportTicketDTO();
		dto.setType(open ? "X" : "Z");
		dto.setSessionId(session.getId());
		dto.setSessionNumber(session.getSessionNumber());
		dto.setStatus(session.getStatus());
		dto.setCashierName(displayName(session.getCashier()));
		dto.setPosMachineName(sessionPosMachineService.nameOf(session.getId()));
		dto.setOpenedAt(session.getOpenedAt());
		dto.setClosedAt(open ? null : session.getClosedAt());
		dto.setOpeningCash(millimes(session.getOpeningCash()));

		dto.setSales(sales(sales, lines, allSales, open));
		dto.setReturns(returns(returns));
		dto.setNetSales(millimes(dto.getSales().getTotalTTC() - dto.getReturns().getTotalAmount()));

		Methods methods = new Methods(cashMethod);
		Map<String, Double> paid = paymentsByMethod(payments, methods, dto);

		Double expectedCash = !open && session.getRealCash() != null ? session.getRealCash()
				: cashierSessionService.getExpectedCash(session.getId());
		// 3.12.0: the credit of an exchange stays in PAIEMENTS, it is not expected (ExchangeCredits): a method that took
		// only credits has no line in CONTRÔLE, unless it was counted
		Set<Long> creditsOnly = ExchangeCredits.onlyMethodIds(payments);
		Map<String, Double> credits = new HashMap<>();
		Set<String> notExpected = new HashSet<>();
		for (Payment payment : payments) {
			if (ExchangeCredits.is(payment) && payment.getPaymentMethod() != null) {
				String key = methods.add(payment.getPaymentMethod());
				credits.merge(key, payment.getTotalAmount() != null ? payment.getTotalAmount() : 0.0, Double::sum);
				if (creditsOnly.contains(payment.getPaymentMethod().getId())) {
					notExpected.add(key);
				}
			}
		}
		Map<String, Double> expected = new HashMap<>();
		for (Map.Entry<String, Double> e : paid.entrySet()) {
			if (!methods.isCash(e.getKey()) && !notExpected.contains(e.getKey())) {
				expected.put(e.getKey(), e.getValue() - credits.getOrDefault(e.getKey(), 0.0));
			}
		}
		expected.put(methods.cashKey(), expectedCash != null ? expectedCash : 0.0);

		// Step 6: a scanned-tickets method is declared and checked on its papers: the number of tickets and their face
		// total (the payments stay the net, PAIEMENTS); its block gives face = deduction + excess kept + net
		Map<String, ScannedTicketsSummary.Method> scanned = ScannedTicketsSummary
				.byMethodCode(scannedTicketPaymentRepository.findByCashierSession(session, EXCLUDED));
		scanned.forEach((code, s) -> expected.put(methods.add(s.getMethod()), s.getFace().doubleValue()));
		for (String key : methods.ordered(scanned.keySet())) {
			dto.getScannedTickets().add(scannedBlock(scanned.get(key)));
		}

		Map<String, Double> posCounted = countsByMethod(counts, CounterType.POS_USER, methods);
		Map<String, Double> respCounted = countsByMethod(counts, CounterType.RESPONSIBLE, methods);
		Map<String, Long> posTickets = ticketsByMethod(counts, CounterType.POS_USER, methods);
		Map<String, Long> respTickets = ticketsByMethod(counts, CounterType.RESPONSIBLE, methods);
		Map<String, Long> expectedTickets = new HashMap<>();
		scanned.forEach((code, s) -> expectedTickets.put(code, s.getCount()));
		List<String> keys = methods.ordered(expected.keySet(), posCounted.keySet(), respCounted.keySet());

		boolean declared = !posCounted.isEmpty();
		for (String key : keys) {
			Double counted = null;
			if (!open) {
				if (declared) {
					// a method without a count row was not declared: null ("—"), as the session history's detail; a row
					// of 0 stays 0 (the till sends no row of 0 since 3.1.0, an older till or closing could)
					counted = posCounted.get(key);
				} else if (methods.isCash(key)) {
					// a session closed with a total only (no count row): that total is the cash counted
					counted = session.getPosUserClosureCash();
				}
			}
			dto.getControl().add(withTickets(controlLine(key, methods, expected.getOrDefault(key, 0.0), counted),
					methods, expectedTickets, counted != null ? posTickets : null));
		}

		// 3.2.0, POS machines step 5: MOUVEMENTS DE CAISSE (none: absent); the cash line above holds them already
		dto.setCashMovements(cashMovements(cashMovementRepository == null ? null
				: CashMovementTotals.of(cashMovementRepository.findByCashierSessionOrderByMovedAtAsc(session))));
		// 3.2.0, the opening amount: Remis à la clôture / Laissé dans le tiroir, the écart d'ouverture (absent: none)
		if (drawerHandoverService != null) {
			dto.setClosingWithdrawal(drawerHandoverService.withdrawalOf(session));
			dto.setOpeningFloat(drawerHandoverService.openingOf(session));
		}

		if (sessionCashiers != null) { // 3.9.0: CAISSIERS, only when several held the drawer
			dto.setSessionCashiers(sessionCashiers.ticket(session, sales, returns, SessionAmounts.visible(currentUserProvider)));
		}

		if (session.getStatus() == SessionStatus.TERMINATED) {
			Verification verification = verification(session, keys, methods, expected, respCounted);
			verification.getLines().forEach(line -> withTickets(line, methods, expectedTickets,
					line.getCounted() != null ? respTickets : null));
			dto.setVerification(verification);
		}

		if (!open && session.getClosedAt() != null) {
			long changes = paymentChangeLogRepository.countBySalesHeaderCashierSessionAndCreatedAtAfter(session,
					session.getClosedAt());
			dto.setPaymentChangesAfterClosing(changes);
			dto.setModifiedAfterClosing(changes > 0);
		}

		dto.setPrintedAt(LocalDateTime.now());
		dto.setPrintedBy(printedBy());
		return dto;
	}

	// ─── VENTES ──────────────────────────────────────────────────────

	SessionReportTicketDTO.Sales sales(List<SalesHeader> sales, List<SalesLine> lines, List<SalesHeader> allSales,
			boolean open) {
		Map<Long, List<SalesLine>> linesByTicket = lines.stream()
				.collect(Collectors.groupingBy(l -> l.getSalesHeader().getId()));

		Map<Integer, Double> ttcByRate = new TreeMap<>();
		double total = 0.0;
		double stamp = 0.0;
		double lineDiscounts = 0.0;
		double ticketDiscounts = 0.0;
		double loyalty = 0.0;
		for (SalesHeader sale : sales) {
			List<SalesLine> ticketLines = linesByTicket.getOrDefault(sale.getId(), Collections.emptyList());
			double[] totalAndStamp = addTicketTtcByRate(sale, ticketLines, ttcByRate);
			total += totalAndStamp[0];
			stamp += totalAndStamp[1];
			for (SalesLine line : ticketLines) {
				if (!ReturnHeaderService.isTaxStamp(line.getItem())) {
					lineDiscounts += lineDiscount(line);
				}
			}
			ticketDiscounts += sale.getDiscountAmount() != null ? sale.getDiscountAmount() : 0.0;
			loyalty += sale.getLoyaltyDeductionAmount() != null ? sale.getLoyaltyDeductionAmount() : 0.0;
		}

		SessionReportTicketDTO.Sales block = new SessionReportTicketDTO.Sales();
		block.setTicketsCount(sales.size());
		BigDecimal totalTtc = bd(total);
		BigDecimal stampTtc = bd(stamp);
		List<VatLine> vatLines = vatLines(ttcByRate, totalTtc.subtract(stampTtc));
		block.setVatLines(vatLines);
		block.setTotalHT(sum(vatLines, VatLine::getBaseHT));
		block.setTotalVat(sum(vatLines, VatLine::getVatAmount));
		block.setTaxStamp(stampTtc.doubleValue());
		block.setTotalTTC(totalTtc.doubleValue());
		block.setLineDiscounts(millimes(lineDiscounts));
		block.setTicketDiscounts(millimes(ticketDiscounts));
		block.setLoyaltyDiscounts(millimes(loyalty));
		block.setCancelledCount(allSales.stream().filter(s -> s.getStatus() == TransactionStatus.CANCELLED).count());
		block.setPendingCount(
				open ? allSales.stream().filter(s -> s.getStatus() == TransactionStatus.PENDING).count() : null);
		return block;
	}

	/**
	 * Adds one ticket's goods TTC per VAT rate to ttcByRate: each goods line's TTC times (ticket total - fiscal stamp) /
	 * goods TTC, so the ticket discount and the loyalty points are spread over the rates; a ticket with an amount and no
	 * goods line (old data) adds it at 0 %. Returns {ticket total, stamp}. Also read by the day journal (one ticket).
	 */
	static double[] addTicketTtcByRate(SalesHeader sale, List<SalesLine> ticketLines, Map<Integer, Double> ttcByRate) {
		double[] goodsAndStamp = ReturnHeaderService.goodsAndStamp(ticketLines);
		double ticketTotal = sale.getTotalAmount() != null ? sale.getTotalAmount() : goodsAndStamp[0] + goodsAndStamp[1];
		double goodsPaid = ticketTotal - goodsAndStamp[1];
		if (goodsAndStamp[0] > 0) {
			double factor = goodsPaid / goodsAndStamp[0];
			for (SalesLine line : ticketLines) {
				if (!ReturnHeaderService.isTaxStamp(line.getItem())) {
					ttcByRate.merge(rate(line), ttc(line) * factor, Double::sum);
				}
			}
		} else if (goodsPaid != 0.0) {
			// a ticket without goods lines but with an amount (old data): kept at 0 % so that the totals still add up
			ttcByRate.merge(0, goodsPaid, Double::sum);
		}
		return new double[] { ticketTotal, goodsAndStamp[1] };
	}

	/**
	 * 3.5.0, ticket templates step 2: one ticket's VAT by rate, as the block "TVA par taux" prints it (the sale responses,
	 * the duplicate's details): the tickets X / Z's spread ({@link #addTicketTtcByRate}, {@link #vatLines}), the fiscal
	 * stamp left out. On a ticket without a ticket-wide reduction the header's VAT is the till's (the lines' VAT rounded
	 * one by one): when the spread differs from it by at most a millime per line, the difference goes to the largest rate
	 * (a VAT rate above 0 when there is one; its HT the other way), so the rates add up to the printed "Total TVA". Empty
	 * for a ticket without lines.
	 */
	public static List<VatLine> ticketVatLines(SalesHeader sale, List<SalesLine> lines) {
		if (sale == null || lines == null || lines.isEmpty()) {
			return new ArrayList<>();
		}
		Map<Integer, Double> ttcByRate = new TreeMap<>();
		double[] totalAndStamp = addTicketTtcByRate(sale, lines, ttcByRate);
		List<VatLine> result = vatLines(ttcByRate, bd(totalAndStamp[0]).subtract(bd(totalAndStamp[1])));
		if (sale.getTaxAmount() == null || result.isEmpty()) {
			return result;
		}
		BigDecimal spread = result.stream().map(line -> bd(line.getVatAmount())).reduce(BigDecimal.ZERO, BigDecimal::add);
		BigDecimal difference = bd(sale.getTaxAmount()).subtract(spread);
		BigDecimal allowed = new BigDecimal("0.001").multiply(BigDecimal.valueOf(Math.max(1, lines.size())));
		if (difference.signum() == 0 || difference.abs().compareTo(allowed) > 0) {
			return result;
		}
		VatLine largest = result.stream().filter(line -> line.getRate() > 0)
				.max(Comparator.comparing(line -> Math.abs(line.getTotalTTC())))
				.orElse(null);
		if (largest != null) {
			largest.setVatAmount(bd(largest.getVatAmount()).add(difference).doubleValue());
			largest.setBaseHT(bd(largest.getBaseHT()).subtract(difference).doubleValue());
		}
		return result;
	}

	/**
	 * The VAT lines, their TTC rounded to the millime and adding up to goodsTtc exactly (the rounding remainder goes to
	 * the largest rate); HT = TTC / (1 + rate) to the millime, VAT = TTC - HT.
	 */
	static List<VatLine> vatLines(Map<Integer, Double> ttcByRate, BigDecimal goodsTtc) {
		Map<Integer, BigDecimal> rounded = new TreeMap<>();
		ttcByRate.forEach((rate, ttc) -> rounded.put(rate, bd(ttc)));
		BigDecimal remainder = goodsTtc.subtract(rounded.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add));
		if (remainder.signum() != 0) {
			Integer largest = rounded.entrySet().stream().max(Comparator.comparing(e -> e.getValue().abs()))
					.map(Map.Entry::getKey).orElse(0);
			rounded.merge(largest, remainder, BigDecimal::add);
		}
		List<VatLine> result = new ArrayList<>();
		rounded.forEach((rate, ttc) -> {
			BigDecimal ht = ttc.multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(100L + rate), 3,
					RoundingMode.HALF_UP);
			result.add(new VatLine(rate, ht.doubleValue(), ttc.subtract(ht).doubleValue(), ttc.doubleValue()));
		});
		return result;
	}

	/**
	 * A line's discount, TTC, for the whole line (as the till sends it, and as applyDecimalLineAmounts stores it). The
	 * free-item line the server adds (FREE_QUANTITY promotion: total 0, 100 %) is read at its TTC value: the value
	 * stored since 3.1.0 (SalesHeaderService.freeLineDiscountAmount), and the right one for the lines stored before
	 * with unitPrice x quantity, an HT amount.
	 */
	/**
	 * 3.2.0, the differences, step C: a line's discount as the tickets X / Z add it (REMISES): lineDiscount, 0 for the
	 * fiscal stamp line. The page "Écarts de caisse" reads it so its discounts never differ from the X / Z.
	 */
	public static double ticketXzLineDiscount(SalesLine line) {
		return ReturnHeaderService.isTaxStamp(line.getItem()) ? 0.0 : lineDiscount(line);
	}

	static double lineDiscount(SalesLine line) {
		boolean free = line.getLineTotalIncludingVat() != null && line.getLineTotalIncludingVat() == 0.0
				&& line.getDiscountPercentage() != null && line.getDiscountPercentage() == 100.0
				&& line.getUnitPriceIncludingVat() != null && line.getQuantity() != null;
		if (free) {
			return line.getUnitPriceIncludingVat() * line.getQuantity().doubleValue();
		}
		return line.getDiscountAmount() != null ? line.getDiscountAmount() : 0.0;
	}

	private static int rate(SalesLine line) {
		return line.getVatPercent() != null ? line.getVatPercent() : 0;
	}

	private static double ttc(SalesLine line) {
		return line.getLineTotalIncludingVat() != null ? line.getLineTotalIncludingVat() : 0.0;
	}

	// ─── RETOURS ─────────────────────────────────────────────────────

	static SessionReportTicketDTO.Returns returns(List<ReturnHeader> returns) {
		SessionReportTicketDTO.Returns block = new SessionReportTicketDTO.Returns();
		double simple = 0.0;
		double voucher = 0.0;
		double exchange = 0.0;
		for (ReturnHeader ret : returns) {
			double amount = ret.getTotalReturnAmount() != null ? ret.getTotalReturnAmount() : 0.0;
			if (ret.getExchangeSalesHeaderId() != null) { // 3.7.0, exchange: "dont échanges", counted in its type too
				block.setExchangeCount(block.getExchangeCount() + 1);
				exchange += amount;
			}
			if (ret.getReturnType() == ReturnType.SIMPLE_RETURN) {
				block.setSimpleCount(block.getSimpleCount() + 1);
				simple += amount;
			} else if (ret.getReturnType() == ReturnType.RETURN_VOUCHER) {
				block.setVoucherCount(block.getVoucherCount() + 1);
				voucher += amount;
			}
		}
		block.setCount(returns.size());
		block.setSimpleAmount(millimes(simple));
		block.setVoucherAmount(millimes(voucher));
		block.setTotalAmount(millimes(simple + voucher));
		block.setExchangeAmount(millimes(exchange));
		return block;
	}

	// ─── PAIEMENTS ───────────────────────────────────────────────────

	/** Fills the payment lines; returns the amount per method key (cash net of the change), not rounded. */
	private Map<String, Double> paymentsByMethod(List<Payment> payments, Methods methods,
			SessionReportTicketDTO dto) {
		Map<String, Double> amounts = new HashMap<>();
		Map<String, Set<Long>> tickets = new HashMap<>();
		Map<Long, SalesHeader> withCash = new HashMap<>();
		for (Payment payment : payments) {
			PaymentMethod method = payment.getPaymentMethod();
			if (method == null) {
				continue;
			}
			String key = methods.add(method);
			amounts.merge(key, payment.getTotalAmount() != null ? payment.getTotalAmount() : 0.0, Double::sum);
			tickets.computeIfAbsent(key, k -> new HashSet<>()).add(payment.getSalesHeader().getId());
			if (method.getType() == PaymentMethodType.CLIENT_ESPECES) {
				withCash.put(payment.getSalesHeader().getId(), payment.getSalesHeader());
			}
		}
		// the change is given back in cash, once per ticket that had a cash payment (as calculateRealCash)
		double change = withCash.values().stream()
				.mapToDouble(s -> s.getChangeAmount() != null && s.getChangeAmount() > 0 ? s.getChangeAmount() : 0.0)
				.sum();
		if (change > 0) {
			amounts.merge(methods.cashKey(), -change, Double::sum);
		}
		for (String key : methods.ordered(amounts.keySet())) {
			dto.getPayments().add(new PaymentLine(key, methods.name(key), methods.isCash(key),
					tickets.getOrDefault(key, Collections.emptySet()).size(), millimes(amounts.get(key))));
		}
		return amounts;
	}

	// ─── CONTRÔLE ────────────────────────────────────────────────────

	/** The count rows of one counter per method key; the rows without method (the float, the cash) are cash. */
	private static Map<String, Double> countsByMethod(List<SessionCashCount> counts, CounterType counter,
			Methods methods) {
		Map<String, Double> result = new HashMap<>();
		for (SessionCashCount count : counts) {
			if (count.getCounterType() != counter) {
				continue;
			}
			String key = count.getPaymentMethod() != null ? methods.add(count.getPaymentMethod()) : methods.cashKey();
			result.merge(key, count.getLineTotal() != null ? count.getLineTotal() : 0.0, Double::sum);
		}
		return result;
	}

	/**
	 * Step 6: the number of tickets declared per scanned-tickets method (the count row's quantity); only those methods.
	 */
	private static Map<String, Long> ticketsByMethod(List<SessionCashCount> counts, CounterType counter,
			Methods methods) {
		Map<String, Long> result = new HashMap<>();
		for (SessionCashCount count : counts) {
			if (count.getCounterType() == counter && ScannedTicketsSummary.isScanned(count.getPaymentMethod())) {
				result.merge(methods.add(count.getPaymentMethod()),
						count.getQuantity() != null ? count.getQuantity().longValue() : 0L, Long::sum);
			}
		}
		return result;
	}

	/**
	 * Step 6: a scanned-tickets method's line gets its numbers of tickets: expected (the session's), counted ({@code
	 * declared} null: not declared, null) and their difference. Another method's line is left as it is.
	 */
	private static ControlLine withTickets(ControlLine line, Methods methods, Map<String, Long> expected,
			Map<String, Long> declared) {
		if (!methods.isScanned(line.getCode())) {
			return line;
		}
		long expectedCount = expected.getOrDefault(line.getCode(), 0L);
		line.setScanned(true);
		line.setExpectedCount(expectedCount);
		if (declared != null) {
			long countedCount = declared.getOrDefault(line.getCode(), 0L);
			line.setCountedCount(countedCount);
			line.setCountDifference(countedCount - expectedCount);
		}
		return line;
	}

	/** Step 6: the block of a scanned-tickets method, amounts to the millime, the issuers in the order first met. */
	static SessionReportTicketDTO.ScannedTickets scannedBlock(ScannedTicketsSummary.Method s) {
		SessionReportTicketDTO.ScannedTickets block = new SessionReportTicketDTO.ScannedTickets();
		block.setCode(s.getMethod().getCode());
		block.setName(s.getMethod().getName());
		block.setTicketsCount(s.getCount());
		block.setFaceTotal(s.getFace().doubleValue());
		block.setDeduction(s.getDeduction().doubleValue());
		block.setExcess(s.getExcess().doubleValue());
		block.setNet(s.getNet().doubleValue());
		s.getIssuers().values().forEach(i -> block.getIssuers()
				.add(new SessionReportTicketDTO.Issuer(i.getName(), i.getCount(), i.getFace().doubleValue())));
		return block;
	}

	private static ControlLine controlLine(String key, Methods methods, double expected, Double counted) {
		Double expectedRounded = millimes(expected);
		Double countedRounded = counted != null ? millimes(counted) : null;
		Double difference = countedRounded != null ? millimes(countedRounded - expectedRounded) : null;
		return new ControlLine(key, methods.name(key), methods.isCash(key), expectedRounded, countedRounded,
				difference);
	}

	/**
	 * The responsible's verification: per method when RESPONSIBLE rows exist, else the session total
	 * (responsibleClosureCash, the sum of the verification form over every method) against every method's expected
	 * amount added up, as the session history page compares them.
	 */
	private Verification verification(CashierSession session, List<String> keys, Methods methods,
			Map<String, Double> expected, Map<String, Double> respCounted) {
		Verification verification = new Verification();
		verification.setVerifiedBy(displayName(session.getVerifiedBy()));
		verification.setVerifiedAt(session.getVerifiedAt());
		if (!respCounted.isEmpty()) {
			verification.setPerMethod(true);
			for (String key : keys) {
				// a method without a RESPONSIBLE row was not counted by the responsible: null, as the cashier's count
				verification.getLines().add(controlLine(key, methods, expected.getOrDefault(key, 0.0),
						respCounted.get(key)));
			}
		} else {
			double totalExpected = keys.stream().mapToDouble(k -> millimes(expected.getOrDefault(k, 0.0))).sum();
			verification.setTotalExpected(millimes(totalExpected));
			Double counted = session.getResponsibleClosureCash();
			verification.setTotalCounted(counted != null ? millimes(counted) : null);
			verification.setTotalDifference(counted != null ? millimes(millimes(counted) - millimes(totalExpected)) : null);
		}
		return verification;
	}

	// ─── Helpers ─────────────────────────────────────────────────────

	private String printedBy() {
		try {
			return displayName(currentUserProvider.getCurrentUser());
		} catch (RuntimeException e) {
			return currentUserProvider.getCurrentUserName();
		}
	}

	static String displayName(UserAccount user) {
		if (user == null) {
			return null;
		}
		return user.getFullName() != null && !user.getFullName().trim().isEmpty() ? user.getFullName()
				: user.getUsername();
	}

	private static BigDecimal bd(double value) {
		return BigDecimal.valueOf(value).setScale(3, RoundingMode.HALF_UP);
	}

	static Double millimes(Double value) {
		return value == null ? null : bd(value).doubleValue();
	}

	private static Double sum(List<VatLine> lines, java.util.function.Function<VatLine, Double> field) {
		return lines.stream().map(l -> BigDecimal.valueOf(field.apply(l))).reduce(BigDecimal.ZERO, BigDecimal::add)
				.setScale(3, RoundingMode.HALF_UP).doubleValue();
	}

	/** The payment methods met on the ticket, keyed by code, in the till's order (displayOrder, then code). */
	static final class Methods {
		private final Map<String, PaymentMethod> byKey = new LinkedHashMap<>();
		private final String cashKey;

		Methods(PaymentMethod cashMethod) {
			this.cashKey = cashMethod != null ? cashMethod.getCode() : CASH_KEY;
			if (cashMethod != null) {
				byKey.put(cashKey, cashMethod);
			}
		}

		String add(PaymentMethod method) {
			String key = method.getType() == PaymentMethodType.CLIENT_ESPECES ? cashKey : method.getCode();
			byKey.putIfAbsent(key, method);
			return key;
		}

		String cashKey() {
			return cashKey;
		}

		boolean isCash(String key) {
			return cashKey.equals(key);
		}

		/** Step 6: a scanned-tickets method (declared as a number of tickets and a face total). */
		boolean isScanned(String key) {
			return ScannedTicketsSummary.isScanned(byKey.get(key));
		}

		String name(String key) {
			PaymentMethod method = byKey.get(key);
			return method != null && method.getName() != null ? method.getName() : key;
		}

		@SafeVarargs
		final List<String> ordered(java.util.Collection<String>... keySets) {
			Set<String> keys = new HashSet<>();
			for (java.util.Collection<String> set : keySets) {
				keys.addAll(set);
			}
			return keys.stream().sorted(Comparator.comparing((String k) -> order(k)).thenComparing(k -> k))
					.collect(Collectors.toList());
		}

		private int order(String key) {
			PaymentMethod method = byKey.get(key);
			if (method == null || method.getDisplayOrder() == null) {
				return isCash(key) ? 0 : Integer.MAX_VALUE;
			}
			return method.getDisplayOrder();
		}
	}
}
