package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionClearance;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.utils.LineDiscounts;
import com.digithink.zsretail.core.utils.PromotionExtra;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;
import com.digithink.zsretail.store.service.ConventionLimitsPriceTest.ScriptedUsage;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.11.0 (ZEN, docs/modules/promotion.md, "Remise supplémentaire"): the extra percentage in the engine: its total, its
 * days, the promotion's own conditions, the comparisons, the pieces paid. No VAT, so that the amounts read as the need
 * says them: item 1 100.000 and item 2 100.000 (family F1), item 3 40.000 (F2).
 */
class PromotionExtraEngineTest {

	private static final LocalDate TODAY = LocalDate.now();
	private static final String CARD = "MS-0001";
	private static final long MEMBER = 1;

	private PromotionEngineFixture f;
	private ItemFamily f1;
	private Convention ms;
	private ScriptedUsage usage;

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
		f1 = PromotionEngineFixture.family(1, "F1");
		f.item(1, f1, 100.0).setDefaultVAT(0);
		f.item(2, f1, 100.0).setDefaultVAT(0);
		f.item(3, PromotionEngineFixture.family(2, "F2"), 40.0).setDefaultVAT(0);

		LoyaltyMember member = new LoyaltyMember();
		member.setId(MEMBER);
		member.setActive(true);
		f.inject("memberPromotions", new MemberPromotions(id -> id == MEMBER ? member : null, () -> null, () -> true));
		ms = new Convention();
		ms.setId(1L);
		ms.setCode("MS");
		ms.setStatus(ConventionStatus.ACTIVE);
		ms.setStartDate(TODAY.minusDays(10));
		ConventionCard card = new ConventionCard();
		card.setId(1L);
		card.setCardNumber(CARD);
		card.setStatus(ConventionCardStatus.ACTIVE);
		card.setConvention(ms);
		f.inject("conventionResolver", new ConventionResolver(
				PromotionEngineFixture.stub(ConventionCardRepository.class,
						(method, a) -> "findWithConventionByCardNumber".equals(method) ? Optional.of(card)
								: PromotionEngineFixture.UNHANDLED),
				PromotionEngineFixture.stub(ConventionRepository.class,
						(method, a) -> "findById".equals(method) ? Optional.of(ms) : PromotionEngineFixture.UNHANDLED),
				() -> true, () -> TODAY));
		usage = new ScriptedUsage();
		f.inject("conventionUsage", usage);
	}

	// ─── The total ────────────────────────────────────────────────

	@Test
	@DisplayName("50 % then 20 %: 60 %, one discount, 100 -> 40; the extra told apart in the answer")
	void percentage() {
		extra(f.onFamily(f.percent("P50", PromotionScope.ITEM_FAMILY, 50), f1), 20);
		PriceCalculateResponseDTO answer = price(1, "1");
		assertEquals(60.0, answer.getDiscountPercentage());
		assertNull(answer.getDiscountAmount());
		assertEquals(20.0, answer.getPromotionExtraPercentage());
		assertEquals("PROMOTION", answer.getSource());
		assertEquals(40.0, net(answer, 1, "1"));
		assertEquals(120.0, net(price(1, "3"), 1, "3"));
	}

	@Test
	@DisplayName("A fixed amount is for the line: 100 -> 70 -> 56; two pieces 200 -> 170 -> 136, one amount")
	void fixedAmount() {
		extra(f.onFamily(f.fixed("F30", PromotionScope.ITEM_FAMILY, 30), f1), 20);
		assertEquals(44.0, price(1, "1").getDiscountAmount());
		PriceCalculateResponseDTO two = price(1, "2");
		assertEquals(64.0, two.getDiscountAmount());
		assertNull(two.getDiscountPercentage());
		assertEquals(20.0, two.getPromotionExtraPercentage());
		assertEquals(136.0, net(two, 1, "2"));
	}

	@Test
	@DisplayName("33 % then 15 % is 43.05 %, on prices with millimes and VAT; nothing rounded between the two")
	void millimes() {
		assertEquals(43.05, PromotionExtra.totalPercentage(33, 15));
		assertEquals(41.66375, PromotionExtra.totalPercentage(33.33, 12.5));
		extra(f.onItem(f.percent("P33", PromotionScope.ITEM, 33), 1), 15);
		for (double ht : new double[] { 19.899, 23.681, 7.777, 0.335, 129.412 }) {
			for (int vat : new int[] { 0, 7, 19 }) {
				f.items.get(1L).setUnitPrice(ht);
				f.items.get(1L).setDefaultVAT(vat);
				PriceCalculateResponseDTO answer = price(1, "3");
				assertEquals(43.05, answer.getDiscountPercentage());
				BigDecimal exact = BigDecimal.valueOf(ht).multiply(BigDecimal.valueOf(100 + vat)).movePointLeft(2)
						.multiply(new BigDecimal("3")).multiply(new BigDecimal("0.67")).multiply(new BigDecimal("0.85"));
				assertEquals(exact.doubleValue(), 3 * ht * (1 + vat / 100.0) - discount(answer, 1, "3"), 1e-9);
			}
		}
		// a fixed amount, the same: 2.500 then 15 % on 3 x 23.681 with 19 % VAT (84.541170): 14.806176 -> 14.806
		f.promotions.clear();
		f.items.get(1L).setUnitPrice(23.681);
		f.items.get(1L).setDefaultVAT(19);
		extra(f.onItem(f.fixed("F2.5", PromotionScope.ITEM, 2.5), 1), 15);
		assertEquals(14.806, price(1, "3").getDiscountAmount());
	}

	@Test
	@DisplayName("A decimal quantity: 0.250 of 23.681: the line 5.920, its amount to the millime")
	void decimalQuantity() {
		f.items.get(1L).setUnitPrice(23.681);
		Promotion p = extra(f.onItem(f.fixed("F1", PromotionScope.ITEM, 1), 1), 20);
		assertEquals(1.984, price(1, "0.250").getDiscountAmount(), "1 + 20 % of 4.920");
		f.promotions.remove(p);
		extra(f.onItem(f.percent("P50", PromotionScope.ITEM, 50), 1), 20);
		PriceCalculateResponseDTO answer = price(1, "0.250");
		assertEquals(60.0, answer.getDiscountPercentage());
		assertEquals(2.368, net(answer, 1, "0.250"));
	}

	@Test
	@DisplayName("The promotion takes the whole line: nothing left for the extra, the answer of before")
	void nothingLeft() {
		Promotion p = extra(f.onItem(f.fixed("F150", PromotionScope.ITEM, 150), 1), 20);
		PriceCalculateResponseDTO answer = price(1, "1");
		assertEquals(150.0, answer.getDiscountAmount());
		assertNull(answer.getPromotionExtraPercentage());
		assertEquals(160.0, price(1, "2").getDiscountAmount(), "two pieces: 200 -> 50 -> 40");
		f.promotions.remove(p);
		extra(f.onItem(f.percent("P100", PromotionScope.ITEM, 100), 1), 20);
		assertEquals(100.0, price(1, "1").getDiscountPercentage());
		assertNull(price(1, "1").getPromotionExtraPercentage());
	}

	// ─── Its days ─────────────────────────────────────────────────

	@Test
	@DisplayName("The day before, the first day, the last day, the day after; no end: with the promotion")
	void days() {
		Promotion p = f.onItem(f.percent("P50", PromotionScope.ITEM, 50), 1);
		p.setStartDate(TODAY.minusDays(20));
		p.setEndDate(TODAY.plusDays(20));
		p.setExtraDiscountPercentage(20.0);
		Object[][] cases = { { 1, 5, 50.0, "the day before" }, { 0, 5, 60.0, "the first day" },
				{ -5, 0, 60.0, "the last day" }, { -5, -1, 50.0, "the day after" }, { 0, 0, 60.0, "one day" },
				{ -5, null, 60.0, "no end" }, { 1, null, 50.0, "no end, not started" } };
		for (Object[] c : cases) {
			p.setExtraStartDate(TODAY.plusDays((Integer) c[0]));
			p.setExtraEndDate(c[1] == null ? null : TODAY.plusDays((Integer) c[1]));
			PriceCalculateResponseDTO answer = price(1, "1");
			assertEquals(c[2], answer.getDiscountPercentage(), (String) c[3]);
			assertEquals((Double) c[2] == 60.0 ? 20.0 : null, answer.getPromotionExtraPercentage(), (String) c[3]);
		}
		p.setExtraStartDate(TODAY.minusDays(5));
		p.setExtraEndDate(null);
		p.setEndDate(TODAY.minusDays(1));
		assertEquals("BASE_PRICE", price(1, "1").getSource(), "the promotion ended: no extra alone");
	}

	@Test
	@DisplayName("Before its first day and after its last one, the answer is the promotion's without an extra, as JSON")
	void outsideItsDays() throws Exception {
		Promotion p = f.onFamily(f.fixed("F30", PromotionScope.ITEM_FAMILY, 30), f1);
		List<CartItemDTO> cart = Arrays.asList(line(1, 2), line(3, 1));
		ObjectMapper json = new ObjectMapper();
		String alone = json.writeValueAsString(price(1, "2"));
		String pass = json.writeValueAsString(cart(cart, null, null));
		assertFalse(alone.contains("promotionExtraPercentage") || pass.contains("promotionExtraPercentage"));
		p.setExtraDiscountPercentage(20.0);
		p.setExtraStartDate(TODAY.plusDays(1));
		assertEquals(alone, json.writeValueAsString(price(1, "2")));
		assertEquals(pass, json.writeValueAsString(cart(cart, null, null)));
		p.setExtraStartDate(TODAY.minusDays(3));
		p.setExtraEndDate(TODAY.minusDays(1));
		assertEquals(alone, json.writeValueAsString(price(1, "2")));
		assertEquals(pass, json.writeValueAsString(cart(cart, null, null)));
	}

	// ─── The promotion's own conditions ───────────────────────────

	@Test
	@DisplayName("Only where the promotion applies: its article, day, hours, code, minimum quantity, soldé condition")
	void conditions() {
		Promotion p = extra(f.onItem(f.percent("P50", PromotionScope.ITEM, 50), 1), 20);
		assertEquals("BASE_PRICE", price(2, "1").getSource(), "another article");
		p.setDayOfWeek(TODAY.getDayOfWeek().plus(1).name());
		assertEquals("BASE_PRICE", price(1, "1").getSource());
		p.setDayOfWeek(null);
		p.setTimeStart(LocalTime.MAX);
		assertEquals("BASE_PRICE", price(1, "1").getSource());
		p.setTimeStart(null);
		p.setClearanceCondition(PromotionClearance.CLEARANCE_ONLY);
		assertEquals("BASE_PRICE", price(1, "1").getSource());
		p.setClearanceCondition(null);
		p.setRequiresCode(true);
		assertEquals("BASE_PRICE", price(1, "1").getSource());
		assertEquals(60.0, f.engine.calculateItemPrice(1L, BigDecimal.ONE, null, PromotionEngineFixture.codes("p50"))
				.getDiscountPercentage());
		p.setRequiresCode(false);
		p.setMinimumQuantity(3);
		assertEquals("BASE_PRICE", price(1, "2").getSource());
		assertEquals(60.0, price(1, "3").getDiscountPercentage());
	}

	@Test
	@DisplayName("From N pieces, counted across the cart's lines: every line the promotion takes has the extra")
	void acrossLines() {
		extra(f.onFamily(f.percent("3PCS", PromotionScope.ITEM_FAMILY, 50), f1), 20).setMinimumQuantity(3);
		List<PriceCalculateResponseDTO> lines = cart(Arrays.asList(line(1, 2), line(2, 1)), null, null).getLineResults();
		assertEquals(60.0, lines.get(0).getDiscountPercentage());
		assertEquals(60.0, lines.get(1).getDiscountPercentage());
		assertTrue(lines.get(1).getAcrossLines());
	}

	// ─── The choice, then the comparisons ─────────────────────────

	@Test
	@DisplayName("The choice: the level, the priority, then the lowest amount to pay, the extra in it (3.12.0)")
	void choice() {
		Promotion small = extra(f.onFamily(f.percent("P40", PromotionScope.ITEM_FAMILY, 40), f1), 50); // 70 % in all
		f.onFamily(f.percent("P50", PromotionScope.ITEM_FAMILY, 50), f1);
		assertEquals("P40", price(1, "1").getPromotionCode(), "the same priority: 30 to pay against 50");
		small.setPriority(-1);
		assertEquals("P50", price(1, "1").getPromotionCode());
		small.setPriority(1);
		assertEquals("P40", price(1, "1").getPromotionCode());
		assertEquals(70.0, price(1, "1").getDiscountPercentage());
		f.onItem(f.percent("P10", PromotionScope.ITEM, 10), 1);
		assertEquals("P10", price(1, "1").getPromotionCode(), "the more precise level");
	}

	@Test
	@DisplayName("Against the ERP discount, the total: 50 + 20 beats 55 %, 50 alone does not; a tie keeps the ERP's")
	void erpDiscount() {
		Promotion p = extra(f.onItem(f.percent("P50", PromotionScope.ITEM, 50), 1), 20);
		f.erpDiscount.put(1L, 55.0);
		assertEquals("PROMOTION", price(1, "1").getSource());
		f.erpDiscount.put(1L, 60.0);
		PriceCalculateResponseDTO tie = price(1, "1");
		assertEquals("SALES_DISCOUNT", tie.getSource());
		assertEquals(60.0, tie.getDiscountPercentage());
		assertNull(tie.getPromotionExtraPercentage(), "not on the ERP's price");
		f.erpDiscount.put(1L, 55.0);
		p.setExtraStartDate(TODAY.plusDays(1));
		assertEquals("SALES_DISCOUNT", price(1, "1").getSource());
		f.promotions.clear();
		extra(f.onItem(f.fixed("F30", PromotionScope.ITEM, 30), 1), 20);
		f.erpDiscount.put(1L, 40.0);
		assertEquals("PROMOTION", price(1, "1").getSource(), "44 % against 40 %");
	}

	@Test
	@DisplayName("3.12.0: a tie inside the members' or the convention's promotions: the lowest amount to pay, then compared")
	void tiesInsideTheRuns() {
		f.onFamily(f.percent("PUB20", PromotionScope.ITEM_FAMILY, 20), f1);
		f.onFamily(f.percent("MEM10", PromotionScope.ITEM_FAMILY, 10), f1).setMemberOnly(true);
		f.onFamily(f.fixed("MEM30", PromotionScope.ITEM_FAMILY, 30), f1).setMemberOnly(true);
		assertEquals("MEM30", price(1, null, MEMBER).getPromotionCode(), "70 against 80");
		assertEquals("PUB20", price(1, "1").getPromotionCode());
		f.onFamily(f.percent("MS15", PromotionScope.ITEM_FAMILY, 15), f1).setConventionId(1L);
		f.onFamily(f.fixed("MS40", PromotionScope.ITEM_FAMILY, 40), f1).setConventionId(1L);
		assertEquals("MS40", price(1, CARD, MEMBER).getPromotionCode(), "60 against 70");
	}

	@Test
	@DisplayName("Public, member and convention prices compared on the total, each with its own extra")
	void runs() {
		Promotion open = extra(f.onFamily(f.percent("PUB50", PromotionScope.ITEM_FAMILY, 50), f1), 20);
		Promotion members = f.onFamily(f.percent("MEM55", PromotionScope.ITEM_FAMILY, 55), f1);
		members.setMemberOnly(true);
		assertEquals("PUB50", price(1, null, MEMBER).getPromotionCode(), "60 against 55");
		extra(members, 20);
		PriceCalculateResponseDTO ofMember = price(1, null, MEMBER);
		assertEquals("MEM55", ofMember.getPromotionCode());
		assertEquals(64.0, ofMember.getDiscountPercentage());
		assertEquals(true, ofMember.getMemberPrice());
		assertEquals("PUB50", price(1, "1").getPromotionCode(), "without a member");

		Promotion reserved = f.onFamily(f.percent("MS60", PromotionScope.ITEM_FAMILY, 60), f1);
		reserved.setConventionId(1L);
		assertEquals("MEM55", price(1, CARD, MEMBER).getPromotionCode(), "64 against 60");
		assertEquals("PUB50", price(1, CARD, null).getPromotionCode(), "60 against 60: a tie keeps the public one");
		extra(reserved, 20);
		PriceCalculateResponseDTO ofConvention = price(1, CARD, MEMBER);
		assertEquals("MS60", ofConvention.getPromotionCode());
		assertEquals(68.0, ofConvention.getDiscountPercentage());
		assertEquals(20.0, ofConvention.getPromotionExtraPercentage());
		assertEquals(20.0, open.getExtraDiscountPercentage());
	}

	@Test
	@DisplayName("A convention's limit: its amount counts what is paid with the extra; capped, the share is of the totals and"
			+ " the extra is no longer told")
	void conventionLimit() {
		Promotion reserved = extra(f.onFamily(f.percent("MS50", PromotionScope.ITEM_FAMILY, 50), f1), 20);
		reserved.setConventionId(1L);
		ms.setMaxAmountPerMonth(100.0);
		PriceCalculateResponseDTO whole = cart(Arrays.asList(line(1, 1)), CARD, null).getLineResults().get(0);
		assertEquals(40.0, whole.getConventionAmount());
		assertEquals(20.0, whole.getPromotionExtraPercentage());
		ms.setMaxAmountPerMonth(20.0); // half of the 40 paid: half of the 60 of discount
		PriceCalculateResponseDTO capped = cart(Arrays.asList(line(1, 1)), CARD, null).getLineResults().get(0);
		assertEquals(30.0, capped.getDiscountAmount());
		assertNull(capped.getDiscountPercentage());
		assertNull(capped.getPromotionExtraPercentage());
	}

	// ─── The pieces paid ──────────────────────────────────────────

	@Test
	@DisplayName("A fixed amount on a line a \"buy A, get B\" gives a free piece to: the extra on the paid pieces only, 44 and"
			+ " not 64, from the price call as from the cart pass")
	void paidPiecesOnly() {
		extra(f.onItem(f.fixed("F30", PromotionScope.ITEM, 30), 1), 20);
		Promotion give = f.onItem(f.free("BUY3-GET1", PromotionScope.ITEM, 1, 1), 3);
		give.setGetItem(f.items.get(1L));
		List<CartItemDTO> cart = Arrays.asList(line(1, 2), line(3, 1));
		CartCalculateResponseDTO pass = cart(cart, null, null);
		assertEquals(0, pass.getCrossProductAdjustments().get(0).getFreeByItemId().get(1L).intValue());
		assertEquals(1, pass.getLineResults().get(0).getFreeQuantity());
		assertEquals(44.0, pass.getLineResults().get(0).getDiscountAmount(), "one paid piece: 100 -> 70 -> 56");
		assertEquals(44.0, inCart(1, "2", cart, null).getDiscountAmount());
		assertEquals(44.0, inCart(1, "2", cart, MEMBER).getDiscountAmount());
		assertTrue(inCart(1, "2", cart, null).getAcrossLines());

		cart = Arrays.asList(line(1, 3), line(3, 1));
		assertEquals(64.0, inCart(1, "3", cart, null).getDiscountAmount(), "two paid pieces");
		cart = Arrays.asList(line(1, 1), line(3, 1));
		PriceCalculateResponseDTO allFree = inCart(1, "1", cart, null);
		assertEquals(30.0, allFree.getDiscountAmount(), "nothing paid: as before, no extra");
		assertNull(allFree.getPromotionExtraPercentage());
		assertEquals(64.0, inCart(1, "2", Arrays.asList(line(1, 2), line(2, 1)), null).getDiscountAmount(), "nothing bought");
	}

	@Test
	@DisplayName("A percentage on such a line: the same percentage, whatever the free pieces")
	void percentageWithFreePiece() {
		extra(f.onItem(f.percent("P50", PromotionScope.ITEM, 50), 1), 20);
		f.onItem(f.free("BUY3-GET1", PromotionScope.ITEM, 1, 1), 3).setGetItem(f.items.get(1L));
		assertEquals(60.0, cart(Arrays.asList(line(1, 2), line(3, 1)), null, null).getLineResults().get(0)
				.getDiscountPercentage());
	}

	@Test
	@DisplayName("Reads: nothing more than before, except the cross-product pass for a fixed amount with an extra in a cart")
	void reads() {
		Promotion p = f.onItem(f.fixed("F30", PromotionScope.ITEM, 30), 1);
		List<CartItemDTO> cart = Arrays.asList(line(1, 2), line(3, 1));
		inCart(1, "2", cart, null);
		assertNull(f.calls.get("findActiveCrossProductPromotions"));
		extra(p, 20);
		price(1, "2");
		assertNull(f.calls.get("findActiveCrossProductPromotions"), "alone: no other article to buy");
		inCart(1, "2", cart, null);
		assertEquals(1, f.calls.get("findActiveCrossProductPromotions"));
	}

	// ─── Helpers ──────────────────────────────────────────────────

	private static Promotion extra(Promotion p, double percentage) {
		p.setExtraDiscountPercentage(percentage);
		p.setExtraStartDate(TODAY);
		return p;
	}

	private static CartItemDTO line(long itemId, int quantity) {
		return PromotionEngineFixture.line(itemId, quantity, itemId == 3 ? 40.0 : 100.0);
	}

	private PriceCalculateResponseDTO price(long itemId, String quantity) {
		return f.engine.calculateItemPrice(itemId, new BigDecimal(quantity), null, new ArrayList<>());
	}

	private PriceCalculateResponseDTO price(long itemId, String card, Long member) {
		return f.engine.calculateItemPrice(itemId, BigDecimal.ONE, null, new ArrayList<>(), null, card, member);
	}

	private PriceCalculateResponseDTO inCart(long itemId, String quantity, List<CartItemDTO> cart, Long member) {
		if (member != null) { // the member run runs only with a promotion for members
			f.percent("MEM-OTHER", PromotionScope.ITEM_FAMILY, 1).setMemberOnly(true);
		}
		return f.engine.calculateItemPrice(itemId, new BigDecimal(quantity), null, new ArrayList<>(), cart, null, member);
	}

	private CartCalculateResponseDTO cart(List<CartItemDTO> lines, String card, Long member) {
		double total = lines.stream().mapToDouble(l -> l.getUnitPrice() * l.getQuantity().doubleValue()).sum();
		return f.engine.calculateCartPromotion(total, lines, new ArrayList<>(), null, card, member);
	}

	private double gross(PriceCalculateResponseDTO answer, long itemId, String quantity) {
		return Quantities.lineAmount(answer.getUnitPrice() * (1 + f.items.get(itemId).getDefaultVAT() / 100.0),
				new BigDecimal(quantity));
	}

	/** The discount as the till and the sale work it out from the answer. */
	private double discount(PriceCalculateResponseDTO answer, long itemId, String quantity) {
		return LineDiscounts.money(gross(answer, itemId, quantity), answer.getDiscountPercentage(), answer.getDiscountAmount());
	}

	private double net(PriceCalculateResponseDTO answer, long itemId, String quantity) {
		return Quantities.roundAmount(gross(answer, itemId, quantity) - discount(answer, itemId, quantity));
	}
}
