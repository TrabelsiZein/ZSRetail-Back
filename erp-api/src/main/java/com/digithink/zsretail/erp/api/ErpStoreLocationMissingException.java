package com.digithink.zsretail.erp.api;

/**
 * 3.7.0: a read refused before any call because the store's location (General Setup DEFAULT_LOCATION) is not chosen yet.
 * A warning like its parent (a job's run ends WARNING), and a kind of its own so that a screen reading the ERP live says
 * "choose the store's location in General setup" instead of "the ERP could not be reached": nothing was tried, trying
 * again changes nothing. Thrown by the ZEN and ParaFendri transfer reads.
 */
public class ErpStoreLocationMissingException extends ErpSyncWarningException {

	public ErpStoreLocationMissingException(String message) {
		super(message);
	}
}
