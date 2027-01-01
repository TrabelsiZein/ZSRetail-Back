package com.digithink.zsretail.erp.api;

/**
 * Code cleanup, step 2: what the ERP connector in effect can do, as the application asks it ({@link ErpAbilities}). Only
 * the abilities the code needs today.
 */
public enum ErpAbility {

	/**
	 * The head office keeps several points de stock in its own tables (ho_stock_point, ho_stock_point_item, the points
	 * page), filled by the single catalogue job SYNC_CATALOGUE (ErpCatalogueSync). Not "reads items by location": every
	 * connector may do that; this ability is about the head office tables and the single job. Was
	 * CATALOGUE_BY_STOCK_POINTS (code cleanup step 3).
	 */
	HEAD_OFFICE_STOCK_POINTS,

	/** Reading the ERP's supply invoices (ErpSupplyInvoiceImport), so a head office may set headoffice.supply.source=ERP. */
	SUPPLY_INVOICES,

	/**
	 * 3.1.1: posting the stores' orders as sales orders (ErpConnector.postSalesOrder, looked up first by their number)
	 * and reading the variants' stock for a store (fetchVariantStock), so a head office may set
	 * headoffice.storeorders.post=ERP.
	 */
	STORE_ORDERS,

	/**
	 * 3.1.1 (ParaFendri, step 6): posting a ticket with its lines in one call (ErpConnector.pushTicket), so the store's
	 * ticket export sends each ticket whole (all or nothing) instead of the header, the lines one by one, then the
	 * status (TicketExportService). Step 7: such a connector also makes the invoice of a ticket prepared for one
	 * (ErpConnector.requestInvoice), asked by the same export. 3.6.0: it posts a return whole too
	 * (ErpConnector.pushReturn, ReturnExportService), and a session with its payments (ErpConnector.pushClosing,
	 * SessionExportService).
	 */
	WHOLE_TICKET_EXPORT,

	/**
	 * 3.6.0 (Réception transfert): reading the ERP's transfers shipped to the store and not fully received
	 * (ErpConnector.fetchTransfersInTransit, fetchTransferInTransit), setting a line's quantity to receive
	 * (setTransferLineQuantityToReceive) and receiving a transfer (receiveTransfer), so a store whose supply is the ERP's
	 * may set transferreception.enabled=true. The ERP's page names are the connector's own.
	 */
	TRANSFER_RECEPTION,

	/**
	 * 3.6.0 (stock in all locations): reading one item's stock in every location of the ERP, live, on demand
	 * (ErpConnector.fetchLocationStock), so a store may set locationstock.enabled=true. Nothing is stored.
	 */
	LOCATION_STOCK,

	/**
	 * 3.14.0: reading the ERP's sales prices and discounts (ErpConnector.fetchSalesPrices, fetchSalesDiscounts), the job
	 * IMPORT_SALES_PRICES_AND_DISCOUNTS. Another connector answers none: the job is neither shown nor run.
	 */
	SALES_PRICES_AND_DISCOUNTS,

	/** 3.14.0: reading what was deleted in the ERP (ErpConnector.fetchDeletionLog), the job SYNC_ERP_DELETIONS; as above. */
	DELETION_LOG
}
