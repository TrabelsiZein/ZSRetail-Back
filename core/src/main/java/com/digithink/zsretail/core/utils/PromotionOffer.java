package com.digithink.zsretail.core.utils;

import java.math.BigDecimal;

import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;

/**
 * 3.11.0 (docs/modules/promotion.md, "The example of the form"): what a promotion's conditions give, as numbers only: the
 * engine's formulas (PromotionCalculationService, which calls them) shared with the example of the promotion form
 * (PromotionExample), so there is one of each. The discount of a line: LineDiscounts; its extra percentage: PromotionExtra.
 */
public final class PromotionOffer {

	private PromotionOffer() {
	}

	/**
	 * "Buy N, get M free" on the same item, repeated for each group of G = N + M pieces: of Q pieces, floor(Q / G) x M
	 * + min(M, max(0, (Q mod G) - N)) are free. 0 without N or M, and for a quantity not whole.
	 */
	public static int freePieces(Integer minimumQuantity, Integer freeQuantity, BigDecimal pieces) {
		int n = minimumQuantity != null ? minimumQuantity : 0;
		int m = freeQuantity != null ? freeQuantity : 0;
		if (n <= 0 || m <= 0 || pieces == null || pieces.signum() <= 0 || !Quantities.isWhole(pieces)) {
			return 0;
		}
		int q = pieces.intValue();
		int group = n + m;
		return q / group * m + Math.min(m, Math.max(0, q % group - n));
	}

	/**
	 * 3.12.0, topic 4c: a fixed amount taken on each piece, for a line that pays these pieces (a quantity not whole in
	 * proportion), to the millime: 5 on 3 pieces is 15. Not capped here: LineDiscounts.money takes at most what the line pays.
	 */
	public static double amountPerPiece(Double amount, BigDecimal paidPieces) {
		if (amount == null || paidPieces == null || paidPieces.signum() <= 0) {
			return 0.0;
		}
		return Quantities.roundAmount(BigDecimal.valueOf(amount).multiply(paidPieces).doubleValue());
	}

	/** "Buy N of A, benefit on B": the pieces of B that may have it, one for each N pieces of A. */
	public static int entitled(int minimumQuantity, int piecesBought) {
		return piecesBought / minimumQuantity;
	}

	/** The same with free pieces: M of B for each N of A; those in the cart are free, at most these. */
	public static int freeUnits(int entitled, Integer freeQuantity) {
		return entitled * (freeQuantity != null ? freeQuantity : 0);
	}

	/**
	 * The money off these pieces of B (VAT included): the percentage, or the fixed amount at most the price, on each. As the
	 * till puts it on the line of B (ItemSelection.vue, computeCrossDiscountAmount): the engine gives the pieces only.
	 */
	public static double otherItemDiscount(int units, double unitPrice, Double percentage, Double amount) {
		return units * LineDiscounts.money(unitPrice, percentage, amount);
	}

	/** A ticket discount's money off the ticket's total: its percentage, else its fixed amount at most the total. */
	public static double ticketDiscount(PromotionBenefitType benefit, Double percentage, Double amount, double total) {
		if (benefit == PromotionBenefitType.PERCENTAGE_DISCOUNT && percentage != null) {
			return total * percentage / 100.0;
		}
		if (benefit == PromotionBenefitType.FIXED_DISCOUNT && amount != null) {
			return Math.min(amount, total);
		}
		return 0.0;
	}

	/** "From N pieces": the whole quantity meets the minimum, or there is none. */
	public static boolean reachesQuantity(Integer minimumQuantity, BigDecimal quantity) {
		return minimumQuantity == null || quantity.compareTo(BigDecimal.valueOf(minimumQuantity)) >= 0;
	}

	/** The ticket's total meets the minimum amount, or there is none. */
	public static boolean reachesAmount(Double minimumAmount, Double total) {
		return minimumAmount == null || total != null && total >= minimumAmount;
	}
}
