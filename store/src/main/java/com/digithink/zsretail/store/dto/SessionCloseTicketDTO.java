package com.digithink.zsretail.store.dto;

import java.time.LocalDateTime;
import java.util.List;

import com.digithink.zsretail.store.cashierchange.dto.SessionCashiersDTO;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * DTO for session close ticket print (declared amounts only, no system calculations).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SessionCloseTicketDTO {

	private String sessionNumber;
	private String cashierName;

	@JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
	private LocalDateTime openedAt;

	@JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
	private LocalDateTime closedAt;

	private Double openingCash;
	private Double totalDeclared;

	/**
	 * Declared amount per payment method (as entered by user when closing).
	 */
	private List<PaymentMethodAmount> paymentMethodAmounts;

	private Long ticketsCount;
	private Long returnsCount;
	private Double netEspeces;

	/**
	 * 3.9.0, "passation de caisse" step 5: the cashiers of a session several held; absent otherwise. Their amounts add up
	 * to the session's sales, which this ticket never tells (a blind count): null without "Voir montants session".
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private SessionCashiersDTO sessionCashiers;

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class PaymentMethodAmount {
		private String paymentMethodName;
		private Double amount;
		/** Step 6: a scanned-tickets method: the number of tickets declared (the amount is their face total); else null. */
		private Long ticketsCount;

		public PaymentMethodAmount(String paymentMethodName, Double amount) {
			this(paymentMethodName, amount, null);
		}
	}
}
