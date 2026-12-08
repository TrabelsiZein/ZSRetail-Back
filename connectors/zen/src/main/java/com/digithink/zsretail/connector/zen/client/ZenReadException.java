package com.digithink.zsretail.connector.zen.client;

import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;

import com.digithink.zsretail.erp.api.ErpCallFailure;
import com.digithink.zsretail.erp.api.dto.ErpFailure;

/**
 * A read of a page failed (HTTP error, timeout, no answer): the message names the page and the status. No retry. 3.7.0,
 * ZEN own stores (step Z4): also a write that failed (a ticket, an invoice, the invoice fields), and why, as
 * ParaFendri's ({@link ErpCallFailure}): an HTTP answer is a refusal; no answer at all, the ERP not reached; a post that
 * went out and got no answer in time says so ({@link #withFailure}, {@link #ofPost}).
 */
public class ZenReadException extends RuntimeException implements ErpCallFailure {

	private static final long serialVersionUID = 1L;

	private final String page;
	/** The HTTP status of the answer; null when there was none (timeout, no answer). */
	private final Integer status;
	private ErpFailure failure;

	/** The status read from the cause when it is an HTTP answer. */
	public ZenReadException(String page, String message, Throwable cause) {
		this(page, cause instanceof HttpStatusCodeException ? ((HttpStatusCodeException) cause).getRawStatusCode() : null,
				message, cause);
	}

	public ZenReadException(String page, Integer status, String message, Throwable cause) {
		super(message, cause);
		this.page = page;
		this.status = status;
		this.failure = status != null ? ErpFailure.REFUSED
				: cause instanceof ResourceAccessException ? ErpFailure.NOT_REACHABLE : ErpFailure.REFUSED;
	}

	public String getPage() {
		return page;
	}

	public Integer getStatus() {
		return status;
	}

	@Override
	public ErpFailure getFailure() {
		return failure;
	}

	/** Sets {@link #getFailure()}; returns this exception. */
	public ZenReadException withFailure(ErpFailure failure) {
		this.failure = failure;
		return this;
	}

	/**
	 * A post that got no HTTP answer: the ERP not reached when the connection itself failed (refused, a connection
	 * timeout, an unknown host: nothing was sent), else no answer in time after sending (it may have been done).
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
}
