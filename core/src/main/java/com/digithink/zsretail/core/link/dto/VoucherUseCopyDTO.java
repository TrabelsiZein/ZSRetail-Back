package com.digithink.zsretail.core.link.dto;

import java.time.LocalDateTime;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.7.0, exchange step 3, part 3f (docs/roadmap/exchange.md): one use of a store's voucher confirmed in another store,
 * copied down to the issuing store (copies down VOUCHER_USES, its code {@code USE:<head office use id>}). The issuing
 * store keeps it (return_voucher_use) and raises the voucher's used and checked amounts once.
 */
@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class VoucherUseCopyDTO {

	/** The record's code: {@code USE:<id>} (ho_voucher_use.id). */
	private String code;

	private String voucherNumber;

	/** The store that took the voucher (the using store). */
	private String storeCode;

	private String storeName;

	/** The using sale's number (its store's numbering). */
	private String salesNumber;

	private Double amount;

	/** When the using store held it (its sale). */
	private LocalDateTime usedAt;

	/** When the head office confirmed it (the sale's copy arrived). */
	private LocalDateTime confirmedAt;
}
