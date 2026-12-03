package com.digithink.zsretail.core.convention.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.6.0, conventions step 5 (docs/modules/conventions.md, "The Relevé"): a ticket behind a statement row (or an overrun
 * row, step 5's page): its own figures (the counted lines as sold), its returns (each what it took back of them), and
 * the net. {@code use}: the ticket's convention_use (true the card's use; false a use given back by a full return, or
 * a later part of a split table). {@code returnedInFull}: every counted line returned ("rendu"). Money TTC, to the
 * millime. The store fields only at a head office (part B3). Fields only when set.
 */
@Data
@NoArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ConventionStatementTicketDTO {

	/** Part B4, the Excel file's tickets only: the card (whole) and its holder. */
	private String cardNumber;
	private String holderName;
	private Long storeId;
	private String storeCode;
	private String storeName;
	private String salesNumber;
	private LocalDateTime completedDate;
	private String status;
	private String cashier;
	private Boolean use;
	private boolean returnedInFull;
	private BigDecimal publicAmount = BigDecimal.ZERO;
	private BigDecimal paidAmount = BigDecimal.ZERO;
	private BigDecimal discountAmount = BigDecimal.ZERO;
	private List<Returned> returns = new ArrayList<>();
	private BigDecimal netPublicAmount = BigDecimal.ZERO;
	private BigDecimal netPaidAmount = BigDecimal.ZERO;
	private BigDecimal netDiscountAmount = BigDecimal.ZERO;
	/**
	 * Part B3, a head office: the limits' own figure (convention_amount, as the overruns sum it), for the overruns page;
	 * none at a store.
	 */
	private BigDecimal limitAmount;
	/** Part B3, a head office: true when the copy carries no figures (a store build before step 5 B2): amounts 0. */
	private Boolean figuresMissing;

	/** A return of the ticket: what it took back of the counted lines (public, paid), whatever its date. */
	@Data
	@NoArgsConstructor
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public static class Returned {
		private String returnNumber;
		private LocalDateTime returnDate;
		private String storeCode;
		private BigDecimal publicAmount = BigDecimal.ZERO;
		private BigDecimal paidAmount = BigDecimal.ZERO;
		/** Part B3, a head office: the limits' figure it gave back (convention_amount). */
		private BigDecimal limitAmount;
	}
}
