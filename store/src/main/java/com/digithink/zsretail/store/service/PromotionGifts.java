package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionRules.PUBLIC;
import static com.digithink.zsretail.store.service.PromotionRules.paidTtc;
import static com.digithink.zsretail.store.service.PromotionRules.takenByPieces;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.PromotionPart;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionPartLevel;
import com.digithink.zsretail.core.model.enumeration.PromotionPartRole;
import com.digithink.zsretail.core.service.PromotionLinkedRule;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO;
import com.digithink.zsretail.store.dto.LinkedOfferDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;
import com.digithink.zsretail.store.service.PromotionCalculationService.CartLine;
import com.digithink.zsretail.store.service.PromotionCalculationService.Priced;
import com.digithink.zsretail.store.service.PromotionCrossOffers.CrossOffer;
import com.digithink.zsretail.store.service.PromotionLinePrice.ItemPromotions;
import com.digithink.zsretail.store.service.PromotionReads.Reads;

/**
 * 3.12.0, the linked offers (docs/modules/promotion.md, "Linked offers"): "for N pieces of A, one piece of B free or at a
 * percentage", A and B each a list of articles, ERP item numbers, familles, sous-familles, sections, catégories or divisions
 * (Promotion.parts). Their own pass, once the cart is priced (every line at its best price, its "buy A, get B" given): an
 * offer changes no choice made before it, and a cart without one is priced as before, by the same queries (the offers come
 * with the query of "buy A, get B").
 * <ul>
 * <li>The offers one after the other: the highest priority, then the oldest. Public only, with their promo code, days and
 * hours.</li>
 * <li>An offer counts the whole pieces of the lines of A, whatever those lines take, and gives one piece of B for each N of
 * them. A piece is never both bought and given by one offer: where A and B share articles, a piece is given only when the
 * pieces left still buy it (60 + 40 + 30 of one group, N = 2: the piece at 30).</li>
 * <li>The gift is the cheapest piece of B by what it pays without the offer, then by the item: never by its place in the
 * cart. Never on a line an "N+M", a progressive promotion, a "buy A, get B" or another offer has: the next cheapest piece
 * then. A line with a discount typed by hand is not passed over: when its piece is the cheapest there is no gift
 * (TYPED_DISCOUNT), the discount must be taken off first.</li>
 * <li>The line that receives the gift: its other pieces at the line's public price (its promotion, the ERP's discount or
 * the item's own), as a line given a free piece by "buy A, get B". It is kept only when the line then pays less than it
 * paid (its member's or convention's price, or a promotion on the given piece itself): else the line keeps its price and
 * the offer is used all the same (OWN_PRICE_BETTER).</li>
 * <li>Offer 5, "A + B gives C free" (an offer with a second list to buy, parts BUY_2): one piece of A and one piece of B,
 * two different pieces, give one piece of C, free, once per ticket. The same rules for the gift: the cheapest piece of C
 * that is neither of the two (40 in A and C, 80 in B: no gift; with a piece of C at 30: the piece at 30).</li>
 * <li>The answer: free pieces as those of "buy A, get B" (freeQuantity, freePromotionId); a percentage as one amount for
 * the line under the offer's promotion; giftQuantity (and giftPercentage) on the line.</li>
 * </ul>
 */
final class PromotionGifts {

	/** What an offer did with a line it chose (Given.lines). */
	static final String GIVEN = "GIVEN", TYPED_DISCOUNT = "TYPED_DISCOUNT", OWN_PRICE_BETTER = "OWN_PRICE_BETTER";

	private final PromotionCalculationService engine;

	PromotionGifts(PromotionCalculationService engine) {
		this.engine = engine;
	}

	/** A linked offer of the request: its promotion and its parts, the codes of each level as the database compares them. */
	static final class Offer {
		final Promotion promotion;
		private final Map<PromotionPartRole, Map<PromotionPartLevel, Set<String>>> codes = new EnumMap<>(PromotionPartRole.class);

		Offer(Promotion promotion) {
			this.promotion = promotion;
			if (promotion.getParts() != null) {
				for (PromotionPart part : promotion.getParts()) {
					if (part.getPart() != null && part.getLevel() != null) {
						codes.computeIfAbsent(part.getPart(), role -> new EnumMap<>(PromotionPartLevel.class))
								.computeIfAbsent(part.getLevel(), level -> new HashSet<>()).add(PromotionLinkedRule.key(part.getCode()));
					}
				}
			}
		}

		/** The item is among the articles of this part. */
		boolean reaches(PromotionPartRole role, Item item) {
			Map<PromotionPartLevel, Set<String>> levels = codes.get(role);
			if (levels == null) {
				return false;
			}
			for (Map.Entry<PromotionPartLevel, Set<String>> level : levels.entrySet()) {
				String key = PromotionLinkedRule.key(PromotionLinkedRule.codeOf(level.getKey(), item));
				if (!key.isEmpty() && level.getValue().contains(key)) {
					return true;
				}
			}
			return false;
		}

		boolean free() {
			return promotion.getBenefitType() == PromotionBenefitType.FREE_QUANTITY;
		}

		/** Offer 5, "A + B gives C free": it has a second list to buy; one gift, once per ticket. */
		boolean pair() {
			return codes.containsKey(PromotionPartRole.BUY_2);
		}

		/**
		 * Offer 5: where the item counts: 0 in A only, 1 in B only, 2 in both, -1 in neither.
		 */
		int side(Item item) {
			boolean a = reaches(PromotionPartRole.BUY, item), b = reaches(PromotionPartRole.BUY_2, item);
			return a && b ? 2 : a ? 0 : b ? 1 : -1;
		}

		/**
		 * Offer 5: these pieces (of A only, of B only, of both) still hold one piece of A and another one of B, once a piece
		 * of this side is left out (-1: none).
		 */
		static boolean complete(int[] pieces, int without) {
			int a = pieces[0] - (without == 0 ? 1 : 0), b = pieces[1] - (without == 1 ? 1 : 0), both = pieces[2] - (without == 2 ? 1 : 0);
			return a + both >= 1 && b + both >= 1 && a + b + both >= 2;
		}

		/** N: the pieces of A that buy one gift. */
		int needed() {
			return promotion.getMinimumQuantity() != null && promotion.getMinimumQuantity() > 0 ? promotion.getMinimumQuantity() : 1;
		}

		/** The gifts these pieces buy, so many given already, so many of them among the pieces that buy. */
		int more(int bought, int given, int givenAmongBought) {
			return (bought - givenAmongBought) / needed() - given;
		}
	}

	/** What the offers did with a cart: what the answer says of each, and what each did with the lines it chose. */
	static final class Given {
		static final Given NONE = new Given();
		final List<LinkedOfferDTO> offers = new ArrayList<>();
		final Map<CartLine, Map<Long, String>> lines = new HashMap<>();

		private void note(CartLine line, Offer offer, String what) {
			lines.computeIfAbsent(line, l -> new LinkedHashMap<>()).put(offer.promotion.getId(), what);
		}
	}

	/**
	 * The linked offers among the promotions the query of "buy A, get B" returned (the highest priority first, then the oldest):
	 * public, of the codes given, of the day and the hour.
	 */
	List<Offer> offers(List<Promotion> promotions, List<String> codes, LocalTime now, Reads reads) {
		List<Offer> offers = new ArrayList<>();
		for (Promotion p : promotions) {
			if (Promotion.isLinked(p) && PUBLIC.test(p) && engine.reading.passesCodeFilter(p, codes)
					&& engine.reading.passesTimeFilter(p, now) && engine.reading.passesDayFilter(p, reads.today.getDayOfWeek())) {
				offers.add(new Offer(p));
			}
		}
		return offers;
	}

	/**
	 * A cart of one line an offer speaks of (the line buys a gift: its item is of A, with N pieces at least; offer 5: of A and
	 * of B, with two pieces): the line, to be
	 * priced as a cart, so that its own pieces may be given, or the piece to add is told. Null: priced alone, as before.
	 */
	List<CartLine> lineAlone(List<CartCalculateRequestDTO.CartItemDTO> sent, Reads reads) {
		if (reads.linked == null || reads.linked.isEmpty() || sent == null) {
			return null;
		}
		List<CartCalculateRequestDTO.CartItemDTO> usable = sent.stream().filter(line -> line != null && line.getItemId() != null
				&& line.getQuantity() != null && line.getQuantity().signum() > 0).collect(Collectors.toList());
		if (usable.size() != 1 || !Quantities.isWhole(usable.get(0).getQuantity())) {
			return null;
		}
		CartCalculateRequestDTO.CartItemDTO one = usable.get(0);
		Item item = engine.itemRepository.findById(one.getItemId()).orElse(null);
		int pieces = one.getQuantity().intValue();
		if (item == null || reads.linked.stream().noneMatch(offer -> offer.pair() ? pieces >= 2 && offer.side(item) == 2
				: pieces >= offer.needed() && offer.reaches(PromotionPartRole.BUY, item))) {
			return null;
		}
		reads.expect(List.of(item));
		List<CartLine> lines = new ArrayList<>();
		lines.add(new CartLine(item, one.getQuantity(), PromotionCalculationService.priceOf(one, item), 0, false, one.isManualDiscount()));
		return lines;
	}

	/**
	 * The offers' gifts on a cart that is priced: found, what the public run found for each line; prices, each line's price, where
	 * a line that receives a gift gets its new one. Nothing without an offer.
	 */
	Given give(List<CartLine> lines, Map<CartLine, ItemPromotions> found, Map<CartLine, Priced> prices, Reads reads) {
		if (reads.linked == null || reads.linked.isEmpty() || lines == null) {
			return Given.NONE;
		}
		Given given = new Given();
		Map<CartLine, Long> worth = new HashMap<>(); // what a piece of the line pays without any offer, in millimes
		for (CartLine line : lines) {
			if (line.pieces() > 0) {
				worth.put(line, Math.round(paidTtc(prices.get(line).answer, line.item, line.quantity) * 1000 / line.pieces()));
			}
		}
		Set<CartLine> holding = new HashSet<>(); // the lines that hold the gift of an offer
		Map<CartLine, Integer> used = new HashMap<>(); // the pieces an offer chose: given, or left at their own price
		for (Offer offer : reads.linked) {
			give(offer, lines, found, prices, reads, worth, holding, used, given);
		}
		return given;
	}

	private void give(Offer offer, List<CartLine> lines, Map<CartLine, ItemPromotions> found, Map<CartLine, Priced> prices, Reads reads,
			Map<CartLine, Long> worth, Set<CartLine> holding, Map<CartLine, Integer> used, Given given) {
		Set<CartLine> buying = new HashSet<>();
		int bought = 0;
		boolean pair = offer.pair();
		int[] sides = new int[3]; // offer 5: the pieces of A only, of B only, of both
		Map<CartLine, Integer> side = new HashMap<>();
		for (CartLine line : lines) {
			if (line.pieces() > 0 && offer.reaches(PromotionPartRole.BUY, line.item)) {
				buying.add(line);
				bought += line.pieces();
			}
			if (pair && line.pieces() > 0 && offer.side(line.item) >= 0) {
				side.put(line, offer.side(line.item));
				sides[offer.side(line.item)] += line.pieces();
			}
		}
		if (pair ? !Offer.complete(sides, -1) : bought < offer.needed()) {
			return;
		}
		List<CartLine> open = lines.stream().filter(line -> line.pieces() > 0 && !holding.contains(line) && !taken(found.get(line))
				&& offer.reaches(PromotionPartRole.GIFT, line.item))
				.sorted(Comparator.comparingLong((CartLine line) -> worth.get(line)).thenComparingInt(line -> line.index))
				.collect(Collectors.toList());
		Map<CartLine, Integer> chosen = new LinkedHashMap<>();
		int gifts = 0, amongBought = 0, typed = 0;
		CartLine typedOn = null;
		while (true) {
			CartLine next = null;
			for (CartLine line : open) { // the cheapest piece that leaves enough pieces to buy it
				if (line.pieces() - used.getOrDefault(line, 0) > 0 && (pair ? gifts == 0 && Offer.complete(sides, side.getOrDefault(line, -1))
						: offer.more(bought, gifts, amongBought + (buying.contains(line) ? 1 : 0)) > 0)) {
					next = line;
					break;
				}
			}
			if (next == null) {
				break;
			}
			gifts++;
			used.merge(next, 1, Integer::sum);
			if (buying.contains(next)) {
				amongBought++;
			}
			if (next.manual) { // not passed over: no gift while the discount typed by hand is on it
				typed++;
				typedOn = typedOn == null ? next : typedOn;
				given.note(next, offer, TYPED_DISCOUNT);
			} else {
				chosen.merge(next, 1, Integer::sum);
			}
		}
		int received = 0, kept = 0;
		for (Map.Entry<CartLine, Integer> one : chosen.entrySet()) {
			CartLine line = one.getKey();
			PriceCalculateResponseDTO with = answer(offer, line, one.getValue(), found.get(line), reads);
			if (PromotionFreeOffers.paid(line, with) < PromotionFreeOffers.paid(line, prices.get(line).answer)) {
				prices.put(line, new Priced(line.item, line.quantity, with, with));
				holding.add(line);
				received += one.getValue();
				given.note(line, offer, GIVEN);
			} else { // its own price is better: kept, and the offer is used
				kept += one.getValue();
				given.note(line, offer, OWN_PRICE_BETTER);
			}
		}
		int more = pair ? gifts == 0 ? 1 : 0 : offer.more(bought, gifts, amongBought); // offer 5: once per ticket
		if (received + kept + typed + more == 0) {
			return;
		}
		Promotion p = offer.promotion;
		LinkedOfferDTO said = new LinkedOfferDTO();
		said.setPromotionId(p.getId());
		said.setPromotionName(p.getName());
		said.setPromotionCode(p.getCode());
		said.setBenefitType(p.getBenefitType().name());
		said.setDiscountPercentage(offer.free() ? null : p.getDiscountPercentage());
		said.setGiftLabel(p.getGiftLabel() != null ? p.getGiftLabel() : p.getName());
		said.setGiven(received);
		said.setAvailable(more);
		said.setKeptOwnPrice(kept);
		said.setTypedDiscount(typed);
		if (typedOn != null) {
			said.setTypedDiscountItemId(typedOn.item.getId());
			said.setTypedDiscountItemName(typedOn.item.getName());
		}
		given.offers.add(said);
	}

	/** A line an "N+M" or a progressive promotion has, or with a "buy A, get B": never the line of a gift. */
	private static boolean taken(ItemPromotions found) {
		return takenByPieces(found) || found.cross != null;
	}

	/**
	 * The line with so many of its pieces given by the offer: free, as the free pieces of a "buy A, get B" (the other pieces at
	 * the line's public price, a fixed amount or an extra counted on them only); or at the offer's percentage: one amount for
	 * the line, VAT included, to the millime: what the other pieces take off as above, and the percentage of each given piece.
	 */
	private PriceCalculateResponseDTO answer(Offer offer, CartLine line, int pieces, ItemPromotions found, Reads reads) {
		CrossOffer cross = found.cross, left = found.crossLeft;
		int free = found.crossFree;
		double amount = found.crossAmount;
		PriceCalculateResponseDTO answer;
		found.cross = new CrossOffer(offer.promotion, null, Set.of());
		found.crossFree = pieces;
		try {
			answer = engine.freeOffers.answerOf(line, found, reads);
		} finally {
			found.cross = cross;
			found.crossLeft = left;
			found.crossFree = free;
			found.crossAmount = amount;
		}
		answer.setGiftQuantity(pieces);
		if (offer.free()) {
			return answer;
		}
		Promotion p = offer.promotion;
		int vat = line.item.getDefaultVAT() != null ? line.item.getDefaultVAT() : 0;
		double unit = (answer.getUnitPrice() != null ? answer.getUnitPrice() : 0.0) * (1 + (vat / 100.0));
		double others = paidTtc(answer, line.item, line.quantity);
		double gift = Quantities.lineAmount(unit, BigDecimal.valueOf(pieces)) * (1 - p.getDiscountPercentage() / 100.0);
		answer.setFreeQuantity(null);
		answer.setFreeQuantityAvailable(null);
		answer.setFreePromotionId(null);
		answer.setFreePromotionName(null);
		answer.setDiscountPercentage(null);
		answer.setDiscountAmount(Quantities.roundAmount(Math.max(0.0, Quantities.lineAmount(unit, line.quantity) - others - gift)));
		answer.setDiscountAmountPerPiece(null);
		answer.setPromotionExtraPercentage(null);
		answer.setMemberPrice(null);
		answer.setPromotionId(p.getId());
		answer.setPromotionName(p.getName());
		answer.setPromotionCode(p.getCode());
		answer.setPromotionType(p.getPromotionType().name());
		answer.setSource("PROMOTION");
		answer.setGiftPercentage(p.getDiscountPercentage());
		return answer;
	}
}
