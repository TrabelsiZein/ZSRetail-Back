package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static com.digithink.zsretail.store.service.PromotionEngineFixture.line;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionClearance;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;

/**
 * 3.10.0 (docs/modules/promotion.md, "Soldé condition"): a promotion for the soldé articles of its target only, or for the
 * others only: each line of a mixed ticket by its own article, the next level for an article left out, the pieces
 * counted, the price of the soldé article, the members. Items 1 and 2 are soldé, 3 and 4 are not.
 */
class PromotionClearanceConditionTest {

	private PromotionEngineFixture f;
	private ItemFamily family;

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
		family = PromotionEngineFixture.family(1, "F1");
		solde(f.item(1, family, 60.0), 100.0);
		solde(f.item(2, family, 30.0), 50.0);
		f.item(3, family, 100.0);
		f.item(4, PromotionEngineFixture.family(2, "F2"), 40.0);
	}

	@Test
	@DisplayName("Soldé only on a mixed ticket: the soldé lines have it, on their soldé price; the others not")
	void clearanceOnly() {
		Promotion p = on(f.percent("SOLDE", PromotionScope.ALL_ITEMS, 10), PromotionClearance.CLEARANCE_ONLY);
		CartCalculateResponseDTO cart = cart(line(1, 1, 60), line(3, 1, 100), line(2, 1, 30), line(4, 1, 40));
		assertEquals(Arrays.asList(p.getId(), null, p.getId(), null), promotionIds(cart));
		assertEquals(60.0, price(1).getUnitPrice(), "from the soldé price");
		assertEquals(10.0, price(1).getDiscountPercentage());
		assertNull(price(3).getPromotionId());
	}

	@Test
	@DisplayName("Not soldé on a mixed ticket: the other way round; nothing or \"all\": every line, as before")
	void notClearanceAndAll() {
		Promotion p = on(f.percent("NEUF", PromotionScope.ALL_ITEMS, 10), PromotionClearance.NOT_CLEARANCE);
		CartItemDTO[] lines = { line(1, 1, 60), line(3, 1, 100), line(4, 1, 40) };
		assertEquals(Arrays.asList(null, p.getId(), p.getId()), promotionIds(cart(lines)));
		p.setClearanceCondition(PromotionClearance.ALL);
		assertEquals(Arrays.asList(p.getId(), p.getId(), p.getId()), promotionIds(cart(lines)));
		p.setClearanceCondition(null);
		assertEquals(Arrays.asList(p.getId(), p.getId(), p.getId()), promotionIds(cart(lines)));
	}

	@Test
	@DisplayName("An article the condition leaves out gets the next promotion of its level, then of the next level")
	void nextPromotion() {
		Promotion first = on(f.onFamily(f.percent("FIRST", PromotionScope.ITEM_FAMILY, 30), family),
				PromotionClearance.NOT_CLEARANCE);
		first.setPriority(9);
		Promotion all = f.percent("ALL", PromotionScope.ALL_ITEMS, 5);
		assertEquals(all.getId(), price(1).getPromotionId());
		Promotion second = f.onFamily(f.percent("SECOND", PromotionScope.ITEM_FAMILY, 10), family);
		assertEquals(Arrays.asList(second.getId(), first.getId()), promotionIds(cart(line(1, 1, 60), line(3, 1, 100))));
	}

	@Test
	@DisplayName("\"Buy 3\", \"buy 2 get 1\", \"buy 2 get another\": only the pieces that meet the condition count")
	void piecesCounted() {
		Promotion three = on(f.percent("3", PromotionScope.ALL_ITEMS, 30), PromotionClearance.CLEARANCE_ONLY);
		three.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		three.setMinimumQuantity(3);
		assertEquals(Arrays.asList(null, null), promotionIds(cart(line(1, 2, 60), line(3, 5, 100))));
		assertEquals(Arrays.asList(three.getId(), three.getId(), null),
				promotionIds(cart(line(1, 2, 60), line(2, 1, 30), line(3, 5, 100))));
		three.setActive(false);

		Promotion free = on(f.free("2+1", PromotionScope.ALL_ITEMS, 2, 1), PromotionClearance.NOT_CLEARANCE);
		CartCalculateResponseDTO cart = cart(line(2, 1, 30), line(3, 2, 100), line(4, 1, 40));
		assertEquals(Arrays.asList(null, free.getId(), free.getId()), promotionIds(cart));
		assertEquals(1, cart.getLineResults().get(2).getFreeQuantity(), "the cheapest of the three, not the soldé article");
		free.setActive(false);

		Promotion cross = on(f.percent("CROSS", PromotionScope.ALL_ITEMS, 50), PromotionClearance.NOT_CLEARANCE);
		cross.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		cross.setMinimumQuantity(2);
		cross.setGetItem(f.items.get(1L)); // the benefit article may be soldé: the condition is on the articles bought
		assertEquals(1, cart(line(3, 2, 100), line(1, 1, 60)).getCrossProductAdjustments().size());
		assertEquals(0, cart(line(3, 1, 100), line(2, 3, 30), line(1, 1, 60)).getCrossProductAdjustments().size());
	}

	@Test
	@DisplayName("Soldé as the till shows it: flagged, and sold below the public price; every other article is not soldé")
	void whatIsSolde() {
		Promotion p = on(f.percent("SOLDE", PromotionScope.ALL_ITEMS, 10), PromotionClearance.CLEARANCE_ONLY);
		Item item = f.items.get(1L);
		assertEquals(p.getId(), price(1).getPromotionId());
		item.setPublicPrice(60.0);
		assertNull(price(1).getPromotionId(), "sold at the public price");
		item.setPublicPrice(null);
		assertNull(price(1).getPromotionId(), "no public price");
		item.setPublicPrice(100.0);
		item.setClearance(null);
		assertNull(price(1).getPromotionId(), "not flagged");
		p.setClearanceCondition(PromotionClearance.NOT_CLEARANCE);
		assertEquals(p.getId(), price(1).getPromotionId());
	}

	@Test
	@DisplayName("With several targets and for loyalty members: the conditions add up")
	void withTheOthers() throws Exception {
		Promotion p = on(PromotionSeveralTargetsTest.on(f.percent("MEM", PromotionScope.ITEM_FAMILY, 20), "F1", "F2"),
				PromotionClearance.CLEARANCE_ONLY);
		p.setMemberOnly(true);
		LoyaltyMember member = new LoyaltyMember();
		member.setId(1L);
		member.setActive(true);
		f.inject("memberPromotions", new MemberPromotions(id -> member, LoyaltyProgram::new, () -> true));
		assertNull(price(1).getPromotionId(), "no member");
		CartCalculateResponseDTO cart = f.engine.calculateCartPromotion(200.0,
				Arrays.asList(line(1, 1, 60), line(3, 1, 100), line(4, 1, 40)), codes(), null, null, 1L);
		assertEquals(Arrays.asList(p.getId(), null, null), promotionIds(cart));
	}

	// ─── Helpers ─────────────────────────────────────────────────

	private static void solde(Item item, double publicPrice) {
		item.setClearance(true);
		item.setPublicPrice(publicPrice);
	}

	private static Promotion on(Promotion p, PromotionClearance condition) {
		p.setClearanceCondition(condition);
		return p;
	}

	private PriceCalculateResponseDTO price(long itemId) {
		return f.engine.calculateItemPrice(itemId, BigDecimal.ONE, null, codes());
	}

	private CartCalculateResponseDTO cart(CartItemDTO... lines) {
		return f.engine.calculateCartPromotion(1000.0, Arrays.asList(lines), codes(), null, null, null);
	}

	private static List<Long> promotionIds(CartCalculateResponseDTO cart) {
		return cart.getLineResults().stream().map(PriceCalculateResponseDTO::getPromotionId).collect(Collectors.toList());
	}
}
