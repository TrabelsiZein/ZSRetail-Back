package com.digithink.zsretail.core.link.dto;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Data;
import lombok.NoArgsConstructor;

/** One line of a {@link TicketCopyDTO} (task 2.2). Amounts as stored by the store. */
@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class TicketLineCopyDTO {

	/** 1, 2, 3... in the store's line order. */
	private Integer lineNo;

	private String itemCode;

	/** Item name at the store when the copy is sent. */
	private String itemName;

	/** 2.2.1: up to 3 decimals, written without trailing zeros (2, 0.2); a 2.2.0 head office reads 0.2 as 0. */
	private BigDecimal quantity;

	/** Excluding VAT. */
	private Double unitPrice;

	private Double unitPriceIncludingVat;

	private Integer vatPercent;

	private Double vatAmount;

	private Double discountPercentage;

	private Double discountAmount;

	/** MANUAL, SALES_PRICE, SALES_DISCOUNT or PROMOTION; null when no discount. */
	private String discountSource;

	private String promotionCode;

	/** 3.13.0: the promotion's name at the store when the copy is sent; only in the JSON when set (none without a promotion). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String promotionName;

	/** Excluding VAT. */
	private Double lineTotal;

	private Double lineTotalIncludingVat;

	/**
	 * 3.6.0, conventions step 6, U1: what the line counts toward its card's amount per month, TTC after the ticket
	 * discount (sales_line.convention_amount). Not null = the line counts. Only in the JSON when set.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double conventionAmount;

	/**
	 * 3.7.0, sellers B6 (decision 8): the line's seller, its code and its name as the store had them when the copy
	 * was sent; null without a seller (then not in the JSON: the copy's hash is the one of before).
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String sellerCode;

	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String sellerName;

	/**
	 * 3.7.0, exchange part 2e: false on a line that earned no loyalty points (sales_line.loyalty_eligible, rules A and B
	 * of 3.6.0); absent on a line that earned (null: the JSON and hash of before).
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Boolean loyaltyEligible;

	/**
	 * 3.11.0 (ZEN, "Remise supplémentaire"): the extra percentage of the line's promotion and what it took, VAT included
	 * (sales_line.promotion_extra_percentage, promotion_extra_amount), already in discountAmount; both null without one
	 * (then not in the JSON: the copy's hash is the one of before, nothing is sent again).
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double promotionExtraPercentage;

	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double promotionExtraAmount;
}
