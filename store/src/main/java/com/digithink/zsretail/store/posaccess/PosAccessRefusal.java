package com.digithink.zsretail.store.posaccess;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;

import com.digithink.zsretail.core.exception.CodedRefusal;

/**
 * 3.6.0, "Gestion" from a POS machine: a refusal of POST /pos-access, answered {error: the English text, code, params}
 * with its HTTP status (the front shows serverErrors.&lt;code&gt; in the screen's language). Never 401: the front reads
 * a 401 as "the login is over" and would log the POS machine's user out. The codes, in the order they are checked:
 * <ul>
 * <li>{@link #HOST_UNKNOWN} (403): the account of the POS machine's user was deleted since his login;</li>
 * <li>{@link #OFF_FOR_CASHIERS} (403): the POS machine's user has a cashier role and POS_MANAGEMENT_FOR_CASHIERS is
 * not true; answered before anything is checked;</li>
 * <li>{@link #MODE_INVALID} (400, mode): the mode is neither PASSWORD nor BADGE;</li>
 * <li>{@link #BADGE_NOT_ACCEPTED} (403): a badge body while POS_MANAGEMENT_BADGE is false (the password only);</li>
 * <li>{@link #PASSWORD_REQUIRED}, {@link #BADGE_REQUIRED} (400): no password, no badge code;</li>
 * <li>{@link #BLOCKED} (429, minutes): the address is blocked after {@link PosAccessTries#BLOCK_AFTER} refusals; nothing
 * is looked at until the block ends;</li>
 * <li>{@link #WRONG_CREDENTIALS} (403): the login is nobody's or the password is not the user's; one answer for both,
 * so that a login cannot be tested;</li>
 * <li>{@link #BADGE_UNKNOWN}, {@link #BADGE_REVOKED}, {@link #BADGE_EXPIRED} (403): the badge is nobody's, was revoked,
 * is past its date;</li>
 * <li>and, only after the right password or a valid badge: {@link #ACCOUNT_INACTIVE} (403, the account is
 * deactivated), {@link #CASHIER_ROLE} (403, role: a cashier role has no admin pages, the POS machine's own user
 * included), {@link #NO_ROLE} (403: the visitor has no role, so no page).</li>
 * </ul>
 * The refusals from WRONG_CREDENTIALS on are counted (PosAccessTries); the one that blocks the address says so in its
 * params (blocked: true, minutes).
 * <p>
 * Step B4, POST /pos-access/end: {@link #NOT_A_VISIT} (400), the call is not made with a visit's token.
 */
public class PosAccessRefusal extends RuntimeException implements CodedRefusal {

	private static final long serialVersionUID = 1L;

	public static final String OFF_FOR_CASHIERS = "POS_MANAGEMENT_OFF_FOR_CASHIERS";
	public static final String MODE_INVALID = "POS_ACCESS_MODE_INVALID";
	public static final String BADGE_NOT_ACCEPTED = "POS_ACCESS_BADGE_NOT_ACCEPTED";
	public static final String PASSWORD_REQUIRED = "POS_ACCESS_PASSWORD_REQUIRED";
	public static final String BADGE_REQUIRED = "POS_ACCESS_BADGE_REQUIRED";
	public static final String BLOCKED = "POS_ACCESS_BLOCKED";
	public static final String WRONG_CREDENTIALS = "POS_ACCESS_WRONG_CREDENTIALS";
	public static final String BADGE_UNKNOWN = "POS_ACCESS_BADGE_UNKNOWN";
	public static final String BADGE_REVOKED = "POS_ACCESS_BADGE_REVOKED";
	public static final String BADGE_EXPIRED = "POS_ACCESS_BADGE_EXPIRED";
	public static final String ACCOUNT_INACTIVE = "POS_ACCESS_ACCOUNT_INACTIVE";
	public static final String CASHIER_ROLE = "POS_ACCESS_CASHIER_ROLE";
	public static final String NO_ROLE = "POS_ACCESS_NO_ROLE";
	public static final String HOST_UNKNOWN = "POS_ACCESS_HOST_UNKNOWN";
	public static final String NOT_A_VISIT = "POS_ACCESS_NOT_A_VISIT";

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
