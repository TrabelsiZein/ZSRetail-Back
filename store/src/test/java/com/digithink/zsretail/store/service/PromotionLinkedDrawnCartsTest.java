package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.model.enumeration.PromotionAfterLast;
import com.digithink.zsretail.core.model.enumeration.PromotionPartLevel;
import com.digithink.zsretail.core.model.enumeration.PromotionPartRole;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.LinkedOfferDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;

/**
 * 3.12.0, the linked offers (docs/modules/promotion.md, "Linked offers"), on drawn carts: what the engine answers against a
 * calculator written apart, piece by piece, in millimes, that knows nothing of the engine. 8 items (famille F1: 1 to 3, F2: 4
 * to 6, none: 7 and 8), each with nothing, a percentage, a "buy N, get M free" or a progressive promotion of its own; 1 to 3
 * offers, "for N pieces of A, one piece of B" (free or at a percentage, A and B by familles or by articles, overlapping or
 * not, of different priorities), "A + B gives C free" (once per ticket) and, one in three, by the ticket's amount; carts of 1 to 6 lines, each item once, some with a discount typed by hand. An item without a
 * "buy N, get M free" nor a progressive promotion may also have a discount of its own, a price for members and one for a
 * convention: a ticket has a member, a card, both or none. The total, what
 * each offer says (given, kept at its own price, lost to a typed discount, still to add), and the same in any order of the
 * lines; with one offer, the same total with the pieces of each line on several lines.
 */
class PromotionLinkedDrawnCartsTest {

	private static final int[] PRICES = { 10, 20, 30, 40, 50, 60, 80, 100 };
	private static final int NONE = 0, PERCENT = 1, FREE = 2, STEPS = 3, AMOUNT = 4, PER_PIECE = 5;
	private static final long MEMBER = 7L;
	private static final String CARD = "C-9";

	/** The promotion of an item: its kind; the percentage, or N and M. */
	private static final class Own {
		int kind, percent, n, m;
		/** Percentages: the item's own discount, the members' price, the convention's; 0: none. */
		int discount, member, card;
	}

	/** An offer for the calculator. */
	private static final class Rule {
		long id;
		int priority, n;
		Integer percent; // null: free
		final Set<Integer> buy = new TreeSet<>(), gift = new TreeSet<>();
		/** "A + B gives C free": B; null: "for N pieces of A, one piece of B". */
		Set<Integer> with;
		/** By the ticket's amount (nothing to buy), in millimes; null: another offer. */
		Long amount;
		int given, kept, typed, available;
		long missing;
	}

	/** A line for the calculator. */
	private static final class Row {
		int item, quantity, used;
		long price, paid, worth;
		boolean manual, taken, holding;
		/** What the discount typed by hand takes off, in millimes; null: the till did not say it. */
		Long typed;
		/** The ticket's member, its card: the prices the line may have. */
		boolean member, card;
	}

	// ─── The calculator ────────────────────────────────────────────

	/** These pieces of a line at their best discount: the item's own, its promotion, the members' or the convention's; one of them. */
	private static long best(Row row, Own own, int pieces) {
		long gross = row.price * pieces;
		long off = gross * own.discount / 100;
		if (!row.manual) {
			off = Math.max(off, own.kind == PERCENT ? gross * own.percent / 100
					: own.kind == AMOUNT ? Math.min(gross, own.percent * 1000L)
							: own.kind == PER_PIECE ? Math.min(gross, own.percent * 1000L * pieces) : 0);
			off = Math.max(off, row.member ? gross * own.member / 100 : 0);
			off = Math.max(off, row.card ? gross * own.card / 100 : 0);
		}
		return gross - off;
	}

	/** What the line pays without any offer, in millimes; taken: an "N+M" that gives a free piece or a progressive promotion has it. */
	private static void alone(Row row, Own own) {
		row.paid = best(row, own, row.quantity);
		row.taken = false;
		if (row.manual) {
			return;
		}
		if (own.kind == FREE) {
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

	/** What a line counts for a ticket's amount: what the customer pays. */
	private static long counts(Row row) {
		return !row.manual ? row.paid : row.typed == null ? 0 : Math.max(0, row.price * row.quantity - row.typed);
	}

	/**
	 * The order of the pieces an offer chooses from: what the customer pays for one, a typed discount in it; at one price the one with a
	 * typed discount; then the article (its own discount, its number), the pieces of the line, the amount typed. Never the place.
	 */
	private static Comparator<Row> cheapest(Own[] owns) {
		return Comparator.comparingLong((Row row) -> row.worth).thenComparing(row -> !row.manual).thenComparingInt(row -> owns[row.item].discount)
				.thenComparingInt(row -> row.item).thenComparingInt(row -> row.quantity);
	}

	/** The offers by the ticket's amount, after the others: one piece, the cheapest; every offer already given keeps its amount. */
	private static void byAmount(List<Row> rows, Own[] owns, List<Rule> order) {
		Map<Rule, Long> pays = new LinkedHashMap<>(); // the ones given: what their piece pays
		for (Rule rule : order) {
			if (rule.amount == null) {
				continue;
			}
			rule.given = rule.kept = rule.typed = rule.available = 0;
			rule.missing = 0;
			long all = rows.stream().mapToLong(row -> counts(row)).sum();
			Row row = rows.stream().filter(one -> !one.taken && !one.holding && rule.gift.contains(one.item) && one.used < one.quantity)
					.min(cheapest(owns)).orElse(null);
			if (row == null) {
				rule.available = all >= rule.amount ? 1 : 0;
				continue;
			}
			long own = counts(row);
			long given = best(row, owns[row.item], row.quantity - 1) + (rule.percent == null ? 0 : row.price * (100 - rule.percent) / 100);
			boolean better = !row.manual && given < row.paid;
			long gift = !better ? Math.round(own / (double) row.quantity) : rule.percent == null ? 0 : row.price * (100 - rule.percent) / 100;
			long after = all - own + (better ? given : own);
			long missing = rule.amount - (after - gift);
			for (Map.Entry<Rule, Long> one : pays.entrySet()) {
				missing = better ? Math.max(missing, one.getKey().amount - (after - one.getValue())) : missing;
			}
			if (missing > 0) {
				rule.missing = missing;
				continue;
			}
			row.used++;
			if (better) {
				row.paid = given;
				row.holding = true;
				rule.given = 1;
				pays.put(rule, gift);
			} else if (row.manual) {
				rule.typed = 1;
			} else {
				rule.kept = 1;
			}
		}
	}

	/** The cart's total in millimes; each rule filled with what it did. */
	private static long total(List<Row> rows, Own[] owns, List<Rule> rules) {
		for (Row row : rows) {
			alone(row, owns[row.item]);
			row.worth = Math.round((row.manual && row.typed != null ? counts(row) : row.paid) / (double) row.quantity);
			row.used = 0;
			row.holding = false;
		}
		List<Rule> order = new ArrayList<>(rules);
		order.sort(Comparator.comparingInt((Rule rule) -> -rule.priority).thenComparingLong(rule -> rule.id));
		for (Rule rule : order) {
			if (rule.amount != null) {
				continue;
			}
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
			pieces.sort(cheapest(owns));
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
				long with = best(row, owns[row.item], row.quantity - given) // one discount per piece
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
		byAmount(rows, owns, order);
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
			} else if (kind < 13) {
				own.kind = kind == 11 ? AMOUNT : PER_PIECE;
				own.percent = 5;
				f.onItem(f.fixed("A" + id, PromotionScope.ITEM, 5), id).setDiscountPerPiece(kind == 11 ? null : true);
			}
			if (own.kind != FREE && own.kind != STEPS) {
				own.discount = random.nextInt(4) == 0 ? new int[] { 10, 20, 40 }[random.nextInt(3)] : 0;
				own.member = random.nextInt(3) == 0 ? new int[] { 20, 30, 50 }[random.nextInt(3)] : 0;
				own.card = random.nextInt(3) == 0 ? new int[] { 20, 30, 50 }[random.nextInt(3)] : 0;
				if (own.discount > 0) {
					f.itemDiscount("I" + id, own.discount);
				}
				if (own.member > 0) {
					f.onItem(f.percent("M" + id, PromotionScope.ITEM, own.member), id).setMemberOnly(true);
				}
				if (own.card > 0) {
					f.onItem(f.percent("C" + id, PromotionScope.ITEM, own.card), id).setConventionId(1L);
				}
			}
		}
		people();
		int offers = 1 + random.nextInt(4);
		for (int o = 0; o < offers; o++) {
			Rule rule = new Rule();
			rule.n = 1 + random.nextInt(3);
			rule.percent = random.nextInt(3) == 0 ? null : new int[] { 20, 50, 100 }[random.nextInt(3)];
			rule.priority = random.nextInt(3) == 0 ? 5 : 0;
			Promotion p = f.linked("L" + o, rule.n, rule.percent == null ? null : Double.valueOf(rule.percent));
			p.setPriority(rule.priority);
			rule.id = p.getId();
			if (random.nextInt(3) == 0) { // by the ticket's amount
				rule.amount = 1000L * 10 * (1 + random.nextInt(40));
				p.setMinimumQuantity(1);
				p.setMinimumAmount(rule.amount / 1000.0);
				part(random, p, PromotionPartRole.GIFT, rule.gift);
				rules.add(rule);
				continue;
			}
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

	/** The member MEMBER and the card CARD of the convention 1. */
	private void people() throws Exception {
		LoyaltyMember member = new LoyaltyMember();
		member.setId(MEMBER);
		member.setActive(true);
		f.inject("memberPromotions", new MemberPromotions(id -> id == MEMBER ? member : null, LoyaltyProgram::new, () -> true));
		Convention convention = new Convention();
		convention.setId(1L);
		convention.setCode("CONV");
		convention.setName("CONV");
		convention.setStatus(ConventionStatus.ACTIVE);
		convention.setStartDate(LocalDate.now());
		ConventionCard card = new ConventionCard();
		card.setCardNumber(CARD);
		card.setStatus(ConventionCardStatus.ACTIVE);
		card.setConvention(convention);
		f.inject("conventionResolver", new ConventionResolver(PromotionEngineFixture.stub(ConventionCardRepository.class,
				(method, a) -> Optional.of(card)), PromotionEngineFixture.stub(ConventionRepository.class,
						(method, a) -> Optional.of(convention)), () -> true, LocalDate::now));
	}

	private CartCalculateResponseDTO price(List<Row> rows, CartItemDTO[] lines, double sum) {
		return f.engine.calculateCartPromotion(sum, new ArrayList<>(List.of(lines)), codes(), null, rows.get(0).card ? CARD : null,
				rows.get(0).member ? MEMBER : null);
	}

	/** The same pieces, each line cut in several. */
	private static List<Row> cut(List<Row> rows, Random random) {
		List<Row> parts = new ArrayList<>();
		for (Row row : rows) {
			for (int left = row.quantity; left > 0;) {
				Row part = new Row();
				part.item = row.item;
				part.price = row.price;
				part.manual = row.manual;
				part.member = row.member;
				part.card = row.card;
				part.quantity = 1 + random.nextInt(left);
				left -= part.quantity;
				part.typed = row.typed == null ? null : (Long) (row.typed / row.quantity * part.quantity);
				parts.add(part);
			}
		}
		Collections.shuffle(parts, random);
		return parts;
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
		boolean member = random.nextInt(3) == 0, card = random.nextInt(4) == 0;
		int size = 1 + random.nextInt(6);
		for (int i = 0; i < size; i++) {
			Row row = new Row();
			row.item = ids.get(i);
			row.quantity = 1 + random.nextInt(4);
			row.price = prices[row.item];
			row.manual = random.nextInt(10) == 0;
			row.typed = row.manual && random.nextInt(4) > 0 ? (Long) (row.price / 10 * (1 + random.nextInt(5)) * row.quantity) : null;
			row.member = member;
			row.card = card;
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
			lines[i].setManualDiscountAmount(row.typed == null ? null : (Double) (row.typed / 1000.0));
		}
		return lines;
	}

	/** What the engine says of the offers: promotion id -> given, kept, typed, available, missing. */
	private static Map<Long, String> said(CartCalculateResponseDTO cart) {
		Map<Long, String> said = new TreeMap<>();
		if (cart.getLinkedOffers() != null) {
			for (LinkedOfferDTO offer : cart.getLinkedOffers()) {
				said.put(offer.getPromotionId(), offer.getGiven() + " " + offer.getKeptOwnPrice() + " " + offer.getTypedDiscount() + " "
						+ offer.getAvailable() + " " + (offer.getMissingAmount() == null ? 0 : Math.round(offer.getMissingAmount() * 1000)));
			}
		}
		return said;
	}

	/** The item each offer names for a piece kept at its own price: one exactly when it says such a piece. */
	private static String keptOn(CartCalculateResponseDTO cart) {
		StringBuilder items = new StringBuilder();
		if (cart.getLinkedOffers() != null) {
			for (LinkedOfferDTO offer : cart.getLinkedOffers()) {
				assertEquals(offer.getKeptOwnPrice() > 0, offer.getKeptOwnPriceItemId() != null);
				items.append(offer.getPromotionId()).append(':').append(offer.getKeptOwnPriceItemId()).append(' ');
			}
		}
		return items.toString();
	}

	private Map<Long, String> expected() {
		Map<Long, String> said = new TreeMap<>();
		for (Rule rule : rules) {
			if (rule.given + rule.kept + rule.typed + rule.available + rule.missing > 0) {
				said.put(rule.id, rule.given + " " + rule.kept + " " + rule.typed + " " + rule.available + " " + rule.missing);
			}
		}
		return said;
	}

	private String describe(List<Row> rows) {
		StringBuilder text = new StringBuilder();
		for (Row row : rows) {
			Own own = owns[row.item];
			text.append(row.item).append('x').append(row.quantity).append('@').append(row.price / 1000).append(row.manual ? "m" + row.typed : "")
					.append(own.kind == PERCENT ? " -" + own.percent + "%" : own.kind == FREE ? " " + own.n + "+" + own.m
							: own.kind == STEPS ? " 2:" + own.percent : own.kind == AMOUNT ? " -5 once"
									: own.kind == PER_PIECE ? " -5 each" : "")
					.append(own.discount > 0 ? " own" + own.discount : "").append(row.member && own.member > 0 ? " member" + own.member : "")
					.append(row.card && own.card > 0 ? " card" + own.card : "").append("; ");
		}
		for (Rule rule : rules) {
			text.append(" [").append(rule.id).append(" p").append(rule.priority).append(" N").append(rule.n).append(' ')
					.append(rule.percent == null ? "free" : rule.percent + "%").append(" A").append(rule.buy)
					.append(rule.with == null ? "" : " +" + rule.with).append(rule.amount == null ? "" : " from " + rule.amount / 1000)
					.append(" B").append(rule.gift)
					.append(']');
		}
		return text.toString();
	}

	/** 2 to 7 lines, the same articles again and again, a discount typed on one line in four; whole: also those a count over the lines decides. */
	private List<Row> repeated(Random random, boolean whole) {
		int articles = 1 + random.nextInt(3);
		List<Integer> ids = new ArrayList<>();
		while (ids.size() < articles) {
			ids.add(1 + random.nextInt(PRICES.length));
		}
		boolean member = random.nextInt(3) == 0, card = random.nextInt(4) == 0;
		List<Row> rows = new ArrayList<>();
		for (int i = 2 + random.nextInt(6); i > 0; i--) {
			Row row = new Row();
			row.item = ids.get(random.nextInt(articles));
			int kind = owns[row.item].kind;
			if (!whole && (kind == FREE || kind == STEPS) && rows.stream().anyMatch(one -> one.item == row.item)) {
				continue; // counted over its lines: the calculator prices each line alone
			}
			row.quantity = 1 + random.nextInt(3);
			row.price = prices[row.item];
			row.manual = random.nextInt(4) == 0;
			row.typed = row.manual && random.nextInt(5) > 0 ? (Long) (1000L * random.nextInt((int) (row.price / 1000)) * row.quantity) : null;
			row.member = member;
			row.card = card;
			rows.add(row);
		}
		return rows;
	}

	private static double sum(List<Row> rows) {
		return rows.stream().mapToDouble(row -> row.price / 1000.0 * row.quantity).sum();
	}

	/** What the customer pays: a line with a typed discount less that discount. */
	private long pays(List<Row> rows, CartCalculateResponseDTO answer, CartItemDTO[] lines) throws Exception {
		long pays = 0;
		for (int i = 0; i < lines.length; i++) {
			Row row = rows.get(i);
			pays += row.manual && row.typed != null ? counts(row) : Math.round(f.paid(answer, i, lines[i]) * 1000);
		}
		return pays;
	}

	/** The same cart without this offer; null: without any of them. */
	private long without(Long offer, List<Row> rows, CartItemDTO[] lines) throws Exception {
		List<Promotion> off = new ArrayList<>();
		for (Rule rule : rules) {
			if (offer == null || rule.id == offer) {
				f.promotions.stream().filter(p -> p.getId() == rule.id).forEach(off::add);
			}
		}
		off.forEach(p -> p.setActive(false));
		try {
			return pays(rows, price(rows, lines, sum(rows)), lines);
		} finally {
			off.forEach(p -> p.setActive(true));
		}
	}

	@Test
	@DisplayName("Drawn carts with the same articles on several lines and discounts typed by hand: the calculator's total and messages, the"
			+ " same in any order of the lines, and never more than without the linked offers")
	void anyOrderAndNeverMore() throws Exception {
		Random random = new Random(20261227);
		int counted = 0, twins = 0, lost = 0, lower = 0, alone = 0, dearerThanWithoutOne = 0;
		String example = null;
		for (int world = 0; world < 900; world++) {
			world(random);
			for (int c = 0; c < 8; c++) {
				boolean whole = c % 2 == 1; // every kind of article on several lines: no calculator, the other rules all the same
				List<Row> rows = repeated(random, whole);
				CartItemDTO[] lines = sent(rows);
				CartCalculateResponseDTO answer = price(rows, lines, sum(rows));
				long pays = pays(rows, answer, lines);
				String cart = describe(rows);
				Map<Long, String> said = said(answer);
				if (!whole) {
					assertEquals(total(rows, owns, rules) / 1000.0, f.paid(answer, lines), 1e-9, cart);
					assertEquals(expected(), said, cart);
					counted++;
					lost += rules.stream().mapToInt(rule -> rule.typed).sum();
				}
				twins += rows.stream().map(row -> row.item).distinct().count() < rows.size() ? 1 : 0;
				for (int order = 0; order < 3; order++) {
					List<Row> turned = new ArrayList<>(rows);
					if (order == 0) {
						Collections.reverse(turned);
					} else {
						Collections.shuffle(turned, random);
					}
					CartItemDTO[] other = sent(turned);
					CartCalculateResponseDTO again = price(turned, other, sum(turned));
					assertEquals(pays, pays(turned, again, other), "another order: " + cart);
					assertEquals(said, said(again), "another order: " + cart);
					assertEquals(keptOn(answer), keptOn(again), "another order: " + cart);
				}
				long none = without(null, rows, lines);
				assertTrue(pays <= none, "more than without the linked offers, " + pays + " against " + none + ": " + cart);
				lower += pays < none ? 1 : 0;
				if (rules.size() == 1) {
					alone++;
				}
				for (Rule rule : rules.size() > 1 ? rules : List.<Rule>of()) { // the accepted limit: a line holds the gift of one offer
					long less = without(rule.id, rows, lines);
					if (less < pays) {
						dearerThanWithoutOne++;
						example = example == null || cart.length() < example.length() ? cart + " " + pays + " / " + less : example;
					}
				}
			}
		}
		System.out.println("LINKED DRAWN ANY ORDER: 7200 carts, " + twins + " with an article on several lines, " + counted + " by the calculator, "
				+ lost + " gifts lost to a typed discount, none more than without the linked offers, " + lower + " less; with several offers, "
				+ dearerThanWithoutOne + " times one offer less would pay less: " + example);
		assertTrue(twins > 4000 && counted > 3000 && lost > 300 && lower > 1500 && alone > 1000, twins + " " + counted + " " + lost + " " + lower + " " + alone);
	}

	@Test
	@DisplayName("6,000 drawn carts: the total and what each offer says, as the calculator written apart; the same in any order of the lines;"
			+ " a line holds the gift of one offer; every kind of case is met")
	void drawnCarts() throws Exception {
		Random random = new Random(20261225);
		int gifts = 0, kept = 0, typed = 0, available = 0, several = 0, moved = 0, pairs = 0, reserved = 0, onSeveral = 0, amounts = 0, severalAmounts = 0, missing = 0;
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
				CartCalculateResponseDTO answer = price(rows, lines, sum);
				assertEquals(total / 1000.0, f.paid(answer, lines), 1e-9, cart);
				assertEquals(expected, said(answer), cart);
				String keptOn = keptOn(answer);
				long before = 0;
				for (int i = 0; i < lines.length; i++) {
					PriceCalculateResponseDTO line = answer.getLineResults().get(i);
					Row row = rows.get(i);
					assertEquals(row.holding, line.getGiftQuantity() != null, cart + " line " + i);
					reserved += row.holding && (line.getMemberPrice() != null || line.getConventionId() != null) ? 1 : 0;
					assertEquals(Math.round(row.paid), Math.round(f.paid(answer, i, lines[i]) * 1000), cart + " line " + i);
					Row alone = new Row();
					alone.item = row.item;
					alone.quantity = row.quantity;
					alone.price = row.price;
					alone.manual = row.manual;
					alone.member = row.member;
					alone.card = row.card;
					alone(alone, owns[row.item]);
					before += alone.paid;
				}
				moved += before != total ? 1 : 0;
				// on the final ticket every offer by the amount that is given has its amount: the engine's own answers, no calculator
				int withAmount = 0;
				for (LinkedOfferDTO offer : answer.getLinkedOffers() == null ? List.<LinkedOfferDTO>of() : answer.getLinkedOffers()) {
					Rule rule = rules.stream().filter(one -> one.id == offer.getPromotionId()).findFirst().get();
					missing += offer.getMissingAmount() != null ? 1 : 0;
					if (rule.amount == null || offer.getGiven() == 0) {
						continue;
					}
					withAmount++;
					long ticket = 0;
					for (int i = 0; i < lines.length; i++) {
						Row row = rows.get(i);
						ticket += row.manual ? counts(row) : Math.round(f.paid(answer, i, lines[i]) * 1000);
						PriceCalculateResponseDTO line = answer.getLineResults().get(i);
						if (rule.percent != null && line.getGiftQuantity() != null && rule.id == line.getPromotionId()) {
							ticket -= row.price * (100 - rule.percent) / 100; // the piece given is left out (free: it pays nothing)
						}
					}
					assertTrue(ticket >= rule.amount, "given below its amount: " + cart);
				}
				amounts += withAmount;
				severalAmounts += withAmount > 0 && rules.stream().filter(rule -> rule.given > 0).count() > 1 ? 1 : 0;
				// any order of the lines
				List<Row> turned = new ArrayList<>(rows);
				Collections.shuffle(turned, random);
				CartItemDTO[] other = sent(turned);
				CartCalculateResponseDTO again = price(turned, other, sum);
				assertEquals(total / 1000.0, f.paid(again, other), 1e-9, "another order: " + cart);
				assertEquals(expected, said(again), "another order: " + cart);
				assertEquals(keptOn, keptOn(again), "another order: " + cart);
				// the pieces of each line on several lines: the gifts of one offer, free or not, the same total (an amount once for the
				// line is once for each of them: another total with or without the offer)
				if (rules.size() == 1 && rows.stream().noneMatch(row -> owns[row.item].kind == AMOUNT)) {
					List<Row> parts = cut(rows, random);
					CartItemDTO[] cut = sent(parts);
					assertEquals(total / 1000.0, f.paid(price(parts, cut, sum), cut), 1e-9, "on several lines: " + cart);
					onSeveral += rules.get(0).given > 0 ? 1 : 0;
				}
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
		System.out.println("LINKED DRAWN BY AMOUNT: given " + amounts + ", on a ticket with another offer's gift " + severalAmounts + ", missing " + missing);
		assertTrue(amounts > 500 && severalAmounts > 150 && missing > 500, "by amount " + amounts + ", " + severalAmounts + ", " + missing);
		assertTrue(reserved > 100 && onSeveral > 200 && gifts > 1500 && pairs > 300 && kept > 100 && typed > 100 && available > 500 && several > 100 && moved > 1500,
				"on a member's or a convention's line " + reserved + ", cut in several lines " + onSeveral + ", gifts " + gifts + ", of \"A + B gives C\" " + pairs + ", kept at its own price " + kept + ", typed " + typed + ", to add " + available
						+ ", carts with the gifts of several offers " + several + ", carts an offer changed " + moved);
		System.out.println("LINKED DRAWN: 6000 carts, on a member's or a convention's line " + reserved + ", cut in several lines "
				+ onSeveral + ", gifts " + gifts + ", of \"A + B gives C\" " + pairs + ", kept at its own price " + kept + ", lost to a typed discount "
				+ typed + ", to add " + available + ", carts with the gifts of several offers " + several + ", carts an offer changed "
				+ moved);
	}
}
