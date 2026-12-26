package com.digithink.zsretail.store.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.utils.LineDiscounts;
import com.digithink.zsretail.core.utils.PromotionExtra;
import com.digithink.zsretail.core.utils.PromotionOffer;
import com.digithink.zsretail.core.utils.PromotionSteps;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;
import com.digithink.zsretail.store.dto.PromotionStepDTO;
import com.digithink.zsretail.store.service.PromotionCalculationService.CartLine;
import com.digithink.zsretail.store.service.PromotionLinePrice.ItemPromotions;

/**
 * 3.12.0, topic 3 (the promotion engine in several files): the engine's rules that read nothing and keep nothing: what a
 * promotion takes off a line, the free pieces of a "buy N, get M free" and who gets them, the order between two promotions
 * (priority, then the oldest), a line's discount in money as the till and the sale save count it. Static: the same answer for
 * the same arguments. The engine itself: {@link PromotionCalculationService}.
 */
final class PromotionRules {

	private PromotionRules() {
	}

	/** Run 1: the promotions for everybody (no convention; 3.10.0: nor for loyalty members). */
	static final Predicate<Promotion> PUBLIC = p -> p.getConventionId() == null && !Promotion.isForMembers(p);

	/** Run 2: the promotions reserved to one convention, never a free-piece or a cross-product one. */
	static Predicate<Promotion> reservedTo(Long conventionId) {
		return p -> conventionId.equals(p.getConventionId()) && discountOnly(p);
	}

	/** Neither a free-piece nor a cross-product promotion: what a convention or the members may have. */
	static boolean discountOnly(Promotion p) {
		return !takenByPieces(p) && p.getGetItem() == null && p.getGetNavItemNo() == null;
	}

	/**
	 * What a percentage or an amount, with its extra that day, takes off a line that pays gross for these paid pieces, to the
	 * millime. 3.12.0, topic 4c: an amount per piece is taken on each of them.
	 */
	static double takesOff(Promotion p, LocalDate day, double gross, BigDecimal paid) {
		Double extra = PromotionExtra.on(p, day);
		double value = Promotion.isPerPiece(p) ? amountOn(p, paid) : valueOf(p);
		boolean percentage = p.getBenefitType() == PromotionBenefitType.PERCENTAGE_DISCOUNT;
		if (extra != null) {
			value = percentage ? PromotionExtra.totalPercentage(value, extra) : PromotionExtra.totalAmount(value, extra, gross);
		}
		return Quantities.roundAmount(percentage ? LineDiscounts.money(gross, value, null) : LineDiscounts.money(gross, null, value));
	}

	/** 3.12.0, topic 4c: a fixed amount's money for a line that pays these pieces: once for the line, or on each paid piece. */
	static double amountOn(Promotion p, BigDecimal paid) {
		return Promotion.isPerPiece(p) ? PromotionOffer.amountPerPiece(p.getDiscountAmount(), paid)
				: p.getDiscountAmount() != null ? p.getDiscountAmount() : 0.0;
	}

	/** The pieces a line pays: its quantity less its free pieces. */
	static BigDecimal paidPieces(BigDecimal qty, int free) {
		return free > 0 ? qty.subtract(BigDecimal.valueOf(free)).max(BigDecimal.ZERO) : qty;
	}

	/** Its percentage or its amount (of one piece when it is per piece); 0 for free pieces. */
	static double valueOf(Promotion p) {
		Double value = p.getBenefitType() == PromotionBenefitType.PERCENTAGE_DISCOUNT ? p.getDiscountPercentage()
				: p.getBenefitType() == PromotionBenefitType.FIXED_DISCOUNT ? p.getDiscountAmount() : null;
		return value != null ? value : 0.0;
	}

	/** What the line pays before its discount, VAT included, as the till counts it: without the free pieces given to it. */
	static double paidGross(Item item, Double unitPrice, BigDecimal qty, int free) {
		BigDecimal paid = free > 0 ? qty.subtract(BigDecimal.valueOf(free)).max(BigDecimal.ZERO) : qty;
		int vat = item.getDefaultVAT() != null ? item.getDefaultVAT() : 0;
		return Quantities.lineAmount((unitPrice != null ? unitPrice : 0.0) * (1 + (vat / 100.0)), paid);
	}

	/** 3.12.0: the last tie-break of every choice between promotions: the smallest id wins (it comes last, for a max). */
	static final Comparator<Promotion> OLDEST_LAST = Comparator.comparing(Promotion::getId,
			Comparator.nullsFirst(Comparator.reverseOrder()));

	/** What the line pays, TTC: its paid pieces (the free ones left out) at its unit price with VAT, less its discount. */
	static double paidTtc(PriceCalculateResponseDTO answer, Item item, BigDecimal quantity) {
		double unit = answer.getUnitPrice() != null ? answer.getUnitPrice() : 0.0;
		int vat = item.getDefaultVAT() != null ? item.getDefaultVAT() : 0;
		int free = answer.getFreeQuantity() != null && answer.getFreeQuantity() > 0 ? answer.getFreeQuantity() : 0;
		BigDecimal paid = free > 0 ? quantity.subtract(BigDecimal.valueOf(free)).max(BigDecimal.ZERO) : quantity;
		double gross = Quantities.lineAmount(unit * (1 + (vat / 100.0)), paid);
		return Math.max(0.0, gross - LineDiscounts.money(gross, answer.getDiscountPercentage(), answer.getDiscountAmount()));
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
	static List<CartLine> cheapestFirst(List<CartLine> lines) {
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

	static String blankToNull(String code) {
		return code == null || code.trim().isEmpty() ? null : code.trim();
	}

	/** Run 1 gave the line to a free promotion (its free pieces, or 0 on a line of the group: decision C). */
	static boolean takenByFree(ItemPromotions found) {
		return found != null && takenByFree(found.applied);
	}

	static boolean takenByFree(Promotion applied) {
		return applied != null && applied.getBenefitType() == PromotionBenefitType.FREE_QUANTITY;
	}

	/** 3.12.0, topic 3: a progressive promotion, a percentage per piece by the piece's number (PromotionSteps). */
	static boolean progressive(Promotion p) {
		return p != null && p.getBenefitType() == PromotionBenefitType.PROGRESSIVE_DISCOUNT;
	}

	/**
	 * A promotion that takes pieces: "buy N, get M free" or, 3.12.0, a progressive one. It counts only the lines it takes, gives
	 * the most to the cheapest pieces, a piece paid for it has no other discount, and a line leaves it when the cart then pays
	 * less (settle). The other runs and "buy A, get B" leave its lines alone.
	 */
	static boolean takenByPieces(ItemPromotions found) {
		return found != null && takenByPieces(found.applied);
	}

	static boolean takenByPieces(Promotion applied) {
		return takenByFree(applied) || progressive(applied);
	}

	/** A line's pieces by percentage for the screen, the highest first, equal ones together; null without any. */
	static List<PromotionStepDTO> stepsOf(double[] given) {
		if (given == null || given.length == 0) {
			return null;
		}
		List<PromotionStepDTO> steps = new ArrayList<>();
		for (double percentage : given) {
			PromotionStepDTO last = steps.isEmpty() ? null : steps.get(steps.size() - 1);
			if (last != null && last.getPercentage() == percentage) {
				last.setPieces(last.getPieces() + 1);
			} else {
				steps.add(new PromotionStepDTO(percentage, 1));
			}
		}
		return steps;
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

	/** 3.12.0: of two lines, the last one by rank: the one that shows an offer's hint, whatever the order of the cart. */
	static CartLine lastByRank(CartLine a, CartLine b) {
		return a.index > b.index ? a : b;
	}

	static int freePieces(Promotion p, int pieces) {
		int n = p.getMinimumQuantity() != null ? p.getMinimumQuantity() : 0, m = p.getFreeQuantity() != null ? p.getFreeQuantity() : 0;
		if (n <= 0 || m <= 0) {
			return 0;
		}
		int rest = pieces % (n + m);
		return pieces / (n + m) * m + Math.min(m, Math.max(0, rest - n)); // PromotionOffer.freePieces, on a count
	}

	static boolean contains(List<Promotion> promotions, Promotion p) {
		return promotions.stream().anyMatch(other -> Objects.equals(other.getId(), p.getId()));
	}

	/**
	 * The best of a level's eligible promotions: the highest priority, then the smallest id. 3.12.0: between equal ones the money then
	 * decides: percentages and amounts on the line's price (tiedWith, chooseTied), free pieces on the cart's (settle).
	 */
	static Promotion best(List<Promotion> eligible) {
		return best(eligible, true);
	}

	/** freeFirst (3.12.0): between equal ones, free pieces before a percentage or an amount: settle then compares them in money. */
	static Promotion best(List<Promotion> eligible, boolean freeFirst) {
		return eligible.stream().max(bestFirst(freeFirst)).orElse(null);
	}

	/** The better the higher (best). */
	static Comparator<Promotion> bestFirst(boolean freeFirst) {
		return Comparator.comparingInt(PromotionRules::priority)
				.thenComparingInt(p -> freeFirst && takenByPieces(p) ? 1 : 0)
				.thenComparingDouble(p -> p.getDiscountPercentage() != null ? p.getDiscountPercentage() : 0.0)
				.thenComparingDouble(p -> p.getDiscountAmount() != null ? p.getDiscountAmount() : 0.0)
				.thenComparingInt(p -> p.getFreeQuantity() != null ? p.getFreeQuantity() : 0)
				.thenComparing(OLDEST_LAST);
	}

	/** 3.12.0: the percentages and amounts of the level at the priority of applied, itself in it; empty for free pieces. */
	static List<Promotion> tiedWith(Promotion applied, List<Promotion> eligible) {
		if (applied == null || valueOf(applied) <= 0) {
			return List.of();
		}
		return eligible.stream().filter(p -> priority(p) == priority(applied) && valueOf(p) > 0).collect(Collectors.toList());
	}

	static int priority(Promotion p) {
		return p.getPriority() != null ? p.getPriority() : 0;
	}

	/**
	 * If minimumQuantity is set, the cart quantity must meet or exceed it. 2.2.1: a quantity not whole (0.2 L) is not
	 * eligible for a quantity-based promotion: one with a minimum quantity, or a free quantity. A percentage or a fixed
	 * amount without a minimum applies as in 2.2.0.
	 */
	static boolean passesQuantityFilter(Promotion p, BigDecimal quantity) {
		if (!Quantities.isWhole(quantity)) {
			return (p.getMinimumQuantity() == null || p.getMinimumQuantity() <= 0) && !takenByPieces(p);
		}
		if (progressive(p)) { // 3.12.0, topic 3: from its first piece with a percentage (its steps say it, as the save stored it)
			PromotionSteps steps = PromotionSteps.of(p);
			return steps != null && quantity != null && quantity.intValue() >= steps.first();
		}
		return PromotionOffer.reachesQuantity(p.getMinimumQuantity(), quantity);
	}
}
