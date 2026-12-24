package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static com.digithink.zsretail.store.service.PromotionEngineFixture.line;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collections;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.service.TaxStampRule;
import com.digithink.zsretail.store.controller.PriceCalculateController;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;

/**
 * 3.12.0 (ZEN, topic 2, step 1): the ticket promotion: the highest priority, then the lowest amount to pay, then the smallest
 * id; the fiscal stamp neither in its percentage nor in its minimum amount (POST /price-calculate/cart takes it out once).
 */
class TicketPromotionChoiceTest {

	private PromotionEngineFixture f;
	private double stamp;
	private int stampReads;

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
		f.item(1, PromotionEngineFixture.family(1, "F1"), 100 / 1.19);
		stamp = 0;
		stampReads = 0;
	}

	/** The engine's own total: goods, no stamp. */
	private CartCalculateResponseDTO goods(double total) {
		return f.engine.calculateCartPromotion(total, Collections.singletonList(line(1, 1, 100 / 1.19)), codes(), null);
	}

	/** What the till asks: its total, the stamp in. */
	private CartCalculateResponseDTO till(double total) throws Exception {
		PriceCalculateController api = new PriceCalculateController();
		set(api, "promotionCalculationService", f.engine);
		set(api, "taxStampRule", new TaxStampRule() {
			@Override
			public double amount() {
				stampReads++;
				return stamp;
			}
		});
		CartCalculateRequestDTO request = new CartCalculateRequestDTO();
		request.setCartTotal(total);
		request.setCartItems(Collections.singletonList(line(1, 1, 100 / 1.19)));
		return (CartCalculateResponseDTO) api.calculateCartPromotion(request).getBody();
	}

	private static void set(Object target, String name, Object value) throws Exception {
		Field field = target.getClass().getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}

	@Test
	@DisplayName("200 with 10 % and 30 off at the same priority: 170, not 180; 400: the 10 %, 360; the promotions in any order")
	void lowestAmount() {
		f.percent("C10", PromotionScope.CART, 10);
		f.fixed("C30", PromotionScope.CART, 30);
		for (int order = 0; order < 2; order++) {
			CartCalculateResponseDTO cart = goods(200);
			assertEquals(170.0, cart.getFinalTotal());
			assertEquals("C30", cart.getPromotionCode());
			assertNull(cart.getDiscountPercentage());
			cart = goods(400);
			assertEquals(360.0, cart.getFinalTotal());
			assertEquals("C10", cart.getPromotionCode());
			Collections.reverse(f.promotions);
		}
	}

	@Test
	@DisplayName("The priority comes first: 10 % at priority 1 against 30 off at 0: 180")
	void priorityFirst() {
		f.percent("C10", PromotionScope.CART, 10).setPriority(1);
		f.fixed("C30", PromotionScope.CART, 30);
		assertEquals(180.0, goods(200).getFinalTotal());
	}

	@Test
	@DisplayName("The same amount (10 % and 20 off on 200): the oldest promotion, whatever the order they are read in")
	void smallestId() {
		Promotion percent = f.percent("C10", PromotionScope.CART, 10);
		Promotion fixed = f.fixed("C20", PromotionScope.CART, 20);
		for (int order = 0; order < 2; order++) {
			assertEquals("C10", goods(200).getPromotionCode());
			Collections.reverse(f.promotions);
		}
		percent.setId(500L);
		for (int order = 0; order < 2; order++) {
			assertEquals(fixed.getId(), goods(200).getPromotionId());
			Collections.reverse(f.promotions);
		}
	}

	@Test
	@DisplayName("Goods 100, stamp 1, 10 %: 10.000 off, 91.000 to pay (90.900 before); the engine given goods takes nothing out")
	void stampOutOfThePercentage() throws Exception {
		f.percent("C10", PromotionScope.CART, 10);
		stamp = 1;
		CartCalculateResponseDTO cart = till(101);
		assertEquals(10.0, cart.getCartDiscountAmount());
		assertEquals(91.0, cart.getFinalTotal());
		assertEquals(1, stampReads, "taken out once");
		assertEquals(10.0, goods(100).getCartDiscountAmount(), "the split bill and MemberSaleCheck: their total is the goods");
	}

	@Test
	@DisplayName("Goods 99.500 and stamp 1 do not reach a minimum of 100; goods 100 do, with any stamp (0.1: no rounding below)")
	void stampOutOfTheMinimum() throws Exception {
		f.fixed("C30", PromotionScope.CART, 30).setMinimumAmount(100.0);
		stamp = 1;
		assertNull(till(100.5).getPromotionId());
		assertEquals(100.5, till(100.5).getFinalTotal());
		for (double amount : new double[] { 0.1, 0.6, 1 }) {
			stamp = amount;
			assertEquals(30.0, till(100 + amount).getCartDiscountAmount(), "stamp " + amount);
			assertEquals(70 + amount, till(100 + amount).getFinalTotal(), 1e-9);
		}
	}

	@Test
	@DisplayName("The stamp off: the till's total as sent, not even rounded; no total sent: as before")
	void stampOff() throws Exception {
		f.percent("C5", PromotionScope.CART, 5);
		f.fixed("C30", PromotionScope.CART, 30).setMinimumAmount(100.0);
		for (double total : new double[] { 113.05, 99.9996, 100, 100.5, 565.254321 }) {
			CartCalculateResponseDTO engine = goods(total);
			CartCalculateResponseDTO asked = till(total);
			assertEquals(engine, asked, "total " + total);
		}
		assertEquals(Arrays.asList(0.0, 0.0), Arrays.asList(till(0).getCartDiscountAmount(), till(0).getFinalTotal()));
	}
}
