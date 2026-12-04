package com.digithink.zsretail.erp.api;

import com.digithink.zsretail.erp.api.dto.ErpFailure;

/**
 * 3.6.0 (stock in all locations): an exception of a connector that says why its call to the ERP failed, so the
 * application answers by it without naming the connector: not reached (or no answer) is "the ERP could not be reached",
 * refused is "the ERP refused". A connector's read exception implements it; one that does not is read by its cause.
 */
public interface ErpCallFailure {

	/** Why the call failed; never null. */
	ErpFailure getFailure();
}
