package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionCalculationService.APPLIED;
import static com.digithink.zsretail.store.service.PromotionCalculationService.CART;
import static com.digithink.zsretail.store.service.PromotionCalculationService.NOT_APPLIED;
import static com.digithink.zsretail.store.service.PromotionRules.PUBLIC;
import static com.digithink.zsretail.store.service.PromotionRules.freePieces;
import static com.digithink.zsretail.store.service.PromotionRules.lineDiscount;
import static com.digithink.zsretail.store.service.PromotionRules.paidGross;
import static com.digithink.zsretail.store.service.PromotionRules.passesQuantityFilter;
import static com.digithink.zsretail.store.service.PromotionRules.progressive;
import static com.digithink.zsretail.store.service.PromotionRules.takenByPieces;
import static com.digithink.zsretail.store.service.PromotionRules.takesOff;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.digithink.zsretail.core.dto.PromotionOfItemDTO;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemDiscount;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionPartRole;
import com.digithink.zsretail.core.service.PricingService;
import com.digithink.zsretail.core.service.PromotionsOfItem;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO;
import com.digithink.zsretail.store.dto.ItemPromotionsExplanationDTO;
import com.digithink.zsretail.store.dto.LinkedOfferDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;
import com.digithink.zsretail.store.service.PromotionCalculationService.ConventionRun;
import com.digithink.zsretail.store.service.PromotionCalculationService.LinePricing;
import com.digithink.zsretail.store.service.PromotionCalculationService.Reason;
import com.digithink.zsretail.store.service.PromotionCrossOffers.CrossOffer;
import com.digithink.zsretail.store.service.PromotionLinePrice.ItemPromotions;
import com.digithink.zsretail.store.service.PromotionReads.Level;

/**
 * 3.12.0, topic 3 (the promotion engine in several files): "the promotions of this item" explained: every promotion that
 * reaches the item, the one applied, and for the others why not ({@link PromotionCalculationService.Reason}). It prices
 * nothing itself: the price call's own work is read back (PromotionCalculationService.priceLine).
 */
final class PromotionExplanation {

	private final PromotionCalculationService engine;

	PromotionExplanation(PromotionCalculationService engine) {
		this.engine = engine;
	}

	/** PromotionCalculationService.explainItemPromotions, the public call: its work. */
	public ItemPromotionsExplanationDTO explainItemPromotions(Long itemId, BigDecimal quantity, Long customerId,
			List<String> appliedCodes, List<CartCalculateRequestDTO.CartItemDTO> cartLines, String conventionCardNumber,
			Long loyaltyMemberId) {
		LinePricing called = engine.priceLine(itemId, quantity, customerId, appliedCodes, cartLines, conventionCardNumber,
				loyaltyMemberId, null, true);
		Item item = called.item;
		LocalDate today = called.reads.today; // the price call's day
		LocalTime now = LocalTime.now();
		DayOfWeek day = today.getDayOfWeek();

		// Every level as the engine reads it, the soldé condition not applied (it is a reason): most read by the price call
		Map<Long, Integer> levelOf = new HashMap<>();
		Map<Long, Promotion> reached = new LinkedHashMap<>();
		for (Level level : Level.values()) {
			for (Promotion p : engine.reading.readLevel(level, item, today, called.reads)) {
				levelOf.putIfAbsent(p.getId(), level.ordinal());
				reached.putIfAbsent(p.getId(), p);
			}
		}
		// The ones to come and the article given of a "buy A, get B" (PromotionsOfItem: one query). 3.12.0: the linked offers
		// come with them (no query more): the ones in force are kept for a line the price call priced without reading them
		List<Promotion> linkedInForce = new java.util.ArrayList<>();
		for (Promotion p : engine.promotionRepository.findAll(PromotionsOfItem.reaching(java.util.Collections.singletonList(item),
				one -> PricingService.solde(one, called.pricing)).or(PromotionsOfItem.linked())
				.and(PromotionsOfItem.inForceOrLater(today)))) {
			if (Promotion.isLinked(p)) {
				if (p.getStartDate() == null || !p.getStartDate().isAfter(today)) {
					linkedInForce.add(p);
				}
				continue; // listed below, when it names the item
			}
			reached.putIfAbsent(p.getId(), p);
		}
		// 3.12.0: in a cart, the "buy A, get B" the price call did not read: the line as the cart pass prices it;
		// the same for a cart of one line a linked offer speaks of (PromotionGifts.lineAlone): its gift, or what is missing
		boolean aloneWithOffer = false;
		if (called.cart == null && cartLines != null && !linkedInForce.isEmpty()) {
			linkedInForce.sort(Comparator.comparingInt(PromotionRules::priority).thenComparing(PromotionRules.OLDEST_LAST).reversed());
			called.reads.linked = engine.gifts.offers(linkedInForce, called.codes, now, called.reads);
			aloneWithOffer = engine.gifts.lineAlone(cartLines, item, called.quantity, called.reads) != null;
		}
		LinePricing run = !aloneWithOffer && (called.cart == null || called.offersRead) ? called
				: engine.priceLine(itemId, quantity, customerId, appliedCodes, cartLines, conventionCardNumber, loyaltyMemberId, called.reads,
						true);
		PriceCalculateResponseDTO answer = run.answer;
		// 3.12.0, the linked offers in force that name the item, to buy or as their gift: the ones the price call read with the
		// "buy A, get B", else (a line priced alone) the ones of the query above
		Map<Long, PromotionGifts.Offer> linked = new HashMap<>();
		for (PromotionGifts.Offer offer : run.reads.linked != null ? run.reads.linked
				: engine.gifts.offers(linkedInForce, run.codes, now, run.reads)) {
			if (offer.reaches(PromotionPartRole.GIFT, item) || offer.reaches(PromotionPartRole.BUY, item)
					|| offer.reaches(PromotionPartRole.BUY_2, item)) {
				linked.put(offer.promotion.getId(), offer);
				reached.putIfAbsent(offer.promotion.getId(), offer.promotion);
			}
		}

		ItemPromotionsExplanationDTO result = new ItemPromotionsExplanationDTO();
		result.setItemId(item.getId());
		result.setQuantity(run.quantity);
		result.setPrice(answer);
		// 3.12.0: a line with a gift or a "buy A, get B" at a discount: the promotion of its other pieces
		Long besideGift = run.publicFound.crossOthers != null ? run.publicFound.crossOthers.getPromotionId()
				: run.gifts == null ? null : run.gifts.beside.entrySet().stream().filter(line -> line.getKey().self)
						.map(Map.Entry::getValue).findFirst().orElse(null);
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
			PromotionOfItemDTO row = PromotionOfItemDTO.of(p, today).linkedParts(p, java.util.Collections.singletonList(item));
			if (row.getState() == PromotionOfItemDTO.State.UPCOMING) {
				notApplied(row, Reason.NOT_STARTED);
			} else if (promoted && (p.getId().equals(answer.getPromotionId()) || p.getId().equals(besideGift))) {
				row.setStatus(APPLIED); // besideGift: on the pieces that are not the gift
			} else if (run.publicFound.crossFree > 0 && p.getId().equals(run.publicFound.cross.promotion.getId())) {
				row.setStatus(CART); // its free pieces, on a line with another discount
			} else if (linked.containsKey(p.getId())) {
				linkedOffer(row, linked.get(p.getId()), run);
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

	/**
	 * 3.12.0, a linked offer that names the item: its free piece is on the line (CART; at a percentage the line's price is the
	 * offer's: APPLIED, above); the line kept its own price, lower; else the reasons of a "buy A, get B": the gift is not on this
	 * line (not bought, or given to a cheaper piece), or the item only buys it.
	 */
	private static void linkedOffer(PromotionOfItemDTO row, PromotionGifts.Offer offer, LinePricing run) {
		String did = null;
		Double missing = run.gifts == null ? null : run.gifts.offers.stream()
				.filter(said -> said.getPromotionId().equals(offer.promotion.getId())).map(LinkedOfferDTO::getMissingAmount)
				.filter(java.util.Objects::nonNull).findFirst().orElse(null);
		if (run.cart != null && run.gifts != null) {
			for (Map.Entry<PromotionCalculationService.CartLine, Map<Long, String>> line : run.gifts.lines.entrySet()) {
				did = line.getKey().self ? line.getValue().get(offer.promotion.getId()) : did;
			}
		}
		if (PromotionGifts.GIVEN.equals(did)) {
			row.setStatus(CART);
		} else if (PromotionGifts.OWN_PRICE_BETTER.equals(did)) {
			notApplied(row, betterThanItsRun(row, run.answer));
		} else if (offer.byAmount() && (run.gifts == null || missing != null)) {
			notApplied(row, Reason.AMOUNT_NOT_REACHED);
			row.setMissingAmount(missing);
		} else {
			notApplied(row, offer.reaches(PromotionPartRole.GIFT, run.item) ? Reason.CROSS_PRODUCT_BENEFIT : Reason.CROSS_PRODUCT_BUY);
		}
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
		if (takenByPieces(found)) {
			return beaten(row, found.applied, takenBy(found.applied));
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
		if (!engine.reading.meetsClearance(p, run.item, run.reads)) {
			return Reason.CLEARANCE_NOT_MET;
		}
		if (p.getGetItem() != null || p.getGetNavItemNo() != null) {
			return Reason.CROSS_PRODUCT_BUY;
		}
		if (!engine.reading.passesCodeFilter(p, run.codes)) {
			return Reason.REQUIRES_CODE;
		}
		if (!engine.reading.passesDayFilter(p, day)) {
			return Reason.DAY_NOT_MET;
		}
		if (!engine.reading.passesTimeFilter(p, now)) {
			return Reason.TIME_NOT_MET;
		}
		if (found == null) { // its run did not read the line
			return takenByPieces(run.publicFound) ? takenBy(run.publicFound.applied) : Reason.CROSS_PRODUCT_ON_LINE;
		}
		if (found.left.stream().anyMatch(offer -> offer.getId().equals(p.getId()))) {
			// 3.12.0: a free promotion the line left for its item's discount, an equal promotion or a "buy A, get B"
			return found.crossFree > 0 ? beaten(row, found.cross.promotion, Reason.SMALLER_DISCOUNT) : betterThanItsRun(row, run.answer);
		}
		// 3.12.0: a line that left a free promotion for its item's discount: that promotion still keeps the wider ones away
		Promotion winner = found.applied != null || found.left.isEmpty() ? found.applied : found.left.get(0);
		int level = levelOf.get(p.getId());
		if (found.applied == null && winner != null && !takenByPieces(p)) {
			double unit = run.answer.getUnitPrice() != null ? run.answer.getUnitPrice() : 0.0;
			if (takesOff(p, found.today, paidGross(run.item, unit, run.quantity, 0), run.quantity)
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

	/** The line is another promotion's, one that takes pieces: free ones, or (3.12.0, topic 3) a progressive one. */
	private static Reason takenBy(Promotion applied) {
		return progressive(applied) ? Reason.TAKEN_BY_PROGRESSIVE_PROMOTION : Reason.TAKEN_BY_FREE_PROMOTION;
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
}
