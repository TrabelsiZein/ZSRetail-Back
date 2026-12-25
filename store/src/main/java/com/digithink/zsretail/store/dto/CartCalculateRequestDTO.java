package com.digithink.zsretail.store.dto;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Request body for POST /cart-calculate
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CartCalculateRequestDTO {

	private Long customerId;

	/** Cart total TTC (including VAT, after all line-level discounts). */
	private Double cartTotal;

	/** 3.12.0: the fiscal stamp the till counted in cartTotal, in TND, 0 without one, taken when it was in force
	 * (TaxStampRule.ofTicket); null (a till of before): the present setting. */
	private Double taxStampAmount;

	private List<CartItemDTO> cartItems = new ArrayList<>();

	/**
	 * Promo codes currently entered by the cashier.
	 * CART-scoped promotions with requiresCode=true will only apply if their code is here.
	 */
	private List<String> appliedCodes = new ArrayList<>();

	/** 3.6.0, conventions step 2, part B2: the convention card of the ticket, as on POST /price-calculate. */
	private String conventionCardNumber;

	/** 3.10.0, promotions for loyalty members, B3: the ticket's loyalty member, as on POST /price-calculate. */
	private Long loyaltyMemberId;

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class CartItemDTO {
		private Long itemId;
		/** 2.2.1: up to 3 decimals when the store allows them (QuantityPolicy). */
		private BigDecimal quantity;
		private Double unitPrice;
		/**
		 * 3.12.0: the line has a discount typed by hand: no promotion, no free piece and no "buy A, get B" on it; it still counts as
		 * A. For the calculation only: at the sale the line's discount is checked as any manual one (TillRightsGuard). Left out by
		 * a till of before: false.
		 */
		private boolean manualDiscount;
		/**
		 * 3.12.0, for a linked offer by the ticket's amount: what the discount typed by hand takes off the line, in TND, VAT
		 * included (the line's discountAmount as the sale sends it, the percentage in money too), with manualDiscount. Read for
		 * that amount only: the line then counts for what the customer pays. Null with manualDiscount: the line counts for 0.
		 */
		private Double manualDiscountAmount;

		public CartItemDTO(Long itemId, BigDecimal quantity, Double unitPrice) {
			this(itemId, quantity, unitPrice, false);
		}

		public CartItemDTO(Long itemId, BigDecimal quantity, Double unitPrice, boolean manualDiscount) {
			this(itemId, quantity, unitPrice, manualDiscount, null);
		}
	}
}
