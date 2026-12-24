package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.12.0 (ZEN, topic 2): a line with a discount typed by hand (manualDiscount). It takes no promotion, no free piece, no "buy A, get
 * B", and does not count in a "buy N, get M free"; it counts as A, and for a minimum quantity. A = 50, B = 100, C = 60, without
 * VAT. The totals are of the lines without a typed discount: the till takes that discount off itself.
 */
class PromotionManualLineTest {

	private static final long A = 1, B = 2, C = 3;

	private PromotionEngineFixture f;
	private ItemFamily family;

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
		family = PromotionEngineFixture.family(1, "F1");
		f.item(A, family, 50).setDefaultVAT(0);
		f.item(B, family, 100).setDefaultVAT(0);
		f.item(C, family, 60).setDefaultVAT(0);
	}

	private static CartItemDTO line(long id, int quantity) {
		return new CartItemDTO(id, BigDecimal.valueOf(quantity), null);
	}

	private static CartItemDTO typed(long id, int quantity) {
		return new CartItemDTO(id, BigDecimal.valueOf(quantity), null, true);
	}

	private CartCalculateResponseDTO pass(List<CartItemDTO> lines, Long member) {
		return f.engine.calculateCartPromotion(null, lines, codes(), null, null, member);
	}

	/** The total of the lines not typed, in every order; nothing on a typed one. */
	private void assertOthers(double total, CartItemDTO... lines) {
		List<CartItemDTO> order = new ArrayList<>(Arrays.asList(lines));
		for (int i = 0; i < order.size(); i++) {
			assertEquals(total, others(order, pass(order, null)), "order " + i);
			Collections.rotate(order, 1);
			Collections.reverse(f.promotions);
		}
	}

	private double others(List<CartItemDTO> lines, CartCalculateResponseDTO cart) {
		assertEquals(lines.stream().map(CartItemDTO::getItemId).collect(Collectors.toList()),
				cart.getLineResults().stream().map(PriceCalculateResponseDTO::getItemId).collect(Collectors.toList()), "one answer per line, in order");
		double total = 0;
		for (int i = 0; i < lines.size(); i++) {
			PriceCalculateResponseDTO answer = cart.getLineResults().get(i);
			if (lines.get(i).isManualDiscount()) {
				assertNull(answer.getPromotionId());
				assertNull(answer.getFreePromotionId());
				assertNull(answer.getFreeQuantity());
				assertNull(answer.getDiscountAmount());
				assertNull(answer.getMemberPrice());
				assertFalse(answer.getAcrossLines());
			} else {
				total += PromotionCalculationService.paidTtc(answer, f.items.get(lines.get(i).getItemId()), lines.get(i).getQuantity());
			}
		}
		return Quantities.roundAmount(total);
	}

	private Promotion giving(PromotionBenefitType benefit, String navItemNo) {
		Promotion p = f.onItem(f.free("A->B", PromotionScope.ITEM, 1, 1), A);
		p.setBenefitType(benefit);
		if (benefit != PromotionBenefitType.FREE_QUANTITY) {
			p.setFreeQuantity(null);
			p.setDiscountPercentage(50.0);
		}
		if (navItemNo == null) {
			p.setGetItem(f.items.get(B));
		} else {
			f.items.get(B).setNavItemNo(navItemNo);
			f.items.get(C).setNavItemNo(navItemNo);
			p.setGetNavItemNo(navItemNo);
		}
		return p;
	}

	@Test
	@DisplayName("\"2 + 1\": a typed line is neither paid nor free in it; the free piece goes to a line that can have it")
	void freePieces() {
		f.free("2+1", PromotionScope.ALL_ITEMS, 2, 1);
		assertOthers(160, line(A, 1), line(B, 1), line(C, 1)); // 210, A free
		assertOthers(160, line(B, 1), line(C, 1), typed(A, 1)); // two pieces only: none free
		assertOthers(160, line(B, 1), line(C, 2), typed(A, 1)); // three: a C is free, not A, the cheapest
		assertOthers(0, typed(A, 3));
		assertOthers(0, typed(A, 3), typed(B, 3));
	}

	@Test
	@DisplayName("A percentage from 3 pieces: the typed line counts for the 3 and does not take it")
	void minimumQuantity() {
		Promotion p = f.percent("30", PromotionScope.ALL_ITEMS, 30.0);
		p.setMinimumQuantity(3);
		assertOthers(112, line(B, 1), line(C, 1), typed(A, 1));
		assertOthers(160, line(B, 1), line(C, 1));
	}

	@Test
	@DisplayName("\"Buy A, get B\": a typed A still buys; a typed B gets nothing, its piece goes to another B")
	void buyAGetB() {
		Promotion offer = giving(PromotionBenefitType.PERCENTAGE_DISCOUNT, "NB");
		assertOthers(50, typed(A, 1), line(B, 1));
		assertOthers(50, line(A, 1), typed(B, 1)); // no other B: A alone
		assertOthers(50 + 30, line(A, 1), typed(B, 1), line(C, 1));
		offer.setBenefitType(PromotionBenefitType.FREE_QUANTITY);
		offer.setDiscountPercentage(null);
		offer.setFreeQuantity(1);
		assertOthers(100, typed(A, 1), line(B, 1), line(C, 1)); // C is free, the cheapest
		assertOthers(50, line(A, 1), typed(C, 1), line(B, 1)); // C is typed: B is free
		CartCalculateResponseDTO cart = pass(Arrays.asList(line(A, 1), typed(B, 1)), null);
		assertEquals(1, cart.getCrossProductAdjustments().get(0).getFreeQuantityAvailable(), "the free piece is still to scan");
	}

	@Test
	@DisplayName("Case g of the front: A at its own 30 %, B at its own 25 %, the offer -50 % on B: 35 + 50 = 85")
	void caseG() {
		giving(PromotionBenefitType.PERCENTAGE_DISCOUNT, null);
		f.itemDiscount("I1", 30);
		f.itemDiscount("I2", 25);
		assertOthers(85, line(A, 1), line(B, 1));
		assertOthers(75, line(B, 1));
	}

	@Test
	@DisplayName("Two lines of one B, one typed: the free piece is the other's, in every order")
	void sameItem() {
		giving(PromotionBenefitType.FREE_QUANTITY, null);
		assertOthers(50, line(A, 1), typed(B, 1), line(B, 1));
		assertOthers(150, line(A, 1), typed(B, 1), line(B, 2));
	}

	@Test
	@DisplayName("A member's price is not on a typed line, which still counts for its minimum quantity")
	void member() throws Exception {
		LoyaltyMember m = new LoyaltyMember();
		m.setId(1L);
		m.setActive(true);
		f.inject("memberPromotions", new MemberPromotions(id -> m, LoyaltyProgram::new, () -> true));
		Promotion p = f.percent("MEM", PromotionScope.ALL_ITEMS, 20.0);
		p.setMemberOnly(true);
		p.setMinimumQuantity(2);
		List<CartItemDTO> lines = Arrays.asList(typed(A, 1), line(B, 1));
		assertEquals(80, others(lines, pass(lines, 1L)));
		assertEquals(100, others(Arrays.asList(line(B, 1)), pass(Arrays.asList(line(B, 1)), 1L)));
		assertEquals(0, others(Arrays.asList(typed(B, 2)), pass(Arrays.asList(typed(B, 2)), 1L)), "alone on the ticket too");
	}

	@Test
	@DisplayName("The price call: the line asked is priced, typed or not; the other typed lines do not count in a \"2 + 1\"")
	void priceCall() {
		f.free("2+1", PromotionScope.ALL_ITEMS, 2, 1);
		PriceCalculateResponseDTO asked = f.engine.calculateItemPrice(A, BigDecimal.ONE, null, codes(),
				Arrays.asList(typed(A, 1), line(B, 1), line(C, 1)));
		assertEquals(1, asked.getFreeQuantity());
		asked = f.engine.calculateItemPrice(A, BigDecimal.ONE, null, codes(), Arrays.asList(line(A, 1), typed(B, 1), line(C, 1)));
		assertTrue(asked.getFreeQuantity() == null || asked.getFreeQuantity() == 0);
	}

	@Test
	@DisplayName("A till of before does not say it: the line counts as before")
	void notSaid() throws Exception {
		CartItemDTO before = new ObjectMapper().readValue("{\"itemId\":1,\"quantity\":2,\"unitPrice\":50}", CartItemDTO.class);
		assertFalse(before.isManualDiscount());
		assertTrue(new ObjectMapper().readValue("{\"itemId\":1,\"quantity\":2,\"unitPrice\":50,\"manualDiscount\":true}", CartItemDTO.class)
				.isManualDiscount());
	}
}
