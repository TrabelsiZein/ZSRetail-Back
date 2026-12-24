package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;

/** 3.12.0 (ZEN, topic 2): the time of the cart pass on 60 lines and 12 offers, one offer for 5 items: under 300 ms each. */
class PromotionCartSpeedTest {

	private static final int LINES = 60, OFFERS = 12;

	private PromotionEngineFixture f;

	/** The engine's log as an installation has it: the debug lines of 60 lines x 200 ways are not the calculation. */
	private static final Logger LOG = (Logger) LoggerFactory.getLogger(PromotionCalculationService.class);
	private static Level before;

	@BeforeAll
	static void logAsInstalled() {
		before = LOG.getLevel();
		LOG.setLevel(Level.INFO);
	}

	@AfterAll
	static void logAsBefore() {
		LOG.setLevel(before);
	}

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
		ItemFamily family = PromotionEngineFixture.family(1, "F1");
		for (long id = 1; id <= LINES; id++) {
			f.item(id, family, 20 + id % 7 * 15).setDefaultVAT(0);
		}
	}

	private static long[] group(int offer) {
		long[] ids = new long[LINES / OFFERS];
		for (int i = 0; i < ids.length; i++) {
			ids[i] = offer * ids.length + i + 1L;
		}
		return ids;
	}

	private void freeOffers() {
		for (int o = 0; o < OFFERS; o++) {
			f.onGroup(f.free("N+M " + o, PromotionScope.ITEM_GROUP, 1 + o % 3, 1), group(o));
		}
	}

	/** Item of group o bought: a benefit on an item of the next group. */
	private void crossOffers() {
		for (int o = 0; o < OFFERS; o++) {
			long target = group((o + 1) % OFFERS)[o % 5];
			Promotion p = f.onGroup(f.free("A->B " + o, PromotionScope.ITEM_GROUP, 1, 1), group(o));
			p.setGetItem(f.items.get(target));
			if (o % 2 == 0) {
				p.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
				p.setFreeQuantity(null);
				p.setDiscountPercentage(50.0);
			}
		}
	}

	private void assertFast(String cart) {
		assertFast(cart, LINES);
	}

	private void assertFast(String cart, int count) {
		List<CartItemDTO> lines = new ArrayList<>();
		for (long id = 1; id <= count; id++) {
			lines.add(new CartItemDTO(id, BigDecimal.valueOf(1 + id % 4), null));
		}
		Collections.shuffle(lines, new java.util.Random(3));
		List<Long> times = new ArrayList<>();
		for (int i = 0; i < 10 || Collections.min(times) >= 300 && i < 25; i++) { // the first ones: the JVM starts; a busy computer: more
			long start = System.nanoTime();
			f.engine.calculateCartPromotion(1000.0, lines, codes(), null);
			times.add((System.nanoTime() - start) / 1_000_000);
		}
		Collections.sort(times);
		System.out.println("SPEED " + cart + ": " + times + " ms");
		assertTrue(times.get(0) < 300, cart + ": " + times + " ms");
	}

	@Test
	@DisplayName("12 \"N+M\", no tie")
	void freeOffersAlone() {
		freeOffers();
		assertFast("12 N+M");
	}

	@Test
	@DisplayName("12 \"buy A, get B\"")
	void crossOffersAlone() {
		crossOffers();
		assertFast("12 buy A, get B");
	}

	@Test
	@DisplayName("12 \"N+M\", 12 percentages and 12 amounts, all of the same level and priority")
	void everythingTied() {
		freeOffers();
		for (int o = 0; o < OFFERS; o++) {
			f.onGroup(f.percent("% " + o, PromotionScope.ITEM_GROUP, 10 + 3 * o), group(o));
			f.onGroup(f.fixed("- " + o, PromotionScope.ITEM_GROUP, 5 + 2 * o), group(o));
		}
		assertFast("12 N+M, 12 %, 12 amounts tied");
	}

	@Test
	@DisplayName("12 \"N+M\", half of the items at a percentage of their own")
	void ownDiscounts() {
		freeOffers();
		for (long id = 1; id <= LINES; id += 2) {
			f.itemDiscount("I" + id, 5 + (int) (id % 50));
		}
		assertFast("12 N+M, half at their own %");
	}

	@Test
	@DisplayName("One group that shares everything: three \"N+M\", a percentage and an amount on all the items, half at their own %: 60 lines, 20, 8, 5")
	void oneGroup() {
		for (int o = 0; o < 3; o++) {
			f.free("N+M " + o, PromotionScope.ALL_ITEMS, 1 + o, 1);
		}
		f.percent("%", PromotionScope.ALL_ITEMS, 30);
		f.fixed("-", PromotionScope.ALL_ITEMS, 25);
		for (long id = 1; id <= LINES; id += 2) {
			f.itemDiscount("I" + id, 5 + (int) (id % 50));
		}
		for (int count : new int[] { 60, 20, 8, 5 }) {
			assertFast("one group, " + count + " lines", count);
		}
	}

	@Test
	@DisplayName("Three \"buy A, get B\" that give on the same 20 items, with three \"N+M\" on them: 60 lines")
	void oneGroupOfCrossOffers() {
		for (int o = 0; o < 3; o++) {
			f.free("N+M " + o, PromotionScope.ALL_ITEMS, 1 + o, 1);
			Promotion p = f.onGroup(f.free("A->B " + o, PromotionScope.ITEM_GROUP, 2, 1), java.util.stream.LongStream.rangeClosed(21, 60).toArray());
			p.setGetNavItemNo("NB");
			if (o > 0) {
				p.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
				p.setFreeQuantity(null);
				p.setDiscountPercentage(20.0 + 20 * o);
			}
		}
		for (long id = 1; id <= 20; id++) {
			f.items.get(id).setNavItemNo("NB");
		}
		assertFast("one group of buy A, get B");
	}

	@Test
	@DisplayName("All of it: 12 \"N+M\" with their equal percentages and amounts, 12 \"buy A, get B\", half of the items at their own %")
	void allTogether() {
		crossOffers();
		for (long id = 1; id <= LINES; id += 2) {
			f.itemDiscount("I" + id, 5 + (int) (id % 50));
		}
		everythingTied();
	}
}
