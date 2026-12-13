package com.digithink.zsretail.core.link.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.7.0, exchange step 3, part 3c (docs/roadmap/exchange.md): one voucher of a store as its snapshot sends it to the head
 * office's registry (POST /ho/vouchers/snapshot): its number, the return that gave it, its figures as the store has
 * them now and its status (TransactionStatus name: PENDING while it can be used).
 */
@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class VoucherCopyDTO {

	private String voucherNumber;

	private String returnNumber;

	private LocalDateTime voucherDate;

	private Double amount;

	private Double usedAmount;

	private Double forfeitedAmount;

	private LocalDate expiryDate;

	private String status;
}
