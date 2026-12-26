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
import com.digithink.zsretail.core.service.TaxStampRule;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO;
import com.digithink.zsretail.store.dto.LinkedOfferDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;
import com.digithink.zsretail.store.service.PromotionCalculationService.CartLine;
import com.digithink.zsretail.store.service.PromotionCalculationService.ConventionRun;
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
 * <li>The gift is the cheapest piece of B by what the customer pays for it without the offer, its discount typed by hand in it
 * (between two at one price, the typed one), then by the item: never by its place in the cart. Never on a line an "N+M", a progressive promotion, a "buy A, get B" or another offer has: the next cheapest piece
 * then. A line with a discount typed by hand is not passed over: when its piece is the cheapest there is no gift
 * (TYPED_DISCOUNT), the discount must be taken off first.</li>
 * <li>A free gift: the other pieces of its line keep their price, the member's or the convention's too (one discount per
 * piece): 3 pieces at 100, a member at -20 %, one free: 160, on one line or on three.</li>
 * <li>A gift at a percentage: one discount per piece too. The given piece pays the offer's price, the others their own (public,
 * the member's or the convention's): 3 pieces at 100 with 20 % of their own, one at -50 %: 80 + 80 + 50 = 210, on one line or on
 * three. An amount taken once for the line stays whole on the other pieces, as beside a free gift. When the line would not pay
 * less, it keeps its price and the offer is used all the same (OWN_PRICE_BETTER).</li>
 * <li>Offer 5, "A + B gives C free" (an offer with a second list to buy, parts BUY_2): one piece of A and one piece of B,
 * two different pieces, give one piece of C, free, once per ticket. The same rules for the gift: the cheapest piece of C
 * that is neither of the two (40 in A and C, 80 in B: no gift; with a piece of C at 30: the piece at 30).</li>
 * <li>Offer 4a, "the ticket reaches an amount" (no article to buy, a minimumAmount): one piece of B per ticket, the cheapest one, by
 * the same rules, after every other offer. The amount is the server's sum of what the lines pay without that piece; a line with a
 * typed discount counts for what the till says it pays. Short: what is missing is said.</li>
 * <li>The answer: free pieces as those of "buy A, get B" (freeQuantity, freePromotionId), beside the promotion of the paid ones;
 * a percentage as one amount for the line under the offer's promotion, what its other pieces take off in it; giftQuantity
 * (and giftPercentage) on the line.</li>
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

		/** Offer 4a, by the ticket's amount: no article to buy (PromotionLinkedRule.byAmount). */
		boolean byAmount() {
			return PromotionLinkedRule.byAmount(promotion);
		}

		/** Offer 4a: the amount the ticket must reach, in millimes. */
		long amount() {
			return Math.round(promotion.getMinimumAmount() * 1000);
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
		/** A line with a gift at a percentage: the promotion that prices its other pieces (the line's answer names the offer). */
		final Map<CartLine, Long> beside = new HashMap<>();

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
		return lineAlone(sent, null, null, reads);
	}

	/** The same for the promotions of an item: self, the item asked, with its own quantity (as cartLines); null: the cart pass. */
	List<CartLine> lineAlone(List<CartCalculateRequestDTO.CartItemDTO> sent, Item self, BigDecimal selfQuantity, Reads reads) {
		if (reads.linked == null || reads.linked.isEmpty() || sent == null) {
			return null;
		}
		List<CartCalculateRequestDTO.CartItemDTO> usable = sent.stream().filter(line -> line != null && line.getItemId() != null
				&& line.getQuantity() != null && line.getQuantity().signum() > 0).collect(Collectors.toList());
		if (usable.size() != 1) {
			return null;
		}
		CartCalculateRequestDTO.CartItemDTO one = usable.get(0);
		if (self != null && !self.getId().equals(one.getItemId())) {
			return null;
		}
		Item item = self != null ? self : engine.itemRepository.findById(one.getItemId()).orElse(null);
		if (item == null) {
			return null;
		}
		CartLine alone = self != null ? new CartLine(self, selfQuantity, PromotionCalculationService.priceOf(one, self), 0, true) : new CartLine(item, one.getQuantity(), PromotionCalculationService.priceOf(one, item), 0, false,
				one.isManualDiscount(), one.getManualDiscountAmount());
		int pieces = alone.pieces();
		if (reads.linked.stream().noneMatch(offer -> offer.byAmount() // its piece (what is missing), or the amount (a piece to add)
				? offer.reaches(PromotionPartRole.GIFT, item) || Math.round(grossTtc(alone.price, item, alone.quantity) * 1000) >= offer.amount()
				: offer.pair() ? pieces >= 2 && offer.side(item) == 2 : pieces >= offer.needed() && offer.reaches(PromotionPartRole.BUY, item))) {
			return null;
		}
		reads.expect(List.of(item));
		List<CartLine> lines = new ArrayList<>();
		lines.add(alone);
		return lines;
	}

	/**
	 * The offers' gifts on a cart that is priced: found, what the public run found for each line; prices, each line's price, where
	 * a line that receives a gift gets its new one. Nothing without an offer.
	 */
	Given give(List<CartLine> lines, Map<CartLine, ItemPromotions> found, Map<CartLine, Priced> prices, ConventionRun convention,
			Reads reads) {
		if (reads.linked == null || reads.linked.isEmpty() || lines == null) {
			return Given.NONE;
		}
		Given given = new Given();
		Map<CartLine, Long> worth = new HashMap<>(); // what a piece of the line pays without any offer, in millimes
		for (CartLine line : lines) {
			if (line.pieces() > 0) {
				worth.put(line, line.manual && line.typed != null ? Math.round(counted(line, null) / (double) line.pieces())
						: Math.round(paidTtc(prices.get(line).answer, line.item, line.quantity) * 1000 / line.pieces()));
			}
		}
		Set<CartLine> holding = new HashSet<>(); // the lines that hold the gift of an offer
		Map<CartLine, Integer> used = new HashMap<>(); // the pieces an offer chose: given, or left at their own price
		for (Offer offer : reads.linked) {
			if (!offer.byAmount()) {
				give(offer, lines, found, prices, convention, reads, worth, holding, used, given);
			}
		}
		// the offers by the ticket's amount last: every other gift is given, the amount is the one the ticket pays
		List<long[]> reached = new ArrayList<>(); // of each one that gave its piece: its amount, what that piece pays
		for (Offer offer : reads.linked) {
			if (offer.byAmount()) {
				giveByAmount(offer, lines, found, prices, convention, reads, worth, holding, used, reached, given);
			}
		}
		return given;
	}

	/** The lines whose pieces the offer may give, the cheapest piece first: never one an "N+M", a progressive, a cross or another gift has. */
	private static List<CartLine> open(Offer offer, List<CartLine> lines, Map<CartLine, ItemPromotions> found, Map<CartLine, Long> worth,
			Set<CartLine> holding) {
		return lines.stream().filter(line -> line.pieces() > 0 && !holding.contains(line) && !taken(found.get(line))
				&& offer.reaches(PromotionPartRole.GIFT, line.item))
				.sorted(Comparator.comparingLong((CartLine line) -> worth.get(line)).thenComparing(line -> !line.manual)
						.thenComparingInt(line -> line.index))
				.collect(Collectors.toList());
	}

	/** The line with so many of its pieces given by the offer. */
	private Priced with(Offer offer, CartLine line, int pieces, Map<CartLine, ItemPromotions> found, Map<CartLine, Priced> prices,
			ConventionRun convention, Reads reads) {
		CrossOffer gift = new CrossOffer(offer.promotion, null, Set.of());
		Priced free = engine.withFree(line, found.get(line), prices.get(line), gift, pieces, convention, reads);
		if (offer.free()) {
			return free;
		}
		// at a percentage: the other pieces as beside a free one, and what the offer takes off the given ones
		PriceCalculateResponseDTO base = atPercentage(gift, line, pieces, free, free.baseAnswer);
		Priced with = new Priced(line.item, line.quantity, base, free.answer == free.baseAnswer ? base
				: atPercentage(gift, line, pieces, free, free.answer), free.ofMember, free.ofConvention);
		with.beside = PromotionRules.lineDiscount(free.answer, line.item, free.paidPieces()) > 0 ? free.answer.getPromotionId() : null;
		return with;
	}

	/** The line holds the gift from now on; beside a percentage, the promotion its other pieces keep is noted. */
	private static void hold(Offer offer, CartLine line, Priced with, int pieces, Map<CartLine, Priced> prices, Set<CartLine> holding,
			Given given) {
		with.answer.setGiftQuantity(pieces);
		prices.put(line, with);
		holding.add(line);
		given.note(line, offer, GIVEN);
		if (with.beside != null && !with.beside.equals(offer.promotion.getId())) {
			given.beside.put(line, with.beside);
		}
	}

	/**
	 * Offer 4a: one piece of B once the ticket reaches the amount: the sum of what the lines pay on the final ticket, the piece
	 * given left out, never the fiscal stamp, before the ticket's promotion. Not given when it would take the amount of an offer
	 * that already gave its piece below its own: the gift of the first one stays right.
	 */
	private void giveByAmount(Offer offer, List<CartLine> lines, Map<CartLine, ItemPromotions> found, Map<CartLine, Priced> prices,
			ConventionRun convention, Reads reads, Map<CartLine, Long> worth, Set<CartLine> holding, Map<CartLine, Integer> used,
			List<long[]> reached, Given given) {
		long all = lines.stream().mapToLong(line -> counted(line, prices.get(line).answer)).sum();
		CartLine piece = open(offer, lines, found, worth, holding).stream()
				.filter(line -> line.pieces() - used.getOrDefault(line, 0) > 0).findFirst().orElse(null);
		if (piece == null) {
			if (all >= offer.amount()) {
				say(offer, 0, 1, 0, null, null, null, given);
			}
			return;
		}
		PriceCalculateResponseDTO own = prices.get(piece).answer;
		Priced with = piece.manual ? null : with(offer, piece, 1, found, prices, convention, reads);
		boolean better = with != null && PromotionFreeOffers.paid(piece, with.answer) < PromotionFreeOffers.paid(piece, own);
		long before = counted(piece, own), after = better ? counted(piece, with.answer) : before;
		// what the other pieces of its line pay
		long others = !better ? before - Math.round(before / (double) piece.pieces()) : offer.free() ? after
				: after - Math.round(Quantities.roundAmount(grossTtc(with.answer.getUnitPrice(), piece.item, BigDecimal.ONE)
						* (1 - offer.promotion.getDiscountPercentage() / 100)) * 1000);
		long missing = offer.amount() - (all - before + others);
		if (better) {
			for (long[] other : reached) {
				missing = Math.max(missing, other[0] - (all - before + after - other[1]));
			}
		}
		if (missing > 0) {
			say(offer, 0, 0, 0, null, null, missing / 1000.0, given);
			return;
		}
		used.merge(piece, 1, Integer::sum);
		if (better) {
			hold(offer, piece, with, 1, prices, holding, given);
			reached.add(new long[] { offer.amount(), after - others });
		} else {
			given.note(piece, offer, piece.manual ? TYPED_DISCOUNT : OWN_PRICE_BETTER);
		}
		boolean kept = !piece.manual && !better;
		say(offer, better ? 1 : 0, 0, kept ? 1 : 0, kept ? piece : null, piece.manual ? piece : null, null, given);
	}

	/** What a line counts for the ticket's amount, in millimes: what the customer pays for it; nothing for the fiscal stamp. */
	private static long counted(CartLine line, PriceCalculateResponseDTO answer) {
		if (TaxStampRule.ITEM_CODE.equals(line.item.getItemCode())) {
			return 0;
		}
		if (!line.manual) {
			return PromotionFreeOffers.paid(line, answer);
		}
		return line.typed == null ? 0
				: Math.round(Math.max(0, Quantities.roundAmount(grossTtc(line.price, line.item, line.quantity)) - Math.max(0, line.typed)) * 1000);
	}

	private static double grossTtc(Double unitPrice, Item item, BigDecimal quantity) {
		return Quantities.lineAmount((unitPrice != null ? unitPrice : 0.0) * (1 + (item.getDefaultVAT() != null ? item.getDefaultVAT() : 0) / 100.0),
				quantity);
	}

	private void give(Offer offer, List<CartLine> lines, Map<CartLine, ItemPromotions> found, Map<CartLine, Priced> prices,
			ConventionRun convention, Reads reads, Map<CartLine, Long> worth, Set<CartLine> holding, Map<CartLine, Integer> used, Given given) {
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
		List<CartLine> open = open(offer, lines, found, worth, holding);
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
		CartLine keptOn = null;
		for (Map.Entry<CartLine, Integer> one : chosen.entrySet()) {
			CartLine line = one.getKey();
			Priced with = with(offer, line, one.getValue(), found, prices, convention, reads);
			if (PromotionFreeOffers.paid(line, with.answer) < PromotionFreeOffers.paid(line, prices.get(line).answer)) {
				hold(offer, line, with, one.getValue(), prices, holding, given);
				received += one.getValue();
			} else { // its own price is better: kept, and the offer is used
				kept += one.getValue();
				keptOn = keptOn == null ? line : keptOn;
				given.note(line, offer, OWN_PRICE_BETTER);
			}
		}
		int more = pair ? gifts == 0 ? 1 : 0 : offer.more(bought, gifts, amongBought); // offer 5: once per ticket
		if (received + kept + typed + more > 0) {
			say(offer, received, more, kept, keptOn, typedOn, null, given);
			if (typed > 0) {
				given.offers.get(given.offers.size() - 1).setTypedDiscount(typed);
			}
		}
	}

	/**
	 * What the answer says of an offer; keptOn: the first line that kept its own price; typedOn: the line whose typed discount
	 * keeps a gift from being given.
	 */
	private static void say(Offer offer, int received, int more, int kept, CartLine keptOn, CartLine typedOn, Double missing,
			Given given) {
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
		if (keptOn != null) {
			said.setKeptOwnPriceItemId(keptOn.item.getId());
			said.setKeptOwnPriceItemName(keptOn.item.getName());
		}
		said.setMissingAmount(missing);
		if (typedOn != null) {
			said.setTypedDiscount(1);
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
	 * The line with so many of its pieces at the offer's percentage, the other ones as others prices them beside so many free
	 * pieces: one amount for the line, VAT included, to the millime, under the offer. The member's or the convention's price of the
	 * other pieces is still said (memberPrice, conventionId): a convention's limit counts the line.
	 */
	private static PriceCalculateResponseDTO atPercentage(CrossOffer gift, CartLine line, int pieces, Priced free,
			PriceCalculateResponseDTO others) {
		Promotion p = gift.promotion;
		PriceCalculateResponseDTO answer = new PriceCalculateResponseDTO();
		answer.setItemId(line.item.getId());
		answer.setPriceIncludesVat(others.getPriceIncludesVat());
		answer.setUnitPrice(others.getUnitPrice());
		answer.setDiscountAmount(Quantities.roundAmount(gift.discount(line, others.getUnitPrice(), pieces)
				+ PromotionRules.lineDiscount(others, line.item, free.paidPieces())));
		answer.setMemberPrice(others.getMemberPrice());
		answer.setConventionId(others.getConventionId());
		answer.setConventionCode(others.getConventionCode());
		answer.setPromotionId(p.getId());
		answer.setPromotionName(p.getName());
		answer.setPromotionCode(p.getCode());
		answer.setPromotionType(p.getPromotionType().name());
		answer.setSource("PROMOTION");
		answer.setGiftPercentage(p.getDiscountPercentage());
		return answer;
	}
}
