package com.digithink.zsretail.store.seller.service;

import static com.digithink.zsretail.core.service.ReportValues.toDouble;
import static com.digithink.zsretail.core.service.ReportValues.toFrom;
import static com.digithink.zsretail.core.service.ReportValues.toLong;
import static com.digithink.zsretail.core.service.ReportValues.toQuantity;
import static com.digithink.zsretail.core.service.ReportValues.toTo;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.persistence.EntityManager;
import javax.persistence.PersistenceContext;
import javax.persistence.Query;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.store.seller.SellerRefusal;
import com.digithink.zsretail.store.seller.model.Seller;
import com.digithink.zsretail.store.service.SalesReportService;

/**
 * 3.7.0, sellers B7 (docs/modules/sellers.md, "The report per seller"): GET /sellers/report. One row per seller, the
 * "Sans vendeur" row (the lines without one) and the store's total for a period.
 * <ul>
 * <li><b>Sales</b>: the completed tickets of the period, the sales report's amounts (SalesReportService.LINE_KEPT: the
 * ticket discount and the loyalty points spread on the lines), so the total row is the sales report's total. The
 * tickets a row counts are the tickets with at least one of its lines: a ticket with two sellers counts once for each
 * (the rows' counts may add up to more than the store's); the total counts each ticket once. Average basket: the
 * sales with VAT / the tickets.</li>
 * <li><b>Returns</b>: the completed returns of the period (the return's date, whatever the sale's), each line on the
 * seller of its original sales line, at what was given back: its share of the return's total (the lines are stored
 * before the ticket discount and the points; the header's total after them). Net = sales - returns.</li>
 * <li>Rows: every active seller (zeros included) and any seller with a sale or a return in the period; by sales with
 * VAT, then code. With a seller asked, that seller's row only, no "Sans vendeur" row; the total stays the store's.</li>
 * <li>Rounding: each amount of the total is its sum rounded to 3 decimals, half up, as the sales report shows its
 * total. The rows (every seller and "Sans vendeur", before a seller is picked out) share it exactly: each row its
 * amount cut to the thousandth, the thousandths left to the rows with the largest remainders (allocate). A 5% discount
 * on a ticket of 12.308 leaves 11.6926 on its row; three such rows rounded alone made 35.079 for a total of 35.078.
 * So the rows always add up to the total row, the net (sales - returns) too.</li>
 * </ul>
 * Four queries, whatever the period: the sellers, the sales per seller, the store's sales, the return lines.
 */
@Service
@ConditionalOnInstallation(Installation.SELLER)
@SuppressWarnings("unchecked")
public class SellerReport {

	@PersistenceContext
	private EntityManager em;

	/** The four amounts of a row: summed unrounded, then given their share of the total to the thousandth (allocate). */
	static final int SALES_HT = 0;
	static final int SALES_TTC = 1;
	static final int RETURNS_HT = 2;
	static final int RETURNS_TTC = 3;

	/** A row's figures: its amounts unrounded, then their share of the total to 3 decimals (rounded). */
	public static class Figures {
		public long tickets;
		public BigDecimal quantity = BigDecimal.ZERO;
		public double salesHt;
		public double salesTtc;
		public BigDecimal returnsQuantity = BigDecimal.ZERO;
		public double returnsHt;
		public double returnsTtc;
		final BigDecimal[] rounded = new BigDecimal[4];

		double raw(int amount) {
			return amount == SALES_HT ? salesHt
					: amount == SALES_TTC ? salesTtc : amount == RETURNS_HT ? returnsHt : returnsTtc;
		}

		BigDecimal amount(int amount) {
			return rounded[amount] != null ? rounded[amount] : round(raw(amount));
		}

		void addReturn(BigDecimal quantity, double ht, double ttc) {
			returnsQuantity = returnsQuantity.add(quantity == null ? BigDecimal.ZERO : quantity);
			returnsHt += ht;
			returnsTtc += ttc;
		}

		boolean empty() {
			return tickets == 0 && returnsQuantity.signum() == 0 && returnsTtc == 0;
		}

		Map<String, Object> answer() {
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("tickets", tickets);
			row.put("quantity", quantity.stripTrailingZeros());
			BigDecimal ttc = amount(SALES_TTC);
			row.put("salesHt", amount(SALES_HT));
			row.put("salesTtc", ttc);
			row.put("averageBasket", tickets == 0 ? null : ttc.divide(BigDecimal.valueOf(tickets), 3, RoundingMode.HALF_UP));
			row.put("returnsQuantity", returnsQuantity.stripTrailingZeros());
			row.put("returnsHt", amount(RETURNS_HT));
			row.put("returnsTtc", amount(RETURNS_TTC));
			row.put("netHt", amount(SALES_HT).subtract(amount(RETURNS_HT)));
			row.put("netTtc", ttc.subtract(amount(RETURNS_TTC)));
			return row;
		}
	}

	@Transactional(readOnly = true)
	public Map<String, Object> report(LocalDate dateFrom, LocalDate dateTo, Long sellerId) {
		LocalDate from = dateFrom != null ? dateFrom : LocalDate.now();
		LocalDate to = dateTo != null ? dateTo : from;
		if (to.isBefore(from)) {
			throw SellerRefusal.badRequest(SellerRefusal.REPORT_PERIOD, "The period ends before it starts.", "from",
					from.toString(), "to", to.toString());
		}
		Map<Long, Seller> sellers = new LinkedHashMap<>();
		for (Seller s : (List<Seller>) em.createQuery("SELECT s FROM Seller s ORDER BY s.code").getResultList()) {
			sellers.put(s.getId(), s);
		}
		if (sellerId != null && !sellers.containsKey(sellerId)) {
			throw SellerRefusal.notFound(sellerId);
		}

		// every seller and the lines without one (the key null), whatever the seller asked: each total is shared
		// among all of them (allocate)
		Map<Long, Figures> bySeller = new HashMap<>();
		String kept = SalesReportService.LINE_KEPT;
		String sales = "SELECT sl.sellerId, COUNT(DISTINCT sl.salesHeader.id), SUM(sl.quantity), "
				+ "SUM(sl.lineTotal * " + kept + "), SUM(sl.lineTotalIncludingVat * " + kept + ") FROM SalesLine sl "
				+ "WHERE sl.salesHeader.status = 'COMPLETED' AND sl.salesHeader.salesDate BETWEEN :from AND :to ";
		Query perSeller = em.createQuery(sales + "GROUP BY sl.sellerId");
		period(perSeller, from, to);
		for (Object[] r : (List<Object[]>) perSeller.getResultList()) {
			Figures f = bySeller.computeIfAbsent(id(r[0]), k -> new Figures());
			f.tickets = toLong(r[1]);
			f.quantity = toQuantity(r[2]);
			f.salesHt = toDouble(r[3]);
			f.salesTtc = toDouble(r[4]);
		}

		Figures total = new Figures();
		Query store = em.createQuery(sales.replaceFirst("sl\\.sellerId, ", ""));
		period(store, from, to);
		Object[] t = (Object[]) store.getSingleResult();
		total.tickets = toLong(t[0]);
		total.quantity = toQuantity(t[1]);
		total.salesHt = toDouble(t[2]);
		total.salesTtc = toDouble(t[3]);

		returns(from, to, bySeller, total);
		allocate(bySeller, total);

		List<Map<String, Object>> rows = new ArrayList<>();
		List<Map.Entry<Seller, Figures>> shown = new ArrayList<>();
		for (Seller s : sellers.values()) {
			if (sellerId != null && !sellerId.equals(s.getId())) {
				continue;
			}
			Figures f = bySeller.get(s.getId());
			boolean active = s.getActive() == null || s.getActive();
			if (f == null && (active || sellerId != null)) {
				f = new Figures();
			}
			if (f != null) {
				shown.add(new java.util.AbstractMap.SimpleEntry<>(s, f));
			}
		}
		shown.sort(Comparator.comparing((Map.Entry<Seller, Figures> e) -> -e.getValue().salesTtc)
				.thenComparing(e -> e.getKey().getCode()));
		for (Map.Entry<Seller, Figures> e : shown) {
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("sellerId", e.getKey().getId());
			row.put("code", e.getKey().getCode());
			row.put("name", e.getKey().getName());
			row.put("active", e.getKey().getActive() == null || e.getKey().getActive());
			row.putAll(e.getValue().answer());
			rows.add(row);
		}

		Map<String, Object> answer = new LinkedHashMap<>();
		answer.put("dateFrom", from.toString());
		answer.put("dateTo", to.toString());
		answer.put("sellerId", sellerId);
		answer.put("rows", rows);
		answer.put("noSeller", sellerId != null ? null : bySeller.getOrDefault(null, new Figures()).answer());
		answer.put("total", total.answer());
		return answer;
	}

	/**
	 * The completed returns of the period, line by line, each at its share of its return's total (the header's total /
	 * the sum of its lines with VAT; 1 when the lines sum to 0), on the seller of its original line.
	 */
	private void returns(LocalDate from, LocalDate to, Map<Long, Figures> bySeller, Figures total) {
		Query q = em.createQuery("SELECT ol.sellerId, r.id, r.totalReturnAmount, rl.quantity, rl.lineTotal, "
				+ "rl.lineTotalIncludingVat FROM ReturnLine rl JOIN rl.returnHeader r JOIN rl.originalSalesLine ol "
				+ "WHERE r.status = 'COMPLETED' AND r.returnDate BETWEEN :from AND :to ORDER BY r.id");
		period(q, from, to);
		List<Object[]> lines = q.getResultList();
		Map<Long, Double> linesTtc = new HashMap<>();
		for (Object[] l : lines) {
			linesTtc.merge(id(l[1]), toDouble(l[5]), Double::sum);
		}
		for (Object[] l : lines) {
			double sum = linesTtc.get(id(l[1]));
			Double header = l[2] == null ? null : toDouble(l[2]);
			double share = header == null || sum == 0 ? 1.0 : header / sum;
			BigDecimal quantity = toQuantity(l[3]);
			double ht = toDouble(l[4]) * share;
			double ttc = toDouble(l[5]) * share;
			total.addReturn(quantity, ht, ttc);
			bySeller.computeIfAbsent(id(l[0]), k -> new Figures()).addReturn(quantity, ht, ttc);
		}
	}

	/**
	 * Each amount of the total rounded to 3 decimals, half up (the sales report's total as shown), then shared among
	 * the rows so that they add up to it exactly: each row its amount cut to the thousandth, then one thousandth more
	 * to the rows with the largest remainders (on a tie, in the rows' order: no seller first, then by seller id) until
	 * the total is reached. A row is never more than a thousandth from its own rounding.
	 */
	static void allocate(Map<Long, Figures> rows, Figures total) {
		List<Map.Entry<Long, Figures>> ordered = new ArrayList<>(rows.entrySet());
		ordered.sort(Comparator.comparing(Map.Entry::getKey, Comparator.nullsFirst(Comparator.naturalOrder())));
		int n = ordered.size();
		for (int a = 0; a < 4; a++) {
			double sum = 0;
			long[] base = new long[n];
			double[] rest = new double[n];
			long given = 0;
			for (int i = 0; i < n; i++) {
				double raw = ordered.get(i).getValue().raw(a);
				sum += raw;
				// cut to the thousandth; a hair under a whole thousandth (binary floating point) taken as that thousandth
				double millimes = raw * 1000.0;
				base[i] = (long) Math.floor(millimes + 1e-6);
				rest[i] = millimes - base[i];
				given += base[i];
			}
			long target = round(sum).movePointRight(3).longValueExact();
			List<Integer> byRest = new ArrayList<>();
			for (int i = 0; i < n; i++) {
				byRest.add(i);
			}
			byRest.sort((x, y) -> Double.compare(rest[y], rest[x]));
			for (int k = 0; given < target && k < n; k++, given++) {
				base[byRest.get(k)]++;
			}
			for (int i = 0; i < n; i++) {
				ordered.get(i).getValue().rounded[a] = BigDecimal.valueOf(base[i], 3);
			}
			total.rounded[a] = BigDecimal.valueOf(target, 3);
		}
	}

	private static void period(Query q, LocalDate from, LocalDate to) {
		q.setParameter("from", toFrom(from)).setParameter("to", toTo(to));
	}

	private static Long id(Object o) {
		return o == null ? null : ((Number) o).longValue();
	}

	static BigDecimal round(double value) {
		return BigDecimal.valueOf(value).setScale(3, RoundingMode.HALF_UP);
	}
}
