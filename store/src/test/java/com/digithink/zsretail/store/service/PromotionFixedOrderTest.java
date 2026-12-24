package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;

/**
 * 3.12.0 (ZEN, topic 2, step 2): the order of the cart's lines, and the one the database gives the promotions in, never change
 * the total: a free piece goes to the cheapest piece VAT included, then to the smallest item id; between two promotions nothing
 * else tells apart, the smallest id.
 */
class PromotionFixedOrderTest {

	private final ItemFamily family = PromotionEngineFixture.family(1, "F1");
	private PromotionEngineFixture f;

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
	}

	private Item item(long id, double beforeVat, int vat) {
		Item item = f.item(id, family, beforeVat);
		item.setDefaultVAT(vat);
		return item;
	}

	private CartItemDTO line(long id, int quantity) {
		return new CartItemDTO(id, BigDecimal.valueOf(quantity), f.items.get(id).getUnitPrice());
	}

	private Promotion buyGet(PromotionScope scope, int n, PromotionBenefitType benefit, double value) {
		Promotion p = f.promotion("X" + f.promotions.size(), scope);
		p.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		p.setBenefitType(benefit);
		p.setMinimumQuantity(n);
		if (benefit == PromotionBenefitType.FREE_QUANTITY) {
			p.setFreeQuantity((int) value);
		} else if (benefit == PromotionBenefitType.PERCENTAGE_DISCOUNT) {
			p.setDiscountPercentage(value);
		} else {
			p.setDiscountAmount(value);
		}
		return p;
	}

	private CartCalculateResponseDTO pass(CartItemDTO... lines) {
		return f.engine.calculateCartPromotion(1000.0, Arrays.asList(lines), codes(), null);
	}

	private double total(CartItemDTO... lines) {
		return TillPays.cart(f, pass(lines), lines);
	}

	/** The free pieces of the item in this cart. */
	private int free(long itemId, CartItemDTO... lines) {
		return pass(lines).getLineResults().stream().filter(r -> r.getItemId() == itemId).findFirst().get().getFreeQuantity();
	}

	@Test
	@DisplayName("\"1+1\", 119 (VAT 19 %) and 107 (VAT 7 %), the same price before VAT: the 107 is free, 119 in both orders")
	void cheapestVatIncluded() {
		for (long at7 : new long[] { 4, 6 }) { // whatever the item ids
			f.promotions.clear();
			long at19 = 10 - at7;
			item(at7, 100, 7);
			item(at19, 100, 19);
			f.onFamily(f.free("1+1", PromotionScope.ITEM_FAMILY, 1, 1), family);
			assertEquals(119.0, total(line(at7, 1), line(at19, 1)));
			assertEquals(119.0, total(line(at19, 1), line(at7, 1)));
		}
	}

	@Test
	@DisplayName("Dearer before VAT and cheaper with it (110 at 7 %: 117.700, 100 at 19 %: 119): the 117.700 is free, from the price"
			+ " call as from the cart pass")
	void cheapestVatIncludedNotBefore() {
		item(4, 110, 7);
		item(6, 100, 19);
		f.onFamily(f.free("1+1", PromotionScope.ITEM_FAMILY, 1, 1), family);
		List<CartItemDTO> cart = Arrays.asList(line(6, 1), line(4, 1));
		assertEquals(119.0, total(line(6, 1), line(4, 1)));
		assertEquals(1, f.engine.calculateItemPrice(4L, BigDecimal.ONE, null, codes(), cart).getFreeQuantity());
		assertEquals(0, f.engine.calculateItemPrice(6L, BigDecimal.ONE, null, codes(), cart).getFreeQuantity());
	}

	@Test
	@DisplayName("One price VAT included: the smallest item id is free, never the first line; one item on two lines: the smallest quantity")
	void samePrice() {
		item(4, 119 / 1.07, 7); // the dearer one before VAT
		item(6, 119 / 1.19, 19); // 119.000 too, a hair apart before the millime
		f.onFamily(f.free("1+1", PromotionScope.ITEM_FAMILY, 1, 1), family);
		assertEquals(1, free(4, line(4, 1), line(6, 1)));
		assertEquals(1, free(4, line(6, 1), line(4, 1)));
		item(8, 50, 19);
		CartItemDTO[] two = { line(6, 1), line(6, 3), line(4, 2) };
		CartItemDTO[] back = { line(4, 2), line(6, 3), line(6, 1) };
		assertEquals(total(two), total(back));
	}

	@Test
	@DisplayName("Items 4 x 1 and 6 x 3 at 40, \"2+2\" on both, \"buy 2 of 6, 4 at -55 %\": 80 in both orders (80 or 58 before)")
	void freeOfferAndBuyGet() {
		item(4, 40 / 1.19, 19);
		item(6, 40 / 1.19, 19);
		Promotion cross = f.onItem(buyGet(PromotionScope.ITEM, 2, PromotionBenefitType.PERCENTAGE_DISCOUNT, 55), 6);
		cross.setGetItem(f.items.get(4L));
		f.onFamily(f.free("2+2", PromotionScope.ITEM_FAMILY, 2, 2), family);
		assertEquals(80.0, total(line(4, 1), line(6, 3)));
		assertEquals(80.0, total(line(6, 3), line(4, 1)));
	}

	@Test
	@DisplayName("Two promotions alike (an article's, \"N + M\", \"buy A, get B\", the ticket's): the smallest id, in whatever order they are read")
	void smallestPromotionId() {
		item(4, 100, 19);
		item(6, 100, 19);
		List<Promotion> first = new ArrayList<>();
		first.add(f.onItem(f.percent("P-A", PromotionScope.ITEM, 10), 4));
		f.onItem(f.percent("P-B", PromotionScope.ITEM, 10), 4);
		assertSmallest("P-A", () -> pass(line(4, 1)).getLineResults().get(0).getPromotionCode());
		f.promotions.clear();
		f.onItem(f.free("N-A", PromotionScope.ITEM, 1, 1), 4);
		f.onItem(f.free("N-B", PromotionScope.ITEM, 2, 1), 4);
		assertSmallest("N-A", () -> pass(line(4, 3)).getLineResults().get(0).getPromotionCode());
		f.promotions.clear();
		f.percent("C-A", PromotionScope.CART, 10);
		f.percent("C-B", PromotionScope.CART, 10);
		assertSmallest("C-A", () -> pass(line(4, 1)).getPromotionCode());
		f.promotions.clear();
		Promotion a = f.onItem(buyGet(PromotionScope.ITEM, 1, PromotionBenefitType.PERCENTAGE_DISCOUNT, 20), 4);
		a.setGetItem(f.items.get(6L));
		Promotion b = f.onItem(buyGet(PromotionScope.ITEM, 1, PromotionBenefitType.PERCENTAGE_DISCOUNT, 50), 4);
		b.setGetItem(f.items.get(6L));
		// 3.12.0, step 5: the lowest amount first (50 %), then the smallest id
		assertSmallest(b.getCode(), () -> pass(line(4, 1), line(6, 1)).getCrossProductAdjustments().get(0).getPromotionCode());
		b.setDiscountPercentage(20.0);
		assertSmallest(a.getCode(), () -> pass(line(4, 1), line(6, 1)).getCrossProductAdjustments().get(0).getPromotionCode());
		b.setPriority(1);
		assertSmallest(b.getCode(), () -> pass(line(4, 1), line(6, 1)).getCrossProductAdjustments().get(0).getPromotionCode());
	}

	private void assertSmallest(String code, java.util.function.Supplier<String> given) {
		assertEquals(code, given.get());
		Collections.reverse(f.promotions);
		assertEquals(code, given.get());
	}

	@Test
	@DisplayName("2,000 drawn carts without a discount per item, two VAT rates, every kind of promotion: neither the order of the lines nor"
			+ " the promotions' changes the total")
	void drawn() throws Exception {
		Random random = new Random(312);
		int offers = 0;
		for (int n = 0; n < 2000; n++) {
			setUp();
			int[] prices = { 40, 40, 100, 150 };
			for (long id = 1; id <= 6; id++) {
				item(id, prices[random.nextInt(4)], random.nextInt(3) == 0 ? 7 : 19).setNavItemNo(id < 4 ? "NA" : "NB");
			}
			boolean buyGet = random.nextBoolean();
			for (int p = 1 + random.nextInt(4); p > 0; p--) {
				draw(random, buyGet);
			}
			List<CartItemDTO> drawn = new ArrayList<>();
			for (long id = 1; id <= 6; id++) {
				if (random.nextInt(3) > 0) {
					drawn.add(line(id, 1 + random.nextInt(4)));
				}
			}
			if (!buyGet && !drawn.isEmpty()) { // an item twice (two sellers); with "buy A, get B" its pieces go to both lines: step 5
				drawn.add(line(drawn.get(0).getItemId(), 1 + random.nextInt(4)));
			}
			if (drawn.size() < 2) {
				continue;
			}
			double total = total(drawn.toArray(new CartItemDTO[0]));
			for (int order = 0; order < 4; order++) {
				Collections.shuffle(drawn, random);
				Collections.shuffle(f.promotions, random);
				CartItemDTO[] lines = drawn.toArray(new CartItemDTO[0]);
				assertEquals(total, total(lines), 0.0011, "cart " + n + " " + drawn);
			}
			offers += pass(drawn.toArray(new CartItemDTO[0])).getLineResults().stream()
					.anyMatch(r -> r.getFreeQuantity() != null && r.getFreeQuantity() > 0) ? 1 : 0;
		}
		assertTrue(offers > 400, offers + " carts with free pieces");
	}

	private void draw(Random random, boolean buyGet) {
		PromotionScope[] scopes = { PromotionScope.ITEM, PromotionScope.ITEM_GROUP, PromotionScope.ITEM_FAMILY, PromotionScope.ALL_ITEMS };
		PromotionScope scope = scopes[random.nextInt(4)];
		PromotionBenefitType[] benefits = { PromotionBenefitType.FREE_QUANTITY, PromotionBenefitType.FREE_QUANTITY,
				PromotionBenefitType.PERCENTAGE_DISCOUNT, PromotionBenefitType.FIXED_DISCOUNT };
		PromotionBenefitType benefit = benefits[random.nextInt(4)];
		boolean cross = buyGet && random.nextBoolean();
		Promotion p = buyGet(scope, 1 + random.nextInt(3), benefit,
				benefit == PromotionBenefitType.FREE_QUANTITY ? 1 + random.nextInt(2) : 10 * (1 + random.nextInt(5)));
		if (!cross && benefit != PromotionBenefitType.FREE_QUANTITY && random.nextBoolean()) {
			p.setMinimumQuantity(null);
		}
		p.setPriority(random.nextInt(4) == 0 ? 1 : 0);
		if (scope == PromotionScope.ITEM) {
			f.onItem(p, 1 + random.nextInt(6));
		} else if (scope == PromotionScope.ITEM_GROUP) {
			f.onGroup(p, 1 + random.nextInt(3), 4 + random.nextInt(3));
		} else if (scope == PromotionScope.ITEM_FAMILY) {
			f.onFamily(p, family);
		}
		if (cross && random.nextBoolean()) {
			p.setGetNavItemNo("NB");
		} else if (cross) {
			p.setGetItem(f.items.get(1L + random.nextInt(6)));
		}
	}
}
