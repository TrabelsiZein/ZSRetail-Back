package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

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

import com.digithink.zsretail.core.dto.PromotionOfItemDTO;
import com.digithink.zsretail.core.model.Promotion;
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
 * 3.12.0, the linked offers (docs/modules/promotion.md, "Linked offers"), offer 4a: "the ticket reaches 200, one piece of B free (or
 * at a percentage)", once per ticket. Prices VAT included (19 %). The items to pay: 1 is 120, 2 is 90, 3 is 60, 4 is 175, 8 is
 * 199.999, 9 is 200; the items of B: 5 is 30, 6 is 20, 7 is 50; 10 is the fiscal stamp (1).
 */
class PromotionLinkedAmountEngineTest {

	private static final double[] PRICES = { 120, 90, 60, 175, 30, 20, 50, 199.999, 200, 1 };
	private static final ObjectMapper JSON = new ObjectMapper();

	private PromotionEngineFixture f;
	private Promotion offer;

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
		for (int i = 0; i < PRICES.length; i++) {
			f.item(i + 1, null, PRICES[i] / 1.19);
		}
		f.items.get(10L).setItemCode("TAX_STAMP");
		offer = from("DES200", 200, null, 5, 6, 7);
	}

	private Promotion from(String code, double amount, Double percentage, int... gift) {
		Promotion p = f.linked(code, 1, percentage);
		p.setMinimumAmount(amount);
		for (int id : gift) {
			f.part(p, PromotionPartRole.GIFT, PromotionPartLevel.ITEM, "I" + id);
		}
		return p;
	}

	@Test
	@DisplayName("For 200: 120 + 90 + 30 = 210; 120 + 60 + 30 = 210 without gift, 20 missing; 175 + 30 + 20 = 205, the piece at 20")
	void amounts() throws Exception {
		CartItemDTO[] lines = { line(1, 1), line(2, 1), line(5, 1) };
		assertEquals(210.0, paid(lines), 1e-9);
		PriceCalculateResponseDTO gift = cart(lines).getLineResults().get(2);
		assertEquals(1, gift.getFreeQuantity());
		assertEquals(offer.getId(), gift.getFreePromotionId());
		assertEquals(1, gift.getGiftQuantity());
		assertEquals("1 0 0 0 null", said(lines));
		assertFalse(JSON.writeValueAsString(cart(lines)).contains("missingAmount"));

		CartItemDTO[] less = { line(1, 1), line(3, 1), line(5, 1) };
		assertEquals(210.0, paid(less), 1e-9);
		assertNull(cart(less).getLineResults().get(2).getFreeQuantity());
		assertEquals("0 0 0 0 20.0", said(less), "Encore 20,000");

		CartItemDTO[] two = { line(4, 1), line(5, 1), line(6, 1) };
		assertEquals(205.0, paid(two), 1e-9);
		assertEquals(1, cart(two).getLineResults().get(2).getFreeQuantity());
		assertNull(cart(two).getLineResults().get(1).getFreeQuantity());
	}

	@Test
	@DisplayName("The limit: 199.999 no gift, 0.001 missing; 200.000 the gift; the fiscal stamp never counts")
	void limits() {
		assertEquals(229.999, paid(line(8, 1), line(5, 1)), 1e-9);
		assertEquals("0 0 0 0 0.001", said(line(8, 1), line(5, 1)));
		assertEquals(200.0, paid(line(9, 1), line(5, 1)), 1e-9);
		assertEquals("0 0 0 0 0.001", said(line(8, 1), line(5, 1), line(10, 1)), "199.999 and a stamp of 1");
	}

	@Test
	@DisplayName("One piece per ticket, whatever the amount; the pieces of B count for the amount but the one given: 8 at 30 on one line = 210,"
			+ " 7 at 30: 180 without it, 20 missing; on several lines too")
	void onePiece() {
		assertEquals(400.0 + 60, paid(line(9, 2), line(5, 3)), 1e-9);
		assertEquals("1 0 0 0 null", said(line(9, 2), line(5, 3)));
		assertEquals(210.0, paid(line(5, 8)), 1e-9, "a cart of one line");
		assertEquals(210.0, paid(line(5, 3), line(5, 5)), 1e-9);
		assertEquals(210.0, paid(line(5, 7)), 1e-9);
		assertEquals("0 0 0 0 20.0", said(line(5, 7)));
		assertEquals("0 0 0 0 200.0", said(line(5, 1)));
	}

	@Test
	@DisplayName("No piece of B in the cart: once the ticket is at the amount, one piece to add is said (one line too); below, nothing")
	void pieceToAdd() {
		assertEquals("0 1 0 0 null", said(line(1, 1), line(2, 1)));
		assertEquals("0 1 0 0 null", said(line(9, 1)));
		assertNull(cart(line(1, 1), line(3, 1)).getLinkedOffers());
		assertNull(cart(line(1, 1)).getLinkedOffers());
		assertNull(cart(line(8, 1)).getLinkedOffers());
		CartItemDTO bulk = new CartItemDTO(1L, new BigDecimal("1.7"), f.items.get(1L).getUnitPrice()); // 204
		assertEquals("0 1 0 0 null", said(bulk), "a quantity not whole counts");
		CartItemDTO part = new CartItemDTO(5L, new BigDecimal("0.5"), f.items.get(5L).getUnitPrice());
		assertEquals("0 1 0 0 null", said(line(9, 1), part), "and is never the gift");
	}

	@Test
	@DisplayName("At a percentage: 120 + 90 + 30 at -50 % = 225; the reduced piece does not count: 120 + 60 + 30: 20 missing; on a line of three"
			+ " its other pieces at their price")
	void percentage() {
		offer.setActive(false);
		from("HALF", 200, 50.0, 5);
		assertEquals(225.0, paid(line(1, 1), line(2, 1), line(5, 1)), 1e-9);
		PriceCalculateResponseDTO gift = cart(line(1, 1), line(2, 1), line(5, 1)).getLineResults().get(2);
		assertEquals(50.0, gift.getGiftPercentage());
		assertEquals("0 0 0 0 20.0", said(line(1, 1), line(3, 1), line(5, 1)));
		assertEquals("0 0 0 0 20.0", said(line(1, 1), line(5, 3)), "120 + 60 beside the piece");
		assertEquals(120 + 60 + 60 + 15, paid(line(1, 1), line(3, 1), line(5, 3)), 1e-9);
	}

	@Test
	@DisplayName("The amount is what the lines pay after their own promotions, before the ticket's: 120 at -10 % + 90 + 30: 2 missing; 10 % on"
			+ " the ticket takes nothing off the amount")
	void afterTheLinesBeforeTheTicket() {
		Promotion ticket = f.percent("TICKET", PromotionScope.CART, 10);
		ticket.setPromotionType(PromotionType.CART_DISCOUNT);
		assertEquals("1 0 0 0 null", said(line(1, 1), line(2, 1), line(5, 1)), "189 paid in the end");
		f.onItem(f.percent("OWN", PromotionScope.ITEM, 10), 1);
		assertEquals("0 0 0 0 2.0", said(line(1, 1), line(2, 1), line(5, 1)));
	}

	@Test
	@DisplayName("A typed discount: the line counts for what it pays (manualDiscountAmount): 100 + 90: 10 missing, 115 + 90: the gift; not"
			+ " told: the line counts for 0; on the cheapest piece of B: no gift, said")
	void typedDiscount() {
		assertEquals("0 0 0 0 10.0", said(typed(1, 1, 20.0), line(2, 1), line(5, 1)));
		assertEquals("1 0 0 0 null", said(typed(1, 1, 5.0), line(2, 1), line(5, 1)));
		assertEquals("0 0 0 0 110.0", said(typed(1, 1, null), line(2, 1), line(5, 1)));
		assertEquals("0 0 0 0 110.0", said(typed(1, 1, 500.0), line(2, 1), line(5, 1)), "never below 0");
		assertEquals("0 0 1 0 null", said(line(9, 1), line(5, 1), typed(6, 1, 1.0)));
		assertEquals(6L, cart(line(9, 1), line(5, 1), typed(6, 1, 1.0)).getLinkedOffers().get(0).getTypedDiscountItemId());
		assertEquals("0 0 0 0 20.0", said(line(1, 1), line(3, 1), typed(6, 1, 1.0)), "short: what is missing comes first");
	}

	@Test
	@DisplayName("The other rules of the linked offers: never on a line an N+M has, the next piece; its own price better: kept, the offer used;"
			+ " the other pieces of its line keep their own discount")
	void sameRules() {
		Promotion free = f.onItem(f.free("1+1", PromotionScope.ITEM, 1, 1), 6);
		assertEquals(200.0 + 20, paid(line(9, 1), line(6, 2), line(5, 1)), 1e-9, "the piece at 30");
		f.promotions.remove(free);
		offer.setActive(false);
		Promotion half = from("HALF", 200, 50.0, 5);
		Promotion own = f.onItem(f.percent("OWN", PromotionScope.ITEM, 60), 5);
		assertEquals(200.0 + 12, paid(line(9, 1), line(5, 1)), 1e-9);
		assertEquals("0 0 0 1 null", said(line(9, 1), line(5, 1)));
		LinkedOfferDTO kept = cart(line(9, 1), line(5, 1)).getLinkedOffers().get(0);
		assertEquals("5 Item 5", kept.getKeptOwnPriceItemId() + " " + kept.getKeptOwnPriceItemName());
		half.setActive(false);
		offer.setActive(true);
		own.setDiscountPercentage(20.0);
		assertEquals(200.0 + 48, paid(line(9, 1), line(5, 3)), 1e-9, "two pieces at -20 %, one free");
	}

	@Test
	@DisplayName("After the other linked offers: their gift lowers the amount: 120 + 60 + 30 + 20, the piece at 20 given by \"one of A, one of"
			+ " B\": 180 beside the piece at 30: 20 missing")
	void afterTheOtherOffers() {
		CartItemDTO[] lines = { line(1, 1), line(3, 1), line(5, 1), line(6, 1) };
		assertEquals("1 0 0 0 null", said(lines), "alone: 210 beside the piece at 20");
		Promotion other = f.linked("A-B", 1, null);
		f.part(other, PromotionPartRole.BUY, PromotionPartLevel.ITEM, "I1");
		f.part(other, PromotionPartRole.GIFT, PromotionPartLevel.ITEM, "I6");
		offer.setPriority(9);
		assertEquals(210.0, paid(lines), 1e-9);
		List<LinkedOfferDTO> said = cart(lines).getLinkedOffers();
		assertEquals(Arrays.asList("A-B", "DES200"), Arrays.asList(said.get(0).getPromotionCode(), said.get(1).getPromotionCode()));
		assertEquals(20.0, said.get(1).getMissingAmount());
		assertEquals(210.0 + 90, paid(line(1, 1), line(3, 1), line(5, 1), line(6, 1), line(2, 1)) + 30, 1e-9, "both given");
	}

	@Test
	@DisplayName("Two offers by amount: each one given keeps its amount on the final ticket: 200 gives the piece at 20 (210 left), 150 would"
			+ " give the piece at 30 and leave 180: not given, 20 missing; with 30 more: both")
	void twoOffersByAmount() {
		offer.getParts().removeIf(part -> !"I6".equals(part.getCode()));
		Promotion second = from("DES150", 150, null, 5);
		CartItemDTO[] lines = { line(1, 1), line(3, 1), line(5, 1), line(6, 1) };
		assertEquals(210.0, paid(lines), 1e-9);
		LinkedOfferDTO said = cart(lines).getLinkedOffers().get(1);
		assertEquals("DES150 0 20.0", said.getPromotionCode() + " " + said.getGiven() + " " + said.getMissingAmount());
		assertEquals(210.0, paid(line(1, 1), line(2, 1), line(5, 1), line(6, 1)), 1e-9, "both: 120 + 90");
		second.setPriority(5); // the first one now: 150 beside the piece at 30 is reached by 200, then 200 is short of 20
		assertEquals(200.0, paid(lines), 1e-9);
		assertEquals("DES200 20.0", cart(lines).getLinkedOffers().get(1).getPromotionCode() + " "
				+ cart(lines).getLinkedOffers().get(1).getMissingAmount());
	}

	@Test
	@DisplayName("No query more than without the offer; a cart that says nothing has the answer of before; the popup: AMOUNT_NOT_REACHED, then APPLIED")
	void queriesAndPopup() throws Exception {
		CartItemDTO[] lines = { line(1, 1), line(3, 1), line(5, 1) };
		Map<String, Integer> with = calls(() -> cart(lines));
		String quiet = JSON.writeValueAsString(cart(line(1, 1), line(3, 1)));
		assertEquals("NOT_APPLIED AMOUNT_NOT_REACHED 200.0 missing 20.0", popup(5, lines));
		assertEquals(20.0, cart(lines).getLinkedOffers().get(0).getMissingAmount(), "as the cart says it");
		assertEquals("NOT_APPLIED AMOUNT_NOT_REACHED 200.0", popup(5), "no ticket: nothing is missing yet");
		assertEquals("NOT_APPLIED AMOUNT_NOT_REACHED 200.0 missing 200.0", popup(5, line(5, 1)), "one line: the piece itself never counts");
		assertEquals("APPLIED null 200.0", popup(5, 8, line(5, 8)), "one line of 8 pieces at 30: its 7 others pay 210, the cart gives one");
		assertEquals(1, cart(line(5, 8)).getLinkedOffers().get(0).getGiven());
		assertEquals("NOT_APPLIED AMOUNT_NOT_REACHED 200.0 missing 20.0", popup(5, 7, line(5, 7)));
		assertEquals(20.0, cart(line(5, 7)).getLinkedOffers().get(0).getMissingAmount());
		assertEquals("APPLIED null 200.0", popup(5, line(1, 1), line(2, 1), line(5, 1)));
		assertEquals("NOT_APPLIED CROSS_PRODUCT_BENEFIT 200.0", popup(7, line(9, 1), line(5, 1), line(7, 1)), "the gift is the piece at 30");
		offer.setActive(false);
		assertEquals(calls(() -> cart(lines)), with);
		assertEquals(JSON.writeValueAsString(cart(line(1, 1), line(3, 1))), quiet);
	}

	private String popup(long item, CartItemDTO... lines) {
		return popup(item, 1, lines);
	}

	private String popup(long item, int quantity, CartItemDTO... lines) {
		PromotionOfItemDTO row = f.engine.explainItemPromotions(item, BigDecimal.valueOf(quantity), null, codes(), Arrays.asList(lines), null, null)
				.getPromotions().stream().filter(one -> offer.getId().equals(one.getPromotionId())).findFirst().get();
		return row.getStatus() + " " + row.getReason() + " " + row.getMinimumAmount()
				+ (row.getMissingAmount() == null ? "" : " missing " + row.getMissingAmount());
	}

	// ─── Helpers ───────────────────────────────────────────────────

	/** What the one offer that speaks says: given, available, typed discount, kept at its own price, missing. */
	private String said(CartItemDTO... lines) {
		List<LinkedOfferDTO> offers = cart(lines).getLinkedOffers();
		assertEquals(1, offers.size());
		LinkedOfferDTO said = offers.get(0);
		return said.getGiven() + " " + said.getAvailable() + " " + said.getTypedDiscount() + " " + said.getKeptOwnPrice() + " "
				+ said.getMissingAmount();
	}

	private Map<String, Integer> calls(Runnable call) {
		f.calls.clear();
		call.run();
		return new HashMap<>(f.calls);
	}

	private CartItemDTO line(long item, int quantity) {
		return new CartItemDTO(item, BigDecimal.valueOf(quantity), f.items.get(item).getUnitPrice());
	}

	private CartItemDTO typed(long item, int quantity, Double off) {
		CartItemDTO line = line(item, quantity);
		line.setManualDiscount(true);
		line.setManualDiscountAmount(off);
		return line;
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
		return paid;
	}
}
