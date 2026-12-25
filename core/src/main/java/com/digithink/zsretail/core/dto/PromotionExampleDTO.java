package com.digithink.zsretail.core.dto;

import java.util.ArrayList;
import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.11.0: the example of the promotion form (PromotionExample): what the offer gives on a few carts, in codes and numbers
 * only, amounts VAT included to the millime. The front writes the text.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PromotionExampleDTO {

	/** The sample price of a piece of the promotion's item, and of the other item. */
	private double unitPrice;
	private double otherUnitPrice;
	/** 3.12.0, "A + B gives C free": the sample price of a piece of B; not written for any other offer. */
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private Double secondUnitPrice;
	/** Empty for a draft not finished. */
	private List<Row> rows = new ArrayList<>();

	public enum Kind {
		PIECES, OTHER_ITEM, TICKET,
		/** 3.12.0, a linked offer: pieces of the articles to buy (pieces; null by the ticket's amount) and of the gift's (otherPieces). */
		LINKED
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Row {
		private Kind kind;
		/** The pieces of the promotion's item; null for a ticket. */
		private Integer pieces;
		/** The pieces of the other item, OTHER_ITEM only. */
		private Integer otherPieces;
		/** Every piece at its price, the free ones too; for a ticket, its total before the discount. */
		private double gross;
		/** All that is taken off, the value of the free pieces too: gross - discount = total. */
		private double discount;
		/** The pieces given free (of the other item for OTHER_ITEM). */
		private int freePieces;
		private double total;
		/** The offer takes something off this cart. */
		private boolean reached;
		/** The total holds the promotion's extra percentage too. */
		private boolean withExtra;
		/**
		 * 3.12.0, a progressive promotion and a linked offer: what each piece pays, the 1st piece first ("100 + 90 + 70 + 60");
		 * not written for any other row, nor for a linked offer from too many pieces (PromotionExample.MOST_LISTED).
		 */
		@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
		private java.util.List<Double> piecePrices;
		/**
		 * 3.12.0, a linked offer: the part of each piece of piecePrices (BUY, BUY_2, GIFT), at the same place; TICKET: the rest of
		 * the ticket in one amount, for an offer by the ticket's amount.
		 */
		@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
		private java.util.List<String> pieceParts;
		/** 3.12.0, an offer by the ticket's amount, not reached: what is missing. */
		@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
		private Double missingAmount;
	}
}
