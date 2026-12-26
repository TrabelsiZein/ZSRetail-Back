package com.digithink.zsretail.store.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.store.dto.ProcessReturnRequestDTO;

/**
 * 3.12.0, the linked offers (docs/modules/promotion.md, "Linked offers: the return"): on a ticket that holds a gift, the
 * return of any other line asks the till right RETURN_WITH_GIFT while a gift is not returned; the same for an exchange. So does a
 * part of a line that holds a gift at a percentage: the piece kept may be the reduced one (3 x 60, one at -50 %, pay 150: 2 given
 * back).
 * <ul>
 * <li>The gift of a ticket: a line whose promotion is a linked offer: the free line of a free gift, or the line at the offer's
 * percentage (the whole line, its other pieces too: it holds one amount).</li>
 * <li>Returned: every piece of it, by the returns of before and this one together.</li>
 * <li>A return of the gift alone, every piece of its line, or with every gift of the ticket in it, asks nothing more than any
 * return. Nor does one of the free pieces of a free line: it pays nothing.</li>
 * </ul>
 */
final class GiftReturnRule {

	private GiftReturnRule() {
	}

	/** A line of the ticket: a gift or not, what is left of it after this return, whether this return gives some of it back. */
	static final class Line {
		final boolean gift;
		/** The gift is at a percentage: the line holds it beside pieces at their own price. */
		final boolean atPercentage;
		final boolean left;
		final boolean returning;

		/** promotion: the line's, null without one (or not known here). */
		Line(Promotion promotion, BigDecimal sold, BigDecimal returnedBefore, BigDecimal returningNow) {
			BigDecimal now = returningNow == null ? BigDecimal.ZERO : returningNow;
			this.gift = Promotion.isLinked(promotion);
			this.atPercentage = gift && promotion.getBenefitType() != PromotionBenefitType.FREE_QUANTITY;
			this.returning = now.signum() > 0;
			this.left = nz(sold).subtract(nz(returnedBefore)).subtract(now).signum() > 0;
		}
	}

	/** Another line is given back while a gift is not, or a part of the line of a gift at a percentage. */
	static boolean asksRight(List<Line> ticket) {
		boolean partOfReducedLine = ticket.stream().anyMatch(line -> line.atPercentage && line.returning && line.left);
		boolean giftKept = ticket.stream().anyMatch(line -> line.gift && line.left);
		return partOfReducedLine || giftKept && ticket.stream().anyMatch(line -> !line.gift && line.returning);
	}

	/** A ticket of this store: its lines, what was returned of each before, the lines this return asks for. */
	static boolean asksRight(List<SalesLine> ticket, Function<Long, BigDecimal> returnedBefore,
			List<ProcessReturnRequestDTO.ReturnLineDTO> asked) {
		if (ticket.stream().noneMatch(line -> line.getPromotion() != null)) {
			return false; // no promotion on the ticket: nothing read
		}
		Map<Long, BigDecimal> now = new HashMap<>();
		if (asked != null) {
			for (ProcessReturnRequestDTO.ReturnLineDTO one : asked) {
				if (one != null && one.getSalesLineId() != null && one.getQuantity() != null && one.getQuantity().signum() > 0) {
					now.merge(one.getSalesLineId(), one.getQuantity(), BigDecimal::add);
				}
			}
		}
		List<Line> lines = new ArrayList<>();
		for (SalesLine line : ticket) {
			lines.add(new Line(line.getPromotion(), line.getQuantity(), returnedBefore.apply(line.getId()),
					now.get(line.getId())));
		}
		return asksRight(lines);
	}

	private static BigDecimal nz(BigDecimal value) {
		return value == null ? BigDecimal.ZERO : value;
	}
}
