package com.digithink.zsretail.store.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.6.0, conventions step 2, part B2: the convention a price call resolved (its card), at the top of the answer of
 * POST /price-calculate and /price-calculate/cart; absent without a card, with the module off, or with a refusal.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ConventionPriceInfoDTO {
	/** The card number as read (trimmed, upper-cased). */
	private String cardNumber;
	private Long id;
	private String code;
	private String name;
}
