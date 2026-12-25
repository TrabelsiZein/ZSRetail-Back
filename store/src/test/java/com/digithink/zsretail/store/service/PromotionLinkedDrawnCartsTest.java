package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionAfterLast;
import com.digithink.zsretail.core.model.enumeration.PromotionPartLevel;
import com.digithink.zsretail.core.model.enumeration.PromotionPartRole;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.LinkedOfferDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;

/**
 * 3.12.0, the linked offers (docs/modules/promotion.md, "Linked offers"), on drawn carts: what the engine answers against a
 * calculator written apart, piece by piece, in millimes, that knows nothing of the engine. 8 items (famille F1: 1 to 3, F2: 4
 * to 6, none: 7 and 8), each with nothing, a percentage, a "buy N, get M free" or a progressive promotion of its own; 1 to 3
 * offers, "for N pieces of A, one piece of B" (free or at a percentage, A and B by familles or by articles, overlapping or
 * not, of different priorities) and one in three "A + B gives C free" (once per ticket); carts of 1 to 6 lines, each item once, some with a discount typed by hand. The total, what
 * each offer says (given, kept at its own price, lost to a typed discount, still to add), and the same in any order of the
 * lines.
 */
class PromotionLinkedDrawnCartsTest {

	private static final int[] PRICES = { 10, 20, 30, 40, 50, 60, 80, 100 };
	private static final int NONE = 0, PERCENT = 1, FREE = 2, STEPS = 3;

	/** The promotion of an item: its kind; the percentage, or N and M. */
	private static final class Own {
		int kind, percent, n, m;
	}

	/** An offer for the calculator. */
	private static final class Rule {
		long id;
		int priority, n;
		Integer percent; // null: free
		final Set<Integer> buy = new TreeSet<>(), gift = new TreeSet<>();
		/** "A + B gives C free": B; null: "for N pieces of A, one piece of B". */
		Set<Integer> with;
		int given, kept, typed, available;
	}

	/** A line for the calculator. */
	private static final class Row {
		int item, quantity, used;
		long price, paid, worth;
		boolean manual, taken, holding;
	}

	// ─── The calculator ────────────────────────────────────────────

	/** What the line pays without any offer, in millimes; taken: an "N+M" that gives a free piece or a progressive promotion has it. */
	private static void alone(Row row, Own own) {
		row.paid = row.price * row.quantity;
		row.taken = false;
		if (row.manual) {
			return;
		}
		if (own.kind == PERCENT) {
			row.paid = row.price * row.quantity * (100 - own.percent) / 100;
		} else if (own.kind == FREE) {
			int group = own.n + own.m;
			int free = row.quantity / group * own.m + Math.min(own.m, Math.max(0, row.quantity % group - own.n));
			row.taken = free > 0;
			row.paid = row.price * (row.quantity - free);
		} else if (own.kind == STEPS && row.quantity >= 2) { // "2:P", the next pieces as the second
			row.taken = true;
			row.paid = row.price + row.price * (row.quantity - 1) * (100 - own.percent) / 100;
		}
	}

	/** "A + B gives C": the pieces, one of them left out (-1: none), hold a piece of A and another piece, of B. */
	private static boolean buys(List<Row> all, int without, Rule rule) {
		for (int a = 0; a < all.size(); a++) {
			for (int b = 0; b < all.size(); b++) {
				if (a != b && a != without && b != without && rule.buy.contains(all.get(a).item) && rule.with.contains(all.get(b).item)) {
					return true;
				}
			}
		}
		return false;
	}

	/** The cart's total in millimes; each rule filled with what it did. */
	private static long total(List<Row> rows, Own[] owns, List<Rule> rules) {
		for (Row row : rows) {
			alone(row, owns[row.item]);
			row.worth = Math.round(row.paid / (double) row.quantity);
			row.used = 0;
			row.holding = false;
		}
		List<Rule> order = new ArrayList<>(rules);
		order.sort(Comparator.comparingInt((Rule rule) -> -rule.priority).thenComparingLong(rule -> rule.id));
		for (Rule rule : order) {
			rule.given = rule.kept = rule.typed = rule.available = 0;
			int bought = rows.stream().filter(row -> rule.buy.contains(row.item)).mapToInt(row -> row.quantity).sum();
			List<Row> all = new ArrayList<>(); // every piece of the cart
			for (Row row : rows) {
				for (int piece = 0; piece < row.quantity; piece++) {
					all.add(row);
				}
			}
			if (rule.with != null ? !buys(all, -1, rule) : bought < rule.n) {
				continue;
			}
			List<Row> pieces = new ArrayList<>(); // every piece the offer may choose, the cheapest first
			for (Row row : rows) {
				if (!row.taken && !row.holding && rule.gift.contains(row.item)) {
					for (int piece = row.used; piece < row.quantity; piece++) {
						pieces.add(row);
					}
				}
			}
			pieces.sort(Comparator.comparingLong((Row row) -> row.worth).thenComparingInt(row -> row.item));
			Map<Row, Integer> chosen = new LinkedHashMap<>();
			int gifts = 0, among = 0;
			for (Row row : pieces) {
				int bought1 = rule.buy.contains(row.item) ? 1 : 0;
				if (rule.with != null ? gifts == 0 && buys(all, all.indexOf(row), rule) // once, a piece that is neither of the two
						: (bought - among - bought1) / rule.n - gifts > 0) { // the pieces left still buy it
					gifts++;
					among += bought1;
					row.used++;
					if (row.manual) {
						rule.typed++;
					} else {
						chosen.merge(row, 1, Integer::sum);
					}
				}
			}
			for (Map.Entry<Row, Integer> one : chosen.entrySet()) {
				Row row = one.getKey();
				int given = one.getValue();
				int own = owns[row.item].kind == PERCENT ? owns[row.item].percent : 0;
				long with = row.price * (row.quantity - given) * (100 - own) / 100
						+ (rule.percent == null ? 0 : row.price * given * (100 - rule.percent) / 100);
				if (with < row.paid) {
					row.paid = with;
					row.holding = true;
					rule.given += given;
				} else {
					rule.kept += given;
				}
			}
			rule.available = rule.with != null ? gifts == 0 ? 1 : 0 : (bought - among) / rule.n - gifts;
		}
		return rows.stream().mapToLong(row -> row.paid).sum();
	}

	// ─── The draw ──────────────────────────────────────────────────

	private PromotionEngineFixture f;
	private final Own[] owns = new Own[PRICES.length + 1];
	private final List<Rule> rules = new ArrayList<>();
	private final long[] prices = new long[PRICES.length + 1];

	private void world(Random random) throws Exception {
		f = new PromotionEngineFixture();
		rules.clear();
		ItemFamily f1 = PromotionEngineFixture.family(1, "F1"), f2 = PromotionEngineFixture.family(2, "F2");
		for (int id = 1; id <= PRICES.length; id++) {
			prices[id] = PRICES[random.nextInt(PRICES.length)] * 1000L;
			f.item(id, id <= 3 ? f1 : id <= 6 ? f2 : null, prices[id] / 1000.0 / 1.19);
			Own own = owns[id] = new Own();
			int kind = random.nextInt(20);
			if (kind < 5) {
				own.kind = PERCENT;
				own.percent = new int[] { 10, 20, 30, 50, 60 }[random.nextInt(5)];
				f.onItem(f.percent("P" + id, PromotionScope.ITEM, own.percent), id);
			} else if (kind < 8) {
				own.kind = FREE;
				own.n = 1 + random.nextInt(2);
				own.m = 1;
				f.onItem(f.free("F" + id, PromotionScope.ITEM, own.n, own.m), id);
			} else if (kind < 11) {
				own.kind = STEPS;
				own.percent = new int[] { 20, 50 }[random.nextInt(2)];
				f.onItem(f.progressive("S" + id, PromotionScope.ITEM, "2:" + own.percent, PromotionAfterLast.KEEP_LAST), id);
			}
		}
		int offers = 1 + random.nextInt(3);
		for (int o = 0; o < offers; o++) {
			Rule rule = new Rule();
			rule.n = 1 + random.nextInt(3);
			rule.percent = random.nextInt(3) == 0 ? null : new int[] { 20, 50, 100 }[random.nextInt(3)];
			rule.priority = random.nextInt(3) == 0 ? 5 : 0;
			Promotion p = f.linked("L" + o, rule.n, rule.percent == null ? null : Double.valueOf(rule.percent));
			p.setPriority(rule.priority);
			rule.id = p.getId();
			if (random.nextInt(3) == 0) { // "A + B gives C free"
				rule.n = 1;
				rule.percent = null;
				p.setMinimumQuantity(1);
				p.setBenefitType(com.digithink.zsretail.core.model.enumeration.PromotionBenefitType.FREE_QUANTITY);
				p.setDiscountPercentage(null);
				p.setFreeQuantity(1);
				rule.with = new TreeSet<>();
				part(random, p, PromotionPartRole.BUY_2, rule.with);
			}
			part(random, p, PromotionPartRole.BUY, rule.buy);
			part(random, p, PromotionPartRole.GIFT, rule.gift);
			rules.add(rule);
		}
	}

	/** A part: a famille, or 1 to 3 articles, or both. */
	private void part(Random random, Promotion p, PromotionPartRole role, Set<Integer> items) {
		int kind = random.nextInt(4);
		if (kind != 1) {
			int count = 1 + random.nextInt(3);
			for (int i = 0; i < count; i++) {
				int id = 1 + random.nextInt(PRICES.length);
				items.add(id);
				f.part(p, role, PromotionPartLevel.ITEM, (random.nextBoolean() ? "I" : "i") + id);
			}
		}
		if (kind != 0) {
			boolean first = random.nextBoolean();
			f.part(p, role, PromotionPartLevel.ITEM_FAMILY, first ? "F1" : "F2");
			for (int id = first ? 1 : 4; id <= (first ? 3 : 6); id++) {
				items.add(id);
			}
		}
	}

	private List<Row> cart(Random random) {
		List<Integer> ids = new ArrayList<>();
		for (int id = 1; id <= PRICES.length; id++) {
			ids.add(id);
		}
		Collections.shuffle(ids, random);
		List<Row> rows = new ArrayList<>();
		int size = 1 + random.nextInt(6);
		for (int i = 0; i < size; i++) {
			Row row = new Row();
			row.item = ids.get(i);
			row.quantity = 1 + random.nextInt(4);
			row.price = prices[row.item];
			row.manual = random.nextInt(10) == 0;
			rows.add(row);
		}
		return rows;
	}

	// ─── The engine ────────────────────────────────────────────────

	private CartItemDTO[] sent(List<Row> rows) {
		CartItemDTO[] lines = new CartItemDTO[rows.size()];
		for (int i = 0; i < lines.length; i++) {
			Row row = rows.get(i);
			lines[i] = new CartItemDTO((long) row.item, BigDecimal.valueOf(row.quantity), row.price / 1000.0 / 1.19);
			lines[i].setManualDiscount(row.manual);
		}
		return lines;
	}

	/** What the engine says of the offers: promotion id -> given, kept, typed, available. */
	private static Map<Long, String> said(CartCalculateResponseDTO cart) {
		Map<Long, String> said = new TreeMap<>();
		if (cart.getLinkedOffers() != null) {
			for (LinkedOfferDTO offer : cart.getLinkedOffers()) {
				said.put(offer.getPromotionId(), offer.getGiven() + " " + offer.getKeptOwnPrice() + " " + offer.getTypedDiscount() + " "
						+ offer.getAvailable());
			}
		}
		return said;
	}

	private Map<Long, String> expected() {
		Map<Long, String> said = new TreeMap<>();
		for (Rule rule : rules) {
			if (rule.given + rule.kept + rule.typed + rule.available > 0) {
				said.put(rule.id, rule.given + " " + rule.kept + " " + rule.typed + " " + rule.available);
			}
		}
		return said;
	}

	private String describe(List<Row> rows) {
		StringBuilder text = new StringBuilder();
		for (Row row : rows) {
			Own own = owns[row.item];
			text.append(row.item).append('x').append(row.quantity).append('@').append(row.price / 1000).append(row.manual ? "m" : "")
					.append(own.kind == PERCENT ? " -" + own.percent + "%" : own.kind == FREE ? " " + own.n + "+" + own.m
							: own.kind == STEPS ? " 2:" + own.percent : "").append("; ");
		}
		for (Rule rule : rules) {
			text.append(" [").append(rule.id).append(" p").append(rule.priority).append(" N").append(rule.n).append(' ')
					.append(rule.percent == null ? "free" : rule.percent + "%").append(" A").append(rule.buy)
					.append(rule.with == null ? "" : " +" + rule.with).append(" B").append(rule.gift)
					.append(']');
		}
		return text.toString();
	}

	@Test
	@DisplayName("6,000 drawn carts: the total and what each offer says, as the calculator written apart; the same in any order of the lines;"
			+ " a line holds the gift of one offer; every kind of case is met")
	void drawnCarts() throws Exception {
		Random random = new Random(20261225);
		int gifts = 0, kept = 0, typed = 0, available = 0, several = 0, moved = 0, pairs = 0;
		for (int world = 0; world < 600; world++) {
			world(random);
			for (int c = 0; c < 10; c++) {
				List<Row> rows = cart(random);
				long total = total(rows, owns, rules);
				Map<Long, String> expected = expected();
				String cart = describe(rows);
				CartItemDTO[] lines = sent(rows);
				double sum = 0;
				for (Row row : rows) {
					sum += row.price / 1000.0 * row.quantity;
				}
				CartCalculateResponseDTO answer = f.engine.calculateCartPromotion(sum, new ArrayList<>(List.of(lines)), codes(), null, null,
						null);
				assertEquals(total / 1000.0, f.paid(answer, lines), 1e-9, cart);
				assertEquals(expected, said(answer), cart);
				long before = 0;
				for (int i = 0; i < lines.length; i++) {
					PriceCalculateResponseDTO line = answer.getLineResults().get(i);
					Row row = rows.get(i);
					assertEquals(row.holding, line.getGiftQuantity() != null, cart + " line " + i);
					assertEquals(Math.round(row.paid), Math.round(f.paid(answer, i, lines[i]) * 1000), cart + " line " + i);
					Row alone = new Row();
					alone.item = row.item;
					alone.quantity = row.quantity;
					alone.price = row.price;
					alone.manual = row.manual;
					alone(alone, owns[row.item]);
					before += alone.paid;
				}
				moved += before != total ? 1 : 0;
				// any order of the lines
				List<Row> turned = new ArrayList<>(rows);
				Collections.shuffle(turned, random);
				CartItemDTO[] other = sent(turned);
				CartCalculateResponseDTO again = f.engine.calculateCartPromotion(sum, new ArrayList<>(List.of(other)), codes(), null, null,
						null);
				assertEquals(total / 1000.0, f.paid(again, other), 1e-9, "another order: " + cart);
				assertEquals(expected, said(again), "another order: " + cart);
				for (Rule rule : rules) {
					gifts += rule.given;
					pairs += rule.with != null ? rule.given : 0;
					kept += rule.kept;
					typed += rule.typed;
					available += rule.available;
				}
				several += rules.stream().filter(rule -> rule.given > 0).count() > 1 ? 1 : 0;
			}
		}
		assertTrue(gifts > 1500 && pairs > 300 && kept > 100 && typed > 100 && available > 500 && several > 100 && moved > 1500,
				"gifts " + gifts + ", of \"A + B gives C\" " + pairs + ", kept at its own price " + kept + ", typed " + typed + ", to add " + available
						+ ", carts with the gifts of several offers " + several + ", carts an offer changed " + moved);
		System.out.println("LINKED DRAWN: 6000 carts, gifts " + gifts + ", of \"A + B gives C\" " + pairs + ", kept at its own price " + kept + ", lost to a typed discount "
				+ typed + ", to add " + available + ", carts with the gifts of several offers " + several + ", carts an offer changed "
				+ moved);
	}
}
