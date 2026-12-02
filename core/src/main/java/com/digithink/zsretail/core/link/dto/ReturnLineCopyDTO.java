package com.digithink.zsretail.core.link.dto;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Data;
import lombok.NoArgsConstructor;

/** One line of a {@link ReturnCopyDTO} (task 2.2). */
@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ReturnLineCopyDTO {

	/** 1, 2, 3... in the store's line order. */
	private Integer lineNo;

	private String itemCode;

	private String itemName;

	/** 2.2.2: up to 3 decimals, written without trailing zeros (2, 0.2), so a whole return keeps the copy hash of 2.2.1. */
	private BigDecimal quantity;

	/** Excluding VAT. */
	private Double unitPrice;

	private Double unitPriceIncludingVat;

	/** Excluding VAT. */
	private Double lineTotal;

	private Double lineTotalIncludingVat;

	private String notes;

	/**
	 * 3.6.0, conventions step 6, U1: the share of the original line's conventionAmount this line gives back (that amount
	 * times the quantity returned over the quantity sold), unrounded; null when the original line did not count.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double conventionAmount;
}
