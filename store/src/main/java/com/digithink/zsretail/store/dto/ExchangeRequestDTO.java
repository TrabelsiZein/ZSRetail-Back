package com.digithink.zsretail.store.dto;

import lombok.Data;

/**
 * 3.7.0, exchange part 1b (docs/roadmap/exchange.md): POST /exchange, the goods given back and the new ticket, done in one
 * transaction (ExchangeService).
 */
@Data
public class ExchangeRequestDTO {

	/**
	 * The return, as for process-return: ticketNumber, returnLines, notes, returnedEpcs, tillGrant (MAKE_RETURN), typeGrant
	 * (3.9.1: ISSUE_RETURN_VOUCHER, only when the rest is kept as a voucher). The returnType is not read: an exchange's
	 * return is always made with a voucher (its credit).
	 */
	private ProcessReturnRequestDTO returnRequest;

	/**
	 * The new ticket, as for process-sale: its lines and totals, and the customer's payments for the difference only
	 * (none when the credit covers the ticket). The exchange adds the voucher's payment itself. loyaltyMemberId is not
	 * read: the new ticket takes the member of the ticket given back. Part 1c: customerId is not read either: the new
	 * ticket takes the customer of the ticket given back (the default customer when it had none), whatever the till's
	 * customer selection; the convention's accepted methods judge the customer's payments only, never the credit.
	 */
	private ProcessSaleRequestDTO saleRequest;

	/**
	 * The credit is bigger than the new ticket while the return voucher is not allowed: the customer gives the rest up,
	 * confirmed by the cashier (true). Not true then: refused (EXCHANGE_FORFEIT_NOT_CONFIRMED), nothing saved.
	 */
	private Boolean forfeitConfirmed;
}
