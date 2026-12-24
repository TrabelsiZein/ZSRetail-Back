package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.utils.LineDiscounts;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.CrossProductAdjustmentDTO;
import com.digithink.zsretail.store.dto.ItemPromotionsExplanationDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;
import com.digithink.zsretail.core.dto.PromotionOfItemDTO;

/**
 * 3.12.0 (ZEN), "buy A, get B" when B has a discount of its own (docs/modules/promotion.md, "Buy A, get B against a discount per
 * item"). A is item 1, B is item 2 at 100, VAT included. The amounts are what a till pays once it has applied the answer as
 * the 3.11.0 till does (lineResults, then the adjustments): that till must be right too.
 */
class ItemDiscountCrossTest {

	private static final long A = 1, B = 2;

	private PromotionEngineFixture f;
	private ItemFamily family;
	private Long member;

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
		family = PromotionEngineFixture.family(1, "F1");
		item(A, 50);
		item(B, 100);
		member = null;
	}

	// ─── The amounts ───────────────────────────────────────────────

	@Test
	@DisplayName("1 B at 20 %: offer 50 %: 50; 10 %: 80; 20 %: 80, the item's; 30 off: 70")
	void onePiece() {
		f.itemDiscount("I2", 20);
		Promotion offer = offer(50);
		assertB(50, "PROMOTION", line(A, 1), line(B, 1));
		offer.setDiscountPercentage(10.0);
		assertB(80, "SALES_DISCOUNT", line(A, 1), line(B, 1));
		offer.setDiscountPercentage(20.0);
		assertB(80, "SALES_DISCOUNT", line(A, 1), line(B, 1));
		offer.setBenefitType(PromotionBenefitType.FIXED_DISCOUNT);
		offer.setDiscountPercentage(null);
		offer.setDiscountAmount(30.0);
		assertB(70, "PROMOTION", line(A, 1), line(B, 1));
	}

	@Test
	@DisplayName("3 B at 20 %, one piece at 50 %: 240, the item's; the three: 150. B at 5 %, one piece at 50 %: 250, the offer's")
	void threePieces() {
		f.itemDiscount("I2", 20);
		offer(50);
		assertB(240, "SALES_DISCOUNT", line(A, 1), line(B, 3));
		assertB(150, "PROMOTION", line(A, 3), line(B, 3));
		f.itemDiscounts.get(0).setPercentage(new BigDecimal("5"));
		assertB(250, "PROMOTION", line(A, 1), line(B, 3));
	}

	@Test
	@DisplayName("B free: 1 B: 0; 2 B, one free: 80, the paid one keeps its 20 %")
	void freePiece() {
		f.itemDiscount("I2", 20);
		Promotion offer = f.free("X", PromotionScope.ITEM, 1, 1);
		f.onItem(offer, A).setGetItem(f.items.get(B));
		assertB(0, "SALES_DISCOUNT", line(A, 1), line(B, 1));
		assertB(80, "SALES_DISCOUNT", line(A, 1), line(B, 2));
	}

	@Test
	@DisplayName("B without a percentage, or with an ERP discount: as before, the answer included")
	void asBefore() {
		offer(50);
		CartCalculateResponseDTO cart = assertB(50, "BASE_PRICE", line(A, 1), line(B, 1));
		assertEquals(1, cart.getCrossProductAdjustments().get(0).getEntitledByItemId().get(B));
		assertNull(result(cart, 1).getDiscountAmount());
		f.erpDiscount.put(B, 20.0);
		cart = assertB(80, "SALES_DISCOUNT", line(A, 1), line(B, 1));
		assertEquals(1, cart.getCrossProductAdjustments().get(0).getEntitledByItemId().get(B), "the till keeps the ERP's");
		f.itemDiscount("I2", 10); // its own, below the ERP's: still the ERP's rule
		cart = assertB(80, "SALES_DISCOUNT", line(A, 1), line(B, 1));
		assertEquals(1, cart.getCrossProductAdjustments().get(0).getEntitledByItemId().get(B));
	}

	@Test
	@DisplayName("A ticket promotion of 10 % after: 45 for 1 B with the offer at 50 %")
	void ticketPromotion() {
		f.itemDiscount("I2", 20);
		offer(50);
		f.percent("CART", PromotionScope.CART, 10);
		CartItemDTO[] lines = { line(A, 1), line(B, 1) };
		double total = tillPays(cart(lines), 0, lines) + tillPays(cart(lines), 1, lines);
		assertEquals(100.0, total);
		CartCalculateResponseDTO cart = f.engine.calculateCartPromotion(total, Arrays.asList(lines), codes(), null);
		assertEquals(90.0, cart.getFinalTotal(), "A 50 and B 50, less 10 %");
		assertEquals(45.0, tillPays(cart, 1, lines) * cart.getFinalTotal() / total);
	}

	@Test
	@DisplayName("The answer of a line the offer wins: one amount, its promotion, no percentage; the adjustment says 0 piece")
	void answer() {
		f.itemDiscount("I2", 20);
		Promotion offer = offer(50);
		CartCalculateResponseDTO cart = cart(line(A, 1), line(B, 1));
		PriceCalculateResponseDTO b = result(cart, 1);
		assertEquals(50.0, b.getDiscountAmount());
		assertNull(b.getDiscountPercentage());
		assertEquals(offer.getId(), b.getPromotionId());
		assertEquals(offer.getCode(), b.getPromotionCode());
		assertEquals(offer.getName(), b.getPromotionName());
		assertEquals("QUANTITY_PROMOTION", b.getPromotionType());
		assertTrue(b.getAcrossLines());
		assertEquals(Map.of(B, 0), cart.getCrossProductAdjustments().get(0).getEntitledByItemId());
		assertEquals(1, cart.getCrossProductAdjustments().get(0).getEntitledUnits());
	}

	@Test
	@DisplayName("Free pieces of one offer and the 50 % of another: the paid pieces only; a decimal quantity keeps its percentage")
	void paidPiecesOnly() {
		f.itemDiscount("I2", 20);
		item(3, 10);
		offer(50);
		f.onItem(f.free("Y", PromotionScope.ITEM, 1, 1), 3).setGetNavItemNo("NB");
		f.items.get(B).setNavItemNo("NB");
		assertB(50, "PROMOTION", line(A, 2), line(B, 2), line(3, 1));
		assertB(0, "SALES_DISCOUNT", line(A, 1), line(B, 1), line(3, 1));
		CartItemDTO half = new CartItemDTO(B, new BigDecimal("1.5"), f.items.get(B).getUnitPrice());
		assertB(120, "SALES_DISCOUNT", line(A, 2), half);
	}

	// ─── Several benefit lines ─────────────────────────────────────

	@Test
	@DisplayName("On an ERP item number: the piece a variant leaves for its own percentage goes to the next variant")
	void nextVariant() {
		variants();
		f.itemDiscount("I2", 60);
		Promotion offer = offer(50);
		offer.setGetItem(null);
		offer.setGetNavItemNo("NB");
		CartItemDTO[] lines = { line(A, 1), line(B, 1), line(3, 1) };
		CartCalculateResponseDTO cart = checked(lines);
		assertEquals(40, tillPays(cart, 1, lines), "60 % is better");
		assertEquals(60, tillPays(cart, 2, lines), "120 at 50 %, no discount of its own");
		assertEquals(Map.of(3L, 1, B, 0), cart.getCrossProductAdjustments().get(0).getEntitledByItemId());
		f.itemDiscount("I3", 10);
		cart = checked(lines);
		assertEquals(60, tillPays(cart, 2, lines), "50 % beats its 10 %");
		assertEquals("PROMOTION", result(cart, 2).getSource());
	}

	@Test
	@DisplayName("Two offers on B: the one that gives more, never both")
	void twoOffers() {
		variants();
		f.itemDiscount("I2", 20);
		Promotion fifty = offer(50);
		Promotion thirty = offer(30);
		thirty.setGetItem(null);
		thirty.setGetNavItemNo("NB");
		CartItemDTO[] lines = { line(A, 1), line(B, 1), line(3, 1) };
		CartCalculateResponseDTO cart = checked(lines);
		assertEquals(50, tillPays(cart, 1, lines));
		assertEquals(fifty.getId(), result(cart, 1).getPromotionId());
		assertEquals(84, tillPays(cart, 2, lines), "120: the 30 % goes to the other variant");
		assertEquals("SMALLER_DISCOUNT", row(explain(B, lines), thirty).getReason());
	}

	// ─── The member's prices ───────────────────────────────────────

	@Test
	@DisplayName("The item's percentage wins: a member's price may reach B; the offer wins: it does not, as before")
	void members() throws Exception {
		LoyaltyMember m = new LoyaltyMember();
		m.setId(1L);
		m.setActive(true);
		f.inject("memberPromotions", new MemberPromotions(id -> m, LoyaltyProgram::new, () -> true));
		member = 1L;
		f.itemDiscount("I2", 20);
		Promotion offer = offer(10);
		Promotion ofMember = f.onItem(f.percent("M", PromotionScope.ITEM, 60), B);
		ofMember.setMemberOnly(true);
		CartCalculateResponseDTO cart = assertB(40, "PROMOTION", line(A, 1), line(B, 1));
		assertEquals(ofMember.getId(), result(cart, 1).getPromotionId());
		assertEquals("SMALLER_DISCOUNT", row(explain(B, line(A, 1), line(B, 1)), offer).getReason());
		offer.setDiscountPercentage(50.0);
		cart = assertB(50, "PROMOTION", line(A, 1), line(B, 1));
		assertEquals(offer.getId(), result(cart, 1).getPromotionId());
	}

	@Test
	@DisplayName("A promotion of B that beats its percentage keeps the line, as before 3.12.0")
	void publicPromotionOfB() {
		f.itemDiscount("I2", 20);
		offer(50);
		Promotion own = f.onItem(f.percent("P", PromotionScope.ITEM, 25), B);
		assertB(75, "PROMOTION", line(A, 1), line(B, 1));
		own.setDiscountPercentage(15.0);
		assertB(50, "PROMOTION", line(A, 1), line(B, 1));
	}

	// ─── The explanation and the reads ─────────────────────────────

	@Test
	@DisplayName("The explanation of B: the offer applied, or beaten by the item's own discount")
	void explained() {
		f.itemDiscount("I2", 20);
		Promotion offer = offer(50);
		ItemPromotionsExplanationDTO e = explain(B, line(A, 1), line(B, 1));
		assertEquals("APPLIED", row(e, offer).getStatus());
		assertEquals(offer.getId(), e.getAppliedPromotionId());
		assertEquals(50.0, e.getLineNet());
		assertFalse(e.getItemDiscount().isApplied());
		offer.setDiscountPercentage(10.0);
		e = explain(B, line(A, 1), line(B, 1));
		assertEquals("NOT_APPLIED", row(e, offer).getStatus());
		assertEquals("ERP_DISCOUNT_BETTER", row(e, offer).getReason());
		assertTrue(e.getItemDiscount().isApplied());
		assertEquals("CROSS_PRODUCT_BENEFIT", row(explain(B, line(B, 1)), offer).getReason(), "A is not in the cart");
		assertEquals("CROSS_PRODUCT_BUY", row(explain(A, line(A, 1), line(B, 1)), offer).getReason());
	}

	@Test
	@DisplayName("The \"buy A, get B\" promotions are read for the price of an item with a discount of its own only")
	void reads() {
		offer(50);
		f.itemDiscount("I2", 20);
		f.calls.clear();
		price(line(A, 1), line(A, 1), line(B, 1));
		assertNull(f.calls.get("findActiveCrossProductPromotions"));
		price(line(B, 1), line(A, 1), line(B, 1));
		assertEquals(1, f.calls.get("findActiveCrossProductPromotions"));
		f.calls.clear();
		f.itemDiscountQueries = 0;
		cart(line(A, 1), line(B, 1));
		assertEquals(1, f.calls.get("findActiveCrossProductPromotions"));
		assertEquals(1, f.itemDiscountQueries);
		f.itemDiscounts.clear();
		f.calls.clear();
		price(line(B, 1), line(A, 1), line(B, 1));
		assertNull(f.calls.get("findActiveCrossProductPromotions"), "no discount per item: no query more");
	}

	@Test
	@DisplayName("2,000 drawn carts: the line alone is the cart pass's, no benefit line pays more than its own percentage")
	void drawn() throws Exception {
		Random random = new Random(3124);
		int won = 0, lost = 0;
		for (int n = 0; n < 2000; n++) {
			setUp();
			variants();
			for (long id = 1; id <= 3; id++) {
				if (random.nextInt(3) > 0) {
					f.itemDiscount("I" + id, 5 * (1 + random.nextInt(12)));
				}
			}
			for (int i = 0; i <= random.nextInt(3); i++) {
				Promotion offer = offer(5 * (1 + random.nextInt(16)));
				offer.setMinimumQuantity(1 + random.nextInt(2));
				if (random.nextInt(3) == 0) {
					offer.setBenefitType(PromotionBenefitType.FIXED_DISCOUNT);
					offer.setDiscountAmount(offer.getDiscountPercentage());
					offer.setDiscountPercentage(null);
				} else if (random.nextInt(4) == 0) {
					offer.setBenefitType(PromotionBenefitType.FREE_QUANTITY);
					offer.setFreeQuantity(1);
					offer.setDiscountPercentage(null);
				}
				if (random.nextBoolean()) {
					offer.setGetItem(null);
					offer.setGetNavItemNo("NB");
				}
			}
			if (random.nextInt(4) == 0) {
				f.onItem(f.percent("P", PromotionScope.ITEM, 5 * (1 + random.nextInt(12))), B);
			}
			if (random.nextInt(6) == 0) {
				f.onItem(f.free("2+1", PromotionScope.ITEM, 2, 1), B);
			}
			CartItemDTO[] lines = { line(A, 1 + random.nextInt(4)), line(B, 1 + random.nextInt(4)), line(3, 1 + random.nextInt(4)) };
			CartCalculateResponseDTO cart = checked(lines);
			for (int i = 1; i < 3; i++) {
				PriceCalculateResponseDTO answer = result(cart, i);
				final int at = i;
				double own = f.itemDiscounts.stream().filter(d -> d.getCode().equals("I" + lines[at].getItemId()))
						.mapToDouble(d -> d.getPercentage().doubleValue()).findFirst().orElse(0);
				double without = f.items.get(lines[i].getItemId()).getUnitPrice() * 1.19 * lines[i].getQuantity().intValue()
						* (100 - own) / 100;
				if (own > 0) {
					assertTrue(tillPays(cart, i, lines) <= without + 0.001, "cart " + n + " line " + i);
				}
				won += answer.getDiscountAmount() != null ? 1 : 0;
				lost += "SALES_DISCOUNT".equals(answer.getSource()) ? 1 : 0;
				PriceCalculateResponseDTO said = explain(lines[i].getItemId(), lines).getPrice();
				assertEquals(answer.getPromotionId(), said.getPromotionId());
				for (PromotionOfItemDTO row : explain(lines[i].getItemId(), lines).getPromotions()) {
					assertFalse("UNEXPLAINED".equals(row.getReason()), "cart " + n + " " + row.getCode());
				}
			}
		}
		assertTrue(won > 300 && lost > 300, won + " offers won, " + lost + " lines at their percentage");
	}

	// ─── With a "buy N, get M free" in the same cart ───────────────

	@Test
	@DisplayName("\"2+1\" on A at 50 with 40 % x 3, \"buy 1 A, get B at 50 %\", B at 100 with 30 %: 90 and 50, 140 in both orders")
	void freeOfferAndCrossByHand() {
		f.itemDiscount("I1", 40);
		f.itemDiscount("I2", 30);
		f.onItem(f.free("2+1", PromotionScope.ITEM, 2, 1), A);
		offer(50);
		assertEquals(140.0, total(line(A, 3), line(B, 1)));
		assertEquals(140.0, total(line(B, 1), line(A, 3)));
		f.itemDiscounts.get(0).setPercentage(new BigDecimal("30")); // the free piece (100) is now better than 30 % (105)
		assertEquals(150.0, total(line(A, 3), line(B, 1)));
		assertEquals(150.0, total(line(B, 1), line(A, 3)));
	}

	@Test
	@DisplayName("Two variants at 100, one with 50 %, one piece of them free or at 80 %: always the one without a percentage, 100 or 120")
	void samePriceNotTheSameWorth() {
		item(3, 100);
		f.items.get(B).setNavItemNo("NB");
		f.items.get(3L).setNavItemNo("NB");
		f.itemDiscount("I2", 50);
		Promotion offer = offer(80);
		offer.setGetItem(null);
		offer.setGetNavItemNo("NB");
		assertEquals(120.0, total(line(A, 1), line(B, 1), line(3, 1)), "A 50, B 50, the other 20");
		assertEquals(120.0, total(line(3, 1), line(B, 1), line(A, 1)));
		offer.setBenefitType(PromotionBenefitType.FREE_QUANTITY);
		offer.setDiscountPercentage(null);
		offer.setFreeQuantity(1);
		assertEquals(100.0, total(line(A, 1), line(B, 1), line(3, 1)), "A 50, B 50, the other free");
		assertEquals(100.0, total(line(3, 1), line(B, 1), line(A, 1)));
	}

	@Test
	@DisplayName("A \"buy N, get M free\" and a \"buy A, get B\" in one cart, items with their own %: 1,000 drawn carts, the order of the"
			+ " lines never changes the total, the line alone is the cart pass's")
	void freeOfferAndCross() throws Exception {
		Random random = new Random(Long.getLong("zz.seed", 3125));
		int both = 0;
		for (int n = 0; n < Integer.getInteger("zz.n", 1000); n++) {
			setUp();
			int[] prices = { 40, 100, 100, 150 };
			for (long id = 1; id <= 5; id++) {
				item(id, prices[random.nextInt(4)]).setNavItemNo(id == 1 || id == 5 ? null : "NB");
				if (random.nextInt(3) > 0) {
					f.itemDiscount("I" + id, 10 * (1 + random.nextInt(6)));
				}
			}
			int kind = random.nextInt(3); // a percentage, an amount, a free piece
			Promotion cross = offer(10 * (2 + random.nextInt(6)));
			if (kind == 1) {
				cross.setBenefitType(PromotionBenefitType.FIXED_DISCOUNT);
				cross.setDiscountAmount(10.0 * (1 + random.nextInt(6)));
				cross.setDiscountPercentage(null);
			} else if (kind == 2) {
				cross.setBenefitType(PromotionBenefitType.FREE_QUANTITY);
				cross.setFreeQuantity(1);
				cross.setDiscountPercentage(null);
			}
			if (random.nextInt(3) > 0) {
				cross.setGetItem(null);
				cross.setGetNavItemNo("NB");
			}
			if (random.nextInt(3) == 0) {
				offer(10 * (2 + random.nextInt(6)));
			}
			f.onGroup(f.free("N+M", PromotionScope.ITEM_GROUP, 1 + random.nextInt(3), 1), random.nextBoolean() ? new long[] { 1, 2, 3 }
					: new long[] { 2, 3, 5 });
			if (random.nextInt(3) == 0) {
				f.onFamily(f.free("F", PromotionScope.ITEM_FAMILY, 2, 1), family);
			}
			List<CartItemDTO> drawn = new ArrayList<>();
			for (long id = 1; id <= 5; id++) {
				if (id == 1 || random.nextInt(4) > 0) {
					drawn.add(line(id, 1 + random.nextInt(4)));
				}
			}
			if (drawn.size() < 2 || drawn.stream().noneMatch(l -> f.itemDiscounts.stream().anyMatch(d -> d.getCode().equals("I" + l.getItemId())))) {
				continue; // no discount per item in the cart: two lines at one price keep the order of the cart, as before 3.12.0
			}
			double total = -1;
			for (int order = 0; order < 4; order++) {
				CartItemDTO[] lines = drawn.toArray(new CartItemDTO[0]);
				CartCalculateResponseDTO cart = checked(lines);
				double paid = 0;
				for (int i = 0; i < lines.length; i++) {
					paid += tillPays(cart, i, lines);
				}
				total = order == 0 ? paid : total;
				assertEquals(total, paid, 0.001, "cart " + n + " " + drawn + " " + f.itemDiscounts);
				both += order == 0 && !cart.getCrossProductAdjustments().isEmpty()
						&& cart.getLineResults().stream().anyMatch(r -> r.getFreeQuantity() != null && r.getFreeQuantity() > 0) ? 1 : 0;
				java.util.Collections.shuffle(drawn, random);
			}
		}
		assertTrue(both > 500, both + " carts with both");
	}

	// ─── Helpers ───────────────────────────────────────────────────

	/** B and item 3 (120): two variants of the ERP item number NB. */
	private void variants() {
		item(3, 120);
		f.items.get(B).setNavItemNo("NB");
		f.items.get(3L).setNavItemNo("NB");
	}

	private Item item(long id, double priceWithVat) {
		return f.item(id, family, priceWithVat / 1.19);
	}

	/** Buy 1 A, get 1 B at this percentage. */
	private Promotion offer(double percentage) {
		Promotion offer = f.onItem(f.percent("X" + f.promotions.size(), PromotionScope.ITEM, percentage), A);
		offer.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		offer.setMinimumQuantity(1);
		offer.setGetItem(f.items.get(B));
		return offer;
	}

	private CartItemDTO line(long id, int quantity) {
		return new CartItemDTO(id, BigDecimal.valueOf(quantity), f.items.get(id).getUnitPrice());
	}

	private CartCalculateResponseDTO cart(CartItemDTO... lines) {
		return f.engine.calculateCartPromotion(1.0, Arrays.asList(lines), codes(), null, null, member);
	}

	private PriceCalculateResponseDTO price(CartItemDTO line, CartItemDTO... cart) {
		return f.engine.calculateItemPrice(line.getItemId(), line.getQuantity(), null, codes(), Arrays.asList(cart), null, member);
	}

	private ItemPromotionsExplanationDTO explain(long id, CartItemDTO... lines) {
		f.later.clear(); // what PromotionsOfItem finds: the offers whose article given is this one
		f.promotions.stream().filter(p -> p.getGetItem() != null && p.getGetItem().getId().equals(id)
				|| p.getGetNavItemNo() != null && p.getGetNavItemNo().equals(f.items.get(id).getNavItemNo())).forEach(f.later::add);
		CartItemDTO asked = Arrays.stream(lines).filter(l -> l.getItemId() == id).findFirst().get();
		return f.engine.explainItemPromotions(id, asked.getQuantity(), null, codes(), new ArrayList<>(Arrays.asList(lines)), null,
				member);
	}

	private static PromotionOfItemDTO row(ItemPromotionsExplanationDTO e, Promotion p) {
		return e.getPromotions().stream().filter(r -> p.getId().equals(r.getPromotionId())).findFirst().get();
	}

	private static PriceCalculateResponseDTO result(CartCalculateResponseDTO cart, int i) {
		return cart.getLineResults().get(i);
	}

	/** The cart pass, each line priced by itself with the cart around it being the same answer. */
	private CartCalculateResponseDTO checked(CartItemDTO... lines) {
		CartCalculateResponseDTO cart = cart(lines);
		for (int i = 0; i < lines.length; i++) {
			assertEquals(result(cart, i), price(lines[i], lines), "line " + i + " priced by itself and in the cart pass");
		}
		return cart;
	}

	/** What the cart pays at the till. */
	private double total(CartItemDTO... lines) {
		CartCalculateResponseDTO cart = checked(lines);
		double total = 0;
		for (int i = 0; i < lines.length; i++) {
			total += tillPays(cart, i, lines);
		}
		return Quantities.roundAmount(total);
	}

	/** What B's line (the second) pays, and where its own answer comes from. */
	private CartCalculateResponseDTO assertB(double expected, String source, CartItemDTO... lines) {
		CartCalculateResponseDTO cart = checked(lines);
		assertEquals(expected, tillPays(cart, 1, lines));
		assertEquals(source, result(cart, 1).getSource());
		return cart;
	}

	/** The 3.11.0 till (ItemSelection.vue: applyLineResults, reconcileCrossAdjustments): what this line then pays. */
	private double tillPays(CartCalculateResponseDTO cart, int i, CartItemDTO... lines) {
		PriceCalculateResponseDTO r = result(cart, i);
		long id = lines[i].getItemId();
		BigDecimal quantity = lines[i].getQuantity();
		Map<Long, CrossProductAdjustmentDTO> freeOf = new HashMap<>(), discountOf = new HashMap<>();
		Map<Long, Integer> freeUnits = new LinkedHashMap<>(), units = new LinkedHashMap<>();
		for (CrossProductAdjustmentDTO adj : cart.getCrossProductAdjustments()) {
			boolean free = "FREE_QUANTITY".equals(adj.getBenefitType());
			Map<Long, CrossProductAdjustmentDTO> of = free ? freeOf : discountOf;
			if (adj.getGetItemId() != null) {
				of.put(adj.getGetItemId(), adj);
			}
			(free ? adj.getFreeByItemId() : adj.getEntitledByItemId()).forEach((item, n) -> {
				of.put(item, adj);
				(free ? freeUnits : units).put(item, n);
			});
		}
		boolean whole = Quantities.isWhole(quantity);
		int free = r.getFreeQuantity() != null ? r.getFreeQuantity() : 0;
		CrossProductAdjustmentDTO giving = whole ? freeOf.get(id) : null;
		if (giving != null) {
			free = Math.max(free, giving.getFreeByItemId().isEmpty() ? giving.getFreeQuantity() : freeUnits.getOrDefault(id, 0));
		}
		BigDecimal paid = quantity.subtract(BigDecimal.valueOf(free)).max(BigDecimal.ZERO);
		double unit = r.getUnitPrice() * 1.19;
		double gross = Quantities.lineAmount(unit, paid);
		Double percentage = r.getDiscountPercentage();
		Double amount = r.getDiscountAmount();
		CrossProductAdjustmentDTO adj = whole ? discountOf.get(id) : null;
		boolean blocked = percentage != null || amount != null || "SALES_PRICE".equals(r.getSource())
				|| "SALES_DISCOUNT".equals(r.getSource());
		if (adj != null && !blocked) {
			int n = Math.min(adj.getEntitledByItemId().isEmpty() ? adj.getEntitledUnits() : units.getOrDefault(id, 0), paid.intValue());
			amount = n * (adj.getDiscountPercentage() != null ? unit * adj.getDiscountPercentage() / 100
					: Math.min(adj.getDiscountAmount(), unit));
		}
		return Quantities.roundAmount(Math.max(0, gross - LineDiscounts.money(gross, percentage, amount)));
	}
}
