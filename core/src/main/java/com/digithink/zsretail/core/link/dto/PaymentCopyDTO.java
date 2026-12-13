package com.digithink.zsretail.core.link.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Data;
import lombok.NoArgsConstructor;

/** One payment of a {@link TicketCopyDTO} (task 2.2). */
@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class PaymentCopyDTO {

	private String paymentMethodCode;

	private String paymentMethodName;

	private Double amount;

	private LocalDateTime paymentDate;

	/** Cheque or draft number, when the payment method asks for one. */
	private String titleNumber;

	private LocalDate dueDate;

	/**
	 * 3.7.0, exchange step 3, part 3f: the voucher of a return voucher payment, absent otherwise (the JSON as before).
	 * Sent with {@link #voucherStoreCode} whenever the payment was checked at the head office (payment.voucher_store_code
	 * set, the switch on or off since), alone for the store's other voucher payments while it takes part in the vouchers
	 * between stores: the head office confirms the sale's hold, or releases a hold whose answer the store never had.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String voucherNumber;

	/** 3.7.0, part 3f: the issuing store of the voucher as the head office checked it (payment.voucher_store_code). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String voucherStoreCode;
}
