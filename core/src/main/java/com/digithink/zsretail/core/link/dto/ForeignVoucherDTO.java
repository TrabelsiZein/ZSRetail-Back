package com.digithink.zsretail.core.link.dto;

import java.time.LocalDate;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.7.0, exchange step 3, part 3c (docs/roadmap/exchange.md): the head office's answer on a voucher, GET
 * /ho/vouchers/{number}, and on a use of it, POST /ho/vouchers/{number}/hold and /release: the issuing store, the figures
 * of the registry and what is left to use now (the amount less the used, given up and held amounts). The use's fields
 * only on a hold or a release.
 */
@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ForeignVoucherDTO {

	private String voucherNumber;

	private String storeCode;

	private String storeName;

	private Double amount;

	private Double usedAmount;

	private Double forfeitedAmount;

	/** Held or confirmed by uses through the head office (every store). */
	private Double heldAmount;

	/** What can still be used now. */
	private Double rest;

	private LocalDate expiryDate;

	/** OPEN or CLOSED (the registry's). */
	private String status;

	/** The use: the using sale's number, its amount and its state (HOLD, CONFIRMED, RELEASED, NONE). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String salesNumber;

	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double useAmount;

	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String useStatus;
}
