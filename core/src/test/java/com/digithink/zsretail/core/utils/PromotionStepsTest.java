package com.digithink.zsretail.core.utils;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionAfterLast;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.utils.PromotionSteps.Refusal;

/**
 * 3.12.0, topic 3 (docs/modules/promotion.md, "The progressive promotion"): the steps of a progressive promotion, read from
 * their text: what is refused, the percentage of each piece, the two ways past the last step, and the four amounts of the
 * plan worked out with them alone (the engine's own tests give them by the real path).
 */
class PromotionStepsTest {

	private static final String STEPS = "2:10;3:30;4:40";

	@Test
	@DisplayName("Every piece from the 2nd to the last one has its step, 0 allowed: 2:0;3:20 is \"buy 2, the 3rd at 20 %\"")
	void read() {
		PromotionSteps steps = PromotionSteps.parse(STEPS, null);
		assertEquals(4, steps.last());
		assertEquals(2, steps.first());
		assertArrayEquals(new double[] { 10, 30, 40 }, steps.percentages());
		PromotionSteps third = PromotionSteps.parse("2:0;3:20", null);
		assertEquals(3, third.first(), "below 3 pieces it gives nothing");
		assertEquals(3, third.last());
		assertEquals(0, third.percentageOf(2));
		assertEquals(20, third.percentageOf(3));
		assertEquals("2:0;3:20", third.text());
	}

	@Test
	@DisplayName("The stored writing: no space, a point, no useless zero; spaces and a comma are read")
	void text() {
		assertEquals("2:10;3:12.5;4:40", PromotionSteps.parse(" 2 : 10.00 ; 3:12,50;4 :40 ", null).text());
		assertEquals("2:100", PromotionSteps.parse("2:100", null).text());
	}

	@Test
	@DisplayName("Refused: nothing, a text that is not piece:percentage, a missing step, a percentage out of 0 to 100 or with 3"
			+ " decimals, no percentage above 0, a piece past the 20th")
	void refused() {
		assertEquals(Refusal.EMPTY, PromotionSteps.refusalOf(null));
		assertEquals(Refusal.EMPTY, PromotionSteps.refusalOf("  "));
		for (String wrong : new String[] { "2", "2:", ":10", "2:10;", ";2:10", "2:10;;3:20", "a:10", "2:b", "2:10:3", "2:-5",
				"2=10", "2.5:10", "2:1000", "2:10 3:20" }) {
			assertEquals(Refusal.FORMAT, PromotionSteps.refusalOf(wrong), wrong);
			assertNull(PromotionSteps.parse(wrong, null), wrong);
		}
		for (String wrong : new String[] { "3:10", "1:10;2:20", "2:10;4:40", "2:10;3:30;3:40", "3:30;2:10", "2:10;2:20" }) {
			assertEquals(Refusal.MISSING_STEP, PromotionSteps.refusalOf(wrong), wrong);
		}
		assertEquals(2, PromotionSteps.missingPieceOf("3:10"));
		assertEquals(2, PromotionSteps.missingPieceOf("1:10;2:20"));
		assertEquals(3, PromotionSteps.missingPieceOf("2:10;4:40"));
		assertEquals(4, PromotionSteps.missingPieceOf("2:10;3:30;3:40"));
		assertEquals(0, PromotionSteps.missingPieceOf(STEPS));
		for (String wrong : new String[] { "2:100.01", "2:101", "2:10.125", "2:999" }) {
			assertEquals(Refusal.PERCENTAGE, PromotionSteps.refusalOf(wrong), wrong);
		}
		assertEquals(Refusal.NO_DISCOUNT, PromotionSteps.refusalOf("2:0"));
		assertEquals(Refusal.NO_DISCOUNT, PromotionSteps.refusalOf("2:0;3:0.00"));
		StringBuilder twenty = new StringBuilder();
		for (int piece = 2; piece <= 20; piece++) {
			twenty.append(piece == 2 ? "" : ";").append(piece).append(":5");
		}
		assertNull(PromotionSteps.refusalOf(twenty.toString()));
		assertEquals(Refusal.TOO_MANY, PromotionSteps.refusalOf(twenty + ";21:5"));
		assertTrue(twenty.length() + 20 <= 255, "the longest text fits the column");
		assertNull(PromotionSteps.refusalOf("2:10.25;3:0;4:100"));
	}

	@Test
	@DisplayName("Past the last step: a new cycle (the next piece is a first piece again), or the last percentage kept")
	void afterTheLast() {
		PromotionSteps cycle = PromotionSteps.parse(STEPS, PromotionAfterLast.NEW_CYCLE);
		assertFalse(cycle.keepsLast());
		double[] expected = { 0, 10, 30, 40, 0, 10, 30, 40, 0 };
		for (int piece = 1; piece <= expected.length; piece++) {
			assertEquals(expected[piece - 1], cycle.percentageOf(piece), "piece " + piece);
		}
		PromotionSteps kept = PromotionSteps.parse(STEPS, PromotionAfterLast.KEEP_LAST);
		assertTrue(kept.keepsLast());
		expected = new double[] { 0, 10, 30, 40, 40, 40, 40 };
		for (int piece = 1; piece <= expected.length; piece++) {
			assertEquals(expected[piece - 1], kept.percentageOf(piece), "piece " + piece);
		}
		assertEquals(0, kept.percentageOf(0));
		assertFalse(PromotionSteps.parse(STEPS, null).keepsLast(), "nothing said: a new cycle");
	}

	@Test
	@DisplayName("The percentages of so many pieces, the highest first: the cheapest piece takes the first one")
	void highestFirst() {
		PromotionSteps cycle = PromotionSteps.parse(STEPS, PromotionAfterLast.NEW_CYCLE);
		assertArrayEquals(new double[] {}, cycle.highestFirst(0));
		assertArrayEquals(new double[] { 0 }, cycle.highestFirst(1));
		assertArrayEquals(new double[] { 40, 30, 10, 0 }, cycle.highestFirst(4));
		assertArrayEquals(new double[] { 40, 30, 10, 0, 0 }, cycle.highestFirst(5));
		assertArrayEquals(new double[] { 40, 30, 10, 10, 0, 0 }, cycle.highestFirst(6));
		assertArrayEquals(new double[] { 40, 40, 30, 10, 0 },
				PromotionSteps.parse(STEPS, PromotionAfterLast.KEEP_LAST).highestFirst(5));
		assertArrayEquals(new double[] { 30, 5, 0 }, PromotionSteps.parse("2:30;3:5", null).highestFirst(3), "not rising: sorted");
	}

	@Test
	@DisplayName("The four amounts of the plan: 244, 320, 293 with a new cycle, 268 with the last percentage kept")
	void amounts() {
		PromotionSteps cycle = PromotionSteps.parse(STEPS, PromotionAfterLast.NEW_CYCLE);
		PromotionSteps kept = PromotionSteps.parse(STEPS, PromotionAfterLast.KEEP_LAST);
		assertEquals(244.0, paid(cycle, 100, 80, 60, 50));
		assertEquals(320.0, paid(cycle, 100, 100, 100, 100));
		assertEquals(293.0, paid(cycle, 100, 80, 60, 50, 40));
		assertEquals(268.0, paid(kept, 100, 80, 60, 50, 40));
		assertEquals(244.0, paid(kept, 100, 80, 60, 50), "the same up to the last step");
	}

	@Test
	@DisplayName("What percentages take off pieces at one price: piece by piece to the millime, so one line of two pieces is two"
			+ " lines of one")
	void takesOff() {
		assertEquals(80.0, PromotionSteps.takesOff(100, new double[] { 0, 10, 30, 40 }));
		assertEquals(0.0, PromotionSteps.takesOff(100, new double[] {}));
		double together = PromotionSteps.takesOff(1.005, new double[] { 10, 30 });
		assertEquals(Quantities.roundAmount(PromotionSteps.takesOff(1.005, new double[] { 10 })
				+ PromotionSteps.takesOff(1.005, new double[] { 30 })), together);
		assertEquals(0.403, together, "0.1005 and 0.3015, each to the millime: 0.101 + 0.302");
	}

	@Test
	@DisplayName("Of a promotion: only a progressive one with readable steps")
	void ofAPromotion() {
		Promotion p = new Promotion();
		p.setProgressiveSteps(STEPS);
		assertNull(PromotionSteps.of(p), "no kind");
		p.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
		assertNull(PromotionSteps.of(p), "another kind");
		p.setBenefitType(PromotionBenefitType.PROGRESSIVE_DISCOUNT);
		assertNotNull(PromotionSteps.of(p));
		p.setProgressiveAfterLast(PromotionAfterLast.KEEP_LAST);
		assertTrue(PromotionSteps.of(p).keepsLast());
		p.setProgressiveSteps("2:10;4:40");
		assertNull(PromotionSteps.of(p), "not readable: it gives nothing");
		assertNull(PromotionSteps.of(null));
	}

	/** The pieces at these prices, the highest percentage on the cheapest. */
	private static double paid(PromotionSteps steps, double... prices) {
		double[] cheapestFirst = prices.clone();
		Arrays.sort(cheapestFirst);
		double[] given = steps.highestFirst(prices.length);
		double paid = 0;
		for (int i = 0; i < cheapestFirst.length; i++) {
			paid += cheapestFirst[i] - PromotionSteps.takesOff(cheapestFirst[i], new double[] { given[i] });
		}
		return Quantities.roundAmount(paid);
	}
}
