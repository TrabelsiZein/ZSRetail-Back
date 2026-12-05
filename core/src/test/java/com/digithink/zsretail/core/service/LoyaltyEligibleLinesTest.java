package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.link.dto.LoyaltyProgramCopyDTO;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.LoyaltyEarningTier;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.LoyaltyTransaction;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.PaymentRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.support.InMemoryLoyalty;

/**
 * 3.6.0, loyalty rules A and B (docs/modules/loyalty.md, "Lines that earn points"): with rule A off, a promoted or
 * discounted line and a convention line earn nothing and a ticket discount takes the whole ticket; with rule B off, a
 * clearance item sold below its public price earns nothing. The lines are decided on the server from the saved lines and
 * marked (loyalty_eligible false); the base is the goods money times the share of the goods TTC that earns (times rule
 * C's payment share); the tier is chosen on it; returns remove points only for the lines that earned. A real
 * LoyaltyService over in-memory tables.
 */
class LoyaltyEligibleLinesTest {

	private InMemoryLoyalty db;
	private LoyaltyService service;
	private LoyaltyProgram program;
	private final List<SalesLine> lines = new ArrayList<>();
	private final List<Payment> payments = new ArrayList<>();
	private int lineReads;
	private int lineSaves;

	@BeforeEach
	void setUp() {
		db = new InMemoryLoyalty(1);
		service = db.loyaltyService(null);
		InMemoryLoyalty.inject(service, "salesLineRepository", InMemoryLoyalty.proxy(SalesLineRepository.class, (m, a) -> {
			if ("findBySalesHeader".equals(m)) {
				lineReads++;
				return lines.stream().filter(l -> l.getSalesHeader() == a[0]).collect(Collectors.toList());
			}
			if ("save".equals(m)) {
				lineSaves++;
				return a[0];
			}
			return InMemoryLoyalty.UNHANDLED;
		}));
		InMemoryLoyalty.inject(service, "paymentRepository", InMemoryLoyalty.proxy(PaymentRepository.class, (m, a) ->
				"findBySalesHeader".equals(m) ? payments.stream().filter(p -> p.getSalesHeader() == a[0])
						.collect(Collectors.toList()) : InMemoryLoyalty.UNHANDLED));
		program = db.program("FID", 1.0, true, null);
	}

	// ─── Defaults ────────────────────────────────────────────────

	@Test
	@DisplayName("Defaults (null): every line earns, the lines are not even read, nothing is marked: the points of before")
	void defaultsUnchanged() {
		SalesHeader sale = sale(151.0);
		SalesLine promoted = line(sale, 50.0, "PROMOTION");
		SalesLine plain = line(sale, 100.0, null);
		stamp(sale, 1.0);
		assertEquals(151, earn(sale, 1.0), "flat: the total with the stamp, as before");
		assertEquals(150.0, sale.getLoyaltyEarnBase());
		assertEquals(0, lineReads, "no line read");
		assertNull(promoted.getLoyaltyEligible());
		assertNull(plain.getLoyaltyEligible());

		program.setPromotionLinesEarnPoints(true);
		program.setClearanceLinesEarnPoints(true);
		assertEquals(151, earn(sale(151.0), 1.0), "true is the same as null");
		assertEquals(0, lineReads);
	}

	// ─── Rule A ──────────────────────────────────────────────────

	@Test
	@DisplayName("A off, a promoted line: it earns nothing and is marked; the plain line earns, unmarked")
	void promotedLine() {
		program.setPromotionLinesEarnPoints(false);
		SalesHeader sale = sale(150.0);
		SalesLine promoted = line(sale, 50.0, "PROMOTION");
		SalesLine plain = line(sale, 100.0, null);
		assertEquals(100, earn(sale, 0.0));
		assertEquals(100.0, sale.getLoyaltyEarnBase());
		assertEquals(Boolean.FALSE, promoted.getLoyaltyEligible());
		assertNull(plain.getLoyaltyEligible(), "an earning line stays null");
		assertEquals(1, lineSaves, "only the marked line is saved");
		assertTrue(only(LoyaltyTransactionType.EARNED).getDescription().contains("67% of the goods earning points"));
	}

	@Test
	@DisplayName("A off, a manual line discount and a sales discount earn nothing; SALES_PRICE earns; MANUAL without a discount earns")
	void manualAndSalesDiscountLines() {
		program.setPromotionLinesEarnPoints(false);
		SalesHeader sale = sale(400.0);
		SalesLine manual = line(sale, 90.0, "MANUAL");
		manual.setDiscountAmount(10.0);
		SalesLine salesDiscount = line(sale, 110.0, "SALES_DISCOUNT");
		SalesLine salesPrice = line(sale, 120.0, "SALES_PRICE");
		SalesLine manualZero = line(sale, 80.0, "MANUAL"); // a discount set back to 0
		assertEquals(200, earn(sale, 0.0), "120 + 80");
		assertEquals(Boolean.FALSE, manual.getLoyaltyEligible());
		assertEquals(Boolean.FALSE, salesDiscount.getLoyaltyEligible());
		assertNull(salesPrice.getLoyaltyEligible());
		assertNull(manualZero.getLoyaltyEligible());
	}

	@Test
	@DisplayName("A off, a manual ticket discount: the whole ticket earns 0, no EARNED row, every line marked, the stamp not")
	void ticketDiscount() {
		program.setPromotionLinesEarnPoints(false);
		SalesHeader sale = sale(136.0);
		sale.setDiscountSource("MANUAL");
		sale.setDiscountAmount(15.0);
		SalesLine a = line(sale, 100.0, null);
		SalesLine b = line(sale, 50.0, null);
		SalesLine stamp = stamp(sale, 1.0);
		LoyaltyMember member = member(300);
		assertEquals(0, service.earnPoints(member.getId(), sale, null, 1.0));
		assertEquals(300, member.getLoyaltyPoints());
		assertTrue(db.transactions.isEmpty(), "no EARNED row");
		assertEquals(0.0, sale.getLoyaltyEarnBase());
		assertEquals(Boolean.FALSE, a.getLoyaltyEligible());
		assertEquals(Boolean.FALSE, b.getLoyaltyEligible());
		assertNull(stamp.getLoyaltyEligible(), "the stamp is never marked");
	}

	@Test
	@DisplayName("A off, a cart promotion (a cart-level code too) or a convention ticket discount in %: the whole ticket earns 0")
	void cartPromotion() {
		program.setPromotionLinesEarnPoints(false);
		SalesHeader sale = sale(90.0);
		sale.setDiscountSource("PROMOTION");
		sale.setDiscountPercentage(10.0);
		SalesLine a = line(sale, 100.0, null);
		assertEquals(0, earn(sale, 0.0));
		assertEquals(Boolean.FALSE, a.getLoyaltyEligible());

		SalesHeader convention = sale(95.0);
		convention.setConventionId(7L);
		convention.setDiscountSource("MANUAL");
		convention.setDiscountAmount(5.0);
		line(convention, 100.0, null);
		assertEquals(0, earn(convention, 0.0));
	}

	@Test
	@DisplayName("A off, an item-level promo code: only its line earns nothing")
	void itemLevelCode() {
		program.setPromotionLinesEarnPoints(false);
		SalesHeader sale = sale(100.0);
		SalesLine coded = line(sale, 40.0, "PROMOTION");
		Promotion code = new Promotion();
		code.setRequiresCode(true);
		coded.setPromotion(code);
		SalesLine plain = line(sale, 60.0, null);
		assertEquals(60, earn(sale, 0.0));
		assertEquals(Boolean.FALSE, coded.getLoyaltyEligible());
		assertNull(plain.getLoyaltyEligible());
	}

	@Test
	@DisplayName("A off, a convention line (its promotion reserved to a convention): not eligible")
	void conventionLine() {
		program.setPromotionLinesEarnPoints(false);
		SalesHeader sale = sale(100.0);
		SalesLine convention = line(sale, 30.0, null);
		convention.setConventionId(4L);
		line(sale, 70.0, null);
		assertEquals(70, earn(sale, 0.0));
		assertEquals(Boolean.FALSE, convention.getLoyaltyEligible());
	}

	@Test
	@DisplayName("A on, B off: a promoted line earns; a ticket discount takes nothing away from the eligible share")
	void ruleAOn() {
		program.setClearanceLinesEarnPoints(false);
		SalesHeader sale = sale(135.0);
		sale.setDiscountAmount(15.0);
		line(sale, 50.0, "PROMOTION");
		line(sale, 100.0, null);
		assertEquals(135, earn(sale, 0.0));
		assertEquals(1, lineReads);
		assertEquals(0, lineSaves);
	}

	// ─── Rule B ──────────────────────────────────────────────────

	@Test
	@DisplayName("B off: a clearance item sold below its public price earns nothing; at the public price it earns")
	void clearance() {
		program.setClearanceLinesEarnPoints(false);
		SalesHeader sale = sale(200.0);
		SalesLine below = clearanceLine(sale, 60.0, 50.0, 40.0); // public 50, sold at 40 (before VAT)
		SalesLine atPublic = clearanceLine(sale, 60.0, 50.0, 50.0);
		SalesLine notFlagged = line(sale, 80.0, null);
		notFlagged.getItem().setPublicPrice(99.0); // a public price without the flag: not a clearance
		assertEquals(140, earn(sale, 0.0));
		assertEquals(Boolean.FALSE, below.getLoyaltyEligible());
		assertNull(atPublic.getLoyaltyEligible());
		assertNull(notFlagged.getLoyaltyEligible());
	}

	@Test
	@DisplayName("B off, A on: a clearance line with a promotion is still out (rule B); A off, B on: a clearance line earns")
	void rulesIndependent() {
		program.setClearanceLinesEarnPoints(false);
		SalesHeader sale = sale(100.0);
		SalesLine both = clearanceLine(sale, 40.0, 50.0, 40.0);
		both.setDiscountSource("PROMOTION");
		line(sale, 60.0, null);
		assertEquals(60, earn(sale, 0.0));

		program.setClearanceLinesEarnPoints(null);
		program.setPromotionLinesEarnPoints(false);
		SalesHeader second = sale(100.0);
		SalesLine clearance = clearanceLine(second, 40.0, 50.0, 40.0);
		line(second, 60.0, null);
		assertEquals(100, earn(second, 0.0));
		assertNull(clearance.getLoyaltyEligible());
	}

	// ─── Together, tiers, points spent, stamp ────────────────────

	@Test
	@DisplayName("A, B and C together: 200 TND, half the goods earn, 75% paid with methods giving points: base 75")
	void abcTogether() {
		program.setPromotionLinesEarnPoints(false);
		program.setClearanceLinesEarnPoints(false);
		PaymentMethod card = method("CARTE", true);
		PaymentMethod cheque = method("CHEQUE", false);
		SalesHeader sale = sale(200.0);
		line(sale, 100.0, null);
		line(sale, 50.0, "PROMOTION");
		clearanceLine(sale, 50.0, 60.0, 41.0);
		pay(sale, card, 150.0);
		pay(sale, cheque, 50.0);
		assertEquals(75, earn(sale, 0.0));
		assertEquals(75.0, sale.getLoyaltyEarnBase());
		String description = only(LoyaltyTransactionType.EARNED).getDescription();
		assertTrue(description.contains("50% of the goods earning points"), description);
		assertTrue(description.contains("75% paid with methods giving points"), description);
	}

	@Test
	@DisplayName("Tiered programme: the tier chosen on the eligible amount (600 TND, 300 eligible: 1.5, not 2.0)")
	void tiered() {
		program.setEarningTiers(new ArrayList<>(Arrays.asList(new LoyaltyEarningTier(200.0, 1.5),
				new LoyaltyEarningTier(500.0, 2.0))));
		program.setPromotionLinesEarnPoints(false);
		SalesHeader sale = sale(601.0);
		line(sale, 300.0, null);
		line(sale, 300.0, "PROMOTION");
		stamp(sale, 1.0);
		assertEquals(450, earn(sale, 1.0), "300 x 1.5; on the whole ticket it would be 1200");
		assertEquals(300.0, sale.getLoyaltyEarnBase());
		assertTrue(only(LoyaltyTransactionType.EARNED).getDescription().contains("(1.5 pts/TND)"));
	}

	@Test
	@DisplayName("Points spent reduce the eligible lines as the whole ticket; a flat programme counts the stamp in the same share")
	void pointsSpentAndStamp() {
		program.setPromotionLinesEarnPoints(false);
		// goods 200 (100 promoted), 20 TND paid with points: total 180 + 1 stamp = 181
		SalesHeader sale = sale(181.0);
		sale.setLoyaltyDeductionAmount(20.0);
		line(sale, 100.0, null);
		line(sale, 100.0, "PROMOTION");
		stamp(sale, 1.0);
		assertEquals(90, earn(sale, 1.0), "floor(181 x 0.5 = 90.5): the stamp's half counted, as rule C counts it");
		assertEquals(90.0, sale.getLoyaltyEarnBase(), "(181 - 1) x 0.5");
	}

	@Test
	@DisplayName("No eligible line: 0 points, no EARNED row, every line marked")
	void noEligibleLine() {
		program.setPromotionLinesEarnPoints(false);
		SalesHeader sale = sale(100.0);
		SalesLine a = line(sale, 60.0, "PROMOTION");
		SalesLine b = line(sale, 40.0, "SALES_DISCOUNT");
		assertEquals(0, earn(sale, 0.0));
		assertTrue(db.transactions.isEmpty());
		assertEquals(Boolean.FALSE, a.getLoyaltyEligible());
		assertEquals(Boolean.FALSE, b.getLoyaltyEligible());
	}

	// ─── Returns ─────────────────────────────────────────────────

	@Test
	@DisplayName("Return of the eligible line only removes its points; of the non-eligible line only, none; both: all")
	void returnsByLine() {
		program.setPromotionLinesEarnPoints(false);
		LoyaltyMember member = member(0);
		SalesHeader sale = sale(150.0);
		line(sale, 100.0, null);
		line(sale, 50.0, "PROMOTION");
		assertEquals(100, service.earnPoints(member.getId(), sale, null, 0.0));

		// the promoted line back (50 of 150 goods, 0 of the 100 eligible): nothing removed
		service.applyReturn(member.getId(), sale, ret("R1"), 150.0, 50.0, 0.0, 100.0, 0.0);
		assertEquals(0, reversed());
		assertEquals(100, member.getLoyaltyPoints());

		// then the eligible line: everything earned is removed
		service.applyReturn(member.getId(), sale, ret("R2"), 150.0, 150.0, 0.0, 100.0, 100.0);
		assertEquals(100, reversed());
		assertEquals(0, member.getLoyaltyPoints());
	}

	@Test
	@DisplayName("Return of the eligible line first, by partial quantities: cumulative, on the stored base")
	void partialReturnsOfEligibleLine() {
		program.setPromotionLinesEarnPoints(false);
		LoyaltyMember member = member(0);
		SalesHeader sale = sale(150.0);
		line(sale, 100.0, null); // 4 pieces of 25
		line(sale, 50.0, "PROMOTION");
		assertEquals(100, service.earnPoints(member.getId(), sale, null, 0.0));

		service.applyReturn(member.getId(), sale, ret("R1"), 150.0, 25.0, 0.0, 100.0, 25.0); // 1 piece
		assertEquals(25, reversed());
		service.applyReturn(member.getId(), sale, ret("R2"), 150.0, 75.0, 0.0, 100.0, 75.0); // 2 more
		assertEquals(75, reversed(), "cumulative: 50 more");
		service.applyReturn(member.getId(), sale, ret("R3"), 150.0, 125.0, 0.0, 100.0, 75.0); // the promoted line
		assertEquals(75, reversed(), "the non-eligible line removes nothing");
	}

	@Test
	@DisplayName("Converted points given back still follow the share of all the goods")
	void convertedPointsOverAllLines() {
		program.setPromotionLinesEarnPoints(false);
		LoyaltyMember member = member(0);
		SalesHeader sale = sale(150.0);
		line(sale, 100.0, null);
		line(sale, 50.0, "PROMOTION");
		LoyaltyTransaction redeemed = new LoyaltyTransaction();
		redeemed.setLoyaltyMember(member);
		redeemed.setLoyaltyProgram(program);
		redeemed.setSalesHeader(sale);
		redeemed.setType(LoyaltyTransactionType.REDEEMED);
		redeemed.setPoints(300);
		db.transactionRepository().save(redeemed);
		assertEquals(100, service.earnPoints(member.getId(), sale, null, 0.0));

		service.applyReturn(member.getId(), sale, ret("R1"), 150.0, 50.0, 0.0, 100.0, 0.0);
		int givenBack = db.transactions.stream().filter(t -> t.getType() == LoyaltyTransactionType.ADJUSTED)
				.mapToInt(LoyaltyTransaction::getPoints).sum();
		assertEquals(100, givenBack, "300 x 50 / 150: the promoted line's share of the converted points");
		assertEquals(0, reversed());
	}

	@Test
	@DisplayName("An old ticket (no base, no mark): the 6-argument return, the formula of before")
	void oldTicket() {
		LoyaltyMember member = member(0);
		SalesHeader old = sale(101.0);
		LoyaltyTransaction earned = new LoyaltyTransaction();
		earned.setLoyaltyMember(member);
		earned.setLoyaltyProgram(program);
		earned.setSalesHeader(old);
		earned.setType(LoyaltyTransactionType.EARNED);
		earned.setPoints(101);
		db.transactionRepository().save(earned);
		member.setLoyaltyPoints(101);
		program.setPromotionLinesEarnPoints(false); // switched off since: not read for the return
		service.applyReturn(member.getId(), old, ret("R1"), 100.0, 50.0, 1.0);
		assertEquals(50, reversed(), "(101 - 1) x 50%");
	}

	// ─── Programme fields ────────────────────────────────────────

	@Test
	@DisplayName("The switches: not locked by transactions, absent = unchanged, copied to stores, in the event log only when off")
	void programmeFields() {
		LoyaltyTransaction tx = new LoyaltyTransaction();
		tx.setLoyaltyMember(member(0));
		tx.setLoyaltyProgram(program);
		tx.setType(LoyaltyTransactionType.EARNED);
		tx.setPoints(5);
		db.transactionRepository().save(tx);

		LoyaltyProgram patch = new LoyaltyProgram();
		patch.setPromotionLinesEarnPoints(false);
		patch.setClearanceLinesEarnPoints(false);
		assertFalse(service.updateProgram(program.getId(), patch).getPromotionLinesEarnPoints());
		assertEquals(Boolean.FALSE, program.getClearanceLinesEarnPoints());
		assertEquals(Boolean.FALSE, LoyaltyProgramCopyDTO.of(program).getPromotionLinesEarnPoints());
		assertEquals(Boolean.FALSE, LoyaltyProgramCopyDTO.of(program).getClearanceLinesEarnPoints());
		assertEquals("Non", AdminEvents.describe(program).get("Lignes en promotion ou remise donnent des points"));

		LoyaltyProgram empty = new LoyaltyProgram();
		service.updateProgram(program.getId(), empty);
		assertEquals(Boolean.FALSE, program.getPromotionLinesEarnPoints(), "absent: unchanged");

		program.setPromotionLinesEarnPoints(null);
		assertNull(AdminEvents.describe(program).get("Lignes en promotion ou remise donnent des points"));
	}

	// ─── Fixtures ────────────────────────────────────────────────

	private int earn(SalesHeader sale, double stamp) {
		return service.earnPoints(member(0).getId(), sale, null, stamp);
	}

	private int reversed() {
		return db.transactions.stream().filter(t -> t.getType() == LoyaltyTransactionType.REVERSED)
				.mapToInt(LoyaltyTransaction::getPoints).sum();
	}

	private LoyaltyTransaction only(LoyaltyTransactionType type) {
		List<LoyaltyTransaction> rows = db.transactions.stream().filter(t -> t.getType() == type)
				.collect(Collectors.toList());
		assertEquals(1, rows.size(), type.name());
		return rows.get(0);
	}

	private LoyaltyMember member(int points) {
		LoyaltyMember member = db.member("LYL-" + db.nextId(), "SAMI", "BEN", null, true, null);
		member.setLoyaltyPoints(points);
		member.setTotalPointsEarned(points);
		return member;
	}

	private SalesHeader sale(double total) {
		SalesHeader sale = new SalesHeader();
		sale.setId(db.nextId());
		sale.setSalesNumber("S" + sale.getId());
		sale.setTotalAmount(total);
		return sale;
	}

	private SalesLine line(SalesHeader sale, double ttc, String source) {
		Item item = new Item();
		item.setId(db.nextId());
		item.setItemCode("IT" + item.getId());
		SalesLine line = new SalesLine();
		line.setId(db.nextId());
		line.setSalesHeader(sale);
		line.setItem(item);
		line.setUnitPrice(ttc);
		line.setLineTotalIncludingVat(ttc);
		line.setDiscountSource(source);
		lines.add(line);
		return line;
	}

	/** A clearance item: its public price and the unit price sold, both before VAT. */
	private SalesLine clearanceLine(SalesHeader sale, double ttc, double publicPrice, double unitPrice) {
		SalesLine line = line(sale, ttc, null);
		line.getItem().setClearance(true);
		line.getItem().setPublicPrice(publicPrice);
		line.setUnitPrice(unitPrice);
		return line;
	}

	private SalesLine stamp(SalesHeader sale, double amount) {
		SalesLine line = line(sale, amount, null);
		line.getItem().setItemCode("TAX_STAMP");
		return line;
	}

	private Payment pay(SalesHeader sale, PaymentMethod method, double amount) {
		Payment payment = new Payment();
		payment.setId(db.nextId());
		payment.setSalesHeader(sale);
		payment.setPaymentMethod(method);
		payment.setTotalAmount(amount);
		payment.setStatus(TransactionStatus.COMPLETED);
		payments.add(payment);
		return payment;
	}

	private static PaymentMethod method(String code, boolean givesPoints) {
		PaymentMethod method = new PaymentMethod();
		method.setId((long) code.hashCode());
		method.setCode(code);
		method.setName(code);
		method.setType(PaymentMethodType.CLIENT_TPE);
		method.setGivesLoyaltyPoints(givesPoints);
		return method;
	}

	private static ReturnHeader ret(String number) {
		ReturnHeader ret = new ReturnHeader();
		ret.setReturnNumber(number);
		return ret;
	}
}
