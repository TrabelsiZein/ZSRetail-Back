package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionCrossOffers.EVERY_CHOICE;
import static com.digithink.zsretail.store.service.PromotionCrossOffers.LAST_CHOICE;
import static com.digithink.zsretail.store.service.PromotionCrossOffers.choices;
import static com.digithink.zsretail.store.service.PromotionCrossOffers.chooseOffers;
import static com.digithink.zsretail.store.service.PromotionFreeOffers.WORK;
import static com.digithink.zsretail.store.service.PromotionFreeOffers.paid;
import static com.digithink.zsretail.store.service.PromotionLinePrice.chooseTied;
import static com.digithink.zsretail.store.service.PromotionRules.OLDEST_LAST;
import static com.digithink.zsretail.store.service.PromotionRules.PUBLIC;
import static com.digithink.zsretail.store.service.PromotionRules.discountOnly;
import static com.digithink.zsretail.store.service.PromotionRules.priority;
import static com.digithink.zsretail.store.service.PromotionRules.progressive;
import static com.digithink.zsretail.store.service.PromotionRules.reservedTo;
import static com.digithink.zsretail.store.service.PromotionRules.takenByFree;
import static com.digithink.zsretail.store.service.PromotionRules.takenByPieces;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import com.digithink.zsretail.core.dto.PricingResult;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.repository.CustomerRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.service.CustomerService;
import com.digithink.zsretail.core.service.PricingService;
import com.digithink.zsretail.core.utils.PromotionExtra;
import com.digithink.zsretail.core.utils.PromotionOffer;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.ConventionLimitDTO;
import com.digithink.zsretail.store.dto.ItemPromotionsExplanationDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;
import com.digithink.zsretail.store.service.PromotionCrossOffers.CrossOffer;
import com.digithink.zsretail.store.service.PromotionCrossOffers.Linked;
import com.digithink.zsretail.store.service.PromotionFreeOffers.Settled;
import com.digithink.zsretail.store.service.PromotionLevels.Choices;
import com.digithink.zsretail.store.service.PromotionLevels.LevelPlan;
import com.digithink.zsretail.store.service.PromotionLinePrice.ItemPromotions;
import com.digithink.zsretail.store.service.PromotionReads.Level;
import com.digithink.zsretail.store.service.PromotionReads.Listed;
import com.digithink.zsretail.store.service.PromotionReads.Reads;

import lombok.extern.log4j.Log4j2;

/**
 * Core POS calculation engine.
 *
 * Precedence per item:
 *   1. Effective unit price = SalesPrice if found, else item base price.
 *   2. FREE_QUANTITY promotion: always applied on the effective price. Free pieces only when scanned (decision of
 *      2026-10-12): the line's quantity Q is all its pieces; per group of G = N + M pieces, free = floor(Q / G) x M
 *      + min(M, max(0, (Q mod G) - N)) (freePieces), the free pieces of the group in progress still to scan:
 *      freeAvailable. It takes the
 *      line only when it gives at least 1 free piece (Q >= N + 1); with 0 the line is priced as if it did not exist
 *      (another promotion, else ERP pricing) and the answer carries it as a hint (freeQuantityAvailable,
 *      freePromotionName). No N: never selected, no free piece.
 *   3. PERCENTAGE/FIXED promotion vs SalesDiscount: best discount wins (a percentage: the higher %; 3.11.0, a fixed
 *      amount, taken once for the line: the more money off the line, fixedBeatsErp); a tie keeps the SalesDiscount.
 *   4. No promotion: ERP pricing (SalesPrice / SalesDiscount) applied as-is.
 *
 * Cart promotions (CART scope) are independent and always considered.
 *
 * Promotion selection:
 *   - Scope priority: ITEM > ITEM_GROUP > SECTION > ITEM_SUBFAMILY > ITEM_FAMILY > CATEGORY > DIVISION (3.10.0) > ALL_ITEMS (most specific wins;
 *     a scope with no eligible candidate falls through to the next one)
 *   - Within scope: highest priority wins (ABSOLUTE — no best-value override)
 *   - requiresCode promotions: only active when their code is in appliedCodes
 *   - Filters: active + date valid + time valid + day valid + minimum quantity met
 *
 * 3.1.0, rule 6a (2026-10-23): with the cart's other lines (POST /price-calculate cartLines, the cart pass) a quantity
 * promotion counts the whole pieces of every line of its target, level by level (resolveCart); alone, as above.
 *
 * 3.6.0, conventions step 2, part B2 ("Réservée à", docs/modules/promotion.md): two runs.
 *   - Run 1, for EVERY ticket: the promotions for everybody (no convention), exactly as before. A reserved promotion
 *     never reaches a ticket without a valid card.
 *   - Run 2, only with a card resolved by ConventionResolver and an active promotion reserved to its convention: the
 *     promotions of that convention only, each with all its own conditions (dates, days, hours, quantity, its promo
 *     code). Never a free-piece or a cross-product promotion (refused at the save: CONVENTION_PROMOTION_KIND).
 *   - Lines kept on run 1 and left out of run 2's cart (their pieces not counted there): the lines a public free
 *     promotion takes (the group line given 0 free included), the lines a public cross-product benefit reaches
 *     (3.12.0: a line it only gives a discount on may take run 2's price when better). 3.12.0, topic 3 (A2): a line leaves
 *     its free promotion for run 2's price, or the member run's, when the cart then pays less (Others, settle).
 *   - Per line, in money on the line (LineDiscounts, the sale save's formula): run 2 wins only when strictly bigger; a
 *     tie keeps the public price; run 1's free hint is kept. The ticket discount the same on the cart total.
 *
 * 3.10.0, promotions for loyalty members, step B3 ("For loyalty members", docs/modules/promotion.md): the member run,
 * between the two, only with an active member on the ticket (MemberPromotions) and an active promotion for members: built
 * as run 2 (the same lines kept on run 1, counted across the cart lines, never a free-piece nor a cross-product one).
 * Public, then member, then convention: each replaces the one before only when strictly better, one discount per line.
 * What a convention's limit leaves of its price starts from the better of public and member.
 *
 * 3.11.0 (ZEN), a promotion's extra percentage ("Remise supplémentaire", docs/modules/promotion.md): price() alone adds it,
 * into the line's one discount (PromotionExtra), on the day that picked the promotion (Reads.today). The choice of the
 * promotion never looks at it; the ERP comparison and the merge of the runs read the total.
 *
 * 3.12.0 (ZEN), a discount per item (item_discount, docs/modules/pricing.md): PricingService gives it as an ERP discount, so
 * everything above holds. Two things are its own: a free promotion ("buy N, get M") no longer always wins over it (settle),
 * and it makes the article soldé for a promotion's condition (meetsClearance). Read once for all the lines of a request.
 *
 * 3.12.0 (ZEN, topic 2), the best price between promotions: the level first, then the priority, then what the customer pays.
 * Percentages and amounts on the line's money (chooseTied), "buy N, get M free" on the cart's, line by line (settle), "buy A,
 * get B" against all of B's other prices (giveCross, linePrices). One discount per piece, one percentage or amount per line; a
 * "buy N, get M free" and a "buy A, get B" never on one line. lineResults holds each line's one winner.
 *
 * 3.12.0, topic 3: the engine in several files of this package, no rule changed (docs/modules/promotion.md, "The engine's files").
 * This class: the calls of the till (a line's price, the cart pass, a promo code, the explanation), the cart and its lines
 * (Cart, CartLine), the three runs (public, member, convention) and their merge, the ticket promotion. Its parts:
 *   - {@link PromotionReads}: what a request reads, once: the promotions of a level, the filters of the day, an item's price
 *     before any promotion, the customer;
 *   - {@link PromotionLevels}: the cascade level by level, the pieces counted across the lines;
 *   - {@link PromotionFreeOffers}: "buy N, get M free" settled on the cart's money;
 *   - {@link PromotionCrossOffers}: "buy A, get B";
 *   - {@link PromotionLinePrice}: one line's price from what was found for it;
 *   - {@link PromotionExplanation}, {@link PromoCodeCheck}: the explanation and the promo code behind this class's calls;
 *   - {@link PromotionRules}: the rules that read nothing (static).
 * A part reaches the others through this class (engine); what Spring gives is here only.
 */
@Service
@Log4j2
public class PromotionCalculationService {

	@Autowired
	ItemRepository itemRepository;

	@Autowired
	CustomerRepository customerRepository;

	@Autowired
	CustomerService customerService;

	@Autowired
	PricingService pricingService;

	@Autowired
	PromotionRepository promotionRepository;

	/** 3.6.0, conventions step 2, B2: the card of a price call; absent (a test of before): every ticket without one. */
	@Autowired(required = false)
	ConventionResolver conventionResolver;

	/** 3.6.0, conventions limits L2: a card's counts, only for a convention with a configured limit. */
	@Autowired(required = false)
	ConventionUsage conventionUsage;

	/** 3.10.0, B3: the ticket's loyalty member; absent (a test of before): every ticket without one. */
	@Autowired(required = false)
	MemberPromotions memberPromotions;

	/** 3.6.0: pos.customer-selection.enabled; absent only in the tests built by hand (the selection on, as before). */
	@Autowired(required = false)
	com.digithink.zsretail.core.config.ApplicationModeService applicationModeService;

	// ─── 3.12.0, topic 3: the engine's parts, each in its file (the class comment) ─────────────

	final PromotionReads reading = new PromotionReads(this);
	final PromotionLinePrice linePrice = new PromotionLinePrice();
	final PromotionLevels levels = new PromotionLevels(this);
	final PromotionFreeOffers freeOffers = new PromotionFreeOffers(this);
	final PromotionCrossOffers cross = new PromotionCrossOffers(this);
	final PromotionGifts gifts = new PromotionGifts(this);
	final PromotionExplanation explanation = new PromotionExplanation(this);
	final PromoCodeCheck promoCodes = new PromoCodeCheck(this);

	// ─── Item Price Calculation ──────────────────────────────────────────────────

	/**
	 * Calculate the final price for a single item in the POS cart.
	 *
	 * @param itemId       ID of the item
	 * @param quantity     Quantity in the cart (used for threshold promotions)
	 * @param customerId   ID of the selected customer (may be null → default customer)
	 * @param appliedCodes List of promo codes entered by the cashier
	 * @return Full pricing breakdown
	 */
	public PriceCalculateResponseDTO calculateItemPrice(Long itemId, BigDecimal quantity,
			Long customerId, List<String> appliedCodes) {
		return calculateItemPrice(itemId, quantity, customerId, appliedCodes, null);
	}

	/**
	 * 3.1.0 (rule 6a, 2026-10-23): the line priced with the cart around it. cartLines: the cart's lines in cart order,
	 * this one included (absent: first); null, empty or no line of another item: priced alone, exactly as before. With
	 * other lines the quantity promotions count the pieces of every line of their target (resolveCart) and the answer
	 * says whether it differs from the line priced alone (acrossLines).
	 */
	public PriceCalculateResponseDTO calculateItemPrice(Long itemId, BigDecimal quantity, Long customerId,
			List<String> appliedCodes, List<CartCalculateRequestDTO.CartItemDTO> cartLines) {
		return calculateItemPrice(itemId, quantity, customerId, appliedCodes, cartLines, null);
	}

	/**
	 * 3.6.0, conventions step 2, B2: with the ticket's convention card (null: priced exactly as before). Run 1, then,
	 * with a resolved convention that has an active reserved promotion, run 2 and the merge (class comment). The answer
	 * carries the convention (or the refusal) at the top, and conventionId / conventionCode when run 2 priced the line.
	 */
	public PriceCalculateResponseDTO calculateItemPrice(Long itemId, BigDecimal quantity, Long customerId,
			List<String> appliedCodes, List<CartCalculateRequestDTO.CartItemDTO> cartLines, String conventionCardNumber) {
		return calculateItemPrice(itemId, quantity, customerId, appliedCodes, cartLines, conventionCardNumber, null);
	}

	/** 3.10.0, B3: with the ticket's loyalty member too (null: exactly as before), its run between the two. */
	public PriceCalculateResponseDTO calculateItemPrice(Long itemId, BigDecimal quantity, Long customerId,
			List<String> appliedCodes, List<CartCalculateRequestDTO.CartItemDTO> cartLines, String conventionCardNumber,
			Long loyaltyMemberId) {
		return priceLine(itemId, quantity, customerId, appliedCodes, cartLines, conventionCardNumber, loyaltyMemberId).answer;
	}

	/**
	 * 3.11.0 (point 5): the price call's whole work for one line, and what each run found for it (explainItemPromotions
	 * reads it; the price call keeps the answer only). It reads nothing more than the price call read before.
	 */
	LinePricing priceLine(Long itemId, BigDecimal quantity, Long customerId, List<String> appliedCodes,
			List<CartCalculateRequestDTO.CartItemDTO> cartLines, String conventionCardNumber, Long loyaltyMemberId) {
		return priceLine(itemId, quantity, customerId, appliedCodes, cartLines, conventionCardNumber, loyaltyMemberId, null, false);
	}

	/**
	 * again (3.12.0, the explanation): a call's reads, to price the line once more with the cart's "buy A, get B"; null: the first call.
	 * explained: the explanation, not the price call (LinePricing.explained).
	 */
	LinePricing priceLine(Long itemId, BigDecimal quantity, Long customerId, List<String> appliedCodes,
			List<CartCalculateRequestDTO.CartItemDTO> cartLines, String conventionCardNumber, Long loyaltyMemberId, Reads again,
			boolean explained) {

		// Load item
		Item item = itemRepository.findById(itemId)
				.orElseThrow(() -> new IllegalArgumentException("Item not found: " + itemId));

		// Load customer
		Customer customer = reading.resolveCustomer(customerId);

		BigDecimal qty = (quantity != null && quantity.signum() > 0) ? quantity : BigDecimal.ONE;
		List<String> codes = (appliedCodes != null) ? appliedCodes : new ArrayList<>();
		Reads reads = again != null ? again : reading.reads(() -> customer);
		ConventionRun convention = conventionOf(conventionCardNumber, reads.today);
		Predicate<Promotion> member = memberPoolOf(loyaltyMemberId, reads.today);
		List<CartLine> lines = cartLines(cartLines, item, qty, reads);
		if (lines == null && again != null) {
			lines = gifts.lineAlone(cartLines, item, qty, reads); // 3.12.0: as the cart pass, for a linked offer
		}

		// Delegate SalesPrice / SalesDiscount to existing PricingService
		PricingResult pricingResult = reading.pricing(item, qty, reads);
		LinePricing run = new LinePricing(item, qty, codes, pricingResult, convention, member, reads);
		run.explained = explained;
		if (lines == null) {
			ItemPromotions one = findBestItemPromotion(item, qty, codes, PUBLIC, reads);
			run.answer = convention.describe(bestAlone(item, qty, pricingResult, one, codes, reads, member, convention, run)
					.answer);
			return run;
		}
		CartLine self = lines.stream().filter(line -> line.self).findFirst().orElseThrow(IllegalStateException::new);
		// The "buy A, get B" promotions, one query, read for the other runs, and 3.12.0 for an item with a discount of its own.
		// One item on every line (3.12.0): none to read, the article given never buys
		boolean oneItem = lines.stream().allMatch(line -> line.item.getId().equals(item.getId()));
		boolean offersRead = oneItem || again != null || member != null || convention.runsTwo || pricingResult.isFromItemDiscount();
		Cart cart = new Cart(lines, codes, PUBLIC, reads,
				offersRead && !oneItem ? cross.crossOffers(asCartItems(lines), codes, reads) : List.of(), others(member, convention));
		Map<CartLine, ItemPromotions> oneCart = resolveCart(cart);
		chooseTied(oneCart.get(self), item, qty, pricingResult.getUnitPrice());
		if (!offersRead && countsPaidPieces(oneCart.get(self), pricingResult)) {
			// 3.11.0: a fixed amount with an extra or against an ERP discount: the pieces paid
			offersRead = true;
			cart = new Cart(lines, codes, PUBLIC, reads, cross.crossOffers(asCartItems(lines), codes, reads));
			oneCart = resolveCart(cart);
		}
		Map<CartLine, Priced> prices = linePrices(cart, oneCart, member, convention, run);
		if (overLimit(oneCart, prices, convention, 1.0)) { // A2: the convention then takes no line out of a free promotion
			cart = new Cart(lines, codes, PUBLIC, reads, cart.offers, others(member, ConventionRun.NONE));
			oneCart = resolveCart(cart);
			prices = linePrices(cart, oneCart, member, convention, run);
		}
		if (cart.others != null && !cart.complete) { // A2: as before too (asBefore), the same choice as the cart pass
			Cart before = new Cart(lines, codes, PUBLIC, reads, cart.offers);
			Map<CartLine, ItemPromotions> its = resolveCart(before);
			chooseTied(its.get(self), item, qty, pricingResult.getUnitPrice());
			if (paidInAll(linePrices(before, its, member, convention, null)) < paidInAll(prices)) {
				cart = before;
				oneCart = its;
				prices = linePrices(cart, oneCart, member, convention, run);
			}
		}
		run.gifts = gifts.give(lines, oneCart, prices, convention, reads); // 3.12.0: the linked offers, when the offers were read
		run.cart = cart;
		run.offersRead = offersRead;
		run.publicFound = oneCart.get(self);
		PriceCalculateResponseDTO answer = prices.get(self).answer;
		ItemPromotions oneAlone = findBestItemPromotion(item, qty, codes, PUBLIC, reads);
		PriceCalculateResponseDTO alone = bestAlone(item, qty, pricingResult, oneAlone, codes, reads, member, convention).answer;
		answer.setAcrossLines(!sameAnswer(answer, alone));
		run.answer = convention.describe(answer);
		return run;
	}

	/**
	 * The line's promotion is a fixed amount with an extra in force, or against an ERP discount: its total, or the choice
	 * between the two, depends on the pieces the line pays.
	 */
	private static boolean countsPaidPieces(ItemPromotions found, PricingResult pricing) {
		return found.applied != null && found.applied.getBenefitType() == PromotionBenefitType.FIXED_DISCOUNT
				&& (Promotion.isPerPiece(found.applied) // 3.12.0, topic 4c: on each paid piece
						|| PromotionExtra.on(found.applied, found.today) != null
						|| pricing.getDiscountPercentage() != null && pricing.getDiscountPercentage() > 0);
	}

	/** A cart to price: its lines, the promotions that may price them, and the "buy A, get B" on its items. */
	static final class Cart {
		final List<CartLine> lines;
		final List<String> codes;
		final Predicate<Promotion> pool;
		final Reads reads;
		final List<CrossOffer> offers;
		/** What each offer gives with these lines; those that give nothing left out. */
		final Map<CrossOffer, Integer> units = new LinkedHashMap<>();
		/** Per item, the offers it may have: of the highest priority only, the smallest id first. One of them applies. */
		final Map<Long, List<CrossOffer>> on = new java.util.TreeMap<>();
		/** The items linked by an offer that may give to several of them. */
		final List<Linked> linked = new ArrayList<>();
		/** All of them together. */
		final Linked all;
		/** The offer each item has (giveCross, linePrices). */
		Map<Long, CrossOffer> chosen = new HashMap<>();
		/** How many lines were priced for the choices tried (chooseOffers), for the work of a way. */
		int priced;
		/** The whole cart's lines, those that buy: a group of its lines (groups) has the same offers. */
		final List<CartLine> whole;
		final LocalTime now;
		/** What each line may take at each level it reached (choices): read and filtered once, whatever the ways tried. */
		final Map<Level, Map<CartLine, Choices>> reached;
		/** A level with the lines still open there: worked out once, many ways come to it. */
		final Map<Level, Map<List<CartLine>, LevelPlan>> plans = new java.util.EnumMap<>(Level.class);
		/** A2: the member's and the convention's promotions, for the public run only; null: none on this ticket. */
		final Others others;
		/** A2: per set of lines these runs leave out, what each of the others pays at them (PromotionFreeOffers.othersPaid). */
		final Map<Set<CartLine>, Map<CartLine, Long>> othersPaid = new HashMap<>();
		/** A2: the same with "buy A, get B" in the cart: what these runs found, by the lines left out (linePrices). */
		final Map<Set<CartLine>, OtherRuns> othersRuns = new HashMap<>();
		/** A2, in a member's or a convention's run with every line in it: its promotions "from N pieces" are noted here (Counted). */
		List<Counted> counts;
		/** Every way its free promotions have was tried (resolveCart); false: too many for its work, the best found. */
		boolean complete = true;

		Cart(List<CartLine> lines, List<String> codes, Predicate<Promotion> pool, Reads reads, List<CrossOffer> offers) {
			this(lines, codes, pool, reads, offers, null);
		}

		Cart(List<CartLine> lines, List<String> codes, Predicate<Promotion> pool, Reads reads, List<CrossOffer> offers, Others others) {
			this(lines, lines, codes, pool, reads, offers, LocalTime.now(), new java.util.EnumMap<>(Level.class), others);
		}

		private Cart(List<CartLine> lines, List<CartLine> whole, List<String> codes, Predicate<Promotion> pool, Reads reads,
				List<CrossOffer> offers, LocalTime now, Map<Level, Map<CartLine, Choices>> reached, Others others) {
			this.others = others;
			this.lines = lines;
			this.whole = whole;
			this.codes = codes;
			this.pool = pool;
			this.reads = reads;
			this.offers = offers;
			this.now = now;
			this.reached = reached;
			for (CrossOffer offer : offers) { // the highest priority first, then the smallest id (crossOffers)
				int given = offer.units(whole);
				if (given <= 0) {
					continue;
				}
				units.put(offer, given);
				for (CartLine line : lines) {
					if (!line.manual && offer.givesOn(line.item)) {
						List<CrossOffer> held = on.computeIfAbsent(line.item.getId(), id -> new ArrayList<>());
						if (!held.contains(offer) && (held.isEmpty() || priority(held.get(0).promotion) == priority(offer.promotion))) {
							held.add(offer);
						}
					}
				}
			}
			List<List<Long>> groups = new ArrayList<>();
			for (Map.Entry<Long, List<CrossOffer>> item : on.entrySet()) {
				List<Long> together = new ArrayList<>();
				groups.removeIf(items -> items.stream().anyMatch(id -> on.get(id).stream().anyMatch(item.getValue()::contains))
						&& together.addAll(items));
				together.add(item.getKey());
				groups.add(together);
			}
			groups.forEach(items -> linked.add(new Linked(this, items)));
			all = new Linked(this, new ArrayList<>(on.keySet()));
		}

		/** The same with other lines of the same items (a hint's piece scanned). */
		Cart with(List<CartLine> others) {
			return new Cart(others, others, codes, pool, reads, offers, now, reached, this.others);
		}

		/**
		 * The groups of lines that share nothing: no promotion both reached at a level, no "buy A, get B" on their items. What one
		 * group takes changes nothing for another, so each is settled alone: its ways add up with the others', they do not
		 * multiply. By the levels read so far only (no query more): settle looks again once a way has read another.
		 */
		List<Cart> groups() {
			Map<Object, CartLine> first = new HashMap<>();
			Map<CartLine, CartLine> up = new HashMap<>();
			for (CartLine line : lines) {
				on(line).forEach(offer -> join(up, first.computeIfAbsent(offer, k -> line), line));
				if (!on(line).isEmpty()) {
					join(up, first.computeIfAbsent(line.item, k -> line), line);
				}
				for (Map<CartLine, Choices> level : reached.values()) {
					Choices choices = level.get(line);
					if (choices != null) {
						choices.may.stream().filter(p -> p.getMinimumQuantity() != null && p.getMinimumQuantity() > 1 || takenByPieces(p))
								.forEach(p -> join(up, first.computeIfAbsent(p.getId(), k -> line), line)); // it counts their pieces together
					}
				}
				if (others != null) { // A2: the lines a member's or a convention's promotion counts together
					others.counting(line).forEach(p -> join(up, first.computeIfAbsent(p.getId(), k -> line), line));
				}
			}
			Map<CartLine, List<CartLine>> together = new LinkedHashMap<>();
			lines.forEach(line -> together.computeIfAbsent(top(up, line), k -> new ArrayList<>()).add(line));
			Map<CartLine, Long> paid = othersPaid.get(Set.of());
			OtherRuns runs = othersRuns.get(Set.of());
			return together.values().stream().map(some -> {
				Cart group = new Cart(some, whole, codes, pool, reads, offers, now, reached, others);
				if (paid != null && runs != null) { // the other runs, every line in them, and what each line pays there: the same in its group
					group.othersPaid.put(Set.of(), paid);
					group.othersRuns.put(Set.of(), runs);
				}
				return group;
			}).collect(Collectors.toList());
		}

		private static CartLine top(Map<CartLine, CartLine> up, CartLine line) {
			CartLine at = line;
			while (up.getOrDefault(at, at) != at) {
				at = up.get(at);
			}
			return at;
		}

		private static void join(Map<CartLine, CartLine> up, CartLine one, CartLine other) {
			CartLine a = top(up, one), b = top(up, other);
			if (a != b) {
				up.put(b, a);
			}
		}

		List<CrossOffer> on(CartLine line) {
			return line.manual ? List.of() : on.getOrDefault(line.item.getId(), List.of());
		}
	}

	/**
	 * 3.12.0, topic 3 (A2): the member's and the convention's promotions a line may leave a "buy N, get M free" for, when the cart
	 * then pays less. Compared in money only: each run has its own levels and priorities.
	 */
	static final class Others {
		final Predicate<Promotion> member;
		final ConventionRun convention;
		/** What each line may take at each level of these runs: read once (Cart.reached), whatever the lines left out. */
		final Map<Level, Map<CartLine, Choices>> ofMember = new java.util.EnumMap<>(Level.class);
		final Map<Level, Map<CartLine, Choices>> ofConvention = new java.util.EnumMap<>(Level.class);

		Others(Predicate<Promotion> member, ConventionRun convention) {
			this.member = member;
			this.convention = convention;
		}

		/** The promotions of these runs that count the line with other lines of the cart ("from N pieces"). */
		List<Promotion> counting(CartLine line) {
			List<Promotion> counting = new ArrayList<>(0);
			for (Map<Level, Map<CartLine, Choices>> reached : List.of(ofMember, ofConvention)) {
				for (Map<CartLine, Choices> level : reached.values()) {
					Choices choices = level.get(line);
					if (choices != null) {
						choices.may.stream().filter(p -> p.getMinimumQuantity() != null && p.getMinimumQuantity() > 1).forEach(counting::add);
					}
				}
			}
			return counting;
		}
	}

	/**
	 * null when no other run may take a line out of a free promotion. A convention without its limit: it is looked at once the
	 * cart is priced (overLimit).
	 */
	private static Others others(Predicate<Promotion> member, ConventionRun convention) {
		return member == null && !convention.runsTwo ? null
				: new Others(member, convention.runsTwo ? convention.withoutLimit() : ConventionRun.NONE);
	}

	/**
	 * A2: a convention's price took a line out of a free promotion, and its lines count more than the card has left this month:
	 * the convention may then take none out (its discount would be capped, and the free piece lost). factor: what the ticket
	 * discount leaves to pay.
	 */
	private static boolean overLimit(Map<CartLine, ItemPromotions> found, Map<CartLine, Priced> prices, ConventionRun convention,
			double factor) {
		return convention.limit != null && convention.limit.getRemaining() != null
				&& prices.entrySet().stream().anyMatch(e -> !found.get(e.getKey()).left.isEmpty() && e.getValue().answer.getConventionId() != null)
				&& Quantities.roundAmount(prices.values().stream().filter(p -> p.answer.getConventionId() != null)
						.mapToDouble(p -> paidTtc(p.answer, p.item, p.quantity) * factor).sum()) > convention.limit.getRemaining();
	}

	/**
	 * A2, the work of settle (Cart.priced, in lines priced; a way of settle is 2 a line): one of the other runs worked out for the
	 * lines of a cart, and the cart's lines priced with them and its "buy A, get B" (each line at its three prices, more than once
	 * while the offers are given).
	 */
	static final int OTHER_RUN = 2, WITH_OTHERS = 4;

	/**
	 * A2: the search of settle with a member's or a convention's prices has a quarter of the work (WORK / OTHERS_SHARE). A cart with
	 * too many ways for it is settled as before too, with all of the work, and the lower total is kept: never more than before,
	 * and the time stays near the time of before (PromotionCartSpeedTest).
	 */
	static final int OTHERS_SHARE = 4;

	/** What the member's and the convention's runs found for the cart's lines; a line run 1 keeps is in neither. */
	static final class OtherRuns {
		Map<CartLine, ItemPromotions> member = java.util.Collections.emptyMap();
		Map<CartLine, ItemPromotions> convention = java.util.Collections.emptyMap();
		/** Every line in them: their promotions "from N pieces" that reached their quantity. null: some lines were left out. */
		List<Counted> counts;
		/** Not runs of their own: those with every line in them, without the lines left out (sameWithout). */
		boolean same;

		/**
		 * Leaving these lines out changes nothing for the others: each promotion "from N pieces" still counts its quantity, and one
		 * below it stays below. The levels then go the same way for every other line (PromotionLevels: a line's promotion at a
		 * level depends on the other lines only by the quantities reached).
		 */
		boolean sameWithout(Set<CartLine> kept) {
			for (Counted counted : counts) {
				int spare = counted.spare;
				for (CartLine line : kept) {
					if (spare >= 0 && counted.lines.contains(line)) {
						spare -= line.pieces();
					}
				}
				if (spare < 0) {
					return false;
				}
			}
			return true;
		}

		OtherRuns without(Set<CartLine> kept) {
			OtherRuns runs = new OtherRuns();
			runs.same = true;
			runs.member = without(member, kept);
			runs.convention = without(convention, kept);
			return runs;
		}

		private static Map<CartLine, ItemPromotions> without(Map<CartLine, ItemPromotions> found, Set<CartLine> kept) {
			if (found.isEmpty()) {
				return found;
			}
			Map<CartLine, ItemPromotions> rest = new LinkedHashMap<>(found);
			rest.keySet().removeAll(kept);
			return rest;
		}
	}

	/**
	 * A promotion "from N pieces" of a member's or a convention's run that reached its quantity at its level: the lines it counted
	 * and the pieces it has to spare (below 0: a run this cannot be said of, never the same without a line).
	 */
	static final class Counted {
		final Set<CartLine> lines;
		final int spare;

		Counted(Set<CartLine> lines, int spare) {
			this.lines = lines;
			this.spare = spare;
		}
	}

	/**
	 * Each line of the cart at its best price: public (found, its "buy A, get B" given already), then the member's, then the
	 * convention's, each when strictly better; 3.12.0: a "buy A, get B" beside it, one discount per piece (giveCross). A line a
	 * free promotion takes keeps its public price; it is left out of the other runs' counts, as one given free pieces is.
	 * trace: the line asked, for the explanation.
	 */
	private Map<CartLine, Priced> linePrices(Cart cart, Map<CartLine, ItemPromotions> found, Predicate<Promotion> member,
			ConventionRun convention, LinePricing trace) {
		return linePrices(cart, found, member, convention, trace, EVERY_CHOICE, new HashMap<>());
	}

	/**
	 * most: the choices between "buy A, get B" tried at most (chooseOffers). runs: the other runs worked out already, by the lines
	 * left out (A2: a way of settle asks them many times).
	 */
	Map<CartLine, Priced> linePrices(Cart cart, Map<CartLine, ItemPromotions> found, Predicate<Promotion> member,
			ConventionRun convention, LinePricing trace, int most, Map<Set<CartLine>, OtherRuns> runs) {
		Map<CartLine, Priced> prices = new LinkedHashMap<>();
		if (member == null && !convention.runsTwo) {
			cart.lines.forEach(line -> {
				PriceCalculateResponseDTO answer = freeOffers.answerOf(line, found.get(line), cart.reads);
				prices.put(line, new Priced(line.item, line.quantity, answer, answer));
			});
			return prices;
		}
		Map<CartLine, Priced> before = convention.limit == null || !convention.runsTwo ? null
				: linePrices(cart, found, member, ConventionRun.NONE, null); // the prices without the convention: a limit's D1
		Map<Long, CrossOffer> choice = new HashMap<>(cart.chosen);
		for (Linked items : cart.linked) {
			chooseOffers(cart, items, choice, choices(cart, most, 3), () -> {
				cart.priced += WITH_OTHERS * cart.lines.size();
				return linePrices(cart, found, choice, member, convention, runs, null).entrySet()
						.stream().mapToLong(e -> paid(e.getKey(), e.getValue().answer)).sum();
			});
		}
		cart.chosen = choice;
		linePrices(cart, found, choice, member, convention, runs, trace).forEach((line, priced) -> prices.put(line,
				before == null ? priced : new Priced(line.item, line.quantity, before.get(line).answer, priced.answer, priced.ofMember,
						priced.ofConvention)));
		return prices;
	}

	/**
	 * The same with the "buy A, get B" chosen for each item. The other runs count the pieces of the lines they may price: not those
	 * of a line a free promotion takes or a "buy A, get B" is given to, as before; so a line that takes one at a discount leaves
	 * their count, and the prices are worked out again until no other line does. Its own price there still counts itself, and so
	 * does the one of a line given free pieces, for its paid ones. A line that takes the pieces no other took (crossLast) stays in
	 * the count: no other line pays more for it.
	 */
	private Map<CartLine, Priced> linePrices(Cart cart, Map<CartLine, ItemPromotions> found, Map<Long, CrossOffer> choice,
			Predicate<Promotion> member, ConventionRun convention, Map<Set<CartLine>, OtherRuns> runs, LinePricing trace) {
		Set<CartLine> taking = new HashSet<>();
		// the price call of one line does not read the member's and the convention's promotions of a line given free pieces, as before:
		// the cart pass, which has read them, sets its price
		boolean ofFree = trace == null || trace.explained;
		OtherRuns[] same = { null }; // for the lines not in taking: one set, until taking or the free pieces change
		Function<CartLine, OtherRuns> runsOf = line -> {
			boolean takes = taking.contains(line) || ofFree && found.get(line).crossFree > 0;
			if (!takes && same[0] != null) {
				return same[0];
			}
			Set<CartLine> kept = new HashSet<>(taking);
			cart.lines.stream().filter(l -> takenByPieces(found.get(l)) || found.get(l).crossFree > 0).forEach(kept::add);
			if (takes && !takenByPieces(found.get(line))) {
				kept.remove(line);
			}
			OtherRuns others = otherRuns(cart, kept, member, convention, runs, trace != null);
			if (!takes) {
				same[0] = others;
			}
			return others;
		};
		BiFunction<CartLine, Integer, Priced> withoutCross = (line, given) -> { // given: so many pieces have their own price
			OtherRuns other = runsOf.apply(line);
			if (given > 0) {
				return withFree(line, found.get(line), other.member.get(line), other.convention.get(line),
						choice.get(line.item.getId()), given, convention, cart.reads);
			}
			PricingResult pricing = reading.pricing(line.item, line.quantity, cart.reads);
			return best(line.item, line.quantity, pricing, linePrice.price(line.item, line.quantity, pricing, found.get(line)),
					found.get(line), other.member.get(line), other.convention.get(line), convention);
		};
		do {
			same[0] = null;
			cross.giveCross(cart, found, cart.all, choice, (line, given) -> withoutCross.apply(line, given).answer);
		} while (taking.addAll(cart.lines.stream().filter(line -> found.get(line).cross != null && found.get(line).crossFree == 0
				&& !found.get(line).crossLast).collect(Collectors.toList())));
		same[0] = null;
		Map<CartLine, Priced> prices = new LinkedHashMap<>();
		for (CartLine line : cart.lines) {
			ItemPromotions one = found.get(line);
			if (one.cross != null && one.crossFree == 0) {
				PriceCalculateResponseDTO answer = freeOffers.answerOf(line, one, cart.reads);
				prices.put(line, new Priced(line.item, line.quantity, answer, answer));
			} else {
				prices.put(line, withoutCross.apply(line, one.crossFree));
			}
			if (trace != null && line.self) {
				OtherRuns other = runsOf.apply(line);
				trace.othersRead = !takenByPieces(one) && (ofFree || one.crossFree == 0);
				trace.memberFound = other.member.get(line);
				trace.conventionFound = other.convention.get(line);
			}
		}
		return prices;
	}

	/**
	 * A2: the member's and the convention's runs without the lines kept, worked out once per set of lines (known). Most sets
	 * need no run: when leaving them out changes no quantity reached (OtherRuns.sameWithout), the other lines have what they have
	 * with every line in. exact: the runs themselves (the line explained: they say the pieces each promotion counted). A run is
	 * as much work as a way of settle (Cart.priced).
	 */
	OtherRuns otherRuns(Cart cart, Set<CartLine> kept, Predicate<Promotion> member, ConventionRun convention,
			Map<Set<CartLine>, OtherRuns> known, boolean exact) {
		OtherRuns runs = known.get(kept);
		if (runs != null && !(exact && runs.same)) {
			return runs;
		}
		runs = null;
		if (!exact && !kept.isEmpty()) {
			OtherRuns all = otherRuns(cart, Set.of(), member, convention, known, false);
			runs = all.sameWithout(kept) ? all.without(kept) : null;
		}
		if (runs == null) {
			runs = otherRuns(cart, kept, member, convention);
			cart.priced += OTHER_RUN * (member != null && convention.runsTwo ? 2 : 1) * cart.lines.size();
		}
		known.put(kept, runs);
		return runs;
	}

	/** The member's and the convention's runs over the cart's lines but those kept. A2: what a line may take there is read once (Others). */
	private OtherRuns otherRuns(Cart cart, Set<CartLine> kept, Predicate<Promotion> member, ConventionRun convention) {
		OtherRuns runs = new OtherRuns();
		List<CartLine> open = cart.lines.stream().filter(line -> !kept.contains(line)).collect(Collectors.toList());
		runs.counts = kept.isEmpty() ? new ArrayList<>() : null;
		if (member != null) {
			Cart its = new Cart(open, open, cart.codes, member, cart.reads, List.of(), cart.now,
					cart.others == null ? new java.util.EnumMap<>(Level.class) : cart.others.ofMember, null);
			its.counts = runs.counts;
			runs.member = resolveCart(its);
		}
		if (convention.runsTwo) {
			Cart its = new Cart(open, open, cart.codes, convention.pool, cart.reads, List.of(), cart.now,
					cart.others == null ? new java.util.EnumMap<>(Level.class) : cart.others.ofConvention, null);
			its.counts = runs.counts;
			runs.convention = resolveCart(its);
		}
		return runs;
	}

	// ─── 3.11.0 (ZEN, point 5): the promotions of an item, explained ─────────────

	/** The status of a promotion that reaches the item (PromotionOfItemDTO.status). */
	public static final String APPLIED = "APPLIED";

	public static final String CART = "CART";

	public static final String NOT_APPLIED = "NOT_APPLIED";

	/**
	 * Why a promotion that reaches the item does not price the line (PromotionOfItemDTO.reason), in the order the
	 * explanation looks: to come; not for this ticket (members, their level, a convention, its limit); not for this article
	 * (soldé); a "buy A, get B"; its promo code, day, hours; another taking the line (a free promotion, a cross-product
	 * benefit); a more precise level; its quantity; the same level's choice (priority, then the bigger discount); after
	 * its run, a better price (another run's promotion, the ERP discount). UNEXPLAINED never happens (the tests).
	 */
	public enum Reason {
		NOT_STARTED, RESERVED_TO_MEMBERS, RESERVED_TO_MEMBER_LEVELS, RESERVED_TO_CONVENTION, CONVENTION_LIMIT_REACHED,
		CLEARANCE_NOT_MET, CROSS_PRODUCT_BUY, CROSS_PRODUCT_BENEFIT, REQUIRES_CODE, DAY_NOT_MET, TIME_NOT_MET,
		TAKEN_BY_FREE_PROMOTION, CROSS_PRODUCT_ON_LINE, MORE_PRECISE_TARGET, MIN_QUANTITY_NOT_MET, FREE_PIECES_NOT_REACHED,
		LOWER_PRIORITY, SMALLER_DISCOUNT, ERP_DISCOUNT_BETTER, UNEXPLAINED,
		/** 3.12.0, topic 3: as TAKEN_BY_FREE_PROMOTION, the line taken by a progressive promotion. */
		TAKEN_BY_PROGRESSIVE_PROMOTION,
		/** 3.12.0, a linked offer by the ticket's amount: the ticket is below it (without the piece that would be given). */
		AMOUNT_NOT_REACHED
	}

	/**
	 * 3.11.0 (ZEN, point 5; docs/modules/promotion.md, "The promotions of an item"): the price call's own work for this line
	 * (priceLine: the same answer, the same winner; 3.12.0, in a cart, the cart pass's), then every promotion in force or to come that reaches the item, each
	 * with its status and, when not applied, why, from the engine's own filters and what each run found. The same body as
	 * the price call (the cart, the codes, the member, the card): its answer never contradicts the cart. Read on request,
	 * for one item: the price call's queries, the levels it did not need, one query for the promotions to come and the
	 * article given of a "buy A, get B", and in a cart one for those offers when the price call did not read them: the price is
	 * the cart pass's.
	 */
	public ItemPromotionsExplanationDTO explainItemPromotions(Long itemId, BigDecimal quantity, Long customerId,
			List<String> appliedCodes, List<CartCalculateRequestDTO.CartItemDTO> cartLines, String conventionCardNumber,
			Long loyaltyMemberId) {
		return explanation.explainItemPromotions(itemId, quantity, customerId, appliedCodes, cartLines, conventionCardNumber,
				loyaltyMemberId);
	}

	// ─── Cart Promotion Calculation ──────────────────────────────────────────────

	/**
	 * Calculate the best CART-scope promotion for the current cart, plus any
	 * cross-product adjustments ("buy N of A → benefit on Z") triggered by the
	 * cart lines. Called on cart changes, promo-code entry, and before payment.
	 *
	 * @param cartTotal    Cart total TTC (after all line-level discounts), 3.12.0: the goods only, never the fiscal stamp
	 * @param cartItems    Current cart lines (auto-added free lines excluded by the POS)
	 * @param appliedCodes List of promo codes entered by the cashier
	 * @return Cart discount result (cartDiscountAmount=0 if no promotion matched)
	 */
	public CartCalculateResponseDTO calculateCartPromotion(Double cartTotal,
			List<CartCalculateRequestDTO.CartItemDTO> cartItems, List<String> appliedCodes) {
		Reads reads = reading.reads(() -> reading.resolveCustomer(null));
		List<String> codes = (appliedCodes != null) ? appliedCodes : new ArrayList<>();
		CartCalculateResponseDTO response = cartPromotion(cartTotal, cartItems, codes, null, ConventionRun.NONE, null, reads);
		List<CrossOffer> offers = cross.crossOffers(cartItems, codes, reads);
		List<CartLine> lines = offers.isEmpty() ? null : cartLines(cartItems, null, null, reads);
		Cart cart = lines == null ? null : new Cart(lines, codes, PUBLIC, reads, offers);
		response.setCrossProductAdjustments(cross.crossMessages(cartItems, offers, cart, cart == null ? null : resolveCart(cart)));
		return response;
	}

	/**
	 * The cart promotion (public). 3.6.0, B2: with a resolved convention, the best
	 * reserved CART promotion replaces the public one only when it gives strictly more money off the cart total (a tie
	 * keeps the public one); the answer then names its convention (conventionId / conventionCode). 3.10.0: the members'
	 * best one (member: their run's pool, null without one) the same way, before the convention's. Limits L2:
	 * {@code baseDiscount[0]}, when given, receives the money off without the convention (0 without any), the T1 of a
	 * capped reserved ticket discount.
	 */
	private CartCalculateResponseDTO cartPromotion(Double cartTotal, List<CartCalculateRequestDTO.CartItemDTO> cartItems,
			List<String> appliedCodes, Predicate<Promotion> member, ConventionRun convention, double[] baseDiscount,
			Reads reads) {
		CartCalculateResponseDTO response = new CartCalculateResponseDTO();
		response.setCartDiscountAmount(0.0);
		response.setFinalTotal(cartTotal != null ? cartTotal : 0.0);

		LocalDate today = reads.today;
		LocalTime now = LocalTime.now();
		DayOfWeek todayDay = today.getDayOfWeek();
		List<String> codes = (appliedCodes != null) ? appliedCodes : new ArrayList<>();

		if (cartTotal == null || cartTotal <= 0) {
			return response;
		}

		// Find all active CART-scope promotions valid today
		List<Promotion> cartPromos = promotionRepository.findActiveByScope(PromotionScope.CART, today);

		// Select best (highest priority; tiebreaker: the most money off)
		Optional<Promotion> best = bestCartPromotion(cartPromos, PUBLIC, codes, cartTotal, now, todayDay);
		if (member != null) { // 3.10.0, B3
			Optional<Promotion> ofMember = bestCartPromotion(cartPromos, member, codes, cartTotal, now, todayDay);
			if (givesMore(ofMember, best, cartTotal)) {
				best = ofMember;
			}
		}
		if (baseDiscount != null) {
			baseDiscount[0] = best.map(p -> cartDiscount(p, cartTotal)).orElse(0.0);
		}
		boolean reserved = false;
		if (convention.runsTwo) {
			// 3.6.0, B2: the reserved one only when it gives strictly more money off the cart (a tie keeps the other one)
			Optional<Promotion> two = bestCartPromotion(cartPromos, convention.pool, codes, cartTotal, now, todayDay);
			if (givesMore(two, best, cartTotal)) {
				best = two;
				reserved = true;
			}
		}

		if (!best.isPresent()) {
			return response;
		}

		Promotion promo = best.get();
		// 3.7.0: rounded to the millime here, once, as the sale saves it (half up): 5 % of 113.050 is 5.6525, saved 5.653;
		// the till showed 5.652 (toFixed) and a total 1 millime off the saved one
		double discount = Quantities.roundAmount(cartDiscount(promo, cartTotal));
		Double discountPct = null;

		if (promo.getBenefitType() == PromotionBenefitType.PERCENTAGE_DISCOUNT
				&& promo.getDiscountPercentage() != null) {
			discountPct = promo.getDiscountPercentage();
		}
		if (reserved) {
			response.setConventionId(convention.id());
			response.setConventionCode(convention.code());
		}

		response.setMemberPrice(Promotion.isForMembers(promo) ? true : null); // 3.10.0, F2
		response.setPromotionId(promo.getId());
		response.setPromotionName(promo.getName());
		response.setPromotionCode(promo.getCode());
		response.setDiscountPercentage(discountPct);
		response.setCartDiscountAmount(discount);
		response.setFinalTotal(Quantities.roundAmount(cartTotal - discount));

		log.debug("calculateCartPromotion: cartTotal={} → CART_PROMOTION '{}' discount={}", cartTotal,
				promo.getName(), discount);

		return response;
	}

	/**
	 * The best CART promotion of a pool: the highest priority; 3.12.0 (ZEN), between equal ones the one that takes the most
	 * money off this total (to the millime), then the smallest id. Before: any percentage before any amount.
	 */
	private Optional<Promotion> bestCartPromotion(List<Promotion> cartPromos, Predicate<Promotion> pool,
			List<String> codes, Double cartTotal, LocalTime now, DayOfWeek todayDay) {
		return cartPromos.stream()
				.filter(pool)
				.filter(p -> reading.passesCodeFilter(p, codes))
				.filter(p -> reading.passesAmountFilter(p, cartTotal))
				.filter(p -> reading.passesTimeFilter(p, now))
				.filter(p -> reading.passesDayFilter(p, todayDay))
				.max(Comparator
						.comparingInt((Promotion p) -> p.getPriority() != null ? p.getPriority() : 0)
						.thenComparingDouble(p -> Quantities.roundAmount(cartDiscount(p, cartTotal)))
						.thenComparing(OLDEST_LAST));
	}

	/** The candidate CART promotion takes strictly more money off the cart than the one held, to the millime. */
	private static boolean givesMore(Optional<Promotion> candidate, Optional<Promotion> held, double cartTotal) {
		return candidate.isPresent() && Quantities.roundAmount(cartDiscount(candidate.get(), cartTotal))
				> Quantities.roundAmount(held.map(p -> cartDiscount(p, cartTotal)).orElse(0.0));
	}

	/** A CART promotion's money off the cart total: its percentage, else its fixed amount at most the total (core, 3.11.0). */
	private static double cartDiscount(Promotion promo, double cartTotal) {
		return PromotionOffer.ticketDiscount(promo.getBenefitType(), promo.getDiscountPercentage(), promo.getDiscountAmount(),
				cartTotal);
	}

	/**
	 * The cart pass of the till (POST /price-calculate/cart): the cart promotion and the cross-product adjustments as
	 * above, and 3.1.0 (rule 6a) each line priced with the cart around it (lineResults, acrossLines when it differs
	 * from the line priced alone), so the till corrects the lines another line's change moved. A cart of one line: priced alone (3.12.0: two lines of one item are counted together, cartLines).
	 */
	public CartCalculateResponseDTO calculateCartPromotion(Double cartTotal,
			List<CartCalculateRequestDTO.CartItemDTO> cartItems, List<String> appliedCodes, Long customerId) {
		return calculateCartPromotion(cartTotal, cartItems, appliedCodes, customerId, null);
	}

	/**
	 * 3.6.0, conventions step 2, B2: the cart pass with the ticket's convention card (null: exactly as before). The
	 * ticket discount public against reserved, each line's two runs and their merge (class comment); the convention (or
	 * the refusal) at the top of the answer.
	 */
	public CartCalculateResponseDTO calculateCartPromotion(Double cartTotal,
			List<CartCalculateRequestDTO.CartItemDTO> cartItems, List<String> appliedCodes, Long customerId,
			String conventionCardNumber) {
		return calculateCartPromotion(cartTotal, cartItems, appliedCodes, customerId, conventionCardNumber, null);
	}

	/** 3.10.0, B3: with the ticket's loyalty member too (null: exactly as before), its run between the two. */
	public CartCalculateResponseDTO calculateCartPromotion(Double cartTotal,
			List<CartCalculateRequestDTO.CartItemDTO> cartItems, List<String> appliedCodes, Long customerId,
			String conventionCardNumber, Long loyaltyMemberId) {
		Reads reads = reading.reads(() -> reading.resolveCustomer(customerId));
		ConventionRun convention = conventionOf(conventionCardNumber, reads.today);
		Predicate<Promotion> member = memberPoolOf(loyaltyMemberId, reads.today);
		// limits L2: T1, the ticket discount without the convention, for a capped reserved one
		double[] baseDiscount = { 0.0 };
		CartCalculateResponseDTO response = cartPromotion(cartTotal, cartItems, appliedCodes, member, convention,
				baseDiscount, reads);
		List<String> codes = (appliedCodes != null) ? appliedCodes : new ArrayList<>();
		// limits L2: each line's answer without the convention beside the one given (only with a configured limit: the
		// cap's D1)
		List<Priced> priced = convention.limit != null ? new ArrayList<>() : null;
		List<CrossOffer> offers = cross.crossOffers(cartItems, codes, reads);
		List<CartLine> lines = cartLines(cartItems, null, null, reads);
		if (lines == null) {
			lines = gifts.lineAlone(cartItems, reads); // 3.12.0: one line that buys the gift of a linked offer: priced as a cart
		}
		if (lines == null) {
			response.setCrossProductAdjustments(cross.crossMessages(cartItems, offers, null, null));
			// One line left (a line removed, the cart's last one): priced alone, so the till never keeps the
			// free pieces or the hint of a group that no longer exists (screen test of 2026-10-23, case 6)
			for (CartCalculateRequestDTO.CartItemDTO line : cartItems == null ? List.<CartCalculateRequestDTO.CartItemDTO>of()
					: cartItems) {
				if (line == null || line.getItemId() == null || line.getQuantity() == null || line.getQuantity().signum() <= 0) {
					continue;
				}
				Optional<Item> item = itemRepository.findById(line.getItemId());
				if (!item.isPresent()) {
					continue;
				}
				Item lineItem = item.get();
				BigDecimal quantity = line.getQuantity();
				PricingResult pricing = reading.pricing(lineItem, quantity, reads);
				ItemPromotions one = findBestItemPromotion(lineItem, quantity, codes, PUBLIC, reads);
				Priced alone = line.isManualDiscount() ? withoutPromotion(lineItem, quantity, pricing, reads)
						: bestAlone(lineItem, quantity, pricing, one, codes, reads, member, convention);
				alone.answer.setAcrossLines(false);
				response.getLineResults().add(alone.answer);
				if (priced != null) {
					priced.add(alone);
				}
			}
			applyLimit(response, priced, cartTotal, baseDiscount[0], convention);
			return convention.describe(response);
		}
		Cart cart = new Cart(lines, codes, PUBLIC, reads, offers, others(member, convention));
		Map<CartLine, ItemPromotions> resolved = resolveCart(cart);
		Map<CartLine, Priced> prices = linePrices(cart, resolved, member, convention, null);
		if (overLimit(resolved, prices, convention, ticketFactor(response, cartTotal))) { // A2: the convention then takes no line out
			cart = new Cart(lines, codes, PUBLIC, reads, offers, others(member, ConventionRun.NONE));
			resolved = resolveCart(cart);
			prices = linePrices(cart, resolved, member, convention, null);
		}
		if (cart.others != null && !cart.complete) {
			// A2, never more than before: a cart with too many ways for all to be tried is settled as before too (the public promotions
			// alone, then each line at the member's or the convention's price when it is less), and the lower total is the cart's
			Cart before = new Cart(lines, codes, PUBLIC, reads, offers);
			Map<CartLine, ItemPromotions> its = resolveCart(before);
			Map<CartLine, Priced> asBefore = linePrices(before, its, member, convention, null);
			if (paidInAll(asBefore) < paidInAll(prices)) {
				cart = before;
				resolved = its;
				prices = asBefore;
			}
		}
		// 3.12.0: the linked offers, once every line has its price: a line that receives a gift gets its new one
		List<com.digithink.zsretail.store.dto.LinkedOfferDTO> said = gifts.give(lines, resolved, prices, convention, reads).offers;
		response.setLinkedOffers(said.isEmpty() ? null : said);
		response.setCrossProductAdjustments(cross.crossMessages(cartItems, offers, cart, resolved));
		for (CartLine line : lines) {
			PricingResult pricing = reading.pricing(line.item, line.quantity, reads);
			Priced found = prices.get(line);
			if (line.manual) {
				found.answer.setAcrossLines(false);
				response.getLineResults().add(found.answer);
				if (priced != null) {
					priced.add(found);
				}
				continue;
			}
			ItemPromotions oneAlone = findBestItemPromotion(line.item, line.quantity, codes, PUBLIC, reads);
			Priced alone = bestAlone(line.item, line.quantity, pricing, oneAlone, codes, reads, member, convention);
			found.answer.setAcrossLines(!sameAnswer(found.answer, alone.answer));
			ItemPromotions its = resolved.get(line);
			if (convention.limit == null && its.cross != null && its.crossFree == 0 && found.answer.getConventionId() != null) {
				// a "buy A, get B" on a line whose other pieces have the convention's price: the till sends it back, the save keeps
				// the convention (ConventionSaleCheck); with a limit, applyLimit says it on every line that counts
				found.answer.setConventionAmount(Quantities.roundAmount(paidTtc(found.answer, line.item, line.quantity)));
			}
			response.getLineResults().add(found.answer);
			if (priced != null) {
				priced.add(found);
			}
		}
		applyLimit(response, priced, cartTotal, baseDiscount[0], convention);
		return convention.describe(response);
	}

	/** What the cart pays at these prices, VAT included, in millimes. */
	private static long paidInAll(Map<CartLine, Priced> prices) {
		return prices.entrySet().stream().mapToLong(e -> paid(e.getKey(), e.getValue().answer)).sum();
	}

	/**
	 * Limits L2: a line of the cart pass, its answer without the convention (run 1, 3.10.0 or the member run when it won)
	 * and the one given (run 2 when it won).
	 */
	static final class Priced {

		final Item item;
		final BigDecimal quantity;
		final PriceCalculateResponseDTO baseAnswer;
		final PriceCalculateResponseDTO answer;
		/** What the member's and the convention's runs found for the line (null: they do not price it), for a gift on it (withFree). */
		final ItemPromotions ofMember, ofConvention;
		/** With a gift at a percentage (PromotionGifts): the promotion that prices the line's other pieces, if one does. */
		Long beside;

		Priced(Item item, BigDecimal quantity, PriceCalculateResponseDTO baseAnswer, PriceCalculateResponseDTO answer) {
			this(item, quantity, baseAnswer, answer, null, null);
		}

		Priced(Item item, BigDecimal quantity, PriceCalculateResponseDTO baseAnswer, PriceCalculateResponseDTO answer,
				ItemPromotions ofMember, ItemPromotions ofConvention) {
			this.item = item;
			this.quantity = quantity;
			this.baseAnswer = baseAnswer;
			this.answer = answer;
			this.ofMember = ofMember;
			this.ofConvention = ofConvention;
		}

		/** The pieces the line pays: a gift of a linked offer may be free on a line at the member's or the convention's price. */
		BigDecimal paidPieces() {
			return PromotionRules.paidPieces(quantity, answer.getFreeQuantity() != null ? answer.getFreeQuantity() : 0);
		}
	}

	/**
	 * Limits L2 (docs/modules/conventions.md, "The limits: the price calls (L2)"): with a configured limit, what each
	 * counted line counts toward the card's amount per month (conventionAmount), and the proportional cap when less is
	 * left than the convention would give. Nothing without a limit ({@code priced} null), nor when a limit is reached
	 * (no run 2 then: no convention benefit, nothing counted), nor on a cart without a convention benefit.
	 * <ul>
	 * <li>Counted: the lines priced by a reserved promotion (conventionId), or every line when the ticket discount is
	 * the reserved one. Each counts its paid TTC at the convention price times the ticket's factor (1 - the ticket
	 * discount over the cart total, as the save's ConventionUsage.ticketFactor): C is their sum.</li>
	 * <li>C at most what is left (R), or no amount limit: g = 1, each line counts its value.</li>
	 * <li>C above R: g = R / C. Each convention line's discount becomes D1 + g (D2 - D1) in money (D1 its answer's without
	 * the convention, public or the member's, D2 the convention's; no percentage), a reserved ticket discount T1 + g (T2 -
	 * T1) (T1 the best one without the convention, 0 without any); each counted line counts g times its value, rounded to
	 * the millime, the last one taking what is left so they add up to R; the answer's limit says AMOUNT_CAPPED and the share g.</li>
	 * </ul>
	 */
	private static void applyLimit(CartCalculateResponseDTO response, List<Priced> priced, Double cartTotal,
			double baseTicketDiscount, ConventionRun convention) {
		ConventionLimitDTO limit = convention.limit;
		if (priced == null || limit == null || limit.reached()) {
			return;
		}
		boolean reservedTicket = response.getConventionId() != null;
		List<Priced> counted = new ArrayList<>();
		for (Priced p : priced) {
			if (reservedTicket || p.answer.getConventionId() != null) {
				counted.add(p);
			}
		}
		if (counted.isEmpty()) {
			return; // no convention benefit on this cart: not a use, nothing counted
		}
		double total = cartTotal != null ? cartTotal : 0.0;
		double ticket = response.getCartDiscountAmount() != null ? response.getCartDiscountAmount() : 0.0;
		double factor = ticketFactor(response, cartTotal);
		double[] value = new double[counted.size()];
		double c = 0.0;
		for (int i = 0; i < counted.size(); i++) {
			value[i] = paidTtc(counted.get(i).answer, counted.get(i).item, counted.get(i).quantity) * factor;
			c += value[i];
		}
		Double remaining = limit.getRemaining();
		if (remaining == null || Quantities.roundAmount(c) <= remaining) {
			for (int i = 0; i < counted.size(); i++) {
				counted.get(i).answer.setConventionAmount(Quantities.roundAmount(value[i]));
			}
			return;
		}
		double g = remaining / c;
		double given = 0.0;
		for (int i = 0; i < counted.size(); i++) {
			Priced p = counted.get(i);
			if (p.answer.getConventionId() != null) { // a convention line: D1 + g (D2 - D1)
				double d1 = lineDiscount(p.baseAnswer, p.item, p.paidPieces());
				double d2 = lineDiscount(p.answer, p.item, p.paidPieces());
				p.answer.setDiscountPercentage(null);
				p.answer.setPromotionExtraPercentage(null); // 3.11.0: a share of the price, no longer "50 % then 20 %"
				p.answer.setDiscountAmount(Quantities.roundAmount(d1 + g * (d2 - d1)));
				p.answer.setAcrossLines(true); // not what the line alone would get
			}
			double amount = i < counted.size() - 1 ? Quantities.roundAmount(g * value[i])
					: Quantities.roundAmount(remaining - given); // the last line: the amounts add up to R
			amount = Math.max(0.0, Math.min(amount, paidTtc(p.answer, p.item, p.quantity)));
			p.answer.setConventionAmount(amount);
			given += amount;
		}
		if (reservedTicket) { // T1 + g (T2 - T1)
			double blended = Quantities.roundAmount(baseTicketDiscount + g * (ticket - baseTicketDiscount));
			response.setCartDiscountAmount(blended);
			response.setDiscountPercentage(null);
			response.setFinalTotal(Quantities.roundAmount(total - blended));
		}
		limit.setCode(ConventionLimitDTO.AMOUNT_CAPPED);
		limit.setShare(Math.round(g * 1_000_000d) / 1_000_000d);
	}

	/** What the ticket discount leaves to pay of a line, as the save's ConventionUsage.ticketFactor. */
	private static double ticketFactor(CartCalculateResponseDTO response, Double cartTotal) {
		double ticket = response.getCartDiscountAmount() != null ? response.getCartDiscountAmount() : 0.0;
		return cartTotal != null && cartTotal > 0 ? Math.max(0.0, 1.0 - ticket / cartTotal) : 1.0;
	}

	/** Two answers give the line the same price, free pieces and promotion. */
	private static boolean sameAnswer(PriceCalculateResponseDTO a, PriceCalculateResponseDTO b) {
		return Objects.equals(a.getUnitPrice(), b.getUnitPrice())
				&& Objects.equals(a.getDiscountPercentage(), b.getDiscountPercentage())
				&& Objects.equals(a.getDiscountAmount(), b.getDiscountAmount())
				&& Objects.equals(a.getFreeQuantity(), b.getFreeQuantity())
				&& Objects.equals(a.getFreeQuantityAvailable(), b.getFreeQuantityAvailable())
				&& Objects.equals(a.getFreePromotionId(), b.getFreePromotionId())
				&& Objects.equals(a.getPromotionId(), b.getPromotionId())
				&& Objects.equals(a.getSource(), b.getSource());
	}

	// ─── Promo Code Validation ───────────────────────────────────────────────────

	/**
	 * Validate a promo code entered by the cashier.
	 * Returns metadata so the frontend knows which cart items to re-calculate.
	 *
	 * @param code The code entered by the cashier
	 * @return Map with valid=true/false and promotion details when valid
	 */
	public Map<String, Object> validatePromoCode(String code) {
		return validatePromoCode(code, null);
	}

	/**
	 * 3.6.0, conventions step 2, B2: the code of a promotion reserved to a convention is valid only with a card of that
	 * convention (the answer of before, plus conventionId / conventionCode); without it (no card, another convention's,
	 * a refused card, the module off): {valid: false, reason: RESERVED_TO_CONVENTION, conventionId, conventionCode}, the
	 * shape of every refusal of before. A public promotion's code: exactly as before.
	 */
	public Map<String, Object> validatePromoCode(String code, String conventionCardNumber) {
		return validatePromoCode(code, conventionCardNumber, null);
	}

	/**
	 * 3.10.0, B3: the code of a promotion for loyalty members is valid only with a member on the ticket it is for (the answer
	 * of before); else {valid: false, reason}: RESERVED_TO_MEMBERS without an active member, RESERVED_TO_MEMBER_LEVELS
	 * when the promotion names levels and the member's is none of them.
	 */
	public Map<String, Object> validatePromoCode(String code, String conventionCardNumber, Long loyaltyMemberId) {
		return promoCodes.validatePromoCode(code, conventionCardNumber, loyaltyMemberId);
	}

	// ─── 3.6.0, conventions step 2, part B2: run 2 and the merge ───────────────

	/**
	 * A request's convention: none (no card, the module off: exactly as before), a refusal (run 1 only, said in the
	 * answer), or a resolved convention; run 2 runs only when it has an active reserved promotion today.
	 */
	static final class ConventionRun {

		static final ConventionRun NONE = new ConventionRun(ConventionResolver.Resolution.NONE, false);

		final ConventionResolver.Resolution resolution;
		final boolean runsTwo;
		final Predicate<Promotion> pool;
		/** Limits L2: the card against its convention's configured limits; null without a limit (nothing counted). */
		final ConventionLimitDTO limit;

		ConventionRun(ConventionResolver.Resolution resolution, boolean runsTwo) {
			this(resolution, runsTwo, null);
		}

		ConventionRun(ConventionResolver.Resolution resolution, boolean runsTwo, ConventionLimitDTO limit) {
			this(resolution, runsTwo, limit, null);
		}

		/** reserved (A1): the convention's active promotions, read once; run 2 takes them from there. */
		ConventionRun(ConventionResolver.Resolution resolution, boolean runsTwo, ConventionLimitDTO limit, List<Promotion> reserved) {
			this.resolution = resolution;
			this.runsTwo = runsTwo;
			Predicate<Promotion> its = resolution.convention != null ? reservedTo(resolution.convention.getId()) : p -> false;
			this.pool = reserved != null ? new Listed(reserved, its) : its;
			this.limit = limit;
		}

		/** A2: the same run without its limit (the same promotions, read once). */
		ConventionRun withoutLimit() {
			return limit == null ? this : new ConventionRun(this);
		}

		private ConventionRun(ConventionRun limited) {
			this.resolution = limited.resolution;
			this.runsTwo = limited.runsTwo;
			this.pool = limited.pool;
			this.limit = null;
		}

		Long id() {
			return resolution.convention.getId();
		}

		String code() {
			return resolution.convention.getCode();
		}

		/** The convention (or the refusal) at the top of a per-item answer; nothing without a card. */
		PriceCalculateResponseDTO describe(PriceCalculateResponseDTO answer) {
			answer.setConvention(resolution.convention);
			answer.setConventionRefusal(resolution.refusal);
			answer.setConventionLimit(limit);
			return answer;
		}

		CartCalculateResponseDTO describe(CartCalculateResponseDTO answer) {
			answer.setConvention(resolution.convention);
			answer.setConventionRefusal(resolution.refusal);
			answer.setConventionLimit(limit);
			return answer;
		}
	}

	/**
	 * The ticket's convention from the card sent: no card, no resolver or the module off: NONE (no query); else the
	 * resolver's answer, and with a resolved convention one query: its active reserved promotions (none: no run 2). A1: the
	 * promotions themselves where a count was read, on the request's day: run 2 reads nothing more.
	 */
	ConventionRun conventionOf(String conventionCardNumber, LocalDate today) {
		if (conventionResolver == null || !StringUtils.hasText(conventionCardNumber)) {
			return ConventionRun.NONE;
		}
		ConventionResolver.Resolution resolution = conventionResolver.resolveCard(conventionCardNumber);
		if (resolution.convention == null) {
			return resolution.refusal == null ? ConventionRun.NONE : new ConventionRun(resolution, false);
		}
		List<Promotion> its = promotionRepository.findActiveReservedTo(resolution.convention.getId(), today);
		boolean reserved = !its.isEmpty();
		if (!reserved || resolution.limits == null || conventionUsage == null) {
			return new ConventionRun(resolution, reserved, null, its); // no limit configured: exactly as before L2, nothing counted
		}
		// Limits L2: the card's counts (two queries); a limit reached: no run 2, the ticket priced public, said
		ConventionLimitDTO limit = conventionUsage.limitOf(resolution.cardId, resolution.limits, LocalDateTime.now());
		return new ConventionRun(resolution, !limit.reached(), limit, its);
	}

	/**
	 * 3.10.0, B3: the member run's pool: the promotions for members the ticket's one may have (MemberPromotions); null: no
	 * member run (no member sent: no query; no active promotion for members today: one query, the member not read; no active
	 * member). A1: the promotions themselves where a count was read, on the request's day: the member run reads nothing more.
	 */
	Predicate<Promotion> memberPoolOf(Long loyaltyMemberId, LocalDate today) {
		if (memberPromotions == null || loyaltyMemberId == null) {
			return null;
		}
		List<Promotion> forMembers = promotionRepository.findActiveForMembers(today);
		if (forMembers.isEmpty()) {
			return null;
		}
		MemberPromotions.Holder holder = memberPromotions.holderOf(loyaltyMemberId);
		return holder == null ? null : new Listed(forMembers, p -> holder.matches(p) && discountOnly(p));
	}

	/** 3.12.0: a line with a discount typed by hand: its price before any promotion (the till keeps the discount on it). */
	private Priced withoutPromotion(Item item, BigDecimal quantity, PricingResult pricing, Reads reads) {
		PriceCalculateResponseDTO answer = linePrice.price(item, quantity, pricing, new ItemPromotions(reads.today));
		return new Priced(item, quantity, answer, answer);
	}

	/** A line priced alone: its public promotions (one), then the member's and the convention's, when they run. */
	private Priced bestAlone(Item item, BigDecimal quantity, PricingResult pricing, ItemPromotions one, List<String> codes,
			Reads reads, Predicate<Promotion> member, ConventionRun convention) {
		return bestAlone(item, quantity, pricing, one, codes, reads, member, convention, null);
	}

	/** The same, what each run found written to trace (3.11.0, point 5; null: not kept). */
	private Priced bestAlone(Item item, BigDecimal quantity, PricingResult pricing, ItemPromotions found, List<String> codes,
			Reads reads, Predicate<Promotion> member, ConventionRun convention, LinePricing trace) {
		ItemPromotions one = found;
		if (takenByPieces(found)) { // A2: it may leave its free promotion for the member's or the convention's price: a cart of this line
			for (Others others = others(member, convention); others != null; others = others(member, ConventionRun.NONE)) {
				CartLine line = new CartLine(item, quantity, priceOf(null, item), 0, false);
				Cart cart = new Cart(List.of(line), codes, PUBLIC, reads, List.of(), others);
				Map<CartLine, ItemPromotions> resolved = resolveCart(cart);
				one = resolved.get(line);
				if (!others.convention.runsTwo || !overLimit(resolved, linePrices(cart, resolved, member, convention, null), convention, 1.0)) {
					break;
				}
				one = found; // over the card's limit: the convention takes it out of nothing
			}
		}
		boolean open = !takenByPieces(one); // a line a free or a progressive promotion takes: the other runs read nothing
		PriceCalculateResponseDTO publicAnswer = linePrice.price(item, quantity, pricing, one);
		ItemPromotions ofMember = open && member != null ? findBestItemPromotion(item, quantity, codes, member, reads) : null;
		ItemPromotions ofConvention = open && convention.runsTwo
				? findBestItemPromotion(item, quantity, codes, convention.pool, reads) : null;
		if (trace != null) {
			trace.publicFound = one;
			trace.othersRead = open;
			trace.memberFound = ofMember;
			trace.conventionFound = ofConvention;
		}
		return best(item, quantity, pricing, publicAnswer, one, ofMember, ofConvention, convention);
	}

	/**
	 * A line's best price: the public answer, the member run's when strictly better, then the convention's when strictly
	 * better than both. ofMember / ofConvention: what those runs found for the line, null when they do not price it.
	 */
	private Priced best(Item item, BigDecimal quantity, PricingResult pricing, PriceCalculateResponseDTO publicAnswer,
			ItemPromotions publicFound, ItemPromotions ofMember, ItemPromotions ofConvention, ConventionRun convention) {
		return best(item, quantity, quantity, pricing, publicAnswer, publicFound, ofMember, ofConvention, convention);
	}

	/** paid: the pieces the line pays, its free ones left out (withFree): what the discounts are compared on. */
	private Priced best(Item item, BigDecimal quantity, BigDecimal paid, PricingResult pricing, PriceCalculateResponseDTO publicAnswer,
			ItemPromotions publicFound, ItemPromotions ofMember, ItemPromotions ofConvention, ConventionRun convention) {
		PriceCalculateResponseDTO base = publicAnswer;
		if (ofMember != null) {
			base = merged(item, paid, base, publicFound, linePrice.price(item, quantity, pricing, ofMember));
		}
		PriceCalculateResponseDTO answer = base;
		if (ofConvention != null) {
			answer = merged(item, paid, base, publicFound, linePrice.price(item, quantity, pricing, ofConvention));
			if (answer != base) {
				answer.setConventionId(convention.id());
				answer.setConventionCode(convention.code());
			}
		}
		return new Priced(item, quantity, base, answer, ofMember, ofConvention);
	}

	/**
	 * 3.12.0, the linked offers (PromotionGifts): the line with so many of its pieces free by this offer, the other ones at the best
	 * price they have: public, the member's or the convention's (one discount per piece). held: the line's price without the gift.
	 */
	Priced withFree(CartLine line, ItemPromotions found, Priced held, CrossOffer offer, int free, ConventionRun convention, Reads reads) {
		return withFree(line, found, held.ofMember, held.ofConvention, offer, free, convention, reads);
	}

	/** The same, and for a "buy A, get B" (linePrices): its free pieces, or the ones at its discount left out. */
	private Priced withFree(CartLine line, ItemPromotions found, ItemPromotions ofMember, ItemPromotions ofConvention, CrossOffer offer,
			int free, ConventionRun convention, Reads reads) {
		CrossOffer cross = found.cross; // the "buy A, get B" the line has: put back
		int crossFree = found.crossFree;
		List<ItemPromotions> runs = java.util.stream.Stream.of(found, ofMember, ofConvention).filter(Objects::nonNull)
				.collect(Collectors.toList());
		runs.forEach(run -> {
			run.cross = offer;
			run.crossFree = free;
		});
		try {
			PricingResult pricing = reading.pricing(line.item, line.quantity, reads);
			return best(line.item, line.quantity, PromotionRules.paidPieces(line.quantity, free), pricing,
					linePrice.price(line.item, line.quantity, pricing, found), found, ofMember, ofConvention, convention);
		} finally {
			runs.forEach(run -> {
				run.cross = null;
				run.crossFree = 0;
			});
			found.cross = cross;
			found.crossFree = crossFree;
		}
	}

	/**
	 * Rule 6: another run's answer (two) replaces the one held only when it gives strictly more money off the line (in
	 * millimes; a tie keeps the one held), and only a promotion's (its ERP answer never: run 1 holds it already). A line
	 * run 1 gives to a free promotion keeps run 1 (rule 5a). The answer taken keeps run 1's free hint.
	 */
	private static PriceCalculateResponseDTO merged(Item item, BigDecimal quantity, PriceCalculateResponseDTO one,
			ItemPromotions publicFound, PriceCalculateResponseDTO two) {
		if (takenByPieces(publicFound)) {
			return one;
		}
		if (two.getPromotionId() == null || !"PROMOTION".equals(two.getSource())) {
			return one;
		}
		if (Quantities.roundAmount(lineDiscount(two, item, quantity))
				<= Quantities.roundAmount(lineDiscount(one, item, quantity))) {
			return one;
		}
		two.setFreeQuantity(one.getFreeQuantity());
		two.setFreeQuantityAvailable(one.getFreeQuantityAvailable());
		two.setFreePromotionId(one.getFreePromotionId());
		two.setFreePromotionName(one.getFreePromotionName());
		return two;
	}

	/** The cart lines as the cross-product pass reads them (the line asked with its own quantity). */
	private static List<CartCalculateRequestDTO.CartItemDTO> asCartItems(List<CartLine> lines) {
		return lines.stream().map(line -> new CartCalculateRequestDTO.CartItemDTO(line.item.getId(), line.quantity, line.price))
				.collect(Collectors.toList());
	}

	/** 3.11.0 (point 5): a line priced, and what each run found for it (null: the run did not price the line). */
	static final class LinePricing {
		final Item item;
		final BigDecimal quantity;
		final List<String> codes;
		final PricingResult pricing;
		final ConventionRun convention;
		final Predicate<Promotion> member;
		final Reads reads;
		/** 3.12.0: for the explanation, which reads every level of the item: the member's and the convention's price beside free pieces. */
		boolean explained;
		/** The cart the line is counted in; null: the line priced alone. Its "buy A, get B" when they were read (3.12.0). */
		Cart cart;
		boolean offersRead;
		ItemPromotions publicFound;
		ItemPromotions memberFound;
		ItemPromotions conventionFound;
		/** 3.12.0: what the linked offers did with the cart's lines (PromotionGifts); null: the line priced alone. */
		PromotionGifts.Given gifts;
		/** The member's and the convention's runs read the line (not taken by a free promotion, not kept on run 1). */
		boolean othersRead;
		PriceCalculateResponseDTO answer;

		LinePricing(Item item, BigDecimal quantity, List<String> codes, PricingResult pricing, ConventionRun convention,
				Predicate<Promotion> member, Reads reads) {
			this.item = item;
			this.quantity = quantity;
			this.codes = codes;
			this.pricing = pricing;
			this.convention = convention;
			this.member = member;
			this.reads = reads;
		}
	}

	// ─── 3.1.0: quantity promotions counted across the cart lines (rule 6a, decisions B and C of 2026-10-23) ───

	/**
	 * A cart line as the engine counts it: its item, its pieces, its unit price before VAT and, 3.12.0, with it, to the millime
	 * (the free pieces' order), and what decides between two lines at one price (index): its rank, never its place in the cart.
	 */
	static final class CartLine {
		final Item item;
		final BigDecimal quantity;
		final double price;
		final double priceTtc;
		int index;
		/** The line asked (POST /price-calculate): never manual, it is asked to be priced. */
		final boolean self;
		/**
		 * It has a discount typed by hand: it takes nothing, and a "buy N, get M free" does not count it (a piece paid for one is at
		 * full price). It counts as the A of a "buy A, get B", and for the minimum quantity of a percentage or an amount.
		 */
		final boolean manual;
		/** What that discount takes off, VAT included, as the till sent it; null: not told. */
		final Double typed;
		private final int pieces;
		/** Its item has a discount of its own; null: not looked at yet. */
		Boolean ownDiscount;

		CartLine(Item item, BigDecimal quantity, double price, int index, boolean self) {
			this(item, quantity, price, index, self, false);
		}

		CartLine(Item item, BigDecimal quantity, double price, int index, boolean self, boolean manual) {
			this(item, quantity, price, index, self, manual, null);
		}

		CartLine(Item item, BigDecimal quantity, double price, int index, boolean self, boolean manual, Double typed) {
			this.manual = manual;
			this.typed = typed;
			this.item = item;
			this.quantity = quantity;
			this.price = price;
			int vat = item != null && item.getDefaultVAT() != null ? item.getDefaultVAT() : 0;
			this.priceTtc = Quantities.roundAmount(price * (1 + (vat / 100.0)));
			this.index = index;
			this.self = self;
			this.pieces = Quantities.isWhole(quantity) ? quantity.intValue() : 0;
		}

		/** Its whole pieces; none for a quantity not whole (never counted by a quantity promotion, 2.2.1). */
		int pieces() {
			return pieces;
		}
	}

	/**
	 * The cart lines sent, as the engine counts them, in cart order: the line asked (self, when given) with its own
	 * quantity, first when absent from the list. Lines without an item or a quantity are left out. Null when the cart
	 * holds one line: it is priced alone, as before.
	 * <p>
	 * 3.12.0 (Zein, 2026-12-25): two lines of one item are two lines (an item sold by two sellers, a bulk line): their pieces
	 * are counted together, as those of two items. Before, a cart of one item priced each of its lines alone, and the line
	 * asked stood for every line of its item. The line asked is the first line of its item with its quantity, else the first
	 * line of its item.
	 */
	List<CartLine> cartLines(List<CartCalculateRequestDTO.CartItemDTO> sent, Item self, BigDecimal selfQuantity,
			Reads reads) {
		if (sent == null || sent.isEmpty()) {
			return null;
		}
		List<CartCalculateRequestDTO.CartItemDTO> usable = sent.stream()
				.filter(line -> line != null && line.getItemId() != null && line.getQuantity() != null
						&& line.getQuantity().signum() > 0)
				.collect(Collectors.toList());
		CartCalculateRequestDTO.CartItemDTO asked = self == null ? null : usable.stream()
				.filter(line -> line.getItemId().equals(self.getId()) && line.getQuantity().compareTo(selfQuantity) == 0).findFirst()
				.orElseGet(() -> usable.stream().filter(line -> line.getItemId().equals(self.getId())).findFirst().orElse(null));
		if (usable.size() - (asked != null ? 1 : 0) < (self != null ? 1 : 2)) {
			return null;
		}
		Set<Long> others = usable.stream().map(CartCalculateRequestDTO.CartItemDTO::getItemId)
				.collect(Collectors.toCollection(LinkedHashSet::new));
		if (self != null) {
			others.remove(self.getId());
		}
		Map<Long, Item> items = new HashMap<>();
		if (!others.isEmpty()) {
			itemRepository.findAllById(others).forEach(item -> items.put(item.getId(), item));
		}
		reads.expect(items.values());
		if (self != null) {
			items.put(self.getId(), self); // its other lines
		}
		List<CartLine> lines = new ArrayList<>();
		if (self != null && asked == null) {
			lines.add(new CartLine(self, selfQuantity, priceOf(null, self), 0, true));
		}
		for (CartCalculateRequestDTO.CartItemDTO line : usable) {
			if (line == asked) { // the line asked counts once, with its own quantity
				lines.add(new CartLine(self, selfQuantity, priceOf(line, self), lines.size(), true));
				continue;
			}
			Item item = items.get(line.getItemId());
			if (item != null) {
				lines.add(new CartLine(item, line.getQuantity(), priceOf(line, item), lines.size(), false, line.isManualDiscount(),
						line.getManualDiscountAmount()));
			}
		}
		rank(lines, lines.stream().anyMatch(line -> reading.ownDiscount(line, reads)), reads);
		return lines;
	}

	/**
	 * 3.12.0: between two lines at one price, by the item (the smallest id) then the quantity: the order of the lines does not
	 * change the total. Two lines of one item and one quantity: by their discount typed by hand and their price; what is left are
	 * two lines with nothing between them. In a cart with a discount per item (own), two lines at one price are not worth the same: the pieces an
	 * offer gives go first to the one with the lowest percentage (a free piece there takes off the most). An offer's hint is
	 * on its last line of this order too ({@link PromotionRules#lastByRank}).
	 */
	private void rank(List<CartLine> lines, boolean own, Reads reads) {
		List<CartLine> order = new ArrayList<>(lines);
		order.sort(Comparator.comparingDouble((CartLine line) -> own ? reading.percentage(line, reads) : 0.0)
				.thenComparingLong(line -> line.item.getId() != null ? line.item.getId() : 0L)
				.thenComparing(line -> line.quantity).thenComparing(line -> line.manual)
				.thenComparingDouble(line -> line.typed != null ? line.typed : -1.0).thenComparingDouble(line -> line.price)
				.thenComparingInt(line -> line.index));
		for (int i = 0; i < order.size(); i++) {
			order.get(i).index = i;
		}
	}

	/** The unit price the till sent for the line, else the item's; 0 without one. */
	static double priceOf(CartCalculateRequestDTO.CartItemDTO line, Item item) {
		if (line != null && line.getUnitPrice() != null) {
			return line.getUnitPrice();
		}
		return item.getUnitPrice() != null ? item.getUnitPrice() : 0.0;
	}

	/**
	 * Rule 6a (2026-10-23): every line's promotions with the cart around it. Level by level, most specific first
	 * (decision B), over the lines no earlier level took: a promotion counts Q = the whole pieces of those lines it
	 * targets (its minimum quantity and its free pieces read Q, a line not whole keeps its own quantity: never a
	 * quantity promotion), each line takes its best promotion of the level as the cascade does (priority, then value),
	 * and a line taken leaves the next levels. A free promotion giving at least 1 free piece takes every line it counts
	 * (decision C: a line given 0 is priced at full price, no other promotion); its free pieces go cheapest unit price
	 * first (cheapestFirst), and the pieces still to scan to its last line only. Below N + 1 it takes no line, the
	 * hint as before. A percentage or an amount counts every line of its target, whatever that line takes; 3.12.0: a free
	 * promotion only the lines it takes, a piece paid for it has no other discount. Then a free promotion against the discounts
	 * of its own lines' items and against the promotions equal to it (settle).
	 */
	private Map<CartLine, ItemPromotions> resolveCart(Cart cart) {
		Map<Set<CartLine>, Settled> known = new HashMap<>();
		Settled settled = freeOffers.settle(cart, known, WORK);
		cart.complete = settled.complete;
		cross.giveCross(cart, settled.found, choices(cart, LAST_CHOICE, 1));
		freeOffers.keepTrueHints(settled, cart, known);
		return settled.found;
	}

	/**
	 * Find the best promotion for a single item.
	 * Scope priority: ITEM > ITEM_GROUP > SECTION > ITEM_SUBFAMILY > ITEM_FAMILY > CATEGORY > DIVISION > ALL_ITEMS (most specific wins);
	 * 3.1.0, for an item carrying a NAV item number: ITEM on its row > ITEM on its NAV number > its groups (rows and NAV).
	 * Filters are applied per scope: a scope with no eligible candidate falls through to the next one.
	 * Within scope: highest priority wins (ABSOLUTE).
	 * <p>
	 * 2026-10-12: a free promotion takes the line only with at least 1 free piece; the same cascade (each scope read
	 * once) also finds the winner had a free promotion with 0 free piece been allowed: when that winner is such a free
	 * promotion, it is the hint.
	 */
	private ItemPromotions findBestItemPromotion(Item item, BigDecimal quantity, List<String> codes,
			Predicate<Promotion> pool, Reads reads) {
		LocalDate today = reads.today;
		LocalTime now = LocalTime.now();
		DayOfWeek todayDay = today.getDayOfWeek();

		// The scopes, most specific first, read lazily and once per request (read(): the same queries as resolveCart):
		// ITEM on its row, 3.1.0 (ZEN) ITEM on its NAV item number (every variant), ITEM_GROUP (its row's groups and its
		// NAV number's), SECTION, ITEM_SUBFAMILY, ITEM_FAMILY, CATEGORY, DIVISION, ALL_ITEMS. A scope the item has nothing
		// for (no NAV number, no section, no catégorie, no division...) reads nothing: an item without them reads what it read before.
		List<Supplier<List<Promotion>>> scopes = new ArrayList<>();
		for (Level level : Level.values()) {
			scopes.add(() -> reading.read(level, item, pool, reads));
		}

		ItemPromotions found = new ItemPromotions(today);
		Promotion withZeroFree = null;
		for (Supplier<List<Promotion>> scope : scopes) {
			List<Promotion> candidates = scope.get();
			if (found.applied == null) {
				List<Promotion> eligible = reading.eligible(candidates, p -> quantity, codes, now, todayDay, false, pool);
				found.take(PromotionRules.best(eligible), eligible);
			}
			if (withZeroFree == null) {
				withZeroFree = PromotionRules.best(reading.eligible(candidates, p -> quantity, codes, now, todayDay, true, pool));
			}
			if (found.applied != null && withZeroFree != null) {
				break;
			}
		}
		if (withZeroFree != null && withZeroFree.getBenefitType() == PromotionBenefitType.FREE_QUANTITY
				&& freePieces(withZeroFree, quantity) == 0) {
			found.freeHint = withZeroFree;
		}
		if (progressive(found.applied) || (takenByFree(found) || found.freeHint != null)
				&& (found.applied != found.freeHint && !found.tied.isEmpty() || !found.others.isEmpty() || reading.ownDiscount(item, quantity, reads))) {
			// 3.12.0: a free promotion against the item's own discount or an equal promotion: the cart's rule, on a cart of this line.
			// Topic 3: a progressive promotion always: the cascade gives its pieces their percentages (PromotionLevels.take)
			CartLine line = new CartLine(item, quantity, priceOf(null, item), 0, false);
			return resolveCart(new Cart(List.of(line), codes, pool, reads, List.of())).get(line);
		}
		return found;
	}

	// ─── Kept under this name for their callers outside the engine; the rules are in PromotionRules ─────────────

	static double paidTtc(PriceCalculateResponseDTO answer, Item item, BigDecimal quantity) {
		return PromotionRules.paidTtc(answer, item, quantity);
	}

	static double lineDiscount(PriceCalculateResponseDTO answer, Item item, BigDecimal quantity) {
		return PromotionRules.lineDiscount(answer, item, quantity);
	}

	static int freePieces(Promotion p, BigDecimal pieces) {
		return PromotionRules.freePieces(p, pieces);
	}

	static int freeAvailable(Promotion p, BigDecimal pieces) {
		return PromotionRules.freeAvailable(p, pieces);
	}

	static boolean passesQuantityFilter(Promotion p, BigDecimal quantity) {
		return PromotionRules.passesQuantityFilter(p, quantity);
	}
}
