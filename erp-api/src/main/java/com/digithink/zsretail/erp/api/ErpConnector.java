package com.digithink.zsretail.erp.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import com.digithink.zsretail.erp.api.dto.ErpCustomerDTO;
import com.digithink.zsretail.erp.api.dto.ErpDeletionLogEntryDTO;
import com.digithink.zsretail.erp.api.dto.ErpInvoiceResult;
import com.digithink.zsretail.erp.api.dto.ErpItemBarcodeDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemCategoryDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemFamilyDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemSectionDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemSubFamilyDTO;
import com.digithink.zsretail.erp.api.dto.ErpLocationDTO;
import com.digithink.zsretail.erp.api.dto.ErpLocationStockDTO;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.erp.api.dto.ErpPaymentHeaderDTO;
import com.digithink.zsretail.erp.api.dto.ErpPaymentLineDTO;
import com.digithink.zsretail.erp.api.dto.ErpReturnDTO;
import com.digithink.zsretail.erp.api.dto.ErpReturnLineDTO;
import com.digithink.zsretail.erp.api.dto.ErpSalesDiscountDTO;
import com.digithink.zsretail.erp.api.dto.ErpSalesOrderDTO;
import com.digithink.zsretail.erp.api.dto.ErpSalesOrderResult;
import com.digithink.zsretail.erp.api.dto.ErpSalesPriceDTO;
import com.digithink.zsretail.erp.api.dto.ErpSessionDTO;
import com.digithink.zsretail.erp.api.dto.ErpSupplyInvoiceDTO;
import com.digithink.zsretail.erp.api.dto.ErpSyncFilter;
import com.digithink.zsretail.erp.api.dto.ErpTicketDTO;
import com.digithink.zsretail.erp.api.dto.ErpTicketLineDTO;
import com.digithink.zsretail.erp.api.dto.ErpTransferOrderDTO;
import com.digithink.zsretail.erp.api.dto.ErpTransferReceiptResult;
import com.digithink.zsretail.erp.api.dto.ErpVariantStockDTO;
import com.digithink.zsretail.erp.api.dto.PullOperationResult;

/**
 * Contract to be implemented by ERP-specific connectors.
 */
public interface ErpConnector {

	/**
	 * 3.1.1 (the catalogue job IMPORT_CATALOGUE): the catégories, the top level of the tree above the families, for a
	 * connector whose ERP has one. None by default: the job then imports no catégorie and logs no read.
	 */
	default List<ErpItemCategoryDTO> fetchItemCategories(ErpSyncFilter filter) {
		return Collections.emptyList();
	}

	List<ErpItemFamilyDTO> fetchItemFamilies(ErpSyncFilter filter);

	List<ErpItemSubFamilyDTO> fetchItemSubFamilies(ErpSyncFilter filter);

	/**
	 * 3.1.1 (the catalogue job IMPORT_CATALOGUE): the sections, the level below the sub-families, for a connector whose ERP
	 * has one. None by default, as {@link #fetchItemCategories}.
	 */
	default List<ErpItemSectionDTO> fetchItemSections(ErpSyncFilter filter) {
		return Collections.emptyList();
	}

	List<ErpItemDTO> fetchItems(ErpSyncFilter filter);

	List<ErpItemBarcodeDTO> fetchItemBarcodes(ErpSyncFilter filter);

	List<ErpLocationDTO> fetchLocations(ErpSyncFilter filter);

	List<ErpCustomerDTO> fetchCustomers(ErpSyncFilter filter);

	List<ErpSalesPriceDTO> fetchSalesPrices(ErpSyncFilter filter);

	List<ErpSalesDiscountDTO> fetchSalesDiscounts(ErpSyncFilter filter);

	/**
	 * Fetch deletion log entries from ERP (e.g. Business Central Log API). Used to
	 * remove from POS the records that were deleted in ERP.
	 */
	List<ErpDeletionLogEntryDTO> fetchDeletionLog(ErpSyncFilter filter);

	/**
	 * Code cleanup, step 2: the erp_external_id of the sales price a deletion log entry removes, as this connector built
	 * it at the import; null when the entry is not a sales price (or the connector has no deletion log).
	 */
	default String deletedSalesPriceExternalId(ErpDeletionLogEntryDTO entry) {
		return null;
	}

	/**
	 * Code cleanup, step 2: the erp_external_id of the sales discount a deletion log entry removes, as this connector
	 * built it at the import; null when the entry is not a sales discount (or the connector has no deletion log).
	 */
	default String deletedSalesDiscountExternalId(ErpDeletionLogEntryDTO entry) {
		return null;
	}

	/**
	 * Get the result metadata from the last pull operation (for logging purposes).
	 * This should be called immediately after a fetch operation within the same
	 * thread. Returns null if no pull operation was performed or if metadata is not
	 * available.
	 */
	/**
	 * Invoices from the ERP: the posted invoices to franchise stores after the highest number the head office has of each
	 * year, by year prefix (FVV26 -> FVV26000000123). Only the navpospages connector reads them; every other connector
	 * answers none.
	 */
	default List<ErpSupplyInvoiceDTO> fetchSupplyInvoices(Map<String, String> highestByYear) {
		return Collections.emptyList();
	}

	/**
	 * Code cleanup, step 2: the seller the head office names on the stores' purchase invoices copied from the ERP's
	 * invoices, as this connector's settings give it; null when the connector reads no invoices (the head office then
	 * uses its default).
	 */
	default String supplyInvoiceSellerName() {
		return null;
	}

	/** 2.2.1: the same invoices, given by number (read again). Only the navpospages connector reads them. */
	default List<ErpSupplyInvoiceDTO> fetchSupplyInvoicesByNumbers(List<String> numbers) {
		return Collections.emptyList();
	}

	/** 3.1.1 (store orders): the text of the two defaults below. */
	String STORE_ORDERS_NOT_SUPPORTED = "The ERP connector in effect does not take the stores' orders";

	/**
	 * 3.1.1 (store orders): the ERP's stock of every variant of an ERP item number for a store, read now: its location
	 * (the store code) and its ERP customer number, each connector reading what its ERP filters by (ZEN: the customer).
	 * Only a connector with ErpAbility.STORE_ORDERS reads it; every other one throws {@link ErpNotSupportedException}.
	 */
	default List<ErpVariantStockDTO> fetchVariantStock(String itemNo, String locationCode, String customerNo) {
		throw new ErpNotSupportedException(STORE_ORDERS_NOT_SUPPORTED + " (no variant stock).");
	}

	/**
	 * 3.1.1 (store orders): posts a store's order as a sales order of the ERP; success with the ERP's order number as the
	 * external reference. The connector first looks up an order of the same externalDocumentNo and answers its number
	 * when there is one (never a second order). The result carries the ERP's answer: its message on the order and, per
	 * line, the quantity accepted and its message. Only a connector with ErpAbility.STORE_ORDERS posts; every other one
	 * answers a failure.
	 */
	default ErpSalesOrderResult postSalesOrder(ErpSalesOrderDTO order) {
		return ErpSalesOrderResult.of(ErpOperationResult.failure(STORE_ORDERS_NOT_SUPPORTED + "."));
	}

	default PullOperationResult<?> getLastPullOperationResult() {
		return null;
	}

	/**
	 * Clear the stored pull operation result metadata (should be called after
	 * logging). Default implementation does nothing - connectors that store
	 * metadata should override this.
	 */
	default void clearLastPullOperationResult() {
		// Default: no-op
	}

	ErpOperationResult pushTicket(ErpTicketDTO ticket);

	/**
	 * Push ticket header to ERP and return external reference (document number)
	 */
	ErpOperationResult pushTicketHeader(ErpTicketDTO ticket);

	/**
	 * Push a single ticket line to ERP
	 */
	ErpOperationResult pushTicketLine(ErpTicketDTO ticket, String externalReference, ErpTicketLineDTO line);

	/**
	 * Update ticket status in ERP (e.g., POS_Order flag). Optional POS_Invoice, Fiscal_Registration and Bill_to_Name_2 when preparing invoice.
	 */
	ErpOperationResult updateTicketStatus(String externalReference, boolean posOrder, Boolean posInvoice, String fiscalRegistration, String billToName2);

	/** Delegates to full signature with null invoice fields */
	default ErpOperationResult updateTicketStatus(String externalReference, boolean posOrder) {
		return updateTicketStatus(externalReference, posOrder, null, null, null);
	}

	/** Delegates to full signature with null billToName2 */
	default ErpOperationResult updateTicketStatus(String externalReference, boolean posOrder, Boolean posInvoice, String fiscalRegistration) {
		return updateTicketStatus(externalReference, posOrder, posInvoice, fiscalRegistration, null);
	}

	/**
	 * 3.1.1 (ParaFendri, step 7): the invoice of a ticket already in the ERP (its document number, the external
	 * reference), asked once the ticket was prepared for an invoice: the ERP's invoice number and its PDF. Part of
	 * ErpAbility.WHOLE_TICKET_EXPORT (a connector posting tickets whole answers it); every other one throws {@link
	 * ErpNotSupportedException} (EMTOP marks the invoice through updateTicketStatus).
	 */
	default ErpInvoiceResult requestInvoice(String externalReference, String fiscalRegistration,
			String invoiceCustomerName) {
		throw new ErpNotSupportedException("The ERP connector in effect does not make the tickets' invoices.");
	}

	/**
	 * Push payment header to ERP and return external reference (document number)
	 */
	ErpOperationResult pushPaymentHeader(ErpPaymentHeaderDTO headerDTO);

	/**
	 * Push a single payment line to ERP
	 */
	ErpOperationResult pushPaymentLine(String paymentHeaderDocNo, ErpPaymentLineDTO lineDTO);

	/**
	 * Push return header to ERP and return external reference (document number)
	 * TODO: Implement with Dynamics NAV later
	 */
	default ErpOperationResult pushReturnHeader(ErpReturnDTO returnDTO) {
		// Stub implementation - to be implemented with NAV later
		return ErpOperationResult.failure("Return export not yet implemented");
	}

	/**
	 * Push a single return line to ERP TODO: Implement with Dynamics NAV later
	 */
	default ErpOperationResult pushReturnLine(ErpReturnDTO returnDTO, String externalReference,
			ErpReturnLineDTO lineDTO) {
		// Stub implementation - to be implemented with NAV later
		return ErpOperationResult.failure("Return line export not yet implemented");
	}

	/**
	 * 3.6.0 (ParaFendri returns): a return with all its lines in one call, all or nothing; success carries the ERP's
	 * document number (the external reference). Part of ErpAbility.WHOLE_TICKET_EXPORT (a connector posting tickets
	 * whole posts returns whole too); every other one throws {@link ErpNotSupportedException} (EMTOP sends the header,
	 * the lines one by one, then the status).
	 */
	default ErpOperationResult pushReturn(ErpReturnDTO returnDTO) {
		throw new ErpNotSupportedException("The ERP connector in effect does not post a return whole.");
	}

	/**
	 * 3.6.0 (ParaFendri's posClosings): a session and its payments (ErpSessionDTO.payments) in one call, all or
	 * nothing; success carries the external reference. Part of ErpAbility.WHOLE_TICKET_EXPORT; every other connector
	 * throws {@link ErpNotSupportedException} (EMTOP sends the session, then the payment headers and lines).
	 */
	default ErpOperationResult pushClosing(ErpSessionDTO sessionDTO) {
		throw new ErpNotSupportedException("The ERP connector in effect does not post a session whole.");
	}

	/**
	 * Update return header status in ERP (e.g. POS_Order = true after all lines are synched).
	 */
	ErpOperationResult updateReturnStatus(String externalReference, boolean posOrder);

	/**
	 * Push cashier session to ERP and return external reference (document number)
	 */
	default ErpOperationResult pushSession(ErpSessionDTO sessionDTO) {
		// Stub implementation - to be implemented with NAV later
		return ErpOperationResult.failure("Session export not yet implemented");
	}

	// ─── 3.6.0, Réception transfert (ErpAbility.TRANSFER_RECEPTION) ────────────

	/** 3.6.0 (Réception transfert): the text of the four defaults below. */
	String TRANSFER_RECEPTION_NOT_SUPPORTED = "The ERP connector in effect does not receive transfers";

	/**
	 * 3.6.0 (Réception transfert): the ERP's transfers shipped to the store (its location, read by the connector) and not
	 * fully received, their headers only (no lines), read now. A failed read throws (its message names the page).
	 * Only a connector with ErpAbility.TRANSFER_RECEPTION reads them; every other one throws {@link
	 * ErpNotSupportedException}.
	 */
	default List<ErpTransferOrderDTO> fetchTransfersInTransit() {
		throw new ErpNotSupportedException(TRANSFER_RECEPTION_NOT_SUPPORTED + " (no transfers read).");
	}

	/**
	 * 3.6.0 (Réception transfert): one transfer of this number shipped to the store, with every line the ERP gives, read
	 * now; null when the ERP lists none (never shipped to this store, or fully received: gone). A failed read throws.
	 * Only a connector with ErpAbility.TRANSFER_RECEPTION reads it; every other one throws {@link
	 * ErpNotSupportedException}.
	 */
	default ErpTransferOrderDTO fetchTransferInTransit(String transferNo) {
		throw new ErpNotSupportedException(TRANSFER_RECEPTION_NOT_SUPPORTED + " (no transfer read).");
	}

	/**
	 * 3.6.0 (Réception transfert): the quantity the next reception receives on one line of a transfer (between 0 and its
	 * quantity in transit), by the ERP's identities of the transfer and the line. Safe to repeat. The result carries the
	 * ERP's refusal text and {@link ErpOperationResult#getFailure()}. Only a connector with
	 * ErpAbility.TRANSFER_RECEPTION sets it; every other one throws {@link ErpNotSupportedException}.
	 */
	default ErpOperationResult setTransferLineQuantityToReceive(String transferId, String lineId, BigDecimal quantity) {
		throw new ErpNotSupportedException(TRANSFER_RECEPTION_NOT_SUPPORTED + " (no quantity set).");
	}

	/**
	 * 3.6.0 (Réception transfert): the transfer of this number received in the ERP on that date, each line for its
	 * quantity to receive; all or nothing. NOT safe to repeat: after a failure NO_ANSWER the ERP may have received it, so
	 * the transfer is read again first. Only a connector with ErpAbility.TRANSFER_RECEPTION receives; every other one
	 * throws {@link ErpNotSupportedException}.
	 */
	default ErpTransferReceiptResult receiveTransfer(String transferNo, LocalDate postingDate) {
		throw new ErpNotSupportedException(TRANSFER_RECEPTION_NOT_SUPPORTED + " (nothing received).");
	}

	// ─── 3.6.0, stock in all locations (ErpAbility.LOCATION_STOCK) ────────────

	/** 3.6.0 (stock in all locations): the text of the default below. */
	String LOCATION_STOCK_NOT_SUPPORTED = "The ERP connector in effect does not read the stock of every location";

	/**
	 * 3.6.0 (stock in all locations): the ERP's stock of this item number in every location of the ERP, one row per
	 * location, read now (never stored). A failed read throws. Only a connector with ErpAbility.LOCATION_STOCK reads it;
	 * every other one throws {@link ErpNotSupportedException}.
	 */
	default List<ErpLocationStockDTO> fetchLocationStock(String itemNo) {
		throw new ErpNotSupportedException(LOCATION_STOCK_NOT_SUPPORTED + ".");
	}
}
