package com.digithink.zsretail.store.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.utils.LineDiscounts;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;

/**
 * 3.6.0, S1 (decided by Zein 2026-11-29, docs/roadmap/conventions.md, "The split's ticket discount"): the ticket
 * discount of a part of a table ticket paid apart. The MARGINAL share: the cart pass on the whole table before the part
 * leaves, minus the cart pass on what stays (each with the table's customer and its convention card, rounded to the
 * millime). The parts and the rest then add up exactly to the table paid at once, whatever the offer (a percentage, a
 * fixed amount, a minimum amount, a convention's): the rest is priced by the cart pass when it is paid, as before, and
 * gets exactly what is left. A table without a ticket discount: a share of 0, nothing changes.
 * <p>
 * The same computation for the split window's preview and for the split itself (SalesHeaderService), so the cashier is
 * shown what is saved. Reads only.
 */
@Service
public class SplitTicketDiscount {

	private final PromotionCalculationService pricing;
	private final ConventionResolver conventions;

	@Autowired
	public SplitTicketDiscount(PromotionCalculationService pricing, ConventionResolver conventions) {
		this.pricing = pricing;
		this.conventions = conventions;
	}

	/** A part's share of the ticket discount and what it pays. */
	public static final class Share {
		/** The table's ticket discount before the part leaves (rounded). */
		public final double tableDiscount;
		/** The part's share (rounded, 0 or more). */
		public final double discount;
		/** The part's lines, TTC (their own discounts in), rounded. */
		public final double linesTotal;
		/** What the part pays: linesTotal - discount. */
		public final double total;
		/** The table's offer (its promotion), null without a share. */
		public final Long promotionId;
		public final String promotionName;
		/** The offer's percentage when the share is exactly that of the part's lines; else null (returns use the ratio). */
		public final Double discountPercentage;
		/** The offer's convention when it is reserved, else null. */
		public final Long conventionId;
		/** 3.10.0, B4: the promotions of the table's offer and of the offer of what stays (MemberSaleCheck.checkSplit). */
		public final List<Long> offerIds = new ArrayList<>();

		/** This share, knowing the offers it was computed from (none: null). */
		private Share from(CartCalculateResponseDTO... offers) {
			for (CartCalculateResponseDTO offer : offers) {
				if (offer != null && offer.getPromotionId() != null) {
					offerIds.add(offer.getPromotionId());
				}
			}
			return this;
		}

		Share(double tableDiscount, double discount, double linesTotal, Long promotionId, String promotionName,
				Double discountPercentage, Long conventionId) {
			this.tableDiscount = tableDiscount;
			this.discount = discount;
			this.linesTotal = linesTotal;
			this.total = Quantities.roundAmount(linesTotal - discount);
			this.promotionId = promotionId;
			this.promotionName = promotionName;
			this.discountPercentage = discountPercentage;
			this.conventionId = conventionId;
		}

		public boolean any() {
			return discount > 0;
		}
	}

	/** No share: the part pays its lines (the split before 3.6.0). */
	public static Share none(double linesTotal) {
		return new Share(0.0, 0.0, linesTotal, null, null, null, null);
	}

	/**
	 * The share of the lines partLineIds among the table's lines allLines.
	 * @param appliedCodes 3.12.0: the promo codes typed at the till (null: none, a till of before)
	 */
	public Share of(SalesHeader table, List<SalesLine> allLines, Collection<Long> partLineIds, List<String> appliedCodes) {
		List<String> codes = MemberSaleCheck.codesOf(appliedCodes);
		Set<Long> partIds = partLineIds == null ? Collections.emptySet() : new HashSet<>(partLineIds);
		List<SalesLine> part = new ArrayList<>();
		List<SalesLine> rest = new ArrayList<>();
		for (SalesLine line : allLines) {
			(partIds.contains(line.getId()) ? part : rest).add(line);
		}
		double linesTotal = ttc(part);
		Long customerId = table.getCustomer() != null ? table.getCustomer().getId() : null;
		String card = cardNumberOf(table);
		Long memberId = table.getLoyaltyMember() != null ? table.getLoyaltyMember().getId() : null; // 3.10.0, B3
		CartCalculateResponseDTO before = cartPass(allLines, codes, customerId, card, memberId);
		double tableDiscount = discountOf(before, ttc(allLines));
		if (tableDiscount <= 0) {
			return new Share(0.0, 0.0, linesTotal, null, null, null, null);
		}
		CartCalculateResponseDTO stays = rest.isEmpty() ? null : cartPass(rest, codes, customerId, card, memberId);
		double after = stays == null ? 0.0 : discountOf(stays, ttc(rest));
		double discount = Math.max(0.0, Quantities.roundAmount(tableDiscount - after));
		if (discount <= 0) {
			return new Share(tableDiscount, 0.0, linesTotal, null, null, null, null).from(before, stays);
		}
		Double pct = before.getDiscountPercentage();
		Double percentage = pct != null && Quantities.roundAmount(linesTotal * pct / 100.0) == discount ? pct : null;
		return new Share(tableDiscount, discount, linesTotal, before.getPromotionId(), before.getPromotionName(),
				percentage, before.getConventionId()).from(before, stays);
	}

	/** The table's convention card number (its stored card, when the module is on and the card is found), else null. */
	private String cardNumberOf(SalesHeader table) {
		if (table.getConventionCardId() == null || !conventions.enabled()) {
			return null;
		}
		ConventionResolver.Resolution card = conventions.lookupCardById(table.getConventionCardId());
		if (card.convention != null) {
			return card.convention.getCardNumber();
		}
		return card.refusal != null ? card.refusal.getCardNumber() : null; // refused: the cart pass says so, the check refuses
	}

	/** The cart pass over these lines, as the till asks it: their items, quantities, prices, and their TTC as total. */
	private CartCalculateResponseDTO cartPass(List<SalesLine> lines, List<String> codes, Long customerId, String card,
			Long memberId) {
		List<CartCalculateRequestDTO.CartItemDTO> items = new ArrayList<>();
		for (SalesLine line : lines) {
			if (line.getItem() != null && line.getQuantity() != null && line.getQuantity().signum() > 0) {
				items.add(new CartCalculateRequestDTO.CartItemDTO(line.getItem().getId(), line.getQuantity(), line.getUnitPrice(),
						LineDiscounts.typed(line.getDiscountSource(), line.getDiscountPercentage(), line.getDiscountAmount())));
			}
		}
		return pricing.calculateCartPromotion(ttc(lines), items, codes, customerId, card, memberId);
	}

	/**
	 * The discount as the till charges it: the till pays round(lines - offer), so the discount is lines minus that (not
	 * the offer rounded alone: on a half millime the two differ by one, seen on store B 2026-11-29, 415.310 at 5 %).
	 */
	static double discountOf(CartCalculateResponseDTO answer, double linesTtc) {
		if (answer == null || answer.getCartDiscountAmount() == null || answer.getCartDiscountAmount() <= 0) {
			return 0.0;
		}
		return Quantities.roundAmount(linesTtc - Quantities.roundAmount(linesTtc - answer.getCartDiscountAmount()));
	}

	/** The lines' TTC (their own discounts in), rounded to the millime. */
	static double ttc(List<SalesLine> lines) {
		double sum = 0.0;
		for (SalesLine line : lines) {
			sum += line.getLineTotalIncludingVat() != null ? line.getLineTotalIncludingVat() : 0.0;
		}
		return Quantities.roundAmount(sum);
	}
}
