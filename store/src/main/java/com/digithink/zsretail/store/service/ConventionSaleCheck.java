package com.digithink.zsretail.store.service;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import com.digithink.zsretail.core.convention.ConventionNumbers;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.store.dto.ConventionRefusalDTO;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.exception.ConventionSaleRefusal;

/**
 * 3.6.0, conventions step 2, part B3: the convention rules of a ticket at its save (SalesHeaderService: the sale, the
 * held ticket saved and updated, its payment, right after the till rights; the split payment of a held ticket), at the
 * server's date. Not conditional on the module's switch, except for the card: with the module off a card sent is
 * ignored (not checked, not stored, no query), and a reserved promotion is then refused for want of a card.
 * <ul>
 * <li>A line or the ticket discount carrying a promotion reserved to a convention needs a card of that convention,
 * valid now: none, CONVENTION_SALE_CARD_REQUIRED; another convention's, CONVENTION_SALE_WRONG_CONVENTION.</li>
 * <li>A card on the ticket must be valid at the save even when nothing is reserved: CONVENTION_SALE_CARD_UNKNOWN,
 * CONVENTION_SALE_CARD_BLOCKED, CONVENTION_SALE_NOT_IN_FORCE (suspended, not started, ended: a held ticket paid after
 * its convention ended is refused, the cashier prices it again). The cashier removes the card.</li>
 * <li>The card is read by ConventionResolver (trimmed, upper-cased, the price calls' rules): they never disagree.</li>
 * </ul>
 * Cost: a ticket without a card and without a promotion returns at once, before any database call. Otherwise the
 * promotions are the ones the save reads anyway (findById: the till rights guard has loaded them in the same
 * transaction, and the save reads them right after), each distinct convention is checked once, and the card costs one
 * indexed query (with its convention); a convention's code is read only to word a refusal.
 */
@Service
public class ConventionSaleCheck {

	public static final String CARD_REQUIRED = "CONVENTION_SALE_CARD_REQUIRED";
	public static final String CARD_UNKNOWN = "CONVENTION_SALE_CARD_UNKNOWN";
	public static final String CARD_BLOCKED = "CONVENTION_SALE_CARD_BLOCKED";
	public static final String NOT_IN_FORCE = "CONVENTION_SALE_NOT_IN_FORCE";
	public static final String WRONG_CONVENTION = "CONVENTION_SALE_WRONG_CONVENTION";

	private static final String PROMOTION = "PROMOTION";

	private final ConventionResolver resolver;
	private final PromotionRepository promotions;

	@Autowired
	public ConventionSaleCheck(ConventionResolver resolver, PromotionRepository promotions) {
		this.resolver = resolver;
		this.promotions = promotions;
	}

	/** What the ticket keeps: its card's convention and the card (both null without a card). */
	public static final class Result {

		public static final Result NONE = new Result(null, null, null, Collections.emptySet(), false);

		public final Long conventionId;
		public final Long cardId;
		/** Limits L3: the card's convention's configured limits (null: none, the save as in L1). */
		public final ConventionResolver.Limits limits;
		/** Limits L3: the request's promotions reserved to the card's convention (its lines' and its ticket discount's). */
		public final Set<Long> reservedPromotionIds;
		/** Limits L3: the ticket discount's promotion is reserved (every goods line then counts). */
		public final boolean reservedTicketDiscount;

		Result(Long conventionId, Long cardId, ConventionResolver.Limits limits, Set<Long> reservedPromotionIds,
				boolean reservedTicketDiscount) {
			this.conventionId = conventionId;
			this.cardId = cardId;
			this.limits = limits;
			this.reservedPromotionIds = reservedPromotionIds;
			this.reservedTicketDiscount = reservedTicketDiscount;
		}
	}

	/** The sale, the held ticket saved or updated, its payment: the request's card and the promotions it carries. */
	public Result check(ProcessSaleRequestDTO request) {
		boolean cardSent = StringUtils.hasText(request.getConventionCardNumber());
		Set<Long> promotionIds = promotionIdsOf(request);
		if (!cardSent && promotionIds.isEmpty()) {
			return Result.NONE; // a ticket without a card nor a promotion: no database call
		}
		Set<Long> reserved = new LinkedHashSet<>();
		Set<Long> reservedPromotions = new LinkedHashSet<>();
		Set<Long> buyGet = new LinkedHashSet<>();
		for (Long id : promotionIds) { // the save's own reads (one per distinct promotion, already loaded)
			Promotion promotion = promotions.findById(id).orElse(null);
			if (promotion != null && promotion.getConventionId() != null) {
				reserved.add(promotion.getConventionId());
				reservedPromotions.add(id);
			} else if (promotion != null && (promotion.getGetItem() != null || promotion.getGetNavItemNo() != null)) {
				buyGet.add(id);
			}
		}
		boolean reservedTicket = PROMOTION.equals(request.getDiscountSource()) && request.getPromotionId() != null
				&& reservedPromotions.contains(request.getPromotionId());
		Result result = decide(reserved, cardSent ? () -> resolver.lookupCard(request.getConventionCardNumber()) : null,
				reservedPromotions, reservedTicket);
		besideBuyGet(request, buyGet, result.conventionId);
		return result;
	}

	/**
	 * 3.12.0: a line under a "buy A, get B" (a public promotion) whose other pieces have the price of the card's convention: the cart's
	 * answer said an amount for it (conventionAmount) and the till sends it back: the line is kept under the convention, and counts.
	 */
	private static void besideBuyGet(ProcessSaleRequestDTO request, Set<Long> buyGet, Long convention) {
		if (convention == null || buyGet.isEmpty() || request.getLines() == null) {
			return;
		}
		for (ProcessSaleRequestDTO.SaleLineDTO line : request.getLines()) {
			if (line != null && PROMOTION.equals(line.getDiscountSource()) && buyGet.contains(line.getPromotionId())
					&& line.getConventionAmount() != null && line.getConventionAmount() > 0) {
				line.setGiftLineConventionId(convention);
			}
		}
	}

	/**
	 * The split payment of a held ticket: the lines paid now (their convention as stored at the hold) and the held
	 * ticket's card, judged at the split.
	 */
	public Result checkSplit(SalesHeader original, List<SalesLine> paid) {
		return checkSplit(original, paid, null);
	}

	/**
	 * S1: and the part's share of the ticket discount, whose promotion is reserved to ticketDiscountConventionId (null:
	 * public, or no share): judged as a sale's ticket discount.
	 */
	public Result checkSplit(SalesHeader original, List<SalesLine> paid, Long ticketDiscountConventionId) {
		Set<Long> reserved = new LinkedHashSet<>();
		if (ticketDiscountConventionId != null) {
			reserved.add(ticketDiscountConventionId);
		}
		for (SalesLine line : paid) {
			if (line.getConventionId() != null) {
				reserved.add(line.getConventionId());
			}
		}
		Long cardId = original.getConventionCardId();
		if (cardId == null && reserved.isEmpty()) {
			return Result.NONE;
		}
		return decide(reserved, cardId != null ? () -> resolver.lookupCardById(cardId) : null, Collections.emptySet(),
				ticketDiscountConventionId != null);
	}

	/** reserved: the distinct conventions the ticket's promotions are reserved to; card: null when none was sent. */
	private Result decide(Set<Long> reserved, Supplier<ConventionResolver.Resolution> card, Set<Long> reservedPromotions,
			boolean reservedTicket) {
		if (card == null || !resolver.enabled()) { // no card, or the module off: a card sent is ignored, no query
			if (reserved.isEmpty()) {
				return Result.NONE;
			}
			String code = codeOf(reserved.iterator().next());
			throw new ConventionSaleRefusal(CARD_REQUIRED, "This ticket uses a promotion reserved to the convention "
					+ code + ": a card of that convention is needed.", "conventionCode", code);
		}
		ConventionResolver.Resolution resolution = card.get();
		if (resolution.refusal != null) {
			throw refused(resolution.refusal);
		}
		Long cardConvention = resolution.convention.getId();
		for (Long conventionId : reserved) {
			if (!Objects.equals(conventionId, cardConvention)) {
				String code = codeOf(conventionId);
				throw new ConventionSaleRefusal(WRONG_CONVENTION, "This ticket uses a promotion reserved to the convention "
						+ code + ", and the card is of " + resolution.convention.getCode() + ".", "conventionCode", code,
						"cardConventionCode", resolution.convention.getCode());
			}
		}
		return new Result(cardConvention, resolution.cardId, resolution.limits, reservedPromotions, reservedTicket);
	}

	/**
	 * The card's refusal of the price calls, as the sale's. C6b: the card partly hidden (ConventionNumbers.masked) in the
	 * message and in params.cardNumber: never the whole number in the answer nor in backend.log (SalesHeaderAPI's WARN).
	 */
	private static ConventionSaleRefusal refused(ConventionRefusalDTO refusal) {
		String card = ConventionNumbers.masked(refusal.getCardNumber());
		switch (refusal.getCode()) {
			case ConventionResolver.CARD_UNKNOWN:
				return new ConventionSaleRefusal(CARD_UNKNOWN, "No convention card " + card + ".", "cardNumber", card);
			case ConventionResolver.CARD_BLOCKED:
				return new ConventionSaleRefusal(CARD_BLOCKED, "The card " + card + " of the convention "
						+ refusal.getConventionCode() + " is blocked.", "cardNumber", card, "conventionCode",
						refusal.getConventionCode());
			default: {
				String state = ConventionResolver.CONVENTION_SUSPENDED.equals(refusal.getCode()) ? "SUSPENDED"
						: ConventionResolver.CONVENTION_NOT_STARTED.equals(refusal.getCode()) ? "UPCOMING" : "EXPIRED";
				return new ConventionSaleRefusal(NOT_IN_FORCE, "The convention " + refusal.getConventionCode()
						+ " of the card " + card + " is not in force today (" + state + ").", "cardNumber",
						card, "conventionCode", refusal.getConventionCode(), "state", state, "startDate",
						refusal.getStartDate() != null ? refusal.getStartDate().toString() : null, "endDate",
						refusal.getEndDate() != null ? refusal.getEndDate().toString() : null);
			}
		}
	}

	/** A convention's code, read only to word a refusal; its id when it is gone. */
	private String codeOf(Long conventionId) {
		String code = resolver.codeOf(conventionId);
		return code != null ? code : String.valueOf(conventionId);
	}

	/**
	 * The promotions a request carries, as the save stores them: a line's with source PROMOTION, a free line's (the
	 * save keeps its promotion whatever the source; 3.12.0: the offer that gives it), the ticket discount's with source PROMOTION.
	 */
	static Set<Long> promotionIdsOf(ProcessSaleRequestDTO request) {
		Set<Long> ids = new LinkedHashSet<>();
		if (request.getLines() != null) {
			for (ProcessSaleRequestDTO.SaleLineDTO line : request.getLines()) {
				boolean free = line != null && line.getFreeQuantity() != null && line.getFreeQuantity() > 0;
				if (line != null && line.getPromotionId() != null && (PROMOTION.equals(line.getDiscountSource()) || free)) {
					ids.add(line.getPromotionId());
				}
				if (free && line.promotionOfFreeLine() != null) {
					ids.add(line.promotionOfFreeLine());
				}
			}
		}
		if (PROMOTION.equals(request.getDiscountSource()) && request.getPromotionId() != null) {
			ids.add(request.getPromotionId());
		}
		return ids;
	}
}
