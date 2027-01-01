package com.digithink.zsretail.headoffice.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.convention.ConventionPaymentMethods;
import com.digithink.zsretail.core.dto.DashboardTodayDTO;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.enumeration.CounterType;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodBehaviour;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.model.enumeration.ReturnType;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.service.PaymentMethodOldCodes;
import com.digithink.zsretail.core.utils.ExportLimit;
import com.digithink.zsretail.headoffice.model.HoReturn;
import com.digithink.zsretail.headoffice.model.HoReturnLine;
import com.digithink.zsretail.headoffice.model.HoSession;
import com.digithink.zsretail.headoffice.model.HoSessionCount;
import com.digithink.zsretail.headoffice.model.HoSessionScanned;
import com.digithink.zsretail.headoffice.model.HoTicket;
import com.digithink.zsretail.headoffice.model.HoTicketLine;
import com.digithink.zsretail.headoffice.model.HoTicketPayment;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.HoReturnRepository;
import com.digithink.zsretail.headoffice.repository.HoSessionRepository;
import com.digithink.zsretail.headoffice.repository.HoTicketRepository;
import com.digithink.zsretail.headoffice.repository.StoreRepository;

import lombok.Getter;

/**
 * Head office plan, task 2.5: what the head office pages read (tickets, sessions and returns of every store, home
 * cards). Head office only; reads the consolidation tables only (ho_ticket, ho_return, ho_session and their lines),
 * never the store tables. Field names follow the store's own history endpoints where the data is the same, so the
 * pages can follow the store pages; every row adds storeId, storeCode and storeName. The contract is in
 * docs/modules/head-office.md, "Consolidated sales API".
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
public class ConsolidatedSalesService {

	/** Tickets that count as sales: the finished statuses of the store side (step 2). */
	static final List<String> FINISHED_TICKETS = Arrays.asList(TransactionStatus.COMPLETED.name(),
			TransactionStatus.REFUNDED.name());

	static final List<String> FINISHED_RETURNS = Collections.singletonList(TransactionStatus.COMPLETED.name());

	private static final Sort SESSIONS_ORDER = Sort.by(Sort.Order.desc("openedAt"), Sort.Order.desc("id"));

	static final int DEFAULT_SIZE = 10;
	static final int MAX_SIZE = 200;

	/** Bounds used when a date filter is absent: the queries never take a null date. */
	static final LocalDateTime NO_START = LocalDateTime.of(1900, 1, 1, 0, 0);
	static final LocalDateTime NO_END = LocalDateTime.of(9999, 12, 31, 23, 59, 59);

	private final HoTicketRepository tickets;
	private final HoSessionRepository sessions;
	private final HoReturnRepository returns;
	private final StoreRepository stores;
	/** The head office's own payment methods: its CLIENT_ESPECES method is the cash row of a session's summary. */
	private final PaymentMethodRepository paymentMethods;
	/** I-24: the items' variants on the details (a field: the tests build the service without it). */
	@Autowired(required = false)
	private ItemRepository items;
	/** 3.6.0, conventions B5: a copy's convention on the details (the tests set it, or go without). */
	private HoHistoryConventions conventions;

	public ConsolidatedSalesService(HoTicketRepository tickets, HoSessionRepository sessions,
			HoReturnRepository returns, StoreRepository stores, PaymentMethodRepository paymentMethods) {
		this.tickets = tickets;
		this.sessions = sessions;
		this.returns = returns;
		this.stores = stores;
		this.paymentMethods = paymentMethods;
	}

	@Autowired(required = false)
	void setConventions(HoHistoryConventions conventions) {
		this.conventions = conventions;
	}

	// --- Lists ---

	@Transactional(readOnly = true)
	public Map<String, Object> tickets(HistoryQuery query) {
		Sort newestFirst = Sort.by(Sort.Order.desc("salesDate"), Sort.Order.desc("id"));
		// 3.6.0, conventions B5: one convention's tickets through their own query (its index), else as before
		Page<HoTicket> page = query.getConventionCode().isEmpty()
				? tickets.search(query.getStoreId(), query.getDateFrom(), query.getDateTo(), query.getNumber(),
						query.getStatus(), query.getSessionNumber(), query.pageable(newestFirst))
				: tickets.searchByConvention(query.getConventionCode(), query.getStoreId(), query.getDateFrom(),
						query.getDateTo(), query.getNumber(), query.getStatus(), query.getSessionNumber(),
						query.pageable(newestFirst));
		Map<Long, Store> storesById = storesById();
		List<Long> ids = page.getContent().stream().map(HoTicket::getId).collect(Collectors.toList());
		Map<Long, Long> lineCounts = ids.isEmpty() ? Collections.emptyMap() : counts(tickets.countLines(ids));
		Map<Long, Long> paymentCounts = ids.isEmpty() ? Collections.emptyMap() : counts(tickets.countPayments(ids));
		List<Map<String, Object>> rows = new ArrayList<>();
		for (HoTicket ticket : page.getContent()) {
			Map<String, Object> row = ticketRow(ticket, storesById);
			row.put("salesLinesCount", lineCounts.getOrDefault(ticket.getId(), 0L));
			row.put("paymentsCount", paymentCounts.getOrDefault(ticket.getId(), 0L));
			rows.add(row);
		}
		return pageOf(page, rows);
	}

	@Transactional(readOnly = true)
	public Map<String, Object> sessions(HistoryQuery query) {
		Page<HoSession> page = sessions.search(query.getStoreId(), query.getDateFrom(), query.getDateTo(),
				query.getNumber(), query.getStatus(),
				query.pageable(SESSIONS_ORDER));
		Map<Long, Store> storesById = storesById();
		Map<String, SessionTotals> totals = sessionTotals(page.getContent());
		Set<String> scannedCodes = scannedMethodCodes();
		List<Map<String, Object>> rows = new ArrayList<>();
		for (HoSession session : page.getContent()) {
			rows.add(sessionRow(session, storesById, totals.getOrDefault(key(session), new SessionTotals()),
					scannedFaceGap(session, scannedCodes)));
		}
		return pageOf(page, rows);
	}

	/**
	 * 3.14.0, the Excel file of the Sessions page (docs/modules/list-exports.md): the list's rows, for every session of its
	 * filters. Throws {@link ExportLimit.TooManyRows} above {@code max}. The query's page is not read.
	 */
	@Transactional(readOnly = true)
	public List<Map<String, Object>> sessionsExport(HistoryQuery q, int max) {
		ExportLimit.check(sessions.countList(q.storeId, q.dateFrom, q.dateTo, q.number, q.status), max);
		// One more than the limit: sessions received since the count never cut the file
		List<HoSession> found = sessions.search(q.storeId, q.dateFrom, q.dateTo, q.number, q.status,
				PageRequest.of(0, max + 1, SESSIONS_ORDER)).getContent();
		ExportLimit.check(found.size(), max);
		Map<String, SessionTotals> totals = totalsOf(
				sessions.salesOfList(q.storeId, q.dateFrom, q.dateTo, q.number, q.status, FINISHED_TICKETS),
				sessions.exchangeCreditsOfList(q.storeId, q.dateFrom, q.dateTo, q.number, q.status, FINISHED_TICKETS),
				sessions.returnsOfList(q.storeId, q.dateFrom, q.dateTo, q.number, q.status, FINISHED_RETURNS));
		// scannedFaceGap's rule, without reading the counts of every session
		Map<Long, Double> gaps = new HashMap<>();
		for (Object[] row : sessions.scannedOfList(q.storeId, q.dateFrom, q.dateTo, q.number, q.status)) {
			gaps.merge((Long) row[0], doubleOf(row[1]) - doubleOf(row[2]), Double::sum);
		}
		Set<String> codes = scannedMethodCodes();
		Set<Long> counted = codes.isEmpty() ? Collections.emptySet()
				: new HashSet<>(sessions.countedWith(q.storeId, q.dateFrom, q.dateTo, q.number, q.status, codes));
		Map<Long, Store> storesById = storesById();
		List<Map<String, Object>> rows = new ArrayList<>(found.size());
		for (HoSession session : found) {
			Double gap = gaps.containsKey(session.getId()) ? gaps.get(session.getId())
					: counted.contains(session.getId()) ? null : Double.valueOf(0.0);
			rows.add(sessionRow(session, storesById, totals.getOrDefault(key(session), new SessionTotals()), gap));
		}
		return rows;
	}

	@Transactional(readOnly = true)
	public Map<String, Object> returns(HistoryQuery query) {
		Page<HoReturn> page = returns.search(query.getStoreId(), query.getDateFrom(), query.getDateTo(),
				query.getNumber(), query.getStatus(), query.getSessionNumber(),
				query.pageable(Sort.by(Sort.Order.desc("returnDate"), Sort.Order.desc("id"))));
		Map<Long, Store> storesById = storesById();
		Map<String, HoTicket> originals = originalTickets(page.getContent());
		List<Map<String, Object>> rows = new ArrayList<>();
		for (HoReturn row : page.getContent()) {
			rows.add(returnRow(row, storesById, originals));
		}
		return pageOf(page, rows);
	}

	// --- Details ---

	@Transactional(readOnly = true)
	public Optional<Map<String, Object>> ticket(Long id) {
		return tickets.findById(id).map(ticket -> {
			Map<String, Object> detail = ticketRow(ticket, storesById());
			detail.put("completedDate", ticket.getCompletedDate());
			detail.put("discountSource", ticket.getDiscountSource());
			detail.put("promotion", ticket.getPromotionCode() == null && ticket.getPromotionName() == null ? null
					: object("code", ticket.getPromotionCode(), "name", ticket.getPromotionName()));
			detail.put("loyaltyMember", ticket.getLoyaltyCardNumber() == null ? null
					: object("cardNumber", ticket.getLoyaltyCardNumber(), "name", ticket.getLoyaltyMemberName()));
			detail.put("loyaltyPointsEarned", ticket.getLoyaltyPointsEarned());
			detail.put("loyaltyPointsRedeemed", ticket.getLoyaltyPointsRedeemed());
			detail.put("loyaltyDeductionAmount", ticket.getLoyaltyDeductionAmount());
			detail.put("tableNumber", ticket.getTableNumber());
			// 3.6.0, conventions B5: the ticket's convention and its card, masked (none without one)
			putConvention(detail, ticket.getConventionCode(), ticket.getConventionCardNumber());
			List<Map<String, Object>> lines = new ArrayList<>();
			Map<String, String> variants = ItemVariantsByCode.of(items,
					ticket.getLines().stream().map(HoTicketLine::getItemCode).collect(Collectors.toList()));
			for (HoTicketLine line : ticket.getLines()) {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("lineNo", line.getLineNo());
				row.put("item", itemObject(line.getItemCode(), line.getItemName(), variants));
				row.put("quantity", line.getQuantity());
				row.put("unitPrice", line.getUnitPrice());
				row.put("discountPercentage", line.getDiscountPercentage());
				row.put("discountAmount", line.getDiscountAmount());
				row.put("discountSource", line.getDiscountSource());
				// 3.13.0: with the name an up-to-date store sends (an older one: the code alone, as before)
				row.put("promotion", line.getPromotionCode() == null ? null : line.getPromotionName() == null
						? object("code", line.getPromotionCode())
						: object("code", line.getPromotionCode(), "name", line.getPromotionName()));
				if (line.getSellerCode() != null) { // 3.13.0: as a store's line, only when set (sent since 3.7.0)
					row.put("sellerCode", line.getSellerCode());
					row.put("sellerName", line.getSellerName());
				}
				if (line.getPromotionExtraPercentage() != null) { // 3.11.0: as a store's line, only when set
					row.put("promotionExtraPercentage", line.getPromotionExtraPercentage());
					row.put("promotionExtraAmount", line.getPromotionExtraAmount());
				}
				row.put("vatPercent", line.getVatPercent());
				row.put("vatAmount", line.getVatAmount());
				row.put("unitPriceIncludingVat", line.getUnitPriceIncludingVat());
				row.put("lineTotal", line.getLineTotal());
				row.put("lineTotalIncludingVat", line.getLineTotalIncludingVat());
				lines.add(row);
			}
			detail.put("salesLines", lines);
			List<Map<String, Object>> payments = new ArrayList<>();
			for (HoTicketPayment payment : ticket.getPayments()) {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("lineNo", payment.getLineNo());
				row.put("paymentMethod",
						object("code", payment.getPaymentMethodCode(), "name", payment.getPaymentMethodName()));
				row.put("totalAmount", payment.getAmount());
				row.put("paymentDate", payment.getPaymentDate());
				row.put("titleNumber", payment.getTitleNumber());
				row.put("dueDate", payment.getDueDate());
				payments.add(row);
			}
			detail.put("payments", payments);
			return detail;
		});
	}

	@Transactional(readOnly = true)
	public Optional<Map<String, Object>> session(Long id) {
		return sessions.findById(id).map(session -> {
			SessionTotals totals = sessionTotals(Collections.singletonList(session)).getOrDefault(key(session),
					new SessionTotals());
			Map<String, Object> detail = new LinkedHashMap<>();
			detail.put("session", sessionRow(session, storesById(), totals, scannedFaceGap(session, scannedMethodCodes())));
			detail.put("salesCount", totals.salesCount);
			detail.put("totalSalesAmount", totals.salesAmount);
			detail.put("returnsCount", totals.returnsCount);
			detail.put("totalReturnsAmount", totals.returnsAmount);
			detail.put("simpleReturnsAmount", totals.simpleReturnsAmount);
			detail.put("voucherReturnsAmount", totals.voucherReturnsAmount);
			List<Map<String, Object>> counts = new ArrayList<>();
			for (HoSessionCount count : session.getCounts()) {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("lineNo", count.getLineNo());
				row.put("counterType", count.getCounterType());
				row.put("paymentMethod", count.getPaymentMethodCode() == null ? null
						: object("code", count.getPaymentMethodCode(), "name", count.getPaymentMethodName()));
				row.put("denominationValue", count.getDenominationValue());
				row.put("quantity", count.getQuantity());
				row.put("lineTotal", count.getLineTotal());
				row.put("referenceNumber", count.getReferenceNumber());
				counts.add(row);
			}
			detail.put("counts", counts);
			putPaymentSummary(detail, session, totals.exchangeCreditPayments);
			List<Map<String, Object>> byCashier = salesByCashier(session);
			if (byCashier.size() > 1) { // 3.9.0, "passation de caisse": one cashier, nothing added
				detail.put("salesByCashier", byCashier);
			}
			return detail;
		});
	}

	/**
	 * 3.9.0, "passation de caisse" step 5: what each cashier did in the session, from the cashier of each ticket and return
	 * copied (the store sends no list of its passations): name, tickets, returns and their amounts, by name. A cashier who
	 * held the drawer and did nothing is not known here.
	 */
	private List<Map<String, Object>> salesByCashier(HoSession session) {
		Map<String, Map<String, Object>> byLogin = new java.util.TreeMap<>();
		Long store = session.getStore().getId();
		for (Object[] row : tickets.cashiersOfSession(store, session.getSessionNumber(), FINISHED_TICKETS)) {
			add(byLogin, row, "ticketsCount", "salesAmount");
		}
		for (Object[] row : returns.cashiersOfSession(store, session.getSessionNumber(), FINISHED_RETURNS)) {
			add(byLogin, row, "returnsCount", "returnsAmount");
		}
		return new ArrayList<>(byLogin.values());
	}

	/** Adds [login, name, count, amount] to its cashier; the same login under two names (renamed since) is one cashier. */
	private static void add(Map<String, Map<String, Object>> byLogin, Object[] row, String count, String amount) {
		Map<String, Object> cashier = byLogin.computeIfAbsent(row[0] == null ? "" : (String) row[0],
				login -> object("name", row[1] != null ? row[1] : row[0], "ticketsCount", 0L, "salesAmount", 0.0,
						"returnsCount", 0L, "returnsAmount", 0.0));
		cashier.put(count, (Long) cashier.get(count) + longOf(row[2]));
		cashier.put(amount, (Double) cashier.get(amount) + doubleOf(row[3]));
	}

	/** The codes of the head office's scanned-tickets methods (behaviour SCANNED_TICKETS); 3.14.0: the ones they had before too. */
	private Set<String> scannedMethodCodes() {
		return paymentMethods.findAll().stream()
				.filter(m -> m.getBehaviour() == PaymentMethodBehaviour.SCANNED_TICKETS)
				.flatMap(m -> Stream.concat(Stream.of(m.getCode()), PaymentMethodOldCodes.of(m).stream()))
				.collect(Collectors.toSet());
	}

	/**
	 * 3.14.0: the codes the head office's methods without a type had before, each with the present one, by their comparison key. A
	 * session open while the code changed has payments of the old code and a count of the new one: one method.
	 */
	private Map<String, String> presentCodes() {
		Map<String, String> present = new HashMap<>();
		paymentMethods.findAll().forEach(method -> PaymentMethodOldCodes.of(method)
				.forEach(old -> present.put(ConventionPaymentMethods.key(old), method.getCode())));
		return present;
	}

	/** Two expected values of one method (sent under its old code and its new one) added. */
	private static HoSessionScanned added(HoSessionScanned a, HoSessionScanned b) {
		HoSessionScanned sum = new HoSessionScanned();
		sum.setPaymentMethodCode(b.getPaymentMethodCode());
		sum.setTicketCount((a.getTicketCount() == null ? 0 : a.getTicketCount()) + (b.getTicketCount() == null ? 0 : b.getTicketCount()));
		sum.setFaceTotal(doubleOf(a.getFaceTotal()) + doubleOf(b.getFaceTotal()));
		sum.setNetTotal(doubleOf(a.getNetTotal()) + doubleOf(b.getNetTotal()));
		return sum;
	}

	/**
	 * 3.2.0, as the store's CashierSessionService.scannedFaceGap: the face total minus the net of the session's scanned
	 * tickets, from the expected values the store sent. Null (no difference shown) when the copy has none and the
	 * session declared a scanned-tickets method at its closing (a store before 3.2.0, or a copy sent before): the figure
	 * would be wrong. 0 without scanned tickets.
	 */
	static Double scannedFaceGap(HoSession session, Set<String> scannedCodes) {
		if (!session.getScanned().isEmpty()) {
			double gap = 0.0;
			for (HoSessionScanned scanned : session.getScanned()) {
				gap += doubleOf(scanned.getFaceTotal()) - doubleOf(scanned.getNetTotal());
			}
			return gap;
		}
		for (HoSessionCount count : session.getCounts()) {
			if (count.getPaymentMethodCode() != null && scannedCodes.contains(count.getPaymentMethodCode())) {
				return null;
			}
		}
		return 0.0;
	}

	/**
	 * The store's session details payment summary (CashierSessionService.getSessionDetails), from the head office's
	 * copies: one row per method found in the session's ticket payments or count lines, with the same names and rules,
	 * without the store's ERP data (syncStatus, erpNo). The tickets are the finished ones of the same store and session
	 * number, as for the session totals. A count line without a method code is the cash count (the store sends no code
	 * for it): it goes to the head office's CLIENT_ESPECES method, which is also the row whose system amount is the
	 * session's realCash. 3.14.0: a code a method had before is counted under its present one. Puts paymentSummary and
	 * hasPerMethodRespClosure.
	 */
	private void putPaymentSummary(Map<String, Object> detail, HoSession session, Set<Long> exchangeCreditPayments) {
		PaymentMethod especeMethod = paymentMethods.findByType(PaymentMethodType.CLIENT_ESPECES).orElse(null);
		String especeCode = especeMethod != null ? especeMethod.getCode() : null;
		Map<String, String> presentCodes = presentCodes();
		UnaryOperator<String> present = code -> presentCodes.getOrDefault(ConventionPaymentMethods.key(code), code);

		// Payments of the session's tickets: code -> name / distinct ticket ids / amount sum
		Map<String, String> codeToName = new LinkedHashMap<>();
		Map<String, Set<Long>> codeToTicketIds = new LinkedHashMap<>();
		Map<String, Double> codeToRawAmount = new LinkedHashMap<>();
		// 3.12.0: the credits of the exchanges apart, as on the store: shown on their method's row, not expected
		Map<String, Double> codeToExchangeCredit = new LinkedHashMap<>();
		Map<String, Long> codeToExchangeCredits = new LinkedHashMap<>();
		for (Object[] row : tickets.paymentsBySession(session.getStore().getId(), session.getSessionNumber(),
				FINISHED_TICKETS)) {
			if (row[1] == null) {
				continue; // as on the store: a payment without a method is not summarised
			}
			String code = present.apply((String) row[1]);
			codeToName.put(code, (String) row[2]);
			if (exchangeCreditPayments.contains(longOf(row[4]))) {
				codeToExchangeCredit.merge(code, doubleOf(row[3]), Double::sum);
				codeToExchangeCredits.merge(code, 1L, Long::sum);
				continue;
			}
			codeToTicketIds.computeIfAbsent(code, k -> new HashSet<>()).add((Long) row[0]);
			codeToRawAmount.merge(code, doubleOf(row[3]), Double::sum);
		}

		// Count lines by method and counter: POS_USER the cashier's, RESPONSIBLE the responsible's
		Map<String, Double> posClosureByCode = new LinkedHashMap<>();
		Map<String, Double> respClosureByCode = new LinkedHashMap<>();
		// 3.2.0: a scanned-tickets method (known here by its code, or sent by the store) is declared as a number of
		// tickets and a face total, checked against the store's expected values (the face total and the number of
		// tickets, as on the store's details); a copy without them: what was declared, no difference
		Map<String, HoSessionScanned> expectedByCode = new LinkedHashMap<>();
		for (HoSessionScanned scanned : session.getScanned()) {
			expectedByCode.merge(present.apply(scanned.getPaymentMethodCode()), scanned, ConsolidatedSalesService::added);
		}
		Set<String> scannedCodes = scannedMethodCodes();
		scannedCodes.addAll(expectedByCode.keySet());
		Map<String, Long> posTicketsByCode = new LinkedHashMap<>();
		Map<String, Long> respTicketsByCode = new LinkedHashMap<>();
		for (HoSessionCount count : session.getCounts()) {
			String code = count.getPaymentMethodCode() != null ? present.apply(count.getPaymentMethodCode()) : especeCode;
			if (code == null) {
				continue;
			}
			if (count.getPaymentMethodCode() != null && count.getPaymentMethodName() != null) {
				codeToName.putIfAbsent(code, count.getPaymentMethodName());
			}
			long tickets = count.getQuantity() != null ? count.getQuantity().longValue() : 0L;
			if (CounterType.POS_USER.name().equals(count.getCounterType())) {
				posClosureByCode.merge(code, doubleOf(count.getLineTotal()), Double::sum);
				posTicketsByCode.merge(code, tickets, Long::sum);
			} else if (CounterType.RESPONSIBLE.name().equals(count.getCounterType())) {
				respClosureByCode.merge(code, doubleOf(count.getLineTotal()), Double::sum);
				respTicketsByCode.merge(code, tickets, Long::sum);
			}
		}
		if (especeCode != null) {
			codeToName.putIfAbsent(especeCode, especeMethod.getName());
		}

		Set<String> allCodes = new LinkedHashSet<>();
		allCodes.addAll(codeToTicketIds.keySet());
		allCodes.addAll(codeToExchangeCredits.keySet());
		allCodes.addAll(posClosureByCode.keySet());
		allCodes.addAll(respClosureByCode.keySet());

		List<Map<String, Object>> paymentSummary = new ArrayList<>();
		for (String code : allCodes) {
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("code", code);
			row.put("name", codeToName.getOrDefault(code, code));
			row.put("ticketCount", codeToTicketIds.containsKey(code) ? (long) codeToTicketIds.get(code).size() : 0L);
			boolean isEspece = code.equals(especeCode);
			// Cash: the expected cash in the drawer (the store's realCash); other methods: the sum of the payments
			double sysAmount = isEspece ? doubleOf(session.getRealCash()) : codeToRawAmount.getOrDefault(code, 0.0);
			row.put("systemAmount", sysAmount);
			row.put("isEspece", isEspece);
			Double posClosure = posClosureByCode.get(code);
			row.put("posClosureAmount", posClosure);
			row.put("deltaPOS", posClosure != null ? posClosure - sysAmount : null);
			Double respClosure = respClosureByCode.get(code);
			row.put("respClosureAmount", respClosure);
			row.put("deltaResp", respClosure != null ? respClosure - sysAmount : null);
			if (scannedCodes.contains(code)) {
				row.put("scanned", true);
				Long posCount = posClosure != null ? posTicketsByCode.getOrDefault(code, 0L) : null;
				Long respCount = respClosure != null ? respTicketsByCode.getOrDefault(code, 0L) : null;
				row.put("posClosureCount", posCount);
				row.put("respClosureCount", respCount);
				HoSessionScanned expected = expectedByCode.get(code);
				if (expected != null) {
					// face against face, tickets against tickets; the net beside
					double face = doubleOf(expected.getFaceTotal());
					long systemCount = expected.getTicketCount() != null ? expected.getTicketCount().longValue() : 0L;
					row.put("systemAmount", face);
					row.put("netAmount", doubleOf(expected.getNetTotal()));
					row.put("systemCount", systemCount);
					row.put("deltaPOS", posClosure != null ? posClosure - face : null);
					row.put("deltaResp", respClosure != null ? respClosure - face : null);
					row.put("deltaCountPOS", posCount != null ? posCount - systemCount : null);
					row.put("deltaCountResp", respCount != null ? respCount - systemCount : null);
				} else {
					// not sent by the store: the declared face total and number of tickets, no difference
					row.put("deltaPOS", null);
					row.put("deltaResp", null);
				}
			}
			boolean hasSystem = codeToRawAmount.containsKey(code) || (isEspece && sysAmount > 0);
			boolean hasClosure = posClosureByCode.containsKey(code) || respClosureByCode.containsKey(code);
			row.put("countOnly", !hasSystem && hasClosure);
			row.put("systemOnly", hasSystem && !hasClosure);
			if (codeToExchangeCredits.containsKey(code)) { // absent without any, as on the store
				row.put("exchangeCreditAmount",
						com.digithink.zsretail.core.utils.Quantities.roundAmount(codeToExchangeCredit.get(code)));
				row.put("exchangeCreditCount", codeToExchangeCredits.get(code));
				row.put("exchangeCreditOnly", !codeToRawAmount.containsKey(code));
			}
			paymentSummary.add(row);
		}
		detail.put("paymentSummary", paymentSummary);
		detail.put("hasPerMethodRespClosure", !respClosureByCode.isEmpty());
	}

	@Transactional(readOnly = true)
	public Optional<Map<String, Object>> returnDetail(Long id) {
		return returns.findById(id).map(header -> {
			Map<String, Object> detail = new LinkedHashMap<>();
			Map<String, Object> returnHeader = returnRow(header, storesById(),
					originalTickets(Collections.singletonList(header)));
			// 3.6.0, conventions B5: the original ticket's convention and card, masked (none without one)
			putConvention(returnHeader, header.getConventionCode(), header.getConventionCardNumber());
			detail.put("returnHeader", returnHeader);
			List<Map<String, Object>> lines = new ArrayList<>();
			Map<String, String> variants = ItemVariantsByCode.of(items,
					header.getLines().stream().map(HoReturnLine::getItemCode).collect(Collectors.toList()));
			for (HoReturnLine line : header.getLines()) {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("lineNo", line.getLineNo());
				row.put("item", itemObject(line.getItemCode(), line.getItemName(), variants));
				row.put("quantity", line.getQuantity());
				row.put("unitPrice", line.getUnitPrice());
				row.put("unitPriceIncludingVat", line.getUnitPriceIncludingVat());
				row.put("lineTotal", line.getLineTotal());
				row.put("lineTotalIncludingVat", line.getLineTotalIncludingVat());
				row.put("notes", line.getNotes());
				lines.add(row);
			}
			detail.put("returnLines", lines);
			return detail;
		});
	}

	// --- Filter and home ---

	/**
	 * The stores for the page filters: id, code, name, active, ownership (task 3.6, null when unknown), 3.11.0
	 * promotionExtraIgnored (too old for a promotion's extra percentage: the promotion form warns before the save), 3.12.0
	 * promotionKindsIgnored (the same for a progressive promotion, an amount per piece and a linked offer: the store receives
	 * none before its upgrade); by code.
	 */
	@Transactional(readOnly = true)
	public List<Map<String, Object>> storeOptions() {
		List<Map<String, Object>> options = new ArrayList<>();
		for (Store store : stores.findAll(Sort.by("code"))) {
			options.add(object("id", store.getId(), "code", store.getCode(), "name", store.getName(), "active",
					store.getActive(), "ownership", store.getOwnership(), "promotionExtraIgnored",
					store.isPromotionExtraIgnored(), "promotionKindsIgnored", store.isPromotionKindsIgnored()));
		}
		return options;
	}

	/**
	 * The home cards of the head office, all stores together, with the same fields as the store's
	 * GET admin/dashboard/today. Sales: finished tickets sold today; returns: completed returns made today.
	 */
	@Transactional(readOnly = true)
	public DashboardTodayDTO dashboardToday(LocalDate today) {
		LocalDateTime from = today.atStartOfDay();
		LocalDateTime to = today.plusDays(1).atStartOfDay();
		Object[] sales = first(tickets.salesBetween(from, to, FINISHED_TICKETS));
		Object[] returned = first(returns.returnsBetween(from, to, FINISHED_RETURNS));
		return new DashboardTodayDTO(longOf(sales[0]), doubleOf(sales[1]),
				sessions.countByStatus(SessionStatus.OPENED.name()), longOf(returned[0]), doubleOf(returned[1]),
				tickets.countByStatus(TransactionStatus.PENDING.name()));
	}

	private void putConvention(Map<String, Object> detail, String code, String cardNumber) {
		if (conventions != null) {
			conventions.put(detail, code, cardNumber);
		}
	}

	// --- Rows ---

	private static Map<String, Object> ticketRow(HoTicket ticket, Map<Long, Store> storesById) {
		Map<String, Object> row = new LinkedHashMap<>();
		row.put("id", ticket.getId());
		putStore(row, ticket.getStore(), storesById);
		row.put("salesNumber", ticket.getSalesNumber());
		if (ticket.getExchangeReturnNumber() != null) { // 3.7.0, exchange part 1d: the mark, absent on other tickets
			row.put("exchangeReturnNumber", ticket.getExchangeReturnNumber());
		}
		row.put("salesDate", ticket.getSalesDate());
		row.put("subtotal", ticket.getSubtotal());
		row.put("taxAmount", ticket.getTaxAmount());
		row.put("discountAmount", ticket.getDiscountAmount());
		row.put("discountPercentage", ticket.getDiscountPercentage());
		row.put("totalAmount", ticket.getTotalAmount());
		row.put("paidAmount", ticket.getPaidAmount());
		row.put("changeAmount", ticket.getChangeAmount());
		row.put("status", ticket.getStatus());
		row.put("notes", ticket.getNotes());
		row.put("invoiced", ticket.getInvoiced());
		row.put("invoiceNumber", ticket.getInvoiceNumber());
		row.put("customer", ticket.getCustomerCode() == null && ticket.getCustomerName() == null ? null
				: object("customerCode", ticket.getCustomerCode(), "name", ticket.getCustomerName()));
		row.put("createdByUser", user(ticket.getCashierLogin(), ticket.getCashierName()));
		row.put("cashierSession", ticket.getSessionNumber() == null ? null
				: object("sessionNumber", ticket.getSessionNumber()));
		putReception(row, ticket.getCreatedAt(), ticket.getUpdatedAt());
		return row;
	}

	/**
	 * 3.2.0, POS machines step 5: the store's cash movements of the session, in - out, as the store's sessions list adds
	 * them; 0 for a copy without them (a store before 3.2.0).
	 */
	static double cashMovementsNet(HoSession session) {
		double in = session.getCashMovementsIn() == null ? 0.0 : session.getCashMovementsIn();
		double out = session.getCashMovementsOut() == null ? 0.0 : session.getCashMovementsOut();
		return java.math.BigDecimal.valueOf(in).subtract(java.math.BigDecimal.valueOf(out)).doubleValue();
	}

	private static Map<String, Object> sessionRow(HoSession session, Map<Long, Store> storesById,
			SessionTotals totals, Double scannedFaceGap) {
		Map<String, Object> row = new LinkedHashMap<>();
		row.put("id", session.getId());
		putStore(row, session.getStore(), storesById);
		row.put("sessionNumber", session.getSessionNumber());
		row.put("cashierFullName", session.getCashierName() != null ? session.getCashierName() : session.getCashierLogin());
		row.put("cashierUsername", session.getCashierLogin());
		row.put("openedAt", session.getOpenedAt());
		row.put("closedAt", session.getClosedAt());
		row.put("status", session.getStatus());
		row.put("openingCash", session.getOpeningCash());
		row.put("realCash", session.getRealCash());
		row.put("posUserClosureCash", session.getPosUserClosureCash());
		row.put("responsibleClosureCash", session.getResponsibleClosureCash());
		row.put("salesCount", totals.salesCount);
		row.put("totalSalesAmount", totals.salesAmount);
		row.put("returnsCount", totals.returnsCount);
		row.put("totalReturnsAmount", totals.returnsAmount);
		row.put("simpleReturnsAmount", totals.simpleReturnsAmount);
		row.put("voucherReturnsAmount", totals.voucherReturnsAmount);
		// Same as the store's session history: system = opening cash + sales - simple returns + the scanned tickets' face
		// minus net (3.2.0: they are counted on their face), rounded to the millime (3.2.0; was 2 decimals); no difference when the store did not
		// send its scanned tickets' expected values (scannedFaceGap null)
		double system = (session.getOpeningCash() == null ? 0.0 : session.getOpeningCash()) + totals.salesAmount
				- totals.simpleReturnsAmount + (scannedFaceGap == null ? 0.0 : scannedFaceGap)
				+ cashMovementsNet(session) // 3.2.0, step 5: the store's movements in - out (none from an older copy)
				- totals.exchangeCredit; // 3.12.0: in the sales' totals, not money to count
		row.put("cashDifference", session.getPosUserClosureCash() == null || scannedFaceGap == null ? null
				: com.digithink.zsretail.core.utils.Quantities.roundAmount(session.getPosUserClosureCash() - system));
		row.put("responsibleDifference", session.getResponsibleClosureCash() == null || scannedFaceGap == null ? null
				: com.digithink.zsretail.core.utils.Quantities.roundAmount(session.getResponsibleClosureCash() - system));
		row.put("verificationNotes", session.getVerificationNotes());
		row.put("verifiedByName",
				session.getVerifiedByName() != null ? session.getVerifiedByName() : session.getVerifiedByLogin());
		row.put("verifiedAt", session.getVerifiedAt());
		putReception(row, session.getCreatedAt(), session.getUpdatedAt());
		return row;
	}

	private static Map<String, Object> returnRow(HoReturn header, Map<Long, Store> storesById,
			Map<String, HoTicket> originals) {
		Map<String, Object> row = new LinkedHashMap<>();
		row.put("id", header.getId());
		Long storeId = putStore(row, header.getStore(), storesById);
		row.put("returnNumber", header.getReturnNumber());
		if (header.getExchangeSalesNumber() != null) { // 3.7.0, exchange part 1d: the mark, absent on other returns
			row.put("exchangeSalesNumber", header.getExchangeSalesNumber());
		}
		if (header.getVoucherForfeitedAmount() != null) {
			row.put("forfeitedAmount", header.getVoucherForfeitedAmount());
		}
		row.put("returnDate", header.getReturnDate());
		row.put("returnType", header.getReturnType());
		row.put("totalReturnAmount", header.getTotalReturnAmount());
		row.put("notes", header.getNotes());
		row.put("status", header.getStatus());
		row.put("discountPercentage", header.getDiscountPercentage());
		HoTicket original = originals.get(storeId + "|" + header.getOriginalSalesNumber());
		Map<String, Object> originalRow = new LinkedHashMap<>();
		originalRow.put("id", original == null ? null : original.getId());
		originalRow.put("salesNumber", header.getOriginalSalesNumber());
		originalRow.put("salesDate", original == null ? null : original.getSalesDate());
		originalRow.put("totalAmount", original == null ? null : original.getTotalAmount());
		row.put("originalSalesHeader", originalRow);
		row.put("returnVoucher", header.getVoucherNumber() == null ? null
				: object("voucherNumber", header.getVoucherNumber(), "voucherAmount", header.getVoucherAmount(),
						"expiryDate", header.getVoucherExpiryDate()));
		row.put("createdByUser", user(header.getCashierLogin(), header.getCashierName()));
		row.put("cashierSession", header.getSessionNumber() == null ? null
				: object("sessionNumber", header.getSessionNumber()));
		putReception(row, header.getCreatedAt(), header.getUpdatedAt());
		return row;
	}

	/** storeId, storeCode, storeName; returns the store id. */
	private static Long putStore(Map<String, Object> row, Store reference, Map<Long, Store> storesById) {
		Long storeId = reference == null ? null : reference.getId();
		Store store = storesById.get(storeId);
		row.put("storeId", storeId);
		row.put("storeCode", store == null ? null : store.getCode());
		row.put("storeName", store == null ? null : store.getName());
		return storeId;
	}

	/** First and last reception at the head office (head office clock). */
	private static void putReception(Map<String, Object> row, LocalDateTime first, LocalDateTime last) {
		row.put("receivedAt", first);
		row.put("lastReceivedAt", last);
	}

	private static Map<String, Object> user(String login, String name) {
		return login == null && name == null ? null : object("username", login, "fullName", name != null ? name : login);
	}

	// --- Helpers ---

	private Map<Long, Store> storesById() {
		return stores.findAll().stream().collect(Collectors.toMap(Store::getId, Function.identity()));
	}

	/** Sales and returns of each session of the page, from its own store's tickets and returns. */
	private Map<String, SessionTotals> sessionTotals(List<HoSession> page) {
		if (page.isEmpty()) {
			return Collections.emptyMap();
		}
		Set<Long> storeIds = new HashSet<>();
		Set<String> numbers = new HashSet<>();
		for (HoSession session : page) {
			storeIds.add(session.getStore().getId());
			numbers.add(session.getSessionNumber());
		}
		return totalsOf(tickets.salesBySession(storeIds, numbers, FINISHED_TICKETS),
				tickets.exchangeCreditsBySession(storeIds, numbers, FINISHED_TICKETS),
				returns.returnsBySession(storeIds, numbers, FINISHED_RETURNS));
	}

	/**
	 * By "storeId|session number", from the rows of salesBySession, exchangeCreditsBySession and returnsBySession; a session
	 * of no row has none. The store and number lists of a page are crossed: some of these sessions may not be of the page.
	 */
	private static Map<String, SessionTotals> totalsOf(List<Object[]> sales, List<Object[]> credits, List<Object[]> returned) {
		Map<String, SessionTotals> totals = new HashMap<>();
		Function<Object[], SessionTotals> of = row -> totals.computeIfAbsent(row[0] + "|" + row[1], key -> new SessionTotals());
		for (Object[] row : sales) {
			SessionTotals total = of.apply(row);
			total.salesCount = longOf(row[2]);
			total.salesAmount = doubleOf(row[3]);
		}
		for (Object[] row : credits) {
			SessionTotals total = of.apply(row);
			total.exchangeCredit += doubleOf(row[3]);
			total.exchangeCreditPayments.add(longOf(row[2]));
		}
		for (Object[] row : returned) {
			SessionTotals total = of.apply(row);
			double amount = doubleOf(row[4]);
			total.returnsCount += longOf(row[3]);
			total.returnsAmount += amount;
			if (ReturnType.SIMPLE_RETURN.name().equals(row[2])) {
				total.simpleReturnsAmount += amount;
			} else if (ReturnType.RETURN_VOUCHER.name().equals(row[2])) {
				total.voucherReturnsAmount += amount;
			}
		}
		return totals;
	}

	/** The head office tickets returned by these returns, by "storeId|salesNumber". */
	private Map<String, HoTicket> originalTickets(List<HoReturn> page) {
		Set<Long> storeIds = new HashSet<>();
		Set<String> numbers = new HashSet<>();
		for (HoReturn header : page) {
			if (header.getOriginalSalesNumber() != null) {
				storeIds.add(header.getStore().getId());
				numbers.add(header.getOriginalSalesNumber());
			}
		}
		Map<String, HoTicket> originals = new HashMap<>();
		if (!numbers.isEmpty()) {
			for (HoTicket ticket : tickets.findByStoreIdInAndSalesNumberIn(storeIds, numbers)) {
				originals.put(ticket.getStore().getId() + "|" + ticket.getSalesNumber(), ticket);
			}
		}
		return originals;
	}

	private static String key(HoSession session) {
		return session.getStore().getId() + "|" + session.getSessionNumber();
	}

	private static Map<String, Object> pageOf(Page<?> page, List<Map<String, Object>> rows) {
		Map<String, Object> answer = new LinkedHashMap<>();
		answer.put("content", rows);
		answer.put("totalElements", page.getTotalElements());
		answer.put("totalPages", page.getTotalPages());
		answer.put("number", page.getNumber());
		answer.put("size", page.getSize());
		return answer;
	}

	private static Map<Long, Long> counts(List<Object[]> rows) {
		Map<Long, Long> counts = new HashMap<>();
		for (Object[] row : rows) {
			counts.put((Long) row[0], longOf(row[1]));
		}
		return counts;
	}

	/** Keys and values in turn; keeps the order. */
	/** A line's item: code and name, and its variant when the head office item has one (I-24; else the shape of before). */
	private static Map<String, Object> itemObject(String code, String name, Map<String, String> variants) {
		Map<String, Object> item = object("itemCode", code, "name", name);
		if (variants.get(code) != null) item.put("variantDescription", variants.get(code));
		return item;
	}

	private static Map<String, Object> object(Object... keysAndValues) {
		Map<String, Object> object = new LinkedHashMap<>();
		for (int i = 0; i < keysAndValues.length; i += 2) {
			object.put((String) keysAndValues[i], keysAndValues[i + 1]);
		}
		return object;
	}

	private static Object[] first(List<Object[]> rows) {
		return rows == null || rows.isEmpty() || rows.get(0) == null ? new Object[] { 0L, null } : rows.get(0);
	}

	private static long longOf(Object value) {
		return value == null ? 0L : ((Number) value).longValue();
	}

	private static double doubleOf(Object value) {
		return value == null ? 0.0 : ((Number) value).doubleValue();
	}

	private static final class SessionTotals {
		long salesCount;
		double salesAmount;
		long returnsCount;
		double returnsAmount;
		double simpleReturnsAmount;
		double voucherReturnsAmount;
		/** 3.12.0: the credits of the session's exchanges, and the ids of their payments. */
		double exchangeCredit;
		final Set<Long> exchangeCreditPayments = new HashSet<>();
	}

	/**
	 * The filters and paging of a list, parsed from the request. Never null for the queries: absent dates become
	 * {@link #NO_START} / {@link #NO_END}, an absent store 0, absent texts "" (and "%" for the number pattern).
	 */
	@Getter
	public static final class HistoryQuery {

		private final int page;
		private final int size;
		private final long storeId;
		private final LocalDateTime dateFrom;
		private final LocalDateTime dateTo;
		/** Lower-case LIKE pattern: "%" + number + "%", or "%". */
		private final String number;
		/** Upper-case status name, or "" for any. */
		private final String status;
		/** Exact session number, or "" for any. */
		private final String sessionNumber;
		/** 3.6.0, conventions B5: the copies' exact convention code, or "" for any (the tickets list only). */
		private final String conventionCode;

		private HistoryQuery(int page, int size, long storeId, LocalDateTime dateFrom, LocalDateTime dateTo,
				String number, String status, String sessionNumber) {
			this(page, size, storeId, dateFrom, dateTo, number, status, sessionNumber, "");
		}

		private HistoryQuery(int page, int size, long storeId, LocalDateTime dateFrom, LocalDateTime dateTo,
				String number, String status, String sessionNumber, String conventionCode) {
			this.conventionCode = conventionCode;
			this.page = page;
			this.size = size;
			this.storeId = storeId;
			this.dateFrom = dateFrom;
			this.dateTo = dateTo;
			this.number = number;
			this.status = status;
			this.sessionNumber = sessionNumber;
		}

		/**
		 * Dates as yyyy-MM-dd (from: start of the day, to: end of the day) or yyyy-MM-ddTHH:mm[:ss] (exact). Status
		 * blank or "all" (any case) means any status. Page from 0; size 10 by default, 1 to 200. Throws
		 * IllegalArgumentException (answered 400) on a date that cannot be read or a page below 0.
		 */
		public static HistoryQuery of(Integer page, Integer size, Long storeId, String dateFrom, String dateTo,
				String number, String status, String sessionNumber) {
			int pageNumber = page == null ? 0 : page;
			if (pageNumber < 0) {
				throw new IllegalArgumentException("page must be 0 or more");
			}
			int pageSize = size == null || size < 1 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
			String statusValue = blank(status) || "all".equalsIgnoreCase(status.trim()) ? ""
					: status.trim().toUpperCase();
			return new HistoryQuery(pageNumber, pageSize, storeId == null ? 0L : storeId,
					date(dateFrom, "dateFrom", false), date(dateTo, "dateTo", true),
					blank(number) ? "%" : "%" + number.trim().toLowerCase() + "%", statusValue,
					blank(sessionNumber) ? "" : sessionNumber.trim());
		}

		/** 3.6.0, conventions B5: the same query for one convention's tickets (blank: any, as before). */
		public HistoryQuery withConvention(String code) {
			return new HistoryQuery(page, size, storeId, dateFrom, dateTo, number, status, sessionNumber,
					blank(code) ? "" : code.trim());
		}

		PageRequest pageable(Sort sort) {
			return PageRequest.of(page, size, sort);
		}

		private static LocalDateTime date(String value, String name, boolean end) {
			if (blank(value)) {
				return end ? NO_END : NO_START;
			}
			String text = value.trim();
			try {
				if (text.length() == 10) {
					LocalDate day = LocalDate.parse(text);
					// 23:59:59.9999999: the last instant SQL Server's datetime2 keeps (nanoseconds would round up)
					return end ? day.atTime(23, 59, 59, 999_999_900) : day.atStartOfDay();
				}
				return LocalDateTime.parse(text);
			} catch (DateTimeParseException e) {
				throw new IllegalArgumentException(
						"Invalid " + name + " '" + value + "': expected yyyy-MM-dd or yyyy-MM-ddTHH:mm");
			}
		}

		private static boolean blank(String value) {
			return value == null || value.trim().isEmpty();
		}
	}
}
