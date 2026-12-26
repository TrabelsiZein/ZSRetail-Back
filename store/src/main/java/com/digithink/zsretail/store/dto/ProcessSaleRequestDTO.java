package com.digithink.zsretail.store.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonFormat;

import com.digithink.zsretail.core.utils.WholeQuantityDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import lombok.Data;

/**
 * DTO for processing a complete sale transaction
 */
@Data
public class ProcessSaleRequestDTO {
	
	private Double subtotal;
	private Double taxAmount;
	private Double discountAmount;
	private Double discountPercentage;
	private Double totalAmount;
	/**
	 * 3.12.0: the fiscal stamp the till counted in subtotal and totalAmount, in TND, 0 without one: the ticket keeps it when the
	 * setting changed meanwhile, so its lines add up to what the customer paid. An amount that was not in force in the last hours
	 * (TaxStampRule.ofTicket) is not taken. Null (a till of before): the present setting.
	 */
	private Double taxStampAmount;

	/** MANUAL | PROMOTION — null when no header discount. */
	private String discountSource;

	/** ID of the cart-level promotion applied (set when discountSource = PROMOTION). */
	private Long promotionId;
	private Double paidAmount;
	private Double changeAmount;
	private Long customerId;
	private String notes;

	/** Loyalty member card holder attached to this sale (independent from customerId) */
	private Long loyaltyMemberId;

	/** Points the loyalty member wants to redeem on this sale (0 = no redemption) */
	private Integer loyaltyPointsToRedeem = 0;

	/** Table number (set when table management is enabled, null otherwise) */
	private Integer tableNumber;

	/**
	 * Step D (3.1.0): the grant token of a badge scan for the header's manual discount (APPLY_TOTAL_DISCOUNT), when the
	 * logged user's role does not hold the right; null otherwise (TillRightsGuard).
	 */
	private String tillGrant;

	/**
	 * 3.4.0, event log step 2: the cart's UUID, made by the till at the cart's first line (sent from step 5), kept on the
	 * events of the sale and of the pending ticket; optional, null from an older till.
	 */
	private String cartId;

	/**
	 * 3.6.0, conventions step 2, part B3: the convention card shown at the till (trimmed and upper-cased by the server).
	 * Checked at the save (ConventionSaleCheck); ignored while the module is off. A held ticket paid or saved again
	 * sends it again, as its lines.
	 */
	private String conventionCardNumber;

	/**
	 * 3.6.0, conventions limits L3: what was left of the card's amount per month when the till priced the ticket (the
	 * cart pass's conventionLimit.remaining); told back in a 409 (remainingWhenPriced), never a reason for one. Null:
	 * no amount limit, or a till of before.
	 */
	private Double conventionRemaining;

	/**
	 * 3.12.0: the promo codes typed at the till, those that won nothing included: a code changes the public price a member
	 * price is worked out from, so the server's price check needs them all (MemberSaleCheck). The price engine checks each
	 * one itself (it exists, its dates, its rules). Null: a till of before, the codes of the promotions carried only. A hold
	 * keeps them with its ticket (SalesHeader.appliedCodes), whatever they win.
	 */
	private List<String> appliedCodes;

	private List<SaleLineDTO> lines;
	private List<PaymentDTO> payments;
	
	@Data
	public static class SaleLineDTO {
		private Long itemId;
		/** 2.2.1: up to 3 decimals when the store allows them (QuantityPolicy). */
		private BigDecimal quantity;
		private Double unitPrice;
		private Double lineTotal;
		private Double discountPercentage;
		private Double discountAmount;
		private Double vatAmount;
		private Integer vatPercent;
		private Double unitPriceIncludingVat;
		private Double lineTotalIncludingVat;

		/** MANUAL | SALES_PRICE | SALES_DISCOUNT | PROMOTION — null when no discount. */
		private String discountSource;

		/** ID of the promotion applied on this line (set when discountSource = PROMOTION). */
		private Long promotionId;

		/** Number of free units granted by a FREE_QUANTITY promotion. When > 0, backend creates a second line. */
		@JsonDeserialize(using = WholeQuantityDeserializer.class) // 2.2.1: whole only, 1.5 refused (400)
		private Integer freeQuantity;

		/**
		 * 3.12.0: the promotion that gives the free pieces (the price answer's freePromotionId), kept on the free line: a "buy A,
		 * get B" may give them on a line that has a promotion of its own (promotionId). Null (a till not updated): promotionId.
		 */
		private Long freePromotionId;

		/** The promotion of the free line. */
		public Long promotionOfFreeLine() {
			return freePromotionId != null ? freePromotionId : promotionId;
		}

		/** RFID: the tags of the pieces of this line read at the POS (none: empty or null); the paid pieces only. */
		private List<String> epcs;

		/**
		 * Step D (3.1.0): the grant token of a badge scan for this line's manual discount (APPLY_LINE_DISCOUNT), when
		 * the logged user's role does not hold the right; null otherwise (TillRightsGuard).
		 */
		private String tillGrant;

		/**
		 * 3.6.0, conventions limits L3: what this line counts toward the card's amount per month (TTC), as the cart pass
		 * answered it (lineResults' conventionAmount). Sent by the till for a card whose convention has a limit, on each
		 * line that counts; null otherwise (the save then counts the line itself, as L1). Between 0 and the line's TTC.
		 */
		private Double conventionAmount;

		/**
		 * 3.7.0, sellers B4: the seller of this line (GET /sellers/till's id), null for none. Ignored when the module is
		 * off; an id no seller has: 400 SELLER_UNKNOWN; SELLER_MODE MANDATORY: a line without one is refused at payment
		 * (409 SELLER_REQUIRED), never at a hold. Its free line (FREE_QUANTITY) takes the same seller.
		 */
		private Long sellerId;

		/**
		 * 3.11.0 (ZEN, "Remise supplémentaire"): the extra percentage the price answer gave with the line's promotion
		 * (promotionExtraPercentage), sent back as it is; null for none. Information only: it is already in this line's
		 * discount and is never applied again. The save keeps it with what it took when the two parts add up to the line's
		 * discount, else keeps nothing and says so in the log: a sale is never refused for it.
		 */
		private Double promotionExtraPercentage;

		/**
		 * 3.12.0, never read from nor written to the request: the convention whose price the other pieces of a line with a gift at a
		 * percentage have, as the save's own price check found it (MemberSaleCheck; a "buy A, get B": ConventionSaleCheck). Its
		 * promotion is the offer, a public one: the line is kept under this convention, and counts for the card's limit, as the
		 * price call counted it.
		 */
		@com.fasterxml.jackson.annotation.JsonIgnore
		private Long giftLineConventionId;
	}
	
	@Data
	public static class PaymentDTO {
		private Long paymentMethodId;
		private Double amount;
		private String reference;
		private String notes;
		private String titleNumber;
		@JsonFormat(pattern = "yyyy-MM-dd")
		private LocalDate dueDate;
		private String drawerName;
		private String issuingBank;
		/**
		 * 3.2.0, step 4: a scanned-tickets method: its barcodes in scan order (the amount is not sent, or ignored: the
		 * server reads and counts each ticket, one payment each).
		 */
		private java.util.List<String> barcodes;
	}
}

