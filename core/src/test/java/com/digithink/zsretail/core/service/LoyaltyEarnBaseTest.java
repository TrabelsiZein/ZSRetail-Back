package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.LoyaltyEarningTier;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.LoyaltyTransaction;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType;
import com.digithink.zsretail.core.support.InMemoryLoyalty;

/**
 * 3.6.0, loyalty step 3 (docs/modules/loyalty.md, "The amount the points were earned on"): the sale writes on the ticket
 * the goods money its points were earned on (loyalty_earn_base, the total less the stamp), and a return removes points
 * on it. No behaviour change: with every switch at its default, the stored base gives exactly the points of before, at
 * the sale and at every return; a ticket without a base (before 3.6.0) keeps the formula of before.
 */
class LoyaltyEarnBaseTest {

	private static final double[] TOTALS = { 0.5, 9.999, 24.657, 99.999, 150.0, 199.95, 200.05, 350.5, 500.0, 500.6,
			650.0, 1234.567 };
	private static final double[] STAMPS = { 0.0, 0.6, 1.0 };
	private static final double[] RETURNED = { 0.0, 0.1, 0.25, 0.333, 0.5, 0.75, 0.9, 0.999 };

	private InMemoryLoyalty db;
	private LoyaltyService service;
	private LoyaltyProgram program;

	@BeforeEach
	void setUp() {
		db = new InMemoryLoyalty(1);
		service = db.loyaltyService(null);
		program = db.program("FID", 1.0, true, null);
	}

	@Test
	@DisplayName("At the sale: the base is the total less the stamp; the points are those of before (flat: the total with"
			+ " the stamp; tiered: without it)")
	void baseWrittenAtSale() {
		for (LoyaltyProgram shape : programmes()) {
			copyRates(shape);
			for (double total : TOTALS) {
				for (double stamp : STAMPS) {
					LoyaltyMember member = member();
					SalesHeader sale = sale(total);
					int earned = service.earnPoints(member.getId(), sale, null, stamp);
					String what = describe(shape) + ", total " + total + ", stamp " + stamp;
					assertEquals(legacyEarned(shape, total, stamp), earned, what);
					assertEquals(round(Math.max(0.0, total - stamp)), sale.getLoyaltyEarnBase(), 1e-9, what);
				}
			}
		}
	}

	@Test
	@DisplayName("At a return: the points removed on the stored base are exactly those of before, every share returned")
	void returnsOnBaseSameAsBefore() {
		for (LoyaltyProgram shape : programmes()) {
			copyRates(shape);
			for (double total : TOTALS) {
				for (double stamp : STAMPS) {
					LoyaltyMember member = member();
					SalesHeader sale = sale(total);
					int earned = service.earnPoints(member.getId(), sale, null, stamp);
					SalesHeader before = sale(total); // the same ticket without a base, as before 3.6.0
					for (double share : RETURNED) {
						String what = describe(shape) + ", total " + total + ", stamp " + stamp + ", returned " + share;
						assertEquals(LoyaltyService.pointsRemovedAfterReturn(program, before, share, stamp, earned),
								LoyaltyService.pointsRemovedAfterReturn(program, sale, share, stamp, earned), what);
					}
				}
			}
		}
	}

	@Test
	@DisplayName("A ticket of before (no base): the return computes on the total less the stamp, as before")
	void nullBaseKeepsFormula() {
		SalesHeader old = sale(100.0);
		assertNull(old.getLoyaltyEarnBase());
		// flat 1 pt/TND, 1 TND stamp: 99 TND of goods, half returned: 49.5 TND, 49 points
		assertEquals(49, LoyaltyService.pointsRemovedAfterReturn(program, old, 0.5, 1.0, 100));
		assertEquals(100, LoyaltyService.pointsRemovedAfterReturn(program, old, 1.0, 1.0, 100), "a full return: all");
	}

	@Test
	@DisplayName("A sale then two partial returns through applyReturn: the same REVERSED rows with or without the base")
	void applyReturnSameRows() {
		program.setEarningTiers(new ArrayList<>(Arrays.asList(new LoyaltyEarningTier(200.0, 1.5),
				new LoyaltyEarningTier(500.0, 2.0))));
		List<Integer> withBase = twoReturns(true);
		List<Integer> withoutBase = twoReturns(false);
		assertEquals(withoutBase, withBase);
		// 651 TND with a 1 TND stamp: 650 TND above 500, 2 pts/TND: 1300 points. 40% returned: 260 TND x 2 = 520, and
		// the 390 TND kept fall to the 1.5 tier (780 - 585 = 195): 715 removed. Then the rest: 585 more (all of it).
		assertEquals(Arrays.asList(1300, 715, 585, 1000), withBase);
	}

	// ─── Fixtures ────────────────────────────────────────────────

	/** Earned, reversed at the first return, reversed at the second, the member's balance at the end. */
	private List<Integer> twoReturns(boolean keepBase) {
		LoyaltyMember member = member();
		member.setLoyaltyPoints(1000);
		SalesHeader sale = sale(651.0);
		int earned = service.earnPoints(member.getId(), sale, null, 1.0);
		if (!keepBase) {
			sale.setLoyaltyEarnBase(null);
		}
		ReturnHeader first = new ReturnHeader();
		first.setReturnNumber("R1-" + keepBase);
		service.applyReturn(member.getId(), sale, first, 650.0, 260.0, 1.0);
		int reversedFirst = reversed(member, sale);
		ReturnHeader second = new ReturnHeader();
		second.setReturnNumber("R2-" + keepBase);
		service.applyReturn(member.getId(), sale, second, 650.0, 650.0, 1.0);
		int reversedSecond = reversed(member, sale) - reversedFirst;
		return Arrays.asList(earned, reversedFirst, reversedSecond, member.getLoyaltyPoints());
	}

	private int reversed(LoyaltyMember member, SalesHeader sale) {
		int sum = 0;
		for (LoyaltyTransaction tx : db.transactions) {
			if (tx.getLoyaltyMember() == member && tx.getSalesHeader() == sale
					&& tx.getType() == LoyaltyTransactionType.REVERSED) {
				sum += tx.getPoints();
			}
		}
		return sum;
	}

	/** Flat 1 and 1.5 pts/TND, the client's tiered grid (1 / 1.5 above 200 / 2 above 500). */
	private static List<LoyaltyProgram> programmes() {
		LoyaltyProgram flat = new LoyaltyProgram();
		flat.setPointsPerDinar(1.0);
		LoyaltyProgram flatHalf = new LoyaltyProgram();
		flatHalf.setPointsPerDinar(1.5);
		LoyaltyProgram tiered = new LoyaltyProgram();
		tiered.setPointsPerDinar(1.0);
		tiered.setEarningTiers(new ArrayList<>(Arrays.asList(new LoyaltyEarningTier(200.0, 1.5),
				new LoyaltyEarningTier(500.0, 2.0))));
		return Arrays.asList(flat, flatHalf, tiered);
	}

	private void copyRates(LoyaltyProgram shape) {
		program.setPointsPerDinar(shape.getPointsPerDinar());
		program.setEarningTiers(shape.getEarningTiers() == null ? new ArrayList<>() : new ArrayList<>(shape.getEarningTiers()));
	}

	/** The sale's formula of before 3.6.0, written out. */
	private static int legacyEarned(LoyaltyProgram shape, double total, double stamp) {
		if (shape.getEarningTiers() == null || shape.getEarningTiers().isEmpty()) {
			return Math.max(0, (int) Math.floor(total * shape.getPointsPerDinar()));
		}
		double amount = round(Math.max(0.0, total - stamp));
		double rate = shape.getPointsPerDinar();
		for (LoyaltyEarningTier tier : shape.getEarningTiers()) {
			if (amount > tier.getThresholdAmount()) {
				rate = tier.getPointsPerDinar();
			}
		}
		return Math.max(0, (int) Math.floor(amount * rate + 1e-9));
	}

	private static String describe(LoyaltyProgram shape) {
		return (shape.getEarningTiers() == null ? "flat " : "tiered ") + shape.getPointsPerDinar();
	}

	private static double round(double amount) {
		return Math.round(amount * 1000.0) / 1000.0;
	}

	private LoyaltyMember member() {
		LoyaltyMember member = db.member("LYL-" + db.nextId(), "SAMI", "BEN", null, true, null);
		member.setLoyaltyPoints(0);
		member.setTotalPointsEarned(0);
		return member;
	}

	private SalesHeader sale(double total) {
		SalesHeader sale = new SalesHeader();
		sale.setId(db.nextId());
		sale.setSalesNumber("S" + sale.getId());
		sale.setTotalAmount(total);
		return sale;
	}
}
