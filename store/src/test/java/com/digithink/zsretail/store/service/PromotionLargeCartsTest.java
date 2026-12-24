package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;

/**
 * 3.12.0 (ZEN, topic 2, the review of 2026-12-24): 13 to 24 lines, one "buy N, get M free" on all of them, most with a discount of their
 * own: more ways than the engine tries. The cart still pays the lowest total there is, known here another way: line after line from the
 * cheapest, by the pieces in the offer.
 */
class PromotionLargeCartsTest {

	private static final ItemFamily FAMILY = PromotionEngineFixture.family(1, "F1");

	/** One cart: per line its pieces, its price in millimes, its own discount in % (0: none). VAT 0. */
	private static double engine(int n, int m, int[] pieces, long[] price, int[] own, Random order) throws Exception {
		PromotionEngineFixture f = new PromotionEngineFixture();
		List<CartItemDTO> cart = new ArrayList<>();
		for (int i = 0; i < pieces.length; i++) {
			f.item(i + 1, FAMILY, price[i] / 1000.0).setDefaultVAT(0);
			if (own[i] > 0) {
				f.itemDiscount("I" + (i + 1), own[i]);
			}
			cart.add(new CartItemDTO((long) (i + 1), BigDecimal.valueOf(pieces[i]), null));
		}
		f.free(n + "+" + m, PromotionScope.ALL_ITEMS, n, m);
		double total = -1;
		for (int times = 0; times < 2; times++) {
			Collections.shuffle(cart, order);
			CartCalculateResponseDTO answer = f.engine.calculateCartPromotion(null, cart, new ArrayList<>(), null, null, null);
			double now = 0;
			for (int i = 0; i < cart.size(); i++) {
				now += PromotionCalculationService.paidTtc(answer.getLineResults().get(i), f.items.get(cart.get(i).getItemId()),
						cart.get(i).getQuantity());
			}
			now = Quantities.roundAmount(now);
			assertEquals(times == 0 ? now : total, now, "the order of the lines");
			total = now;
		}
		return total;
	}

	/** The lowest total: for each number of pieces in the offer, each line in it or at its own discount (only a line that has one may leave). */
	private static double lowest(int n, int m, int[] pieces, long[] price, int[] own) {
		Integer[] order = new Integer[pieces.length];
		Arrays.setAll(order, i -> i);
		Arrays.sort(order, (a, b) -> Long.compare(price[a], price[b]));
		long best = 0;
		for (int i = 0; i < pieces.length; i++) {
			best += out(pieces[i], price[i], own[i]); // nobody in the offer
		}
		for (int in = n + 1; in <= Arrays.stream(pieces).sum(); in++) {
			best = Math.min(best, from(0, 0, in, in / (n + m) * m + Math.max(0, in % (n + m) - n), order, pieces, price, own, new Long[pieces.length + 1][in + 1]));
		}
		return best / 1000.0;
	}

	private static long out(int pieces, long price, int own) {
		return pieces * price * (100 - own) / 100;
	}

	private static long from(int at, int before, int in, int free, Integer[] order, int[] pieces, long[] price, int[] own, Long[][] known) {
		if (at == order.length) {
			return before == in ? 0 : Integer.MAX_VALUE;
		}
		if (known[at][before] == null) {
			int i = order[at];
			long best = own[i] == 0 ? Integer.MAX_VALUE
					: out(pieces[i], price[i], own[i]) + from(at + 1, before, in, free, order, pieces, price, own, known);
			if (before + pieces[i] <= in) {
				int given = Math.min(pieces[i], Math.max(0, free - before));
				best = Math.min(best, (pieces[i] - given) * price[i]
						+ from(at + 1, before + pieces[i], in, free, order, pieces, price, own, known));
			}
			known[at][before] = best;
		}
		return known[at][before];
	}

	@Test
	@DisplayName("The review's cart: 23 lines, \"2+2\": 2,316, not 2,450")
	void reviewCart() throws Exception {
		int[][] lines = { { 2, 40, 40 }, { 3, 100, 0 }, { 2, 40, 35 }, { 1, 40, 5 }, { 2, 150, 5 }, { 1, 40, 25 }, { 1, 40, 0 }, { 2, 40, 5 },
				{ 2, 40, 25 }, { 3, 40, 0 }, { 2, 100, 25 }, { 2, 40, 30 }, { 3, 40, 45 }, { 1, 40, 50 }, { 3, 150, 0 }, { 2, 100, 25 },
				{ 1, 60, 20 }, { 3, 40, 20 }, { 3, 150, 0 }, { 3, 100, 10 }, { 3, 40, 15 }, { 2, 20, 0 }, { 3, 20, 60 } };
		int[] pieces = Arrays.stream(lines).mapToInt(line -> line[0]).toArray(), own = Arrays.stream(lines).mapToInt(line -> line[2]).toArray();
		long[] price = Arrays.stream(lines).mapToLong(line -> line[1] * 1000L).toArray();
		assertEquals(2316.0, lowest(2, 2, pieces, price, own));
		assertEquals(2316.0, engine(2, 2, pieces, price, own, new Random(1)));
	}

	@Test
	@DisplayName("300 drawn carts of 13 to 30 lines: the lowest total every time, whatever the order of the lines")
	void drawnCarts() throws Exception {
		Random random = new Random(20261224);
		long[] prices = { 20, 40, 40, 60, 100, 100, 150 };
		for (int cart = 0; cart < 300; cart++) {
			int count = 13 + random.nextInt(18), n = 1 + random.nextInt(4), m = 1 + random.nextInt(2);
			int[] pieces = new int[count], own = new int[count];
			long[] price = new long[count];
			for (int i = 0; i < count; i++) {
				pieces[i] = 1 + random.nextInt(3);
				price[i] = prices[random.nextInt(prices.length)] * 1000;
				own[i] = random.nextInt(4) > 0 ? 5 * (1 + random.nextInt(12)) : 0;
			}
			assertEquals(lowest(n, m, pieces, price, own), engine(n, m, pieces, price, own, random), () -> n + "+" + m + ", pieces "
					+ Arrays.toString(pieces) + ", prices " + Arrays.toString(price) + ", own % " + Arrays.toString(own));
		}
	}
}
