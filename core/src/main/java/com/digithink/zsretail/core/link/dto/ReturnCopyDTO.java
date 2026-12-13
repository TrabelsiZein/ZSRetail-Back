package com.digithink.zsretail.core.link.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Copy of a store return (task 2.2), sent to POST /ho/sales/returns. Business codes, never a database id; no store
 * code (the authenticated store). The voucher fields are those written when the return is made; its later use is not
 * part of the copy.
 */
@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ReturnCopyDTO {

	private String returnNumber;

	private LocalDateTime returnDate;

	/** TransactionStatus name (COMPLETED). */
	private String status;

	/** SIMPLE_RETURN or RETURN_VOUCHER. */
	private String returnType;

	/** Sales number of the returned ticket. */
	private String originalSalesNumber;
	/**
	 * 3.7.0, exchange step 2, part 2b: the code of the store that sold the returned ticket, only on the return of another
	 * store's ticket (exchange between stores, part 2c); absent on a return of the store's own ticket (its JSON and hash
	 * as before; an older head office ignores it).
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String originalStoreCode;

	private Double totalReturnAmount;

	private Double discountPercentage;

	private String cashierLogin;

	private String cashierName;

	private String sessionNumber;

	private String voucherNumber;

	private Double voucherAmount;

	private LocalDate voucherExpiryDate;

	/**
	 * 3.7.0, exchange part 1d: on an exchange's return, the number of the new ticket, and the credit the customer gave
	 * up (when there is one); absent on every other return (its JSON and hash as before; an older head office ignores
	 * them).
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String exchangeSalesNumber;

	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double voucherForfeitedAmount;

	/**
	 * 3.7.0, exchange step 3, part 3c: what is used of the return's voucher at the store now, for the head office's
	 * voucher registry. Only while the store takes part in the vouchers between stores, on a return with a voucher (0 when
	 * nothing is used yet); absent otherwise (the JSON and hash of before; an older head office ignores it). The head office
	 * keeps the amount it has when the field is absent.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double voucherUsedAmount;

	private String notes;

	// 3.6.0, conventions step 6, U1: the return of a ticket with a convention card: the card by code and number, the
	// original ticket's completed date (its month gets the amount back) and the amount given back. Only in the JSON when
	// set: a return of a ticket without a card travels exactly as before.

	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String conventionCode;

	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String conventionCardNumber;

	/** The original ticket's completedDate: its calendar month gets the amount back. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private LocalDateTime originalCompletedDate;

	/** The sum of the lines' conventionAmount, unrounded; null when no returned line counted. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double conventionAmount;

	// 3.6.0, conventions step 5, part B2: what this return took back of the Relevé's figures of its ticket (ConventionFigures:
	// its share of the counted lines, the cumulative difference to the millime, so a full return nets the ticket to 0).
	// Fixed once the return is made (a later return never changes it). Only when it took back a counted line.

	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double conventionPublicAmount;

	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double conventionPaidAmount;

	// 3.7.0, exchange part 2e: the loyalty points this return removed (REVERSED) and gave back (ADJUSTED: points converted
	// on the ticket), so the head office knows at once what the returns of a ticket already took, whatever store made
	// them. Only while the store takes part in the exchanges between stores, on the return of a ticket with a loyalty card
	// (0 when it took nothing); absent otherwise (the JSON and hash of before).

	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Integer loyaltyPointsReversed;

	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Integer loyaltyPointsGivenBack;

	private List<ReturnLineCopyDTO> lines = new ArrayList<>();
}
