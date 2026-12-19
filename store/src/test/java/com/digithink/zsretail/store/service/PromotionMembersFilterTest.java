package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static com.digithink.zsretail.store.service.PromotionEngineFixture.line;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;

/**
 * 3.10.0, promotions for loyalty members, step B2: the engine gives a member promotion to nobody, in the three places it
 * picks the public ones: an item's price, the cart (its lines, its discount, "buy A, get B") and the promo code. The
 * member run is step B3.
 */
class PromotionMembersFilterTest {

	private PromotionEngineFixture f;
	private ItemFamily f1;

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
		f1 = PromotionEngineFixture.family(1, "F1");
		f.item(1, f1, 100.0);
		f.item(2, null, 50.0);
	}

	private static Promotion members(Promotion p) {
		p.setMemberOnly(true);
		return p;
	}

	@Test
	@DisplayName("An item's price: at every scope, with a higher priority or a code typed: the public promotion, or none")
	void price() {
		members(f.onItem(f.percent("M-I", PromotionScope.ITEM, 50), 1)).setPriority(9);
		members(f.onFamily(f.percent("M-F", PromotionScope.ITEM_FAMILY, 40), f1));
		members(f.percent("M-ALL", PromotionScope.ALL_ITEMS, 30));
		members(f.onItem(f.percent("M-CODE", PromotionScope.ITEM, 60), 1)).setRequiresCode(true);
		assertNull(f.engine.calculateItemPrice(1L, BigDecimal.ONE, null, codes("M-CODE")).getPromotionId());
		Promotion pub = f.percent("PUB", PromotionScope.ALL_ITEMS, 5);
		pub.setMemberOnly(false); // as null: everybody
		assertEquals(pub.getId(), f.engine.calculateItemPrice(1L, BigDecimal.ONE, null, codes("M-CODE")).getPromotionId());
	}

	@Test
	@DisplayName("The cart: its discount, its lines and \"buy A, get B\"")
	void cart() {
		members(f.fixed("M-CART", PromotionScope.CART, 50)).setPriority(9);
		members(f.percent("M-ALL", PromotionScope.ALL_ITEMS, 30));
		Promotion cross = members(f.onItem(f.free("M-CROSS", PromotionScope.ITEM, 1, 1), 1));
		cross.setGetItem(f.items.get(2L));
		List<CartItemDTO> cart = Arrays.asList(line(1, 1, 100), line(2, 1, 50));
		CartCalculateResponseDTO none = f.engine.calculateCartPromotion(150.0, cart, codes());
		assertEquals(0.0, none.getCartDiscountAmount());
		assertNull(none.getPromotionId());
		assertTrue(none.getCrossProductAdjustments().isEmpty());
		assertTrue(f.engine.calculateCartPromotion(150.0, cart, codes(), null, null).getLineResults().stream()
				.allMatch(l -> l.getPromotionId() == null));
		Promotion pub = f.fixed("PUB-CART", PromotionScope.CART, 5);
		CartCalculateResponseDTO some = f.engine.calculateCartPromotion(150.0, cart, codes());
		assertEquals(pub.getId(), some.getPromotionId());
		assertEquals(5.0, some.getCartDiscountAmount());
		cross.setMemberOnly(null); // the same promotion for everybody does apply: the data above is not at fault
		assertEquals(1, f.engine.calculateCartPromotion(150.0, cart, codes()).getCrossProductAdjustments().size());
	}

	@Test
	@DisplayName("The promo code: RESERVED_TO_MEMBERS; the reasons of before first; a public one's answer as before")
	void promoCode() {
		Promotion p = members(f.percent("VIP", PromotionScope.CART, 20));
		p.setRequiresCode(true);
		Map<String, Object> answer = f.engine.validatePromoCode("VIP");
		assertEquals(false, answer.get("valid"));
		assertEquals("RESERVED_TO_MEMBERS", answer.get("reason"));
		p.setActive(false);
		assertEquals("INACTIVE", f.engine.validatePromoCode("VIP").get("reason"));
		p.setActive(true);
		p.setMemberOnly(null);
		assertEquals(true, f.engine.validatePromoCode("VIP").get("valid"));
	}

	@Test
	@DisplayName("Golden: the answers of before, also with member promotions of every kind in the data")
	void goldenUnchanged() throws Exception {
		String recorded = new String(Files.readAllBytes(PromotionEngineGoldenTest.GOLDEN), StandardCharsets.UTF_8)
				.replace("\r\n", "\n");
		PromotionEngineFixture golden = PromotionEngineGoldenTest.fixture();
		members(golden.onItem(golden.percent("M-A90", PromotionScope.ITEM, 90), 1)).setPriority(99);
		members(golden.percent("M-ALL70", PromotionScope.ALL_ITEMS, 70)).setPriority(99);
		members(golden.fixed("M-CART99", PromotionScope.CART, 99)).setPriority(99);
		members(golden.onItem(golden.free("M-FREE", PromotionScope.ITEM, 1, 1), 2)).setPriority(99);
		assertEquals(recorded, PromotionEngineGoldenTest.json(PromotionEngineGoldenTest.answers(golden)));
	}
}
