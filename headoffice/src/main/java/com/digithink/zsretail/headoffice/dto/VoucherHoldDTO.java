package com.digithink.zsretail.headoffice.dto;

import java.time.LocalDateTime;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.7.0, exchange step 3, part 3f: a voucher hold as the head office lists it (GET
 * /admin/headoffice/voucher-holds/unconfirmed) and answers its release by hand.
 */
@Data
@NoArgsConstructor
public class VoucherHoldDTO {

	/** ho_voucher_use.id: the id of POST /admin/headoffice/voucher-holds/{id}/release. */
	private Long id;

	/** The store that took the voucher (its sale). */
	private String storeCode;

	private String storeName;

	private String voucherNumber;

	/** The store that gave the voucher. */
	private String voucherStoreCode;

	private String voucherStoreName;

	private Double amount;

	private String salesNumber;

	private LocalDateTime heldAt;

	/** Whole hours since heldAt. */
	private Long ageHours;

	/** HOLD, or after a release RELEASED. */
	private String status;

	private LocalDateTime releasedAt;

	private String releasedBy;
}
