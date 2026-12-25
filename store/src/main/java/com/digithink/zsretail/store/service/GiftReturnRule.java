package com.digithink.zsretail.store.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.store.dto.ProcessReturnRequestDTO;

/**
 * 3.12.0, the linked offers (docs/modules/promotion.md, "Linked offers: the return"): on a ticket that holds a gift, the
 * return of any other line asks the till right RETURN_WITH_GIFT while a gift is not returned; the same for an exchange.
 * <ul>
 * <li>The gift of a ticket: a line whose promotion is a linked offer: the free line of a free gift, or the line at the offer's
 * percentage (the whole line, its other pieces too: it holds one amount).</li>
 * <li>Returned: every piece of it, by the returns of before and this one together.</li>
 * <li>A return of the gift alone, or with every gift of the ticket in it, asks nothing more than any return.</li>
 * </ul>
 */
final class GiftReturnRule {

	private GiftReturnRule() {
	}

	/** A line of the ticket: a gift or not, what is left of it after this return, whether this return gives some of it back. */
	static final class Line {
		final boolean gift;
		final boolean left;
		final boolean returning;

		Line(boolean gift, BigDecimal sold, BigDecimal returnedBefore, BigDecimal returningNow) {
			BigDecimal now = returningNow == null ? BigDecimal.ZERO : returningNow;
			this.gift = gift;
			this.returning = now.signum() > 0;
			this.left = nz(sold).subtract(nz(returnedBefore)).subtract(now).signum() > 0;
		}
	}

	/** Another line is given back while a gift is not. */
	static boolean asksRight(List<Line> ticket) {
		return ticket.stream().anyMatch(line -> line.gift && line.left) && ticket.stream().anyMatch(line -> !line.gift && line.returning);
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
			lines.add(new Line(Promotion.isLinked(line.getPromotion()), line.getQuantity(), returnedBefore.apply(line.getId()),
					now.get(line.getId())));
		}
		return asksRight(lines);
	}

	private static BigDecimal nz(BigDecimal value) {
		return value == null ? BigDecimal.ZERO : value;
	}
}
