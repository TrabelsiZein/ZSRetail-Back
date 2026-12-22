package com.digithink.zsretail.core.dto;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Result of pricing calculation Contains the final price, discount, and source
 * information
 */
@Data
@NoArgsConstructor
public class PricingResult {
	/**
	 * Final unit price to use (always HT - excluding VAT) If the original price was
	 * TTC, it has been converted to HT in PricingService
	 */
	private Double unitPrice;

	/**
	 * Whether the original price included VAT (true = was TTC, false = was HT) This
	 * is kept for reference/audit purposes. The unitPrice is always HT.
	 */
	private Boolean priceIncludesVat;

	/**
	 * Discount percentage from SalesDiscount or, 3.12.0, the item's own (item_discount), the higher of the two; null: none
	 */
	private Double discountPercentage;

	/**
	 * Source of the price: "ITEM", "SALES_PRICE", etc. (for debugging/audit)
	 */
	private String source;

	/** 3.12.0: the discount percentage is the item's own (item_discount), not the ERP's; a tie is the item's. */
	private boolean fromItemDiscount;

	public PricingResult(Double unitPrice, Boolean priceIncludesVat, Double discountPercentage, String source) {
		this.unitPrice = unitPrice;
		this.priceIncludesVat = priceIncludesVat;
		this.discountPercentage = discountPercentage;
		this.source = source;
	}
}
