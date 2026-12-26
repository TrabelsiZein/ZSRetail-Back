package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionAfterLast;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.12.0 (Zein, 2026-12-25; docs/modules/promotion.md, "Counted across the cart lines"): as soon as a cart has two lines, the
 * pieces are counted over all of them, even when they are the same item (two sellers, a bulk line): the progressive promotion,
 * "buy N, get M free" and "from N pieces". Before, a cart that held one item only priced each of its lines alone. A cart of
 * one line is priced alone, as before. Prices VAT included (19 %): item 1 is 100, 2 is 80, 3 is 60, 4 is 50, 5 is 40; item 6
 * (20) is on no promotion.
 */
class PromotionOneItemLinesTest {

	private static final double[] PRICES = { 100, 80, 60, 50, 40, 20 };
	private static final long OTHER = 6;
	private static final String CARD = "C-1";
	private static final long MEMBER = 1L;
	private static final long CONVENTION = 7L;

	private PromotionEngineFixture f;

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
		for (int i = 0; i < PRICES.length; i++) {
			f.item(i + 1, null, PRICES[i] / 1.19);
		}
	}

	@Test
	@DisplayName("2 + 2 pieces at 100 on two lines, steps 2:10, 3:30, 4:40: 320 (380 before); 1 + 1 + 1 + 1: 320; one line of 4: 320")
	void progressive() {
		f.progressive("PROG", PromotionScope.ALL_ITEMS, "2:10;3:30;4:40", PromotionAfterLast.NEW_CYCLE);
		assertEquals(320.0, paid(line(1, 2), line(1, 2)), 1e-9);
		assertEquals(320.0, paid(line(1, 3), line(1, 1)), 1e-9);
		assertEquals(320.0, paid(line(1, 1), line(1, 3)), 1e-9);
		assertEquals(320.0, paid(line(1, 1), line(1, 1), line(1, 1), line(1, 1)), 1e-9);
		assertEquals(320.0, paid(line(1, 4)), 1e-9);
	}

	@Test
	@DisplayName("\"2+1\", lines of 2 and 1 pieces at 100: 200, one piece free (300 before); 1 + 1 + 1: 200; 2 + 2: 300, the 4th waits")
	void freePieces() {
		f.free("2+1", PromotionScope.ALL_ITEMS, 2, 1);
		CartItemDTO[] lines = { line(1, 2), line(1, 1) };
		CartCalculateResponseDTO cart = cart(lines);
		assertEquals(200.0, f.paid(cart, lines), 1e-9);
		assertEquals(1, cart.getLineResults().stream().mapToInt(l -> l.getFreeQuantity() == null ? 0 : l.getFreeQuantity()).sum());
		assertEquals(200.0, paid(line(1, 1), line(1, 2)), 1e-9);
		assertEquals(200.0, paid(line(1, 1), line(1, 1), line(1, 1)), 1e-9);
		assertEquals(300.0, paid(line(1, 2), line(1, 2)), 1e-9);
		assertEquals(200.0, paid(line(1, 3)), 1e-9, "one line: as before");
	}

	@Test
	@DisplayName("\"From 3 pieces, 10 %\", lines of 2 and 1 pieces at 100: 270 (300 before); 1 + 1: 200, not reached")
	void fromPieces() {
		Promotion p = f.percent("FROM3", PromotionScope.ALL_ITEMS, 10);
		p.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		p.setMinimumQuantity(3);
		assertEquals(270.0, paid(line(1, 2), line(1, 1)), 1e-9);
		assertEquals(200.0, paid(line(1, 1), line(1, 1)), 1e-9);
		assertEquals(270.0, paid(line(1, 3)), 1e-9, "one line: as before");
	}

	@Test
	@DisplayName("The price call of a line with its item's other line in the cart counts both: the line asked is the one of its"
			+ " quantity; \"2+1\" on 2 + 1 pieces: the line of 1 is free, the line of 2 is the promotion's at full price")
	void priceCall() {
		f.free("2+1", PromotionScope.ALL_ITEMS, 2, 1);
		List<CartItemDTO> cart = Arrays.asList(line(1, 2), line(1, 1));
		PriceCalculateResponseDTO one = f.engine.calculateItemPrice(1L, BigDecimal.ONE, null, codes(), cart, null, null);
		PriceCalculateResponseDTO two = f.engine.calculateItemPrice(1L, BigDecimal.valueOf(2), null, codes(), cart, null, null);
		assertEquals(1, one.getFreeQuantity());
		assertTrue(two.getFreeQuantity() == null || two.getFreeQuantity() == 0);
		assertEquals("2+1", two.getPromotionCode());
		assertEquals(Boolean.TRUE, one.getAcrossLines());
		// the cart pass says the same of each line
		CartCalculateResponseDTO pass = cart(cart.toArray(new CartItemDTO[0]));
		assertEquals(json(two), json(pass.getLineResults().get(0)));
		assertEquals(json(one), json(pass.getLineResults().get(1)));
	}

	@Test
	@DisplayName("A cart of one line reads and answers as the line priced alone; two lines of one item without a quantity promotion"
			+ " read no query more than one line")
	void oneLineAndQueries() {
		f.percent("TEN", PromotionScope.ALL_ITEMS, 10);
		CartCalculateResponseDTO one = cart(line(1, 3));
		PriceCalculateResponseDTO alone = f.engine.calculateItemPrice(1L, BigDecimal.valueOf(3), null, codes(), null, null, null);
		alone.setAcrossLines(false);
		assertEquals(json(alone), json(one.getLineResults().get(0)));
		f.calls.clear();
		cart(line(1, 3));
		Map<String, Integer> oneLine = new HashMap<>(f.calls);
		f.calls.clear();
		assertEquals(270.0, paid(line(1, 2), line(1, 1)), 1e-9);
		assertEquals(oneLine, f.calls, "the same queries of promotions");
	}

	@Test
	@DisplayName("600 drawn carts of one item on 2 to 4 lines, with a progressive promotion, a \"buy N, get M free\", a \"from N"
			+ " pieces\" or a percentage on it: every line answers as in the same cart with one more item that has no promotion")
	void asWithAnotherItem() throws Exception {
		Random random = new Random(20261225);
		int moved = 0;
		for (int world = 0; world < 600; world++) {
			setUp();
			long item = 1 + random.nextInt(5);
			int kinds = 1 + random.nextInt(2);
			for (int k = 0; k < kinds; k++) {
				PromotionScope scope = random.nextBoolean() ? PromotionScope.ITEM : PromotionScope.ITEM_GROUP;
				Promotion p;
				switch (random.nextInt(4)) {
					case 0:
						p = f.progressive("P" + k, scope, random.nextBoolean() ? "2:10;3:30;4:40" : "2:0;3:20",
								random.nextBoolean() ? PromotionAfterLast.NEW_CYCLE : PromotionAfterLast.KEEP_LAST);
						break;
					case 1:
						p = f.free("P" + k, scope, 1 + random.nextInt(3), 1 + random.nextInt(2));
						break;
					case 2:
						p = f.percent("P" + k, scope, 5 * (1 + random.nextInt(8)));
						p.setPromotionType(PromotionType.QUANTITY_PROMOTION);
						p.setMinimumQuantity(2 + random.nextInt(3));
						break;
					default:
						p = f.percent("P" + k, scope, 5 * (1 + random.nextInt(8)));
				}
				if (scope == PromotionScope.ITEM) {
					f.onItem(p, item);
				} else {
					f.onGroup(p, item, item % 5 + 1);
				}
			}
			if (random.nextInt(4) == 0) {
				f.erpDiscount.put(item, 5.0 * (1 + random.nextInt(6)));
			}
			List<CartItemDTO> lines = new ArrayList<>();
			for (int i = 2 + random.nextInt(3); i > 0; i--) {
				lines.add(line(item, 1 + random.nextInt(4)));
			}
			CartCalculateResponseDTO own = cart(lines.toArray(new CartItemDTO[0]));
			List<CartItemDTO> more = new ArrayList<>(lines);
			more.add(line(OTHER, 1));
			CartCalculateResponseDTO with = cart(more.toArray(new CartItemDTO[0]));
			for (int i = 0; i < lines.size(); i++) {
				assertEquals(json(with.getLineResults().get(i)), json(own.getLineResults().get(i)), "world " + world + ", line " + i);
				PriceCalculateResponseDTO alone = f.engine.calculateItemPrice(item, lines.get(i).getQuantity(), null, codes(), null,
						null, null);
				alone.setAcrossLines(own.getLineResults().get(i).getAcrossLines());
				moved += json(alone).equals(json(own.getLineResults().get(i))) ? 0 : 1;
			}
			List<CartItemDTO> turned = new ArrayList<>(lines);
			Collections.reverse(turned);
			assertEquals(f.paid(own, lines.toArray(new CartItemDTO[0])),
					f.paid(cart(turned.toArray(new CartItemDTO[0])), turned.toArray(new CartItemDTO[0])), 1e-9, "world " + world + ", turned");
		}
		System.out.println("ONE ITEM LINES: 600 carts, " + moved + " lines whose answer is no longer the line's alone");
		assertTrue(moved > 200, "the carts hold lines that count together: " + moved);
	}

	@Test
	@DisplayName("An amount that goes up: ERP discount 40 %, \"2+1\", lines of 2 and 1 pieces at 100: 200 as one line of 3 (180 before, the ERP discount on each line)")
	void freePieceAgainstErpDiscount() {
		f.onItem(f.free("TWO_ONE", PromotionScope.ITEM, 2, 1), 1);
		f.erpDiscount.put(1L, 40.0);
		double oneLine = paid(line(1, 3));
		assertEquals(200.0, oneLine, 1e-9);
		assertEquals(oneLine, paid(line(1, 2), line(1, 1)), 1e-9);
		assertEquals(oneLine, f.paid(cart(line(1, 2), line(1, 1), line(OTHER, 1)), line(1, 2), line(1, 1)), 1e-9, "as with another item");
		assertEquals(120.0, paid(line(1, 2)), 1e-9, "one line of 2: the ERP discount, as before");
	}

	@Test
	@DisplayName("Without a promotion counted by pieces, an item on several lines reads what it read before and is priced as before: the cart pass as a cart of one line, the price call as without the item's other lines; nobody, a member, a card, both")
	void noMoreQueries() throws Exception {
		Random random = new Random(20261226);
		PromotionScope[] scopes = { PromotionScope.ITEM, PromotionScope.ITEM_GROUP, PromotionScope.ALL_ITEMS };
		int priced = 0;
		for (int world = 0; world < 400; world++) {
			setUp();
			people();
			long item = 1 + random.nextInt(5);
			long beside = item % 5 + 1;
			for (int k = 1 + random.nextInt(3); k > 0; k--) {
				PromotionScope scope = scopes[random.nextInt(3)];
				Promotion p = random.nextBoolean() ? f.percent("P" + k, scope, 5 * (1 + random.nextInt(8)))
						: f.fixed("P" + k, scope, 1 + random.nextInt(9));
				if (scope == PromotionScope.ITEM) {
					f.onItem(p, item);
				} else if (scope == PromotionScope.ITEM_GROUP) {
					f.onGroup(p, item, beside);
				}
				int to = random.nextInt(4);
				if (to == 0) {
					p.setMemberOnly(true);
				} else if (to == 1) {
					p.setConventionId(CONVENTION);
				}
			}
			if (random.nextInt(4) == 0) {
				f.erpDiscount.put(item, 5.0 * (1 + random.nextInt(6)));
			}
			List<CartItemDTO> twins = new ArrayList<>();
			for (int i = 2 + random.nextInt(3); i > 0; i--) {
				twins.add(line(item, 1 + random.nextInt(4)));
			}
			List<CartItemDTO> mixed = new ArrayList<>(twins);
			mixed.add(line(beside, 1 + random.nextInt(3)));
			mixed.add(line(OTHER, 1));
			Collections.shuffle(mixed, random);
			String[] cards = { null, null, CARD, CARD };
			Long[] members = { null, MEMBER, null, MEMBER };
			for (int who = 0; who < 4; who++) {
				String card = cards[who];
				Long member = members[who];
				String where = "world " + world + ", who " + who;
				// The cart of one item: the cart pass reads what it reads for one line, each line is the line priced alone
				Map<String, Integer> oneLine = calls(() -> f.engine.calculateCartPromotion(100.0, twins.subList(0, 1), codes(), null, card, member));
				CartCalculateResponseDTO[] cart = new CartCalculateResponseDTO[1];
				assertEquals(oneLine, calls(() -> cart[0] = f.engine.calculateCartPromotion(100.0, twins, codes(), null, card, member)), where);
				for (int i = 0; i < twins.size(); i++) {
					CartItemDTO line = twins.get(i);
					PriceCalculateResponseDTO[] alone = new PriceCalculateResponseDTO[1], inCart = new PriceCalculateResponseDTO[1];
					Map<String, Integer> before = calls(() -> alone[0] = f.engine.calculateItemPrice(item, line.getQuantity(), null, codes(),
							null, card, member));
					assertEquals(before, calls(() -> inCart[0] = f.engine.calculateItemPrice(item, line.getQuantity(), null, codes(), twins,
							card, member)), where + ", price call of line " + i);
					alone[0].setAcrossLines(false);
					assertEquals(json(alone[0]), json(inCart[0]), where + ", price call of line " + i);
					alone[0].setConvention(null); // the cart's answer names it once, at the top
					assertEquals(json(alone[0]), json(cart[0].getLineResults().get(i)), where + ", line " + i + " of the cart");
					priced++;
				}
				// With other items: the price call of one of its lines, as when its other lines were left out
				for (CartItemDTO line : twins) {
					List<CartItemDTO> without = new ArrayList<>(mixed);
					without.removeIf(other -> other != line && other.getItemId() == item);
					PriceCalculateResponseDTO[] was = new PriceCalculateResponseDTO[1], is = new PriceCalculateResponseDTO[1];
					Map<String, Integer> before = calls(() -> was[0] = f.engine.calculateItemPrice(item, line.getQuantity(), null, codes(),
							without, card, member));
					assertEquals(before, calls(() -> is[0] = f.engine.calculateItemPrice(item, line.getQuantity(), null, codes(), mixed,
							card, member)), where + ", price call among other items");
					assertEquals(json(was[0]), json(is[0]), where + ", price call among other items");
				}
			}
		}
		assertTrue(priced > 4000, "lines priced: " + priced);
	}

	// ─── Helpers ───────────────────────────────────────────────────

	/** The queries of promotions and of discounts per item one call makes. */
	private Map<String, Integer> calls(Supplier<Object> call) {
		f.calls.clear();
		f.itemDiscountQueries = 0;
		call.get();
		Map<String, Integer> made = new HashMap<>(f.calls);
		made.put("item discounts", f.itemDiscountQueries);
		return made;
	}

	/** A loyalty member and a convention card, as the recorder's. */
	private void people() throws Exception {
		LoyaltyMember member = new LoyaltyMember();
		member.setId(MEMBER);
		member.setActive(true);
		f.inject("memberPromotions", new MemberPromotions(id -> id == MEMBER ? member : null, LoyaltyProgram::new, () -> true));
		Convention convention = new Convention();
		convention.setId(CONVENTION);
		convention.setCode("C");
		convention.setName("Convention C");
		convention.setStatus(ConventionStatus.ACTIVE);
		convention.setStartDate(LocalDate.of(2026, 1, 1));
		ConventionCard card = new ConventionCard();
		card.setId(1L);
		card.setCardNumber(CARD);
		card.setStatus(ConventionCardStatus.ACTIVE);
		card.setConvention(convention);
		f.inject("conventionResolver", new ConventionResolver(
				PromotionEngineFixture.stub(ConventionCardRepository.class,
						(method, a) -> "findWithConventionByCardNumber".equals(method)
								? Optional.ofNullable(CARD.equals(a[0]) ? card : null) : PromotionEngineFixture.UNHANDLED),
				PromotionEngineFixture.stub(ConventionRepository.class,
						(method, a) -> "findById".equals(method) ? Optional.of(convention) : PromotionEngineFixture.UNHANDLED),
				() -> true, () -> LocalDate.of(2026, 6, 1)));
		f.inject("conventionUsage", new ConventionLimitsPriceTest.ScriptedUsage());
	}

	private static final ObjectMapper JSON = new ObjectMapper();

	private static String json(Object answer) {
		try {
			return JSON.writeValueAsString(answer);
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	private CartItemDTO line(long item, int quantity) {
		return new CartItemDTO(item, BigDecimal.valueOf(quantity), f.items.get(item).getUnitPrice());
	}

	private CartCalculateResponseDTO cart(CartItemDTO... lines) {
		double total = 0;
		for (CartItemDTO line : lines) {
			total += f.items.get(line.getItemId()).getUnitPrice() * 1.19 * line.getQuantity().doubleValue();
		}
		CartCalculateResponseDTO cart = f.engine.calculateCartPromotion(total, Arrays.asList(lines), codes(), null, null, null);
		assertEquals(lines.length, cart.getLineResults().size());
		return cart;
	}

	private double paid(CartItemDTO... lines) {
		return f.paid(cart(lines), lines);
	}
}
