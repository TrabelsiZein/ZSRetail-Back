package com.digithink.zsretail.store.exception;

import java.util.LinkedHashMap;
import java.util.Map;

import com.digithink.zsretail.core.exception.CodedRefusal;

/**
 * 3.6.0, conventions step 2, part B3: a sale refused at its save by ConventionSaleCheck, nothing written. Always 409,
 * answered {error, code, params} by SalesHeaderAPI (the front shows serverErrors.&lt;code&gt;). The codes:
 * <ul>
 * <li>CONVENTION_SALE_CARD_REQUIRED (conventionCode): a line or the ticket discount carries a promotion reserved to a
 * convention, and the ticket has no card (or the module is off: a card sent is ignored);</li>
 * <li>CONVENTION_SALE_CARD_UNKNOWN (cardNumber): the card sent is no card;</li>
 * <li>CONVENTION_SALE_CARD_BLOCKED (cardNumber, conventionCode): the card is blocked;</li>
 * <li>CONVENTION_SALE_NOT_IN_FORCE (cardNumber, conventionCode, state: SUSPENDED, UPCOMING, EXPIRED; startDate or
 * endDate): the card's convention is not in force at the save (the server's date);</li>
 * <li>CONVENTION_SALE_WRONG_CONVENTION (conventionCode: the promotion's, cardConventionCode: the card's): a reserved
 * promotion of another convention than the card's.</li>
 * </ul>
 * Not an IllegalArgumentException: the sale endpoints answer those 400.
 */
public class ConventionSaleRefusal extends RuntimeException implements CodedRefusal {

	private static final long serialVersionUID = 1L;

	public static final int STATUS = 409;

	private final String code;
	private final Map<String, Object> params = new LinkedHashMap<>();

	public ConventionSaleRefusal(String code, String message, Object... keysAndValues) {
		super(message);
		this.code = code;
		for (int i = 0; i + 1 < keysAndValues.length; i += 2) {
			if (keysAndValues[i + 1] != null) {
				params.put(String.valueOf(keysAndValues[i]), keysAndValues[i + 1]);
			}
		}
	}

	@Override
	public String getCode() {
		return code;
	}

	@Override
	public Map<String, Object> getParams() {
		return params;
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
