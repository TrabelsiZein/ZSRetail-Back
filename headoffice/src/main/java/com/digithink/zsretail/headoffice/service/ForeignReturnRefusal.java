package com.digithink.zsretail.headoffice.service;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 3.7.0, exchange step 2, part 2b: a refusal of GET /ho/tickets/{number} or POST /ho/returns/live, with its HTTP status,
 * its code (the store shows its own message for each) and its parameters. Answered as {error, code, params}.
 */
public class ForeignReturnRefusal extends RuntimeException {

	private static final long serialVersionUID = 1L;

	private final int status;
	private final String code;
	private final Map<String, Object> params;

	public ForeignReturnRefusal(int status, String code, String message) {
		this(status, code, message, Collections.emptyMap());
	}

	public ForeignReturnRefusal(int status, String code, String message, Map<String, Object> params) {
		super(message);
		this.status = status;
		this.code = code;
		this.params = Collections.unmodifiableMap(new LinkedHashMap<>(params));
	}

	public int getStatus() {
		return status;
	}

	public String getCode() {
		return code;
	}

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
