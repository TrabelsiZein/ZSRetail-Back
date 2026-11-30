package com.digithink.zsretail.erp.api.dto;

/**
 * 3.6.0: why a call to the ERP failed, as far as the connector can tell (ErpOperationResult.getFailure). The store's
 * "invoice now" answers by it: queued, uncertain or refused.
 */
public enum ErpFailure {

	/** The ERP was not reached (no connection, a connection timeout, a read before anything was sent): nothing done. */
	NOT_REACHABLE,

	/** Sent, but no answer in time: the ERP may have done it. */
	NO_ANSWER,

	/** The ERP answered with a refusal (an HTTP error, its own text), or the connector refused before sending. */
	REFUSED
}
