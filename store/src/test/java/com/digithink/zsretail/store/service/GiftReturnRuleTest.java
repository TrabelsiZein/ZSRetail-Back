package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.util.Arrays;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;

/** 3.12.0, the linked offers: which return asks RETURN_WITH_GIFT, line by line (docs/modules/badge-permissions.md). */
class GiftReturnRuleTest {

	private static final Promotion HALF = linked(PromotionBenefitType.PERCENTAGE_DISCOUNT), FREE = linked(PromotionBenefitType.FREE_QUANTITY),
			OTHER = new Promotion();

	private static Promotion linked(PromotionBenefitType benefit) {
		Promotion p = new Promotion();
		p.setPromotionType(PromotionType.LINKED_OFFER);
		p.setScope(PromotionScope.LINKED);
		p.setBenefitType(benefit);
		return p;
	}

	/** A line of the ticket: its promotion, the pieces sold, given back before, given back now. */
	private static GiftReturnRule.Line line(Promotion p, int sold, int before, int now) {
		return new GiftReturnRule.Line(p, BigDecimal.valueOf(sold), BigDecimal.valueOf(before), now == 0 ? null : BigDecimal.valueOf(now));
	}

	private static void asks(boolean expected, GiftReturnRule.Line... ticket) {
		assertEquals(expected, GiftReturnRule.asksRight(Arrays.asList(ticket)));
	}

	@Test
	@DisplayName("A line with a gift at a percentage: a part of it asks, the whole of it or what is left of it does not")
	void percentage() {
		asks(true, line(HALF, 3, 0, 2));
		asks(true, line(HALF, 3, 0, 1));
		asks(true, line(HALF, 3, 1, 1));
		asks(false, line(HALF, 3, 0, 3));
		asks(false, line(HALF, 3, 1, 2));
		asks(false, line(HALF, 1, 0, 1));
		asks(true, line(null, 2, 0, 1), line(HALF, 3, 0, 0));
		asks(true, line(null, 2, 0, 2), line(HALF, 3, 0, 2));
		asks(false, line(null, 2, 0, 1), line(HALF, 3, 0, 3));
		asks(false, line(null, 2, 0, 1), line(HALF, 3, 3, 0));
	}

	@Test
	@DisplayName("A free gift, on its own free line: any other line asks while a free piece is kept; the free pieces alone do not")
	void free() {
		asks(true, line(null, 2, 0, 1), line(FREE, 1, 0, 0));
		asks(true, line(OTHER, 2, 0, 2), line(FREE, 2, 0, 1));
		asks(false, line(null, 2, 0, 1), line(FREE, 1, 0, 1));
		asks(false, line(null, 2, 0, 0), line(FREE, 2, 0, 1));
		asks(false, line(null, 2, 0, 1), line(OTHER, 3, 0, 1));
	}
}
