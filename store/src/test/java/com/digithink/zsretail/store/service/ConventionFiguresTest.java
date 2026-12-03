package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.store.service.ConventionFigures.Line;
import com.digithink.zsretail.store.service.ConventionFigures.Piece;
import com.digithink.zsretail.store.service.ConventionFigures.Ticket;

/**
 * 3.6.0, conventions step 5, part B1: the Relevé's figures of a ticket and of its returns (public, paid, discount, net),
 * the one rule the store's statement and part B2's copies read.
 */
class ConventionFiguresTest {

	private static final LocalDateTime DAY = LocalDateTime.of(2026, 12, 3, 10, 0);

	private static Line line(long id, String quantity, double unitTtc, double ttc, Double conventionAmount) {
		return new Line(id, "ITEM-" + id, new BigDecimal(quantity), unitTtc, ttc, conventionAmount);
	}

	private static Line stamp(long id) {
		return new Line(id, ReturnHeaderService.TAX_STAMP_CODE, BigDecimal.ONE, 1.0, 1.0, null);
	}

	private static Piece piece(long lineId, long returnId, String quantity) {
		return new Piece(lineId, returnId, "R-" + returnId, DAY.plusDays(returnId), new BigDecimal(quantity));
	}

	private static Ticket of(Double pct, Double amount, List<Line> lines, Piece... pieces) {
		return ConventionFigures.of(pct, amount, lines, new ArrayList<>(Arrays.asList(pieces)));
	}

	private static void money(String expected, BigDecimal actual) {
		assertEquals(new BigDecimal(expected), actual, "expected " + expected + ", got " + actual);
	}

	@Test
	@DisplayName("A line capped by the month's amount (100.000 at 20 %, g = 0.5): paid 90 (what the member paid), not the"
			+ " limits' 40; discount 10")
	void cappedLine() {
		Ticket t = of(null, null, Collections.singletonList(line(1, "1", 100.0, 90.0, 40.0)));
		money("100.000", t.publicAmount);
		money("90.000", t.paidAmount);
		money("10.000", t.discountAmount());
		money("10.000", t.netDiscountAmount());
		assertTrue(t.returns.isEmpty());
		assertFalse(t.returnedInFull);
	}

	@Test
	@DisplayName("Points, a voucher, meal tickets are payments: no ticket discount, paid = the line's TTC")
	void paymentsChangeNothing() {
		// The header's discount is null and 0 (a ticket paid partly with points stores them apart: loyaltyDeductionAmount)
		Ticket a = of(null, 0.0, Collections.singletonList(line(1, "2", 50.0, 80.0, 80.0)));
		money("100.000", a.publicAmount);
		money("80.000", a.paidAmount);
		money("20.000", a.discountAmount());
	}

	@Test
	@DisplayName("Only the counted lines (a convention amount), never the fiscal stamp; a public line is out of the figures"
			+ " but in the goods of the ticket's factor")
	void countedLinesOnly() {
		// Goods 60 + 40 = 100 (the stamp left out); a ticket discount of 10.000: factor 0.9
		Ticket t = of(null, 10.0, Arrays.asList(line(1, "1", 75.0, 60.0, 54.0), line(2, "1", 40.0, 40.0, null), stamp(3)));
		money("75.000", t.publicAmount);
		money("54.000", t.paidAmount);
		money("21.000", t.discountAmount());
	}

	@Test
	@DisplayName("A ticket discount in percentage (10 %): each counted line's TTC x 0.9")
	void ticketPercentage() {
		Ticket t = of(10.0, 3.0, Arrays.asList(line(1, "3", 12.5, 30.0, 27.0)));
		money("37.500", t.publicAmount);
		money("27.000", t.paidAmount);
	}

	@Test
	@DisplayName("A partial return (1 of 3): its share of the public and of the paid value; the net; not returned in full")
	void partialReturn() {
		Ticket t = of(null, null, Collections.singletonList(line(1, "3", 12.5, 30.0, 30.0)), piece(1, 7, "1"));
		assertEquals(1, t.returns.size());
		assertEquals("R-7", t.returns.get(0).returnNumber);
		money("12.500", t.returns.get(0).publicAmount);
		money("10.000", t.returns.get(0).paidAmount);
		money("25.000", t.netPublicAmount());
		money("20.000", t.netPaidAmount());
		money("5.000", t.netDiscountAmount());
		assertFalse(t.returnedInFull);
	}

	@Test
	@DisplayName("A full return over two returns: the net is 0, returned in full; a public line left does not matter")
	void fullReturn() {
		List<Line> lines = Arrays.asList(line(1, "2", 50.0, 80.0, 80.0), line(2, "1", 9.9, 9.9, null));
		Ticket t = of(null, null, lines, piece(1, 4, "1"), piece(1, 5, "1"));
		assertEquals(2, t.returns.size());
		money("0.000", t.netPublicAmount());
		money("0.000", t.netPaidAmount());
		money("0.000", t.netDiscountAmount());
		assertTrue(t.returnedInFull);
	}

	@Test
	@DisplayName("Three returns of one piece of a 10.000 line of 3: 3.333, 3.334, 3.333, the net exactly 0")
	void thirds() {
		Ticket t = of(null, null, Collections.singletonList(line(1, "3", 4.0, 10.0, 10.0)), piece(1, 1, "1"),
				piece(1, 2, "1"), piece(1, 3, "1"));
		money("3.333", t.returns.get(0).paidAmount);
		money("3.334", t.returns.get(1).paidAmount);
		money("3.333", t.returns.get(2).paidAmount);
		money("4.000", t.returns.get(1).publicAmount);
		money("0.000", t.netPaidAmount());
		money("0.000", t.netPublicAmount());
	}

	@Test
	@DisplayName("A return of a public line only is not listed; its pieces of a counted line are")
	void returnOfAPublicLine() {
		List<Line> lines = Arrays.asList(line(1, "1", 20.0, 16.0, 16.0), line(2, "1", 5.0, 5.0, null));
		Ticket t = of(null, null, lines, piece(2, 1, "1"), piece(1, 2, "1"), piece(2, 2, "1"));
		assertEquals(1, t.returns.size());
		assertEquals("R-2", t.returns.get(0).returnNumber);
		money("16.000", t.returns.get(0).paidAmount);
	}

	@Test
	@DisplayName("A bulk quantity and a float's noise: 0.250 x 12.4 = 3.100; 3 x 0.1 TTC with factor 0.9 = 0.270")
	void exactDecimals() {
		Ticket bulk = of(null, null, Collections.singletonList(line(1, "0.250", 12.4, 3.1, 3.1)));
		money("3.100", bulk.publicAmount);
		money("3.100", bulk.paidAmount);
		Ticket noise = of(10.0, null, Collections.singletonList(line(1, "3", 0.1, 0.30000000000000004, 0.27)));
		money("0.270", noise.paidAmount);
	}
}
