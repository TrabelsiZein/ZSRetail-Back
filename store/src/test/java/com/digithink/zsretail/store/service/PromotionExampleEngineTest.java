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
import com.digithink.zsretail.core.model.enumeration.PromotionPartLevel;
import com.digithink.zsretail.core.model.enumeration.PromotionPartRole;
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

	@Test
	@DisplayName("3.12.0, a linked offer: the engine's total and the price of each piece, free, at a percentage, \"A + B gives C free\"")
	void linked() throws Exception {
		for (int n = 1; n <= 4; n++) {
			sameLinked(n, null, false);
			for (double percentage : new double[] { 10, 33.33, 50, 99.99, 100 }) {
				sameLinked(n, percentage, false);
			}
		}
		sameLinked(1, null, true);
	}

	@Test
	@DisplayName("3.12.0, a linked offer by the ticket's amount: the engine's total, gift and missing amount")
	void linkedByAmount() throws Exception {
		for (double amount : new double[] { 30, 40, 99.95, 200 }) {
			for (Double percentage : new Double[] { null, 50.0, 33.33 }) {
				PromotionExampleRequestDTO draft = new PromotionExampleRequestDTO();
				draft.setPromotionType(PromotionType.LINKED_OFFER.name());
				draft.setBenefitType((percentage == null ? FREE : PERCENT).name());
				draft.setDiscountPercentage(percentage);
				draft.setMinimumAmount(amount);
				for (Row row : PromotionExample.of(draft).getRows()) {
					PromotionEngineFixture f = new PromotionEngineFixture();
					f.item(1, null, row.getPiecePrices().get(0) / 1.19);
					f.item(2, null, PromotionExample.OTHER_PRICE / 1.19);
					Promotion p = f.linked("L", 1, percentage);
					p.setMinimumAmount(amount);
					f.part(p, PromotionPartRole.GIFT, PromotionPartLevel.ITEM, "I2");
					List<CartItemDTO> cart = new java.util.ArrayList<>(List.of(PromotionEngineFixture.line(1, 1, f.items.get(1L).getUnitPrice())));
					if (row.getOtherPieces() > 0) {
						cart.add(PromotionEngineFixture.line(2, 1, f.items.get(2L).getUnitPrice()));
					}
					CartCalculateResponseDTO answer = f.engine.calculateCartPromotion(row.getGross(), cart, null, null);
					String what = draft + " " + row;
					assertEquals(row.getTotal(), f.paid(answer, cart.toArray(new CartItemDTO[0])), 0.0005001, what);
					assertEquals(row.isReached() ? 1 : 0, answer.getLinkedOffers().get(0).getGiven(), what);
					assertEquals(row.getMissingAmount(), answer.getLinkedOffers().get(0).getMissingAmount(), what);
				}
			}
		}
	}

	private static void sameLinked(int n, Double percentage, boolean pair) throws Exception {
		PromotionExampleRequestDTO draft = new PromotionExampleRequestDTO();
		draft.setPromotionType(PromotionType.LINKED_OFFER.name());
		draft.setBenefitType((percentage == null ? FREE : PERCENT).name());
		draft.setDiscountPercentage(percentage);
		draft.setMinimumQuantity((double) n);
		draft.setSecondCondition(pair);
		List<Row> rows = PromotionExample.of(draft).getRows();
		assertEquals(3, rows.size(), draft.toString());
		PromotionEngineFixture f = new PromotionEngineFixture();
		double[] prices = { PromotionExample.PRICE, PromotionExample.OTHER_PRICE, PromotionExample.SECOND_PRICE };
		for (int id = 1; id <= 3; id++) {
			f.item(id, PromotionEngineFixture.family(id, "F" + id), prices[id - 1] / 1.19);
		}
		Promotion p = f.linked("L", n, percentage);
		f.part(p, PromotionPartRole.BUY, PromotionPartLevel.ITEM_FAMILY, "F1");
		f.part(p, PromotionPartRole.GIFT, PromotionPartLevel.ITEM_FAMILY, "F2");
		if (pair) {
			f.part(p, PromotionPartRole.BUY_2, PromotionPartLevel.ITEM_FAMILY, "F3");
		}
		for (Row row : rows) {
			String what = draft + " " + row;
			List<CartItemDTO> cart = new java.util.ArrayList<>();
			for (int piece = 0; piece < row.getPiecePrices().size(); piece++) { // each piece on its line
				int id = "BUY".equals(row.getPieceParts().get(piece)) ? 1 : "GIFT".equals(row.getPieceParts().get(piece)) ? 2 : 3;
				cart.add(PromotionEngineFixture.line(id, 1, prices[id - 1] / 1.19));
			}
			CartCalculateResponseDTO answer = f.engine.calculateCartPromotion(row.getGross(), cart, null, null);
			int free = 0;
			double total = 0;
			for (int piece = 0; piece < cart.size(); piece++) {
				PriceCalculateResponseDTO line = answer.getLineResults().get(piece);
				double paid = PromotionCalculationService.paidTtc(line, f.items.get(cart.get(piece).getItemId()), BigDecimal.ONE);
				assertEquals(row.getPiecePrices().get(piece), paid, 0.0005001, what);
				free += line.getFreeQuantity() == null ? 0 : line.getFreeQuantity();
				total += paid;
			}
			assertEquals(row.getTotal(), total, 0.0010001, what);
			assertEquals(row.getFreePieces(), free, what);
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
					CartCalculateResponseDTO answer = f.engine.calculateCartPromotion(row.getGross(), cart, null, null);
					assertEquals(1, answer.getCrossProductAdjustments().size(), what);
					// 3.12.0, step 5: the benefit is in B's own answer
					PriceCalculateResponseDTO given = row.getOtherPieces() == 0 ? null : answer.getLineResults().get(1);
					int free = given == null || given.getFreeQuantity() == null ? 0 : given.getFreeQuantity();
					double other = given == null ? 0 : PromotionCalculationService.paidTtc(given, b, pieces(row.getOtherPieces()));
					assertEquals(row.getPieces() * PromotionExample.PRICE + other, row.getTotal(), 0.0005001, what);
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
