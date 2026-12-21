package com.digithink.zsretail.store.dto;

import java.util.List;

import com.digithink.zsretail.core.utils.WholeQuantityDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import lombok.Data;

/**
 * DTO for closing a cashier session with cash count details
 */
@Data
public class CloseSessionRequestDTO {

	private Double actualCash;
	private String notes;
	private List<CashCountLineDTO> cashCountLines;
	/**
	 * Step D (3.1.0): the grant token of the badge scan that authorised closing with a cash difference
	 * (CLOSE_SESSION_WITH_DISCREPANCY); replaces the badge code and action sent before.
	 */
	private String tillGrant;
	/**
	 * The logged user saw the cash difference warning and confirmed it; it counts when his role holds
	 * till:close-session-with-discrepancy (step C), and needs no badge.
	 */
	private boolean discrepancyConfirmed;
	/**
	 * 3.11.0: the notes and coins of the cash counted, as sent, [{type: NOTE | COIN, value, quantity}]; null: none. Read only
	 * when the store counts by notes and coins, checked against the cash counted (CashCountDetails.check).
	 */
	private Object cashCountDetail;
	/**
	 * 3.11.0 (ZEN): set by the cashier's own closing (POST /cashier-session/close) only, never read from a body: the amounts
	 * declared of the methods whose system amount the till showed are compared with it (SessionSystemAmounts), a change
	 * traced (SESSION_AMOUNTS_CHANGED). The closing of a session by its id (the admin) does not.
	 */
	@com.fasterxml.jackson.annotation.JsonIgnore
	private boolean cashierClosing;

	@Data
	public static class CashCountLineDTO {
		private Double denominationValue;
		@JsonDeserialize(using = WholeQuantityDeserializer.class) // 2.2.1: whole only, 1.5 refused (400)
		private Integer quantity;
		private Long paymentMethodId; // null for cash
		private String referenceNumber; // e.g., check number, card last 4
		private String notes;
	}
}

