package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.dto.PromotionOfItemDTO;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.utils.LineDiscounts;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;

/**
 * 3.12.0 (ZEN, topic 2, step 3): between a percentage, an amount and an extra of the same level and priority, the line pays the
 * lowest amount, then the smallest id; the price asked at the scan is already the cart pass's. Items 1 and 2 at 100, no VAT.
 */
class PromotionTieTest {

	private static final LocalDate TODAY = LocalDate.now();

	private final ItemFamily family = PromotionEngineFixture.family(1, "F1");
	private PromotionEngineFixture f;

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
		f.item(1, family, 100).setDefaultVAT(0);
		f.item(2, family, 100).setDefaultVAT(0);
	}

	// ─── What the customer pays, from the scan and from the cart pass ───

	private static CartItemDTO line(long id, int quantity) {
		return new CartItemDTO(id, BigDecimal.valueOf(quantity), null);
	}

	private double cart(CartItemDTO... lines) {
		return TillPays.cart(f, f.engine.calculateCartPromotion(1000.0, Arrays.asList(lines), codes(), null), lines);
	}

	/** The line's price from the price call: alone, or in the cart of the other lines. */
	private PriceCalculateResponseDTO scan(CartItemDTO line, CartItemDTO... others) {
		List<CartItemDTO> cart = new ArrayList<>(Arrays.asList(others));
		cart.add(line);
		return f.engine.calculateItemPrice(line.getItemId(), line.getQuantity(), null, codes(), others.length == 0 ? null : cart);
	}

	private double pays(CartItemDTO line, PriceCalculateResponseDTO r) {
		int free = r.getFreeQuantity() != null ? r.getFreeQuantity() : 0;
		double gross = Quantities.lineAmount(r.getUnitPrice() * (1 + f.items.get(line.getItemId()).getDefaultVAT() / 100.0),
				line.getQuantity().subtract(BigDecimal.valueOf(free)));
		return Quantities.roundAmount(gross - LineDiscounts.money(gross, r.getDiscountPercentage(), r.getDiscountAmount()));
	}

	/** One line of item 1: this amount and this promotion, from the scan and from the cart, in whatever order they are read. */
	private void assertPays(double total, Promotion by, int quantity) {
		for (int order = 0; order < 2; order++) {
			PriceCalculateResponseDTO scan = scan(line(1, quantity));
			assertEquals(total, pays(line(1, quantity), scan), "the scan, x " + quantity);
			assertEquals(by.getCode(), scan.getPromotionCode(), "x " + quantity);
			assertEquals(total, cart(line(1, quantity)), "the cart, x " + quantity);
			Collections.reverse(f.promotions);
		}
	}

	private Promotion percent(double value) {
		return f.onFamily(f.percent("P" + value, PromotionScope.ITEM_FAMILY, value), family);
	}

	private Promotion fixed(double value) {
		return f.onFamily(f.fixed("F" + value, PromotionScope.ITEM_FAMILY, value), family);
	}

	private static Promotion extra(Promotion p, double percentage) {
		p.setExtraDiscountPercentage(percentage);
		p.setExtraStartDate(TODAY);
		p.setExtraEndDate(TODAY);
		return p;
	}

	// ─── The cases of the need ───

	@Test
	@DisplayName("\"10 %\" and \"30 off\": 1 piece 70, 2 pieces 170, 3 pieces 270 (equal: the smallest id), 4 pieces on one line 360")
	void percentageAndAmount() {
		Promotion ten = percent(10);
		Promotion thirty = fixed(30);
		assertPays(70, thirty, 1);
		assertPays(170, thirty, 2);
		assertPays(270, ten, 3);
		assertPays(360, ten, 4);
		f.promotions.clear();
		thirty = fixed(30);
		percent(10);
		assertPays(270, thirty, 3);
	}

	@Test
	@DisplayName("\"40 % then 50 %\" 30 against \"50 %\" 50; the extra counts only on its days")
	void extraCounts() {
		Promotion forty = extra(percent(40), 50);
		Promotion fifty = percent(50);
		assertPays(30, forty, 1);
		assertPays(120, forty, 4);
		forty.setExtraStartDate(TODAY.plusDays(1));
		forty.setExtraEndDate(TODAY.plusDays(1));
		assertPays(50, fifty, 1);
	}

	@Test
	@DisplayName("An amount with an extra: \"30 off then 20 %\" 56 for 1, 136 for 2; \"35 %\" 65 and 130")
	void amountWithExtra() {
		Promotion amount = extra(fixed(30), 20);
		Promotion percentage = percent(35);
		assertPays(56, amount, 1);
		assertPays(130, percentage, 2);
	}

	@Test
	@DisplayName("The priority first, then the more precise level, whatever the customer pays")
	void priorityAndLevelFirst() {
		Promotion ten = percent(10);
		Promotion thirty = fixed(30);
		ten.setPriority(1);
		assertPays(90, ten, 1);
		ten.setPriority(0);
		assertPays(70, thirty, 1);
		Promotion five = f.onItem(f.percent("P5", PromotionScope.ITEM, 5), 1);
		assertPays(95, five, 1);
	}

	@Test
	@DisplayName("An amount above the price takes the price, as 100 %: equal, the smallest id")
	void wholePrice() {
		Promotion all = percent(100);
		fixed(150);
		assertPays(0, all, 1);
	}

	@Test
	@DisplayName("\"From 3 pieces\" counted across the lines: \"30 off\" joins \"10 %\" on each line, in both orders of the lines")
	void acrossLines() {
		percent(10);
		fixed(30).setMinimumQuantity(3);
		assertEquals(180.0, cart(line(1, 1), line(2, 1)));
		assertEquals(240.0, cart(line(1, 1), line(2, 2))); // 70 + 170
		assertEquals(240.0, cart(line(2, 2), line(1, 1)));
		assertEquals(70.0, pays(line(1, 1), scan(line(1, 1), line(2, 2))), "already at the scan");
		assertEquals(170.0, pays(line(2, 2), scan(line(2, 2), line(1, 1))));
	}

	// ─── Free pieces of the same level and priority (step 4) ───

	@Test
	@DisplayName("Free pieces of the same priority: what the cart pays decides, 100 here; a lower priority never")
	void freePieces() {
		Promotion offer = f.onFamily(f.free("1+1", PromotionScope.ITEM_FAMILY, 1, 1), family);
		percent(10);
		Promotion thirty = fixed(30);
		assertPays(100, offer, 2);
		assertPays(70, thirty, 1);
		thirty.setPriority(1);
		assertPays(170, thirty, 2);
		thirty.setPriority(0);
		offer.setPriority(1);
		assertPays(100, offer, 2);
		thirty.setDiscountAmount(150.0); // never for a lower priority
		assertPays(100, offer, 2);
	}

	private Promotion freeOffer(int n, int m) {
		return f.onFamily(f.free(n + "+" + m, PromotionScope.ITEM_FAMILY, n, m), family);
	}

	/** The cart pays this in both orders of the lines and of the promotions, and each line says the same when priced in it. */
	private void assertCart(double total, CartItemDTO... lines) {
		List<CartItemDTO> list = new ArrayList<>(Arrays.asList(lines));
		for (int order = 0; order < 4; order++) {
			CartItemDTO[] cart = list.toArray(new CartItemDTO[0]);
			assertEquals(total, cart(cart), "order " + order);
			double scans = 0;
			for (CartItemDTO one : cart) {
				PriceCalculateResponseDTO r = f.engine.calculateItemPrice(one.getItemId(), one.getQuantity(), null, codes(), list);
				scans += pays(one, r);
			}
			assertEquals(total, Quantities.roundAmount(scans), "the price calls, order " + order);
			Collections.reverse(order % 2 == 0 ? list : f.promotions);
		}
	}

	@Test
	@DisplayName("3 at 100, 2 + 1 and 10 % equal: 200; 2 pieces: 180; 10 % on the item, 2 + 1 on its famille: 270")
	void offerAndPercentage() {
		Promotion offer = freeOffer(2, 1);
		Promotion ten = percent(10);
		assertPays(200, offer, 3);
		assertPays(180, ten, 2);
		ten.setDiscountPercentage(40.0);
		assertPays(180, ten, 3);
		f.promotions.remove(ten);
		Promotion item = f.onItem(f.percent("I10", PromotionScope.ITEM, 10), 1);
		assertPays(270, item, 3);
	}

	@Test
	@DisplayName("1 + 1 and 30 % equal, 100 + 100 + 20: 114, the small line leaves alone; a line never leaves for a wider 30 %: 120")
	void lineByLine() {
		f.item(2, family, 20).setDefaultVAT(0);
		f.item(3, family, 100).setDefaultVAT(0);
		freeOffer(1, 1);
		Promotion thirty = percent(30);
		assertCart(114, line(1, 1), line(3, 1), line(2, 1));
		assertCart(114, line(1, 2), line(2, 1));
		CartCalculateResponseDTO cart = f.engine.calculateCartPromotion(1000.0, Arrays.asList(line(1, 2), line(2, 1)), codes(), null);
		assertEquals(1, cart.getLineResults().get(0).getFreeQuantity());
		assertEquals(thirty.getId(), cart.getLineResults().get(1).getPromotionId());
		f.promotions.remove(thirty);
		f.percent("ALL", PromotionScope.ALL_ITEMS, 30);
		assertCart(200, line(1, 1), line(3, 1), line(2, 1)); // 20 free
	}

	@Test
	@DisplayName("Two equal free offers, 2 + 1 and 3 + 2: 3 pieces 200, 5 pieces 300, 6 pieces 400: the one that pays less")
	void twoFreeOffers() {
		Promotion two = freeOffer(2, 1);
		Promotion three = freeOffer(3, 2);
		assertPays(200, two, 3);
		assertPays(300, three, 5);
		assertPays(400, two, 6); // equal: the smallest id
	}

	@Test
	@DisplayName("Its own 60 % out of 1 + 1: X x 2, Y x 1: 140 (one X free, Y at 40); X x 1, Y x 1: 100, Y is the piece paid")
	void ownDiscountOutOfTheOffer() {
		freeOffer(1, 1);
		f.itemDiscount("I2", 60);
		assertCart(100, line(1, 1), line(2, 1));
		assertCart(140, line(1, 2), line(2, 1));
	}

	@Test
	@DisplayName("At an ERP discount as any line: \"2+1\" and 10 % equal, 3 pieces: 200; 40 %: 180. Never out of the offer for its ERP 50 % alone")
	void erpLine() {
		Promotion offer = freeOffer(2, 1);
		Promotion ten = percent(10);
		f.erpDiscount.put(1L, 5.0);
		assertPays(200, offer, 3);
		ten.setDiscountPercentage(40.0);
		assertPays(180, ten, 3);
		f.promotions.remove(ten);
		assertPays(200, offer, 3);
		f.erpDiscount.put(1L, 50.0);
		assertPays(200, offer, 3);
	}

	@Test
	@DisplayName("A piece at another discount is never one paid for the offer: 1 + 1 and 10 % equal, X and Y (ERP 5 %): 100, never 90; 2 X, 1 Y: 190")
	void aPiecePaidHasNoOtherDiscount() {
		Promotion offer = freeOffer(1, 1);
		percent(10);
		f.erpDiscount.put(2L, 5.0);
		assertCart(100, line(1, 1), line(2, 1));
		assertCart(190, line(1, 2), line(2, 1)); // the two X: one free
		assertEquals(offer.getId(), scan(line(1, 2), line(2, 1)).getPromotionId());
	}

	// ─── What does not change ───

	@Test
	@DisplayName("Against an ERP discount: the best of the two promotions, then as before; without a tie, the answer of before")
	void erpDiscount() {
		Promotion ten = percent(10);
		f.erpDiscount.put(1L, 15.0);
		assertEquals(85.0, cart(line(1, 1)));
		assertEquals("SALES_DISCOUNT", scan(line(1, 1)).getSource());
		Promotion thirty = fixed(30);
		assertPays(70, thirty, 1);
		assertEquals(340.0, cart(line(1, 4)), "the ERP's 15 % on 4 pieces: more than 10 % and than 30");
		assertEquals("SALES_DISCOUNT", scan(line(1, 4)).getSource());
		thirty.setPriority(-1);
		assertEquals(85.0, cart(line(1, 1)), ten.getCode() + " alone at its priority");
	}

	@Test
	@DisplayName("Against the item's own discount: 25 % keeps 4 pieces (300), \"30 off\" takes 1 piece (70)")
	void ownDiscount() {
		percent(10);
		fixed(30);
		f.itemDiscount("I1", 25);
		assertEquals(70.0, cart(line(1, 1)));
		assertEquals(300.0, cart(line(1, 4)));
		assertEquals(70.0, pays(line(1, 1), scan(line(1, 1))));
	}

	@Test
	@DisplayName("A free piece of a \"buy A, get B\" on the line: the choice on the pieces paid (3 pieces, 1 free: 50 off, not 20 %)")
	void paidPieces() {
		Item a = f.item(3, PromotionEngineFixture.family(2, "F2"), 40);
		a.setDefaultVAT(0);
		Promotion cross = f.onItem(f.free("A->B", PromotionScope.ITEM, 1, 1), 3);
		cross.setGetItem(f.items.get(1L));
		percent(20);
		fixed(50);
		assertEquals(190.0, cart(line(3, 1), line(1, 3))); // 40 + 200 - 50; 20 % of the 3 pieces would be 60
		assertEquals(190.0, cart(line(1, 3), line(3, 1)));
	}

	@Test
	@DisplayName("The explanation: the one that takes less is SMALLER_DISCOUNT, beaten by the other")
	void explained() {
		Promotion ten = percent(10);
		Promotion thirty = fixed(30);
		assertBeaten(ten, thirty, 1);
		assertBeaten(thirty, ten, 4);
	}

	private void assertBeaten(Promotion loser, Promotion winner, int quantity) {
		PromotionOfItemDTO row = f.engine.explainItemPromotions(1L, BigDecimal.valueOf(quantity), null, codes(), null, null, null)
				.getPromotions().stream().filter(r -> r.getPromotionId().equals(loser.getId())).findFirst().get();
		assertEquals("SMALLER_DISCOUNT", row.getReason());
		assertEquals(winner.getId(), row.getBeatenById());
	}

	@Test
	@DisplayName("Nothing more is read for a tie, at the scan nor in the cart")
	void noQuery() {
		percent(10);
		CartItemDTO[] two = { line(1, 1), line(2, 4) };
		scan(line(1, 1), line(2, 4));
		cart(two);
		Map<String, Integer> without = new HashMap<>(f.calls);
		fixed(30);
		extra(percent(8), 10);
		f.calls.clear();
		scan(line(1, 1), line(2, 4));
		cart(two);
		assertEquals(without, f.calls);
	}

	// ─── Drawn carts against a simple rule written apart ───

	@Test
	@DisplayName("2,000 drawn carts: each line pays the lowest amount of its level's highest priority, at the scan as in the cart, in"
			+ " whatever order of the lines and of the promotions")
	void drawn() throws Exception {
		Random random = new Random(3123);
		int ties = 0;
		for (int n = 0; n < 2000; n++) {
			setUp();
			List<CartItemDTO> lines = new ArrayList<>();
			for (long id = 1; id <= 4; id++) {
				f.item(id, family, new double[] { 19.899, 40, 100, 129.412 }[random.nextInt(4)])
						.setDefaultVAT(new int[] { 0, 7, 19 }[random.nextInt(3)]);
				lines.add(line(id, 1 + random.nextInt(5)));
			}
			for (int p = 2 + random.nextInt(5); p > 0; p--) {
				draw(random);
			}
			double scanned = 0;
			for (CartItemDTO line : lines) {
				List<Promotion> best = candidates(line, lines);
				ties += best.size() > 1 ? 1 : 0;
				List<CartItemDTO> others = new ArrayList<>(lines);
				others.remove(line);
				double scan = pays(line, scan(line, others.toArray(new CartItemDTO[0])));
				assertEquals(lowest(line, best), scan, 0.0011, "scan " + n + " " + line);
				scanned += scan;
			}
			for (int order = 0; order < 3; order++) {
				assertEquals(scanned, cart(lines.toArray(new CartItemDTO[0])), 0.0001, "cart " + n);
				Collections.shuffle(lines, random);
				Collections.shuffle(f.promotions, random);
			}
		}
		assertTrue(ties > 2000, ties + " lines with a tie");
	}

	private void draw(Random random) {
		boolean onItem = random.nextInt(3) == 0;
		PromotionScope scope = onItem ? PromotionScope.ITEM : PromotionScope.ITEM_FAMILY;
		Promotion p = random.nextBoolean() ? f.percent("P" + f.promotions.size(), scope, 5 * (1 + random.nextInt(12)))
				: f.fixed("F" + f.promotions.size(), scope, 7.5 * (1 + random.nextInt(12)));
		if (onItem) {
			f.onItem(p, 1 + random.nextInt(4));
		} else {
			f.onFamily(p, family);
		}
		if (random.nextInt(3) == 0) {
			extra(p, 10 * (1 + random.nextInt(5)));
		}
		if (random.nextInt(3) == 0) {
			p.setPromotionType(PromotionType.QUANTITY_PROMOTION);
			p.setMinimumQuantity(2 + random.nextInt(8));
		}
		p.setPriority(random.nextInt(4) == 0 ? 1 : 0);
	}

	/** The article's promotions, else the family's: its pieces are those of the lines no promotion of their article takes. */
	private List<Promotion> candidates(CartItemDTO line, List<CartItemDTO> cart) {
		List<Promotion> ofItem = ofItem(line);
		int left = cart.stream().filter(l -> ofItem(l).isEmpty()).mapToInt(l -> l.getQuantity().intValue()).sum();
		return !ofItem.isEmpty() ? ofItem : highest(p -> p.getItemFamily() != null, left);
	}

	private List<Promotion> ofItem(CartItemDTO line) {
		return highest(p -> p.getItem() != null && p.getItem().getId().equals(line.getItemId()), line.getQuantity().intValue());
	}

	/** Those that reach their quantity, of the highest priority. */
	private List<Promotion> highest(Predicate<Promotion> here, int pieces) {
		List<Promotion> reached = f.promotions.stream().filter(here)
				.filter(p -> p.getMinimumQuantity() == null || pieces >= p.getMinimumQuantity()).collect(Collectors.toList());
		int priority = reached.stream().mapToInt(Promotion::getPriority).max().orElse(0);
		return reached.stream().filter(p -> p.getPriority() == priority).collect(Collectors.toList());
	}

	private double lowest(CartItemDTO line, List<Promotion> promotions) {
		Item item = f.items.get(line.getItemId());
		double price = item.getUnitPrice() * (100 + item.getDefaultVAT()) / 100 * line.getQuantity().intValue();
		double lowest = price;
		for (Promotion p : promotions) {
			double left = p.getBenefitType() == PromotionBenefitType.PERCENTAGE_DISCOUNT ? price * (100 - p.getDiscountPercentage()) / 100
					: Math.max(0, price - p.getDiscountAmount());
			lowest = Math.min(lowest, p.getExtraDiscountPercentage() == null ? left : left * (100 - p.getExtraDiscountPercentage()) / 100);
		}
		return Quantities.roundAmount(lowest);
	}

	@Test
	@DisplayName("No promotion, or one alone: the answer of before")
	void alone() {
		assertNull(scan(line(1, 1)).getPromotionId());
		assertPays(90, percent(10), 1);
	}
}
