package com.digithink.zsretail.store.exception;

import java.util.LinkedHashMap;
import java.util.Map;

import com.digithink.zsretail.core.exception.CodedRefusal;

/**
 * 3.7.0, exchange part 1b (docs/roadmap/exchange.md): a refusal of POST /exchange, nothing saved. Answered {error, code,
 * params} with its status (the front shows serverErrors.&lt;code&gt;). The codes:
 * <ul>
 * <li>409 EXCHANGE_NOT_ENABLED: EXCHANGE_ENABLED is not true;</li>
 * <li>400 EXCHANGE_RETURN_REQUIRED: no ticket or no line given back; EXCHANGE_NO_NEW_ITEM: no new item (the tax stamp
 * does not count);</li>
 * <li>409 EXCHANGE_VOUCHER_METHOD_MISSING: the store has no payment method of type RETURN_VOUCHER (its being shown at
 * the till does not matter);</li>
 * <li>400 EXCHANGE_PAYMENT_NOT_NEEDED (credit, total): the credit covers the new ticket and the customer's payments were
 * sent all the same (an exchange never gives money back);</li>
 * <li>409 EXCHANGE_FORFEIT_NOT_CONFIRMED (amount, credit, total): the credit is bigger than the new ticket, the return
 * voucher is not allowed, and forfeitConfirmed is not true: the till asks the cashier, then sends it again.</li>
 * <li>409 EXCHANGE_CREDIT_PAYMENT_LOCKED (part 1d): the Tickets history's change of payment method on an exchange's
 * credit row, or to a return voucher on an exchange ticket: the credit stays the credit it was.</li>
 * </ul>
 * The return's and the sale's own refusals (the period, the quantities, the promotion rule, the till rights, the
 * payments, the stock...) are answered as by process-return and process-sale.
 */
public class ExchangeRefusal extends RuntimeException implements CodedRefusal {

	private static final long serialVersionUID = 1L;

	public static final String NOT_ENABLED = "EXCHANGE_NOT_ENABLED";
	public static final String RETURN_REQUIRED = "EXCHANGE_RETURN_REQUIRED";
	public static final String NO_NEW_ITEM = "EXCHANGE_NO_NEW_ITEM";
	public static final String VOUCHER_METHOD_MISSING = "EXCHANGE_VOUCHER_METHOD_MISSING";
	public static final String PAYMENT_NOT_NEEDED = "EXCHANGE_PAYMENT_NOT_NEEDED";
	public static final String FORFEIT_NOT_CONFIRMED = "EXCHANGE_FORFEIT_NOT_CONFIRMED";
	public static final String CREDIT_PAYMENT_LOCKED = "EXCHANGE_CREDIT_PAYMENT_LOCKED";

	private final int status;
	private final String code;
	private final Map<String, Object> params = new LinkedHashMap<>();

	public ExchangeRefusal(int status, String code, String message, Object... keysAndValues) {
		super(message);
		this.status = status;
		this.code = code;
		for (int i = 0; i + 1 < keysAndValues.length; i += 2) {
			if (keysAndValues[i + 1] != null) {
				params.put(String.valueOf(keysAndValues[i]), keysAndValues[i + 1]);
			}
		}
	}

	public int getStatus() {
		return status;
	}

	@Override
	public String getCode() {
		return code;
	}

	@Override
	public Map<String, Object> getParams() {
		return params;
	}

	/** 3.7.0, exchange 2c: with the params as a map (a head office refusal's, passed on). */
	public ExchangeRefusal(int status, String code, String message, Map<String, Object> params) {
		super(message);
		this.status = status;
		this.code = code;
		if (params != null) {
			params.forEach((key, value) -> {
				if (key != null && value != null) {
					this.params.put(key, value);
				}
			});
		}
	}

	/** The answer's body: {error, code, params}. */
	public Map<String, Object> body() {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("error", getMessage());
		body.put("code", code);
		body.put("params", params);
		return body;
	}
}
