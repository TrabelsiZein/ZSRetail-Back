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
	/** Empty for a draft not finished. */
	private List<Row> rows = new ArrayList<>();

	public enum Kind {
		PIECES, OTHER_ITEM, TICKET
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
	}
}
