package com.digithink.zsretail.core.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.7.0, exchange part 1a: the return modes a store allows (ReturnSettings), in GET /config. The till hides its Returns
 * button when none is on; the return screen offers only those that are on.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ReturnModesConfigDTO {

	/** ENABLE_SIMPLE_RETURN: a return refunded in cash. */
	private boolean cashRefund;

	/** RETURN_VOUCHER_ENABLED: a return given as a return voucher. */
	private boolean voucher;

	/** EXCHANGE_ENABLED: the exchange (return and new sale in one operation). */
	private boolean exchange;
}
