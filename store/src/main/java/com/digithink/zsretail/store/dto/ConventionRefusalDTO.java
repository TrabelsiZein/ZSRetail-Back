package com.digithink.zsretail.store.dto;

import java.time.LocalDate;

import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.6.0, conventions step 2, part B2: why the card of a price call gives nothing (the ticket is priced as without a
 * card: run 1 only). Never an error: the price call answers as usual, with this at the top. code: CARD_UNKNOWN,
 * CARD_BLOCKED, CONVENTION_SUSPENDED, CONVENTION_NOT_STARTED (startDate), CONVENTION_EXPIRED (endDate); the
 * convention's code and name whenever the card is known (the front's sentence). Only the fields that are set.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ConventionRefusalDTO {
	private String code;
	/** The card number as read (trimmed, upper-cased). */
	private String cardNumber;
	private String conventionCode;
	private String conventionName;
	/** CONVENTION_NOT_STARTED: the day it starts. */
	private LocalDate startDate;
	/** CONVENTION_EXPIRED: the day it ended. */
	private LocalDate endDate;
}
