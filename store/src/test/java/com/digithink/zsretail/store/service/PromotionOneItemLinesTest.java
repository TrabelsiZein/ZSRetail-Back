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

	/** "From N pieces, x %". */
	private Promotion from(String code, PromotionScope scope, int pieces, double percentage) {
		Promotion p = f.percent(code, scope, percentage);
		p.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		p.setMinimumQuantity(pieces);
		return p;
	}

	/** Item 1 on two lines: what each line paid alone (before), what the ticket pays now, and one line of all the pieces the same. */
	private void moves(double before, double now, int one, int other) {
		assertEquals(before, paid(line(1, one)) + paid(line(1, other)), 1e-9, "each line alone, as before");
		assertEquals(now, paid(line(1, one), line(1, other)), 1e-9);
		assertEquals(now, paid(line(1, other), line(1, one)), 1e-9, "the other order");
		assertEquals(now, paid(line(1, one + other)), 1e-9, "one line of all the pieces");
	}

	@Test
	@DisplayName("The amounts that go up (docs/deploy-note.md): the pieces reach together a promotion that comes before the one each line had:"
			+ " on the article before on every article, or of a higher priority")
	void reachedTogetherAndMore() throws Exception {
		f.onItem(from("FROM4", PromotionScope.ITEM, 4, 5), 3);
		f.percent("ALL30", PromotionScope.ALL_ITEMS, 30);
		CartItemDTO[] lines = { line(3, 1), line(3, 3) };
		assertEquals(168.0, paid(line(3, 1)) + paid(line(3, 3)), 1e-9, "60: 30 % on each line, before");
		assertEquals(228.0, paid(lines), 1e-9, "5 % on the 4 pieces");
		assertEquals(228.0, paid(line(3, 4)), 1e-9, "as on one line");

		setUp();
		f.onItem(f.free("3+1", PromotionScope.ITEM, 3, 1), 1);
		f.percent("ALL40", PromotionScope.ALL_ITEMS, 40);
		moves(240, 300, 2, 2);

		setUp();
		f.onItem(f.free("3+1", PromotionScope.ITEM, 3, 1), 1).setPriority(1);
		f.onItem(f.free("1+1", PromotionScope.ITEM, 1, 1), 1);
		moves(200, 300, 2, 2);

		setUp();
		f.onItem(from("FROM3", PromotionScope.ITEM, 3, 10), 1);
		f.fixed("OFF30", PromotionScope.ALL_ITEMS, 30); // once for each line
		moves(240, 270, 2, 1);

		setUp();
		f.onItem(from("FROM4", PromotionScope.ITEM, 4, 10), 1);
		f.fixed("OFF40", PromotionScope.ALL_ITEMS, 40);
		f.itemDiscount("I1", 20); // better than the 10 %, but the amount of the line of 1 is no longer read
		moves(300, 320, 1, 3);
	}

	@Test
	@DisplayName("The member's or the convention's price (docs/deploy-note.md): 5 at 30 and 1 at 50, \"3+1\", the convention's 45 % from 2 pieces:"
			+ " 110 (170 before, the free piece kept); without the card 170")
	void conventionFromTwoPieces() throws Exception {
		people();
		f.item(7, null, 30 / 1.19);
		f.free("3+1", PromotionScope.ALL_ITEMS, 3, 1);
		from("CONV45", PromotionScope.ALL_ITEMS, 2, 45).setConventionId(CONVENTION);
		CartItemDTO[] lines = { line(7, 5), line(4, 1) };
		for (String card : new String[] { null, CARD }) {
			CartCalculateResponseDTO cart = f.engine.calculateCartPromotion(200.0, Arrays.asList(lines), codes(), null, card, null);
			assertEquals(card == null ? 170.0 : 110.0, f.paid(cart, lines), 1e-9);
		}
	}

	@Test
	@DisplayName("4,000 drawn tickets of one article on 2 or 3 lines, each line alone (before) against the ticket: one that pays more has always the"
			+ " cause of the deploy note, and never pays more than one line of all its pieces")
	void moreOnlyWhenReachedTogether() throws Exception {
		Random random = new Random(20261226);
		int more = 0, less = 0;
		for (int world = 0; world < 4000; world++) {
			f = new PromotionEngineFixture();
			f.item(1, null, new int[] { 20, 60, 100 }[random.nextInt(3)] / 1.19);
			Map<Long, Integer> reachedAt = new HashMap<>(); // the promotions counted by pieces: from how many they give something
			for (int k = 1 + random.nextInt(3); k > 0; k--) {
				PromotionScope scope = random.nextInt(3) > 0 ? PromotionScope.ITEM : PromotionScope.ALL_ITEMS;
				int kind = random.nextInt(4), n = 1 + random.nextInt(4);
				Promotion p = kind == 0 ? f.free("N" + k, scope, n, 1) : kind == 1 ? from("Q" + k, scope, n + 1, 5 * (1 + random.nextInt(9)))
						: kind == 2 ? f.percent("P" + k, scope, 5 * (1 + random.nextInt(9))) : f.fixed("A" + k, scope, 5 * (1 + random.nextInt(5)));
				p.setPriority(random.nextInt(3) == 0 ? 1 : 0);
				if (scope == PromotionScope.ITEM) {
					f.onItem(p, 1);
				}
				if (kind < 2) {
					reachedAt.put(p.getId(), n + 1);
				}
			}
			int own = random.nextInt(4);
			if (own == 0) {
				f.itemDiscount("I1", 10 * (1 + random.nextInt(5)));
			} else if (own == 1) {
				f.erpDiscount.put(1L, 10.0 * (1 + random.nextInt(5)));
			}
			CartItemDTO[] lines = new CartItemDTO[2 + random.nextInt(2)];
			long before = 0;
			int pieces = 0, smallest = 9;
			List<PriceCalculateResponseDTO> had = new ArrayList<>();
			for (int i = 0; i < lines.length; i++) {
				int quantity = 1 + random.nextInt(3);
				lines[i] = line(1, quantity);
				before += Math.round(paid(lines[i]) * 1000);
				had.add(cart(lines[i]).getLineResults().get(0));
				pieces += quantity;
				smallest = Math.min(smallest, quantity);
			}
			long now = Math.round(paid(lines) * 1000);
			less += now < before ? 1 : 0;
			if (now <= before) {
				continue;
			}
			more++;
			int all = pieces, least = smallest;
			assertTrue(now <= Math.round(paid(line(1, pieces)) * 1000), "world " + world + ": one line of " + pieces + " pays less");
			assertTrue(f.promotions.stream().filter(p -> reachedAt.getOrDefault(p.getId(), 99) <= all && reachedAt.get(p.getId()) > least)
					.anyMatch(p -> had.stream().anyMatch(line -> comesBefore(p, line))), "world " + world + ": " + before + " -> " + now);
		}
		System.out.println("ONE ITEM LINES, AGAINST BEFORE: 4000 carts, " + less + " pay less, " + more + " more");
		assertTrue(more > 100 && less > 500, more + " more, " + less + " less");
	}

	/** The promotion comes before what the line had: an "N+M" before an ERP discount, else its level then its priority. */
	private boolean comesBefore(Promotion p, PriceCalculateResponseDTO line) {
		if (line.getPromotionId() == null) {
			return p.getFreeQuantity() != null && f.erpDiscount.getOrDefault(1L, 0.0) > 0;
		}
		Promotion had = f.promotions.stream().filter(one -> one.getId().equals(line.getPromotionId())).findFirst().get();
		return had.getScope() == p.getScope() ? p.getPriority() > had.getPriority() : p.getScope() == PromotionScope.ITEM;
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
