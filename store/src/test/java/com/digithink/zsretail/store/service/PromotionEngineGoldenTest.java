package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static com.digithink.zsretail.store.service.PromotionEngineFixture.line;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

/**
 * 3.6.0, conventions step 2, part B2: the engine's answers to a ticket without a convention are EXACTLY those of
 * before. The answers of a fixed set of promotions and carts (item, family and all-items scopes, priorities, an ERP
 * discount, a clearance price, a free group, two cross-products, cart promotions, promo codes) were recorded with the
 * engine of before the change (promotion-engine-golden.json, written with -Dgolden.write=true and committed alone,
 * d97c3e12, before the engine changed) and are compared as JSON, every field (the nulls too: a field added to the answers must stay out of them
 * without a convention). The convention variants (module off, module on without a card) are in
 * PromotionConventionRunsTest.goldenUnchanged.
 */
class PromotionEngineGoldenTest {

	static final Path GOLDEN = Paths.get("src/test/resources/promotion-engine-golden.json");

	static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules()
			.enable(SerializationFeature.INDENT_OUTPUT).enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);

	/** The data set: 10 items in 3 families and none, 13 promotions (no day, hour or date: the answers never move). */
	static PromotionEngineFixture fixture() throws Exception {
		PromotionEngineFixture f = new PromotionEngineFixture();
		ItemFamily f1 = PromotionEngineFixture.family(1, "F1");
		ItemFamily f2 = PromotionEngineFixture.family(2, "F2");
		ItemFamily f3 = PromotionEngineFixture.family(3, "F3");
		f.item(1, f1, 100.0); // A: its own promotion beats the family's
		f.item(2, f1, 50.0); // B: the family's
		f.item(3, f2, 30.0); // C: in the free group
		f.item(4, null, 20.0); // D: buys a cross-product
		f.item(5, f2, 80.0); // E: in the free group, an ERP discount of 15 %, its own fixed amount
		f.item(6, f3, 60.0); // G: a clearance price (45) and its family's 12 %
		f.item(7, f3, 10.0); // Z: the benefit of D's cross-product (50 %)
		f.item(8, f1, 40.0); // H: its own 20 % with a promo code, else its family's
		f.item(9, null, 15.0); // Y: the free benefit of A's cross-product (buy 3 of A, 1 Y free)
		f.item(10, f2, 25.0); // K: in the free group, cheaper than C (its free piece)
		f.erpDiscount.put(5L, 15.0);
		f.clearance.put(6L, 45.0);

		f.onItem(f.percent("P-A10", PromotionScope.ITEM, 10), 1);
		f.onFamily(f.percent("P-F1-5", PromotionScope.ITEM_FAMILY, 5), f1).setPriority(1);
		f.percent("P-ALL3", PromotionScope.ALL_ITEMS, 3);
		f.onGroup(f.free("P-GRP21", PromotionScope.ITEM_GROUP, 2, 1), 3, 5, 10);
		f.onItem(f.fixed("P-E10", PromotionScope.ITEM, 10), 5);
		f.onFamily(f.percent("P-F3-12", PromotionScope.ITEM_FAMILY, 12), f3);
		Promotion cross = f.onItem(f.promotion("X-D2-Z50", PromotionScope.ITEM), 4);
		cross.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		cross.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
		cross.setMinimumQuantity(2);
		cross.setDiscountPercentage(50.0);
		cross.setGetItem(f.items.get(7L));
		Promotion crossFree = f.onItem(f.promotion("X-A3-Y1", PromotionScope.ITEM), 1);
		crossFree.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		crossFree.setBenefitType(PromotionBenefitType.FREE_QUANTITY);
		crossFree.setMinimumQuantity(3);
		crossFree.setFreeQuantity(1);
		crossFree.setGetItem(f.items.get(9L));
		Promotion code = f.onItem(f.percent("H20", PromotionScope.ITEM, 20), 8);
		code.setRequiresCode(true);
		Promotion cart5 = f.percent("C-CART5", PromotionScope.CART, 5);
		cart5.setMinimumAmount(100.0);
		Promotion cart8 = f.fixed("CART8", PromotionScope.CART, 8);
		cart8.setRequiresCode(true);
		cart8.setPriority(2);
		f.percent("C-CART2", PromotionScope.CART, 2);
		return f;
	}

	static final List<CartCalculateRequestDTO.CartItemDTO> CART = Arrays.asList(line(1, 1, 100), line(2, 2, 50),
			line(3, 2, 30), line(5, 1, 80), line(4, 2, 20), line(7, 1, 10), line(6, 1, 45), line(8, 1, 40));

	static final List<CartCalculateRequestDTO.CartItemDTO> CART_FREE = Arrays.asList(line(3, 2, 30), line(10, 2, 25), line(5, 2, 80),
			line(1, 4, 100), line(9, 2, 15));

	/** Every answer of the data set, by name, in a fixed order. */
	static Map<String, Object> answers(PromotionEngineFixture f) {
		PromotionCalculationService engine = f.engine;
		Map<String, Object> out = new LinkedHashMap<>();
		for (long id = 1; id <= 10; id++) {
			for (int qty : new int[] { 1, 3 }) {
				out.put("alone/" + id + "x" + qty, engine.calculateItemPrice(id, BigDecimal.valueOf(qty), null, codes()));
				out.put("alone-codes/" + id + "x" + qty,
						engine.calculateItemPrice(id, BigDecimal.valueOf(qty), null, codes("H20", "CART8")));
			}
			out.put("in-cart/" + id, engine.calculateItemPrice(id, BigDecimal.valueOf(2), null, codes(), CART));
			out.put("in-free-cart/" + id, engine.calculateItemPrice(id, BigDecimal.ONE, null, codes(), CART_FREE));
		}
		out.put("cart", engine.calculateCartPromotion(495.0, CART, codes(), null));
		out.put("cart-codes", engine.calculateCartPromotion(495.0, CART, codes("CART8", "H20"), null));
		out.put("cart-free", engine.calculateCartPromotion(450.0, CART_FREE, codes(), null));
		out.put("cart-small", engine.calculateCartPromotion(60.0, Arrays.asList(line(2, 1, 50), line(7, 1, 10)), codes(), null));
		out.put("cart-one-item", engine.calculateCartPromotion(300.0, Arrays.asList(line(3, 3, 30)), codes(), null));
		out.put("cart-only-pass", engine.calculateCartPromotion(495.0, CART, codes()));
		for (String code : new String[] { "H20", "CART8", "P-A10", "NOPE", " " }) {
			out.put("promo-code/" + code, engine.validatePromoCode(code));
		}
		return out;
	}

	static String json(Map<String, Object> answers) throws Exception {
		return JSON.writeValueAsString(answers).replace("\r\n", "\n");
	}

	@Test
	@DisplayName("A ticket without a convention: every answer of the data set is the recorded one (JSON, every field)")
	void sameAnswers() throws Exception {
		String now = json(answers(fixture()));
		if (Boolean.getBoolean("golden.write")) {
			Files.write(GOLDEN, now.getBytes(StandardCharsets.UTF_8));
		}
		assertTrue(Files.exists(GOLDEN), "the recorded answers: " + GOLDEN.toAbsolutePath());
		String recorded = new String(Files.readAllBytes(GOLDEN), StandardCharsets.UTF_8).replace("\r\n", "\n");
		assertEquals(recorded, now);
	}
}
