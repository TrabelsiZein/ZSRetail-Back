package com.digithink.zsretail.erp.api;

import java.util.List;

/**
 * Code cleanup step 5.8d: what a connector reads of the store's location, answered by the application (in core): the
 * General Setup DEFAULT_LOCATION and the responsibility centres of the locations marked default.
 */
public interface ErpStoreLocation {

	/** General Setup DEFAULT_LOCATION, as stored: null when there is none. */
	String defaultLocationCode();

	/**
	 * The responsibility centre of each location marked default, in the order the application reads them (a centre may
	 * be null); empty when no location is marked default.
	 */
	List<String> defaultResponsibilityCenters();

	/**
	 * 3.7.0 (ZEN own stores, one reference point de stock): the location whose stockPoints rows the store's catalogue
	 * was last read from with success, General Setup ERP_SYNC_ITEMS_REFERENCE; null when none was saved (the store's own
	 * code was used). A connector that has no reference never calls it: the default answers null and saves nothing.
	 */
	default String lastItemsReference() {
		return null;
	}

	/** 3.7.0: saves {@link #lastItemsReference()}. The default saves nothing. */
	default void saveLastItemsReference(String locationCode) {
	}
}
