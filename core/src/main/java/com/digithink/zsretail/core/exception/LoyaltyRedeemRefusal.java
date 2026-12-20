package com.digithink.zsretail.core.exception;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 3.6.0, loyalty rule D: a conversion of points refused by LoyaltyService.redeemPoints with a code and its values, so
 * the till can write the sentence in the screen's language (serverErrors.&lt;code&gt;). Always 400, nothing written (the
 * sale's transaction is rolled back). An IllegalArgumentException: an endpoint that does not know it still answers 400
 * with the English message, as for every other loyalty refusal. Codes:
 * <ul>
 * <li>LOYALTY_FIRST_CONVERSION_BALANCE (minBalance, balance): the member has never converted points and the balance is
 * below the programme's minimum balance for the first conversion.</li>
 * <li>LOYALTY_REDEMPTION_SUSPENDED (from, to: yyyy-MM-dd, both included): 3.10.0, the programme suspends the use of points
 * today.</li>
 * </ul>
 */
public class LoyaltyRedeemRefusal extends IllegalArgumentException implements CodedRefusal {

	private static final long serialVersionUID = 1L;

	public static final String FIRST_CONVERSION_BALANCE = "LOYALTY_FIRST_CONVERSION_BALANCE";

	public static final String REDEMPTION_SUSPENDED = "LOYALTY_REDEMPTION_SUSPENDED";

	private final String code;
	private final Map<String, Object> params = new LinkedHashMap<>();

	public LoyaltyRedeemRefusal(String code, String message, Object... keysAndValues) {
		super(message);
		this.code = code;
		for (int i = 0; i + 1 < keysAndValues.length; i += 2) {
			params.put(String.valueOf(keysAndValues[i]), keysAndValues[i + 1]);
		}
	}

	/** The member must reach minBalance points before a first conversion; the balance is below it. */
	public static LoyaltyRedeemRefusal firstConversionBalance(int minBalance, int balance) {
		return new LoyaltyRedeemRefusal(FIRST_CONVERSION_BALANCE, "A first conversion needs a balance of at least "
				+ minBalance + " points (the member has " + balance + ")", "minBalance", minBalance, "balance", balance);
	}

	/** 3.10.0: points cannot be used from one day to the other, both included. */
	public static LoyaltyRedeemRefusal suspended(LocalDate from, LocalDate to) {
		return new LoyaltyRedeemRefusal(REDEMPTION_SUSPENDED, "The use of points is suspended from " + from + " to " + to,
				"from", from.toString(), "to", to.toString());
	}

	@Override
	public String getCode() {
		return code;
	}

	@Override
	public Map<String, Object> getParams() {
		return params;
	}

	/** The body of the answer: {error, code, params}. */
	public Map<String, Object> body() {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("error", getMessage());
		body.put("code", code);
		body.put("params", params);
		return body;
	}
}
