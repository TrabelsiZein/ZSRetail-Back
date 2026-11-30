package com.digithink.zsretail.erp.api;

import java.time.LocalDateTime;

/**
 * 3.6.0: one HTTP call to the ERP, as {@link ErpCallRecorder} saw it: what the communications log writes, one row per
 * call. The bodies are text, cut at {@link ErpCallRecorder#MAX_BODY_CHARS}; a binary body is described, not copied.
 */
public final class ErpHttpCall {

	private final String method;
	private final String url;
	/** Null: no answer (not reachable, timeout). */
	private final Integer status;
	private final LocalDateTime startedAt;
	private final long durationMs;
	private final String requestBody;
	private final String responseBody;
	/** The exception when there was no answer; null otherwise. */
	private final String error;

	public ErpHttpCall(String method, String url, Integer status, LocalDateTime startedAt, long durationMs,
			String requestBody, String responseBody, String error) {
		this.method = method;
		this.url = url;
		this.status = status;
		this.startedAt = startedAt;
		this.durationMs = durationMs;
		this.requestBody = requestBody;
		this.responseBody = responseBody;
		this.error = error;
	}

	public String getMethod() {
		return method;
	}

	public String getUrl() {
		return url;
	}

	public Integer getStatus() {
		return status;
	}

	public LocalDateTime getStartedAt() {
		return startedAt;
	}

	public long getDurationMs() {
		return durationMs;
	}

	public String getRequestBody() {
		return requestBody;
	}

	public String getResponseBody() {
		return responseBody;
	}

	public String getError() {
		return error;
	}

	/** An answer in 2xx. */
	public boolean isSuccess() {
		return status != null && status >= 200 && status < 300;
	}
}
