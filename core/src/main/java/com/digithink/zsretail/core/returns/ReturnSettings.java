package com.digithink.zsretail.core.returns;

import java.util.function.Function;

import com.digithink.zsretail.core.dto.ReturnModesConfigDTO;

/**
 * 3.7.0, exchange part 1a (docs/roadmap/exchange.md): the General setup rows of a store's returns and how each is read.
 * One reading for GET /config (AppConfigAPI, the till's Returns button) and for the store's return flow
 * (ReturnHeaderService). A row absent is read as before 3.7.0: cash refund off, voucher on, exchange off, no period.
 */
public final class ReturnSettings {

	/** A return refunded in cash: "true" (Boolean.parseBoolean, as before 3.7.0); the row absent: off. */
	public static final String CASH_REFUND = "ENABLE_SIMPLE_RETURN";

	/** A return given as a return voucher: off only for "false"; the row absent: on (every store before 3.7.0). */
	public static final String VOUCHER = "RETURN_VOUCHER_ENABLED";

	/** The exchange at the till (part 1b on): on only for "true"; the row absent: off. */
	public static final String EXCHANGE = "EXCHANGE_ENABLED";

	/** Days after the sale a ticket can be returned; empty or the row absent: no limit. */
	public static final String MAX_DAYS = "MAX_DAYS_FOR_RETURN";

	public static final String VOUCHER_DEFAULT = "true";
	public static final String EXCHANGE_DEFAULT = "false";

	// general_setup.description is varchar(255): the full text is the page's help
	public static final String VOUCHER_DESCRIPTION = "If true, a return can be given as a return voucher (bon de retour)."
			+ " If false, no voucher is made at a return: a cash refund (if allowed) or an exchange only.";
	public static final String EXCHANGE_DESCRIPTION = "If true, the till offers the exchange: the customer returns items"
			+ " and takes others in one operation, paying the difference. Never cash back.";

	private ReturnSettings() {
	}

	/**
	 * The three modes as they apply now.
	 * @param valueOf a General setup row's value by its code (null: the row absent)
	 */
	public static ReturnModesConfigDTO read(Function<String, String> valueOf) {
		return new ReturnModesConfigDTO(cashRefund(valueOf.apply(CASH_REFUND)), voucher(valueOf.apply(VOUCHER)),
				exchange(valueOf.apply(EXCHANGE)));
	}

	/** As before 3.7.0: Boolean.parseBoolean ("true" in any case; null and anything else: off). */
	public static boolean cashRefund(String value) {
		return Boolean.parseBoolean(value);
	}

	/** Off only for "false" (any case, spaces around ignored); null (the row absent), empty, anything else: on. */
	public static boolean voucher(String value) {
		return value == null || !"false".equalsIgnoreCase(value.trim());
	}

	/** On only for "true" (any case, spaces around ignored). */
	public static boolean exchange(String value) {
		return value != null && "true".equalsIgnoreCase(value.trim());
	}

	/** True when the period is not set: the row absent, or its value empty or only spaces (no limit, nothing logged). */
	public static boolean noPeriod(String value) {
		return value == null || value.trim().isEmpty();
	}
}
