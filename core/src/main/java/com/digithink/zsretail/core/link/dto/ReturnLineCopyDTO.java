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
	/**
	 * 3.7.0, exchange step 2, part 2b: the position of the returned ticket line in its ticket, as the ticket's copy numbers
	 * its lines (TicketLineCopyDTO.lineNo: 1, 2, 3... in the selling store's order), so the head office counts what is
	 * returned of each line. Sent only by a store taking part in the exchanges between stores (ForeignReturns on): absent
	 * otherwise, the copy's JSON and hash as before.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Integer originalLineNo;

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

	/**
	 * 3.7.0, sellers B6 (decision 8): the seller of the sold line (decision 5: a return line has none of its own), its
	 * code and its name as the store had them when the copy was sent; null without a seller (then not in the JSON: the
	 * copy's hash is the one of before).
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String sellerCode;

	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String sellerName;
}
