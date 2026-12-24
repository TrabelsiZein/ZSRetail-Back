package com.digithink.zsretail.store.service;

import java.math.BigDecimal;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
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
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import com.digithink.zsretail.core.dto.PricingResult;
import com.digithink.zsretail.core.dto.PromotionOfItemDTO;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemDiscount;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionClearance;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.repository.CustomerRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.service.CustomerService;
import com.digithink.zsretail.core.service.ItemDiscountsOfDay;
import com.digithink.zsretail.core.service.PricingService;
import com.digithink.zsretail.core.service.PromotionsOfItem;
import com.digithink.zsretail.core.utils.LineDiscounts;
import com.digithink.zsretail.core.utils.PromotionExtra;
import com.digithink.zsretail.core.utils.PromotionOffer;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.ConventionLimitDTO;
import com.digithink.zsretail.store.dto.CrossProductAdjustmentDTO;
import com.digithink.zsretail.store.dto.ItemPromotionsExplanationDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;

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
 *     (3.12.0: a line it only gives a discount on may take run 2's price when better).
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
 */
@Service
@Log4j2
public class PromotionCalculationService {

	@Autowired
	private ItemRepository itemRepository;

	@Autowired
	private CustomerRepository customerRepository;

	@Autowired
	private CustomerService customerService;

	@Autowired
	private PricingService pricingService;

	@Autowired
	private PromotionRepository promotionRepository;

	/** 3.6.0, conventions step 2, B2: the card of a price call; absent (a test of before): every ticket without one. */
	@Autowired(required = false)
	private ConventionResolver conventionResolver;

	/** 3.6.0, conventions limits L2: a card's counts, only for a convention with a configured limit. */
	@Autowired(required = false)
	private ConventionUsage conventionUsage;

	/** 3.10.0, B3: the ticket's loyalty member; absent (a test of before): every ticket without one. */
	@Autowired(required = false)
	private MemberPromotions memberPromotions;

	/** 3.6.0: pos.customer-selection.enabled; absent only in the tests built by hand (the selection on, as before). */
	@Autowired(required = false)
	private com.digithink.zsretail.core.config.ApplicationModeService applicationModeService;

	/** 3.6.0: the cashier picks no customer, every price is the default customer's. */
	private boolean customerSelectionOff() {
		return applicationModeService != null && !applicationModeService.isPosCustomerSelectionEnabled();
	}

	/** Run 1: the promotions for everybody (no convention; 3.10.0: nor for loyalty members). */
	static final Predicate<Promotion> PUBLIC = p -> p.getConventionId() == null && !Promotion.isForMembers(p);

	/** Run 2: the promotions reserved to one convention, never a free-piece or a cross-product one. */
	static Predicate<Promotion> reservedTo(Long conventionId) {
		return p -> conventionId.equals(p.getConventionId()) && discountOnly(p);
	}

	/** Neither a free-piece nor a cross-product promotion: what a convention or the members may have. */
	private static boolean discountOnly(Promotion p) {
		return p.getBenefitType() != PromotionBenefitType.FREE_QUANTITY && p.getGetItem() == null
				&& p.getGetNavItemNo() == null;
	}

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
	private LinePricing priceLine(Long itemId, BigDecimal quantity, Long customerId, List<String> appliedCodes,
			List<CartCalculateRequestDTO.CartItemDTO> cartLines, String conventionCardNumber, Long loyaltyMemberId) {
		return priceLine(itemId, quantity, customerId, appliedCodes, cartLines, conventionCardNumber, loyaltyMemberId, null);
	}

	/** again (3.12.0, the explanation): a call's reads, to price the line once more with the cart's "buy A, get B"; null: the price call. */
	private LinePricing priceLine(Long itemId, BigDecimal quantity, Long customerId, List<String> appliedCodes,
			List<CartCalculateRequestDTO.CartItemDTO> cartLines, String conventionCardNumber, Long loyaltyMemberId, Reads again) {

		// Load item
		Item item = itemRepository.findById(itemId)
				.orElseThrow(() -> new IllegalArgumentException("Item not found: " + itemId));

		// Load customer
		Customer customer = resolveCustomer(customerId);

		BigDecimal qty = (quantity != null && quantity.signum() > 0) ? quantity : BigDecimal.ONE;
		List<String> codes = (appliedCodes != null) ? appliedCodes : new ArrayList<>();
		ConventionRun convention = conventionOf(conventionCardNumber);
		Predicate<Promotion> member = memberPoolOf(loyaltyMemberId);
		Reads reads = again != null ? again : reads(() -> customer);
		List<CartLine> lines = cartLines(cartLines, item, qty, reads);

		// Delegate SalesPrice / SalesDiscount to existing PricingService
		PricingResult pricingResult = pricing(item, qty, reads);
		LinePricing run = new LinePricing(item, qty, codes, pricingResult, convention, member, reads);
		if (lines == null) {
			ItemPromotions one = findBestItemPromotion(item, qty, codes, PUBLIC, reads);
			run.answer = convention.describe(bestAlone(item, qty, pricingResult, one, codes, reads, member, convention, run)
					.answer);
			return run;
		}
		CartLine self = lines.stream().filter(line -> line.self).findFirst().orElseThrow(IllegalStateException::new);
		// The "buy A, get B" promotions, one query, read for the other runs, and 3.12.0 for an item with a discount of its own
		boolean offersRead = again != null || member != null || convention.runsTwo || pricingResult.isFromItemDiscount();
		Cart cart = new Cart(lines, codes, PUBLIC, reads, offersRead ? crossOffers(asCartItems(lines), codes, reads) : List.of());
		Map<CartLine, ItemPromotions> oneCart = resolveCart(cart);
		chooseTied(oneCart.get(self), item, qty, pricingResult.getUnitPrice());
		if (!offersRead && countsPaidPieces(oneCart.get(self), pricingResult)) {
			// 3.11.0: a fixed amount with an extra or against an ERP discount: the pieces paid
			offersRead = true;
			cart = new Cart(lines, codes, PUBLIC, reads, crossOffers(asCartItems(lines), codes, reads));
			oneCart = resolveCart(cart);
		}
		run.cart = cart;
		run.offersRead = offersRead;
		run.publicFound = oneCart.get(self);
		PriceCalculateResponseDTO answer = linePrices(cart, oneCart, member, convention, run).get(self).answer;
		ItemPromotions oneAlone = findBestItemPromotion(item, qty, codes, PUBLIC, reads);
		PriceCalculateResponseDTO alone = bestAlone(item, qty, pricingResult, oneAlone, codes, reads, member, convention).answer;
		answer.setAcrossLines(!sameAnswer(answer, alone));
		run.answer = convention.describe(answer);
		return run;
	}

	/**
	 * The line's price from its promotions (found): SalesPrice / SalesDiscount against the promotion, as before 3.1.0.
	 * found.free / available / hintAvailable, when set (a line counted with others), replace the line's own count.
	 */
	private PriceCalculateResponseDTO price(Item item, BigDecimal qty, PricingResult pricingResult, ItemPromotions found) {
		PriceCalculateResponseDTO response = ownPrice(item, qty, pricingResult, found);
		if (found.cross == null) {
			return response;
		}
		Promotion offer = found.cross.promotion; // 3.12.0 (topic 2, step 5): the "buy A, get B" the line takes
		if (found.crossFree > 0) { // its free pieces among the line's, the paid ones at the line's own discount or promotion
			response.setFreeQuantity(found.crossFree);
			response.setFreeQuantityAvailable(0);
			response.setFreePromotionId(offer.getId());
			response.setFreePromotionName(offer.getName());
			if (response.getPromotionId() != null) {
				return response;
			}
			if ("BASE_PRICE".equals(response.getSource())) {
				response.setSource("PROMOTION");
			}
		} else { // one amount for the line, more than its other discount
			response.setDiscountPercentage(null);
			response.setDiscountAmount(found.crossAmount);
			response.setPromotionExtraPercentage(null);
			response.setSource("PROMOTION");
		}
		response.setPromotionId(offer.getId());
		response.setPromotionName(offer.getName());
		response.setPromotionCode(offer.getCode());
		response.setPromotionType(offer.getPromotionType().name());
		return response;
	}

	/** The line's price without a "buy A, get B". */
	private PriceCalculateResponseDTO ownPrice(Item item, BigDecimal qty, PricingResult pricingResult, ItemPromotions found) {
		Long itemId = item.getId();
		PriceCalculateResponseDTO response = new PriceCalculateResponseDTO();
		response.setItemId(itemId);
		response.setPriceIncludesVat(pricingResult.getPriceIncludesVat());

		// Effective unit price: SalesPrice if found, else item base price
		boolean hasSalesPrice = "SALES_PRICE".equals(pricingResult.getSource());
		Double salesDiscountPct = pricingResult.getDiscountPercentage();
		boolean hasSalesDiscount = salesDiscountPct != null && salesDiscountPct > 0;
		Double effectiveUnitPrice = pricingResult.getUnitPrice();

		chooseTied(found, item, qty, effectiveUnitPrice);
		Promotion bestPromotion = found.applied;

		// A free promotion that gives no free piece yet (Q = N): not applied, only its hint (2026-10-12)
		if (found.freeHint != null) {
			response.setFreeQuantity(0);
			response.setFreeQuantityAvailable(
					found.hintAvailable != null ? found.hintAvailable : freeAvailable(found.freeHint, qty));
			response.setFreePromotionId(found.freeHint.getId());
			response.setFreePromotionName(found.freeHint.getName());
		}

		// No promotion found → apply ERP pricing as-is (unchanged behavior)
		if (bestPromotion == null) {
			response.setUnitPrice(effectiveUnitPrice);
			if (hasSalesDiscount) {
				response.setDiscountPercentage(salesDiscountPct);
				response.setSource(hasSalesPrice ? "SALES_PRICE" : "SALES_DISCOUNT");
			} else {
				response.setSource(hasSalesPrice ? "SALES_PRICE" : "BASE_PRICE");
			}
			log.debug("calculateItemPrice: item={} → {} price={}", itemId, response.getSource(), effectiveUnitPrice);
			return response;
		}

		// FREE_QUANTITY: always apply on effective price — quantity benefit, no comparison needed
		if (bestPromotion.getBenefitType() == PromotionBenefitType.FREE_QUANTITY) {
			applyItemPromotionBenefit(response, bestPromotion, effectiveUnitPrice);
			// 3.1.0: counted with other lines, the line's share of the group's free pieces (0 possible: the line is
			// still taken by the promotion, decision C of 2026-10-23)
			int free = found.free != null ? found.free : freePieces(bestPromotion, qty);
			response.setFreeQuantity(free);
			response.setFreeQuantityAvailable(
					found.available != null ? found.available : freeAvailable(bestPromotion, qty));
			response.setFreePromotionId(bestPromotion.getId());
			response.setFreePromotionName(bestPromotion.getName());
			response.setPromotionId(bestPromotion.getId());
			response.setPromotionName(bestPromotion.getName());
			response.setPromotionCode(bestPromotion.getCode());
			response.setPromotionType(bestPromotion.getPromotionType().name());
			response.setSource("PROMOTION");
			log.debug("calculateItemPrice: item={} → FREE_QUANTITY promotion '{}' on price={}", itemId,
					bestPromotion.getName(), effectiveUnitPrice);
			return response;
		}

		// Compute promotion's effective discount % for comparison with SalesDiscount
		double promotionEffectivePct;
		if (bestPromotion.getBenefitType() == PromotionBenefitType.PERCENTAGE_DISCOUNT) {
			promotionEffectivePct = bestPromotion.getDiscountPercentage() != null
					? bestPromotion.getDiscountPercentage() : 0.0;
		} else { // FIXED_DISCOUNT: convert to % based on effective unit price
			promotionEffectivePct = (effectiveUnitPrice != null && effectiveUnitPrice > 0
					&& bestPromotion.getDiscountAmount() != null)
					? (bestPromotion.getDiscountAmount() / effectiveUnitPrice) * 100.0
					: 0.0;
		}
		Double extra = extraOf(found, item, qty, effectiveUnitPrice); // 3.11.0
		if (extra != null) {
			promotionEffectivePct = PromotionExtra.totalPercentage(promotionEffectivePct, extra);
		}

		double salesDiscountValue = hasSalesDiscount ? salesDiscountPct : 0.0;

		// Apply whichever gives the best discount. 3.11.0: a fixed amount against an ERP discount in money on the line (the
		// percentage above is of one piece); without an ERP discount, any promotion that takes something off
		boolean promotionWins = hasSalesDiscount && bestPromotion.getBenefitType() == PromotionBenefitType.FIXED_DISCOUNT
				? fixedBeatsErp(bestPromotion, extra, paidGross(item, effectiveUnitPrice, qty, found.crossFree), salesDiscountPct)
				: promotionEffectivePct > salesDiscountValue;
		if (promotionWins) {
			// Promotion wins — applied on the effective price (base or SalesPrice)
			applyItemPromotionBenefit(response, bestPromotion, effectiveUnitPrice);
			if (extra != null) {
				addExtra(response, extra, paidGross(item, effectiveUnitPrice, qty, found.crossFree));
			}
			response.setPromotionId(bestPromotion.getId());
			response.setPromotionName(bestPromotion.getName());
			response.setPromotionCode(bestPromotion.getCode());
			response.setPromotionType(bestPromotion.getPromotionType().name());
			response.setSource("PROMOTION");
			response.setMemberPrice(Promotion.isForMembers(bestPromotion) ? true : null); // 3.10.0, F2
			log.debug("calculateItemPrice: item={} → PROMOTION '{}' beats SalesDiscount ({}%)", itemId,
					bestPromotion.getName(), salesDiscountValue);
		} else {
			// SalesDiscount is better or equal — keep ERP pricing
			response.setUnitPrice(effectiveUnitPrice);
			if (hasSalesDiscount) {
				response.setDiscountPercentage(salesDiscountPct);
			}
			response.setSource(hasSalesPrice ? "SALES_PRICE" : (hasSalesDiscount ? "SALES_DISCOUNT" : "BASE_PRICE"));
			log.debug("calculateItemPrice: item={} → {} ({}%) beats PROMOTION '{}'", itemId,
					response.getSource(), salesDiscountValue, bestPromotion.getName());
		}

		return response;
	}

	/**
	 * 3.12.0 (ZEN): the promotions left equal by their level and their priority, a percentage, an amount, with an extra or not:
	 * the one that takes the most money off what the line pays (its paid pieces, VAT included, to the millime), then the smallest
	 * id. Asked where the line is priced: its price, its quantity and its free pieces are known there, nothing more is read. An
	 * ERP discount is then compared with that one, as before.
	 */
	private static void chooseTied(ItemPromotions found, Item item, BigDecimal qty, Double unitPrice) {
		if (found.tied.size() < 2) {
			return;
		}
		double paid = paidGross(item, unitPrice, qty, found.crossFree);
		double gross = paid > 0 ? paid : paidGross(item, unitPrice, qty, 0); // every piece free: the choice changes no price
		found.applied = found.tied.stream().max(Comparator.comparingDouble((Promotion p) -> takesOff(p, found.today, gross))
				.thenComparing(OLDEST_LAST)).get();
	}

	/** What a percentage or an amount, with its extra that day, takes off a line that pays gross, to the millime. */
	private static double takesOff(Promotion p, LocalDate day, double gross) {
		Double extra = PromotionExtra.on(p, day);
		double value = valueOf(p);
		boolean percentage = p.getBenefitType() == PromotionBenefitType.PERCENTAGE_DISCOUNT;
		if (extra != null) {
			value = percentage ? PromotionExtra.totalPercentage(value, extra) : PromotionExtra.totalAmount(value, extra, gross);
		}
		return Quantities.roundAmount(percentage ? LineDiscounts.money(gross, value, null) : LineDiscounts.money(gross, null, value));
	}

	/** Its percentage or its amount; 0 for free pieces. */
	private static double valueOf(Promotion p) {
		Double value = p.getBenefitType() == PromotionBenefitType.PERCENTAGE_DISCOUNT ? p.getDiscountPercentage()
				: p.getBenefitType() == PromotionBenefitType.FIXED_DISCOUNT ? p.getDiscountAmount() : null;
		return value != null ? value : 0.0;
	}

	/**
	 * 3.11.0: a fixed amount is taken once for the line, whatever its pieces, the ERP's percentage on each of them: compared in
	 * money on what the line pays (gross, VAT included), the extra in it, to the millime; a tie keeps the ERP discount.
	 */
	private static boolean fixedBeatsErp(Promotion p, Double extra, double gross, double erpPercentage) {
		double amount = p.getDiscountAmount() != null ? p.getDiscountAmount() : 0.0;
		double total = extra != null ? PromotionExtra.totalAmount(amount, extra, gross) : amount;
		return Quantities.roundAmount(LineDiscounts.money(gross, null, total))
				> Quantities.roundAmount(LineDiscounts.money(gross, erpPercentage, null));
	}

	// ─── 3.11.0 (ZEN): a promotion's extra percentage ("Remise supplémentaire") ─────────────

	/**
	 * The extra percentage the line takes with its promotion: in force on the day that picked it, and something left to take
	 * it on (a percentage below 100, a fixed amount below what the line pays); else null, the promotion alone.
	 */
	private static Double extraOf(ItemPromotions found, Item item, BigDecimal qty, Double unitPrice) {
		Promotion p = found.applied;
		Double extra = PromotionExtra.on(p, found.today);
		if (extra == null) {
			return null;
		}
		if (p.getBenefitType() == PromotionBenefitType.PERCENTAGE_DISCOUNT) {
			return p.getDiscountPercentage() == null || p.getDiscountPercentage() < 100 ? extra : null;
		}
		double amount = p.getDiscountAmount() != null ? p.getDiscountAmount() : 0.0;
		return amount < paidGross(item, unitPrice, qty, found.crossFree) ? extra : null;
	}

	/** The extra put into the line's one discount: a percentage stays a percentage, a fixed amount one amount for the line. */
	private static void addExtra(PriceCalculateResponseDTO response, double extra, double gross) {
		if (response.getDiscountAmount() != null) {
			response.setDiscountAmount(PromotionExtra.totalAmount(response.getDiscountAmount(), extra, gross));
		} else {
			response.setDiscountPercentage(PromotionExtra.totalPercentage(
					response.getDiscountPercentage() != null ? response.getDiscountPercentage() : 0.0, extra));
		}
		response.setPromotionExtraPercentage(extra);
	}

	/** What the line pays before its discount, VAT included, as the till counts it: without the free pieces given to it. */
	private static double paidGross(Item item, Double unitPrice, BigDecimal qty, int free) {
		BigDecimal paid = free > 0 ? qty.subtract(BigDecimal.valueOf(free)).max(BigDecimal.ZERO) : qty;
		int vat = item.getDefaultVAT() != null ? item.getDefaultVAT() : 0;
		return Quantities.lineAmount((unitPrice != null ? unitPrice : 0.0) * (1 + (vat / 100.0)), paid);
	}

	/**
	 * The line's promotion is a fixed amount with an extra in force, or against an ERP discount: its total, or the choice
	 * between the two, depends on the pieces the line pays.
	 */
	private static boolean countsPaidPieces(ItemPromotions found, PricingResult pricing) {
		return found.applied != null && found.applied.getBenefitType() == PromotionBenefitType.FIXED_DISCOUNT
				&& (PromotionExtra.on(found.applied, found.today) != null
						|| pricing.getDiscountPercentage() != null && pricing.getDiscountPercentage() > 0);
	}

	// ─── 3.12.0 (ZEN, topic 2, step 5): "buy A, get B", decided here with the line's other prices ─────────────

	/** A "buy A, get B" some line of the cart buys: its promotion, the items that buy, what it gives. */
	private static final class CrossOffer {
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

	/** A cart to price: its lines, the promotions that may price them, and the "buy A, get B" on its items. */
	private static final class Cart {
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
		final List<List<Long>> linked = new ArrayList<>();
		/** The offer each item has (giveCross, linePrices). */
		Map<Long, CrossOffer> chosen = new HashMap<>();

		Cart(List<CartLine> lines, List<String> codes, Predicate<Promotion> pool, Reads reads, List<CrossOffer> offers) {
			this.lines = lines;
			this.codes = codes;
			this.pool = pool;
			this.reads = reads;
			this.offers = offers;
			for (CrossOffer offer : offers) { // the highest priority first, then the smallest id (crossOffers)
				int given = offer.units(lines);
				if (given <= 0) {
					continue;
				}
				units.put(offer, given);
				for (CartLine line : lines) {
					if (offer.givesOn(line.item)) {
						List<CrossOffer> held = on.computeIfAbsent(line.item.getId(), id -> new ArrayList<>());
						if (!held.contains(offer) && (held.isEmpty() || priority(held.get(0).promotion) == priority(offer.promotion))) {
							held.add(offer);
						}
					}
				}
			}
			for (Map.Entry<Long, List<CrossOffer>> item : on.entrySet()) {
				List<Long> together = new ArrayList<>();
				linked.removeIf(items -> items.stream().anyMatch(id -> on.get(id).stream().anyMatch(item.getValue()::contains))
						&& together.addAll(items));
				together.add(item.getKey());
				linked.add(together);
			}
		}

		/** The same with other lines of the same items (a hint's piece scanned). */
		Cart with(List<CartLine> others) {
			return new Cart(others, codes, pool, reads, offers);
		}

		List<CrossOffer> on(CartLine line) {
			return on.getOrDefault(line.item.getId(), List.of());
		}
	}

	/**
	 * The "buy A, get B" each item of the cart has, on its lines (found.cross, crossFree, crossAmount). One offer per item B: the
	 * highest priority, then the lowest amount to pay, then the smallest id. Never on a line a "buy N, get M free" takes.
	 */
	private void giveCross(Cart cart, Map<CartLine, ItemPromotions> found) {
		Map<Long, CrossOffer> choice = new HashMap<>();
		cart.on.forEach((id, offers) -> choice.put(id, offers.get(0)));
		for (List<Long> items : cart.linked) {
			List<CartLine> lines = cart.lines.stream().filter(line -> items.contains(line.item.getId())).collect(Collectors.toList());
			Function<CartLine, PriceCalculateResponseDTO> other = line -> ownPrice(line.item, line.quantity,
					pricing(line.item, line.quantity, cart.reads), found.get(line));
			chooseOffers(cart, items, choice, () -> {
				giveCross(cart, found, lines, choice, other);
				return lines.stream().mapToLong(line -> paid(line, answerOf(line, found.get(line), cart.reads))).sum();
			});
			giveCross(cart, found, lines, choice, other);
		}
		cart.chosen = choice;
	}

	/** Linked items with several offers of one priority: the choice that pays the least (total), the smallest ids first. */
	private static void chooseOffers(Cart cart, List<Long> items, Map<Long, CrossOffer> choice, Supplier<Long> total) {
		List<Long> several = items.stream().filter(id -> cart.on.get(id).size() > 1).collect(Collectors.toList());
		long ways = several.stream().mapToLong(id -> cart.on.get(id).size()).reduce(1, (a, b) -> Math.min(a * b, WAYS_PER_CART));
		if (ways > 1 && ways <= EVERY_CHOICE) {
			tryOffers(cart, several, choice, total);
		} else {
			several.forEach(id -> tryOffers(cart, java.util.Collections.singletonList(id), choice, total)); // one item after the other
		}
	}

	private static void tryOffers(Cart cart, List<Long> items, Map<Long, CrossOffer> choice, Supplier<Long> total) {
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
	}

	/** The choices between offers of one priority tried together for linked items; past it, one item after the other. */
	private static final int EVERY_CHOICE = 64;

	/**
	 * Each offer's pieces on its lines, the cheapest piece first (cheapestFirst), at most a line's whole pieces. Free pieces first:
	 * the line's other pieces keep their discount or promotion. Then the discounts: one per line, taken only when it takes
	 * strictly more money off the line than its other price (other); else its pieces go to the next line. At an ERP price or
	 * discount the line keeps it, as before.
	 */
	private void giveCross(Cart cart, Map<CartLine, ItemPromotions> found, List<CartLine> lines, Map<Long, CrossOffer> choice,
			Function<CartLine, PriceCalculateResponseDTO> other) {
		lines.forEach(line -> found.get(line).clearCross());
		List<CartLine> open = cheapestFirst(lines).stream().filter(line -> line.pieces() > 0 && !takenByFree(found.get(line))
				&& choice.containsKey(line.item.getId())).collect(Collectors.toList());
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
			PriceCalculateResponseDTO held = atErpPrice(line, cart.reads) ? null : other.apply(line);
			double money = held == null ? 0 : offer.discount(line, held.getUnitPrice(), pieces);
			if (held == null || money <= Quantities.roundAmount(lineDiscount(held, line.item, line.quantity))) {
				found.get(line).crossLeft = offer;
				continue;
			}
			found.get(line).cross = offer;
			found.get(line).crossAmount = money;
			left.merge(offer, -pieces, Integer::sum);
		}
	}

	/** What the member's and the convention's runs found for the cart's lines; a line run 1 keeps is in neither. */
	private static final class OtherRuns {
		Map<CartLine, ItemPromotions> member = java.util.Collections.emptyMap();
		Map<CartLine, ItemPromotions> convention = java.util.Collections.emptyMap();
	}

	/**
	 * Each line of the cart at its best price: public (found, its "buy A, get B" given already), then the member's, then the
	 * convention's, each when strictly better; 3.12.0: a "buy A, get B" at a discount only when better than all three. A line a
	 * free promotion takes, or given free pieces, keeps its public price and is left out of the other runs. trace: the line
	 * asked, for the explanation.
	 */
	private Map<CartLine, Priced> linePrices(Cart cart, Map<CartLine, ItemPromotions> found, Predicate<Promotion> member,
			ConventionRun convention, LinePricing trace) {
		Map<CartLine, Priced> prices = new LinkedHashMap<>();
		if (member == null && !convention.runsTwo) {
			cart.lines.forEach(line -> {
				PriceCalculateResponseDTO answer = answerOf(line, found.get(line), cart.reads);
				prices.put(line, new Priced(line.item, line.quantity, answer, answer));
			});
			return prices;
		}
		Map<Set<CartLine>, OtherRuns> runs = new HashMap<>();
		Map<CartLine, Priced> before = convention.limit == null || !convention.runsTwo ? null
				: linePrices(cart, found, member, ConventionRun.NONE, null); // the prices without the convention: a limit's D1
		Map<Long, CrossOffer> choice = new HashMap<>(cart.chosen);
		for (List<Long> items : cart.linked) {
			chooseOffers(cart, items, choice, () -> linePrices(cart, found, choice, member, convention, runs, null).entrySet()
					.stream().mapToLong(e -> paid(e.getKey(), e.getValue().answer)).sum());
		}
		cart.chosen = choice;
		linePrices(cart, found, choice, member, convention, runs, trace).forEach((line, priced) -> prices.put(line,
				before == null ? priced : new Priced(line.item, line.quantity, before.get(line).answer, priced.answer)));
		return prices;
	}

	/**
	 * The same with the "buy A, get B" chosen for each item. The other runs count the pieces of the lines they may price: not those
	 * of a line a free promotion takes or a "buy A, get B" is given to, as before; so a line that takes one at a discount leaves
	 * their count, and the prices are worked out again until no other line does. Its own price there still counts itself.
	 */
	private Map<CartLine, Priced> linePrices(Cart cart, Map<CartLine, ItemPromotions> found, Map<Long, CrossOffer> choice,
			Predicate<Promotion> member, ConventionRun convention, Map<Set<CartLine>, OtherRuns> runs, LinePricing trace) {
		Set<CartLine> taking = new HashSet<>();
		Function<CartLine, OtherRuns> runsOf = line -> {
			Set<CartLine> kept = cart.lines.stream().filter(l -> takenByFree(found.get(l)) || found.get(l).crossFree > 0
					|| l != line && taking.contains(l)).collect(Collectors.toSet());
			return runs.computeIfAbsent(kept, k -> otherRuns(cart, k, member, convention));
		};
		Function<CartLine, Priced> withoutCross = line -> {
			OtherRuns other = runsOf.apply(line);
			PricingResult pricing = pricing(line.item, line.quantity, cart.reads);
			return best(line.item, line.quantity, pricing, price(line.item, line.quantity, pricing, found.get(line)),
					found.get(line), other.member.get(line), other.convention.get(line), convention);
		};
		do {
			giveCross(cart, found, cart.lines, choice, line -> withoutCross.apply(line).answer);
		} while (taking.addAll(cart.lines.stream().filter(line -> found.get(line).cross != null && found.get(line).crossFree == 0)
				.collect(Collectors.toList())));
		Map<CartLine, Priced> prices = new LinkedHashMap<>();
		for (CartLine line : cart.lines) {
			ItemPromotions one = found.get(line);
			if (one.cross != null && one.crossFree == 0) {
				PriceCalculateResponseDTO answer = answerOf(line, one, cart.reads);
				prices.put(line, new Priced(line.item, line.quantity, answer, answer));
			} else {
				prices.put(line, withoutCross.apply(line));
			}
			if (trace != null && line.self) {
				OtherRuns other = runsOf.apply(line);
				trace.othersRead = !takenByFree(one) && one.crossFree == 0;
				trace.memberFound = other.member.get(line);
				trace.conventionFound = other.convention.get(line);
			}
		}
		return prices;
	}

	private OtherRuns otherRuns(Cart cart, Set<CartLine> kept, Predicate<Promotion> member, ConventionRun convention) {
		OtherRuns runs = new OtherRuns();
		List<CartLine> open = cart.lines.stream().filter(line -> !kept.contains(line)).collect(Collectors.toList());
		if (member != null) {
			runs.member = resolveCart(new Cart(open, cart.codes, member, cart.reads, List.of()));
		}
		if (convention.runsTwo) {
			runs.convention = resolveCart(new Cart(open, cart.codes, convention.pool, cart.reads, List.of()));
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
		LOWER_PRIORITY, SMALLER_DISCOUNT, ERP_DISCOUNT_BETTER, UNEXPLAINED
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
		LinePricing called = priceLine(itemId, quantity, customerId, appliedCodes, cartLines, conventionCardNumber,
				loyaltyMemberId);
		Item item = called.item;
		LocalDate today = called.reads.today; // the price call's day
		LocalTime now = LocalTime.now();
		DayOfWeek day = today.getDayOfWeek();

		// Every level as the engine reads it, the soldé condition not applied (it is a reason): most read by the price call
		Map<Long, Integer> levelOf = new HashMap<>();
		Map<Long, Promotion> reached = new LinkedHashMap<>();
		for (Level level : Level.values()) {
			for (Promotion p : readLevel(level, item, today, called.reads)) {
				levelOf.putIfAbsent(p.getId(), level.ordinal());
				reached.putIfAbsent(p.getId(), p);
			}
		}
		// The ones to come and the article given of a "buy A, get B" (PromotionsOfItem: one query)
		for (Promotion p : promotionRepository.findAll(PromotionsOfItem.reaching(java.util.Collections.singletonList(item),
				one -> PricingService.solde(one, called.pricing)).and(PromotionsOfItem.inForceOrLater(today)))) {
			reached.putIfAbsent(p.getId(), p);
		}
		// 3.12.0: in a cart, the "buy A, get B" the price call did not read: the line as the cart pass prices it
		LinePricing run = called.cart == null || called.offersRead ? called
				: priceLine(itemId, quantity, customerId, appliedCodes, cartLines, conventionCardNumber, loyaltyMemberId, called.reads);
		PriceCalculateResponseDTO answer = run.answer;

		ItemPromotionsExplanationDTO result = new ItemPromotionsExplanationDTO();
		result.setItemId(item.getId());
		result.setQuantity(run.quantity);
		result.setPrice(answer);
		boolean promoted = answer.getPromotionId() != null && "PROMOTION".equals(answer.getSource());
		result.setAppliedPromotionId(promoted ? answer.getPromotionId() : null);
		double unit = answer.getUnitPrice() != null ? answer.getUnitPrice() : 0.0;
		int vat = item.getDefaultVAT() != null ? item.getDefaultVAT() : 0;
		double gross = Quantities.lineAmount(unit * (1 + (vat / 100.0)), run.quantity);
		double discount = Quantities.roundAmount(lineDiscount(answer, item, run.quantity));
		result.setLineGross(Quantities.roundAmount(gross));
		result.setLineDiscount(discount);
		result.setLineNet(Quantities.roundAmount(gross - discount));
		ItemDiscount own = run.reads.discounts().of(item); // 3.12.0
		if (own != null) {
			result.setItemDiscount(new ItemPromotionsExplanationDTO.ItemDiscountInForce(own.getPercentage(), own.getStartDate(),
					own.getEndDate(), !promoted && run.pricing.isFromItemDiscount()));
		}

		List<PromotionOfItemDTO> rows = new ArrayList<>();
		for (Promotion p : reached.values()) {
			PromotionOfItemDTO row = PromotionOfItemDTO.of(p, today);
			if (row.getState() == PromotionOfItemDTO.State.UPCOMING) {
				notApplied(row, Reason.NOT_STARTED);
			} else if (promoted && p.getId().equals(answer.getPromotionId())) {
				row.setStatus(APPLIED);
			} else if (run.publicFound.crossFree > 0 && p.getId().equals(run.publicFound.cross.promotion.getId())) {
				row.setStatus(CART); // its free pieces, on a line with another discount
			} else if (!levelOf.containsKey(p.getId())
					|| run.publicFound.crossLeft != null && p.getId().equals(run.publicFound.crossLeft.promotion.getId())) {
				notApplied(row, whyNotGiven(p, run, row)); // the article given of a "buy A, get B"
			} else {
				row.setStatus(NOT_APPLIED);
				row.setReason(whyNot(p, run, levelOf, now, day, row).name());
			}
			rows.add(row);
		}
		Map<String, Integer> statusOrder = Map.of(APPLIED, 0, CART, 1, NOT_APPLIED, 2);
		rows.sort(Comparator.comparing((PromotionOfItemDTO row) -> statusOrder.get(row.getStatus()))
				.thenComparing(row -> row.getState() == PromotionOfItemDTO.State.UPCOMING)
				.thenComparing(row -> levelOf.getOrDefault(row.getPromotionId(), Integer.MAX_VALUE))
				.thenComparing(row -> -(row.getPriority() != null ? row.getPriority() : 0))
				.thenComparing(row -> row.getStartDate() != null ? row.getStartDate() : today)
				.thenComparing(row -> row.getCode() != null ? row.getCode() : ""));
		result.setPromotions(rows);
		return result;
	}

	private static void notApplied(PromotionOfItemDTO row, Reason reason) {
		row.setStatus(NOT_APPLIED);
		row.setReason(reason.name());
	}

	/** Why p, a "buy A, get B" that gives this item, does not price the line; what is kept instead, on row. */
	private Reason whyNotGiven(Promotion p, LinePricing run, PromotionOfItemDTO row) {
		CrossOffer offer = run.cart == null ? null
				: run.cart.units.keySet().stream().filter(o -> o.promotion.getId().equals(p.getId())).findFirst().orElse(null);
		if (offer == null) {
			return Reason.CROSS_PRODUCT_BENEFIT; // A is not in the cart
		}
		ItemPromotions found = run.publicFound;
		if (takenByFree(found)) {
			return beaten(row, found.applied, Reason.TAKEN_BY_FREE_PROMOTION);
		}
		List<CrossOffer> offers = run.cart.on.getOrDefault(run.item.getId(), List.of());
		if (!offers.isEmpty() && !offers.contains(offer)) {
			return beaten(row, offers.get(0).promotion, Reason.LOWER_PRIORITY);
		}
		if (found.crossFree > 0) {
			return beaten(row, found.cross.promotion, Reason.SMALLER_DISCOUNT);
		}
		return found.cross != null || found.crossLeft != null ? betterThanItsRun(row, run.answer)
				: Reason.CROSS_PRODUCT_BENEFIT; // its pieces are on the cart's other lines
	}

	/** Why p, in force and read at one of the item's levels, does not price the line; the one that took it, on row. */
	private Reason whyNot(Promotion p, LinePricing run, Map<Long, Integer> levelOf, LocalTime now, DayOfWeek day,
			PromotionOfItemDTO row) {
		ItemPromotions found;
		if (PUBLIC.test(p)) {
			found = run.publicFound;
		} else if (p.getConventionId() != null) {
			ConventionRun convention = run.convention;
			if (!convention.runsTwo || !convention.pool.test(p)) {
				boolean own = convention.resolution.convention != null && p.getConventionId().equals(convention.id());
				return own && convention.limit != null && convention.limit.reached() ? Reason.CONVENTION_LIMIT_REACHED
						: Reason.RESERVED_TO_CONVENTION;
			}
			found = run.conventionFound;
		} else {
			if (run.member == null) {
				return Reason.RESERVED_TO_MEMBERS;
			}
			if (!run.member.test(p)) {
				return Reason.RESERVED_TO_MEMBER_LEVELS;
			}
			found = run.memberFound;
		}
		if (!meetsClearance(p, run.item, run.reads)) {
			return Reason.CLEARANCE_NOT_MET;
		}
		if (p.getGetItem() != null || p.getGetNavItemNo() != null) {
			return Reason.CROSS_PRODUCT_BUY;
		}
		if (!passesCodeFilter(p, run.codes)) {
			return Reason.REQUIRES_CODE;
		}
		if (!passesDayFilter(p, day)) {
			return Reason.DAY_NOT_MET;
		}
		if (!passesTimeFilter(p, now)) {
			return Reason.TIME_NOT_MET;
		}
		if (found == null) { // its run did not read the line
			return takenByFree(run.publicFound) ? Reason.TAKEN_BY_FREE_PROMOTION : Reason.CROSS_PRODUCT_ON_LINE;
		}
		if (found.left.stream().anyMatch(offer -> offer.getId().equals(p.getId()))) {
			// 3.12.0: a free promotion the line left for its item's discount, an equal promotion or a "buy A, get B"
			return found.crossFree > 0 ? beaten(row, found.cross.promotion, Reason.SMALLER_DISCOUNT) : betterThanItsRun(row, run.answer);
		}
		// 3.12.0: a line that left a free promotion for its item's discount: that promotion still keeps the wider ones away
		Promotion winner = found.applied != null || found.left.isEmpty() ? found.applied : found.left.get(0);
		int level = levelOf.get(p.getId());
		if (found.applied == null && winner != null && !takenByFree(p)) {
			double unit = run.answer.getUnitPrice() != null ? run.answer.getUnitPrice() : 0.0;
			if (takesOff(p, found.today, paidGross(run.item, unit, run.quantity, 0))
					<= Quantities.roundAmount(lineDiscount(run.answer, run.item, run.quantity))) {
				return betterThanItsRun(row, run.answer);
			}
		}
		if (winner != null && levelOf.getOrDefault(winner.getId(), level) < level) {
			return beaten(row, winner, Reason.MORE_PRECISE_TARGET);
		}
		BigDecimal q = run.cart == null || found.quantities == null ? run.quantity
				: found.quantities.getOrDefault(p.getId(), run.quantity);
		if (p.getBenefitType() == PromotionBenefitType.FREE_QUANTITY && freePieces(p, q) == 0) {
			return Reason.FREE_PIECES_NOT_REACHED;
		}
		if (!passesQuantityFilter(p, q)) {
			return Reason.MIN_QUANTITY_NOT_MET;
		}
		if (winner == null) {
			return Reason.UNEXPLAINED;
		}
		if (!winner.getId().equals(p.getId())) {
			int mine = p.getPriority() != null ? p.getPriority() : 0;
			int theirs = winner.getPriority() != null ? winner.getPriority() : 0;
			return beaten(row, winner, mine < theirs ? Reason.LOWER_PRIORITY : Reason.SMALLER_DISCOUNT);
		}
		return betterThanItsRun(row, run.answer);
	}

	/** Its run's choice, not the line's price: another run's promotion gave more, or the ERP price is kept. */
	private static Reason betterThanItsRun(PromotionOfItemDTO row, PriceCalculateResponseDTO answer) {
		if (answer.getPromotionId() != null && "PROMOTION".equals(answer.getSource())) {
			row.setBeatenById(answer.getPromotionId());
			row.setBeatenByCode(answer.getPromotionCode());
			return Reason.SMALLER_DISCOUNT;
		}
		return answer.getDiscountPercentage() != null && answer.getDiscountPercentage() > 0 ? Reason.ERP_DISCOUNT_BETTER
				: Reason.SMALLER_DISCOUNT;
	}

	private static Reason beaten(PromotionOfItemDTO row, Promotion by, Reason reason) {
		row.setBeatenById(by.getId());
		row.setBeatenByCode(by.getCode());
		return reason;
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
		Reads reads = reads(() -> resolveCustomer(null));
		List<String> codes = (appliedCodes != null) ? appliedCodes : new ArrayList<>();
		CartCalculateResponseDTO response = cartPromotion(cartTotal, cartItems, codes, null, ConventionRun.NONE, null, reads);
		List<CrossOffer> offers = crossOffers(cartItems, codes, reads);
		List<CartLine> lines = offers.isEmpty() ? null : cartLines(cartItems, null, null, reads);
		Cart cart = lines == null ? null : new Cart(lines, codes, PUBLIC, reads, offers);
		response.setCrossProductAdjustments(crossMessages(cartItems, offers, cart, cart == null ? null : resolveCart(cart)));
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
				.filter(p -> passesCodeFilter(p, codes))
				.filter(p -> passesAmountFilter(p, cartTotal))
				.filter(p -> passesTimeFilter(p, now))
				.filter(p -> passesDayFilter(p, todayDay))
				.max(Comparator
						.comparingInt((Promotion p) -> p.getPriority() != null ? p.getPriority() : 0)
						.thenComparingDouble(p -> Quantities.roundAmount(cartDiscount(p, cartTotal)))
						.thenComparing(OLDEST_LAST));
	}

	/** 3.12.0: the last tie-break of every choice between promotions: the smallest id wins (it comes last, for a max). */
	private static final Comparator<Promotion> OLDEST_LAST = Comparator.comparing(Promotion::getId,
			Comparator.nullsFirst(Comparator.reverseOrder()));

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
	 * from the line priced alone), so the till corrects the lines another line's change moved. A cart of one item: its line(s) priced alone.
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
		ConventionRun convention = conventionOf(conventionCardNumber);
		Predicate<Promotion> member = memberPoolOf(loyaltyMemberId);
		// limits L2: T1, the ticket discount without the convention, for a capped reserved one
		double[] baseDiscount = { 0.0 };
		Reads reads = reads(() -> resolveCustomer(customerId));
		CartCalculateResponseDTO response = cartPromotion(cartTotal, cartItems, appliedCodes, member, convention,
				baseDiscount, reads);
		List<String> codes = (appliedCodes != null) ? appliedCodes : new ArrayList<>();
		// limits L2: each line's answer without the convention beside the one given (only with a configured limit: the
		// cap's D1)
		List<Priced> priced = convention.limit != null ? new ArrayList<>() : null;
		List<CrossOffer> offers = crossOffers(cartItems, codes, reads);
		List<CartLine> lines = cartLines(cartItems, null, null, reads);
		if (lines == null) {
			response.setCrossProductAdjustments(crossMessages(cartItems, offers, null, null));
			// One item left (a line removed, the cart's last one): each line priced alone, so the till never keeps the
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
				PricingResult pricing = pricing(lineItem, quantity, reads);
				ItemPromotions one = findBestItemPromotion(lineItem, quantity, codes, PUBLIC, reads);
				Priced alone = bestAlone(lineItem, quantity, pricing, one, codes, reads, member, convention);
				alone.answer.setAcrossLines(false);
				response.getLineResults().add(alone.answer);
				if (priced != null) {
					priced.add(alone);
				}
			}
			applyLimit(response, priced, cartTotal, baseDiscount[0], convention);
			return convention.describe(response);
		}
		Cart cart = new Cart(lines, codes, PUBLIC, reads, offers);
		Map<CartLine, ItemPromotions> resolved = resolveCart(cart);
		Map<CartLine, Priced> prices = linePrices(cart, resolved, member, convention, null);
		response.setCrossProductAdjustments(crossMessages(cartItems, offers, cart, resolved));
		for (CartLine line : lines) {
			PricingResult pricing = pricing(line.item, line.quantity, reads);
			Priced found = prices.get(line);
			ItemPromotions oneAlone = findBestItemPromotion(line.item, line.quantity, codes, PUBLIC, reads);
			Priced alone = bestAlone(line.item, line.quantity, pricing, oneAlone, codes, reads, member, convention);
			found.answer.setAcrossLines(!sameAnswer(found.answer, alone.answer));
			response.getLineResults().add(found.answer);
			if (priced != null) {
				priced.add(found);
			}
		}
		applyLimit(response, priced, cartTotal, baseDiscount[0], convention);
		return convention.describe(response);
	}

	/**
	 * Limits L2: a line of the cart pass, its answer without the convention (run 1, 3.10.0 or the member run when it won)
	 * and the one given (run 2 when it won).
	 */
	private static final class Priced {

		final Item item;
		final BigDecimal quantity;
		final PriceCalculateResponseDTO baseAnswer;
		final PriceCalculateResponseDTO answer;

		Priced(Item item, BigDecimal quantity, PriceCalculateResponseDTO baseAnswer, PriceCalculateResponseDTO answer) {
			this.item = item;
			this.quantity = quantity;
			this.baseAnswer = baseAnswer;
			this.answer = answer;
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
		double factor = total > 0 ? Math.max(0.0, 1.0 - ticket / total) : 1.0;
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
				double d1 = lineDiscount(p.baseAnswer, p.item, p.quantity);
				double d2 = lineDiscount(p.answer, p.item, p.quantity);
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

	/** What the line pays, TTC: its paid pieces (the free ones left out) at its unit price with VAT, less its discount. */
	static double paidTtc(PriceCalculateResponseDTO answer, Item item, BigDecimal quantity) {
		double unit = answer.getUnitPrice() != null ? answer.getUnitPrice() : 0.0;
		int vat = item.getDefaultVAT() != null ? item.getDefaultVAT() : 0;
		int free = answer.getFreeQuantity() != null && answer.getFreeQuantity() > 0 ? answer.getFreeQuantity() : 0;
		BigDecimal paid = free > 0 ? quantity.subtract(BigDecimal.valueOf(free)).max(BigDecimal.ZERO) : quantity;
		double gross = Quantities.lineAmount(unit * (1 + (vat / 100.0)), paid);
		return Math.max(0.0, gross - LineDiscounts.money(gross, answer.getDiscountPercentage(), answer.getDiscountAmount()));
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
		Map<String, Object> result = new HashMap<>();

		if (!StringUtils.hasText(code)) {
			result.put("valid", false);
			result.put("reason", "EMPTY_CODE");
			return result;
		}

		Optional<Promotion> opt = promotionRepository.findByCode(code.trim());
		if (!opt.isPresent()) {
			result.put("valid", false);
			result.put("reason", "NOT_FOUND");
			return result;
		}

		Promotion p = opt.get();
		LocalDate today = LocalDate.now();

		// Must be active
		if (!Boolean.TRUE.equals(p.getActive())) {
			result.put("valid", false);
			result.put("reason", "INACTIVE");
			return result;
		}

		// Must require a code (auto promotions cannot be entered as promo codes)
		if (!Boolean.TRUE.equals(p.getRequiresCode())) {
			result.put("valid", false);
			result.put("reason", "NOT_A_PROMO_CODE");
			return result;
		}

		// Date validity
		if (p.getStartDate() != null && today.isBefore(p.getStartDate())) {
			result.put("valid", false);
			result.put("reason", "NOT_STARTED");
			return result;
		}
		if (p.getEndDate() != null && today.isAfter(p.getEndDate())) {
			result.put("valid", false);
			result.put("reason", "EXPIRED");
			return result;
		}

		// 3.10.0, B3: for loyalty members: only with one it is for
		if (Promotion.isForMembers(p)) {
			MemberPromotions.Holder holder = memberPromotions == null ? null : memberPromotions.holderOf(loyaltyMemberId);
			if (holder == null || !holder.matches(p)) {
				result.put("valid", false);
				result.put("reason", holder == null ? "RESERVED_TO_MEMBERS" : "RESERVED_TO_MEMBER_LEVELS");
				return result;
			}
		}

		// 3.6.0, B2: reserved to a convention: only with a card of that convention
		if (p.getConventionId() != null) {
			ConventionResolver.Resolution card = conventionResolver == null ? ConventionResolver.Resolution.NONE
					: conventionResolver.resolveCard(conventionCardNumber);
			if (card.convention == null || !p.getConventionId().equals(card.convention.getId())) {
				result.put("valid", false);
				result.put("reason", "RESERVED_TO_CONVENTION");
				result.put("conventionId", p.getConventionId());
				result.put("conventionCode", conventionResolver == null ? null : conventionResolver.codeOf(p.getConventionId()));
				return result;
			}
			result.put("conventionId", card.convention.getId());
			result.put("conventionCode", card.convention.getCode());
			// limits L2: the card's limit reached, the code gives nothing (only with a configured limit: else no query)
			if (card.limits != null && conventionUsage != null) {
				ConventionLimitDTO limit = conventionUsage.limitOf(card.cardId, card.limits, LocalDateTime.now());
				if (limit.reached()) {
					result.put("valid", false);
					result.put("reason", limit.getCode());
					result.put("conventionLimit", limit);
					return result;
				}
			}
		}

		// Valid — return metadata so frontend can decide which items to re-calculate
		result.put("valid", true);
		result.put("promotionId", p.getId());
		result.put("promotionName", p.getName());
		result.put("promotionType", p.getPromotionType().name());
		result.put("scope", p.getScope().name());
		result.put("benefitType", p.getBenefitType().name());
		result.put("itemId", p.getItem() != null ? p.getItem().getId() : null);
		result.put("itemFamilyId", p.getItemFamily() != null ? p.getItemFamily().getId() : null);
		result.put("itemSubFamilyId", p.getItemSubFamily() != null ? p.getItemSubFamily().getId() : null);
		// 3.1.0 (ZEN): by code, as the items carry them
		result.put("itemCategoryCode", p.getItemCategory() != null ? p.getItemCategory().getCode() : null);
		result.put("itemSectionCode", p.getItemSection() != null ? p.getItemSection().getCode() : null);
		result.put("groupItemIds", p.getScope() == PromotionScope.ITEM_GROUP
				? p.getGroupItems().stream().map(Item::getId).collect(Collectors.toList())
				: null);
		result.put("getItemId", p.getGetItem() != null ? p.getGetItem().getId() : null);
		// 3.1.0 (ZEN): the targets on every variant of an ERP item number
		result.put("navItemNo", p.getNavItemNo());
		result.put("groupNavItemNos", p.getScope() == PromotionScope.ITEM_GROUP
				? p.getGroupNavItemNos().stream().sorted().collect(Collectors.toList())
				: null);
		result.put("getNavItemNo", p.getGetNavItemNo());

		return result;
	}

	// ─── Cross-Product Promotions ("buy N of A → benefit on Z") ─────────────────

	/**
	 * The public "buy A, get B" promotions some line of the cart buys, those of a code not given, or not of the day or hour, left
	 * out: the highest priority first, then the smallest id. The article given never buys: a famille or a group that holds it
	 * would give itself. One query, and the cart's items.
	 */
	private List<CrossOffer> crossOffers(List<CartCalculateRequestDTO.CartItemDTO> cartItems, List<String> codes, Reads reads) {
		List<CrossOffer> offers = new ArrayList<>();
		if (cartItems == null || cartItems.isEmpty()) {
			return offers;
		}
		List<Promotion> promotions = new ArrayList<>(promotionRepository.findActiveCrossProductPromotions(reads.today));
		if (promotions.isEmpty()) {
			return offers;
		}
		promotions.sort(Comparator.comparingInt(PromotionCalculationService::priority).thenComparing(OLDEST_LAST).reversed());
		List<Item> items = itemRepository.findAllById(cartItems.stream().map(CartCalculateRequestDTO.CartItemDTO::getItemId)
				.filter(id -> id != null).distinct().collect(Collectors.toList()));
		reads.expect(items);
		LocalTime now = LocalTime.now();
		for (Promotion p : promotions) {
			// 3.6.0, B2: public only (a reserved one is refused at the save)
			if (!PUBLIC.test(p) || p.getPromotionType() != com.digithink.zsretail.core.model.enumeration.PromotionType.QUANTITY_PROMOTION
					|| p.getMinimumQuantity() == null || p.getMinimumQuantity() <= 0 || !passesCodeFilter(p, codes)
					|| !passesTimeFilter(p, now) || !passesDayFilter(p, reads.today.getDayOfWeek())) {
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
			items.stream().filter(item -> !offer.givesOn(item) && matchesBuyTarget(p, item, reads.today, reads))
					.forEach(item -> offer.buying.add(item.getId()));
			if (!offer.buying.isEmpty()) {
				offers.add(offer);
			}
		}
		return offers;
	}

	/**
	 * The answer's list of the "buy A, get B" the cart gives. 3.12.0: for the messages only ("one more piece of B is free"): the
	 * benefit is in the lines' prices (lineResults), and every line of B says 0 piece here, so that a till of before adds
	 * nothing to it. An offer is left out when another one is on every B of the cart. cart, found: null for a cart of one item.
	 */
	private List<CrossProductAdjustmentDTO> crossMessages(List<CartCalculateRequestDTO.CartItemDTO> cartItems, List<CrossOffer> offers,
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
					: cart.lines.stream().filter(line -> offer.givesOn(line.item)).collect(Collectors.toList());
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
				Item getItem = p.getGetItem();
				adj.setGetItemId(getItem.getId());
				adj.setGetItemCode(getItem.getItemCode());
				adj.setGetItemName(getItem.getName());
				adj.setGetItemUnitPrice(getItem.getUnitPrice());
				adj.setGetItemDefaultVat(getItem.getDefaultVAT());
			} else {
				adj.setGetNavItemNo(offer.navItemNo);
				Item variant = given.isEmpty() ? null : given.get(0).item;
				adj.setGetItemName(variant != null ? variant.getName() : navItemName(offer.navItemNo));
				adj.setGetItemUnitPrice(variant != null ? variant.getUnitPrice() : null);
				adj.setGetItemDefaultVat(variant != null ? variant.getDefaultVAT() : null);
			}
			adj.setEntitledUnits(entitled);
			Map<Long, Integer> none = new LinkedHashMap<>();
			given.forEach(line -> none.put(line.item.getId(), 0));
			if (offer.free()) {
				int units = PromotionOffer.freeUnits(entitled, p.getFreeQuantity());
				adj.setFreeUnits(units);
				adj.setFreeByItemId(none);
				adj.setFreeQuantity(0);
				// The pieces of B still to scan (2026-10-12); none when a "buy N, get M free" has its line: they would not be free
				adj.setFreeQuantityAvailable(its.stream().anyMatch(line -> takenByFree(found.get(line))) ? 0
						: units - its.stream().map(line -> found.get(line)).filter(f -> f.cross == offer).mapToInt(f -> f.crossFree).sum());
			} else {
				adj.setEntitledByItemId(none);
				if (p.getBenefitType() == PromotionBenefitType.PERCENTAGE_DISCOUNT) {
					adj.setDiscountPercentage(p.getDiscountPercentage());
				} else {
					adj.setDiscountAmount(p.getDiscountAmount());
				}
			}
			messages.add(adj);
		}
		return messages;
	}

	/** 3.1.0: the name of an ERP item number no line of the cart carries (the hint "scan X"); the number without one. */
	private String navItemName(String navItemNo) {
		List<Object[]> names = itemRepository.findNavItemNames(java.util.Collections.singleton(navItemNo));
		return names.isEmpty() || names.get(0)[1] == null ? navItemNo : (String) names.get(0)[1];
	}

	/**
	 * 3.1.0 (decision 5 of 2026-10-23): units given to lines cheapest unit price first (cheapestFirst), at most each line's
	 * whole pieces (never on a fraction): line → units, the lines given none left out.
	 */
	static Map<CartLine, Integer> share(List<CartLine> lines, int units) {
		Map<CartLine, Integer> given = new LinkedHashMap<>();
		int left = units;
		for (CartLine line : cheapestFirst(lines)) {
			if (left <= 0) {
				break;
			}
			int give = Math.min(left, line.pieces());
			if (give > 0) {
				given.put(line, give);
				left -= give;
			}
		}
		return given;
	}

	/** 3.12.0 (ZEN): by what the customer pays for a piece, VAT included (before: without it), then by rank, never by the cart. */
	private static List<CartLine> cheapestFirst(List<CartLine> lines) {
		List<CartLine> order = new ArrayList<>(lines);
		order.sort(Comparator.comparingDouble((CartLine line) -> line.priceTtc).thenComparingInt(line -> line.index));
		return order;
	}

	/**
	 * Same-item FREE_QUANTITY "buy N, get M free", repeated for each group of G = N + M pieces (decisions of 2026-10-12:
	 * a free piece is never added on top, it is free only when scanned or read; every group gives its M): of the line's
	 * Q pieces, floor(Q / G) x M + min(M, max(0, (Q mod G) - N)) are free. Buy 2 get 1: Q = 1 to 9 gives 0, 0, 1, 1, 1,
	 * 2, 2, 2, 3. 0 without N or M, and for a quantity not whole. 3.11.0: the formula is in core (PromotionOffer).
	 */
	static int freePieces(Promotion p, BigDecimal pieces) {
		return PromotionOffer.freePieces(p.getMinimumQuantity(), p.getFreeQuantity(), pieces);
	}

	/**
	 * The free pieces of the group in progress not scanned yet (the hint "1 more piece is free"): with r = Q mod (N + M),
	 * M - max(0, r - N) once r reaches N, else 0. Buy 2 get 1: Q = 2 or 5 → 1; 3, 4 or 6 → 0. 0 when freePieces would be.
	 */
	static int freeAvailable(Promotion p, BigDecimal pieces) {
		int n = p.getMinimumQuantity() != null ? p.getMinimumQuantity() : 0;
		int m = p.getFreeQuantity() != null ? p.getFreeQuantity() : 0;
		if (n <= 0 || m <= 0 || pieces == null || pieces.signum() <= 0 || !Quantities.isWhole(pieces)) {
			return 0;
		}
		int r = pieces.intValue() % (n + m);
		return r >= n ? m - Math.max(0, r - n) : 0;
	}

	/**
	 * Does this cart item match the promotion's buy-side target (any scope)? 3.1.0 (ZEN): a NAV item number target
	 * matches every variant carrying it. 3.10.0: a group by the item's own groups (the cascade's reads, shared), never by
	 * loading its items: p is active and valid today, as the groups read.
	 */
	private boolean matchesBuyTarget(Promotion p, Item item, LocalDate today, Reads reads) {
		if (!meetsClearance(p, item, reads)) {
			return false; // 3.10.0: the soldé condition is on the articles bought, not on the benefit item
		}
		String navItemNo = blankToNull(item.getNavItemNo());
		switch (p.getScope()) {
			case ITEM:
				return p.getItem() != null && p.getItem().getId().equals(item.getId())
						|| navItemNo != null && navItemNo.equals(p.getNavItemNo());
			case ITEM_GROUP:
				return contains(readLevel(Level.GROUP, item, today, reads), p);
			case ITEM_SUBFAMILY:
			case ITEM_FAMILY:
			case SECTION:
			case CATEGORY:
			case DIVISION:
				return matchesLevel(p, item);
			case ALL_ITEMS:
				// Every cart line is a buy line; the caller already skips the get-item's own line
				return true;
			default:
				return false;
		}
	}

	/**
	 * Is the item in the promotion's sub-family, family, section or catégorie (its scope)? 3.10.0: or in one of them, for a
	 * promotion on several (its own target is null: only then are Promotion.targets read); or in one of its divisions.
	 */
	private static boolean matchesLevel(Promotion p, Item item) {
		switch (p.getScope()) {
			case ITEM_SUBFAMILY:
				if (item.getItemSubFamily() == null) return false;
				return p.getItemSubFamily() != null
						? Objects.equals(p.getItemSubFamily().getId(), item.getItemSubFamily().getId())
						: targets(p, item.getItemSubFamily().getCode());
			case ITEM_FAMILY:
				if (item.getItemFamily() == null) return false;
				return p.getItemFamily() != null ? Objects.equals(p.getItemFamily().getId(), item.getItemFamily().getId())
						: targets(p, item.getItemFamily().getCode());
			case SECTION: {
				String code = sectionCodeOf(item);
				if (code == null) return false;
				return p.getItemSection() != null ? code.equals(p.getItemSection().getCode()) : targets(p, code);
			}
			case CATEGORY: {
				String code = categoryCodeOf(item);
				if (code == null) return false;
				return p.getItemCategory() != null ? code.equals(p.getItemCategory().getCode()) : targets(p, code);
			}
			case DIVISION:
				return targets(p, divisionCodeOf(item));
			default:
				return false;
		}
	}

	/** 3.10.0: one of the promotion's several targets has this code (in any case, as the database compares it). */
	private static boolean targets(Promotion p, String code) {
		return p.getTargets() != null && code != null
				&& p.getTargets().stream().anyMatch(target -> code.equalsIgnoreCase(target.getCode()));
	}

	/** 3.1.0 (ZEN): the item's section code; null when it has none (blank counts as none). */
	static String sectionCodeOf(Item item) {
		return PromotionsOfItem.sectionCodeOf(item); // 3.11.0: one rule, with the promotions that reach an item
	}

	/** 3.1.0 (ZEN): the item's catégorie code, else its family's; null when neither has one (blank counts as none). */
	static String categoryCodeOf(Item item) {
		return PromotionsOfItem.categoryCodeOf(item);
	}

	/** 3.10.0 (ZEN): the item's division code; null when it has none (blank counts as none). */
	static String divisionCodeOf(Item item) {
		return PromotionsOfItem.divisionCodeOf(item);
	}

	private static String blankToNull(String code) {
		return code == null || code.trim().isEmpty() ? null : code.trim();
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
			this.resolution = resolution;
			this.runsTwo = runsTwo;
			this.pool = resolution.convention != null ? reservedTo(resolution.convention.getId()) : p -> false;
			this.limit = limit;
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
	 * resolver's answer, and with a resolved convention one count of its active reserved promotions (none: no run 2).
	 */
	private ConventionRun conventionOf(String conventionCardNumber) {
		if (conventionResolver == null || !StringUtils.hasText(conventionCardNumber)) {
			return ConventionRun.NONE;
		}
		ConventionResolver.Resolution resolution = conventionResolver.resolveCard(conventionCardNumber);
		if (resolution.convention == null) {
			return resolution.refusal == null ? ConventionRun.NONE : new ConventionRun(resolution, false);
		}
		boolean reserved = promotionRepository.countActiveReservedTo(resolution.convention.getId(), LocalDate.now()) > 0;
		if (!reserved || resolution.limits == null || conventionUsage == null) {
			return new ConventionRun(resolution, reserved); // no limit configured: exactly as before L2, nothing counted
		}
		// Limits L2: the card's counts (two queries); a limit reached: no run 2, the ticket priced public, said
		ConventionLimitDTO limit = conventionUsage.limitOf(resolution.cardId, resolution.limits, LocalDateTime.now());
		return new ConventionRun(resolution, !limit.reached(), limit);
	}

	/**
	 * 3.10.0, B3: the member run's pool: the promotions for members the ticket's one may have (MemberPromotions); null: no
	 * member run (no member sent: no query; no active promotion for members today: one count, the member not read; no active
	 * member).
	 */
	private Predicate<Promotion> memberPoolOf(Long loyaltyMemberId) {
		if (memberPromotions == null || loyaltyMemberId == null
				|| promotionRepository.countActiveForMembers(LocalDate.now()) == 0) {
			return null;
		}
		MemberPromotions.Holder holder = memberPromotions.holderOf(loyaltyMemberId);
		return holder == null ? null : p -> holder.matches(p) && discountOnly(p);
	}

	/** A line priced alone: its public promotions (one), then the member's and the convention's, when they run. */
	private Priced bestAlone(Item item, BigDecimal quantity, PricingResult pricing, ItemPromotions one, List<String> codes,
			Reads reads, Predicate<Promotion> member, ConventionRun convention) {
		return bestAlone(item, quantity, pricing, one, codes, reads, member, convention, null);
	}

	/** The same, what each run found written to trace (3.11.0, point 5; null: not kept). */
	private Priced bestAlone(Item item, BigDecimal quantity, PricingResult pricing, ItemPromotions one, List<String> codes,
			Reads reads, Predicate<Promotion> member, ConventionRun convention, LinePricing trace) {
		boolean open = !takenByFree(one); // a line a free promotion takes: the other runs read nothing
		PriceCalculateResponseDTO publicAnswer = price(item, quantity, pricing, one);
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
		PriceCalculateResponseDTO base = publicAnswer;
		if (ofMember != null) {
			base = merged(item, quantity, base, publicFound, price(item, quantity, pricing, ofMember));
		}
		PriceCalculateResponseDTO answer = base;
		if (ofConvention != null) {
			answer = merged(item, quantity, base, publicFound, price(item, quantity, pricing, ofConvention));
			if (answer != base) {
				answer.setConventionId(convention.id());
				answer.setConventionCode(convention.code());
			}
		}
		return new Priced(item, quantity, base, answer);
	}

	/**
	 * Rule 6: another run's answer (two) replaces the one held only when it gives strictly more money off the line (in
	 * millimes; a tie keeps the one held), and only a promotion's (its ERP answer never: run 1 holds it already). A line
	 * run 1 gives to a free promotion keeps run 1 (rule 5a). The answer taken keeps run 1's free hint.
	 */
	private static PriceCalculateResponseDTO merged(Item item, BigDecimal quantity, PriceCalculateResponseDTO one,
			ItemPromotions publicFound, PriceCalculateResponseDTO two) {
		if (takenByFree(publicFound)) {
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

	/** Run 1 gave the line to a free promotion (its free pieces, or 0 on a line of the group: decision C). */
	private static boolean takenByFree(ItemPromotions found) {
		return found != null && takenByFree(found.applied);
	}

	private static boolean takenByFree(Promotion applied) {
		return applied != null && applied.getBenefitType() == PromotionBenefitType.FREE_QUANTITY;
	}

	/**
	 * An answer's discount in money on the line, as the till and the sale save compute it (LineDiscounts): the unit
	 * price (before VAT) with the item's VAT, times the quantity, then its percentage, else its fixed amount at most
	 * that gross.
	 */
	static double lineDiscount(PriceCalculateResponseDTO answer, Item item, BigDecimal quantity) {
		double unit = answer.getUnitPrice() != null ? answer.getUnitPrice() : 0.0;
		int vat = item.getDefaultVAT() != null ? item.getDefaultVAT() : 0;
		double gross = Quantities.lineAmount(unit * (1 + (vat / 100.0)), quantity);
		return LineDiscounts.money(gross, answer.getDiscountPercentage(), answer.getDiscountAmount());
	}

	/** The cart lines as the cross-product pass reads them (the line asked with its own quantity). */
	private static List<CartCalculateRequestDTO.CartItemDTO> asCartItems(List<CartLine> lines) {
		return lines.stream().map(line -> new CartCalculateRequestDTO.CartItemDTO(line.item.getId(), line.quantity, line.price))
				.collect(Collectors.toList());
	}

	// ─── Private Helpers ────────────────────────────────────────────────────────

	/**
	 * The item's promotions: the one applied, and a free promotion that gives no free piece yet (Q = N) but would take
	 * the line from Q = N + 1, for the hint (null when none).
	 */
	private static final class ItemPromotions {
		/** 3.11.0: the day that picked them (Reads.today); it decides the promotion's extra too. */
		final LocalDate today;
		/**
		 * The "buy A, get B" the line takes (giveCross): its free pieces, not paid (3.11.0: no extra is counted on them), or with
		 * none its money off the line, VAT included; crossLeft: the one that gave less than the line's other price.
		 */
		CrossOffer cross;
		int crossFree;
		double crossAmount;
		CrossOffer crossLeft;
		Promotion applied;
		/**
		 * 3.12.0: applied and the other percentages and amounts of its level and priority: the line's price decides between
		 * them (chooseTied), applied is one of them until then. Empty when nothing is equal to it.
		 */
		List<Promotion> tied = List.of();
		/** 3.12.0: the other promotions of applied's level and priority, of any kind: the line may leave a free promotion for them. */
		List<Promotion> others = List.of();
		Promotion freeHint;
		/** 3.12.0: the free promotions that would take the line, left for its item's own discount or an equal promotion (settle). */
		final List<Promotion> left = new ArrayList<>(0);
		/**
		 * 3.1.0 (rule 6a), the line counted with others: its share of the group's free pieces, the pieces still to scan
		 * (on the group's last line only) and the hint's; null when the line is priced alone (its own count).
		 */
		Integer free;
		Integer available;
		Integer hintAvailable;
		/** 3.11.0, point 5: the line asked counted with others, the quantity each promotion of its levels counted. */
		Map<Long, BigDecimal> quantities;

		ItemPromotions(LocalDate today) {
			this.today = today;
		}

		void clearCross() {
			cross = null;
			crossFree = 0;
			crossAmount = 0;
			crossLeft = null;
		}

		/** The promotion taken at a level, and the ones equal to it. */
		void take(Promotion promotion, List<Promotion> eligible) {
			applied = promotion;
			tied = tiedWith(promotion, eligible);
			others = promotion == null ? List.of() : eligible.stream()
					.filter(p -> p != promotion && priority(p) == priority(promotion)
							&& (valueOf(p) > 0 || p.getBenefitType() == PromotionBenefitType.FREE_QUANTITY))
					.collect(Collectors.toList());
		}
	}

	/**
	 * The promotions a request has read, once per level and key, and its day: read once, so that a request across midnight
	 * picks its promotions, and their extra, on one day (3.11.0). 3.12.0: the discounts per item too, in one query for every
	 * line, and each item's price before any promotion (PricingService), read once.
	 */
	private static final class Reads extends HashMap<String, List<Promotion>> {
		private static final long serialVersionUID = 1L;
		final LocalDate today;
		/** The discounts per item of the day, asked for when a first price is needed. */
		final transient Function<LocalDate, ItemDiscountsOfDay> discountsSource;
		private transient ItemDiscountsOfDay discounts;
		private final transient List<Item> expected = new ArrayList<>();
		/** The request's customer, read when first needed. */
		final transient Supplier<Customer> customerSource;
		transient Customer customer;
		final transient Map<Long, PricingResult> prices = new HashMap<>();

		Reads(LocalDate today, Function<LocalDate, ItemDiscountsOfDay> discountsSource, Supplier<Customer> customerSource) {
			this.today = today;
			this.discountsSource = discountsSource;
			this.customerSource = customerSource;
		}

		ItemDiscountsOfDay discounts() {
			if (discounts == null) {
				discounts = discountsSource.apply(today);
				discounts.expect(expected);
			}
			return discounts;
		}

		/** Items whose price may be needed: their discounts are then read with the first one's, in one query. */
		void expect(Iterable<Item> items) {
			if (discounts == null) {
				items.forEach(expected::add);
			} else {
				discounts.expect(items);
			}
		}
	}

	private Reads reads(Supplier<Customer> customer) {
		return new Reads(LocalDate.now(), day -> pricingService.itemDiscountsOn(day), customer);
	}

	/**
	 * The item's price before any promotion, once per request (PricingService does not look at the quantity): its price or
	 * SalesPrice, with the ERP's discount or, 3.12.0, its own.
	 */
	private PricingResult pricing(Item item, BigDecimal quantity, Reads reads) {
		PricingResult known = reads.prices.get(item.getId());
		if (known == null) {
			if (reads.customer == null) {
				reads.customer = reads.customerSource.get();
			}
			known = reads.discounts().none() ? pricingService.calculateItemPrice(item, reads.customer, quantity, null)
					: pricingService.calculateItemPrice(item, reads.customer, quantity, null, reads.discounts());
			reads.prices.put(item.getId(), known);
		}
		return known;
	}

	/** 3.11.0 (point 5): a line priced, and what each run found for it (null: the run did not price the line). */
	private static final class LinePricing {
		final Item item;
		final BigDecimal quantity;
		final List<String> codes;
		final PricingResult pricing;
		final ConventionRun convention;
		final Predicate<Promotion> member;
		final Reads reads;
		/** The cart the line is counted in; null: the line priced alone. Its "buy A, get B" when they were read (3.12.0). */
		Cart cart;
		boolean offersRead;
		ItemPromotions publicFound;
		ItemPromotions memberFound;
		ItemPromotions conventionFound;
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
		/** The line asked (POST /price-calculate). */
		final boolean self;

		CartLine(Item item, BigDecimal quantity, double price, int index, boolean self) {
			this.item = item;
			this.quantity = quantity;
			this.price = price;
			int vat = item != null && item.getDefaultVAT() != null ? item.getDefaultVAT() : 0;
			this.priceTtc = Quantities.roundAmount(price * (1 + (vat / 100.0)));
			this.index = index;
			this.self = self;
		}

		/** Its whole pieces; none for a quantity not whole (never counted by a quantity promotion, 2.2.1). */
		int pieces() {
			return Quantities.isWhole(quantity) ? quantity.intValue() : 0;
		}
	}

	/** The cascade's levels, most specific first (decision B): each counts only the lines no earlier level took. */
	private enum Level {
		ROW, NAV_ITEM, GROUP, SECTION, SUB_FAMILY, FAMILY, CATEGORY, DIVISION, ALL_ITEMS
	}

	/**
	 * The cart lines sent, as the engine counts them, in cart order: the line asked (self, when given) with its own
	 * quantity, first when absent from the list. Lines without an item or a quantity are left out. Null when the cart
	 * holds no two items: the line is priced alone, as before.
	 */
	private List<CartLine> cartLines(List<CartCalculateRequestDTO.CartItemDTO> sent, Item self, BigDecimal selfQuantity,
			Reads reads) {
		if (sent == null || sent.isEmpty()) {
			return null;
		}
		List<CartCalculateRequestDTO.CartItemDTO> usable = sent.stream()
				.filter(line -> line != null && line.getItemId() != null && line.getQuantity() != null
						&& line.getQuantity().signum() > 0)
				.collect(Collectors.toList());
		Set<Long> others = usable.stream().map(CartCalculateRequestDTO.CartItemDTO::getItemId)
				.collect(Collectors.toCollection(LinkedHashSet::new));
		if (self != null) {
			others.remove(self.getId());
		}
		if (others.size() < (self != null ? 1 : 2)) {
			return null;
		}
		Map<Long, Item> items = new HashMap<>();
		itemRepository.findAllById(others).forEach(item -> items.put(item.getId(), item));
		reads.expect(items.values());
		List<CartLine> lines = new ArrayList<>();
		boolean selfPlaced = false;
		if (self != null && usable.stream().noneMatch(line -> line.getItemId().equals(self.getId()))) {
			lines.add(new CartLine(self, selfQuantity, priceOf(null, self), 0, true));
			selfPlaced = true;
		}
		for (CartCalculateRequestDTO.CartItemDTO line : usable) {
			if (self != null && line.getItemId().equals(self.getId())) {
				if (!selfPlaced) { // the line asked counts once, with its own quantity
					lines.add(new CartLine(self, selfQuantity, priceOf(line, self), lines.size(), true));
					selfPlaced = true;
				}
				continue;
			}
			Item item = items.get(line.getItemId());
			if (item != null) {
				lines.add(new CartLine(item, line.getQuantity(), priceOf(line, item), lines.size(), false));
			}
		}
		rank(lines, lines.stream().anyMatch(line -> ownDiscount(line.item, line.quantity, reads)), reads);
		return lines;
	}

	/**
	 * 3.12.0: between two lines at one price, by the item (the smallest id) then the quantity: the order of the lines does not
	 * change the total. In a cart with a discount per item (own), two lines at one price are not worth the same: the pieces an
	 * offer gives go first to the one with the lowest percentage (a free piece there takes off the most). The list itself
	 * stays in cart order (the hints' last line).
	 */
	private void rank(List<CartLine> lines, boolean own, Reads reads) {
		List<CartLine> order = new ArrayList<>(lines);
		order.sort(Comparator.comparingDouble((CartLine line) -> own ? percentage(line, reads) : 0.0)
				.thenComparingLong(line -> line.item.getId() != null ? line.item.getId() : 0L)
				.thenComparing(line -> line.quantity).thenComparingInt(line -> line.index));
		for (int i = 0; i < order.size(); i++) {
			order.get(i).index = i;
		}
	}

	/** The line's percentage before any promotion; 0 without one. */
	private double percentage(CartLine line, Reads reads) {
		Double percentage = pricing(line.item, line.quantity, reads).getDiscountPercentage();
		return percentage != null ? percentage : 0.0;
	}

	/** The unit price the till sent for the line, else the item's; 0 without one. */
	private static double priceOf(CartCalculateRequestDTO.CartItemDTO line, Item item) {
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
		Settled settled = settle(cart);
		giveCross(cart, settled.found);
		keepTrueHints(settled, cart);
		return settled.found;
	}

	// ─── 3.12.0 (ZEN): a free promotion against a discount per item, or against a promotion equal to it ─────────────

	/** The item's discount is its own (item_discount), not the ERP's: only then may a line leave a free promotion for it. */
	private boolean ownDiscount(Item item, BigDecimal quantity, Reads reads) {
		return reads.discounts().of(item) != null && pricing(item, quantity, reads).isFromItemDiscount();
	}

	/** The line's price or discount is the ERP's: it never leaves a free promotion, and takes an equal percentage first, as before. */
	private boolean atErpPrice(CartLine line, Reads reads) {
		PricingResult price = pricing(line.item, line.quantity, reads);
		return !price.isFromItemDiscount() && ("SALES_PRICE".equals(price.getSource())
				|| price.getDiscountPercentage() != null && price.getDiscountPercentage() > 0);
	}

	/**
	 * A line in a free promotion that may leave it: for its item's own discount, a promotion of the same level and priority, or a
	 * "buy A, get B" on it (step 5).
	 */
	private boolean mayLeave(CartLine line, ItemPromotions found, Cart cart) {
		return takenByFree(found) && (!found.others.isEmpty() && !atErpPrice(line, cart.reads)
				|| ownDiscount(line.item, line.quantity, cart.reads) || mayHaveCross(line, cart));
	}

	/** A "buy A, get B" may be the line's; at an ERP price or discount, only its free pieces, as before. */
	private boolean mayHaveCross(CartLine line, Cart cart) {
		List<CrossOffer> offers = cart.on(line);
		return !offers.isEmpty() && line.pieces() > 0
				&& (offers.stream().anyMatch(CrossOffer::free) || !atErpPrice(line, cart.reads));
	}

	/** Every line that left a free promotion has what it left it for (paid asked before); else this way of pricing the cart is none. */
	private boolean allowed(Map<CartLine, ItemPromotions> found, Reads reads) {
		return found.entrySet().stream().allMatch(e -> e.getValue().left.isEmpty() || e.getValue().applied != null
				|| e.getValue().cross != null || ownDiscount(e.getKey().item, e.getKey().quantity, reads));
	}

	/**
	 * The cart's lines settled: per free promotion the lines that leave it, the promotions compared, and for those left who
	 * would show their hint and how many pieces.
	 */
	private static final class Settled {
		Map<CartLine, ItemPromotions> found;
		Map<Long, Set<CartLine>> leaving = new HashMap<>();
		final Set<Long> compared = new HashSet<>();
		/** promotion:line: a line that left a free promotion for an equal one, compared with that one too. */
		final Set<String> again = new HashSet<>();
		final Map<Long, CartLine> hintLine = new HashMap<>();
		final Map<Long, Integer> hintPieces = new HashMap<>();
		/** The ways tried for the cart so far, one count for the whole comparison (WAYS_PER_CART); [1]: was there a choice. */
		int[] ways = new int[2];
		/** The lines of a promotion leave it all together or not at all: the rule the others are measured against. */
		boolean together;
		/** What the cart pays this way, in millimes. */
		long paid;
	}

	/** A free promotion with at most this many lines of discounted items: every way they may leave it is tried (63 at most). */
	static final int EVERY_WAY_LINES = 6;
	/** The ways tried for one cart; past it, the discounted lines of a promotion leave it all together or not at all. */
	private static final int WAYS_PER_CART = 200;

	/**
	 * "Buy N, get M free" on lines whose item has a discount of its own, or that an equal promotion (same level and priority)
	 * reaches, in money, VAT included, on the whole cart: the promotion on every line it counts, as always, against each way some
	 * of those lines leave it. A line leaves for its item's discount or an equal promotion only, never for a wider level nor a
	 * lower priority; the promotion counts the lines that stay, which go on to the next levels when it gives them nothing more.
	 * The cart that pays the least wins; a tie keeps the most lines on their percentage, then the smallest promotion ids. Up to
	 * EVERY_WAY_LINES such lines in the cart every way is tried (everyWay): the lowest total there is. Above, the promotions are
	 * compared one after the other, by their id: every way up to EVERY_WAY_LINES lines in one, beyond by what the lines gain, the
	 * most first (none, one, two... all). Never by the place in the cart (rank): the order of the lines does not change the total.
	 * Never for an ERP price or discount. No query more: what the levels hold is read already.
	 * <p>
	 * Two limits. One cart tries WAYS_PER_CART ways at most: past it the lines of a promotion leave it all together or not at
	 * all, as many comparisons as there are free promotions. And the cart never pays more than with that rule for every
	 * promotion: the promotions being compared one after the other, a choice that is the best for the first may cost more
	 * once the next ones are compared; so, when there was a choice, the cart is worked out that way too and the cheaper kept.
	 */
	private Settled settle(Cart cart) {
		Settled settled = new Settled();
		settled.found = resolve(cart, settled.leaving);
		int choices = (int) cart.lines.stream().filter(line -> mayLeave(line, settled.found.get(line), cart)).count();
		if (choices == 0) {
			return settled;
		}
		if (choices <= EVERY_WAY_LINES) {
			Settled best = everyWay(settled, cart);
			if (best != null) {
				return best;
			}
		}
		settle(settled, new HashSet<>(), new HashSet<>(), cart);
		if (settled.ways[1] == 0) {
			return settled; // no promotion had two lines to choose from
		}
		Settled together = new Settled();
		together.together = true;
		together.found = resolve(cart, together.leaving);
		settle(together, new HashSet<>(), new HashSet<>(), cart);
		if (paid(together.found, cart) >= paid(settled.found, cart)) {
			return settled;
		}
		together.ways = settled.ways;
		return together;
	}

	/**
	 * A small cart: every way its lines may leave their free promotions, one after the other, a line in an equal one leaving it in
	 * its turn: the lowest total there is. Null past WAYS_PER_CART ways: the promotions are then compared one by one.
	 */
	private Settled everyWay(Settled whole, Cart cart) {
		Set<Map<Long, Set<CartLine>>> seen = new HashSet<>();
		seen.add(whole.leaving);
		List<Settled> ways = new ArrayList<>();
		ways.add(whole);
		Settled best = whole;
		Map<Long, CartLine> hintLine = new HashMap<>();
		Map<Long, Integer> hintPieces = new HashMap<>();
		for (int i = 0; i < ways.size(); i++) {
			Settled way = ways.get(i);
			way.paid = paid(way.found, cart);
			if (i > 0 && allowed(way.found, cart.reads) && better(way, best, cart)) {
				best = way;
			}
			for (CartLine line : cart.lines) {
				ItemPromotions found = way.found.get(line);
				if (!mayLeave(line, found, cart)) {
					continue;
				}
				Long offer = found.applied.getId();
				if (!hintLine.containsKey(offer)) {
					CartLine last = cart.lines.stream().filter(l -> applies(found.applied, way.found.get(l))).reduce((a, b) -> b).get();
					hintLine.put(offer, last);
					hintPieces.put(offer, way.found.get(last).available);
				}
				Settled next = new Settled();
				next.leaving.putAll(way.leaving);
				Set<CartLine> gone = new HashSet<>(way.leaving.getOrDefault(offer, Set.of()));
				gone.add(line);
				next.leaving.put(offer, gone);
				if (!seen.add(next.leaving)) {
					continue;
				}
				if (seen.size() > WAYS_PER_CART) {
					return null;
				}
				next.found = resolve(cart, next.leaving);
				ways.add(next);
			}
		}
		best.ways[0] = ways.size();
		best.hintLine.putAll(hintLine);
		best.hintPieces.putAll(hintPieces);
		return best;
	}

	/**
	 * The way that pays the least; equal, the most lines at their item's own discount, the fewest in a "buy A, get B", then the
	 * smallest promotion ids, line after line by their rank: never the cart's order.
	 */
	private boolean better(Settled way, Settled held, Cart cart) {
		if (way.paid != held.paid) {
			return way.paid < held.paid;
		}
		int own = ownPrices(way, cart.reads) - ownPrices(held, cart.reads);
		if (own != 0) {
			return own > 0;
		}
		long given = held.found.values().stream().filter(found -> found.cross != null).count()
				- way.found.values().stream().filter(found -> found.cross != null).count();
		if (given != 0) {
			return given > 0;
		}
		List<CartLine> ranked = new ArrayList<>(cart.lines);
		ranked.sort(Comparator.comparingInt(line -> line.index));
		for (CartLine line : ranked) {
			int compared = Long.compare(appliedId(way.found.get(line)), appliedId(held.found.get(line)));
			if (compared != 0) {
				return compared < 0;
			}
		}
		return false;
	}

	private int ownPrices(Settled way, Reads reads) {
		return (int) way.found.entrySet().stream().filter(e -> ownDiscount(e.getKey().item, e.getKey().quantity, reads)
				&& !"PROMOTION".equals(answerOf(e.getKey(), e.getValue(), reads).getSource())).count();
	}

	private static long appliedId(ItemPromotions found) {
		return found.applied == null || found.applied.getId() == null ? Long.MAX_VALUE : found.applied.getId();
	}

	/**
	 * waiting: the free promotions of the cart around this comparison, compared in their turn. moved: the lines that left a
	 * promotion on the way here: one of them a waiting promotion takes is compared with it (it was not in it before).
	 */
	private void settle(Settled settled, Set<Long> waiting, Set<CartLine> moved, Cart cart) {
		while (true) {
			Map<CartLine, ItemPromotions> whole = settled.found;
			Promotion offer = null;
			for (Map.Entry<CartLine, ItemPromotions> e : whole.entrySet()) {
				Promotion p = e.getValue().applied;
				if (takenByFree(e.getValue()) && (offer == null || p.getId() < offer.getId())
						&& mayLeave(e.getKey(), e.getValue(), cart)
						&& (fresh(p, settled, waiting) || fell(e.getKey(), p, settled, moved))) {
					offer = p;
				}
			}
			if (offer == null) {
				return;
			}
			Promotion compared = offer;
			boolean again = !fresh(offer, settled, waiting);
			List<CartLine> group = cart.lines.stream().filter(line -> applies(compared, whole.get(line))).collect(Collectors.toList());
			List<CartLine> own = group.stream().filter(line -> mayLeave(line, whole.get(line), cart))
					.filter(line -> !again || fell(line, compared, settled, moved)).collect(Collectors.toList());
			if (again) {
				own.forEach(line -> settled.again.add(compared.getId() + ":" + line.index));
			} else {
				settled.compared.add(offer.getId());
			}
			Set<Long> around = new HashSet<>(waiting);
			whole.values().stream().filter(PromotionCalculationService::takenByFree).forEach(f -> around.add(f.applied.getId()));
			Settled best = null;
			List<Set<CartLine>> ways = ways(own, whole, cart.reads);
			for (Set<CartLine> out : ways) {
				if ((settled.together || settled.ways[0] >= WAYS_PER_CART) && out != ways.get(ways.size() - 1)) {
					continue;
				}
				settled.ways[0]++;
				settled.ways[1] += ways.size() > 1 ? 1 : 0;
				Settled apart = new Settled();
				apart.ways = settled.ways;
				apart.together = settled.together;
				apart.compared.addAll(settled.compared);
				apart.again.addAll(settled.again);
				apart.leaving.putAll(settled.leaving);
				Set<CartLine> gone = new HashSet<>(settled.leaving.getOrDefault(offer.getId(), Set.of()));
				gone.addAll(out);
				apart.leaving.put(offer.getId(), gone);
				apart.found = resolve(cart, apart.leaving);
				Set<CartLine> movedNow = new HashSet<>(moved);
				movedNow.addAll(out);
				settle(apart, around, movedNow, cart);
				apart.paid = paid(apart.found, cart);
				if (allowed(apart.found, cart.reads) && (best == null || better(apart, best, cart))) {
					best = apart;
				}
			}
			settled.paid = paid(whole, cart);
			if (best != null && (!allowed(whole, cart.reads) || better(best, settled, cart))) {
				CartLine last = group.get(group.size() - 1);
				settled.hintLine.putAll(best.hintLine);
				settled.hintPieces.putAll(best.hintPieces);
				settled.hintLine.put(offer.getId(), last);
				settled.hintPieces.put(offer.getId(), whole.get(last).available);
				settled.found = best.found;
				settled.leaving = best.leaving;
				settled.compared.addAll(best.compared);
				settled.again.addAll(best.again);
			}
		}
	}

	/** The promotion was not compared yet, here or around. */
	private static boolean fresh(Promotion p, Settled settled, Set<Long> waiting) {
		return !settled.compared.contains(p.getId()) && !waiting.contains(p.getId());
	}

	/** The line left a promotion on the way here and was not compared with this one since. */
	private static boolean fell(CartLine line, Promotion p, Settled settled, Set<CartLine> moved) {
		return moved.contains(line) && !settled.again.contains(p.getId() + ":" + line.index);
	}

	/**
	 * The ways the discounted lines of a free promotion may leave it, each the lines that leave: every one of them up to
	 * EVERY_WAY_LINES lines; above, by their percentage, the highest first. All of them together is the last of the list: the
	 * only one tried once the cart's count is spent. The lines in an order of their own (percentage, price, item, quantity),
	 * so that the cart's order decides nothing.
	 */
	private List<Set<CartLine>> ways(List<CartLine> own, Map<CartLine, ItemPromotions> whole, Reads reads) {
		Map<CartLine, Double> gain = new HashMap<>();
		own.forEach(line -> gain.put(line, percentageOut(line, whole.get(line), reads)));
		List<CartLine> sorted = new ArrayList<>(own);
		sorted.sort(Comparator.comparingDouble((CartLine line) -> -gain.get(line)).thenComparingDouble(line -> line.priceTtc)
				.thenComparingInt(line -> line.index));
		List<Set<CartLine>> ways = new ArrayList<>();
		if (sorted.size() <= EVERY_WAY_LINES) {
			for (int mask = 1; mask < 1 << sorted.size(); mask++) {
				Set<CartLine> out = new HashSet<>();
				for (int i = 0; i < sorted.size(); i++) {
					if ((mask & 1 << i) != 0) {
						out.add(sorted.get(i));
					}
				}
				ways.add(out);
			}
		} else {
			for (int i = 1; i <= sorted.size(); i++) {
				ways.add(new HashSet<>(sorted.subList(0, i)));
			}
		}
		return ways;
	}

	/** What the line saves out of its free promotion, in percent of its price: its own discount or the best equal promotion. */
	private double percentageOut(CartLine line, ItemPromotions found, Reads reads) {
		double best = ownDiscount(line.item, line.quantity, reads) ? percentage(line, reads) : 0.0;
		double gross = paidGross(line.item, pricing(line.item, line.quantity, reads).getUnitPrice(), line.quantity, 0);
		for (Promotion p : found.others) {
			best = Math.max(best, p.getBenefitType() == PromotionBenefitType.FREE_QUANTITY
					? 100.0 * p.getFreeQuantity() / (p.getMinimumQuantity() + p.getFreeQuantity())
					: gross > 0 ? 100.0 * takesOff(p, found.today, gross) / gross : 0.0);
		}
		return best;
	}

	private static boolean applies(Promotion p, ItemPromotions found) {
		return found.applied != null && found.applied.getId().equals(p.getId());
	}

	/** What the lines pay, VAT included, in millimes, their "buy A, get B" given on the way. */
	private long paid(Map<CartLine, ItemPromotions> found, Cart cart) {
		giveCross(cart, found);
		return found.entrySet().stream().mapToLong(e -> paid(e.getKey(), answerOf(e.getKey(), e.getValue(), cart.reads))).sum();
	}

	private static long paid(CartLine line, PriceCalculateResponseDTO answer) {
		return Math.round(Quantities.roundAmount(paidTtc(answer, line.item, line.quantity)) * 1000);
	}

	private PriceCalculateResponseDTO answerOf(CartLine line, ItemPromotions found, Reads reads) {
		return price(line.item, line.quantity, pricing(line.item, line.quantity, reads), found);
	}

	/**
	 * The hint "one more piece is free" of a free promotion with a line of a discounted item: sent only when the piece would
	 * really be free: the cart settled again with the missing pieces on the line that shows it gives more free pieces.
	 * Each such cart has its own count of ways, as the cart it would be; all the hints together have WAYS_PER_CART, and none
	 * when the cart spent its own: the hint is then not sent, never sent unverified.
	 */
	private void keepTrueHints(Settled settled, Cart cart) {
		List<CartLine> lines = cart.lines;
		Map<Long, Promotion> offers = new LinkedHashMap<>();
		for (CartLine line : lines) {
			ItemPromotions found = settled.found.get(line);
			if (!found.left.isEmpty() || mayLeave(line, found, cart) || found.freeHint != null
					&& (!found.tied.isEmpty() && priority(found.applied) == priority(found.freeHint)
							|| ownDiscount(line.item, line.quantity, cart.reads) || mayHaveCross(line, cart))) {
				List<Promotion> free = new ArrayList<>(found.left);
				free.add(found.freeHint);
				free.add(takenByFree(found) ? found.applied : null);
				free.stream().filter(java.util.Objects::nonNull).forEach(p -> offers.putIfAbsent(p.getId(), p));
			}
		}
		int tried = settled.ways[0] < WAYS_PER_CART ? 0 : WAYS_PER_CART; // the hints have the cart's count once more
		for (Promotion offer : offers.values()) {
			CartLine at = null;
			int pieces = 0;
			for (CartLine line : lines) {
				ItemPromotions found = settled.found.get(line);
				Integer missing = applies(offer, found) ? found.available
						: found.freeHint != null && found.freeHint.getId().equals(offer.getId()) ? found.hintAvailable : null;
				if (missing != null && missing > 0) {
					at = line;
					pieces = missing;
				}
			}
			if (at == null) { // every line that would show it left the promotion
				at = settled.hintLine.get(offer.getId());
				pieces = settled.hintPieces.getOrDefault(offer.getId(), 0);
			}
			if (at == null || pieces <= 0) {
				continue;
			}
			CartLine shown = at;
			BigDecimal scanned = at.quantity.add(BigDecimal.valueOf(pieces));
			List<CartLine> after = lines.stream().map(line -> line != shown ? line
					: new CartLine(line.item, scanned, line.price, line.index, line.self)).collect(Collectors.toList());
			boolean free = false;
			if (tried < WAYS_PER_CART) { // past the cart's count the hint is not sent: no hint is better than a false one
				Settled next = settle(cart.with(after));
				tried += next.ways[0];
				free = freeOf(offer, next.found) > freeOf(offer, settled.found);
			}
			for (CartLine line : lines) {
				ItemPromotions found = settled.found.get(line);
				if (applies(offer, found)) {
					found.available = free && line == shown ? pieces : 0;
				} else if (free && line == shown) {
					found.freeHint = offer;
					found.hintAvailable = pieces;
				} else if (!free && found.freeHint != null && found.freeHint.getId().equals(offer.getId())) {
					found.freeHint = null;
				}
			}
		}
	}

	private static int freeOf(Promotion offer, Map<CartLine, ItemPromotions> found) {
		return found.values().stream().filter(f -> applies(offer, f)).mapToInt(f -> f.free).sum();
	}

	/**
	 * The levels one after the other (resolveCart). leaving (3.12.0): per free promotion, the lines that leave it: it does
	 * not count them and is not one of their promotions (ItemPromotions.left).
	 */
	private Map<CartLine, ItemPromotions> resolve(Cart cart, Map<Long, Set<CartLine>> leaving) {
		List<CartLine> lines = cart.lines;
		List<String> codes = cart.codes;
		Predicate<Promotion> pool = cart.pool;
		Reads reads = cart.reads;
		LocalDate today = reads.today;
		LocalTime now = LocalTime.now();
		DayOfWeek todayDay = today.getDayOfWeek();
		Map<CartLine, ItemPromotions> found = new LinkedHashMap<>();
		lines.forEach(line -> found.put(line, new ItemPromotions(today)));
		Set<CartLine> hintDone = new HashSet<>();
		Map<Long, List<CartLine>> hintLines = new LinkedHashMap<>();
		Map<Long, Integer> hintAvailable = new HashMap<>();
		List<CartLine> open = new ArrayList<>(lines);

		for (Level level : Level.values()) {
			if (open.isEmpty()) {
				break;
			}
			// 3.6.0: the reads shared by the request's runs (each level's keys its own): run 2 reads nothing more
			Map<CartLine, List<Promotion>> candidates = new LinkedHashMap<>();
			for (CartLine line : open) {
				candidates.put(line, read(level, line.item, today, reads));
			}
			Map<Long, List<CartLine>> targeted = new HashMap<>();
			Map<Long, Promotion> promotionsHere = new HashMap<>();
			for (List<Promotion> list : candidates.values()) {
				for (Promotion p : list) {
					promotionsHere.put(p.getId(), p);
					// 3.10.0: a group's lines are those it was read for: its items are never loaded (2,000 of them: 0.25 s)
					targeted.computeIfAbsent(p.getId(), id -> open.stream()
							.filter(line -> level == Level.GROUP ? contains(candidates.get(line), p)
									: matches(level, p, line.item, reads))
							.collect(Collectors.toList()));
				}
			}
			// 3.12.0: the lines a free promotion does not count: those that left it, then those another promotion of the level takes:
			// a piece paid for the offer has no other discount. Read again until no line moves
			Map<Long, Set<CartLine>> outside = new HashMap<>();
			leaving.forEach((id, gone) -> outside.put(id, new HashSet<>(gone)));
			Map<Long, Integer> counted = new HashMap<>();
			Map<CartLine, Pick> picks = new LinkedHashMap<>();
			Map<CartLine, List<Promotion>> choices = new HashMap<>(); // with every piece counted: what the line may leave for
			boolean moved = true;
			while (moved) {
				moved = false;
				targeted.forEach((id, on) -> counted.put(id, on.stream()
						.filter(line -> !outside.getOrDefault(id, Set.of()).contains(line)).mapToInt(CartLine::pieces).sum()));
				for (CartLine line : open) {
					Pick pick = pick(line, candidates.get(line), counted, leaving, codes, now, todayDay, pool, reads);
					picks.put(line, pick);
					choices.putIfAbsent(line, pick.eligible);
				}
				for (Promotion p : promotionsHere.values()) {
					if (p.getBenefitType() != PromotionBenefitType.FREE_QUANTITY || p.getGetItem() != null || p.getGetNavItemNo() != null
							|| freePieces(p, BigDecimal.valueOf(counted.get(p.getId()))) == 0) {
						continue;
					}
					for (CartLine line : targeted.get(p.getId())) {
						Pick pick = picks.get(line);
						if (pick.applied != p && (pick.applied != null || !pick.left.isEmpty())) {
							moved |= outside.computeIfAbsent(p.getId(), id -> new HashSet<>()).add(line);
						}
					}
				}
			}
			Map<Long, List<CartLine>> takenBy = new LinkedHashMap<>();
			Map<Long, Promotion> taking = new HashMap<>();
			for (CartLine line : new ArrayList<>(open)) {
				Pick pick = picks.get(line);
				ItemPromotions promotions = found.get(line);
				if (line.self) { // 3.11.0, point 5: what each promotion counted for the line asked (explainItemPromotions)
					if (promotions.quantities == null) {
						promotions.quantities = new HashMap<>();
					}
					for (Promotion p : candidates.get(line)) {
						promotions.quantities.put(p.getId(), quantityOf(p, line, counted));
					}
				}
				promotions.left.addAll(pick.left);
				if (!hintDone.contains(line) && pick.withZeroFree != null) {
					hintDone.add(line);
					BigDecimal q = quantityOf(pick.withZeroFree, line, counted);
					if (pick.withZeroFree.getBenefitType() == PromotionBenefitType.FREE_QUANTITY
							&& freePieces(pick.withZeroFree, q) == 0) {
						promotions.freeHint = pick.withZeroFree;
						hintLines.computeIfAbsent(pick.withZeroFree.getId(), id -> new ArrayList<>()).add(line);
						hintAvailable.put(pick.withZeroFree.getId(), freeAvailable(pick.withZeroFree, q));
					}
				}
				if (pick.applied != null) {
					promotions.take(pick.applied, choices.get(line));
					takenBy.computeIfAbsent(pick.applied.getId(), id -> new ArrayList<>()).add(line);
					taking.put(pick.applied.getId(), pick.applied);
				} else if (!pick.left.isEmpty()) { // it left the level's offer: never for a wider promotion
					open.remove(line);
					hintDone.add(line);
				}
			}
			for (Map.Entry<Long, List<CartLine>> taken : takenBy.entrySet()) {
				Promotion p = taking.get(taken.getKey());
				if (p.getBenefitType() == PromotionBenefitType.FREE_QUANTITY) {
					List<CartLine> group = taken.getValue();
					BigDecimal q = BigDecimal.valueOf(counted.getOrDefault(p.getId(), 0));
					Map<CartLine, Integer> shares = share(group, freePieces(p, q));
					CartLine last = group.get(group.size() - 1);
					for (CartLine line : group) {
						found.get(line).free = shares.getOrDefault(line, 0);
						found.get(line).available = line == last ? freeAvailable(p, q) : 0;
					}
				}
				open.removeAll(taken.getValue());
			}
		}
		// The pieces still to scan of a free promotion below its threshold: on its last line only
		hintLines.forEach((promotionId, group) -> {
			CartLine last = group.get(group.size() - 1);
			group.forEach(line -> found.get(line).hintAvailable = line == last ? hintAvailable.get(promotionId) : 0);
		});
		return found;
	}

	/** What a line takes at a level: its best promotion (null: none), the ones it chose from, and the free ones it left there. */
	private static final class Pick {
		Promotion applied;
		List<Promotion> eligible;
		/** The best one had a free promotion below its N + 1 been allowed (the hint). */
		Promotion withZeroFree;
		final List<Promotion> left = new ArrayList<>(0);
	}

	/**
	 * The line's promotion at a level, these pieces counted. 3.12.0: a line that left a free promotion there takes a promotion of
	 * the same priority, or none: never a lower priority, nor (resolve) a wider level. At an ERP price, a percentage or an amount
	 * comes before equal free pieces, as before.
	 */
	private Pick pick(CartLine line, List<Promotion> candidates, Map<Long, Integer> counted, Map<Long, Set<CartLine>> leaving,
			List<String> codes, LocalTime now, DayOfWeek todayDay, Predicate<Promotion> pool, Reads reads) {
		Pick pick = new Pick();
		List<Promotion> list = candidates;
		if (!leaving.isEmpty()) {
			candidates.stream().filter(p -> leaving.getOrDefault(p.getId(), Set.of()).contains(line)).forEach(pick.left::add);
			if (!pick.left.isEmpty()) {
				list = candidates.stream().filter(p -> !pick.left.contains(p) && priority(p) == priority(pick.left.get(0)))
						.collect(Collectors.toList());
			}
		}
		Function<Promotion, BigDecimal> quantityOf = p -> quantityOf(p, line, counted);
		pick.eligible = eligible(list, quantityOf, codes, now, todayDay, false, pool);
		pick.applied = best(pick.eligible);
		if (takenByFree(pick.applied) && pick.eligible.stream()
				.anyMatch(p -> priority(p) == priority(pick.applied) && valueOf(p) > 0) && atErpPrice(line, reads)) {
			pick.applied = best(pick.eligible, false);
		}
		pick.withZeroFree = best(eligible(list, quantityOf, codes, now, todayDay, true, pool));
		if (pick.withZeroFree != pick.applied && pick.applied != null && valueOf(pick.applied) > 0 && takenByFree(pick.withZeroFree)
				&& priority(pick.withZeroFree) == priority(pick.applied) && atErpPrice(line, reads)) {
			pick.withZeroFree = pick.applied; // the percentage would still win with the piece
		}
		return pick;
	}

	private static BigDecimal quantityOf(Promotion p, CartLine line, Map<Long, Integer> counted) {
		return line.pieces() > 0 ? BigDecimal.valueOf(counted.getOrDefault(p.getId(), 0)) : line.quantity;
	}

	/**
	 * The promotions of one level for an item, read once per key in a cart (as findBestItemPromotion reads them); 3.10.0:
	 * without those whose soldé condition the item does not meet (the next levels then follow).
	 */
	private List<Promotion> read(Level level, Item item, LocalDate today, Reads reads) {
		List<Promotion> found = readLevel(level, item, today, reads);
		return found.stream().allMatch(p -> meetsClearance(p, item, reads)) ? found
				: found.stream().filter(p -> meetsClearance(p, item, reads)).collect(Collectors.toList());
	}

	/**
	 * 3.10.0 (ZEN): the promotion's soldé condition (null: all) for this item. 3.12.0: soldé is a discount before any
	 * promotion (PricingService.solde); the item's price is read only for a promotion with the condition.
	 */
	private boolean meetsClearance(Promotion p, Item item, Reads reads) {
		if (p.getClearanceCondition() == null || p.getClearanceCondition() == PromotionClearance.ALL) {
			return true;
		}
		return PricingService.solde(item, pricing(item, BigDecimal.ONE, reads))
				== (p.getClearanceCondition() == PromotionClearance.CLEARANCE_ONLY);
	}

	private List<Promotion> readLevel(Level level, Item item, LocalDate today, Reads reads) {
		String navItemNo = blankToNull(item.getNavItemNo());
		switch (level) {
			case ROW:
				return item.getId() == null ? List.of()
						: reads.computeIfAbsent("row:" + item.getId(),
								key -> promotionRepository.findActiveByItemId(item.getId(), today));
			case NAV_ITEM:
				return item.getId() == null || navItemNo == null ? List.of()
						: reads.computeIfAbsent("nav:" + navItemNo,
								key -> promotionRepository.findActiveByNavItemNo(navItemNo, today));
			case GROUP: {
				if (item.getId() == null) {
					return List.of();
				}
				List<Promotion> groups = new ArrayList<>(reads.computeIfAbsent("group:" + item.getId(),
						key -> promotionRepository.findActiveByGroupItemId(item.getId(), today)));
				if (navItemNo != null) {
					groups.addAll(reads.computeIfAbsent("groupNav:" + navItemNo,
							key -> promotionRepository.findActiveByGroupNavItemNo(navItemNo, today)));
				}
				return groups;
			}
			case SECTION: {
				String code = sectionCodeOf(item);
				return code == null ? List.of()
						: reads.computeIfAbsent("section:" + code,
								key -> promotionRepository.findActiveBySectionCode(code, today));
			}
			case SUB_FAMILY:
				return item.getItemSubFamily() == null ? List.of()
						: reads.computeIfAbsent("subFamily:" + item.getItemSubFamily().getId(),
								key -> promotionRepository.findActiveByItemSubFamilyId(item.getItemSubFamily().getId(), today));
			case FAMILY:
				return item.getItemFamily() == null ? List.of()
						: reads.computeIfAbsent("family:" + item.getItemFamily().getId(),
								key -> promotionRepository.findActiveByItemFamilyId(item.getItemFamily().getId(), today));
			case CATEGORY: {
				String code = categoryCodeOf(item);
				return code == null ? List.of()
						: reads.computeIfAbsent("category:" + code,
								key -> promotionRepository.findActiveByCategoryCode(code, today));
			}
			case DIVISION: {
				String code = divisionCodeOf(item);
				return code == null ? List.of()
						: reads.computeIfAbsent("division:" + code,
								key -> promotionRepository.findActiveByDivisionCode(code, today));
			}
			default:
				return reads.computeIfAbsent("all", key -> promotionRepository.findActiveByScope(PromotionScope.ALL_ITEMS, today));
		}
	}

	private static boolean contains(List<Promotion> promotions, Promotion p) {
		return promotions.stream().anyMatch(other -> Objects.equals(other.getId(), p.getId()));
	}

	/**
	 * Does the promotion, read at this level, target this item (the lines counted in its Q)? 3.10.0: its soldé condition
	 * too. Not for the level GROUP (resolveCart).
	 */
	private boolean matches(Level level, Promotion p, Item item, Reads reads) {
		if (!meetsClearance(p, item, reads)) {
			return false;
		}
		String navItemNo = blankToNull(item.getNavItemNo());
		switch (level) {
			case ROW:
				return p.getItem() != null && Objects.equals(p.getItem().getId(), item.getId());
			case NAV_ITEM:
				return navItemNo != null && navItemNo.equals(p.getNavItemNo());
			case SECTION:
			case SUB_FAMILY:
			case FAMILY:
			case CATEGORY:
			case DIVISION:
				return matchesLevel(p, item);
			default:
				return true;
		}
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
			scopes.add(() -> read(level, item, today, reads));
		}

		ItemPromotions found = new ItemPromotions(today);
		Promotion withZeroFree = null;
		for (Supplier<List<Promotion>> scope : scopes) {
			List<Promotion> candidates = scope.get();
			if (found.applied == null) {
				List<Promotion> eligible = eligible(candidates, p -> quantity, codes, now, todayDay, false, pool);
				found.take(best(eligible), eligible);
			}
			if (withZeroFree == null) {
				withZeroFree = best(eligible(candidates, p -> quantity, codes, now, todayDay, true, pool));
			}
			if (found.applied != null && withZeroFree != null) {
				break;
			}
		}
		if (withZeroFree != null && withZeroFree.getBenefitType() == PromotionBenefitType.FREE_QUANTITY
				&& freePieces(withZeroFree, quantity) == 0) {
			found.freeHint = withZeroFree;
		}
		if ((takenByFree(found) || found.freeHint != null)
				&& (found.applied != found.freeHint && !found.tied.isEmpty() || !found.others.isEmpty() || ownDiscount(item, quantity, reads))) {
			// 3.12.0: a free promotion against the item's own discount or an equal promotion: the cart's rule, on a cart of this line
			CartLine line = new CartLine(item, quantity, priceOf(null, item), 0, false);
			return resolveCart(new Cart(List.of(line), codes, pool, reads, List.of())).get(line);
		}
		return found;
	}

	/**
	 * The best of a level's eligible promotions: the highest priority, then the smallest id. 3.12.0: between equal ones the money then
	 * decides: percentages and amounts on the line's price (tiedWith, chooseTied), free pieces on the cart's (settle).
	 */
	private static Promotion best(List<Promotion> eligible) {
		return best(eligible, true);
	}

	/** freeFirst (3.12.0): between equal ones, free pieces before a percentage or an amount: settle then compares them in money. */
	private static Promotion best(List<Promotion> eligible, boolean freeFirst) {
		return eligible.stream().max(Comparator.comparingInt(PromotionCalculationService::priority)
				.thenComparingInt(p -> freeFirst && p.getBenefitType() == PromotionBenefitType.FREE_QUANTITY ? 1 : 0)
				.thenComparingDouble(p -> p.getDiscountPercentage() != null ? p.getDiscountPercentage() : 0.0)
				.thenComparingDouble(p -> p.getDiscountAmount() != null ? p.getDiscountAmount() : 0.0)
				.thenComparingInt(p -> p.getFreeQuantity() != null ? p.getFreeQuantity() : 0)
				.thenComparing(OLDEST_LAST)).orElse(null);
	}

	/** 3.12.0: the percentages and amounts of the level at the priority of applied, itself in it; empty for free pieces. */
	private static List<Promotion> tiedWith(Promotion applied, List<Promotion> eligible) {
		if (applied == null || valueOf(applied) <= 0) {
			return List.of();
		}
		return eligible.stream().filter(p -> priority(p) == priority(applied) && valueOf(p) > 0).collect(Collectors.toList());
	}

	private static int priority(Promotion p) {
		return p.getPriority() != null ? p.getPriority() : 0;
	}

	/**
	 * From a list of pre-filtered (active + date-valid) promotions of a level, the ones the line may have: the remaining filters.
	 * 2026-10-12: a free promotion needs its N, and at least 1 free piece unless zeroFreeAllowed (the hint's cascade).
	 * 3.1.0 (rule 6a): each promotion with its own quantity Q (the pieces of the cart lines it counts). 3.6.0, B2: only
	 * the run's pool (PUBLIC, or reservedTo a convention), beside the code filter.
	 */
	private List<Promotion> eligible(List<Promotion> candidates, Function<Promotion, BigDecimal> quantityOf,
			List<String> codes, LocalTime now, DayOfWeek todayDay, boolean zeroFreeAllowed, Predicate<Promotion> pool) {
		return candidates.stream()
				.filter(pool)
				// Cross-product promotions (getItem set) never discount the buy line
				// itself — they are evaluated by the cart pass and applied to the
				// get-item's line. Existing promotions all have getItem = null. 3.1.0: the same for a benefit on a NAV
				// item number (getNavItemNo).
				.filter(p -> p.getGetItem() == null && p.getGetNavItemNo() == null)
				.filter(p -> p.getBenefitType() != PromotionBenefitType.FREE_QUANTITY
						|| (zeroFreeAllowed ? p.getMinimumQuantity() != null && p.getMinimumQuantity() > 0
								&& p.getFreeQuantity() != null && p.getFreeQuantity() > 0
								: freePieces(p, quantityOf.apply(p)) > 0))
				.filter(p -> passesCodeFilter(p, codes))
				.filter(p -> passesQuantityFilter(p, quantityOf.apply(p)))
				.filter(p -> passesTimeFilter(p, now))
				.filter(p -> passesDayFilter(p, todayDay))
				.collect(Collectors.toList());
	}

	/** Auto promotions always pass. Code-required ones need their code in appliedCodes. */
	private boolean passesCodeFilter(Promotion p, List<String> codes) {
		if (!Boolean.TRUE.equals(p.getRequiresCode())) return true;
		return codes != null && codes.stream().anyMatch(c -> c.equalsIgnoreCase(p.getCode()));
	}

	/**
	 * If minimumQuantity is set, the cart quantity must meet or exceed it. 2.2.1: a quantity not whole (0.2 L) is not
	 * eligible for a quantity-based promotion: one with a minimum quantity, or a free quantity. A percentage or a fixed
	 * amount without a minimum applies as in 2.2.0.
	 */
	static boolean passesQuantityFilter(Promotion p, BigDecimal quantity) {
		if (!Quantities.isWhole(quantity)) {
			return (p.getMinimumQuantity() == null || p.getMinimumQuantity() <= 0)
					&& p.getBenefitType() != PromotionBenefitType.FREE_QUANTITY;
		}
		return PromotionOffer.reachesQuantity(p.getMinimumQuantity(), quantity);
	}

	/** If minimumAmount is set, the cart total must meet or exceed it. */
	private boolean passesAmountFilter(Promotion p, Double cartTotal) {
		return PromotionOffer.reachesAmount(p.getMinimumAmount(), cartTotal);
	}

	/** If timeStart/timeEnd are set, current time must be within the window. */
	private boolean passesTimeFilter(Promotion p, LocalTime now) {
		if (p.getTimeStart() == null && p.getTimeEnd() == null) return true;
		if (p.getTimeStart() != null && now.isBefore(p.getTimeStart())) return false;
		if (p.getTimeEnd() != null && now.isAfter(p.getTimeEnd())) return false;
		return true;
	}

	/** If dayOfWeek is set, today's day must be in the comma-separated list. */
	private boolean passesDayFilter(Promotion p, DayOfWeek todayDay) {
		if (!StringUtils.hasText(p.getDayOfWeek())) return true;
		return Arrays.stream(p.getDayOfWeek().split(","))
				.map(String::trim)
				.anyMatch(d -> d.equalsIgnoreCase(todayDay.name()));
	}

	/** Set the appropriate discount field on the response based on the promotion's benefit type. */
	private void applyItemPromotionBenefit(PriceCalculateResponseDTO response, Promotion p, double basePrice) {
		response.setUnitPrice(basePrice);
		switch (p.getBenefitType()) {
			case PERCENTAGE_DISCOUNT:
				response.setDiscountPercentage(p.getDiscountPercentage());
				break;
			case FIXED_DISCOUNT:
				response.setDiscountAmount(p.getDiscountAmount());
				break;
			case FREE_QUANTITY:
				// the free pieces of the line: calculateItemPrice, from its quantity (freePieces)
				break;
		}
	}

	/**
	 * Load customer by ID; fall back to default customer if not found. 3.6.0: the customer selection off
	 * (pos.customer-selection.enabled), the default customer whatever the call names: a price call only reads, nothing
	 * to refuse (the save refuses another customer, SalesHeaderService).
	 */
	private Customer resolveCustomer(Long customerId) {
		if (customerId != null && !customerSelectionOff()) {
			Optional<Customer> customer = customerRepository.findById(customerId);
			if (customer.isPresent()) return customer.get();
		}
		return customerService.getDefaultCustomer();
	}
}
