package com.digithink.zsretail.connector.zen.connector;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.connector.zen.ZenConnectorDescriptor;
import com.digithink.zsretail.connector.zen.sync.ZenInvoices;
import com.digithink.zsretail.connector.zen.sync.ZenStoreOrders;
import com.digithink.zsretail.connector.zen.sync.ZenStoreReads;
import com.digithink.zsretail.connector.zen.sync.ZenStoreSales;
import com.digithink.zsretail.connector.zen.sync.ZenStoreTransfers;
import com.digithink.zsretail.erp.api.CatalogueRun;
import com.digithink.zsretail.erp.api.ConditionalOnErpConnector;
import com.digithink.zsretail.erp.api.ErpCategories;
import com.digithink.zsretail.erp.api.ErpConnector;
import com.digithink.zsretail.erp.api.dto.ErpCustomerDTO;
import com.digithink.zsretail.erp.api.dto.ErpDeletionLogEntryDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemBarcodeDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemCategoryDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemFamilyDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemSectionDTO;
import com.digithink.zsretail.erp.api.dto.ErpInvoiceResult;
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
 * Item variants (ZEN), step 8: the ERP connector of ZEN's NAV. Read only on the franchise head office (but the stores'
 * orders, 3.1.1); 3.7.0, a ZEN own store posts its tickets and asks their invoices (steps Z4 and Z5), its returns and
 * its closings with their payments (Z6 and Z7), reads the stock of every location and receives its transfers (Z8 and
 * Z9). Exists only with
 * erp.connector=zen, on a head office whose catalogue only comes from the ERP (ZenStartupCheck); then the only
 * ErpConnector bean. The catalogue is read by the engine's single job SYNC_CATALOGUE through
 * {@code ZenCatalogueSource}: the catalogue fetches of this interface answer none, as every other fetch but the
 * invoices; every push or update answers a failure (3.1.1: but the stores' orders, {@link ZenStoreOrders}). Step 9: the supply invoices ({@link ZenInvoices}, run by the head
 * office's job IMPORT_SUPPLY_INVOICES when headoffice.supply.source=ERP), each run's summary kept for the
 * communications log as Happyness's. 3.7.0, ZEN own stores (steps Z2 and Z3): on a store on the ERP, the reads of the
 * store's jobs, its locations, its customer and the catalogue of IMPORT_CATALOGUE ({@link ZenStoreReads}); on the
 * franchise head office, those fetches answer none as before.
 */
@Component
@ConditionalOnErpConnector(ZenConnectorDescriptor.NAME)
public class ZenConnector implements ErpConnector {

	static final String READ_ONLY = "The zen ERP connector does not send this to the ERP: nothing was sent.";

	/** Step 9: the supply invoices of ZEN's NAV (salesInvoices of its franchise API). */
	private final ZenInvoices invoices;

	/** The summary of the last fetch of this thread, for the communications log (as the other connectors). */
	private static final ThreadLocal<PullOperationResult<?>> LAST_PULL = new ThreadLocal<>();

	/** 3.1.1: the stores' orders (variant stock, sales orders); null in the tests of the invoices. */
	private final ZenStoreOrders orders;

	/** 3.7.0, steps Z2 and Z3: the reads of a ZEN own store; null on the franchise head office (none answered). */
	private final ZenStoreReads storeReads;

	/** 3.7.0, steps Z4 to Z7: a ZEN own store's tickets, invoices, returns and closings; null on the franchise head office. */
	private final ZenStoreSales storeSales;
	/** 3.7.0, step Z9: a ZEN own store's transfer reception; null on the franchise head office. */
	private final ZenStoreTransfers storeTransfers;

	/**
	 * 3.7.0, step Z1: the supply invoices exist on the franchise head office only (ZenHeadOfficeCondition); a ZEN own
	 * store has none, and answers none (the defaults of ErpConnector).
	 */
	@Autowired
	public ZenConnector(ObjectProvider<ZenInvoices> invoices, ZenStoreOrders orders,
			ObjectProvider<ZenStoreReads> storeReads, ObjectProvider<ZenStoreSales> storeSales,
			ObjectProvider<ZenStoreTransfers> storeTransfers) {
		this(invoices.getIfAvailable(), orders, storeReads.getIfAvailable(), storeSales.getIfAvailable(),
				storeTransfers.getIfAvailable());
	}

	/** With the supply invoices given (null: none) and the stores' orders; no store reads (the head office). */
	public ZenConnector(ZenInvoices invoices, ZenStoreOrders orders) {
		this(invoices, orders, null);
	}

	/** With the supply invoices (null: none), the stores' orders and a ZEN own store's reads (null: none). */
	public ZenConnector(ZenInvoices invoices, ZenStoreOrders orders, ZenStoreReads storeReads) {
		this(invoices, orders, storeReads, null);
	}

	/** With a ZEN own store's tickets and invoices too (null: none, every push a failure). */
	public ZenConnector(ZenInvoices invoices, ZenStoreOrders orders, ZenStoreReads storeReads,
			ZenStoreSales storeSales) {
		this(invoices, orders, storeReads, storeSales, null);
	}

	/** With a ZEN own store's transfer reception too (null: none, not supported). */
	public ZenConnector(ZenInvoices invoices, ZenStoreOrders orders, ZenStoreReads storeReads,
			ZenStoreSales storeSales, ZenStoreTransfers storeTransfers) {
		this.invoices = invoices;
		this.orders = orders;
		this.storeReads = storeReads;
		this.storeSales = storeSales;
		this.storeTransfers = storeTransfers;
	}

	/** Without the stores' orders: used by the tests of the invoices. */
	public ZenConnector(ZenInvoices invoices) {
		this(invoices, null);
	}

	/**
	 * 3.1.1: NAV's stock of the variants of an item for the store's ERP customer ({@link ZenStoreOrders#variantStock};
	 * ZEN's page has no location).
	 */
	@Override
	public List<ErpVariantStockDTO> fetchVariantStock(String itemNo, String locationCode, String customerNo) {
		if (orders == null) {
			return ErpConnector.super.fetchVariantStock(itemNo, locationCode, customerNo);
		}
		return orders.variantStock(itemNo, customerNo);
	}

	/** 3.1.1: a store's order as NAV's sales order, looked up first ({@link ZenStoreOrders#post}). */
	@Override
	public ErpSalesOrderResult postSalesOrder(ErpSalesOrderDTO order) {
		if (orders == null) {
			return ErpConnector.super.postSalesOrder(order);
		}
		return orders.post(order);
	}

	/** Step 9: erp.zen.invoices.seller-name, read by the head office through the connector. */
	@Override
	public String supplyInvoiceSellerName() {
		return invoices == null ? ErpConnector.super.supplyInvoiceSellerName() : invoices.sellerName();
	}

	/** Step 9: the stores' invoices after the highest number of each year ({@link ZenInvoices#invoices}). */
	@Override
	public List<ErpSupplyInvoiceDTO> fetchSupplyInvoices(Map<String, String> highestByYear) {
		if (invoices == null) {
			return ErpConnector.super.fetchSupplyInvoices(highestByYear);
		}
		return changes(() -> invoices.invoices(highestByYear));
	}

	/** Step 9: given invoices again, by number ({@link ZenInvoices#invoicesByNumbers}). */
	@Override
	public List<ErpSupplyInvoiceDTO> fetchSupplyInvoicesByNumbers(List<String> numbers) {
		if (invoices == null) {
			return ErpConnector.super.fetchSupplyInvoicesByNumbers(numbers);
		}
		return changes(() -> invoices.invoicesByNumbers(numbers));
	}

	/** One run: the rows handed to the import; its summary kept for the communications log. */
	private <T> List<T> changes(Supplier<CatalogueRun<T>> run) {
		LAST_PULL.remove();
		CatalogueRun<T> result = run.get();
		LAST_PULL.set(new PullOperationResult<>(result.getHanded(), result.getUrl(), result.getSummary()));
		return result.getHanded();
	}

	@Override
	public PullOperationResult<?> getLastPullOperationResult() {
		return LAST_PULL.get();
	}

	@Override
	public void clearLastPullOperationResult() {
		LAST_PULL.remove();
	}

	/**
	 * On the franchise head office the catalogue is read by the engine's single job, not through these fetches: none,
	 * no summary. 3.7.0, step Z3: on a ZEN own store, the job IMPORT_CATALOGUE's reads ({@link ZenStoreReads}).
	 */
	@Override
	public List<ErpItemCategoryDTO> fetchItemCategories(ErpSyncFilter filter) {
		if (storeReads == null) {
			return ErpConnector.super.fetchItemCategories(filter);
		}
		return storeReads.level("catégories", ErpCategories::getCategories, LAST_PULL::set);
	}

	@Override
	public List<ErpItemFamilyDTO> fetchItemFamilies(ErpSyncFilter filter) {
		if (storeReads == null) {
			LAST_PULL.remove(); // no run: nothing for the communications log
			return Collections.emptyList();
		}
		return storeReads.level("familles", ErpCategories::getFamilies, LAST_PULL::set);
	}

	@Override
	public List<ErpItemSubFamilyDTO> fetchItemSubFamilies(ErpSyncFilter filter) {
		if (storeReads == null) {
			LAST_PULL.remove(); // no run: nothing for the communications log
			return Collections.emptyList();
		}
		return storeReads.level("sous-familles", ErpCategories::getSubFamilies, LAST_PULL::set);
	}

	@Override
	public List<ErpItemSectionDTO> fetchItemSections(ErpSyncFilter filter) {
		if (storeReads == null) {
			return ErpConnector.super.fetchItemSections(filter);
		}
		return storeReads.level("sections", ErpCategories::getSections, LAST_PULL::set);
	}

	@Override
	public List<ErpItemDTO> fetchItems(ErpSyncFilter filter) {
		if (storeReads == null) {
			LAST_PULL.remove(); // no run: nothing for the communications log
			return Collections.emptyList();
		}
		return storeReads.items(filter == null ? null : filter.getUpdatedAfter(), LAST_PULL::set);
	}

	@Override
	public List<ErpItemBarcodeDTO> fetchItemBarcodes(ErpSyncFilter filter) {
		if (storeReads == null) {
			LAST_PULL.remove(); // no run: nothing for the communications log
			return Collections.emptyList();
		}
		return storeReads.barcodes(filter == null ? null : filter.getUpdatedAfter(), LAST_PULL::set);
	}

	/**
	 * 3.7.0, step Z8: a ZEN own store's item in every location, read now ({@link ZenStoreReads#locationStock}: itemNo
	 * and variantCode); elsewhere as before (not supported).
	 */
	@Override
	public List<ErpLocationStockDTO> fetchLocationStock(String itemNo) {
		return storeReads == null ? ErpConnector.super.fetchLocationStock(itemNo)
				: storeReads.locationStock(itemNo, LAST_PULL::set);
	}

	/** 3.7.0, step Z9: a ZEN own store's transfers in transit ({@link ZenStoreTransfers}); elsewhere not supported. */
	@Override
	public List<ErpTransferOrderDTO> fetchTransfersInTransit() {
		return storeTransfers == null ? ErpConnector.super.fetchTransfersInTransit()
				: storeTransfers.transfersInTransit(LAST_PULL::set);
	}

	/** 3.7.0, step Z9: one transfer with its lines ({@link ZenStoreTransfers}); elsewhere not supported. */
	@Override
	public ErpTransferOrderDTO fetchTransferInTransit(String transferNo) {
		return storeTransfers == null ? ErpConnector.super.fetchTransferInTransit(transferNo)
				: storeTransfers.transferInTransit(transferNo, LAST_PULL::set);
	}

	/** 3.7.0, step Z9: a line's quantity to receive, by its own id ({@link ZenStoreTransfers}); elsewhere not supported. */
	@Override
	public ErpOperationResult setTransferLineQuantityToReceive(String transferId, String lineId, BigDecimal quantity) {
		return storeTransfers == null
				? ErpConnector.super.setTransferLineQuantityToReceive(transferId, lineId, quantity)
				: storeTransfers.setTransferLineQuantityToReceive(transferId, lineId, quantity);
	}

	/** 3.7.0, step Z9: the transfer received ({@link ZenStoreTransfers}); elsewhere not supported. */
	@Override
	public ErpTransferReceiptResult receiveTransfer(String transferNo, LocalDate postingDate) {
		return storeTransfers == null ? ErpConnector.super.receiveTransfer(transferNo, postingDate)
				: storeTransfers.receiveTransfer(transferNo, postingDate);
	}

	/** 3.7.0, step Z2: a ZEN own store's locations (the admin picks its own); none on the head office. */
	@Override
	public List<ErpLocationDTO> fetchLocations(ErpSyncFilter filter) {
		return storeReads == null ? Collections.emptyList() : storeReads.locations(LAST_PULL::set);
	}

	/** 3.7.0, step Z2: a ZEN own store's one customer (its location's); none on the head office. */
	@Override
	public List<ErpCustomerDTO> fetchCustomers(ErpSyncFilter filter) {
		return storeReads == null ? Collections.emptyList() : storeReads.customers(LAST_PULL::set);
	}

	@Override
	public List<ErpSalesPriceDTO> fetchSalesPrices(ErpSyncFilter filter) {
		return Collections.emptyList();
	}

	@Override
	public List<ErpSalesDiscountDTO> fetchSalesDiscounts(ErpSyncFilter filter) {
		return Collections.emptyList();
	}

	@Override
	public List<ErpDeletionLogEntryDTO> fetchDeletionLog(ErpSyncFilter filter) {
		return Collections.emptyList();
	}

	/** 3.7.0, step Z4: a ZEN own store's ticket, whole ({@link ZenStoreSales#pushTicket}); elsewhere a failure. */
	@Override
	public ErpOperationResult pushTicket(ErpTicketDTO ticket) {
		return storeSales == null ? ErpOperationResult.failure(READ_ONLY) : storeSales.pushTicket(ticket);
	}

	/** 3.7.0, step Z5: a ZEN own store's ticket invoiced ({@link ZenStoreSales#requestInvoice}); elsewhere none. */
	@Override
	public ErpInvoiceResult requestInvoice(String externalReference, String fiscalRegistration,
			String invoiceCustomerName) {
		return storeSales == null
				? ErpConnector.super.requestInvoice(externalReference, fiscalRegistration, invoiceCustomerName)
				: storeSales.requestInvoice(externalReference, fiscalRegistration, invoiceCustomerName);
	}

	@Override
	public ErpOperationResult pushTicketHeader(ErpTicketDTO ticket) {
		return ErpOperationResult.failure(READ_ONLY);
	}

	@Override
	public ErpOperationResult pushTicketLine(ErpTicketDTO ticket, String externalReference, ErpTicketLineDTO line) {
		return ErpOperationResult.failure(READ_ONLY);
	}

	@Override
	public ErpOperationResult updateTicketStatus(String externalReference, boolean posOrder, Boolean posInvoice,
			String fiscalRegistration, String billToName2) {
		return ErpOperationResult.failure(READ_ONLY);
	}

	@Override
	public ErpOperationResult pushPaymentHeader(ErpPaymentHeaderDTO headerDTO) {
		return ErpOperationResult.failure(READ_ONLY);
	}

	@Override
	public ErpOperationResult pushPaymentLine(String paymentHeaderDocNo, ErpPaymentLineDTO lineDTO) {
		return ErpOperationResult.failure(READ_ONLY);
	}

	/**
	 * 3.7.0, step Z6: a ZEN own store's return, whole ({@link ZenStoreSales#pushReturn}); elsewhere as before (not
	 * supported).
	 */
	@Override
	public ErpOperationResult pushReturn(ErpReturnDTO returnDTO) {
		return storeSales == null ? ErpConnector.super.pushReturn(returnDTO) : storeSales.pushReturn(returnDTO);
	}

	/**
	 * 3.7.0, step Z7: a ZEN own store's closing with its payments ({@link ZenStoreSales#pushClosing}); elsewhere as
	 * before (not supported).
	 */
	@Override
	public ErpOperationResult pushClosing(ErpSessionDTO sessionDTO) {
		return storeSales == null ? ErpConnector.super.pushClosing(sessionDTO) : storeSales.pushClosing(sessionDTO);
	}

	@Override
	public ErpOperationResult pushReturnHeader(ErpReturnDTO returnDTO) {
		return ErpOperationResult.failure(READ_ONLY);
	}

	@Override
	public ErpOperationResult pushReturnLine(ErpReturnDTO returnDTO, String externalReference, ErpReturnLineDTO lineDTO) {
		return ErpOperationResult.failure(READ_ONLY);
	}

	@Override
	public ErpOperationResult updateReturnStatus(String externalReference, boolean posOrder) {
		return ErpOperationResult.failure(READ_ONLY);
	}

	@Override
	public ErpOperationResult pushSession(ErpSessionDTO sessionDTO) {
		return ErpOperationResult.failure(READ_ONLY);
	}
}
