package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.dto.PromotionOfItemDTO;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.CrossProductAdjustmentDTO;
import com.digithink.zsretail.store.dto.ItemPromotionsExplanationDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;

/**
 * 3.12.0 (ZEN, topic 2, step 5): "buy A, get B" against B's other prices, the lowest amount. The offer is on item A (at 0, so
 * that a cart's total is B's), B at 100 without VAT. Every amount in every order of the lines, the promotions reversed too.
 */
class PromotionCrossBestPriceTest {

	private static final long A = 1, B = 2, C = 3;

	private PromotionEngineFixture f;
	private Long member;

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
		ItemFamily family = PromotionEngineFixture.family(1, "F1");
		f.item(A, family, 0).setDefaultVAT(0);
		f.item(B, family, 100).setDefaultVAT(0);
		f.item(C, family, 100).setDefaultVAT(0);
		member = null;
	}

	private Promotion offer(double percentage) {
		Promotion p = oneFree();
		p.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
		p.setDiscountPercentage(percentage);
		p.setFreeQuantity(null);
		return p;
	}

	private Promotion oneFree() {
		Promotion p = f.onItem(f.free("A->B" + f.promotions.size(), PromotionScope.ITEM, 1, 1), A);
		p.setGetItem(f.items.get(B));
		return p;
	}

	private Promotion onVariants(Promotion offer) {
		f.items.get(B).setNavItemNo("NB");
		f.items.get(C).setNavItemNo("NB");
		offer.setGetItem(null);
		offer.setGetNavItemNo("NB");
		return offer;
	}

	private Promotion onB(Promotion p) {
		return f.onItem(p, B);
	}

	private void member() throws Exception {
		LoyaltyMember m = new LoyaltyMember();
		m.setId(1L);
		m.setActive(true);
		f.inject("memberPromotions", new MemberPromotions(id -> m, LoyaltyProgram::new, () -> true));
		member = 1L;
	}

	private static CartItemDTO line(long id, int quantity) {
		return new CartItemDTO(id, BigDecimal.valueOf(quantity), null);
	}

	private CartCalculateResponseDTO cart(CartItemDTO... lines) {
		return f.engine.calculateCartPromotion(null, Arrays.asList(lines), codes(), null, null, member);
	}

	private CartCalculateResponseDTO assertCart(double total, CartItemDTO... lines) {
		List<CartItemDTO> order = new ArrayList<>(Arrays.asList(lines));
		for (int i = 0; i < 2 * order.size(); i++) {
			CartItemDTO[] now = order.toArray(new CartItemDTO[0]);
			CartCalculateResponseDTO cart = cart(now);
			assertEquals(total, f.paid(cart, now), "order " + i);
			Collections.rotate(order, 1);
			Collections.reverse(f.promotions);
		}
		return cart(lines);
	}

	@Test
	@DisplayName("B with a promotion of its own of 25 %, -50 % for A: 50; at 60 %: 40; equal: B's own promotion")
	void ownPromotion() {
		Promotion offer = offer(50);
		Promotion own = onB(f.percent("P", PromotionScope.ITEM, 25));
		CartCalculateResponseDTO cart = assertCart(50, line(A, 1), line(B, 1));
		PriceCalculateResponseDTO b = cart.getLineResults().get(1);
		assertEquals(offer.getId(), b.getPromotionId());
		assertEquals(50.0, b.getDiscountAmount());
		assertNull(b.getDiscountPercentage());
		own.setDiscountPercentage(60.0);
		assertCart(40, line(A, 1), line(B, 1));
		own.setDiscountPercentage(50.0);
		cart = assertCart(50, line(A, 1), line(B, 1));
		assertEquals(own.getId(), cart.getLineResults().get(1).getPromotionId());
	}

	@Test
	@DisplayName("The member's price 40 against the offer at 50: 40; the member's 60: 50; beside a free piece the other one has it: 60")
	void memberPrice() throws Exception {
		member();
		Promotion offer = offer(50);
		Promotion ofMember = onB(f.percent("M", PromotionScope.ITEM, 60));
		ofMember.setMemberOnly(true);
		CartCalculateResponseDTO cart = assertCart(40, line(A, 1), line(B, 1));
		assertTrue(cart.getLineResults().get(1).getMemberPrice());
		ofMember.setDiscountPercentage(40.0);
		cart = assertCart(50, line(A, 1), line(B, 1));
		assertNull(cart.getLineResults().get(1).getMemberPrice());
		assertEquals(offer.getId(), cart.getLineResults().get(1).getPromotionId());
		offer.setActive(false);
		oneFree();
		cart = assertCart(60, line(A, 1), line(B, 2));
		assertTrue(cart.getLineResults().get(1).getMemberPrice());
		assertEquals(ofMember.getId(), cart.getLineResults().get(1).getPromotionId());
	}

	@Test
	@DisplayName("One discount per piece, the rule of the linked offers: 3 pieces at 100, a member at -20 %, one free: 160 on one line or on three;"
			+ " with one at -50 %: 210, the same for the item's own 20 %, a promotion's, the ERP's; 15 off once for the line: 235")
	void oneDiscountPerPiece() throws Exception {
		member();
		Promotion free = oneFree();
		Promotion twenty = onB(f.percent("P", PromotionScope.ITEM, 20));
		twenty.setMemberOnly(true);
		PriceCalculateResponseDTO b = assertCart(160, line(A, 1), line(B, 3)).getLineResults().get(1);
		assertEquals("1 " + free.getId() + " " + twenty.getId() + " true", b.getFreeQuantity() + " " + b.getFreePromotionId() + " "
				+ b.getPromotionId() + " " + b.getMemberPrice());
		assertCart(160, line(A, 1), line(B, 1), line(B, 1), line(B, 1));
		free.setActive(false);
		Promotion half = offer(50);
		b = assertCart(210, line(A, 1), line(B, 3)).getLineResults().get(1);
		assertEquals(half.getId() + " 90.0 null true", b.getPromotionId() + " " + b.getDiscountAmount() + " " + b.getDiscountPercentage()
				+ " " + b.getMemberPrice());
		assertCart(210, line(A, 1), line(B, 1), line(B, 1), line(B, 1));
		twenty.setMemberOnly(false);
		assertNull(assertCart(210, line(A, 1), line(B, 3)).getLineResults().get(1).getMemberPrice());
		twenty.setActive(false);
		f.itemDiscount("I2", 20);
		assertCart(210, line(A, 1), line(B, 3));
		assertCart(210, line(A, 1), line(B, 1), line(B, 1), line(B, 1));
		f.itemDiscounts.clear();
		f.erpDiscount.put(B, 20.0);
		assertCart(210, line(A, 1), line(B, 3));
		f.erpDiscount.clear();
		onB(f.fixed("F", PromotionScope.ITEM, 15));
		assertCart(235, line(A, 1), line(B, 3));
		assertCart(50, line(A, 1), line(B, 1));
	}

	@Test
	@DisplayName("The promotions of an article: the offer and the price of the other pieces, both applied; beside a free piece the member's price"
			+ " is applied and the offer in the cart; the same amounts")
	void explainedBesideTheOffer() throws Exception {
		member();
		Promotion half = offer(50);
		Promotion twenty = onB(f.percent("P", PromotionScope.ITEM, 20));
		twenty.setMemberOnly(true);
		CartItemDTO[] lines = { line(A, 1), line(B, 3) };
		assertCart(210, lines);
		assertEquals("APPLIED APPLIED", said(half, lines) + " " + said(twenty, lines));
		half.setActive(false);
		Promotion free = oneFree();
		assertCart(160, lines);
		assertEquals("CART APPLIED", said(free, lines) + " " + said(twenty, lines));
		ItemPromotionsExplanationDTO b = f.engine.explainItemPromotions(B, BigDecimal.valueOf(3), null, codes(), Arrays.asList(lines), null,
				member);
		assertEquals(160.0, PromotionCalculationService.paidTtc(b.getPrice(), f.items.get(B), BigDecimal.valueOf(3)), 1e-9);
		assertEquals(Boolean.TRUE, b.getPrice().getMemberPrice());
	}

	@Test
	@DisplayName("A line that takes the offer today still takes its pieces first, the dearer one too: 3 at 100 with 20 % and a variant at 110: 240 + 55;"
			+ " with two pieces: 50 + 50 + 80 and 110")
	void theLinesOfToday() {
		f.itemDiscount("I2", 20);
		f.items.get(C).setUnitPrice(110.0);
		onVariants(offer(50));
		assertCart(295, line(A, 1), line(B, 3), line(C, 1));
		assertCart(290, line(A, 2), line(B, 3), line(C, 1));
	}

	@Test
	@DisplayName("The member's -30 % from 4 pieces: B takes one piece at -50 % beside two at 70 and still counts for the other line: 190 + 70; so"
			+ " does a line with a free piece as before: it counts for itself only: 140 + 100")
	void stillCounted() throws Exception {
		member();
		Promotion from4 = f.percent("M4", PromotionScope.ALL_ITEMS, 30);
		from4.setMinimumQuantity(4);
		from4.setPromotionType(com.digithink.zsretail.core.model.enumeration.PromotionType.QUANTITY_PROMOTION);
		from4.setMemberOnly(true);
		assertCart(280, line(A, 1), line(B, 3), line(C, 1));
		Promotion half = offer(50);
		assertCart(260, line(A, 1), line(B, 3), line(C, 1));
		half.setActive(false);
		oneFree();
		assertCart(240, line(A, 1), line(B, 3), line(C, 1));
	}

	@Test
	@DisplayName("3 B, \"2+1\" on B, -50 % for each A: 200, 200, 200, 150 with 0, 1, 2, 3 A")
	void againstFreePieces() {
		Promotion free = onB(f.free("2+1", PromotionScope.ITEM, 2, 1));
		offer(50);
		assertCart(300, line(C, 1), line(B, 3));
		assertCart(200, line(A, 1), line(B, 3));
		CartCalculateResponseDTO cart = assertCart(200, line(A, 2), line(B, 3));
		assertEquals(free.getId(), cart.getLineResults().get(1).getPromotionId());
		cart = assertCart(150, line(A, 3), line(B, 3));
		assertEquals(0, cart.getLineResults().get(1).getFreeQuantity() == null ? 0 : cart.getLineResults().get(1).getFreeQuantity());
	}

	@Test
	@DisplayName("2 B, one free, B's own 20 %: 80; 3 B at 20 %, one entitled to -50 %: 210")
	void ownDiscount() {
		f.itemDiscount("I2", 20);
		Promotion free = oneFree();
		PriceCalculateResponseDTO b = assertCart(80, line(A, 1), line(B, 2)).getLineResults().get(1);
		assertEquals(1, b.getFreeQuantity());
		assertEquals(free.getId(), b.getFreePromotionId());
		assertEquals(20.0, b.getDiscountPercentage());
		assertEquals("SALES_DISCOUNT", b.getSource());
		assertCart(0, line(A, 2), line(B, 2));
		f.promotions.clear();
		offer(50);
		assertCart(210, line(A, 1), line(B, 3));
		assertCart(180, line(A, 2), line(B, 3)); // two at 50 %, the third at 80
	}

	@Test
	@DisplayName("The paid pieces keep B's own promotion: 3 B, one free, 10 % on B: 180")
	void paidPiecesKeepTheirPromotion() {
		Promotion free = oneFree();
		Promotion ten = onB(f.percent("P", PromotionScope.ITEM, 10));
		PriceCalculateResponseDTO b = assertCart(180, line(A, 1), line(B, 3)).getLineResults().get(1);
		assertEquals(ten.getId(), b.getPromotionId());
		assertEquals(free.getId(), b.getFreePromotionId());
	}

	@Test
	@DisplayName("B on two lines, 1 A: 150 with -50 %, 100 with one free, in both orders")
	void twoLinesOfB() {
		Promotion offer = offer(50);
		assertCart(150, line(A, 1), line(B, 1), line(B, 1));
		assertCart(250, line(A, 1), line(B, 1), line(B, 2));
		assertCart(150, line(A, 3), line(B, 1), line(B, 2));
		offer.setActive(false);
		oneFree();
		assertCart(100, line(A, 1), line(B, 1), line(B, 1));
		assertCart(200, line(A, 1), line(B, 2), line(B, 1));
		assertCart(100, line(A, 2), line(B, 2), line(B, 1));
	}

	@Test
	@DisplayName("One offer per item B: 2 B, one free or one at -50 %: 100, not 50; the priority first; equal amounts, the smallest id")
	void oneOfferPerItem() {
		Promotion half = offer(50);
		Promotion free = oneFree();
		assertCart(100, line(A, 1), line(B, 2));
		half.setPriority(1);
		assertCart(150, line(A, 1), line(B, 2));
		half.setPriority(0);
		half.setDiscountPercentage(100.0);
		PriceCalculateResponseDTO b = assertCart(100, line(A, 1), line(B, 2)).getLineResults().get(1);
		assertEquals(half.getId(), b.getPromotionId());
		onVariants(free); // the offer on the item and the one on its ERP number: still one
		half.setDiscountPercentage(50.0);
		assertCart(100, line(A, 1), line(B, 2));
		assertCart(50, line(A, 1), line(B, 1), line(C, 1)); // B at 50 %, C free
	}

	@Test
	@DisplayName("Two offers of one priority sharing their variants: the choice of each that pays the least")
	void linkedItems() {
		f.items.get(C).setUnitPrice(60.0);
		onVariants(offer(50));
		offer(40); // on B only
		assertCart(90, line(A, 1), line(B, 1), line(C, 1)); // C 30, B 60
		assertCart(80, line(A, 2), line(B, 1), line(C, 1)); // both at 50 %
	}

	@Test
	@DisplayName("The piece a line refuses goes to the next variant: B at 60 % of its own, C at the offer's 50 %: 90")
	void nextLine() {
		f.itemDiscount("I2", 60);
		onVariants(offer(50));
		assertCart(90, line(A, 1), line(B, 1), line(C, 1));
	}

	@Test
	@DisplayName("An ERP discount is compared as the item's own: 15 % against -50 % is 50; a free piece is given, 85; \"1+1\" wins over it, 100")
	void erpLine() {
		Promotion offer = offer(50);
		f.erpDiscount.put(B, 15.0);
		assertCart(50, line(A, 1), line(B, 1));
		assertCart(135, line(A, 1), line(B, 2)); // one discount per piece: 50 off one, 15 % on the other
		offer.setActive(false);
		Promotion free = oneFree();
		assertCart(85, line(A, 1), line(B, 2));
		free.setActive(false);
		onB(f.free("B1+1", PromotionScope.ITEM, 1, 1));
		assertCart(100, line(B, 2)); // 170 with the ERP's: an "N+M" still wins over it
	}

	@Test
	@DisplayName("The messages: the free pieces still to scan; none said when \"2+1\" holds the line")
	void messages() {
		Promotion free = oneFree();
		CartCalculateResponseDTO cart = cart(line(A, 2), line(B, 1));
		CrossProductAdjustmentDTO adj = cart.getCrossProductAdjustments().get(0);
		assertTrue(adj.getInCart());
		assertEquals(1, adj.getFreeQuantityAvailable());
		PriceCalculateResponseDTO b = cart.getLineResults().get(1);
		assertEquals("PROMOTION", b.getSource());
		assertEquals(free.getId(), b.getPromotionId());
		assertEquals(1, b.getFreeQuantity());
		assertEquals(0, b.getFreeQuantityAvailable());
		assertEquals(2, cart(line(A, 2), line(C, 1)).getCrossProductAdjustments().get(0).getFreeQuantityAvailable());
		assertEquals(2, cart(line(A, 2)).getCrossProductAdjustments().get(0).getFreeQuantityAvailable(), "A alone in the cart");
		onB(f.free("1+2", PromotionScope.ITEM, 1, 2));
		cart = cart(line(A, 1), line(B, 3));
		assertEquals(2, cart.getLineResults().get(1).getFreeQuantity());
		assertEquals(0, cart.getCrossProductAdjustments().get(0).getFreeQuantityAvailable());
	}

	private String said(Promotion p, CartItemDTO... lines) {
		f.later.clear();
		f.promotions.stream().filter(x -> x.getGetItem() != null).forEach(f.later::add);
		PromotionOfItemDTO row = f.engine.explainItemPromotions(B, lines[1].getQuantity(), null, codes(), Arrays.asList(lines), null, member)
				.getPromotions().stream().filter(r -> r.getPromotionId().equals(p.getId())).findFirst().get();
		return row.getReason() != null ? row.getReason() : row.getStatus();
	}

	@Test
	@DisplayName("The explanation: applied, beaten by B's promotion or by the other offer, of a lower priority, kept away by \"2+1\"")
	void explained() {
		Promotion half = offer(50);
		assertEquals("APPLIED", said(half, line(A, 1), line(B, 1)));
		assertEquals("CROSS_PRODUCT_BENEFIT", said(half, line(C, 1), line(B, 1)));
		Promotion own = onB(f.percent("P", PromotionScope.ITEM, 60));
		assertEquals("SMALLER_DISCOUNT", said(half, line(A, 1), line(B, 1)));
		own.setDiscountPercentage(25.0);
		assertEquals("SMALLER_DISCOUNT", said(own, line(A, 1), line(B, 1)));
		Promotion free = oneFree();
		assertEquals("SMALLER_DISCOUNT", said(half, line(A, 1), line(B, 1)));
		assertEquals("CART", said(free, line(A, 1), line(B, 1)));
		half.setPriority(1);
		assertEquals("LOWER_PRIORITY", said(free, line(A, 1), line(B, 1)));
		own.setActive(false);
		Promotion offer = onB(f.free("1+1", PromotionScope.ITEM, 1, 1));
		assertEquals("TAKEN_BY_FREE_PROMOTION", said(half, line(A, 1), line(B, 3)));
		assertEquals("SMALLER_DISCOUNT", said(offer, line(A, 3), line(B, 3)));
	}
}
