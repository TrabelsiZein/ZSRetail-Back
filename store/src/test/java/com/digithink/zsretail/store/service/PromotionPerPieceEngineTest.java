package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.12.0, topic 4c (docs/modules/promotion.md, "A fixed amount per piece"): a fixed amount taken on each paid piece of the
 * line, against the same amount taken once for the line (as before). Prices VAT included (19 %): item 1 is 100, 2 is 80, 3 is
 * 60, 4 is 50, 5 is 40, 6 is 20.
 */
class PromotionPerPieceEngineTest {

	private static final double[] PRICES = { 100, 80, 60, 50, 40, 20 };
	private static final long MEMBER = 1L;
	private static final ObjectMapper JSON = new ObjectMapper();

	private PromotionEngineFixture f;

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
		for (int i = 0; i < PRICES.length; i++) {
			f.item(i + 1, null, PRICES[i] / 1.19);
		}
	}

	@Test
	@DisplayName("3 x 20 with 5 off: 45 per piece, 55 once for the line; one piece: 15 both ways; the answer is one amount for the line")
	void amounts() throws Exception {
		Promotion p = f.onItem(f.fixed("FIVE", PromotionScope.ITEM, 5), 6);
		assertEquals(55.0, paid(line(6, 3)), 1e-9);
		assertFalse(JSON.writeValueAsString(cart(line(6, 3)).getLineResults().get(0)).contains("discountAmountPerPiece"),
				"once for the line: the answer of before");
		p.setDiscountPerPiece(true);
		assertEquals(45.0, paid(line(6, 3)), 1e-9);
		assertEquals(15.0, paid(line(6, 1)), 1e-9);
		PriceCalculateResponseDTO answer = cart(line(6, 3)).getLineResults().get(0);
		assertEquals(15.0, answer.getDiscountAmount());
		assertEquals(5.0, answer.getDiscountAmountPerPiece());
		assertNull(answer.getDiscountPercentage());
		assertEquals(p.getId(), answer.getPromotionId());
		assertEquals("PROMOTION", answer.getSource());
		// two lines of the item: each its own pieces
		assertEquals(75.0, paid(line(6, 3), line(6, 2)), 1e-9);
		// with other items, in any order
		assertEquals(45.0 + 100.0, paid(line(6, 3), line(1, 1)), 1e-9);
		assertEquals(45.0 + 100.0, paid(line(1, 1), line(6, 3)), 1e-9);
	}

	@Test
	@DisplayName("The price call says what the cart pass says, alone and with the cart")
	void priceCall() throws Exception {
		f.onItem(f.fixed("FIVE", PromotionScope.ITEM, 5), 6).setDiscountPerPiece(true);
		List<CartItemDTO> lines = Arrays.asList(line(1, 1), line(6, 3));
		PriceCalculateResponseDTO inCart = f.engine.calculateItemPrice(6L, BigDecimal.valueOf(3), null, codes(), lines, null, null);
		PriceCalculateResponseDTO alone = f.engine.calculateItemPrice(6L, BigDecimal.valueOf(3), null, codes(), null, null, null);
		assertEquals(15.0, inCart.getDiscountAmount());
		assertEquals(15.0, alone.getDiscountAmount());
		assertEquals(5.0, alone.getDiscountAmountPerPiece());
		assertEquals(JSON.writeValueAsString(cart(line(1, 1), line(6, 3)).getLineResults().get(1)), JSON.writeValueAsString(inCart));
	}

	@Test
	@DisplayName("A quantity not whole: in proportion, to the millime: 0.5 piece of 20 pays 7.5, 1.5 pieces 22.5")
	void notWhole() {
		f.onItem(f.fixed("FIVE", PromotionScope.ITEM, 5), 6).setDiscountPerPiece(true);
		assertEquals(7.5, paid(line(6, "0.5")), 1e-9);
		assertEquals(22.5, paid(line(6, "1.5")), 1e-9);
		assertEquals(2.5, cart(line(6, "0.5")).getLineResults().get(0).getDiscountAmount());
	}

	@Test
	@DisplayName("Never more than the price: 30 per piece on pieces at 20 pays 0")
	void atMostThePrice() {
		f.onItem(f.fixed("THIRTY", PromotionScope.ITEM, 30), 6).setDiscountPerPiece(true);
		assertEquals(0.0, paid(line(6, 3)), 1e-9);
		assertEquals(0.0, paid(line(6, 1)), 1e-9);
	}

	@Test
	@DisplayName("From 3 pieces of a group, 5 off each: counted over the lines, each line its own pieces: 2 x 40 + 1 x 20 pay 85; 2 pieces: nothing")
	void fromPieces() {
		Promotion p = f.onGroup(f.fixed("FIVE", PromotionScope.ITEM_GROUP, 5), 5, 6);
		p.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		p.setMinimumQuantity(3);
		p.setDiscountPerPiece(true);
		assertEquals(85.0, paid(line(5, 2), line(6, 1)), 1e-9);
		assertEquals(85.0, paid(line(6, 1), line(5, 2)), 1e-9);
		assertEquals(60.0, paid(line(5, 1), line(6, 1)), 1e-9);
		assertEquals(45.0, paid(line(6, 3)), 1e-9);
		assertEquals(40.0, paid(line(6, 2)), 1e-9);
		p.setDiscountPerPiece(null);
		assertEquals(90.0, paid(line(5, 2), line(6, 1)), 1e-9, "once for each line: 5 + 5");
	}

	@Test
	@DisplayName("Against an ERP discount, in money on the line: 3 x 20 at 5 per piece (15) wins over 20 % (12), loses to 30 % (18), a tie keeps the ERP's; once for the line (5) loses to 20 %")
	void againstErpDiscount() {
		Promotion p = f.onItem(f.fixed("FIVE", PromotionScope.ITEM, 5), 6);
		p.setDiscountPerPiece(true);
		f.erpDiscount.put(6L, 20.0);
		assertEquals(45.0, paid(line(6, 3)), 1e-9);
		assertEquals("PROMOTION", cart(line(6, 3)).getLineResults().get(0).getSource());
		f.erpDiscount.put(6L, 30.0);
		assertEquals(42.0, paid(line(6, 3)), 1e-9);
		assertEquals("SALES_DISCOUNT", cart(line(6, 3)).getLineResults().get(0).getSource());
		f.erpDiscount.put(6L, 25.0);
		assertEquals(45.0, paid(line(6, 3)), 1e-9);
		assertEquals("SALES_DISCOUNT", cart(line(6, 3)).getLineResults().get(0).getSource(), "a tie keeps the ERP discount");
		p.setDiscountPerPiece(null);
		f.erpDiscount.put(6L, 20.0);
		assertEquals(48.0, paid(line(6, 3)), 1e-9, "once for the line, 5 against 12: the ERP discount, as before");
	}

	@Test
	@DisplayName("With a remise supplémentaire of 20 %: 3 x 20, 15 then 20 % of 45: 24 off, the line pays 36")
	void withExtra() {
		Promotion p = f.onItem(f.fixed("FIVE", PromotionScope.ITEM, 5), 6);
		p.setDiscountPerPiece(true);
		p.setExtraDiscountPercentage(20.0);
		p.setExtraStartDate(LocalDate.now().minusDays(1));
		PriceCalculateResponseDTO answer = cart(line(6, 3)).getLineResults().get(0);
		assertEquals(24.0, answer.getDiscountAmount());
		assertEquals(20.0, answer.getPromotionExtraPercentage());
		assertEquals(5.0, answer.getDiscountAmountPerPiece());
		assertEquals(36.0, paid(line(6, 3)), 1e-9);
		p.setDiscountPerPiece(null);
		assertEquals(60.0 - 5.0 - 11.0, paid(line(6, 3)), 1e-9, "once for the line: 5 then 20 % of 55");
	}

	@Test
	@DisplayName("Between equal promotions, the one that takes the most off the line: 5 per piece against 20 % on 3 x 20: 15 against 12; against 30 %: 18 wins")
	void tied() {
		Promotion p = f.onItem(f.fixed("FIVE", PromotionScope.ITEM, 5), 6);
		p.setDiscountPerPiece(true);
		Promotion percent = f.onItem(f.percent("PCT", PromotionScope.ITEM, 20), 6);
		assertEquals(45.0, paid(line(6, 3)), 1e-9);
		assertEquals(p.getId(), cart(line(6, 3)).getLineResults().get(0).getPromotionId());
		percent.setDiscountPercentage(30.0);
		assertEquals(42.0, paid(line(6, 3)), 1e-9);
		assertEquals(percent.getId(), cart(line(6, 3)).getLineResults().get(0).getPromotionId());
		p.setDiscountPerPiece(null);
		percent.setDiscountPercentage(20.0);
		assertEquals(48.0, paid(line(6, 3)), 1e-9, "once for the line, 5 against 12: the percentage, as before");
	}

	@Test
	@DisplayName("With a piece given free by a \"buy A, get B\": the amount on the paid pieces only: 3 x 20, one free: 2 x 15 = 30; the price call the same")
	void withAFreePiece() throws Exception {
		f.onItem(f.fixed("FIVE", PromotionScope.ITEM, 5), 6).setDiscountPerPiece(true);
		Promotion gift = f.onItem(f.free("GIFT", PromotionScope.ITEM, 2, 1), 1);
		gift.setGetItem(f.items.get(6L));
		CartItemDTO[] lines = { line(1, 2), line(6, 3) };
		CartCalculateResponseDTO cart = cart(lines);
		assertEquals(1, cart.getLineResults().get(1).getFreeQuantity());
		assertEquals(10.0, cart.getLineResults().get(1).getDiscountAmount());
		assertEquals(200.0 + 30.0, f.paid(cart, lines), 1e-9);
		PriceCalculateResponseDTO call = f.engine.calculateItemPrice(6L, BigDecimal.valueOf(3), null, codes(), Arrays.asList(lines),
				null, null);
		assertEquals(JSON.writeValueAsString(cart.getLineResults().get(1)), JSON.writeValueAsString(call));
	}

	@Test
	@DisplayName("For the loyalty members: 45 with the member, 60 without; the line pays the lower of it and a public 20 %")
	void members() throws Exception {
		LoyaltyMember member = new LoyaltyMember();
		member.setId(MEMBER);
		member.setActive(true);
		f.inject("memberPromotions", new MemberPromotions(id -> id == MEMBER ? member : null, LoyaltyProgram::new, () -> true));
		Promotion p = f.onItem(f.fixed("FIVE", PromotionScope.ITEM, 5), 6);
		p.setDiscountPerPiece(true);
		p.setMemberOnly(true);
		CartItemDTO[] lines = { line(6, 3) };
		assertEquals(60.0, f.paid(cart(null, lines), lines), 1e-9);
		assertEquals(45.0, f.paid(cart(MEMBER, lines), lines), 1e-9);
		f.percent("PCT", PromotionScope.ALL_ITEMS, 20);
		assertEquals(48.0, f.paid(cart(null, lines), lines), 1e-9);
		assertEquals(45.0, f.paid(cart(MEMBER, lines), lines), 1e-9);
		CartItemDTO[] one = { line(6, 1) };
		assertEquals(15.0, f.paid(cart(MEMBER, one), one), 1e-9, "one piece: 5 against 4");
	}

	@Test
	@DisplayName("No query more: a cart with an amount per piece reads what the same cart reads with the amount once for the line; the price call reads the \"buy A, get B\" once")
	void queries() {
		Promotion p = f.onItem(f.fixed("FIVE", PromotionScope.ITEM, 5), 6);
		List<CartItemDTO> lines = Arrays.asList(line(1, 1), line(6, 3));
		Map<String, Integer> once = calls(() -> cart(lines.toArray(new CartItemDTO[0])));
		Map<String, Integer> oncePrice = calls(() -> f.engine.calculateItemPrice(6L, BigDecimal.valueOf(3), null, codes(), lines, null, null));
		p.setDiscountPerPiece(true);
		assertEquals(once, calls(() -> cart(lines.toArray(new CartItemDTO[0]))));
		Map<String, Integer> perPiece = calls(() -> f.engine.calculateItemPrice(6L, BigDecimal.valueOf(3), null, codes(), lines, null, null));
		Map<String, Integer> expected = new HashMap<>(oncePrice);
		expected.merge("findActiveCrossProductPromotions", 1, Integer::sum); // its paid pieces: the pieces a "buy A, get B" gives free
		assertEquals(expected, perPiece);
	}

	// ─── Helpers ───────────────────────────────────────────────────

	private Map<String, Integer> calls(Runnable call) {
		f.calls.clear();
		call.run();
		return new HashMap<>(f.calls);
	}

	private CartItemDTO line(long item, int quantity) {
		return new CartItemDTO(item, BigDecimal.valueOf(quantity), f.items.get(item).getUnitPrice());
	}

	private CartItemDTO line(long item, String quantity) {
		return new CartItemDTO(item, new BigDecimal(quantity), f.items.get(item).getUnitPrice());
	}

	private CartCalculateResponseDTO cart(CartItemDTO... lines) {
		return cart(null, lines);
	}

	private CartCalculateResponseDTO cart(Long member, CartItemDTO... lines) {
		double total = 0;
		for (CartItemDTO line : lines) {
			total += f.items.get(line.getItemId()).getUnitPrice() * 1.19 * line.getQuantity().doubleValue();
		}
		CartCalculateResponseDTO cart = f.engine.calculateCartPromotion(total, new ArrayList<>(Arrays.asList(lines)), codes(), null, null,
				member);
		assertEquals(lines.length, cart.getLineResults().size());
		return cart;
	}

	private double paid(CartItemDTO... lines) {
		double paid = f.paid(cart(lines), lines);
		List<CartItemDTO> turned = new ArrayList<>(Arrays.asList(lines));
		Collections.reverse(turned);
		CartItemDTO[] other = turned.toArray(new CartItemDTO[0]);
		assertEquals(paid, f.paid(cart(other), other), 1e-9, "the same in the other order");
		assertTrue(paid >= 0);
		return paid;
	}
}
