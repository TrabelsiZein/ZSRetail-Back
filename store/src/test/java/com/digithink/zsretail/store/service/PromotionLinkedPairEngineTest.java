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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionAfterLast;
import com.digithink.zsretail.core.model.enumeration.PromotionPartLevel;
import com.digithink.zsretail.core.model.enumeration.PromotionPartRole;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.LinkedOfferDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.12.0, the linked offers (docs/modules/promotion.md, "Linked offers"), offer 5: "A + B gives C free", once per ticket.
 * Prices VAT included (19 %). Item 1 is 100 (A), 2 is 80 (B), 3 is 30 (C), 4 is 10 (C); the polo, 5, is 40 (A and C), the
 * trousers, 6, are 80 (B), the belt, 7, is 30 (C); 8 is 50 (A and B); 9 is 20 (nothing).
 */
class PromotionLinkedPairEngineTest {

	private static final double[] PRICES = { 100, 80, 30, 10, 40, 80, 30, 50, 20 };
	private static final ObjectMapper JSON = new ObjectMapper();

	private PromotionEngineFixture f;
	private Promotion offer;

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
		for (int i = 0; i < PRICES.length; i++) {
			f.item(i + 1, null, PRICES[i] / 1.19);
		}
		offer = f.linked("A+B", 1, null);
		for (int a : new int[] { 1, 5, 8 }) {
			f.part(offer, PromotionPartRole.BUY, PromotionPartLevel.ITEM, "I" + a);
		}
		for (int b : new int[] { 2, 6, 8 }) {
			f.part(offer, PromotionPartRole.BUY_2, PromotionPartLevel.ITEM, "I" + b);
		}
		for (int c : new int[] { 3, 4, 5, 7 }) {
			f.part(offer, PromotionPartRole.GIFT, PromotionPartLevel.ITEM, "I" + c);
		}
	}

	@Test
	@DisplayName("100 + 80 + 30 = 180: the piece of C is free; with another C at 10: 210, the cheapest one; without B: 130, nothing said")
	void aAndBGiveC() throws Exception {
		CartItemDTO[] lines = { line(1, 1), line(2, 1), line(3, 1) };
		assertEquals(180.0, paid(lines), 1e-9);
		CartCalculateResponseDTO cart = cart(lines);
		PriceCalculateResponseDTO gift = cart.getLineResults().get(2);
		assertEquals(1, gift.getFreeQuantity());
		assertEquals(offer.getId(), gift.getFreePromotionId());
		assertEquals(1, gift.getGiftQuantity());
		assertNull(gift.getGiftPercentage());
		LinkedOfferDTO said = cart.getLinkedOffers().get(0);
		assertEquals(1, said.getGiven());
		assertEquals(0, said.getAvailable());
		assertEquals("FREE_QUANTITY", said.getBenefitType());
		CartItemDTO[] two = { line(1, 1), line(2, 1), line(3, 1), line(4, 1) };
		assertEquals(210.0, paid(two), 1e-9);
		assertEquals(1, cart(two).getLineResults().get(3).getFreeQuantity());
		assertNull(cart(two).getLineResults().get(2).getFreeQuantity());
		CartItemDTO[] withoutB = { line(1, 1), line(3, 1) };
		assertEquals(130.0, paid(withoutB), 1e-9);
		assertNull(cart(withoutB).getLinkedOffers());
		assertFalse(JSON.writeValueAsString(cart(withoutB)).contains("gift"));
		CartItemDTO[] withoutA = { line(2, 1), line(3, 1) };
		assertEquals(110.0, paid(withoutA), 1e-9);
		assertNull(cart(withoutA).getLinkedOffers());
	}

	@Test
	@DisplayName("The polo at 40 (in A and in C) + the trousers at 80 = 120: the piece that buys is not the gift; with a belt at 30 (C): still 120")
	void aPieceIsNotBothBoughtAndGiven() {
		CartItemDTO[] lines = { line(5, 1), line(6, 1) };
		assertEquals(120.0, paid(lines), 1e-9);
		LinkedOfferDTO said = cart(lines).getLinkedOffers().get(0);
		assertEquals(0, said.getGiven());
		assertEquals(1, said.getAvailable(), "a piece of C to add would be free");
		CartItemDTO[] belt = { line(5, 1), line(6, 1), line(7, 1) };
		assertEquals(120.0, paid(belt), 1e-9);
		assertEquals(1, cart(belt).getLineResults().get(2).getFreeQuantity());
		// two polos: one buys, the other one is the gift (the cheapest piece of C that leaves A and B complete)
		assertEquals(40.0 + 80, paid(line(5, 2), line(6, 1)), 1e-9);
		// two polos and a belt: the belt at 30, cheaper than a polo
		assertEquals(80.0 + 80, paid(line(5, 2), line(6, 1), line(7, 1)), 1e-9);
		// the polo, with another piece of A: the polo is the gift
		assertEquals(100.0 + 80, paid(line(1, 1), line(6, 1), line(5, 1)), 1e-9);
	}

	@Test
	@DisplayName("A and B are two different pieces: one piece of an article in both lists buys nothing, two do; once per ticket")
	void twoPiecesOnce() {
		assertEquals(80.0, paid(line(8, 1), line(3, 1)), 1e-9);
		assertNull(cart(line(8, 1), line(3, 1)).getLinkedOffers());
		assertEquals(100.0, paid(line(8, 2), line(3, 1)), 1e-9);
		assertEquals(50.0 + 100, paid(line(8, 1), line(1, 1), line(3, 1)), 1e-9);
		// twice A and B, three pieces of C: one gift, nothing more to add
		CartItemDTO[] twice = { line(1, 2), line(2, 2), line(3, 3) };
		assertEquals(200.0 + 160 + 60, paid(twice), 1e-9);
		assertEquals(1, cart(twice).getLinkedOffers().get(0).getGiven());
		assertEquals(0, cart(twice).getLinkedOffers().get(0).getAvailable());
		// one line: two pieces of 8 (A and B) buy; nothing of C: one piece to add
		assertEquals(1, cart(line(8, 2)).getLinkedOffers().get(0).getAvailable());
		assertEquals(100.0, paid(line(8, 2)), 1e-9);
		assertNull(cart(line(8, 1)).getLinkedOffers());
		assertNull(cart(line(1, 3)).getLinkedOffers());
	}

	@Test
	@DisplayName("The popup's row of the offer says its second condition, on an article of each list; an offer with one list does not")
	void secondCondition() {
		for (long item : new long[] { 1, 2, 3 }) {
			assertEquals(Boolean.TRUE, row(item).getSecondCondition());
		}
		offer.getParts().removeIf(part -> part.getPart() == PromotionPartRole.BUY_2);
		assertNull(row(1).getSecondCondition());
	}

	private com.digithink.zsretail.core.dto.PromotionOfItemDTO row(long item) {
		return f.engine.explainItemPromotions(item, java.math.BigDecimal.ONE, null, codes(), null, null, null).getPromotions().stream()
				.filter(one -> offer.getId().equals(one.getPromotionId())).findFirst().get();
	}

	@Test
	@DisplayName("The first cart with a ticket promotion of 10 %: 162")
	void ticketPromotion() {
		Promotion ticket = f.percent("TICKET", PromotionScope.CART, 10);
		ticket.setPromotionType(PromotionType.CART_DISCOUNT);
		CartItemDTO[] lines = { line(1, 1), line(2, 1), line(3, 1) };
		double total = f.paid(cart(lines), lines);
		assertEquals(180.0, total, 1e-9);
		CartCalculateResponseDTO cart = f.engine.calculateCartPromotion(total, Arrays.asList(lines), codes(), null, null, null);
		assertEquals(18.0, cart.getCartDiscountAmount(), 1e-9);
		assertEquals(162.0, cart.getFinalTotal(), 1e-9);
		assertEquals(180.0, f.paid(cart, lines), 1e-9);
	}

	@Test
	@DisplayName("As every linked offer: a typed discount on the cheapest piece of C: no gift, said; a line an N+M or a progressive"
			+ " promotion has: the next piece; its own promotion keeps the other pieces of its line")
	void sameRulesForTheGift() {
		CartItemDTO typed = line(4, 1);
		typed.setManualDiscount(true);
		CartItemDTO[] lines = { line(1, 1), line(2, 1), line(3, 1), typed };
		CartCalculateResponseDTO cart = cart(lines);
		assertEquals(220.0, f.paid(cart, lines), 1e-9);
		assertEquals(1, cart.getLinkedOffers().get(0).getTypedDiscount());
		assertEquals(4L, cart.getLinkedOffers().get(0).getTypedDiscountItemId());
		assertEquals(0, cart.getLinkedOffers().get(0).getAvailable());
		Promotion free = f.onItem(f.free("1+1", PromotionScope.ITEM, 1, 1), 4);
		assertEquals(180.0 + 10, paid(line(1, 1), line(2, 1), line(3, 1), line(4, 2)), 1e-9, "item 4: one paid, one free of its own");
		f.promotions.remove(free);
		Promotion steps = f.onItem(f.progressive("STEPS", PromotionScope.ITEM, "2:50", PromotionAfterLast.KEEP_LAST), 4);
		assertEquals(180.0 + 15, paid(line(1, 1), line(2, 1), line(3, 1), line(4, 2)), 1e-9);
		f.promotions.remove(steps);
		f.onItem(f.percent("OWN", PromotionScope.ITEM, 20), 3);
		assertEquals(180.0 + 24 * 2, paid(line(1, 1), line(2, 1), line(3, 3)), 1e-9, "two pieces at -20 %, one free");
	}

	@Test
	@DisplayName("With \"for N of A, one of B\" on the same ticket: each its gift, by priority then the oldest; no query more")
	void withTheOtherKind() {
		Promotion other = f.linked("A-C", 1, 50.0);
		f.part(other, PromotionPartRole.BUY, PromotionPartLevel.ITEM, "I1");
		f.part(other, PromotionPartRole.GIFT, PromotionPartLevel.ITEM, "I3");
		f.part(other, PromotionPartRole.GIFT, PromotionPartLevel.ITEM, "I4");
		CartItemDTO[] lines = { line(1, 1), line(2, 1), line(3, 1), line(4, 1) };
		assertEquals(180.0 + 0 + 15, paid(lines), 1e-9, "the oldest takes the piece at 10, the other one the piece at 30");
		other.setPriority(5);
		assertEquals(180.0 + 5 + 0, paid(lines), 1e-9);
		Map<String, Integer> with = calls(() -> cart(lines));
		other.setActive(false);
		offer.setActive(false);
		assertEquals(calls(() -> cart(lines)), with);
		assertEquals(1, with.get("findActiveCrossProductPromotions"));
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

	private CartCalculateResponseDTO cart(CartItemDTO... lines) {
		double total = 0;
		for (CartItemDTO line : lines) {
			total += f.items.get(line.getItemId()).getUnitPrice() * 1.19 * line.getQuantity().doubleValue();
		}
		CartCalculateResponseDTO cart = f.engine.calculateCartPromotion(total, new ArrayList<>(Arrays.asList(lines)), codes(), null, null,
				null);
		assertEquals(lines.length, cart.getLineResults().size());
		return cart;
	}

	/** What the cart pays, the same with its lines in the other order. */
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
