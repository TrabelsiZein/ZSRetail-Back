package com.digithink.zsretail.store.seller;

import java.util.LinkedHashMap;
import java.util.Map;

import com.digithink.zsretail.core.exception.CodedRefusal;

/**
 * 3.7.0, sellers (docs/modules/sellers.md): a refusal of the Sellers page or of a sale, nothing written. Answered
 * {error, code, params} with its status (the front shows serverErrors.&lt;code&gt;). The codes:
 * <ul>
 * <li>403 SELLER_FORBIDDEN (permission): the page's right is missing;</li>
 * <li>404 SELLER_NOT_FOUND (id);</li>
 * <li>400 SELLER_CODE_REQUIRED, SELLER_CODE_INVALID (code: only A-Z, 0-9 and "-"), SELLER_CODE_TOO_LONG (max),
 * SELLER_NAME_REQUIRED, SELLER_NAME_TOO_LONG (max);</li>
 * <li>409 SELLER_CODE_TAKEN (code): another seller has it; SELLER_CODE_FIXED (code): a seller a ticket line names
 * keeps its code (the report and the head office copies read it); SELLER_USED (code): a seller a ticket line names is
 * deactivated, never deleted;</li>
 * <li>at a sale (SalesHeaderAPI): 400 SELLER_UNKNOWN (sellerId): no such seller; 409 SELLER_REQUIRED (lines: the
 * 1-based positions of the lines without a seller): SELLER_MODE is MANDATORY.</li>
 * <li>the report (B7): 400 SELLER_REPORT_PERIOD (from, to): the period ends before it starts.</li>
 * </ul>
 */
public class SellerRefusal extends RuntimeException implements CodedRefusal {

	private static final long serialVersionUID = 1L;

	public static final String FORBIDDEN = "SELLER_FORBIDDEN";
	public static final String NOT_FOUND = "SELLER_NOT_FOUND";
	public static final String CODE_REQUIRED = "SELLER_CODE_REQUIRED";
	public static final String CODE_INVALID = "SELLER_CODE_INVALID";
	public static final String CODE_TOO_LONG = "SELLER_CODE_TOO_LONG";
	public static final String NAME_REQUIRED = "SELLER_NAME_REQUIRED";
	public static final String NAME_TOO_LONG = "SELLER_NAME_TOO_LONG";
	public static final String CODE_TAKEN = "SELLER_CODE_TAKEN";
	public static final String CODE_FIXED = "SELLER_CODE_FIXED";
	public static final String USED = "SELLER_USED";
	public static final String UNKNOWN = "SELLER_UNKNOWN";
	public static final String REQUIRED = "SELLER_REQUIRED";
	/** B7: the report's period ends before it starts (from, to). */
	public static final String REPORT_PERIOD = "SELLER_REPORT_PERIOD";

	private final int status;
	private final String code;
	private final Map<String, Object> params = new LinkedHashMap<>();

	public SellerRefusal(int status, String code, String message, Object... keysAndValues) {
		super(message);
		this.status = status;
		this.code = code;
		for (int i = 0; i + 1 < keysAndValues.length; i += 2) {
			if (keysAndValues[i + 1] != null) {
				params.put(String.valueOf(keysAndValues[i]), keysAndValues[i + 1]);
			}
		}
	}

	public static SellerRefusal badRequest(String code, String message, Object... keysAndValues) {
		return new SellerRefusal(400, code, message, keysAndValues);
	}

	public static SellerRefusal conflict(String code, String message, Object... keysAndValues) {
		return new SellerRefusal(409, code, message, keysAndValues);
	}

	public static SellerRefusal notFound(long id) {
		return new SellerRefusal(404, NOT_FOUND, "No seller " + id, "id", id);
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
