package com.digithink.zsretail.core.storeuser;

import java.util.LinkedHashMap;
import java.util.Map;

import com.digithink.zsretail.core.exception.CodedRefusal;

/**
 * 3.13.0 (docs/modules/store-users.md): a refusal of the users and the roles of the stores, nothing written. Answered
 * {error, code, params} with its status (the front shows serverErrors.&lt;code&gt;). At a store that follows: 409 HEAD_OFFICE_DECIDES
 * and ROLE_HEAD_OFFICE_DECIDES. The others at the head office.
 */
public class StoreUserRefusal extends RuntimeException implements CodedRefusal {

	private static final long serialVersionUID = 1L;

	public static final String FORBIDDEN = "STORE_USER_FORBIDDEN";
	public static final String NOT_FOUND = "STORE_USER_NOT_FOUND";
	public static final String LOGIN_REQUIRED = "STORE_USER_LOGIN_REQUIRED";
	/** max: too long, or a space in it. */
	public static final String LOGIN_INVALID = "STORE_USER_LOGIN_INVALID";
	/** "admin" is the administrator of each store. */
	public static final String LOGIN_RESERVED = "STORE_USER_LOGIN_RESERVED";
	public static final String LOGIN_TAKEN = "STORE_USER_LOGIN_TAKEN";
	public static final String LOGIN_LOCKED = "STORE_USER_LOGIN_LOCKED";
	public static final String NAME_REQUIRED = "STORE_USER_NAME_REQUIRED";
	public static final String NAME_TOO_LONG = "STORE_USER_NAME_TOO_LONG";
	/** A letter the stores cannot keep (StoreUserRules#latin). */
	public static final String LETTERS = "STORE_USER_LETTERS";
	public static final String ROLE_REQUIRED = "STORE_USER_ROLE_REQUIRED";
	public static final String PASSWORD_REQUIRED = "STORE_USER_PASSWORD_REQUIRED";
	public static final String BADGE_FORMAT = "BADGE_CODE_FORMAT";
	public static final String BADGE_TAKEN = "BADGE_CODE_TAKEN";
	public static final String STORES = "STORE_USER_STORES";
	public static final String DELETE_LOCKED = "STORE_USER_DELETE_LOCKED";
	public static final String LIST_EMPTY = "STORE_USER_LIST_EMPTY";

	public static final String ROLE_NOT_FOUND = "STORE_ROLE_NOT_FOUND";
	public static final String ROLE_NAME_INVALID = "STORE_ROLE_NAME_INVALID";
	public static final String ROLE_LABEL_REQUIRED = "STORE_ROLE_LABEL_REQUIRED";
	/** ADMIN: each store's, never edited nor sent. */
	public static final String ROLE_RESERVED = "STORE_ROLE_RESERVED";
	public static final String ROLE_TAKEN = "STORE_ROLE_TAKEN";
	/** Users have it (count). */
	public static final String ROLE_USED = "STORE_ROLE_USED";
	/** RESPONSIBLE and POS_USER: every store has them. */
	public static final String ROLE_KEPT = "STORE_ROLE_KEPT";
	/** A right no store has. */
	public static final String ROLE_RIGHTS = "STORE_ROLE_RIGHTS";

	/** A role without any right: who has it could do nothing, not even sign in to a page. */
	public static final String ROLE_EMPTY = "STORE_ROLE_EMPTY";
	/** The role loses rights (rights, users, stores, till): asked once, saved with confirmed: true. */
	public static final String ROLE_LOSES_RIGHTS = "STORE_ROLE_LOSES_RIGHTS";

	/** At a store. */
	public static final String NOTHING_HELD = "STORE_USER_NOTHING_HELD";
	public static final String HEAD_OFFICE_DECIDES = "STORE_USER_HEAD_OFFICE_DECIDES";
	public static final String ROLE_HEAD_OFFICE_DECIDES = "STORE_ROLE_HEAD_OFFICE_DECIDES";

	private final int status;
	private final String code;
	private final transient Map<String, Object> params = new LinkedHashMap<>();

	public StoreUserRefusal(int status, String code, String message, Object... keysAndValues) {
		super(message);
		this.status = status;
		this.code = code;
		for (int i = 0; i + 1 < keysAndValues.length; i += 2) {
			if (keysAndValues[i + 1] != null) {
				params.put(String.valueOf(keysAndValues[i]), keysAndValues[i + 1]);
			}
		}
	}

	public static StoreUserRefusal badRequest(String code, String message, Object... keysAndValues) {
		return new StoreUserRefusal(400, code, message, keysAndValues);
	}

	public static StoreUserRefusal conflict(String code, String message, Object... keysAndValues) {
		return new StoreUserRefusal(409, code, message, keysAndValues);
	}

	public static StoreUserRefusal forbidden(String permission) {
		return new StoreUserRefusal(403, FORBIDDEN, "The users of the stores need the permission " + permission, "permission",
				permission);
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

	/** The answer's body: {error, code, params}. */
	public Map<String, Object> body() {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("error", getMessage());
		body.put("code", code);
		body.put("params", params);
		return body;
	}
}
