package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;

/**
 * 3.11.0 (docs/modules/promotion.md, "A fixed amount against the ERP discount"): the fixed amount is taken once for the
 * line, so it is compared with the ERP discount in money on the line, its extra included. It was a percentage of ONE piece:
 * 30 off on two pieces at 100 counted as 30 % and beat an ERP discount of 20 %, 40 off. Item 1 at 100, item 2 at 40, no VAT.
 */
class FixedAmountAgainstErpTest {

	private static final String ERP = "SALES_DISCOUNT";
	private static final String CROSS_READ = "findActiveCrossProductPromotions";

	private PromotionEngineFixture f;

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
		f.item(1, PromotionEngineFixture.family(1, "F1"), 100.0).setDefaultVAT(0);
		f.item(2, PromotionEngineFixture.family(2, "F2"), 40.0).setDefaultVAT(0);
	}

	@Test
	@DisplayName("ERP 40 %, 30 off with 20 % more: 1 piece, the promotion, 56; 2 pieces, the ERP, 120")
	void withAnExtra() {
		fixed(30, 20.0);
		f.erpDiscount.put(1L, 40.0);
		check("1", "PROMOTION", 56);
		check("2", ERP, 120);
		assertNull(price("2").getPromotionExtraPercentage());
		assertNull(price("2").getDiscountAmount());
		assertNull(price("2").getPromotionId());
	}

	@Test
	@DisplayName("ERP 20 %, 30 off: 1 piece, the promotion, 70; 2 pieces, the ERP, 160; back to 1, the promotion again")
	void alone() {
		fixed(30, null);
		f.erpDiscount.put(1L, 20.0);
		check("1", "PROMOTION", 70);
		check("2", ERP, 160);
		check("1", "PROMOTION", 70);
		check("0.5", "PROMOTION", 20);
		check("1.6", ERP, 128);
	}

	@Test
	@DisplayName("A tie keeps the ERP discount, with an extra and with VAT too: the same money to the millime")
	void tie() {
		Promotion p = fixed(40, null);
		f.erpDiscount.put(1L, 20.0);
		check("2", ERP, 160);
		f.items.get(1L).setUnitPrice(100 / 1.19);
		f.items.get(1L).setDefaultVAT(19);
		check("2", ERP, 160);
		p.setDiscountAmount(40.001);
		check("2", "PROMOTION", 159.999);
		p.setDiscountAmount(25.0); // 25 then 20 % of 175 is 60
		extra(p, 20.0);
		f.erpDiscount.put(1L, 30.0);
		check("2", ERP, 140);
	}

	@Test
	@DisplayName("The price with VAT: 30 off is VAT included; at 100 before VAT, 119, an ERP discount of 28 % is 33.320")
	void vatIncluded() {
		fixed(30, null);
		f.items.get(1L).setDefaultVAT(19);
		f.erpDiscount.put(1L, 28.0);
		check("1", ERP, 85.68);
		f.erpDiscount.put(1L, 25.0); // 29.750
		check("1", "PROMOTION", 89);
	}

	@Test
	@DisplayName("An amount above the line: at most the line, never more than it against the ERP discount")
	void aboveTheLine() {
		fixed(150, null);
		f.erpDiscount.put(1L, 90.0);
		check("1", "PROMOTION", 0);
		check("2", ERP, 20);
		f.erpDiscount.put(1L, 100.0);
		check("1", ERP, 0);
	}

	@Test
	@DisplayName("No ERP discount: the promotion whatever the quantity, as before")
	void withoutErpDiscount() {
		fixed(30, null);
		check("1", "PROMOTION", 70);
		check("50", "PROMOTION", 4970);
	}

	@Test
	@DisplayName("A percentage: the same choice for every quantity, as before")
	void percentage() {
		f.onItem(f.percent("P30", PromotionScope.ITEM, 30), 1);
		for (String quantity : new String[] { "1", "2", "7", "0.250" }) {
			f.erpDiscount.put(1L, 29.0);
			assertEquals("PROMOTION", price(quantity).getSource());
			f.erpDiscount.put(1L, 30.0);
			assertEquals(ERP, price(quantity).getSource());
		}
	}

	@Test
	@DisplayName("In a cart: the pieces of the line only, the same from the price call and the cart pass; a free piece got from"
			+ " another article is not paid, so not compared")
	void inACart() {
		fixed(30, null);
		f.erpDiscount.put(1L, 20.0);
		List<CartItemDTO> cart = Arrays.asList(line(1, 2), line(2, 1));
		assertEquals(ERP, inCart("2", cart).getSource());
		assertEquals(ERP, pass(cart).getSource());

		f.onItem(f.free("BUY2-GET1", PromotionScope.ITEM, 1, 1), 2).setGetItem(f.items.get(1L));
		assertEquals("PROMOTION", inCart("2", cart).getSource(), "one paid piece: 30 against 20");
		assertEquals("PROMOTION", pass(cart).getSource());
		cart = Arrays.asList(line(1, 3), line(2, 1));
		assertEquals(ERP, inCart("3", cart).getSource(), "two paid pieces: 30 against 40");
		assertEquals(ERP, pass(cart).getSource());
	}

	@Test
	@DisplayName("For members: their fixed amount loses to the ERP discount too on two pieces")
	void members() throws Exception {
		com.digithink.zsretail.core.model.LoyaltyMember member = new com.digithink.zsretail.core.model.LoyaltyMember();
		member.setId(1L);
		member.setActive(true);
		f.inject("memberPromotions", new MemberPromotions(id -> member, () -> null, () -> true));
		fixed(30, null).setMemberOnly(true);
		f.erpDiscount.put(1L, 20.0);
		assertEquals("PROMOTION", forMember("1").getSource());
		assertEquals(ERP, forMember("2").getSource());
	}

	@Test
	@DisplayName("Reads: the cross-product pass only for a fixed amount against an ERP discount, in a cart")
	void reads() {
		List<CartItemDTO> cart = Arrays.asList(line(1, 2), line(2, 1));
		f.erpDiscount.put(1L, 20.0);
		inCart("2", cart);
		assertNull(f.calls.get(CROSS_READ), "no promotion");
		Promotion percent = f.onItem(f.percent("P30", PromotionScope.ITEM, 30), 1);
		inCart("2", cart);
		assertNull(f.calls.get(CROSS_READ), "a percentage");
		f.promotions.remove(percent);
		fixed(30, null);
		price("2");
		assertNull(f.calls.get(CROSS_READ), "alone: no other article to buy");
		f.erpDiscount.clear();
		inCart("2", cart);
		assertNull(f.calls.get(CROSS_READ), "no ERP discount");
		f.erpDiscount.put(1L, 20.0);
		inCart("2", cart);
		assertEquals(1, f.calls.get(CROSS_READ));
	}

	@Test
	@DisplayName("The promotions of an item: beaten by the ERP discount on two pieces, applied on one")
	void explained() {
		fixed(30, null);
		f.erpDiscount.put(1L, 20.0);
		assertEquals("ERP_DISCOUNT_BETTER", explained("2").getReason());
		assertEquals("APPLIED", explained("1").getStatus());
	}

	@Test
	@DisplayName("Topic 4c, the amount on each piece: ERP 20 %, 30 off a piece: the promotion whatever the quantity; ERP 40 %: the"
			+ " ERP's whatever the quantity; a tie keeps the ERP's; with 20 % more against ERP 40 %: 44 a piece, the promotion")
	void perPiece() {
		Promotion p = fixed(30, null);
		p.setDiscountPerPiece(true);
		f.erpDiscount.put(1L, 20.0);
		check("1", "PROMOTION", 70);
		check("2", "PROMOTION", 140);
		check("0.5", "PROMOTION", 35);
		check("1.6", "PROMOTION", 112);
		f.erpDiscount.put(1L, 40.0);
		check("1", ERP, 60);
		check("2", ERP, 120);
		f.erpDiscount.put(1L, 30.0);
		check("3", ERP, 210);
		extra(p, 20.0);
		f.erpDiscount.put(1L, 40.0);
		check("1", "PROMOTION", 56);
		check("2", "PROMOTION", 112);
		assertEquals(20.0, price("2").getPromotionExtraPercentage());
		assertEquals(88.0, price("2").getDiscountAmount());
		assertEquals(30.0, price("2").getDiscountAmountPerPiece());
	}

	// ─── Helpers ──────────────────────────────────────────────────

	private Promotion fixed(double amount, Double extra) {
		Promotion p = f.onItem(f.fixed("F", PromotionScope.ITEM, amount), 1);
		return extra == null ? p : extra(p, extra);
	}

	private static Promotion extra(Promotion p, double percentage) {
		p.setExtraDiscountPercentage(percentage);
		p.setExtraStartDate(LocalDate.now());
		return p;
	}

	/** Who prices the line, and what the customer pays for it. */
	private void check(String quantity, String source, double net) {
		PriceCalculateResponseDTO answer = price(quantity);
		BigDecimal qty = new BigDecimal(quantity);
		double gross = Quantities.lineAmount(
				answer.getUnitPrice() * (1 + f.items.get(1L).getDefaultVAT() / 100.0), qty);
		assertEquals(source, answer.getSource(), quantity + " piece(s)");
		assertEquals(net, Quantities.roundAmount(gross
				- PromotionCalculationService.lineDiscount(answer, f.items.get(1L), qty)), 1e-9, quantity + " piece(s)");
	}

	private PriceCalculateResponseDTO price(String quantity) {
		return f.engine.calculateItemPrice(1L, new BigDecimal(quantity), null, new ArrayList<>());
	}

	private PriceCalculateResponseDTO forMember(String quantity) {
		return f.engine.calculateItemPrice(1L, new BigDecimal(quantity), null, new ArrayList<>(), null, null, 1L);
	}

	private PriceCalculateResponseDTO inCart(String quantity, List<CartItemDTO> cart) {
		return f.engine.calculateItemPrice(1L, new BigDecimal(quantity), null, new ArrayList<>(), cart);
	}

	private PriceCalculateResponseDTO pass(List<CartItemDTO> cart) {
		return f.engine.calculateCartPromotion(100.0, cart, new ArrayList<>(), null).getLineResults().get(0);
	}

	private com.digithink.zsretail.core.dto.PromotionOfItemDTO explained(String quantity) {
		return f.engine.explainItemPromotions(1L, new BigDecimal(quantity), null, new ArrayList<>(), null, null, null)
				.getPromotions().get(0);
	}

	private static CartItemDTO line(long itemId, int quantity) {
		return PromotionEngineFixture.line(itemId, quantity, itemId == 1 ? 100.0 : 40.0);
	}
}
