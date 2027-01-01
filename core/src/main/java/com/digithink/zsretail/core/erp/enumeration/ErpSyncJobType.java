package com.digithink.zsretail.core.erp.enumeration;

import com.digithink.zsretail.erp.api.ErpAbility;

/**
 * Job types representing scheduled ERP synchronization routines.
 */
public enum ErpSyncJobType {
	/**
	 * 3.1.1: the catalogue in one run, in a fixed order (catégories, families, sub-families, sections, items, barcodes),
	 * the first failing part stopping the run (ImportCatalogueJob). Replaced the four jobs IMPORT_ITEM_FAMILIES,
	 * IMPORT_ITEM_SUBFAMILIES, IMPORT_ITEMS and IMPORT_ITEM_BARCODES (their rows converted by ErpSyncJobTypesUpgrade).
	 */
	IMPORT_CATALOGUE,
	IMPORT_LOCATIONS,
	IMPORT_CUSTOMERS,
	IMPORT_SALES_PRICES_AND_DISCOUNTS,
	EXPORT_TICKETS,
	EXPORT_RETURNS,
	EXPORT_SESSIONS,
	SYNC_ERP_DELETIONS,
	/** Invoices from the ERP: the franchise invoices by number (a head office with headoffice.supply.source=ERP). */
	IMPORT_SUPPLY_INVOICES,
	/**
	 * Release 2.2: the whole catalogue in one run (families, sub-families, the items of every point de stock, barcodes), on a
	 * head office whose catalogue comes from the ERP through the navpospages connector only (ErpCatalogueSync).
	 */
	SYNC_CATALOGUE,
	/**
	 * 3.1.1: the stores' orders posted into the ERP as sales orders (a head office with headoffice.storeorders.post=ERP,
	 * ErpStoreOrderPosting).
	 */
	POST_STORE_ORDERS;

	/** 3.14.0: it sends documents to the ERP: a head office turns it on in a store only once confirmed, and never copies it. */
	public boolean isExport() {
		return this == EXPORT_TICKETS || this == EXPORT_RETURNS || this == EXPORT_SESSIONS || this == POST_STORE_ORDERS;
	}

	/** 3.14.0: without this ability of the connector the job does nothing (ApplicationModeService.ignoresErpJob); null: every one does it. */
	public ErpAbility getNeeds() {
		return this == IMPORT_SALES_PRICES_AND_DISCOUNTS ? ErpAbility.SALES_PRICES_AND_DISCOUNTS
				: this == SYNC_ERP_DELETIONS ? ErpAbility.DELETION_LOG : null;
	}
}

