package com.digithink.zsretail.store.cashcount;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import com.digithink.zsretail.core.exception.CodedRefusal;

/**
 * 3.11.0: a refusal about the cash counted by notes and coins (the setting, the list, a count's detail), answered 400 with
 * its code ({"error", "code", "params"}). docs/modules/cash-count.md.
 */
public class CashCountRefusal extends IllegalStateException implements CodedRefusal {

	private static final long serialVersionUID = 1L;

	private final String code;
	private final transient Map<String, Object> params;

	/** {@code params}: name, value, name, value... */
	public CashCountRefusal(String code, String message, Object... params) {
		super(message);
		this.code = code;
		Map<String, Object> values = new LinkedHashMap<>();
		for (int i = 0; i + 1 < params.length; i += 2) {
			values.put((String) params[i], params[i + 1]);
		}
		this.params = Collections.unmodifiableMap(values);
	}

	@Override
	public String getCode() {
		return code;
	}

	@Override
	public Map<String, Object> getParams() {
		return params;
	}

	/** The body of the answer. */
	public Map<String, Object> body() {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("error", getMessage());
		body.put("code", code);
		body.put("params", params);
		return body;
	}
}
