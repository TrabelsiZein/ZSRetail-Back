package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionRules.OLDEST_LAST;
import static com.digithink.zsretail.store.service.PromotionRules.amountOn;
import static com.digithink.zsretail.store.service.PromotionRules.freeAvailable;
import static com.digithink.zsretail.store.service.PromotionRules.freePieces;
import static com.digithink.zsretail.store.service.PromotionRules.paidGross;
import static com.digithink.zsretail.store.service.PromotionRules.paidPieces;
import static com.digithink.zsretail.store.service.PromotionRules.priority;
import static com.digithink.zsretail.store.service.PromotionRules.progressive;
import static com.digithink.zsretail.store.service.PromotionRules.stepsOf;
import static com.digithink.zsretail.store.service.PromotionRules.takenByPieces;
import static com.digithink.zsretail.store.service.PromotionRules.takesOff;
import static com.digithink.zsretail.store.service.PromotionRules.tiedWith;
import static com.digithink.zsretail.store.service.PromotionRules.valueOf;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.digithink.zsretail.core.dto.PricingResult;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.utils.LineDiscounts;
import com.digithink.zsretail.core.utils.PromotionExtra;
import com.digithink.zsretail.core.utils.PromotionSteps;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;
import com.digithink.zsretail.store.service.PromotionCrossOffers.CrossOffer;

/**
 * 3.12.0, topic 3 (the promotion engine in several files): one line's price from what the engine found for it
 * ({@link ItemPromotions}): the promotion against the ERP's discount or the item's own, its remise supplémentaire, the free
 * pieces, the "buy A, get B" the line takes. It reads nothing: the choice between promotions was made before.
 */
final class PromotionLinePrice {

	/**
	 * The line's price from its promotions (found): SalesPrice / SalesDiscount against the promotion, as before 3.1.0.
	 * found.free / available / hintAvailable, when set (a line counted with others), replace the line's own count.
	 */
	PriceCalculateResponseDTO price(Item item, BigDecimal qty, PricingResult pricingResult, ItemPromotions found) {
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
		} else { // one amount for the line: the given pieces' and what the other ones take off at the line's other price
			response.setDiscountPercentage(null);
			response.setDiscountAmount(found.crossAmount);
			if (found.crossOthers != null) {
				response.setMemberPrice(found.crossOthers.getMemberPrice());
				response.setConventionId(found.crossOthers.getConventionId());
				response.setConventionCode(found.crossOthers.getConventionCode());
			}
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
	PriceCalculateResponseDTO ownPrice(Item item, BigDecimal qty, PricingResult pricingResult, ItemPromotions found) {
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
			return response;
		}

		// 3.12.0, topic 3, a progressive promotion: one amount for the line, VAT included: each of its pieces at the percentage
		// the cascade gave it (found.steps), to the millime; no percentage. A piece counted by it has no other discount: the
		// ERP's is not compared here, the line left the promotion before when the cart then pays less (settle)
		if (progressive(bestPromotion)) {
			response.setUnitPrice(effectiveUnitPrice);
			double[] given = found.steps != null ? found.steps : aloneSteps(bestPromotion, qty);
			int vat = item.getDefaultVAT() != null ? item.getDefaultVAT() : 0;
			double off = PromotionSteps.takesOff((effectiveUnitPrice != null ? effectiveUnitPrice : 0.0) * (1 + (vat / 100.0)), given);
			response.setDiscountAmount(off > 0 ? (Double) off : null);
			response.setPromotionSteps(stepsOf(given));
			response.setPromotionId(bestPromotion.getId());
			response.setPromotionName(bestPromotion.getName());
			response.setPromotionCode(bestPromotion.getCode());
			response.setPromotionType(bestPromotion.getPromotionType().name());
			response.setSource("PROMOTION");
			return response;
		}

		// FREE_QUANTITY: always apply on effective price — quantity benefit, no comparison needed
		if (bestPromotion.getBenefitType() == PromotionBenefitType.FREE_QUANTITY) {
			applyItemPromotionBenefit(response, bestPromotion, effectiveUnitPrice, qty);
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
				? fixedBeatsErp(bestPromotion, extra, paidGross(item, effectiveUnitPrice, qty, found.crossFree), salesDiscountPct,
						paidPieces(qty, found.crossFree))
				: promotionEffectivePct > salesDiscountValue;
		if (promotionWins) {
			// Promotion wins — applied on the effective price (base or SalesPrice)
			applyItemPromotionBenefit(response, bestPromotion, effectiveUnitPrice, paidPieces(qty, found.crossFree));
			if (extra != null) {
				addExtra(response, extra, paidGross(item, effectiveUnitPrice, qty, found.crossFree));
			}
			response.setPromotionId(bestPromotion.getId());
			response.setPromotionName(bestPromotion.getName());
			response.setPromotionCode(bestPromotion.getCode());
			response.setPromotionType(bestPromotion.getPromotionType().name());
			response.setSource("PROMOTION");
			response.setMemberPrice(Promotion.isForMembers(bestPromotion) ? true : null); // 3.10.0, F2
		} else {
			// SalesDiscount is better or equal — keep ERP pricing
			response.setUnitPrice(effectiveUnitPrice);
			if (hasSalesDiscount) {
				response.setDiscountPercentage(salesDiscountPct);
			}
			response.setSource(hasSalesPrice ? "SALES_PRICE" : (hasSalesDiscount ? "SALES_DISCOUNT" : "BASE_PRICE"));
		}

		return response;
	}

	/** A line no cascade counted (never from the till: a line alone goes through a cart of one line): its own pieces. */
	private static double[] aloneSteps(Promotion p, BigDecimal qty) {
		PromotionSteps steps = PromotionSteps.of(p);
		return steps == null || !Quantities.isWhole(qty) ? new double[0] : steps.highestFirst(qty.intValue());
	}

	/**
	 * 3.12.0 (ZEN): the promotions left equal by their level and their priority, a percentage, an amount, with an extra or not:
	 * the one that takes the most money off what the line pays (its paid pieces, VAT included, to the millime), then the smallest
	 * id. Asked where the line is priced: its price, its quantity and its free pieces are known there, nothing more is read. An
	 * ERP discount is then compared with that one, as before.
	 */
	static void chooseTied(ItemPromotions found, Item item, BigDecimal qty, Double unitPrice) {
		if (found.tied.size() < 2) {
			return;
		}
		double paid = paidGross(item, unitPrice, qty, found.crossFree);
		double gross = paid > 0 ? paid : paidGross(item, unitPrice, qty, 0); // every piece free: the choice changes no price
		BigDecimal pieces = paid > 0 ? paidPieces(qty, found.crossFree) : qty;
		found.applied = found.tied.stream().max(Comparator.comparingDouble((Promotion p) -> takesOff(p, found.today, gross, pieces))
				.thenComparing(OLDEST_LAST)).get();
	}

	/**
	 * 3.11.0: a fixed amount is taken once for the line, whatever its pieces (3.12.0, topic 4c: or on each paid piece), the
	 * ERP's percentage on each of them: compared in money on what the line pays (gross, VAT included), the extra in it, to the
	 * millime; a tie keeps the ERP discount.
	 */
	private static boolean fixedBeatsErp(Promotion p, Double extra, double gross, double erpPercentage, BigDecimal paid) {
		double amount = amountOn(p, paid);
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
		double amount = amountOn(p, paidPieces(qty, found.crossFree));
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

	/**
	 * The item's promotions: the one applied, and a free promotion that gives no free piece yet (Q = N) but would take
	 * the line from Q = N + 1, for the hint (null when none).
	 */
	static final class ItemPromotions {
		/** 3.11.0: the day that picked them (Reads.today); it decides the promotion's extra too. */
		final LocalDate today;
		/**
		 * The "buy A, get B" the line takes (giveCross): its free pieces, not paid (3.11.0: no extra is counted on them), or with
		 * none the money off the line, VAT included, its other pieces' in it (crossOthers: their price, null when it takes nothing
		 * off); crossLeft: the one that gave less than the line's other price; crossLast: the pieces no other line took.
		 */
		CrossOffer cross;
		int crossFree;
		double crossAmount;
		PriceCalculateResponseDTO crossOthers;
		CrossOffer crossLeft;
		boolean crossLast;
		Promotion applied;
		/**
		 * 3.12.0: applied and the other percentages and amounts of its level and priority: the line's price decides between
		 * them (chooseTied), applied is one of them until then. Empty when nothing is equal to it.
		 */
		List<Promotion> tied = List.of();
		/** 3.12.0: the other promotions of applied's level and priority, of any kind: the line may leave a free promotion for them. */
		List<Promotion> others = List.of();
		Promotion freeHint;
		/** 3.12.0, topic 3 (A2): the member's or the convention's promotion gives the line less to pay than all this (paid). */
		boolean other;
		/**
		 * 3.12.0, topic 3: the line is taken by a progressive promotion: the percentage of each of its pieces, the highest first
		 * (PromotionLevels.take: the pieces of the promotion's lines, the cheapest first, against its percentages).
		 */
		double[] steps;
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
			crossOthers = null;
			crossLeft = null;
			crossLast = false;
		}

		/** The promotion taken at a level, and the ones equal to it. */
		void take(Promotion promotion, List<Promotion> eligible) {
			applied = promotion;
			tied = tiedWith(promotion, eligible);
			others = promotion == null ? List.of() : eligible.stream()
					.filter(p -> p != promotion && priority(p) == priority(promotion) && (valueOf(p) > 0 || takenByPieces(p)))
					.collect(Collectors.toList());
		}
	}

	/** Set the appropriate discount field on the response based on the promotion's benefit type. */
	private void applyItemPromotionBenefit(PriceCalculateResponseDTO response, Promotion p, double basePrice, BigDecimal paid) {
		response.setUnitPrice(basePrice);
		switch (p.getBenefitType()) {
			case PERCENTAGE_DISCOUNT:
				response.setDiscountPercentage(p.getDiscountPercentage());
				break;
			case FIXED_DISCOUNT:
				if (Promotion.isPerPiece(p)) { // 3.12.0, topic 4c: on each paid piece, one amount for the line
					response.setDiscountAmount(amountOn(p, paid));
					response.setDiscountAmountPerPiece(p.getDiscountAmount());
					break;
				}
				response.setDiscountAmount(p.getDiscountAmount());
				break;
			case FREE_QUANTITY:
				// the free pieces of the line: calculateItemPrice, from its quantity (freePieces)
				break;
		}
	}
}
