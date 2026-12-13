package com.digithink.zsretail.core.link.dto;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Copy of a store ticket (task 2.2), sent by the store to POST /ho/sales/tickets. References travel as business codes
 * plus a readable name, never a database id: the head office does not have the store's items, customers, users or
 * sessions. No store code: the head office takes the authenticated store.
 */
@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class TicketCopyDTO {

	private String salesNumber;

	private LocalDateTime salesDate;

	private LocalDateTime completedDate;

	/** TransactionStatus name: COMPLETED, or the status after a later change. */
	private String status;

	private Double subtotal;

	private Double taxAmount;

	private Double discountAmount;

	private Double discountPercentage;

	private Double totalAmount;

	private Double paidAmount;

	private Double changeAmount;

	/** Origin of the header discount: MANUAL or PROMOTION; null when none. */
	private String discountSource;

	/** Cart-level promotion of the header discount. */
	private String promotionCode;

	private String promotionName;

	private String customerCode;

	private String customerName;

	/** Username of the user who made the sale. */
	private String cashierLogin;

	private String cashierName;

	private String sessionNumber;

	private String loyaltyCardNumber;

	private String loyaltyMemberName;

	private Integer loyaltyPointsEarned;

	private Integer loyaltyPointsRedeemed;

	private Double loyaltyDeductionAmount;

	private Boolean invoiced;

	private String invoiceNumber;

	private Integer tableNumber;

	private String notes;

	// 3.6.0, conventions step 6, U1 (docs/modules/conventions.md, "The copies up"): the ticket's convention card, by
	// code and number (never an id), and what the ticket counts toward the card's limits. Only in the JSON when set: a
	// ticket without a card travels exactly as before (same JSON, same copy hash); an older head office ignores them.

	/** The code of the card's convention. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String conventionCode;

	/** The card's number. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String conventionCardNumber;

	/**
	 * The card's use (sales_header.convention_use): true, this ticket is a use; false, a benefit that is not a use
	 * (another part of its split table holds it, or a full return gave it back); null, no benefit.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Boolean conventionUse;

	/** The sum of the lines' conventionAmount, unrounded (the head office counts without the lines, rounding once). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double conventionAmount;

	// 3.6.0, conventions step 5, part B2 (docs/modules/conventions.md, "The Relevé at the head office"): the Relevé's
	// figures of the ticket as sold, computed by the store (ConventionFigures, the one rule), to the millime. Only on a
	// ticket with a benefit (conventionUse set): every other copy keeps its JSON and its hash; an older store sends none
	// (the head office then keeps them empty).

	/** The counted lines at the public price (quantity x unit price TTC), to the millime. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double conventionPublicAmount;

	/** The counted lines as paid (their TTC x the ticket's discount factor), to the millime. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double conventionPaidAmount;

	/** In the store's line order. */
	/**
	 * 3.7.0, exchange part 1d: on an exchange's new ticket, the number of the return it was sold against (the credit);
	 * absent on every other ticket (its JSON and hash as before; an older head office ignores it).
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String exchangeReturnNumber;

	/**
	 * 3.7.0, exchange part 2e: the goods money the member's points were earned on (sales_header.loyalty_earn_base, 3.6.0),
	 * so that another store giving the ticket back takes back exactly what was given; absent when null (a ticket without a
	 * member, or of before 3.6.0: its JSON and hash as before).
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double loyaltyEarnBase;

	private List<TicketLineCopyDTO> lines = new ArrayList<>();

	private List<PaymentCopyDTO> payments = new ArrayList<>();
}
