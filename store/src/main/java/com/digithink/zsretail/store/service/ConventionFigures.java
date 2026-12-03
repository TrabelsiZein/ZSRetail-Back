package com.digithink.zsretail.store.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.digithink.zsretail.core.model.SalesLine;

/**
 * 3.6.0, conventions step 5, part B1 (docs/modules/conventions.md, "The Relevé (part B1, store)"): what a ticket with a
 * convention benefit gave, and what each of its returns took back. The one place of the rule: the store's Relevé reads
 * it, and part B2 copies its figures up to the head office (so both sides agree to the millime).
 * <ul>
 * <li>A <b>counted line</b>: a line with a convention amount (sales_line.convention_amount, L1), never the fiscal
 * stamp. The amount itself is the limits' figure and is not used here: a line capped at the month's amount (L2) counts
 * whole here, its public part included.</li>
 * <li><b>Public</b>: its quantity x its unit price TTC (the list price). <b>Paid</b>: its TTC x the ticket's factor
 * ({@link ConventionUsage#ticketFactor(Double, Double, double)}: the ticket discount over the goods, the stamp left
 * out); the loyalty points, vouchers and meal tickets are payments and change nothing. <b>Discount</b>: public - paid.</li>
 * <li>A <b>return</b> takes back, of each counted line, its share by quantity (of the public and of the paid value),
 * whatever its date. Each document is rounded to the millime, a return as the difference of the cumulative amounts
 * returned before and after it, so the returns of a ticket returned in full add up exactly to the ticket (one of three
 * pieces of 10.000: 3.333, 3.334, 3.333).</li>
 * </ul>
 * Exact arithmetic: each value as the decimal it prints as, the products and shares at 18 places, then 9, then half up
 * to the millime (as Quantities.roundExactSum).
 */
public final class ConventionFigures {

	private static final int SHARE_SCALE = 18;

	private ConventionFigures() {
	}

	/** One line of the ticket, as sold. */
	public static final class Line {
		final long id;
		final String itemCode;
		final BigDecimal quantity;
		final Double unitPriceIncludingVat;
		final Double lineTotalIncludingVat;
		final Double conventionAmount;

		public Line(long id, String itemCode, BigDecimal quantity, Double unitPriceIncludingVat,
				Double lineTotalIncludingVat, Double conventionAmount) {
			this.id = id;
			this.itemCode = itemCode;
			this.quantity = quantity;
			this.unitPriceIncludingVat = unitPriceIncludingVat;
			this.lineTotalIncludingVat = lineTotalIncludingVat;
			this.conventionAmount = conventionAmount;
		}

		boolean stamp() {
			return ReturnHeaderService.TAX_STAMP_CODE.equals(itemCode);
		}

		public boolean counted() {
			return conventionAmount != null && !stamp() && quantity != null && quantity.signum() > 0;
		}

		double ttc() {
			return lineTotalIncludingVat == null ? 0.0 : lineTotalIncludingVat;
		}
	}

	/** B2: a sold line as the copies read it (the entity, its item loaded), the same fields as statementLines'. */
	public static Line line(SalesLine line) {
		return new Line(line.getId() == null ? 0L : line.getId(), line.getItem() == null ? null : line.getItem().getItemCode(),
				line.getQuantity(), line.getUnitPriceIncludingVat(), line.getLineTotalIncludingVat(), line.getConventionAmount());
	}

	/** A row of ReturnLineRepository.statementReturns: {sold line id, return id, number, date, quantity}. */
	public static Piece piece(Object[] row) {
		return new Piece(((Number) row[0]).longValue(), ((Number) row[1]).longValue(), (String) row[2],
				(LocalDateTime) row[3], (BigDecimal) row[4]);
	}

	/** A piece of a return: the quantity it took back of one sold line. */
	public static final class Piece {
		public final long lineId;
		public final long returnId;
		final String returnNumber;
		final LocalDateTime returnDate;
		final BigDecimal quantity;

		public Piece(long lineId, long returnId, String returnNumber, LocalDateTime returnDate, BigDecimal quantity) {
			this.lineId = lineId;
			this.returnId = returnId;
			this.returnNumber = returnNumber;
			this.returnDate = returnDate;
			this.quantity = quantity;
		}
	}

	/** What one return took back of the counted lines, to the millime. */
	public static final class Returned {
		public final long returnId;
		public final String returnNumber;
		public final LocalDateTime returnDate;
		public final BigDecimal publicAmount;
		public final BigDecimal paidAmount;

		Returned(long returnId, String returnNumber, LocalDateTime returnDate, BigDecimal publicAmount,
				BigDecimal paidAmount) {
			this.returnId = returnId;
			this.returnNumber = returnNumber;
			this.returnDate = returnDate;
			this.publicAmount = publicAmount;
			this.paidAmount = paidAmount;
		}
	}

	/** A ticket's figures: as sold, its returns (in the order made), the net. */
	public static final class Ticket {
		public final BigDecimal publicAmount;
		public final BigDecimal paidAmount;
		public final List<Returned> returns;
		/** Every counted line returned in full ("rendu"). */
		public final boolean returnedInFull;

		Ticket(BigDecimal publicAmount, BigDecimal paidAmount, List<Returned> returns, boolean returnedInFull) {
			this.publicAmount = publicAmount;
			this.paidAmount = paidAmount;
			this.returns = Collections.unmodifiableList(returns);
			this.returnedInFull = returnedInFull;
		}

		public BigDecimal discountAmount() {
			return publicAmount.subtract(paidAmount);
		}

		public BigDecimal netPublicAmount() {
			BigDecimal net = publicAmount;
			for (Returned r : returns) {
				net = net.subtract(r.publicAmount);
			}
			return net;
		}

		public BigDecimal netPaidAmount() {
			BigDecimal net = paidAmount;
			for (Returned r : returns) {
				net = net.subtract(r.paidAmount);
			}
			return net;
		}

		public BigDecimal netDiscountAmount() {
			return netPublicAmount().subtract(netPaidAmount());
		}
	}

	/**
	 * The figures of a ticket: its ticket discount (percentage, amount; as stored on the header), every line of it (the
	 * goods give the factor), and the returned pieces of its lines in the order the returns were made (pieces of lines
	 * that do not count are ignored; a return of none of them is not listed).
	 */
	public static Ticket of(Double discountPercentage, Double discountAmount, List<Line> lines, List<Piece> pieces) {
		double goods = 0.0;
		for (Line line : lines) {
			if (!line.stamp()) {
				goods += line.ttc();
			}
		}
		BigDecimal factor = BigDecimal.valueOf(ConventionUsage.ticketFactor(discountPercentage, discountAmount, goods));
		Map<Long, Line> counted = new LinkedHashMap<>();
		Map<Long, BigDecimal> publicOf = new HashMap<>();
		Map<Long, BigDecimal> paidOf = new HashMap<>();
		BigDecimal sold = BigDecimal.ZERO;
		BigDecimal paid = BigDecimal.ZERO;
		for (Line line : lines) {
			if (!line.counted()) {
				continue;
			}
			counted.put(line.id, line);
			BigDecimal p = decimal(line.unitPriceIncludingVat).multiply(line.quantity);
			BigDecimal q = BigDecimal.valueOf(line.ttc()).multiply(factor);
			publicOf.put(line.id, p);
			paidOf.put(line.id, q);
			sold = sold.add(p);
			paid = paid.add(q);
		}
		// The returns, in the order made: each the cumulative returned amount after it minus the one before it
		Map<Long, List<Piece>> byReturn = new LinkedHashMap<>();
		for (Piece piece : pieces) {
			if (counted.containsKey(piece.lineId) && piece.quantity != null && piece.quantity.signum() > 0) {
				byReturn.computeIfAbsent(piece.returnId, k -> new ArrayList<>()).add(piece);
			}
		}
		Map<Long, BigDecimal> returnedQuantity = new HashMap<>();
		List<Returned> returns = new ArrayList<>();
		BigDecimal publicBefore = BigDecimal.ZERO;
		BigDecimal paidBefore = BigDecimal.ZERO;
		for (List<Piece> one : byReturn.values()) {
			for (Piece piece : one) {
				returnedQuantity.merge(piece.lineId, piece.quantity, BigDecimal::add);
			}
			BigDecimal publicAfter = BigDecimal.ZERO;
			BigDecimal paidAfter = BigDecimal.ZERO;
			for (Map.Entry<Long, BigDecimal> r : returnedQuantity.entrySet()) {
				Line line = counted.get(r.getKey());
				publicAfter = publicAfter.add(share(publicOf.get(line.id), line.quantity, r.getValue()));
				paidAfter = paidAfter.add(share(paidOf.get(line.id), line.quantity, r.getValue()));
			}
			publicAfter = millime(publicAfter);
			paidAfter = millime(paidAfter);
			Piece first = one.get(0);
			returns.add(new Returned(first.returnId, first.returnNumber, first.returnDate,
					publicAfter.subtract(publicBefore), paidAfter.subtract(paidBefore)));
			publicBefore = publicAfter;
			paidBefore = paidAfter;
		}
		boolean inFull = !counted.isEmpty();
		for (Line line : counted.values()) {
			BigDecimal back = returnedQuantity.get(line.id);
			if (back == null || back.compareTo(line.quantity) < 0) {
				inFull = false;
				break;
			}
		}
		return new Ticket(millime(sold), millime(paid), returns, inFull);
	}

	/** The share of a line's value for the quantity returned (never more than the whole line). */
	private static BigDecimal share(BigDecimal value, BigDecimal sold, BigDecimal returned) {
		if (returned.compareTo(sold) >= 0) {
			return value;
		}
		return value.multiply(returned).divide(sold, SHARE_SCALE, RoundingMode.HALF_UP);
	}

	/** Exact, cut at 9 decimals (a float's noise), then half up to the millime. */
	static BigDecimal millime(BigDecimal value) {
		return value.setScale(9, RoundingMode.HALF_UP).setScale(3, RoundingMode.HALF_UP);
	}

	private static BigDecimal decimal(Double value) {
		return value == null ? BigDecimal.ZERO : BigDecimal.valueOf(value);
	}
}
