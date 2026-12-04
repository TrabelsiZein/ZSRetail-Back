package com.digithink.zsretail.connector.parafendri.client;

import org.springframework.web.client.ResourceAccessException;

import com.digithink.zsretail.erp.api.ErpCallFailure;
import com.digithink.zsretail.erp.api.dto.ErpFailure;

/**
 * A read of a page failed (HTTP error, timeout, no answer) or did not give what was asked: the message names the page
 * and the HTTP status. No retry. 3.6.0: its failure read by the application through {@link ErpCallFailure} (stock in
 * all locations: unreachable or refused).
 */
public class ParafendriReadException extends RuntimeException implements ErpCallFailure {

	private static final long serialVersionUID = 1L;

	private final String page;
	/** The HTTP status of the answer; null when there was none (timeout, no answer) or the answer was a 200. */
	private final Integer status;

	/**
	 * 3.6.0: why it failed. By default: an HTTP answer is a refusal; no answer at all, the ERP not reached (a read: nothing
	 * was sent); a post that went out and got no answer in time says so ({@link #withFailure}).
	 */
	private ErpFailure failure;

	public ParafendriReadException(String page, Integer status, String message, Throwable cause) {
		super(message, cause);
		this.page = page;
		this.status = status;
		this.failure = status != null ? ErpFailure.REFUSED
				: cause instanceof ResourceAccessException ? ErpFailure.NOT_REACHABLE : ErpFailure.REFUSED;
	}

	@Override
	public ErpFailure getFailure() {
		return failure;
	}

	/** Sets {@link #getFailure()}; returns this exception. */
	public ParafendriReadException withFailure(ErpFailure failure) {
		this.failure = failure;
		return this;
	}

	/**
	 * 3.6.0: a post that got no HTTP answer: the ERP not reached when the connection itself failed (refused, a connection
	 * timeout, an unknown host: nothing was sent), else no answer in time after sending (a read timeout, the connection
	 * cut): it may have been done.
	 */
	public static ErpFailure ofPost(ResourceAccessException e) {
		for (Throwable cause = e; cause != null; cause = cause.getCause()) {
			if (cause instanceof java.net.ConnectException || cause instanceof java.net.UnknownHostException
					|| cause instanceof java.net.NoRouteToHostException
					|| cause instanceof org.apache.http.conn.ConnectTimeoutException) {
				return ErpFailure.NOT_REACHABLE;
			}
			if (cause.getCause() == cause) {
				break;
			}
		}
		return ErpFailure.NO_ANSWER;
	}

	public String getPage() {
		return page;
	}

	public Integer getStatus() {
		return status;
	}
}
