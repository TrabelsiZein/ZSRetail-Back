package com.digithink.zsretail.store.posaccess;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;

import com.digithink.zsretail.core.exception.CodedRefusal;

/**
 * 3.6.0, "Gestion" from a POS machine: a refusal of POST /pos-access, answered {error: the English text, code, params}
 * with its HTTP status (the front shows serverErrors.&lt;code&gt; in the screen's language). Never 401: the front reads
 * a 401 as "the login is over" and would log the POS machine's user out. The codes:
 * <ul>
 * <li>{@link #HOST_UNKNOWN} (403): the account of the POS machine's user was deleted since his login;</li>
 * <li>{@link #OFF_FOR_CASHIERS} (403): the POS machine's user has a cashier role and POS_MANAGEMENT_FOR_CASHIERS is
 * not true; answered before anything is checked;</li>
 * <li>{@link #MODE_INVALID} (400, mode): the mode is not PASSWORD (the badge comes with step B3);</li>
 * <li>{@link #PASSWORD_REQUIRED} (400): no password;</li>
 * <li>{@link #WRONG_CREDENTIALS} (403): the login is nobody's or the password is not the user's; one answer for both,
 * so that a login cannot be tested;</li>
 * <li>and, only after the right password: {@link #ACCOUNT_INACTIVE} (403, the account is deactivated),
 * {@link #CASHIER_ROLE} (403, role: a cashier role has no admin pages, the POS machine's own user included),
 * {@link #NO_ROLE} (403: the visitor has no role, so no page).</li>
 * </ul>
 */
public class PosAccessRefusal extends RuntimeException implements CodedRefusal {

	private static final long serialVersionUID = 1L;

	public static final String OFF_FOR_CASHIERS = "POS_MANAGEMENT_OFF_FOR_CASHIERS";
	public static final String MODE_INVALID = "POS_ACCESS_MODE_INVALID";
	public static final String PASSWORD_REQUIRED = "POS_ACCESS_PASSWORD_REQUIRED";
	public static final String WRONG_CREDENTIALS = "POS_ACCESS_WRONG_CREDENTIALS";
	public static final String ACCOUNT_INACTIVE = "POS_ACCESS_ACCOUNT_INACTIVE";
	public static final String CASHIER_ROLE = "POS_ACCESS_CASHIER_ROLE";
	public static final String NO_ROLE = "POS_ACCESS_NO_ROLE";
	public static final String HOST_UNKNOWN = "POS_ACCESS_HOST_UNKNOWN";

	private final HttpStatus status;
	private final String code;
	private final Map<String, Object> params = new LinkedHashMap<>();

	public PosAccessRefusal(HttpStatus status, String code, String message, Object... keysAndValues) {
		super(message);
		this.status = status;
		this.code = code;
		for (int i = 0; i + 1 < keysAndValues.length; i += 2) {
			params.put(String.valueOf(keysAndValues[i]), keysAndValues[i + 1]);
		}
	}

	public HttpStatus getStatus() {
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

	/** The body: {error, code, params}. */
	public Map<String, Object> body() {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("error", getMessage());
		body.put("code", code);
		body.put("params", params);
		return body;
	}
}
