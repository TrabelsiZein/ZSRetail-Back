package com.digithink.zsretail.core.service;

import java.util.ArrayList;
import java.util.List;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;

/**
 * 3.6.0, loyalty rules A and B (ZEN): which lines of a sale earn loyalty points, decided on the server from the saved
 * lines at the sale (LoyaltyService.earnPoints), never from the till, and written on each line that does not
 * ({@link SalesLine#getLoyaltyEligible()} false; an earning line stays null).
 * <ul>
 * <li>Rule A off ({@link LoyaltyProgram#getPromotionLinesEarnPoints()} false): a line whose discount source is
 * PROMOTION or SALES_DISCOUNT, a MANUAL line with a discount, and a convention line earn nothing (SALES_PRICE earns);
 * a ticket with a header discount (manual ticket discount, cart promotion, cart-level promo code, convention ticket
 * discount) earns nothing at all: every line is marked.</li>
 * <li>Rule B off ({@link LoyaltyProgram#getClearanceLinesEarnPoints()} false): a line of an item flagged clearance sold
 * below its public price earns nothing (what the till shows as a clearance price).</li>
 * </ul>
 * The fiscal stamp line is never marked and never counted in the goods.
 */
public final class LoyaltyEligibility {

	/** The fiscal stamp's item code (as ReturnHeaderService.TAX_STAMP_CODE). */
	static final String TAX_STAMP_CODE = "TAX_STAMP";

	private LoyaltyEligibility() {
	}

	/** Rule A: null or true is yes (every programme of before). */
	public static boolean promotionLinesEarn(LoyaltyProgram program) {
		return program == null || !Boolean.FALSE.equals(program.getPromotionLinesEarnPoints());
	}

	/** Rule B: null or true is yes (every programme of before). */
	public static boolean clearanceLinesEarn(LoyaltyProgram program) {
		return program == null || !Boolean.FALSE.equals(program.getClearanceLinesEarnPoints());
	}

	/** Both rules on: every line earns, the lines are not even read (the sale of before). */
	public static boolean everyLineEarns(LoyaltyProgram program) {
		return promotionLinesEarn(program) && clearanceLinesEarn(program);
	}

	/** A discount on the whole ticket (its header): a positive amount or percentage, whatever its source. */
	public static boolean ticketDiscounted(SalesHeader header) {
		return header != null && (positive(header.getDiscountAmount()) || positive(header.getDiscountPercentage()));
	}

	/** Rule A's line test: a promotion (an item-level code included), a sales discount, a manual discount, a convention line. */
	public static boolean discountedLine(SalesLine line) {
		if (line.getConventionId() != null) {
			return true;
		}
		String source = line.getDiscountSource();
		if ("PROMOTION".equals(source) || "SALES_DISCOUNT".equals(source)) {
			return true;
		}
		return "MANUAL".equals(source) && (positive(line.getDiscountAmount()) || positive(line.getDiscountPercentage()));
	}

	/** Rule B's line test: the item flagged clearance and the unit price sold (before VAT) below its public price. */
	public static boolean clearanceLine(SalesLine line) {
		return line.getUnitPrice() != null && clearancePrice(line.getItem(), line.getUnitPrice());
	}

	/**
	 * The item is soldé at this unit price (before VAT): flagged clearance and sold below its public price, the price the
	 * till strikes through. 3.10.0: also a promotion's soldé condition, at the item's own selling price.
	 */
	public static boolean clearancePrice(Item item, Double unitPrice) {
		return item != null && Boolean.TRUE.equals(item.getClearance()) && item.getPublicPrice() != null
				&& item.getPublicPrice() > (unitPrice == null ? 0.0 : unitPrice) + 0.0005;
	}

	public static boolean isTaxStamp(SalesLine line) {
		return line.getItem() != null && TAX_STAMP_CODE.equals(line.getItem().getItemCode());
	}

	/**
	 * Decides each line of the sale under the programme's rules and marks those that earn nothing (false); returns the
	 * marked lines (to save) and the goods TTC (stamp excluded) of all lines and of the earning ones.
	 */
	public static Result mark(LoyaltyProgram program, SalesHeader header, List<SalesLine> lines) {
		boolean promotionsEarn = promotionLinesEarn(program);
		boolean clearanceEarns = clearanceLinesEarn(program);
		boolean wholeTicket = !promotionsEarn && ticketDiscounted(header);
		Result result = new Result();
		for (SalesLine line : lines == null ? new ArrayList<SalesLine>() : lines) {
			if (line == null || isTaxStamp(line)) {
				continue;
			}
			double ttc = line.getLineTotalIncludingVat() != null ? line.getLineTotalIncludingVat() : 0.0;
			result.goods += ttc;
			boolean earns = !wholeTicket && (promotionsEarn || !discountedLine(line))
					&& (clearanceEarns || !clearanceLine(line));
			if (earns) {
				result.eligibleGoods += ttc;
			} else {
				line.setLoyaltyEligible(Boolean.FALSE);
				result.marked.add(line);
			}
		}
		return result;
	}

	private static boolean positive(Double value) {
		return value != null && value > 0.0;
	}

	/** What {@link #mark} found. */
	public static final class Result {
		private final List<SalesLine> marked = new ArrayList<>();
		private double goods;
		private double eligibleGoods;

		public List<SalesLine> marked() {
			return marked;
		}

		/**
		 * The share of the goods that earns: exactly 1 when no line is marked (the base of before), 0 when the goods are
		 * nothing and a line is marked.
		 */
		public double ratio() {
			if (marked.isEmpty()) {
				return 1.0;
			}
			if (goods <= 0.0) {
				return 0.0;
			}
			return Math.max(0.0, Math.min(1.0, eligibleGoods / goods));
		}
	}
}
