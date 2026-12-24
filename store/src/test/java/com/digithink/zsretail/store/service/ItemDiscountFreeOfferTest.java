package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;

/**
 * 3.12.0 (ZEN): which lines with a discount per item leave a "buy N, get M free" (docs/modules/promotion.md, "A free promotion
 * against a discount per item"): the customer pays the lowest total, whatever the order of the lines. Every amount is VAT
 * included. The expected totals of the drawn carts come from FreeOfferOracle, which works them out without the engine.
 */
class ItemDiscountFreeOfferTest {

	private PromotionEngineFixture f;
	private ItemFamily family;
	/** What the calculator is told of the cart: the price and the percentage of each item, the promotions. */
	private Map<Long, Integer> prices;
	private Map<Long, Integer> percentages;
	private List<FreeOfferOracle.Offer> offers;

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
		family = PromotionEngineFixture.family(1, "F1");
		prices = new HashMap<>();
		percentages = new HashMap<>();
		offers = new ArrayList<>();
	}

	// ─── The cases of the rule ─────────────────────────────────────

	@Test
	@DisplayName("2 + 1 on a famille, X at 100 with 10 % x 3, Y at 20 with 50 % x 1: 210, Y alone leaves (all in 300, all out 280)")
	void onlyTheLineThatGains() {
		item(1, 100, 10);
		item(2, 20, 50);
		Promotion offer = freeOnFamily("2+1", 2, 1);
		for (CartItemDTO[] lines : new CartItemDTO[][] { { line(1, 3), line(2, 1) }, { line(2, 1), line(1, 3) } }) {
			CartCalculateResponseDTO cart = assertPaid(210, lines);
			PriceCalculateResponseDTO x = cart.getLineResults().get(lines[0].getItemId() == 1 ? 0 : 1);
			PriceCalculateResponseDTO y = cart.getLineResults().get(lines[0].getItemId() == 1 ? 1 : 0);
			assertEquals(offer.getId(), x.getPromotionId());
			assertEquals(1, x.getFreeQuantity());
			assertEquals("SALES_DISCOUNT", y.getSource());
			assertEquals(50.0, y.getDiscountPercentage());
			assertNull(y.getPromotionId());
		}
		assertEquals(210_000, best(line(1, 3), line(2, 1)));
	}

	@Test
	@DisplayName("Not always the highest percentage: 1 + 1, H at 100 with 50 %, L at 10 with 10 %, N at 100: 109, L alone leaves")
	void notByThePercentage() {
		item(1, 100, 50);
		item(2, 10, 10);
		item(3, 100, null);
		Promotion offer = freeOnGroup("1+1", 1, 1, 1, 2, 3);
		// all in: L is the free piece, 200; H out: 50 + 100; H and L out: 50 + 9 + 100; L out: H or N free, 9 + 100
		CartCalculateResponseDTO cart = assertPaid(109, line(1, 1), line(2, 1), line(3, 1));
		assertEquals(offer.getId(), cart.getLineResults().get(0).getPromotionId());
		assertEquals("SALES_DISCOUNT", cart.getLineResults().get(1).getSource());
		assertPaid(109, line(3, 1), line(2, 1), line(1, 1));
		assertEquals(109_000, best(line(1, 1), line(2, 1), line(3, 1)));
	}

	@Test
	@DisplayName("Two free offers at two levels: X at 40 % x 3 in 2 + 1, Y x 4, 3 + 1 on the famille: 480 in both orders")
	void twoLevelsInAnyOrder() {
		item(1, 100, 40);
		item(2, 100, null);
		Promotion narrow = f.onItem(f.free("2+1", PromotionScope.ITEM, 2, 1), 1);
		offers.add(FreeOfferOracle.Offer.free(0, 2, 1, set(1)));
		Promotion wide = freeOnFamily("3+1", 3, 1);
		// X in 2 + 1: 200 + 300; X in 3 + 1 with Y: 600; X at its 40 %: 180, and Y in 3 + 1: 300
		for (CartItemDTO[] lines : new CartItemDTO[][] { { line(1, 3), line(2, 4) }, { line(2, 4), line(1, 3) } }) {
			CartCalculateResponseDTO cart = assertPaid(480, lines);
			int x = lines[0].getItemId() == 1 ? 0 : 1;
			assertEquals("SALES_DISCOUNT", cart.getLineResults().get(x).getSource());
			assertEquals(wide.getId(), cart.getLineResults().get(1 - x).getPromotionId());
			assertEquals(1, cart.getLineResults().get(1 - x).getFreeQuantity());
		}
		assertTrue(narrow.getId() < wide.getId());
		assertEquals(480_000, best(line(1, 3), line(2, 4)));
	}

	@Test
	@DisplayName("Three free offers one inside the other: the best way for the first costs more in the end; the lines leaving all"
			+ " together is then kept: 262, not 267")
	void neverAboveAllTogether() {
		item(1, 60, 25);
		item(2, 40, 50);
		item(3, 60, 65);
		item(5, 100, 80);
		item(6, 40, null);
		freeOnGroup("GROUP", 2, 2, 1, 2);
		freeOnFamily("FAMILY", 3, 2);
		f.free("ALLFREE", PromotionScope.ALL_ITEMS, 1, 1);
		assertPaid(262, line(2, 3), line(5, 4), line(6, 2), line(3, 2), line(1, 1));
		assertPaid(262, line(1, 1), line(3, 2), line(6, 2), line(5, 4), line(2, 3));
	}

	@Test
	@DisplayName("A tie keeps the most lines on their percentage: 1 + 1, two articles at 100 with 50 % x 2: 200 every way, both leave")
	void tie() {
		item(1, 100, 50);
		item(2, 100, 50);
		freeOnGroup("1+1", 1, 1, 1, 2);
		CartCalculateResponseDTO cart = assertPaid(200, line(1, 2), line(2, 2));
		cart.getLineResults().forEach(r -> assertEquals("SALES_DISCOUNT", r.getSource()));
	}

	@Test
	@DisplayName("The table of before: X at 40 % x 3: 180; at 20 %: 200; X at 60 % x 2 with Y x 3: 120; X at 5 % x 2 with Y: 200")
	void casesOfBefore() throws Exception {
		int[][] cases = { { 40, 3, 0, 180 }, { 20, 3, 0, 200 }, { 60, 2, 3, 120 }, { 5, 2, 1, 200 } };
		for (int[] c : cases) {
			setUp();
			item(1, 100, c[0]);
			item(2, 20, null);
			freeOnGroup("2+1", 2, 1, 1, 2);
			CartItemDTO[] lines = c[2] == 0 ? new CartItemDTO[] { line(1, c[1]) } : new CartItemDTO[] { line(1, c[1]), line(2, c[2]) };
			assertPaid(c[3], lines);
			assertEquals(c[3] * 1000L, best(lines));
		}
	}

	// ─── Drawn carts against the calculator ────────────────────────

	@Test
	@DisplayName("One free offer, up to 6 lines with a discount: 1,000 drawn carts at the lowest total of every way, in any order")
	void oneOfferAtTheBestPrice() throws Exception {
		Random random = new Random(20261223);
		int notAllTogether = 0, notByPercentage = 0, hints = 0;
		for (int n = 0; n < 1000; n++) {
			List<CartItemDTO> drawn = drawOneOffer(random, 4 + n % 3);
			if (drawn.isEmpty()) {
				continue;
			}
			CartItemDTO[] lines = drawn.toArray(new CartItemDTO[0]);
			long best = best(lines);
			CartCalculateResponseDTO cart = assertPaid(best / 1000.0, lines);
			Collections.shuffle(drawn, random);
			assertEquals(best, millimes(paid(cart(drawn.toArray(new CartItemDTO[0])), drawn.toArray(new CartItemDTO[0]))),
					"another order, cart " + n);
			Set<Integer> every = new HashSet<>(FreeOfferOracle.choices(oracle(lines, true), offers));
			long none = FreeOfferOracle.paid(oracle(lines, true), offers, new HashSet<>());
			notAllTogether += best < Math.min(none, FreeOfferOracle.paid(oracle(lines, true), offers, every)) ? 1 : 0;
			notByPercentage += best < byPercentage(lines) ? 1 : 0;
			hints += assertHintsTrue(cart, lines, "cart " + n);
		}
		assertTrue(notAllTogether > 75 && notByPercentage > 10 && hints > 100, notAllTogether + " carts where only some lines leave, "
				+ notByPercentage + " where they are not the highest percentages, " + hints + " hints");
	}

	@Test
	@DisplayName("More than 6 lines with a discount in one offer: they leave by their percentage, the highest first; 100 drawn carts")
	void aboveSixLinesByThePercentage() throws Exception {
		Random random = new Random(20261224);
		int carts = 0, notBest = 0;
		for (int n = 0; n < 6000 && carts < 100; n++) {
			List<CartItemDTO> drawn = drawOneOffer(random, 10);
			CartItemDTO[] lines = drawn.toArray(new CartItemDTO[0]);
			if (FreeOfferOracle.choices(oracle(lines, true), offers).size() <= PromotionCalculationService.EVERY_WAY_LINES) {
				continue;
			}
			carts++;
			long expected = byPercentage(lines);
			CartCalculateResponseDTO cart = assertPaid(expected / 1000.0, lines);
			Collections.shuffle(drawn, random);
			assertEquals(expected, millimes(paid(cart(drawn.toArray(new CartItemDTO[0])), drawn.toArray(new CartItemDTO[0]))),
					"another order, cart " + n);
			assertHintsTrue(cart, lines, "cart " + n);
			notBest += expected > best(lines) ? 1 : 0;
		}
		assertEquals(100, carts);
		// the limit of this rule: some of these carts could pay less another way
		assertTrue(notBest > 0 && notBest * 2 < carts, notBest + " of " + carts + " above the lowest total of every way");
	}

	@Test
	@DisplayName("Several free offers at several levels: 600 drawn carts, the same total in other orders of the lines, never above "
			+ "the offers always winning, never under the lowest total of every way")
	void severalOffersInAnyOrder() throws Exception {
		Random random = new Random(661223);
		int carts = 0, atBest = 0, cheaper = 0;
		for (int n = 0; n < 600; n++) {
			List<CartItemDTO> drawn = drawSeveralOffers(random, 4);
			CartItemDTO[] lines = drawn.toArray(new CartItemDTO[0]);
			if (drawn.isEmpty() || FreeOfferOracle.choices(oracle(lines, true), offers).size() > 14) {
				continue;
			}
			carts++;
			CartCalculateResponseDTO cart = cart(lines);
			long total = millimes(paid(cart, lines));
			assertPaid(total / 1000.0, lines);
			long best = best(lines);
			long before = FreeOfferOracle.alwaysTheOffer(oracle(lines, true), offers);
			assertTrue(total >= best, "under the lowest total, cart " + n);
			assertTrue(total <= before, "above the offers always winning, cart " + n);
			atBest += total == best ? 1 : 0;
			cheaper += total < before ? 1 : 0;
			for (int order = 0; order < 4; order++) {
				if (order == 0) {
					Collections.reverse(drawn);
				} else {
					Collections.shuffle(drawn, random);
				}
				CartItemDTO[] other = drawn.toArray(new CartItemDTO[0]);
				assertEquals(total, millimes(paid(cart(other), other)), "the order of the lines, cart " + n);
			}
		}
		assertTrue(carts > 450 && cheaper > 100 && atBest * 100 >= carts * 95,
				carts + " carts, " + cheaper + " cheaper than with the offers always winning, " + atBest + " at the lowest total");
	}

	@Test
	@DisplayName("ERP discounts only, or no discount: the offers always win, as before; 500 drawn carts against the calculator")
	void nothingChangesWithoutADiscountPerItem() throws Exception {
		Random random = new Random(661224);
		for (int n = 0; n < 500; n++) {
			List<CartItemDTO> drawn = drawSeveralOffers(random, 5);
			CartItemDTO[] lines = drawn.toArray(new CartItemDTO[0]);
			if (drawn.isEmpty()) {
				continue;
			}
			f.itemDiscounts.clear();
			percentages.forEach((id, percentage) -> f.erpDiscount.put(id, percentage.doubleValue()));
			assertPaid(FreeOfferOracle.alwaysTheOffer(oracle(lines, false), offers) / 1000.0, lines);
			f.erpDiscount.clear();
			percentages.clear();
			assertPaid(FreeOfferOracle.alwaysTheOffer(oracle(lines, false), offers) / 1000.0, lines);
		}
	}

	// ─── The limit of the cart ─────────────────────────────────────

	@Test
	@DisplayName("60 lines, 30 discounts all different, 12 free offers one inside the other: priced in a bounded time, never above "
			+ "the offers always winning, the same in the reverse order, the hints true")
	void aCartPastTheLimit() throws Exception {
		List<CartItemDTO> drawn = new ArrayList<>();
		long[] every = new long[60];
		for (int id = 1; id <= 60; id++) {
			item(id, 20 + id % 7 * 15, id % 2 == 0 ? 3 + id : null);
			every[id - 1] = id;
			drawn.add(line(id, 1 + id % 4));
		}
		for (int o = 0; o < 12; o++) {
			if (o < 11) {
				freeOnGroup("G" + o, 2 + o % 3, 1, every).setPriority(100 - o);
			} else {
				f.free("ALL", PromotionScope.ALL_ITEMS, 2 + o % 3, 1);
				offers.add(FreeOfferOracle.Offer.free(8, 2 + o % 3, 1, null));
			}
		}
		CartItemDTO[] lines = drawn.toArray(new CartItemDTO[0]);
		cart(lines);
		long[] times = new long[3];
		CartCalculateResponseDTO cart = null;
		for (int i = 0; i < times.length; i++) {
			long start = System.nanoTime();
			cart = cart(lines);
			times[i] = System.nanoTime() - start;
		}
		Arrays.sort(times);
		// measured: 10 to 25 ms with the lines leaving all together, 80 to 110 ms with the limit (without one: 30 ways at each of the 12 levels)
		assertTrue(times[1] < 1_500_000_000L, "the cart pass took " + times[1] / 1_000_000 + " ms");
		long total = millimes(paid(cart, lines));
		Collections.reverse(drawn);
		CartItemDTO[] reversed = drawn.toArray(new CartItemDTO[0]);
		assertEquals(total, millimes(paid(cart(reversed), reversed)));
		assertHintsTrue(cart, lines, "the cart past the limit");
		// the same percentages as the ERP's: no line leaves an offer
		f.itemDiscounts.clear();
		percentages.forEach((id, percentage) -> f.erpDiscount.put(id, percentage.doubleValue()));
		assertTrue(total <= millimes(paid(cart(lines), lines)), "above the offers always winning");
	}

	// ─── The draws ─────────────────────────────────────────────────

	/** One "buy N, get M" on a group of some of the items, a percentage for all once in two. */
	private List<CartItemDTO> drawOneOffer(Random random, int items) throws Exception {
		setUp();
		int[] priceList = { 20, 40, 60, 100, 150 };
		int n = 1 + random.nextInt(3), m = 1 + random.nextInt(2);
		List<Long> group = new ArrayList<>();
		List<CartItemDTO> lines = new ArrayList<>();
		for (long id = 1; id <= items; id++) {
			item(id, priceList[random.nextInt(priceList.length)], random.nextInt(3) > 0 ? 5 * (1 + random.nextInt(18)) : null);
			if (random.nextInt(4) > 0) {
				group.add(id);
			}
			if (random.nextInt(4) > 0) {
				lines.add(line(id, 1 + random.nextInt(5)));
			}
		}
		freeOnGroup("FREE", n, m, group.stream().mapToLong(Long::longValue).toArray());
		if (random.nextBoolean()) {
			percentForAll(5 * (1 + random.nextInt(10)));
		}
		Collections.shuffle(lines, random);
		return lines;
	}

	/** Free offers on a line, a group, the famille and all the items, each once in two; or a percentage for all. */
	private List<CartItemDTO> drawSeveralOffers(Random random, int items) throws Exception {
		setUp();
		int[] priceList = { 20, 40, 60, 100, 150 };
		for (long id = 1; id <= items; id++) {
			item(id, priceList[random.nextInt(priceList.length)], random.nextInt(3) > 0 ? 5 * (1 + random.nextInt(18)) : null);
		}
		if (random.nextBoolean()) {
			long on = 1 + random.nextInt(items);
			int n = 1 + random.nextInt(3), m = 1 + random.nextInt(2);
			f.onItem(f.free("ROW", PromotionScope.ITEM, n, m), on);
			offers.add(FreeOfferOracle.Offer.free(0, n, m, set(on)));
		}
		if (random.nextBoolean()) {
			int n = 1 + random.nextInt(3), m = 1 + random.nextInt(2);
			List<Long> group = new ArrayList<>();
			for (long id = 1; id <= items; id++) {
				if (random.nextInt(3) > 0) {
					group.add(id);
				}
			}
			freeOnGroup("GROUP", n, m, group.stream().mapToLong(Long::longValue).toArray());
		}
		if (random.nextBoolean()) {
			freeOnFamily("FAMILY", 1 + random.nextInt(3), 1 + random.nextInt(2));
		}
		if (random.nextInt(3) == 0) {
			int n = 1 + random.nextInt(3), m = 1 + random.nextInt(2);
			f.free("ALLFREE", PromotionScope.ALL_ITEMS, n, m);
			offers.add(FreeOfferOracle.Offer.free(8, n, m, null));
		} else if (random.nextBoolean()) {
			percentForAll(5 * (1 + random.nextInt(10)));
		}
		List<CartItemDTO> lines = new ArrayList<>();
		for (long id = 1; id <= items; id++) {
			if (random.nextInt(4) > 0) {
				lines.add(line(id, 1 + random.nextInt(5)));
			}
		}
		Collections.shuffle(lines, random);
		return lines;
	}

	// ─── The calculator's side ─────────────────────────────────────

	private List<FreeOfferOracle.Line> oracle(CartItemDTO[] lines, boolean own) {
		List<FreeOfferOracle.Line> out = new ArrayList<>();
		for (CartItemDTO line : lines) {
			out.add(new FreeOfferOracle.Line(line.getItemId().intValue(), line.getQuantity().intValue(),
					prices.get(line.getItemId()) * 1000L, percentages.get(line.getItemId()), own));
		}
		return out;
	}

	/** The lowest total of every way the lines may leave the free promotions, in millimes. */
	private long best(CartItemDTO... lines) {
		return FreeOfferOracle.best(oracle(lines, true), offers);
	}

	/**
	 * One free offer: the lowest total when its lines with a discount leave by their percentage, the highest first (none, the
	 * highest, the two highest, ... all); at the same percentage the cheapest piece first, then the item.
	 */
	private long byPercentage(CartItemDTO... lines) {
		List<FreeOfferOracle.Line> cart = oracle(lines, true);
		List<Integer> choices = new ArrayList<>(FreeOfferOracle.choices(cart, offers));
		choices.sort(Comparator.comparingInt((Integer c) -> -cart.get(c / 100).percentage)
				.thenComparingLong(c -> cart.get(c / 100).price).thenComparingInt(c -> cart.get(c / 100).item));
		long lowest = FreeOfferOracle.paid(cart, offers, new HashSet<>());
		for (int i = 1; i <= choices.size(); i++) {
			lowest = Math.min(lowest, FreeOfferOracle.paid(cart, offers, new HashSet<>(choices.subList(0, i))));
		}
		return lowest;
	}

	private static Set<Integer> set(long... ids) {
		Set<Integer> set = new HashSet<>();
		for (long id : ids) {
			set.add((int) id);
		}
		return set;
	}

	// ─── Helpers ───────────────────────────────────────────────────

	private void item(long id, int priceWithVat, Integer percentage) {
		f.item(id, family, priceWithVat / 1.19);
		prices.put(id, priceWithVat);
		if (percentage != null) {
			f.itemDiscount("I" + id, percentage);
			percentages.put(id, percentage);
		}
	}

	private Promotion freeOnGroup(String code, int n, int m, long... ids) {
		offers.add(FreeOfferOracle.Offer.free(2, n, m, set(ids)));
		return f.onGroup(f.free(code, PromotionScope.ITEM_GROUP, n, m), ids);
	}

	private Promotion freeOnFamily(String code, int n, int m) {
		offers.add(FreeOfferOracle.Offer.free(5, n, m, null));
		return f.onFamily(f.free(code, PromotionScope.ITEM_FAMILY, n, m), family);
	}

	private void percentForAll(int percentage) {
		f.percent("ALL", PromotionScope.ALL_ITEMS, percentage);
		offers.add(FreeOfferOracle.Offer.percent(8, percentage));
	}

	private CartItemDTO line(long id, int quantity) {
		return new CartItemDTO(id, BigDecimal.valueOf(quantity), f.items.get(id).getUnitPrice());
	}

	private CartCalculateResponseDTO cart(CartItemDTO... lines) {
		return f.engine.calculateCartPromotion(1.0, Arrays.asList(lines), codes(), null, null, null);
	}

	private double paid(CartCalculateResponseDTO cart, CartItemDTO... lines) {
		double total = 0;
		for (int i = 0; i < lines.length; i++) {
			total += Quantities.roundAmount(PromotionCalculationService.paidTtc(cart.getLineResults().get(i),
					f.items.get(lines[i].getItemId()), lines[i].getQuantity()));
		}
		return Quantities.roundAmount(total);
	}

	private static long millimes(double amount) {
		return Math.round(amount * 1000);
	}

	/** What the cart pays, by the cart pass; and each line priced with the cart around it gives the same answer. */
	private CartCalculateResponseDTO assertPaid(double expected, CartItemDTO... lines) {
		CartCalculateResponseDTO cart = cart(lines);
		assertEquals(millimes(expected), millimes(paid(cart, lines)));
		for (int i = 0; i < lines.length; i++) {
			PriceCalculateResponseDTO one = f.engine.calculateItemPrice(lines[i].getItemId(), lines[i].getQuantity(), null, codes(),
					Arrays.asList(lines), null, null);
			one.setAcrossLines(Boolean.TRUE.equals(one.getAcrossLines())); // a line alone does not say it
			PriceCalculateResponseDTO inCart = cart.getLineResults().get(i);
			inCart.setAcrossLines(Boolean.TRUE.equals(inCart.getAcrossLines()));
			assertEquals(inCart, one, "line " + i + " priced by itself and in the cart pass");
		}
		return cart;
	}

	/** Every hint "one more piece is free" of the cart: the pieces added, the promotion gives more free pieces. The hints seen. */
	private int assertHintsTrue(CartCalculateResponseDTO cart, CartItemDTO[] lines, String name) {
		int hints = 0;
		for (int i = 0; i < lines.length; i++) {
			PriceCalculateResponseDTO result = cart.getLineResults().get(i);
			int missing = result.getFreeQuantityAvailable() == null ? 0 : result.getFreeQuantityAvailable();
			if (missing > 0) {
				hints++;
				CartItemDTO[] scanned = lines.clone();
				scanned[i] = line(lines[i].getItemId(), lines[i].getQuantity().intValue() + missing);
				Long of = result.getFreePromotionId();
				assertTrue(freePieces(cart(scanned), of) > freePieces(cart, of), "the hinted piece is free, " + name + " line " + i);
			}
		}
		return hints;
	}

	private static int freePieces(CartCalculateResponseDTO cart, Long promotionId) {
		return cart.getLineResults().stream().filter(r -> promotionId.equals(r.getPromotionId()) && r.getFreeQuantity() != null)
				.mapToInt(PriceCalculateResponseDTO::getFreeQuantity).sum();
	}
}
