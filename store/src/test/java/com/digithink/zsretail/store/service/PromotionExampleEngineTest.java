package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.dto.PromotionExampleDTO.Row;
import com.digithink.zsretail.core.dto.PromotionExampleRequestDTO;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.service.PromotionExample;
import com.digithink.zsretail.core.utils.LineDiscounts;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.CrossProductAdjustmentDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;

/**
 * 3.11.0: each row of the promotion form's example (PromotionExample) gives the total of the engine for the same cart, the
 * same promotion saved, on articles at the example's prices (VAT included, 19 %).
 */
class PromotionExampleEngineTest {

	private static final PromotionBenefitType PERCENT = PromotionBenefitType.PERCENTAGE_DISCOUNT;
	private static final PromotionBenefitType FIXED = PromotionBenefitType.FIXED_DISCOUNT;
	private static final PromotionBenefitType FREE = PromotionBenefitType.FREE_QUANTITY;

	@Test
	@DisplayName("Simple and from N pieces, a percentage or a fixed amount, with and without an extra")
	void lines() throws Exception {
		for (Integer n : new Integer[] { null, 1, 2, 3, 12 }) {
			PromotionType type = n == null ? PromotionType.SIMPLE_DISCOUNT : PromotionType.QUANTITY_PROMOTION;
			for (double value : new double[] { 0.5, 15, 33.33, 50, 100 }) {
				for (Double extra : new Double[] { null, 12.5, 20.0 }) {
					same(type, PERCENT, value, n, null, null, false, extra);
					same(type, FIXED, value, n, null, null, false, extra);
					same(type, FIXED, value * 3, n, null, null, false, extra);
				}
			}
		}
	}

	@Test
	@DisplayName("N bought, M free")
	void freePieces() throws Exception {
		for (int n = 1; n <= 4; n++) {
			for (int m = 1; m <= 3; m++) {
				same(PromotionType.QUANTITY_PROMOTION, FREE, null, n, m, null, false, null);
			}
		}
	}

	@Test
	@DisplayName("The benefit on another item: the pieces the engine gives, the money the till takes off them")
	void otherItem() throws Exception {
		for (int n = 1; n <= 3; n++) {
			for (double value : new double[] { 10, 50, 80, 100 }) {
				same(PromotionType.QUANTITY_PROMOTION, PERCENT, value, n, null, null, true, null);
				same(PromotionType.QUANTITY_PROMOTION, FIXED, value, n, null, null, true, null);
			}
			for (int m = 1; m <= 3; m++) {
				same(PromotionType.QUANTITY_PROMOTION, FREE, null, n, m, null, true, null);
			}
		}
	}

	@Test
	@DisplayName("A ticket discount, with and without a minimum")
	void ticket() throws Exception {
		for (Double minimum : new Double[] { null, 30.0, 113.05, 500.0 }) {
			for (double value : new double[] { 5, 33.33, 150 }) {
				if (value <= 100) {
					same(PromotionType.CART_DISCOUNT, PERCENT, value, null, null, minimum, false, null);
				}
				same(PromotionType.CART_DISCOUNT, FIXED, value, null, null, minimum, false, null);
			}
		}
	}

	private static void same(PromotionType type, PromotionBenefitType benefit, Double value, Integer n, Integer m,
			Double minimumAmount, boolean otherItem, Double extra) throws Exception {
		PromotionExampleRequestDTO draft = new PromotionExampleRequestDTO();
		draft.setPromotionType(type.name());
		draft.setBenefitType(benefit.name());
		draft.setDiscountPercentage(benefit == PERCENT ? value : null);
		draft.setDiscountAmount(benefit == FIXED ? value : null);
		draft.setMinimumQuantity(n == null ? null : n.doubleValue());
		draft.setFreeQuantity(m == null ? null : m.doubleValue());
		draft.setMinimumAmount(minimumAmount);
		draft.setOtherItem(otherItem);
		draft.setExtraDiscountPercentage(extra);
		List<Row> rows = PromotionExample.of(draft).getRows();
		assertFalse(rows.isEmpty(), draft.toString());

		PromotionEngineFixture f = new PromotionEngineFixture();
		Item a = f.item(1, PromotionEngineFixture.family(1, "F"), PromotionExample.PRICE / 1.19);
		Item b = f.item(2, PromotionEngineFixture.family(2, "G"), PromotionExample.OTHER_PRICE / 1.19);
		Promotion p = f.promotion("P", type == PromotionType.CART_DISCOUNT ? PromotionScope.CART : PromotionScope.ITEM);
		p.setPromotionType(type);
		p.setBenefitType(benefit);
		p.setDiscountPercentage(draft.getDiscountPercentage());
		p.setDiscountAmount(draft.getDiscountAmount());
		p.setMinimumQuantity(n);
		p.setFreeQuantity(m);
		p.setMinimumAmount(minimumAmount);
		if (type != PromotionType.CART_DISCOUNT) {
			p.setItem(a);
			p.setGetItem(otherItem ? b : null);
		}
		for (Row row : rows) {
			p.setExtraDiscountPercentage(row.isWithExtra() ? extra : null); // the other rows: before the extra's first day
			p.setExtraStartDate(row.isWithExtra() ? LocalDate.now() : null);
			String what = draft + " " + row;
			switch (row.getKind()) {
				case PIECES: {
					PriceCalculateResponseDTO answer = f.engine.calculateItemPrice(1L, pieces(row.getPieces()), null, null);
					assertEquals(PromotionCalculationService.paidTtc(answer, a, pieces(row.getPieces())), row.getTotal(), 0.0005001,
							what);
					assertEquals(answer.getFreeQuantity() == null ? 0 : answer.getFreeQuantity(), row.getFreePieces(), what);
					assertEquals(answer.getPromotionId() != null, row.isReached(), what);
					assertEquals(row.isWithExtra() ? extra : null, answer.getPromotionExtraPercentage(), what);
					break;
				}
				case OTHER_ITEM: {
					List<CartItemDTO> cart = row.getOtherPieces() == 0
							? Arrays.asList(PromotionEngineFixture.line(1, row.getPieces(), a.getUnitPrice()))
							: Arrays.asList(PromotionEngineFixture.line(1, row.getPieces(), a.getUnitPrice()),
									PromotionEngineFixture.line(2, row.getOtherPieces(), b.getUnitPrice()));
					CartCalculateResponseDTO answer = f.engine.calculateCartPromotion(row.getGross(), cart, null);
					assertEquals(1, answer.getCrossProductAdjustments().size(), what);
					CrossProductAdjustmentDTO given = answer.getCrossProductAdjustments().get(0);
					int free = benefit == FREE ? given.getFreeByItemId().getOrDefault(2L, 0) : 0;
					int entitled = benefit == FREE ? 0 : given.getEntitledByItemId().getOrDefault(2L, 0);
					double off = free * PromotionExample.OTHER_PRICE + entitled * LineDiscounts.money(PromotionExample.OTHER_PRICE,
							given.getDiscountPercentage(), given.getDiscountAmount());
					assertEquals(row.getPieces() * PromotionExample.PRICE + row.getOtherPieces() * PromotionExample.OTHER_PRICE - off,
							row.getTotal(), 0.0005001, what);
					assertEquals(free, row.getFreePieces(), what);
					break;
				}
				default: {
					CartCalculateResponseDTO answer = f.engine.calculateCartPromotion(row.getGross(), null, null);
					assertEquals(answer.getFinalTotal(), row.getTotal(), 1e-9, what);
					assertEquals(answer.getCartDiscountAmount(), row.getDiscount(), 1e-9, what);
					assertEquals(answer.getPromotionId() != null, row.isReached(), what);
				}
			}
		}
	}

	private static BigDecimal pieces(int quantity) {
		return BigDecimal.valueOf(quantity);
	}
}
