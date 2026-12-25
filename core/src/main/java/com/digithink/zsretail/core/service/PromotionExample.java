package com.digithink.zsretail.core.service;

import java.math.BigDecimal;
import java.util.List;

import com.digithink.zsretail.core.dto.PromotionExampleDTO;
import com.digithink.zsretail.core.dto.PromotionExampleDTO.Kind;
import com.digithink.zsretail.core.dto.PromotionExampleDTO.Row;
import com.digithink.zsretail.core.dto.PromotionExampleRequestDTO;
import com.digithink.zsretail.core.model.enumeration.PromotionAfterLast;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionPartRole;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.utils.LineDiscounts;
import com.digithink.zsretail.core.utils.PromotionExtra;
import com.digithink.zsretail.core.utils.PromotionOffer;
import com.digithink.zsretail.core.utils.PromotionSteps;
import com.digithink.zsretail.core.utils.Quantities;

/**
 * 3.11.0 (docs/modules/promotion.md, "The example of the form"): what the offer being typed gives on a few carts. It reads
 * no table and saves nothing; every amount comes from the engine's own formulas (PromotionOffer, LineDiscounts,
 * PromotionExtra). The offer alone: no ERP discount, no other promotion, the promotion in force.
 */
public final class PromotionExample {

	/** The sample prices, VAT included. */
	public static final double PRICE = 100;
	public static final double OTHER_PRICE = 50;
	/** 3.12.0, "A + B gives C free": a piece of B. */
	public static final double SECOND_PRICE = 80;
	/** 3.12.0: the pieces of a linked offer's row are listed one by one up to this number. */
	static final int MOST_LISTED = 50;

	/** A quantity above it gives no example (nobody types it; the sums stay far from the integers' limit). */
	private static final int MOST_PIECES = 1_000_000;

	private final PromotionBenefitType benefit;
	/** Only the value of the benefit is kept: the percentage or the amount, never both. */
	private Double percentage;
	private Double amount;
	/** 3.12.0, topic 4c: the amount is taken on each piece of the line. */
	private boolean perPiece;
	/** 3.12.0, topic 3: the steps of a progressive promotion. */
	private PromotionSteps steps;
	private final PromotionExampleDTO answer = new PromotionExampleDTO();
	private final List<Row> rows = answer.getRows();

	private PromotionExample(PromotionBenefitType benefit) {
		this.benefit = benefit;
		answer.setUnitPrice(PRICE);
		answer.setOtherUnitPrice(OTHER_PRICE);
	}

	/** The rows of the offer; none while something it needs is missing or means nothing. Never an error. */
	public static PromotionExampleDTO of(PromotionExampleRequestDTO draft) {
		PromotionExampleRequestDTO sent = draft == null ? new PromotionExampleRequestDTO() : draft;
		PromotionExample example = new PromotionExample(read(PromotionBenefitType.class, sent.getBenefitType()));
		PromotionType type = read(PromotionType.class, sent.getPromotionType());
		if (type != null && example.readBenefit(sent)) {
			example.fill(type, sent);
		}
		return example.answer;
	}

	private boolean readBenefit(PromotionExampleRequestDTO sent) {
		if (benefit == PromotionBenefitType.PERCENTAGE_DISCOUNT) {
			percentage = sent.getDiscountPercentage();
			return percentage != null && percentage > 0 && percentage <= 100;
		}
		if (benefit == PromotionBenefitType.FIXED_DISCOUNT) {
			amount = sent.getDiscountAmount();
			perPiece = Boolean.TRUE.equals(sent.getDiscountPerPiece());
			return amount != null && amount > 0 && !amount.isInfinite();
		}
		if (benefit == PromotionBenefitType.PROGRESSIVE_DISCOUNT) {
			steps = PromotionSteps.parse(sent.getProgressiveSteps(), read(PromotionAfterLast.class, sent.getProgressiveAfterLast()));
			return steps != null;
		}
		return benefit == PromotionBenefitType.FREE_QUANTITY;
	}

	private void fill(PromotionType type, PromotionExampleRequestDTO sent) {
		Integer n = pieces(sent.getMinimumQuantity());
		Integer m = pieces(sent.getFreeQuantity());
		boolean free = benefit == PromotionBenefitType.FREE_QUANTITY;
		if (steps != null) { // 3.12.0, topic 3: from one piece to two past the last step, at one price; never a ticket's
			for (int q = 1; type == PromotionType.QUANTITY_PROMOTION && !Boolean.TRUE.equals(sent.getOtherItem())
					&& q <= steps.last() + 2; q++) {
				progressive(q);
			}
			return;
		}
		if (type == PromotionType.LINKED_OFFER) {
			linkedOffer(sent, n, free);
			return;
		}
		if (type == PromotionType.CART_DISCOUNT) {
			if (!free) {
				ticket(sent.getMinimumAmount());
			}
			return;
		}
		if (type == PromotionType.QUANTITY_PROMOTION && n == null || free && (n == null || m == null)) {
			return;
		}
		if (type == PromotionType.QUANTITY_PROMOTION && Boolean.TRUE.equals(sent.getOtherItem())) {
			for (int other = 0; other <= 2; other++) {
				otherItem(n, m, other);
			}
		} else if (free) {
			for (int q : new int[] { n, n + m, 2 * (n + m) }) {
				freePieces(n, m, q);
			}
		} else {
			int first = n == null ? 1 : n;
			for (int q = Math.max(1, n == null ? 1 : n - 1); q <= (n == null ? 3 : n + 2); q++) {
				line(n, q, null);
			}
			Double extra = sent.getExtraDiscountPercentage();
			if (extra != null && extra > 0 && extra < 100) {
				line(n, first, extra);
			}
		}
	}

	/** Pieces of the item, a percentage or a fixed amount for the line, once the minimum is met; with the extra when given. */
	private void line(Integer n, int q, Double extra) {
		double gross = Quantities.lineAmount(PRICE, BigDecimal.valueOf(q));
		boolean reached = PromotionOffer.reachesQuantity(n, BigDecimal.valueOf(q));
		// 3.12.0, topic 4c: an amount per piece, on each piece of the line
		Double amount = this.amount != null && perPiece ? (Double) PromotionOffer.amountPerPiece(this.amount, BigDecimal.valueOf(q))
				: this.amount;
		double discount = reached ? LineDiscounts.money(gross, percentage, amount) : 0;
		if (extra != null) {
			double alone = discount;
			discount = LineDiscounts.money(gross, percentage == null ? null : PromotionExtra.totalPercentage(percentage, extra),
					amount == null ? null : PromotionExtra.totalAmount(amount, extra, gross));
			if (!(discount > alone)) {
				return; // the promotion takes the whole line: nothing left for the extra
			}
		}
		add(Kind.PIECES, q, null, gross, discount, 0, extra != null);
	}

	/** A progressive promotion: each piece at its step's percentage, the row's pieces at their prices. */
	private void progressive(int q) {
		double[] given = new double[q];
		List<Double> prices = new java.util.ArrayList<>();
		for (int piece = 1; piece <= q; piece++) {
			given[piece - 1] = steps.percentageOf(piece);
			prices.add(Quantities.roundAmount(PRICE - PromotionSteps.takesOff(PRICE, new double[] { given[piece - 1] })));
		}
		add(Kind.PIECES, q, null, q * PRICE, PromotionSteps.takesOff(PRICE, given), 0, false);
		rows.get(rows.size() - 1).setPiecePrices(prices);
	}

	/** Buy N, get M free of the same item. */
	private void freePieces(int n, int m, int q) {
		int free = PromotionOffer.freePieces(n, m, BigDecimal.valueOf(q));
		add(Kind.PIECES, q, null, q * PRICE, free * PRICE, free, false);
	}

	/** N pieces of the item with these pieces of the other one, which has the benefit. */
	private void otherItem(int n, Integer m, int other) {
		int entitled = PromotionOffer.entitled(n, n);
		int free = benefit == PromotionBenefitType.FREE_QUANTITY ? Math.min(other, PromotionOffer.freeUnits(entitled, m)) : 0;
		double discount = benefit == PromotionBenefitType.FREE_QUANTITY ? free * OTHER_PRICE
				: PromotionOffer.otherItemDiscount(Math.min(other, entitled), OTHER_PRICE, percentage, amount);
		add(Kind.OTHER_ITEM, n, other, n * PRICE + other * OTHER_PRICE, discount, free, false);
	}

	/**
	 * 3.12.0, a linked offer: free or at a percentage only. N pieces of A alone, then with one piece of B, then twice both; "A + B
	 * gives C free": A and B alone, then with one piece of C, then with two (one gift per ticket). By the ticket's amount: the
	 * amount alone, a little less with one piece of B (what is missing), the amount with one piece of B.
	 */
	private void linkedOffer(PromotionExampleRequestDTO sent, Integer n, boolean free) {
		boolean pair = Boolean.TRUE.equals(sent.getSecondCondition());
		Double reached = sent.getMinimumAmount();
		if (amount == null && !pair && reached != null && reached > 0 && !reached.isInfinite()) {
			fromAmount(reached, 0, 0);
			fromAmount(reached - Math.min(20, reached / 2), 1, 0);
			fromAmount(reached, 1, 1);
			return;
		}
		if (amount != null || pair && !free || !pair && n == null) {
			return;
		}
		if (pair) {
			answer.setSecondUnitPrice(SECOND_PRICE);
			linked(1, true, 0, 0);
			linked(1, true, 1, 1);
			linked(1, true, 2, 1);
		} else {
			linked(n, false, 0, 0);
			linked(n, false, 1, 1);
			linked(2 * n, false, 2, 2);
		}
	}

	/** The other articles of the ticket pay goods, with pieces of the gift's list, so many of them given. */
	private void fromAmount(double goods, int other, int given) {
		double off = percentage == null ? given * OTHER_PRICE : PromotionOffer.otherItemDiscount(given, OTHER_PRICE, percentage, null);
		add(Kind.LINKED, null, other, goods + other * OTHER_PRICE, off, percentage == null ? given : 0, false);
		Row row = rows.get(rows.size() - 1);
		row.setPiecePrices(new java.util.ArrayList<>(List.of(Quantities.roundAmount(goods))));
		row.setPieceParts(new java.util.ArrayList<>(List.of("TICKET")));
		if (other > 0) {
			row.getPiecePrices().add(Quantities.roundAmount(OTHER_PRICE - off));
			row.getPieceParts().add(PromotionPartRole.GIFT.name());
			row.setMissingAmount(given > 0 ? null : (Double) Quantities.roundAmount(Math.min(20, goods)));
		}
	}

	/** Pieces to buy (one of B with them when there are two lists) and pieces of the gift's list, so many of them given. */
	private void linked(int buy, boolean second, int other, int given) {
		double off = percentage == null ? given * OTHER_PRICE : PromotionOffer.otherItemDiscount(given, OTHER_PRICE, percentage, null);
		add(Kind.LINKED, buy, other, buy * PRICE + (second ? SECOND_PRICE : 0) + other * OTHER_PRICE, off, percentage == null ? given : 0, false);
		if (buy + other > MOST_LISTED) {
			return;
		}
		List<Double> prices = new java.util.ArrayList<>(java.util.Collections.nCopies(buy, PRICE));
		List<String> parts = new java.util.ArrayList<>(java.util.Collections.nCopies(buy, PromotionPartRole.BUY.name()));
		if (second) {
			prices.add(SECOND_PRICE);
			parts.add(PromotionPartRole.BUY_2.name());
		}
		for (int piece = 0; piece < other; piece++) {
			prices.add(piece < given ? Quantities.roundAmount(OTHER_PRICE - off / given) : OTHER_PRICE);
			parts.add(PromotionPartRole.GIFT.name());
		}
		Row row = rows.get(rows.size() - 1);
		row.setPiecePrices(prices);
		row.setPieceParts(parts);
	}

	/** Around the minimum amount; without one, three totals. */
	private void ticket(Double minimum) {
		boolean none = minimum == null || minimum <= 0;
		if (!none && (minimum.isNaN() || minimum.isInfinite())) {
			return;
		}
		double[] totals = none ? new double[] { 100, 200, 300 } : new double[] { minimum - 50, minimum, minimum + 100 };
		for (double total : totals) {
			if (total > 0) {
				double discount = PromotionOffer.reachesAmount(none ? null : minimum, total)
						? PromotionOffer.ticketDiscount(benefit, percentage, amount, total) : 0;
				add(Kind.TICKET, null, null, total, discount, 0, false);
			}
		}
	}

	/** Amounts to the millime, as the sale saves them. */
	private void add(Kind kind, Integer pieces, Integer otherPieces, double gross, double discount, int free,
			boolean withExtra) {
		double off = Quantities.roundAmount(discount);
		rows.add(new Row(kind, pieces, otherPieces, Quantities.roundAmount(gross), off, free,
				Quantities.roundAmount(gross - off), off > 0, withExtra, null, null, null));
	}

	/** A whole quantity of 1 or more; null: not typed yet, or no quantity at all (1.5, 0, -2). */
	private static Integer pieces(Double typed) {
		return typed != null && typed >= 1 && typed <= MOST_PIECES && typed == Math.rint(typed) ? (Integer) typed.intValue()
				: null;
	}

	private static <E extends Enum<E>> E read(Class<E> type, String name) {
		for (E value : type.getEnumConstants()) {
			if (name != null && value.name().equals(name.trim())) {
				return value;
			}
		}
		return null;
	}
}
