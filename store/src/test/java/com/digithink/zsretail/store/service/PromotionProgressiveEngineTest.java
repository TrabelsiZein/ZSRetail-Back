package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionAfterLast;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;

/**
 * 3.12.0, topic 3, B (docs/modules/promotion.md, "The progressive promotion"): the engine with a progressive promotion. The
 * four amounts of the request (244, 320, 293, 268), whatever the order of the lines and the way the pieces are split in
 * lines; what a line answers; below the first step; "buy 2, the 3rd at -20 %"; a line that leaves for its own or the ERP
 * discount, or the member's price, when the cart then pays less (never on a tie); against a "buy N, get M free" of its
 * level; the levels. Prices VAT included (19 %): item 1 is 100, 2 is 80, 3 is 60, 4 is 50, 5 is 40.
 */
class PromotionProgressiveEngineTest {

	private static final String STEPS = "2:10;3:30;4:40";
	private static final long MEMBER = 1;
	private static final double[] PRICES = { 100, 80, 60, 50, 40 };

	private PromotionEngineFixture f;

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
		for (int i = 0; i < PRICES.length; i++) {
			f.item(i + 1, null, PRICES[i] / 1.19);
		}
		LoyaltyMember member = new LoyaltyMember();
		member.setId(MEMBER);
		member.setActive(true);
		f.inject("memberPromotions", new MemberPromotions(id -> id == MEMBER ? member : null, LoyaltyProgram::new, () -> true));
	}

	// ─── The four amounts ──────────────────────────────────────────

	@Test
	@DisplayName("100 + 80 + 60 + 50 with 2:10, 3:30, 4:40: 244, the highest percentage to the cheapest piece")
	void fourItems() {
		f.progressive("PROG", PromotionScope.ALL_ITEMS, STEPS, PromotionAfterLast.NEW_CYCLE);
		CartItemDTO[] lines = { line(1, 1), line(2, 1), line(3, 1), line(4, 1) };
		CartCalculateResponseDTO cart = cart(null, lines);
		assertEquals(244.0, f.paid(cart, lines), 1e-9);
		assertEquals(Arrays.asList(100.0, 72.0, 42.0, 30.0), paidByLine(cart, lines));
		everyOrder(244.0, lines);
	}

	@Test
	@DisplayName("4 x 100 on one line: 320 (100 + 90 + 70 + 60)")
	void onePiecePrice() {
		f.progressive("PROG", PromotionScope.ALL_ITEMS, STEPS, PromotionAfterLast.NEW_CYCLE);
		assertEquals(320.0, f.paid(cart(null, line(1, 4)), line(1, 4)), 1e-9);
		assertEquals(320.0, paidAlone(1, 4), 1e-9, "the price call of the line");
	}

	@Test
	@DisplayName("The pieces of an item on several lines (two sellers) are counted together: 4 x 100 and an 80 pay 408 however the"
			+ " four are split")
	void oneItemOnSeveralLines() {
		f.progressive("PROG", PromotionScope.ALL_ITEMS, STEPS, PromotionAfterLast.NEW_CYCLE);
		// five pieces, a cycle and one: 40 % for the 80, 30 % and 10 % for two of the 100: 48 + 70 + 90 + 100 + 100
		everyOrder(408.0, line(1, 4), line(2, 1));
		everyOrder(408.0, line(1, 2), line(1, 2), line(2, 1));
		everyOrder(408.0, line(1, 3), line(1, 1), line(2, 1));
		everyOrder(408.0, line(1, 1), line(1, 1), line(1, 1), line(1, 1), line(2, 1));
	}

	@Test
	@DisplayName("A rule of before, kept: a cart that holds one item only prices each of its lines alone, for this promotion as"
			+ " for \"buy N, get M free\": 2 + 2 pieces of one item and nothing else pay 190 + 190, not 320")
	void oneItemAloneInTheCart() {
		f.progressive("PROG", PromotionScope.ALL_ITEMS, STEPS, PromotionAfterLast.NEW_CYCLE);
		assertEquals(380.0, f.paid(cart(null, line(1, 2), line(1, 2)), line(1, 2), line(1, 2)), 1e-9);
		f.promotions.clear();
		f.free("2+1", PromotionScope.ALL_ITEMS, 2, 1);
		assertEquals(300.0, f.paid(cart(null, line(1, 2), line(1, 1)), line(1, 2), line(1, 1)), 1e-9, "no free piece either");
		assertEquals(200.0, f.paid(cart(null, line(1, 3)), line(1, 3)), 1e-9);
	}

	@Test
	@DisplayName("100 + 80 + 60 + 50 + 40: a new cycle after the 4th piece: 293; the last percentage kept: 268")
	void afterTheLastPiece() {
		Promotion p = f.progressive("PROG", PromotionScope.ALL_ITEMS, STEPS, PromotionAfterLast.NEW_CYCLE);
		CartItemDTO[] lines = { line(1, 1), line(2, 1), line(3, 1), line(4, 1), line(5, 1) };
		everyOrder(293.0, lines);
		assertEquals(Arrays.asList(100.0, 80.0, 54.0, 35.0, 24.0), paidByLine(cart(null, lines), lines));
		p.setProgressiveAfterLast(PromotionAfterLast.KEEP_LAST);
		everyOrder(268.0, lines);
		assertEquals(Arrays.asList(100.0, 72.0, 42.0, 30.0, 24.0), paidByLine(cart(null, lines), lines));
	}

	// ─── What a line answers ───────────────────────────────────────

	@Test
	@DisplayName("A line: one amount VAT included, no percentage, its pieces by percentage, the promotion; a piece at 0 %: the"
			+ " promotion and no amount; the line alone (the price call) as in a cart of one line")
	void answer() {
		Promotion p = f.progressive("PROG", PromotionScope.ALL_ITEMS, STEPS, PromotionAfterLast.NEW_CYCLE);
		p.setName("Remise progressive");
		for (PriceCalculateResponseDTO line : Arrays.asList(cart(null, line(1, 4)).getLineResults().get(0),
				f.engine.calculateItemPrice(1L, BigDecimal.valueOf(4), null, codes(), null, null, null))) {
			assertEquals(80.0, line.getDiscountAmount(), 1e-9);
			assertNull(line.getDiscountPercentage());
			assertEquals("40.0x1 30.0x1 10.0x1 0.0x1", stepsOf(line));
			assertEquals(p.getId(), line.getPromotionId());
			assertEquals("Remise progressive", line.getPromotionName());
			assertEquals("PROG", line.getPromotionCode());
			assertEquals("QUANTITY_PROMOTION", line.getPromotionType());
			assertEquals("PROMOTION", line.getSource());
			assertNull(line.getFreeQuantity());
			assertNull(line.getFreeQuantityAvailable());
			assertNull(line.getPromotionExtraPercentage());
		}
		CartCalculateResponseDTO cart = cart(null, line(1, 1), line(2, 5));
		PriceCalculateResponseDTO dearest = cart.getLineResults().get(0);
		assertNull(dearest.getDiscountAmount());
		assertEquals("0.0x1", stepsOf(dearest));
		assertEquals(p.getId(), dearest.getPromotionId());
		assertEquals("PROMOTION", dearest.getSource());
		// six pieces, a cycle and two: 40, 30, 10, 10, 0, 0: the five at 80 take 40 + 30 + 10 + 10 + 0
		assertEquals("40.0x1 30.0x1 10.0x2 0.0x1", stepsOf(cart.getLineResults().get(1)));
		assertEquals(72.0, cart.getLineResults().get(1).getDiscountAmount(), 1e-9);
	}

	@Test
	@DisplayName("Prices with millimes: each piece's amount to the millime, then their sum: one line of two pieces is two lines"
			+ " of one")
	void millimes() {
		f.item(6, null, 23.681 / 1.19);
		f.progressive("PROG", PromotionScope.ALL_ITEMS, "2:33.33;3:15", PromotionAfterLast.KEEP_LAST);
		// 23.681 x 33.33 % = 7.893 (7.8928...), x 15 % = 3.552 (3.55215)
		assertEquals(11.445, cart(null, line(6, 3)).getLineResults().get(0).getDiscountAmount(), 1e-9);
		// with a piece at 100 (the dearest: 0 %), the three others take 33.33 %, 15 % and 15 %: 7.893 + 3.552 + 3.552
		assertEquals(14.997, cart(null, line(6, 3), line(1, 1)).getLineResults().get(0).getDiscountAmount(), 1e-9);
		CartItemDTO[] split = { line(6, 1), line(6, 1), line(1, 1), line(6, 1) };
		assertEquals(Quantities3.round(3 * 23.681 + 100 - 14.997), f.paid(cart(null, split), split), 1e-9);
	}

	// ─── When it takes a line ──────────────────────────────────────

	@Test
	@DisplayName("Below the first step: the line is not taken, no hint; a lower level's promotion prices it")
	void belowTheFirstStep() {
		f.progressive("PROG", PromotionScope.ITEM, STEPS, PromotionAfterLast.NEW_CYCLE).setItem(f.items.get(1L));
		PriceCalculateResponseDTO alone = cart(null, line(1, 1)).getLineResults().get(0);
		assertNull(alone.getPromotionId());
		assertNull(alone.getPromotionSteps());
		assertNull(alone.getFreeQuantityAvailable());
		assertNull(alone.getFreePromotionId());
		Promotion all = f.percent("ALL5", PromotionScope.ALL_ITEMS, 5);
		assertEquals(all.getId(), cart(null, line(1, 1)).getLineResults().get(0).getPromotionId());
		assertEquals(190.0, f.paid(cart(null, line(1, 2)), line(1, 2)), 1e-9, "from two pieces the progressive one, its level first");
	}

	@Test
	@DisplayName("\"Buy 2, the 3rd at -20 %\" is 2:0, 3:20: two pieces are not taken, three pay 280, four 380, six 560")
	void thirdPieceOnly() {
		Promotion p = f.progressive("THIRD", PromotionScope.ALL_ITEMS, "2:0;3:20", PromotionAfterLast.NEW_CYCLE);
		assertEquals(3, p.getMinimumQuantity().intValue());
		assertNull(cart(null, line(1, 2)).getLineResults().get(0).getPromotionId());
		assertEquals(280.0, f.paid(cart(null, line(1, 3)), line(1, 3)), 1e-9);
		assertEquals(380.0, f.paid(cart(null, line(1, 4)), line(1, 4)), 1e-9);
		assertEquals(560.0, f.paid(cart(null, line(1, 6)), line(1, 6)), 1e-9);
		everyOrder(100 + 80 + 60 * 0.8, line(1, 1), line(2, 1), line(3, 1));
	}

	@Test
	@DisplayName("A quantity with decimals is never taken; steps that cannot be read: the promotion is never applied")
	void neverTaken() {
		Promotion p = f.progressive("PROG", PromotionScope.ALL_ITEMS, STEPS, PromotionAfterLast.NEW_CYCLE);
		CartItemDTO bulk = new CartItemDTO(1L, new BigDecimal("2.5"), 100 / 1.19);
		assertNull(cart(null, bulk).getLineResults().get(0).getPromotionId());
		p.setProgressiveSteps("2:10;4:40");
		assertNull(cart(null, line(1, 4)).getLineResults().get(0).getPromotionId());
		p.setProgressiveSteps(null);
		assertNull(cart(null, line(1, 4)).getLineResults().get(0).getPromotionId());
	}

	@Test
	@DisplayName("The levels: a line with a promotion of a more precise level is not counted; the others are")
	void levels() {
		f.progressive("PROG", PromotionScope.ALL_ITEMS, STEPS, PromotionAfterLast.NEW_CYCLE);
		Promotion item = f.onItem(f.percent("ITEM5", PromotionScope.ITEM, 5), 4);
		CartItemDTO[] lines = { line(1, 1), line(2, 1), line(3, 1), line(4, 1) };
		CartCalculateResponseDTO cart = cart(null, lines);
		assertEquals(item.getId(), cart.getLineResults().get(3).getPromotionId());
		// three pieces counted: 60 at 30 %, 80 at 10 %, 100 at 0 %; the 50 at its own 5 %
		assertEquals(Arrays.asList(100.0, 72.0, 42.0, 47.5), paidByLine(cart, lines));
	}

	// ─── The line leaves when the cart then pays less ──────────────

	@Test
	@DisplayName("The ERP discount: 2 x 100 with 2:10 pay 190; an ERP discount of 30 % pays 140: the line leaves; of 3 %: 194, it"
			+ " stays; of 5 %: the same 190, it stays")
	void erpDiscount() {
		Promotion p = f.progressive("PROG", PromotionScope.ALL_ITEMS, "2:10", PromotionAfterLast.NEW_CYCLE);
		f.erpDiscount.put(1L, 30.0);
		PriceCalculateResponseDTO line = cart(null, line(1, 2)).getLineResults().get(0);
		assertEquals(140.0, f.paid(cart(null, line(1, 2)), line(1, 2)), 1e-9);
		assertEquals("SALES_DISCOUNT", line.getSource());
		assertEquals(30.0, line.getDiscountPercentage());
		assertNull(line.getPromotionId());
		assertNull(line.getPromotionSteps());
		assertEquals(140.0, paidAlone(1, 2), 1e-9, "the price call of the line alone");

		for (double percentage : new double[] { 3, 5 }) {
			f.erpDiscount.put(1L, percentage);
			line = cart(null, line(1, 2)).getLineResults().get(0);
			assertEquals(p.getId(), line.getPromotionId(), percentage + " %");
			assertEquals(10.0, line.getDiscountAmount(), 1e-9);
			assertNull(line.getDiscountPercentage(), "a piece counted by the promotion has no other discount");
			assertEquals(190.0, paidAlone(1, 2), 1e-9);
		}
	}

	@Test
	@DisplayName("One line leaves, the others are counted again: 100 (ERP 30 %) + 80 + 60: 70 + 80 + 54 = 204, not 100 + 72 + 42 ="
			+ " 214; with 2:10, 3:60 the three together pay 196: nobody leaves")
	void oneLineLeaves() {
		Promotion p = f.progressive("PROG", PromotionScope.ALL_ITEMS, "2:10;3:30", PromotionAfterLast.NEW_CYCLE);
		f.erpDiscount.put(1L, 30.0);
		CartItemDTO[] lines = { line(1, 1), line(2, 1), line(3, 1) };
		assertEquals(Arrays.asList(70.0, 80.0, 54.0), paidByLine(cart(null, lines), lines));
		everyOrder(204.0, lines);
		p.setProgressiveSteps("2:10;3:60");
		assertEquals(Arrays.asList(100.0, 72.0, 24.0), paidByLine(cart(null, lines), lines));
		everyOrder(196.0, lines);
	}

	@Test
	@DisplayName("The item's own discount (the discounts per item): the same rule as the ERP's")
	void ownDiscount() {
		f.progressive("PROG", PromotionScope.ALL_ITEMS, "2:10", PromotionAfterLast.NEW_CYCLE);
		f.itemDiscount("I1", 30);
		assertEquals(140.0, f.paid(cart(null, line(1, 2)), line(1, 2)), 1e-9);
		assertEquals(140.0, paidAlone(1, 2), 1e-9);
		f.itemDiscounts.clear();
		f.itemDiscount("I1", 3);
		assertEquals(190.0, f.paid(cart(null, line(1, 2)), line(1, 2)), 1e-9);
	}

	@Test
	@DisplayName("The member's price (A2): 100 + 80 + 60 + 50 pay 244 with the promotion; the members' 20 % on everything pays 232:"
			+ " the member pays 232; the members' 10 % would pay 261: the member pays 244, as anybody")
	void memberPrice() {
		f.progressive("PROG", PromotionScope.ALL_ITEMS, STEPS, PromotionAfterLast.NEW_CYCLE);
		Promotion members = f.percent("MEM", PromotionScope.ALL_ITEMS, 20);
		members.setMemberOnly(true);
		CartItemDTO[] lines = { line(1, 1), line(2, 1), line(3, 1), line(4, 1) };
		assertEquals(244.0, f.paid(cart(null, lines), lines), 1e-9, "without a member");
		assertEquals(232.0, f.paid(cart(MEMBER, lines), lines), 1e-9);
		members.setDiscountPercentage(10.0);
		assertEquals(244.0, f.paid(cart(MEMBER, lines), lines), 1e-9);
		// 15 %: the 100 and the 80 at the member's price (85 + 68), the 60 and the 50 in the promotion (60 + 45): 258;
		// all in the promotion 244: less
		members.setDiscountPercentage(15.0);
		assertEquals(244.0, f.paid(cart(MEMBER, lines), lines), 1e-9);
	}

	@Test
	@DisplayName("Against a \"2 + 1\" of the same level: the cart that pays the least: 3 x 100 pay 200 by the free piece when the"
			+ " steps give 260, and 160 by the steps 2:50, 3:90")
	void againstFreePieces() {
		Promotion p = f.progressive("PROG", PromotionScope.ALL_ITEMS, "2:10;3:30", PromotionAfterLast.NEW_CYCLE);
		Promotion free = f.free("2+1", PromotionScope.ALL_ITEMS, 2, 1);
		PriceCalculateResponseDTO line = cart(null, line(1, 3)).getLineResults().get(0);
		assertEquals(free.getId(), line.getPromotionId());
		assertEquals(200.0, f.paid(cart(null, line(1, 3)), line(1, 3)), 1e-9);
		p.setProgressiveSteps("2:50;3:90");
		line = cart(null, line(1, 3)).getLineResults().get(0);
		assertEquals(p.getId(), line.getPromotionId());
		assertEquals(160.0, f.paid(cart(null, line(1, 3)), line(1, 3)), 1e-9);
	}

	@Test
	@DisplayName("Drawn carts, one progressive promotion on everything: the total is the pieces sorted against the percentages,"
			+ " whatever the lines and their order")
	void drawn() {
		Random random = new Random(20261225);
		for (int round = 0; round < 300; round++) {
			f.promotions.clear();
			int last = 2 + random.nextInt(5);
			StringBuilder steps = new StringBuilder();
			for (int piece = 2; piece <= last; piece++) {
				steps.append(piece > 2 ? ";" : "").append(piece).append(':').append(piece == last ? 5 + random.nextInt(60) : random.nextInt(60));
			}
			PromotionAfterLast after = random.nextBoolean() ? PromotionAfterLast.NEW_CYCLE : PromotionAfterLast.KEEP_LAST;
			Promotion p = f.progressive("PROG", PromotionScope.ALL_ITEMS, steps.toString(), after);
			List<CartItemDTO> lines = new ArrayList<>();
			List<Double> pieces = new ArrayList<>();
			for (int i = 2 + random.nextInt(5), first = 1 + random.nextInt(PRICES.length); i > 0; i--) {
				// two items at least: a cart of one item prices each line alone (oneItemAloneInTheCart)
				int item = lines.isEmpty() ? first : lines.size() == 1 ? first % PRICES.length + 1 : 1 + random.nextInt(PRICES.length);
				int quantity = 1 + random.nextInt(4);
				lines.add(line(item, quantity));
				pieces.addAll(Collections.nCopies(quantity, PRICES[item - 1]));
			}
			double expected = pieces.stream().mapToDouble(Double::doubleValue).sum();
			if (pieces.size() >= p.getMinimumQuantity()) {
				Collections.sort(pieces);
				double[] given = com.digithink.zsretail.core.utils.PromotionSteps.of(p).highestFirst(pieces.size());
				for (int i = 0; i < given.length; i++) {
					expected -= Quantities3.round(pieces.get(i) * given[i] / 100);
				}
			}
			CartItemDTO[] cart = lines.toArray(new CartItemDTO[0]);
			assertEquals(Quantities3.round(expected), f.paid(cart(null, cart), cart), 1e-9, steps + " " + after + " " + pieces);
		}
	}

	// ─── Helpers ───────────────────────────────────────────────────

	/** To the millime, as the engine rounds an amount. */
	private static final class Quantities3 {
		static double round(double amount) {
			return com.digithink.zsretail.core.utils.Quantities.roundAmount(amount);
		}
	}

	private CartItemDTO line(long item, int quantity) {
		return new CartItemDTO(item, BigDecimal.valueOf(quantity), f.items.get(item).getUnitPrice());
	}

	private CartCalculateResponseDTO cart(Long member, CartItemDTO... lines) {
		double total = 0;
		for (CartItemDTO line : lines) {
			total += f.items.get(line.getItemId()).getUnitPrice() * 1.19 * line.getQuantity().doubleValue();
		}
		CartCalculateResponseDTO cart = f.engine.calculateCartPromotion(total, Arrays.asList(lines), codes(), null, null, member);
		assertNotNull(cart.getLineResults());
		assertEquals(lines.length, cart.getLineResults().size());
		return cart;
	}

	private double paidAlone(long item, int quantity) {
		BigDecimal pieces = BigDecimal.valueOf(quantity);
		return Quantities3.round(PromotionCalculationService.paidTtc(
				f.engine.calculateItemPrice(item, pieces, null, codes(), null, null, null), f.items.get(item), pieces));
	}

	private List<Double> paidByLine(CartCalculateResponseDTO cart, CartItemDTO... lines) {
		List<Double> paid = new ArrayList<>();
		for (int i = 0; i < lines.length; i++) {
			paid.add(f.paid(cart, i, lines[i]));
		}
		return paid;
	}

	/** The same total whatever the order of the lines (every rotation, and reversed). */
	private void everyOrder(double total, CartItemDTO... lines) {
		List<CartItemDTO> order = new ArrayList<>(Arrays.asList(lines));
		for (int turn = 0; turn < 2 * lines.length; turn++) {
			CartItemDTO[] cart = order.toArray(new CartItemDTO[0]);
			assertEquals(total, f.paid(cart(null, cart), cart), 1e-9,
					order.stream().map(l -> l.getItemId() + "x" + l.getQuantity()).collect(Collectors.joining(" ")));
			Collections.rotate(order, 1);
			if (turn == lines.length - 1) {
				Collections.reverse(order);
			}
		}
	}

	private static String stepsOf(PriceCalculateResponseDTO line) {
		return line.getPromotionSteps().stream().map(s -> s.getPercentage() + "x" + s.getPieces()).collect(Collectors.joining(" "));
	}
}
