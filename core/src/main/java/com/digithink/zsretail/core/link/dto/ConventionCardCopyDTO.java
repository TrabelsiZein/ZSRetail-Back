package com.digithink.zsretail.core.link.dto;

import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.6.0, conventions step 6, part D1: a convention card as it travels down (copies down of the CONVENTIONS domain,
 * record code CARD:&lt;number&gt;, every store), one record per card: a convention of 5,000 cards is never one record.
 * Its convention by code. Decision 5 of step 6: never the holder's phone (5,000 numbers copied to every store, while
 * the till never shows it), never exported_at (the head office's own: its card printer). A card is never deleted, only
 * blocked: the head office never sends a card as removed.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ConventionCardCopyDTO {

	public static final String KIND = "CARD";
	public static final String CODE_PREFIX = "CARD:";

	/** Always CARD: tells the store which record of the CONVENTIONS domain this is. */
	private String kind = KIND;

	private String cardNumber;
	private String conventionCode;
	private ConventionCardStatus status;
	private String holderName;
	private String holderEmployeeNo;

	public ConventionCardCopyDTO(String cardNumber, String conventionCode, ConventionCardStatus status,
			String holderName, String holderEmployeeNo) {
		this(KIND, cardNumber, conventionCode, status, holderName, holderEmployeeNo);
	}

	/** The record code of a card in the CONVENTIONS copies down. */
	public static String recordCode(String cardNumber) {
		return CODE_PREFIX + cardNumber;
	}
}
