package com.digithink.zsretail.store.dto;

import java.math.BigDecimal;
import java.util.List;

import com.digithink.zsretail.core.model.enumeration.ReturnType;
import com.digithink.zsretail.store.model.TillGrant;
import com.fasterxml.jackson.annotation.JsonIgnore;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

@Data
public class ProcessReturnRequestDTO {
	
	private String ticketNumber; // Sales number of original ticket
	
	private ReturnType returnType; // SIMPLE_RETURN or RETURN_VOUCHER
	
	private List<ReturnLineDTO> returnLines;
	
	private String notes;

	/** RFID: the tags read at the POS for the lines returned in part (none: empty or null). */
	private List<String> returnedEpcs;

	/**
	 * Step D (3.1.0): the grant token of the badge scan that authorised the return (MAKE_RETURN), when the logged user's
	 * role does not hold the right; null otherwise (TillRightsGuard).
	 */
	private String tillGrant;

	/**
	 * 3.9.1: the grant token of a badge scan for the return's type: CASH_REFUND, or ISSUE_RETURN_VOUCHER (a voucher return, or
	 * the rest of an exchange kept as a voucher). Null when the role holds it, or when the badge of {@link #tillGrant}
	 * covers it (TillRightsGuard.checkReturnType).
	 */
	private String typeGrant;

	/**
	 * 3.12.0, the linked offers: the grant token of a badge scan for RETURN_WITH_GIFT: another line given back while a gift of
	 * the ticket is not returned. Null when the role holds it, or when the badge of {@link #tillGrant} covers it
	 * (TillRightsGuard.checkReturnWithGift).
	 */
	private String giftGrant;

	/**
	 * 3.9.1: the grant this request used for MAKE_RETURN, set by TillRightsGuard.checkReturn, never read from the request:
	 * one badge scan is enough for one return.
	 */
	@JsonIgnore
	@ToString.Exclude
	@EqualsAndHashCode.Exclude
	private TillGrant returnGrantUsed;

	@Data
	public static class ReturnLineDTO {
		private Long salesLineId; // ID of original sales line
		/**
		 * 3.7.0, exchange step 2, part 2c: a ticket of another store: the line's number in that ticket's copy (the lineNo
		 * of ticket-details' foreign answer), salesLineId null.
		 */
		private Integer lineNo;
		private BigDecimal quantity; // Quantity to return (must be <= original quantity); 2.2.1: read as sent, whole only
	}
}

