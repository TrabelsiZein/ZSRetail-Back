package com.digithink.zsretail.core.link.dto;

import java.time.LocalDate;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.6.0, conventions step 6, part N1 (decision 10): the head office's answer to GET /ho/conventions/usage, a card's
 * use in the network's OTHER stores (those whose reported owner_promotions is HEAD_OFFICE, never the asking store), read
 * from the ticket and return copies; the asking store adds its own count (N2). Also the card's and the convention's
 * status at the head office ("the stricter status wins" at the store, N2). Read only: the question writes nothing.
 * <p>
 * Not found (an unknown convention, or no such card in it): {@code found} false, {@code notFound} says which, no
 * figure. Shaped for C7: a question by (convention code, member number) will answer {@code memberNumber} in place of
 * {@code cardNumber}; not built.
 */
@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ConventionUsageAnswerDTO {

	/** {@link #notFound}: no convention with this code at the head office. */
	public static final String NO_CONVENTION = "CONVENTION";

	/** {@link #notFound}: the convention is known, it has no card with this number. */
	public static final String NO_CARD = "CARD";

	private boolean found;

	/** {@link #NO_CONVENTION} or {@link #NO_CARD}; null when found. */
	private String notFound;

	/** As asked, trimmed and upper-cased (the head office's codes and numbers are stored so). */
	private String conventionCode;

	private String cardNumber;

	/** The asking store's day: "today" is this day, "this month" its calendar month. */
	private LocalDate day;

	/** In the other stores: tickets of that day that are the card's use (convention_use 1). */
	private Long usesToday;

	/** In the other stores: tickets of that month that are the card's use. */
	private Long usesThisMonth;

	/**
	 * In the other stores: the month's tickets' amounts minus what their returns gave back (to the month of the original
	 * sale), TTC, rounded to the millime.
	 */
	private Double amountThisMonth;

	/** ConventionStatus at the head office (ACTIVE, SUSPENDED); null when the convention is not found. */
	private String conventionStatus;

	/** ConventionCardStatus at the head office (ACTIVE, BLOCKED); null when the card is not found. */
	private String cardStatus;
}
