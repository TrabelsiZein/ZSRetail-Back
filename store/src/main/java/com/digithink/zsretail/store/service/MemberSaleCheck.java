package com.digithink.zsretail.store.service;

import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.service.PromotionStepsRule;
import com.digithink.zsretail.core.utils.LineDiscounts;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO.SaleLineDTO;
import com.digithink.zsretail.store.exception.MemberSaleRefusal;


/**
 * 3.10.0, promotions for loyalty members, step B4 (docs/modules/promotion.md, "For loyalty members"): the member prices
 * of a ticket checked by the server at each save (SalesHeaderService: the sale and the exchange's sale, the ticket put on
 * hold, saved again, paid), before the till rights and before anything is written. Only a ticket carrying a promotion for
 * members (a line's or the ticket discount's) is checked; every other one is saved as before 3.10.0.
 * <ul>
 * <li>The member is the one this save puts on the ticket (the request's loyaltyMemberId; an exchange's is the original
 * ticket's). A promotion it may not have, or no member at all: MEMBER_SALE_NOT_QUALIFIED.</li>
 * <li>Else the whole ticket is priced again now, by the cart pass of the till (customer, card, member, the codes typed
 * and those of the promotions it carries), and a member discount larger than the server's own by more than one millime is refused:
 * MEMBER_SALE_PRICE_CHANGED. A smaller one passes. The unit prices and the public discounts stay the till's.</li>
 * <li>A table bill with a member price is not paid in parts ({@link #checkSplit}): MEMBER_SALE_SPLIT.</li>
 * </ul>
 * {@link #removedFrom}: what a held ticket loses when it is saved without the member price its member no longer gets.
 * <p>
 * 3.12.0, topic 3: a ticket carrying a progressive promotion is priced again the same way (the discount of such a line
 * depends on the other lines of the cart): a line of it with a discount larger than the server's own by more than one
 * millime is refused, PROMOTION_SALE_PRICE_CHANGED (the same params); a table bill with such a line is not paid in parts,
 * PROMOTION_SALE_SPLIT. Both through {@link MemberSaleRefusal}: 409 {error, code, params}, no event.
 * <p>
 * 3.12.0, the linked offers: the same for a ticket carrying one (a line at its percentage, or the free pieces it gives): the
 * gift depends on the other lines of the cart.
 */
@Service
public class MemberSaleCheck {

	public static final String NOT_QUALIFIED = "MEMBER_SALE_NOT_QUALIFIED";
	public static final String PRICE_CHANGED = "MEMBER_SALE_PRICE_CHANGED";
	public static final String SPLIT = "MEMBER_SALE_SPLIT";
	/** 3.12.0, topic 3: a progressive promotion's discount larger than the server's own. */
	public static final String PROMOTION_PRICE_CHANGED = "PROMOTION_SALE_PRICE_CHANGED";
	/** 3.12.0, topic 3: a table bill with a progressive promotion is not paid in parts. */
	public static final String PROMOTION_SPLIT = "PROMOTION_SALE_SPLIT";

	private static final String PROMOTION = "PROMOTION";
	/** One millime: the till's rounding of a discount, and the rounding of the doubles. */
	private static final double TOLERANCE = 0.001 + 1e-6;

	private final PromotionRepository promotions;
	private final MemberPromotions members;
	private final PromotionCalculationService pricing;
	private final SalesLineRepository lines;

	@Autowired
	public MemberSaleCheck(PromotionRepository promotions, MemberPromotions members, PromotionCalculationService pricing,
			SalesLineRepository lines) {
		this.promotions = promotions;
		this.members = members;
		this.pricing = pricing;
		this.lines = lines;
	}

	/** A member price taken off a ticket because its member no longer qualifies: what the event log says. */
	public static final class Removed {
		public final Long memberId;
		/** The member's name and card; null when it is gone. */
		public final String member;
		public final String promotion;
		public final double amount;
		public final MemberPromotions.Refusal reason;
		/** The held ticket, null for a sale not saved yet (its number is given back). */
		public final Long ticketId;
		public final String ticketNumber;

		Removed(Long memberId, String member, String promotion, double amount, MemberPromotions.Refusal reason,
				SalesHeader held) {
			this.memberId = memberId;
			this.member = member;
			this.promotion = promotion;
			this.amount = Quantities.roundAmount(amount);
			this.reason = reason;
			this.ticketId = held == null ? null : held.getId();
			this.ticketNumber = held == null ? null : held.getSalesNumber();
		}
	}

	/**
	 * A ticket at its save. Returns at once, before any database call, when it carries no promotion.
	 * @param paying a sale or a payment: a line's quantity is its paid pieces, the free ones apart; else (put on hold) its
	 *        quantity is all its pieces
	 * @param customerId the customer the ticket is priced for (null: the default one)
	 * @param held the held ticket saved again or paid, null for a new one
	 */
	public void check(ProcessSaleRequestDTO request, boolean paying, Long customerId, SalesHeader held) {
		Set<Long> ids = ConventionSaleCheck.promotionIdsOf(request);
		if (ids.isEmpty()) {
			return;
		}
		Map<Long, Promotion> carried = new LinkedHashMap<>(); // the reads the save makes anyway, one per promotion
		for (Long id : ids) {
			promotions.findById(id).ifPresent(promotion -> carried.put(id, promotion));
		}
		boolean forMembers = carried.values().stream().anyMatch(Promotion::isForMembers);
		if (!forMembers && carried.values().stream().noneMatch(MemberSaleCheck::pricedAgain)) {
			return; // no member price, no progressive promotion, no amount per piece, no linked offer: saved as before 3.10.0
		}
		if (forMembers) {
			checkMember(request, paying, carried, held);
		}
		checkPrices(request, paying, customerId, carried);
	}

	private void checkMember(ProcessSaleRequestDTO request, boolean paying, Map<Long, Promotion> carried, SalesHeader held) {
		MemberPromotions.Lookup member = members.lookup(request.getLoyaltyMemberId());
		Map<Long, Promotion> lost = new LinkedHashMap<>();
		carried.forEach((id, promotion) -> {
			if (Promotion.isForMembers(promotion) && member.refusalOf(promotion) != null) {
				lost.put(id, promotion);
			}
		});
		if (lost.isEmpty()) {
			return;
		}
		Promotion first = lost.values().iterator().next();
		MemberPromotions.Refusal reason = member.refusalOf(first);
		MemberSaleRefusal refusal = new MemberSaleRefusal(NOT_QUALIFIED, "The member price of the promotion "
				+ first.getCode() + " is not for this ticket (" + reason + "): it must be priced again.", "reason",
				reason.name(), "promotionName", first.getName(), "memberName", nameOf(member.member));
		if (request.getLoyaltyMemberId() != null && !holdsPriceOf(held, request.getLoyaltyMemberId())) {
			refusal.removing(new Removed(request.getLoyaltyMemberId(), labelOf(member.member), first.getName(),
					amountOf(request, paying, lost), reason, held));
		}
		throw refusal;
	}

	private void checkPrices(ProcessSaleRequestDTO request, boolean paying, Long customerId, Map<Long, Promotion> carried) {
		List<SaleLineDTO> sent = request.getLines() == null ? Collections.emptyList() : request.getLines();
		List<CartCalculateRequestDTO.CartItemDTO> items = new ArrayList<>();
		double goods = 0.0;
		for (SaleLineDTO line : sent) {
			if (line == null) {
				continue;
			}
			goods += line.getLineTotalIncludingVat() != null ? line.getLineTotalIncludingVat()
					: gross(line, line.getQuantity()) - LineDiscounts.money(gross(line, line.getQuantity()),
							line.getDiscountPercentage(), line.getDiscountAmount());
			CartCalculateRequestDTO.CartItemDTO item = new CartCalculateRequestDTO.CartItemDTO(line.getItemId(), pieces(line, paying),
					line.getUnitPrice(), LineDiscounts.typed(line.getDiscountSource(), line.getDiscountPercentage(), line.getDiscountAmount()));
			if (item.isManualDiscount()) { // what the line pays, for a linked offer by the ticket's amount
				item.setManualDiscountAmount(LineDiscounts.money(gross(line, line.getQuantity()), line.getDiscountPercentage(),
						line.getDiscountAmount()));
			}
			items.add(item);
		}
		// 3.12.0: the codes typed at the till, those that won nothing included (they change the price the members' one is
		// worked out from; the engine checks each one); and a promotion that asks for a code: it is on the ticket, the till
		// had it (a till of before sends no codes)
		List<String> codes = codesOf(request.getAppliedCodes());
		carried.values().stream().filter(p -> Boolean.TRUE.equals(p.getRequiresCode())).map(Promotion::getCode)
				.filter(Objects::nonNull).filter(code -> codes.stream().noneMatch(code::equalsIgnoreCase)).forEach(codes::add);
		// the total the cart pass prices: the lines as charged. 3.12.0: never the fiscal stamp (PriceCalculateController)
		double total = Quantities.roundAmount(goods);
		CartCalculateResponseDTO now = pricing.calculateCartPromotion(total, items, codes, customerId,
				request.getConventionCardNumber(), request.getLoyaltyMemberId());

		Map<Long, Deque<PriceCalculateResponseDTO>> answers = new HashMap<>(); // in cart order, per item
		for (PriceCalculateResponseDTO answer : now.getLineResults()) {
			answers.computeIfAbsent(answer.getItemId(), id -> new ArrayDeque<>()).add(answer);
		}
		for (SaleLineDTO line : sent) {
			BigDecimal pieces = line == null ? null : pieces(line, paying);
			if (pieces == null || pieces.signum() <= 0) {
				continue; // the cart pass gives it no answer
			}
			Deque<PriceCalculateResponseDTO> ofItem = answers.get(line.getItemId());
			PriceCalculateResponseDTO answer = ofItem == null ? null : ofItem.poll();
			Promotion promotion = promotionOf(line, carried);
			Promotion gift = free(line) > 0 && line.promotionOfFreeLine() != null ? carried.get(line.promotionOfFreeLine()) : null;
			if (Promotion.isLinked(gift)) { // 3.12.0: its free pieces are the gift of a linked offer
				promotion = gift;
			}
			if (promotion == null || !Promotion.isForMembers(promotion) && !pricedAgain(promotion)) {
				continue;
			}
			line.setGiftLineConventionId(answer != null && Objects.equals(answer.getPromotionId(), line.getPromotionId())
					&& !Promotion.isForMembers(promotion) && promotion.getConventionId() == null ? answer.getConventionId() : null);
			double asked = discountOf(line, paying);
			double allowed = answer == null ? 0.0 : LineDiscounts.money(gross(line, PromotionRules.paidPieces(pieces,
					answer.getFreeQuantity() != null ? answer.getFreeQuantity() : 0)), answer.getDiscountPercentage(),
					answer.getDiscountAmount()) + freeOf(line, answer.getFreeQuantity());
			if (asked > allowed + TOLERANCE) {
				throw changed(promotion, line.getItemId(), asked, allowed);
			}
		}
		Promotion ticket = ticketPromotionOf(request, carried);
		if (ticket != null && Promotion.isForMembers(ticket)) {
			double asked = ticketDiscountOf(request, total);
			double allowed = now.getCartDiscountAmount() != null ? now.getCartDiscountAmount() : 0.0;
			if (asked > allowed + TOLERANCE) {
				throw changed(ticket, null, asked, allowed);
			}
		}
	}

	/** The codes a till sent, trimmed, the empty ones left out; none (a till of before): an empty list. */
	static List<String> codesOf(List<String> sent) {
		List<String> codes = new ArrayList<>();
		if (sent != null) {
			sent.stream().filter(Objects::nonNull).map(String::trim).filter(code -> !code.isEmpty()).forEach(codes::add);
		}
		return codes;
	}

	/**
	 * A public promotion whose line discount the server works out again at the save: a progressive one (it depends on the whole
	 * cart), topic 4c, a fixed amount per piece (it depends on the line's paid pieces), and a linked offer (its gift depends on
	 * the other lines).
	 */
	static boolean pricedAgain(Promotion promotion) {
		return PromotionStepsRule.progressive(promotion) || Promotion.isPerPiece(promotion) || Promotion.isLinked(promotion);
	}

	/** A price that no longer holds: the till's fault or the clock's, for the server log only. */
	private static MemberSaleRefusal changed(Promotion promotion, Long itemId, double asked, double allowed) {
		boolean progressive = !Promotion.isForMembers(promotion);
		return new MemberSaleRefusal(progressive ? PROMOTION_PRICE_CHANGED : PRICE_CHANGED, "The "
				+ (progressive ? "discount" : "member price") + " of the promotion " + promotion.getCode()
				+ " has changed: " + Quantities.roundAmount(asked) + " sent" + (itemId != null ? " on item " + itemId : "")
				+ ", " + Quantities.roundAmount(allowed) + " now. The ticket must be priced again.", "promotionName",
				promotion.getName(), "itemId", itemId, "sent", Quantities.roundAmount(asked), "allowed",
				Quantities.roundAmount(allowed));
	}

	/**
	 * A table bill is not paid in parts while a member price is on it: one of its lines, its stored ticket discount, or
	 * the ticket discount it (or what stays after the part) would get now. The rest is priced again when it is paid, with
	 * the member as it is then: only the whole bill paid at once is sure to add up. The split window's preview asks it too.
	 */
	public void checkSplit(SalesHeader table, List<SalesLine> tableLines, SplitTicketDiscount.Share share) {
		for (SalesLine line : tableLines) { // 3.12.0, topic 3: a part would keep amounts worked out for the whole table
			if (PromotionStepsRule.progressive(line.getPromotion()) || Promotion.isLinked(line.getPromotion())) {
				throw new MemberSaleRefusal(PROMOTION_SPLIT, "This table has a promotion worked out on all its lines ("
						+ line.getPromotion().getCode() + "): it is paid at once.", "promotionName", line.getPromotion().getName());
			}
		}
		Promotion found = null;
		for (SalesLine line : tableLines) {
			if (line.getPromotion() != null && Promotion.isForMembers(line.getPromotion())) {
				found = line.getPromotion();
			}
		}
		if (found == null && positive(table.getDiscountAmount()) && table.getPromotion() != null
				&& Promotion.isForMembers(table.getPromotion())) {
			found = table.getPromotion();
		}
		if (found == null && table.getLoyaltyMember() != null && share != null) {
			for (Long id : share.offerIds) {
				Promotion offer = promotions.findById(id).orElse(null);
				found = found == null && offer != null && Promotion.isForMembers(offer) ? offer : found;
			}
		}
		if (found != null) {
			throw new MemberSaleRefusal(SPLIT, "This table has a price for loyalty members (promotion " + found.getCode()
					+ "): it is paid at once, or the member is taken off before the split.", "promotionName", found.getName());
		}
	}

	/**
	 * What a held ticket loses as it is saved or paid by this request (called after {@link #check}, before its lines are
	 * replaced): the member prices it held that its own member no longer gets, on items still on the ticket without one.
	 * Null: nothing (no member, the member still qualifies: the cashier's choice). A held ticket without a member reads
	 * nothing.
	 */
	public Removed removedFrom(SalesHeader held, ProcessSaleRequestDTO request) {
		LoyaltyMember member = held.getLoyaltyMember();
		if (member == null) {
			return null;
		}
		MemberPromotions.Lookup lookup = null;
		Promotion first = null;
		double amount = 0.0;
		for (SalesLine line : lines.findBySalesHeader(held)) {
			Promotion promotion = line.getPromotion();
			if (promotion == null || !Promotion.isForMembers(promotion) || line.getItem() == null) {
				continue;
			}
			lookup = lookup != null ? lookup : members.lookup(member.getId());
			if (lookup.refusalOf(promotion) != null && soldWithoutMemberPrice(request, line.getItem().getId())) {
				first = first != null ? first : promotion;
				amount += discountOf(line);
			}
		}
		Promotion ticket = held.getPromotion();
		if (ticket != null && Promotion.isForMembers(ticket) && positive(held.getDiscountAmount())) {
			lookup = lookup != null ? lookup : members.lookup(member.getId());
			if (lookup.refusalOf(ticket) != null && !carriesMemberPromotion(PROMOTION.equals(request.getDiscountSource())
					? request.getPromotionId() : null)) {
				first = first != null ? first : ticket;
				amount += held.getDiscountAmount();
			}
		}
		return first == null ? null
				: new Removed(member.getId(), labelOf(member), first.getName(), amount, lookup.refusalOf(first), held);
	}

	/** The held ticket has a member price of this member: {@link #removedFrom} tells its loss when it is saved without it. */
	private boolean holdsPriceOf(SalesHeader held, Long memberId) {
		if (held == null || held.getLoyaltyMember() == null || !memberId.equals(held.getLoyaltyMember().getId())) {
			return false;
		}
		return held.getPromotion() != null && Promotion.isForMembers(held.getPromotion())
				|| lines.findBySalesHeader(held).stream()
						.anyMatch(line -> line.getPromotion() != null && Promotion.isForMembers(line.getPromotion()));
	}

	private boolean soldWithoutMemberPrice(ProcessSaleRequestDTO request, Long itemId) {
		boolean sold = false;
		for (SaleLineDTO line : request.getLines() == null ? Collections.<SaleLineDTO>emptyList() : request.getLines()) {
			if (line == null || !itemId.equals(line.getItemId())) {
				continue;
			}
			if (carries(line) && carriesMemberPromotion(line.getPromotionId())) {
				return false;
			}
			sold = true;
		}
		return sold;
	}

	private boolean carriesMemberPromotion(Long promotionId) {
		return promotionId != null && promotions.findById(promotionId).filter(Promotion::isForMembers).isPresent();
	}

	// ─── Amounts ─────────────────────────────────────────────────────

	/** The member discounts the request asks for by the promotions lost. */
	private static double amountOf(ProcessSaleRequestDTO request, boolean paying, Map<Long, Promotion> lost) {
		double amount = 0.0;
		for (SaleLineDTO line : request.getLines() == null ? Collections.<SaleLineDTO>emptyList() : request.getLines()) {
			if (line != null && promotionOf(line, lost) != null) {
				amount += discountOf(line, paying);
			}
		}
		if (ticketPromotionOf(request, lost) != null && request.getDiscountAmount() != null) {
			amount += request.getDiscountAmount();
		}
		return amount;
	}

	/** The line stores its promotion: source PROMOTION, or free pieces (ConventionSaleCheck.promotionIdsOf). */
	private static boolean carries(SaleLineDTO line) {
		return line.getPromotionId() != null && (PROMOTION.equals(line.getDiscountSource()) || free(line) > 0);
	}

	private static Promotion promotionOf(SaleLineDTO line, Map<Long, Promotion> carried) {
		return carries(line) ? carried.get(line.getPromotionId()) : null;
	}

	private static Promotion ticketPromotionOf(ProcessSaleRequestDTO request, Map<Long, Promotion> carried) {
		return PROMOTION.equals(request.getDiscountSource()) && request.getPromotionId() != null
				? carried.get(request.getPromotionId()) : null;
	}

	/**
	 * The money the line takes off, TTC, its free pieces' value in: its percentage or amount, or what its total is below
	 * its price when that is more (a whole quantity's total is stored as sent; a decimal one's is computed again).
	 */
	private static double discountOf(SaleLineDTO line, boolean paying) {
		BigDecimal pieces = pieces(line, paying);
		double said = LineDiscounts.money(gross(line, line.getQuantity()), line.getDiscountPercentage(),
				line.getDiscountAmount()) + (paying ? freeOf(line, line.getFreeQuantity()) : 0.0);
		double charged = line.getLineTotalIncludingVat() != null && Quantities.isWhole(line.getQuantity())
				? gross(line, pieces) - line.getLineTotalIncludingVat() : 0.0;
		return Math.max(said, charged);
	}

	/** A stored line's discount, TTC. */
	private static double discountOf(SalesLine line) {
		double gross = line.getUnitPriceIncludingVat() == null || line.getQuantity() == null ? 0.0
				: Quantities.lineAmount(line.getUnitPriceIncludingVat(), line.getQuantity());
		return LineDiscounts.money(gross, line.getDiscountPercentage(), line.getDiscountAmount());
	}

	private static double ticketDiscountOf(ProcessSaleRequestDTO request, double total) {
		double amount = request.getDiscountAmount() != null ? request.getDiscountAmount() : 0.0;
		return amount > 0 ? amount : LineDiscounts.money(total, request.getDiscountPercentage(), null);
	}

	/** Every piece of the line, its free ones in. */
	private static BigDecimal pieces(SaleLineDTO line, boolean paying) {
		return line.getQuantity() == null || !paying || free(line) == 0 ? line.getQuantity()
				: line.getQuantity().add(BigDecimal.valueOf(free(line)));
	}

	private static int free(SaleLineDTO line) {
		return line.getFreeQuantity() != null && line.getFreeQuantity() > 0 ? line.getFreeQuantity() : 0;
	}

	private static double freeOf(SaleLineDTO line, Integer freePieces) {
		return freePieces == null || freePieces <= 0 ? 0.0 : gross(line, BigDecimal.valueOf(freePieces));
	}

	/** These pieces at the line's price, TTC, before any discount. */
	private static double gross(SaleLineDTO line, BigDecimal pieces) {
		if (pieces == null) {
			return 0.0;
		}
		double vat = line.getVatPercent() != null ? line.getVatPercent() : 0;
		double unit = line.getUnitPriceIncludingVat() != null ? line.getUnitPriceIncludingVat()
				: line.getUnitPrice() != null ? line.getUnitPrice() * (1 + vat / 100.0) : 0.0;
		return Quantities.lineAmount(unit, pieces);
	}

	private static boolean positive(Double value) {
		return value != null && value > 0.0005;
	}

	private static String nameOf(LoyaltyMember member) {
		if (member == null) {
			return null;
		}
		String name = ((member.getFirstName() == null ? "" : member.getFirstName()) + " "
				+ (member.getLastName() == null ? "" : member.getLastName())).trim();
		return name.isEmpty() ? null : name;
	}

	private static String labelOf(LoyaltyMember member) {
		String name = nameOf(member);
		String card = member == null ? null : member.getCardNumber();
		return name == null ? card : card == null ? name : name + " (" + card + ")";
	}
}
