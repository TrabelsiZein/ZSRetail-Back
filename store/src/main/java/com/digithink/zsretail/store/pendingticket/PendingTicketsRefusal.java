package com.digithink.zsretail.store.pendingticket;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import com.digithink.zsretail.core.exception.CodedRefusal;

/**
 * 3.9.1: a refusal about the pending tickets ({@link PendingTickets}): answered 409 by the save of a ticket on hold, 400 by
 * General setup, with its code ({"error", "code", "params"}). docs/modules/pending-tickets.md.
 */
public class PendingTicketsRefusal extends IllegalStateException implements CodedRefusal {

	private static final long serialVersionUID = 1L;

	private final String code;

	public PendingTicketsRefusal(String code, String message) {
		super(message);
		this.code = code;
	}

	@Override
	public String getCode() {
		return code;
	}

	@Override
	public Map<String, Object> getParams() {
		return Collections.emptyMap();
	}

	/** The body of the answer. */
	public Map<String, Object> body() {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("error", getMessage());
		body.put("code", code);
		body.put("params", getParams());
		return body;
	}
}
