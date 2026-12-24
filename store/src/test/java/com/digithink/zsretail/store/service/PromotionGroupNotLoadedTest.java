package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static com.digithink.zsretail.store.service.PromotionEngineFixture.line;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionClearance;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.CrossProductAdjustmentDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;

/**
 * 3.10.0: a group may hold 2,000 items (Excel import): the engine finds whether an item is in it by the item's own groups,
 * and never reads the group's collections (here they refuse it). Items 1 and 2 are rows of the group, 3 and 4 variants of
 * its ERP number N1, 5 is in no group.
 */
class PromotionGroupNotLoadedTest {

	/** A promotion whose group the engine may not read. */
	private static final class Guarded extends Promotion {
		@Override
		public Set<Item> getGroupItems() {
			refuseTheEngine();
			return super.getGroupItems();
		}

		@Override
		public Set<String> getGroupNavItemNos() {
			refuseTheEngine();
			return super.getGroupNavItemNos();
		}

		private static void refuseTheEngine() {
			String caller = new Throwable().getStackTrace()[2].getClassName();
			assertTrue(!caller.startsWith(PromotionCalculationService.class.getName()), "the group loaded by the engine");
		}
	}

	private PromotionEngineFixture f;

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
		for (long id = 1; id <= 5; id++) {
			f.item(id, null, 10 * id);
		}
		f.items.get(3L).setNavItemNo("N1");
		f.items.get(4L).setNavItemNo("N1");
	}

	/** Promotion p with the same values, guarded, on the mixed group. */
	private Promotion group(Promotion p) {
		Promotion guarded = new Guarded();
		guarded.setId(p.getId());
		guarded.setCode(p.getCode());
		guarded.setName(p.getName());
		guarded.setScope(PromotionScope.ITEM_GROUP);
		guarded.setPromotionType(p.getPromotionType());
		guarded.setBenefitType(p.getBenefitType());
		guarded.setDiscountPercentage(p.getDiscountPercentage());
		guarded.setMinimumQuantity(p.getMinimumQuantity());
		guarded.setFreeQuantity(p.getFreeQuantity());
		guarded.setPriority(0);
		guarded.setRequiresCode(false);
		guarded.setActive(true);
		guarded.getGroupItems().addAll(Arrays.asList(f.items.get(1L), f.items.get(2L)));
		guarded.getGroupNavItemNos().add("N1");
		f.promotions.set(f.promotions.indexOf(p), guarded);
		return guarded;
	}

	private PriceCalculateResponseDTO price(long itemId, int quantity, List<CartItemDTO> cart) {
		return f.engine.calculateItemPrice(itemId, BigDecimal.valueOf(quantity), null, codes(), cart);
	}

	private CartCalculateResponseDTO cart(CartItemDTO... lines) {
		return f.engine.calculateCartPromotion(100.0, Arrays.asList(lines), codes(), null);
	}

	@Test
	@DisplayName("A discount on a group: a row, a variant of an ERP number, an item outside; alone and with a cart")
	void discount() {
		group(f.percent("G20", PromotionScope.ITEM_GROUP, 20));
		List<CartItemDTO> lines = Arrays.asList(line(1, 1, 10), line(3, 1, 30), line(5, 1, 50));
		for (List<CartItemDTO> sent : Arrays.asList(null, lines)) {
			assertEquals(20.0, price(1, 1, sent).getDiscountPercentage());
			assertEquals(20.0, price(4, 1, sent).getDiscountPercentage());
			assertEquals("BASE_PRICE", price(5, 1, sent).getSource());
		}
	}

	@Test
	@DisplayName("Minimum 3 and 'buy 2, get 1': rows and variants counted together across the lines, the others never")
	void countedAcrossLines() {
		Promotion minimum = f.percent("MIN3", PromotionScope.ITEM_GROUP, 15);
		minimum.setMinimumQuantity(3);
		minimum = group(minimum);
		CartItemDTO[] three = { line(1, 1, 10), line(2, 1, 20), line(4, 1, 40), line(5, 9, 50) };
		assertEquals(Arrays.asList(15.0, 15.0, 15.0), Arrays.asList(price(1, 1, Arrays.asList(three)).getDiscountPercentage(),
				cart(three).getLineResults().get(1).getDiscountPercentage(),
				cart(three).getLineResults().get(2).getDiscountPercentage()));
		assertEquals("BASE_PRICE", price(1, 1, Arrays.asList(line(2, 1, 20), line(5, 9, 50))).getSource(), "2 pieces only");

		f.promotions.clear();
		group(f.free("B2G1", PromotionScope.ITEM_GROUP, 2, 1));
		List<PriceCalculateResponseDTO> free = cart(line(1, 1, 10), line(3, 1, 30), line(4, 1, 40), line(5, 9, 50)).getLineResults();
		assertEquals(1, free.get(0).getFreeQuantity().intValue(), "the cheapest piece");
		assertEquals(0, free.get(1).getFreeQuantity().intValue());

		// not for the soldé articles: item 1 neither priced nor counted
		minimum.setClearanceCondition(PromotionClearance.NOT_CLEARANCE);
		f.promotions.clear();
		f.promotions.add(minimum);
		f.items.get(1L).setClearance(true);
		f.items.get(1L).setPublicPrice(99.0);
		assertEquals("BASE_PRICE", price(2, 1, Arrays.asList(three)).getSource());
	}

	@Test
	@DisplayName("'Buy 2 of the group, get item 5': rows and variants of the group are the pieces bought; read once per item")
	void crossProduct() {
		Promotion x = group(f.free("X21", PromotionScope.ITEM_GROUP, 2, 1));
		x.setGetItem(f.items.get(5L));
		CartCalculateResponseDTO found = cart(line(1, 1, 10), line(3, 1, 30), line(5, 1, 50));
		assertEquals(Collections.singletonMap(5L, 0), found.getCrossProductAdjustments().get(0).getFreeByItemId());
		assertEquals(1, found.getLineResults().get(2).getFreeQuantity());
		Map<String, Integer> calls = f.calls;
		assertEquals(3, calls.get("findActiveByGroupItemId").intValue(), "one read per item for the whole request");
		assertTrue(cart(line(1, 1, 10), line(5, 1, 50)).getCrossProductAdjustments().isEmpty());
	}
}
