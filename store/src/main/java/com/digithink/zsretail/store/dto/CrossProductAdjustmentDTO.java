package com.digithink.zsretail.store.dto;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One "buy N of A, benefit on B" the cart gives, for the two messages of the POS screen only: free pieces of B still to scan, and a
 * discount waiting for a B that is not in the cart. What B pays is in its own answer (CartCalculateResponseDTO.lineResults), which
 * holds the line's one winner.
 */
@Data
@NoArgsConstructor
public class CrossProductAdjustmentDTO {

	private Long promotionId;
	private String promotionName;
	private String promotionCode;

	/** PERCENTAGE_DISCOUNT | FIXED_DISCOUNT | FREE_QUANTITY */
	private String benefitType;

	/** The article B; null for any variant of an ERP item number (getItemName is then the name of one of them). */
	private Long getItemId;
	private String getItemName;

	/** B, or one of its variants, is in the cart. */
	private Boolean inCart;

	/**
	 * FREE_QUANTITY only: the free pieces of B still to scan (those A's pieces give, less those given); 0 when a "buy N, get M free"
	 * has B's line: the piece would not be free.
	 */
	private Integer freeQuantityAvailable;
}
