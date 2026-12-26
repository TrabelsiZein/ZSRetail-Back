package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionFreeOffers.WORK;
import static com.digithink.zsretail.store.service.PromotionRules.OLDEST_LAST;
import static com.digithink.zsretail.store.service.PromotionRules.PUBLIC;
import static com.digithink.zsretail.store.service.PromotionRules.blankToNull;
import static com.digithink.zsretail.store.service.PromotionRules.cheapestFirst;
import static com.digithink.zsretail.store.service.PromotionRules.lineDiscount;
import static com.digithink.zsretail.store.service.PromotionRules.paidPieces;
import static com.digithink.zsretail.store.service.PromotionRules.takenByPieces;
import static com.digithink.zsretail.store.service.PromotionRules.valueOf;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.utils.PromotionOffer;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO;
import com.digithink.zsretail.store.dto.CrossProductAdjustmentDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;
import com.digithink.zsretail.store.service.PromotionCalculationService.Cart;
import com.digithink.zsretail.store.service.PromotionCalculationService.CartLine;
import com.digithink.zsretail.store.service.PromotionLinePrice.ItemPromotions;
import com.digithink.zsretail.store.service.PromotionReads.Reads;

/**
 * 3.12.0, topic 3 (the promotion engine in several files): "buy A, get B": the offers a cart buys (crossOffers), the one each
 * item B has and the pieces it gives on each line (giveCross), the choice between offers of one priority (chooseOffers), and
 * the messages of the cart pass (crossMessages).
 */
final class PromotionCrossOffers {

	private final PromotionCalculationService engine;

	PromotionCrossOffers(PromotionCalculationService engine) {
		this.engine = engine;
	}

	// ─── 3.12.0 (ZEN, topic 2, step 5): "buy A, get B", decided here with the line's other prices ─────────────

	/** A "buy A, get B" some line of the cart buys: its promotion, the items that buy, what it gives. */
	static final class CrossOffer {
		final Promotion promotion;
		/** The ERP item number it gives any variant of; null: one item. */
		final String navItemNo;
		final Set<Long> buying;

		CrossOffer(Promotion promotion, String navItemNo, Set<Long> buying) {
			this.promotion = promotion;
			this.navItemNo = navItemNo;
			this.buying = buying;
		}

		boolean free() {
			return promotion.getBenefitType() == PromotionBenefitType.FREE_QUANTITY;
		}

		boolean givesOn(Item item) {
			return navItemNo != null ? navItemNo.equals(blankToNull(item.getNavItemNo()))
					: promotion.getGetItem().getId().equals(item.getId());
		}

		/** floor(Q / N), Q the whole pieces of every line that buys (3.1.0, rule 6a). */
		int entitled(int pieces) {
			return PromotionOffer.entitled(promotion.getMinimumQuantity(), pieces);
		}

		/** The pieces of B it gives a benefit on: its free pieces, or the pieces at its discount. */
		int units(List<CartLine> lines) {
			int entitled = entitled(lines.stream().filter(line -> buying.contains(line.item.getId())).mapToInt(CartLine::pieces).sum());
			return free() ? PromotionOffer.freeUnits(entitled, promotion.getFreeQuantity()) : entitled;
		}

		/** Its percentage, or its amount at most the piece's price, on so many pieces, as the till counted it. */
		double discount(CartLine line, Double unitPrice, int pieces) {
			int vat = line.item.getDefaultVAT() != null ? line.item.getDefaultVAT() : 0;
			double unit = (unitPrice != null ? unitPrice : 0.0) * (1 + (vat / 100.0));
			return Quantities.roundAmount(pieces * (promotion.getBenefitType() == PromotionBenefitType.PERCENTAGE_DISCOUNT
					? unit * promotion.getDiscountPercentage() / 100 : Math.min(promotion.getDiscountAmount(), unit)));
		}
	}

	/** Items B linked by an offer that may give to several of them, with their lines: worked out once, whatever the ways tried. */
	static final class Linked {
		/** Those with several offers to choose from; how many choices that makes (Integer.MAX_VALUE: too many to count). */
		final List<Long> several;
		final int choices;
		final List<CartLine> lines;
		/** The lines an offer may give to, the cheapest piece first. */
		final List<CartLine> cheapest;

		Linked(Cart cart, List<Long> items) {
			several = items.stream().filter(id -> cart.on.get(id).size() > 1).collect(Collectors.toList());
			choices = (int) several.stream().mapToLong(id -> cart.on.get(id).size()).reduce(1, (a, b) -> Math.min(a * b, Integer.MAX_VALUE));
			lines = cart.lines.stream().filter(line -> items.contains(line.item.getId())).collect(Collectors.toList());
			cheapest = cheapestFirst(lines).stream().filter(line -> line.pieces() > 0 && !line.manual).collect(Collectors.toList());
		}
	}

	/**
	 * The "buy A, get B" each item of the cart has, on its lines (found.cross, crossFree, crossAmount). One offer per item B: the
	 * highest priority, then the lowest amount to pay, then the smallest id. Never on a line a "buy N, get M free" takes.
	 */
	void giveCross(Cart cart, Map<CartLine, ItemPromotions> found, int most) {
		Map<Long, CrossOffer> choice = new HashMap<>();
		cart.on.forEach((id, offers) -> choice.put(id, offers.get(0)));
		OtherPrice other = (line, given) -> {
			ItemPromotions one = found.get(line);
			one.crossFree = given;
			try {
				return engine.linePrice.ownPrice(line.item, line.quantity, engine.reading.pricing(line.item, line.quantity, cart.reads), one);
			} finally {
				one.crossFree = 0;
			}
		};
		for (Linked items : cart.linked) {
			chooseOffers(cart, items, choice, most, () -> {
				giveCross(cart, found, items, choice, other);
				cart.priced += items.lines.size();
				return engine.freeOffers.paid(items.lines, found, cart.reads);
			});
			giveCross(cart, found, items, choice, other);
		}
		cart.chosen = choice;
	}

	/**
	 * Linked items with several offers of one priority: the choice that pays the least (total), the smallest ids first. Every
	 * choice, up to most; above, item after item, then two items together, until none pays less or most were tried.
	 */
	static void chooseOffers(Cart cart, Linked items, Map<Long, CrossOffer> choice, int most, Supplier<Long> total) {
		List<Long> several = items.several;
		if (several.isEmpty()) {
			return;
		}
		if (items.choices <= most) {
			tryOffers(cart, several, choice, total);
			return;
		}
		List<List<Long>> together = several.stream().map(java.util.Collections::singletonList).collect(Collectors.toList());
		for (int j = 1; j < several.size(); j++) {
			for (int i = 0; i < j; i++) {
				together.add(List.of(several.get(i), several.get(j)));
			}
		}
		long least = Long.MAX_VALUE;
		int tried = 0, still = 0; // still: how many in a row changed nothing
		for (int at = 0; still < together.size() && (at < several.size() || tried < most); at++) {
			List<Long> some = together.get(at % together.size());
			long pays = tryOffers(cart, some, choice, total);
			tried += some.stream().mapToInt(id -> cart.on.get(id).size()).reduce(1, (a, b) -> a * b);
			still = pays < least ? 1 : still + 1;
			least = pays;
		}
	}

	private static long tryOffers(Cart cart, List<Long> items, Map<Long, CrossOffer> choice, Supplier<Long> total) {
		int ways = items.stream().mapToInt(id -> cart.on.get(id).size()).reduce(1, (a, b) -> a * b);
		Map<Long, CrossOffer> best = null;
		long least = 0;
		for (int way = 0; way < ways; way++) {
			int rest = way;
			for (int i = items.size() - 1; i >= 0; i--) {
				List<CrossOffer> offers = cart.on.get(items.get(i));
				choice.put(items.get(i), offers.get(rest % offers.size()));
				rest /= offers.size();
			}
			long pays = total.get();
			if (best == null || pays < least) {
				least = pays;
				best = new HashMap<>(choice);
			}
		}
		choice.putAll(best);
		return least;
	}

	/** The choices between offers of one priority tried for linked items: for each way of settle, few when it has many lines; and for the cart settled. */
	static final int EVERY_CHOICE = 64, FEW_CHOICES = 16, LAST_CHOICE = 1_024;

	/**
	 * The choices tried once the cart is settled, for its "buy A, get B" alone and again with the member's and the convention's
	 * prices: each time a quarter of WORK at most for the whole cart, a choice pricing every line so many times.
	 */
	static int choices(Cart cart, int most, int times) {
		return Math.max(1, Math.min(most, WORK / 4 / (Math.max(1, cart.lines.size()) * times * Math.max(1, cart.linked.size()))));
	}

	/** A line's price without its "buy A, get B": of all its pieces (given 0), or of those left beside so many given ones. */
	interface OtherPrice {
		PriceCalculateResponseDTO of(CartLine line, int given);
	}

	/**
	 * Each offer's pieces on its lines, the cheapest piece first (cheapestFirst), at most a line's whole pieces. Free pieces first,
	 * then the discounts: taken only when the given pieces take strictly more money off than the line's other price (other) on all
	 * of them; else they go to the next line. An ERP discount is compared as the item's own. One discount per piece, as a linked
	 * offer's gift (3.12.0): the line's other pieces keep their other price. So the pieces no line took go back to the lines
	 * that kept their other price, when the line then pays less (3 at 100 with 20 % of their own, one at -50 %: 80 + 80 + 50).
	 */
	void giveCross(Cart cart, Map<CartLine, ItemPromotions> found, Linked items, Map<Long, CrossOffer> choice, OtherPrice other) {
		items.lines.forEach(line -> found.get(line).clearCross());
		List<CartLine> open = new ArrayList<>(items.cheapest);
		open.removeIf(line -> takenByPieces(found.get(line)));
		Map<CrossOffer, Integer> left = new HashMap<>(cart.units);
		for (CartLine line : open) {
			CrossOffer offer = choice.get(line.item.getId());
			int pieces = Math.min(left.get(offer), line.pieces());
			if (offer.free() && pieces > 0) {
				found.get(line).cross = offer;
				found.get(line).crossFree = pieces;
				left.merge(offer, -pieces, Integer::sum);
			}
		}
		for (CartLine line : open) {
			CrossOffer offer = choice.get(line.item.getId());
			int pieces = Math.min(left.get(offer), line.pieces());
			if (offer.free() || pieces == 0) {
				continue;
			}
			PriceCalculateResponseDTO held = other.of(line, 0); // at its ERP price, with its ERP discount or the item's own, as any other
			double money = offer.discount(line, held.getUnitPrice(), pieces);
			if (money <= Quantities.roundAmount(lineDiscount(held, line.item, line.quantity))) {
				found.get(line).crossLeft = offer;
				continue;
			}
			discounted(line, found.get(line), offer, pieces, other);
			left.merge(offer, -pieces, Integer::sum);
		}
		for (CartLine line : open) {
			ItemPromotions one = found.get(line);
			CrossOffer offer = one.crossLeft;
			int pieces = offer == null ? 0 : Math.min(left.get(offer), line.pieces());
			if (pieces == 0 || paidPieces(line.quantity, pieces).signum() == 0) {
				continue; // every piece given: compared above
			}
			double held = Quantities.roundAmount(lineDiscount(other.of(line, 0), line.item, line.quantity));
			discounted(line, one, offer, pieces, other);
			if (one.crossAmount <= held) {
				one.clearCross();
				one.crossLeft = offer;
				continue;
			}
			one.crossLeft = null;
			one.crossLast = true;
			left.merge(offer, -pieces, Integer::sum);
		}
	}

	/** So many pieces of the line at the offer's discount, the others at the line's other price: one amount for the line. */
	private static void discounted(CartLine line, ItemPromotions found, CrossOffer offer, int pieces, OtherPrice other) {
		PriceCalculateResponseDTO beside = other.of(line, pieces);
		double others = lineDiscount(beside, line.item, paidPieces(line.quantity, pieces));
		found.cross = offer;
		found.crossAmount = Quantities.roundAmount(offer.discount(line, beside.getUnitPrice(), pieces) + others);
		found.crossOthers = others > 0 ? beside : null;
	}

	// ─── Cross-Product Promotions ("buy N of A → benefit on Z") ─────────────────

	/**
	 * The public "buy A, get B" promotions some line of the cart buys, those of a code not given, or not of the day or hour, left
	 * out: the highest priority first, then the smallest id. The article given never buys: a famille or a group that holds it
	 * would give itself. One query, and the cart's items.
	 */
	List<CrossOffer> crossOffers(List<CartCalculateRequestDTO.CartItemDTO> cartItems, List<String> codes, Reads reads) {
		List<CrossOffer> offers = new ArrayList<>();
		if (cartItems == null || cartItems.isEmpty()) {
			return offers;
		}
		List<Promotion> promotions = new ArrayList<>(engine.promotionRepository.findActiveCrossProductPromotions(reads.today));
		if (promotions.isEmpty()) {
			return offers;
		}
		promotions.sort(Comparator.comparingInt(PromotionRules::priority).thenComparing(OLDEST_LAST).reversed());
		List<Item> items = engine.itemRepository.findAllById(cartItems.stream().map(CartCalculateRequestDTO.CartItemDTO::getItemId)
				.filter(id -> id != null).distinct().collect(Collectors.toList()));
		reads.expect(items);
		LocalTime now = LocalTime.now();
		reads.linked = engine.gifts.offers(promotions, codes, now, reads); // 3.12.0: the linked offers come with the same query
		for (Promotion p : promotions) {
			// 3.6.0, B2: public only (a reserved one is refused at the save)
			if (!PUBLIC.test(p) || p.getPromotionType() != com.digithink.zsretail.core.model.enumeration.PromotionType.QUANTITY_PROMOTION
					|| p.getMinimumQuantity() == null || p.getMinimumQuantity() <= 0 || !engine.reading.passesCodeFilter(p, codes)
					|| !engine.reading.passesTimeFilter(p, now) || !engine.reading.passesDayFilter(p, reads.today.getDayOfWeek())) {
				continue;
			}
			// 3.1.0 (ZEN): the benefit on one item, or on any variant of an ERP item number
			String navItemNo = p.getGetItem() == null ? blankToNull(p.getGetNavItemNo()) : null;
			boolean free = p.getBenefitType() == PromotionBenefitType.FREE_QUANTITY;
			if (navItemNo == null && (p.getGetItem() == null || p.getGetItem().getId() == null)
					|| (free ? PromotionOffer.freeUnits(1, p.getFreeQuantity()) <= 0 : valueOf(p) <= 0)) {
				continue;
			}
			CrossOffer offer = new CrossOffer(p, navItemNo, new HashSet<>());
			items.stream().filter(item -> !offer.givesOn(item) && engine.reading.matchesBuyTarget(p, item, reads.today, reads))
					.forEach(item -> offer.buying.add(item.getId()));
			if (!offer.buying.isEmpty()) {
				offers.add(offer);
			}
		}
		return offers;
	}

	/**
	 * The answer's list of the "buy A, get B" the cart gives. 3.12.0: for the messages only ("one more piece of B is free"): the
	 * benefit is in the lines' prices (lineResults). An offer is left out when another one is on every B of the cart. cart, found: null for a cart of one line.
	 */
	List<CrossProductAdjustmentDTO> crossMessages(List<CartCalculateRequestDTO.CartItemDTO> cartItems, List<CrossOffer> offers,
			Cart cart, Map<CartLine, ItemPromotions> found) {
		List<CrossProductAdjustmentDTO> messages = new ArrayList<>();
		Set<String> said = new HashSet<>();
		for (CrossOffer offer : offers) {
			Promotion p = offer.promotion;
			// 2.2.1: a buy line with a quantity not whole (0.2 L) never counts
			int entitled = offer.entitled(cartItems.stream().filter(line -> offer.buying.contains(line.getItemId())
					&& line.getQuantity() != null && line.getQuantity().signum() > 0 && Quantities.isWhole(line.getQuantity()))
					.mapToInt(line -> line.getQuantity().intValue()).sum());
			if (entitled <= 0) {
				continue;
			}
			List<CartLine> given = cart == null ? List.of()
					: cart.lines.stream().filter(line -> !line.manual && offer.givesOn(line.item)).collect(Collectors.toList());
			List<CartLine> its = given.stream().filter(line -> cart.chosen.get(line.item.getId()) == offer).collect(Collectors.toList());
			if (given.isEmpty() ? !said.add(offer.navItemNo != null ? "nav:" + offer.navItemNo : "id:" + p.getGetItem().getId())
					: its.isEmpty()) {
				continue;
			}
			CrossProductAdjustmentDTO adj = new CrossProductAdjustmentDTO();
			adj.setPromotionId(p.getId());
			adj.setPromotionName(p.getName());
			adj.setPromotionCode(p.getCode());
			adj.setBenefitType(p.getBenefitType().name());
			if (offer.navItemNo == null) {
				adj.setGetItemId(p.getGetItem().getId());
				adj.setGetItemName(p.getGetItem().getName());
			} else {
				adj.setGetItemName(given.isEmpty() ? navItemName(offer.navItemNo) : given.get(0).item.getName());
			}
			adj.setInCart(cart != null && cart.lines.stream().anyMatch(line -> offer.givesOn(line.item)));
			if (offer.free()) {
				int units = PromotionOffer.freeUnits(entitled, p.getFreeQuantity());
				// The pieces of B still to scan (2026-10-12); none when a "buy N, get M free" has its line: they would not be free
				adj.setFreeQuantityAvailable(its.stream().anyMatch(line -> takenByPieces(found.get(line))) ? 0
						: units - its.stream().map(line -> found.get(line)).filter(f -> f.cross == offer).mapToInt(f -> f.crossFree).sum());
			}
			messages.add(adj);
		}
		return messages;
	}

	/** 3.1.0: the name of an ERP item number no line of the cart carries (the hint "scan X"); the number without one. */
	private String navItemName(String navItemNo) {
		List<Object[]> names = engine.itemRepository.findNavItemNames(java.util.Collections.singleton(navItemNo));
		return names.isEmpty() || names.get(0)[1] == null ? navItemNo : (String) names.get(0)[1];
	}
}
