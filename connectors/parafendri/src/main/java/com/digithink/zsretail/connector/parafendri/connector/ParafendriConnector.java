package com.digithink.zsretail.connector.parafendri.connector;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;

import com.digithink.zsretail.connector.parafendri.ParafendriConnectorDescriptor;
import com.digithink.zsretail.connector.parafendri.client.ParafendriReadException;
import com.digithink.zsretail.connector.parafendri.client.ParafendriRestClient;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriBarcodeRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriClosing;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriClosingRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriCustomerRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriSalesOrder;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriSalesOrderRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriSalesReturnOrder;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriShipAndInvoiceRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriReceiveTransferRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriTransferOrderRow;
import com.digithink.zsretail.connector.parafendri.config.ParafendriConfig;
import com.digithink.zsretail.connector.parafendri.config.ParafendriProperties;
import com.digithink.zsretail.connector.parafendri.mapper.ParafendriMapper;
import com.digithink.zsretail.connector.parafendri.mapper.ParafendriTransferMapper;
import com.digithink.zsretail.erp.api.ConditionalOnErpConnector;
import com.digithink.zsretail.erp.api.ErpCategories;
import com.digithink.zsretail.erp.api.ErpConnector;
import com.digithink.zsretail.erp.api.ErpRead;
import com.digithink.zsretail.erp.api.ErpStoreLocation;
import com.digithink.zsretail.erp.api.ErpStoreLocationMissingException;
import com.digithink.zsretail.erp.api.ErpSyncWarningException;
import com.digithink.zsretail.erp.api.dto.ErpCustomerDTO;
import com.digithink.zsretail.erp.api.dto.ErpDeletionLogEntryDTO;
import com.digithink.zsretail.erp.api.dto.ErpFailure;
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
import com.digithink.zsretail.erp.api.dto.ErpSalesPriceDTO;
import com.digithink.zsretail.erp.api.dto.ErpSessionDTO;
import com.digithink.zsretail.erp.api.dto.ErpSyncFilter;
import com.digithink.zsretail.erp.api.dto.ErpTicketDTO;
import com.digithink.zsretail.erp.api.dto.ErpTicketLineDTO;
import com.digithink.zsretail.erp.api.dto.ErpTransferOrderDTO;
import com.digithink.zsretail.erp.api.dto.ErpTransferReceiptResult;
import com.digithink.zsretail.erp.api.dto.PullOperationResult;

import lombok.extern.log4j.Log4j2;

/**
 * ParaFendri, step 0: the ERP connector of a store on ParaFendri's Business Central, the shape of EMTOP's (a store
 * connector, not a head office's catalogue source). Exists only with erp.connector=parafendri: the only ErpConnector
 * bean then. Step 2: the four levels of the tree (catégories, familles, sous-familles, sections) for the job
 * IMPORT_CATALOGUE, each fetch reading the page itemCategories (121 rows: no cache) and keeping its level
 * ({@link ParafendriMapper}); the read goes to the communications log as EMTOP's (the address, then the rows read, kept
 * and left out by reason, and the rows), with one WARN line when a row was left out. Step 3: the items, stockPoints of
 * the store's point de vente ({@link #fetchItems}). Step 4: the barcodes ({@link #fetchItemBarcodes}). Step 6: a
 * ticket and its lines posted in one call as a sales order ({@link #pushTicket}), looked up first so never twice. Step
 * 7: the invoice of a ticket prepared for one, shipAndInvoice ({@link #requestInvoice}), looked up first too. The
 * locations of the company ({@link #fetchLocations}) and the one customer of the point de vente ({@link
 * #fetchCustomers}), which the till needs as its default customer (PASSENGER_CUSTOMER). 3.6.0: a return and its lines
 * posted in one call as a sales return order ({@link #pushReturn}), looked up first too. 3.6.0, Réception transfert:
 * the transfers shipped to the store, read now ({@link #fetchTransfersInTransit}, {@link #fetchTransferInTransit}), a
 * line's quantity to receive set ({@link #setTransferLineQuantityToReceive}) and a transfer received
 * ({@link #receiveTransfer}). Every
 * other fetch answers an empty list, every other push or update a failure, so the store's file keeps
 * erp.sync.enabled=false until the jobs are written.
 */
@Component
@ConditionalOnErpConnector(ParafendriConnectorDescriptor.NAME)
@Log4j2
public class ParafendriConnector implements ErpConnector {

	static final String NOT_YET = "The parafendri ERP connector does not send this to the ERP yet: nothing was sent.";

	/** The read of the last fetch of this thread, for the communications log (as EMTOP's connector). */
	private static final ThreadLocal<PullOperationResult<?>> LAST_PULL = new ThreadLocal<>();

	/**
	 * Step 4: the item numbers the items part of the job's run got from its checkpoint, for the barcodes part that comes
	 * next on the same thread (set by {@link #fetchItems}, taken and cleared by {@link #fetchItemBarcodes}).
	 */
	private static final ThreadLocal<List<String>> ITEMS_OF_THIS_RUN = new ThreadLocal<>();

	private final ParafendriRestClient client;
	private final ErpStoreLocation storeLocation;
	private final ParafendriMapper mapper;
	/** Step 6: { location, customerNo } once read (customerNo(location)). */
	private volatile String[] customerOfLocation;

	/** No B2C payment class (the tests). */
	public ParafendriConnector(ParafendriRestClient client, ErpStoreLocation storeLocation) {
		this(client, storeLocation, new ParafendriProperties());
	}

	/** 3.13.1: with the settings, for the B2C payment classes. */
	@Autowired
	public ParafendriConnector(ParafendriRestClient client, ErpStoreLocation storeLocation,
			ParafendriProperties properties) {
		this.client = client;
		this.storeLocation = storeLocation;
		this.mapper = new ParafendriMapper(properties.getB2cPaymentClasses());
	}

	/**
	 * Step 3: the items of the store's point de vente (General Setup DEFAULT_LOCATION, none: a warning, as EMTOP's), the
	 * page stockPoints from the job's checkpoint (filter.updatedAfter, ERP_SYNC_LAST_ITEM: the newest lastModifiedDateTime
	 * of the items it got, as EMTOP's Modified_At), translated by {@link ParafendriMapper#items}. The tree is read again
	 * first (121 rows) so that a code it does not keep is noted and not linked. The communications log gets the address,
	 * the counts and the reasons, not the rows (about 13,000 on a first read).
	 */
	@Override
	public List<ErpItemDTO> fetchItems(ErpSyncFilter filter) {
		ITEMS_OF_THIS_RUN.remove();
		String location = storeLocation.defaultLocationCode();
		if (location == null || location.trim().isEmpty()) {
			throw new ErpSyncWarningException("DEFAULT_LOCATION is not configured");
		}
		OffsetDateTime since = filter == null ? null : filter.getUpdatedAfter();
		String address = client.stockPointsUri(location, since).toString();
		LAST_PULL.set(new PullOperationResult<>(null, address, null));
		ErpCategories tree = mapper.categories(client.readItemCategories());
		ErpRead<ErpItemDTO> read = mapper.items(location, client.readStockPoints(location, since), tree);
		Map<String, Object> summary = summary(read);
		summary.remove("rows");
		summary.put("location", location.trim());
		summary.put("since", since == null ? null : since.toString());
		LAST_PULL.set(new PullOperationResult<>(read.getRows(), address, summary));
		if (!read.getLeftOut().isEmpty()) {
			log.warn("ERP connector parafendri: items of stockPoints ({}): {} read, {} kept, left out {}{}", location.trim(),
					read.getRead(), read.getKept(), read.getLeftOut(),
					read.getNotes().isEmpty() ? "" : ", noted " + read.getNotes());
		}
		// Step 4: on a run from a checkpoint, the items it got have their barcodes read too (fetchItemBarcodes)
		if (since != null) {
			ITEMS_OF_THIS_RUN.set(read.getRows().stream().map(ErpItemDTO::getCode).collect(Collectors.toList()));
		}
		return read.getRows();
	}

	/**
	 * Step 4: the barcodes. barCodes is company-wide (no location): every row on a first run (no checkpoint), else the
	 * rows changed since the job's checkpoint ERP_SYNC_LAST_ITEM_BARCODE (lastModifiedDateTime ge), plus every barcode of
	 * the items the items part of this run got from its own checkpoint ({@link #fetchItems}, the same thread just before):
	 * an item added to the point de vente later, or fixed later, has its barcode read although that row did not change
	 * (the checkpoint moved past it when the import left it out, its item not being here then). A row read twice (in both
	 * reads) is kept once. A barcode of an item this store does not have is kept: the import leaves it out. The
	 * communications log gets the address, the counts and the reasons, not the rows.
	 */
	@Override
	public List<ErpItemBarcodeDTO> fetchItemBarcodes(ErpSyncFilter filter) {
		List<String> runItems = ITEMS_OF_THIS_RUN.get();
		ITEMS_OF_THIS_RUN.remove();
		OffsetDateTime since = filter == null ? null : filter.getUpdatedAfter();
		List<String> asked = since == null || runItems == null ? Collections.emptyList() : runItems;
		String address = client.barcodesUri(since).toString();
		LAST_PULL.set(new PullOperationResult<>(null, address, null));
		List<ParafendriBarcodeRow> fromCheckpoint = client.readBarcodes(since);
		List<ParafendriBarcodeRow> forItems = asked.isEmpty() ? Collections.emptyList()
				: client.readBarcodesOfItems(asked);
		Map<String, ParafendriBarcodeRow> rows = new LinkedHashMap<>();
		int twice = 0;
		for (ParafendriBarcodeRow row : concat(fromCheckpoint, forItems)) {
			String key = row.getId() == null || row.getId().trim().isEmpty() ? "barCode:" + row.getBarCode()
					: row.getId().trim();
			if (rows.putIfAbsent(key, row) != null) {
				twice++;
			}
		}
		ErpRead<ErpItemBarcodeDTO> read = mapper.barcodes(new ArrayList<>(rows.values()));
		Map<String, Object> summary = summary(read);
		summary.remove("rows");
		summary.put("since", since == null ? null : since.toString());
		summary.put("readFromCheckpoint", fromCheckpoint.size());
		summary.put("itemsAsked", asked.size());
		summary.put("readForItems", forItems.size());
		summary.put("sameRowTwice", twice);
		LAST_PULL.set(new PullOperationResult<>(read.getRows(), address, summary));
		if (!read.getLeftOut().isEmpty()) {
			log.warn("ERP connector parafendri: barCodes: {} read, {} kept, left out {}{}", read.getRead(),
					read.getKept(), read.getLeftOut(), read.getNotes().isEmpty() ? "" : ", noted " + read.getNotes());
		}
		return read.getRows();
	}

	/**
	 * The run's items forgotten (the tests, between two cases on one thread). Not part of clearLastPullOperationResult:
	 * the manager clears that after every read, between the items part and the barcodes part.
	 */
	static void clearItemsOfThisRun() {
		ITEMS_OF_THIS_RUN.remove();
	}

	private static <T> List<T> concat(List<T> first, List<T> second) {
		List<T> all = new ArrayList<>(first);
		all.addAll(second);
		return all;
	}

	@Override
	public List<ErpItemCategoryDTO> fetchItemCategories(ErpSyncFilter filter) {
		return level("catégories", ErpCategories::getCategories);
	}

	@Override
	public List<ErpItemFamilyDTO> fetchItemFamilies(ErpSyncFilter filter) {
		return level("familles", ErpCategories::getFamilies);
	}

	@Override
	public List<ErpItemSubFamilyDTO> fetchItemSubFamilies(ErpSyncFilter filter) {
		return level("sous-familles", ErpCategories::getSubFamilies);
	}

	@Override
	public List<ErpItemSectionDTO> fetchItemSections(ErpSyncFilter filter) {
		return level("sections", ErpCategories::getSections);
	}

	/**
	 * One level of the tree: the page read whole (the filter has no use: no checkpoint), the level kept; the address is
	 * handed to the log before the read, so a failed read names it too.
	 */
	private <T> List<T> level(String label, Function<ErpCategories, ErpRead<T>> level) {
		String address = client.itemCategoriesAddress();
		LAST_PULL.set(new PullOperationResult<>(null, address, null));
		ErpRead<T> read = level.apply(mapper.categories(client.readItemCategories()));
		LAST_PULL.set(new PullOperationResult<>(read.getRows(), address, summary(read)));
		if (!read.getLeftOut().isEmpty()) {
			log.warn("ERP connector parafendri: {} of itemCategories: {} read, {} kept, left out {}{}", label,
					read.getRead(), read.getKept(), read.getLeftOut(),
					read.getNotes().isEmpty() ? "" : ", noted " + read.getNotes());
		}
		return read.getRows();
	}

	/** What the communications log shows of one read: the counts, the reasons, the rows kept. */
	static Map<String, Object> summary(ErpRead<?> read) {
		Map<String, Object> summary = new LinkedHashMap<>();
		summary.put("read", read.getRead());
		summary.put("kept", read.getKept());
		summary.put("leftOut", read.getLeftOut());
		summary.put("notes", read.getNotes());
		summary.put("rows", read.getRows());
		return summary;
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
	 * Every location of the company, the page the startup check reads (six rows), always whole: the core keeps no
	 * checkpoint for the locations (ErpLocationDTO carries no time) and a row never changed is dated 0001-01-01, which a
	 * delta would miss. None is marked as the default: the admin picks it on the Emplacements page, as at EMTOP.
	 */
	@Override
	public List<ErpLocationDTO> fetchLocations(ErpSyncFilter filter) {
		String address = client.locationsAddress();
		LAST_PULL.set(new PullOperationResult<>(null, address, null));
		ErpRead<ErpLocationDTO> read = mapper.locations(client.readLocations());
		LAST_PULL.set(new PullOperationResult<>(read.getRows(), address, summary(read)));
		if (!read.getLeftOut().isEmpty()) {
			log.warn("ERP connector parafendri: locations: {} read, {} kept, left out {}", read.getRead(),
					read.getKept(), read.getLeftOut());
		}
		return read.getRows();
	}

	/**
	 * 3.6.0 (stock in all locations, ErpAbility.LOCATION_STOCK): the item's stock in every location of the company, read
	 * now from storeStockLevels ($filter=itemNo eq 'X'), never stored. A blank item number reads nothing. A failed read throws
	 * {@link ParafendriReadException} (its failure: not reached or refused).
	 */
	@Override
	public List<ErpLocationStockDTO> fetchLocationStock(String itemNo) {
		String wanted = itemNo == null ? "" : itemNo.trim();
		if (wanted.isEmpty()) {
			return Collections.emptyList();
		}
		String address = client.storeStockLevelsUri(wanted).toString();
		LAST_PULL.set(new PullOperationResult<>(null, address, null));
		ErpRead<ErpLocationStockDTO> read = mapper.storeStockLevels(wanted, client.readStoreStockLevels(wanted));
		LAST_PULL.set(new PullOperationResult<>(read.getRows(), address, summary(read)));
		if (!read.getLeftOut().isEmpty()) {
			log.warn("ERP connector parafendri: storeStockLevels of {}: {} read, {} kept, left out {}", wanted, read.getRead(),
					read.getKept(), read.getLeftOut());
		}
		return read.getRows();
	}

	/**
	 * One row only, the account of the store's point de vente (DEFAULT_LOCATION): its customerNo read from stockPoints
	 * (the read pushTicket uses, fresh here), then customers?$filter=number eq 'X'; Business Central refusing that filter,
	 * the page read whole and that number kept. Never another point de vente's account. Always read (one row): from the
	 * job's checkpoint, a point de vente changed for one whose account changed earlier would never be read. No
	 * DEFAULT_LOCATION or no customerNo: no row, one WARN.
	 */
	@Override
	public List<ErpCustomerDTO> fetchCustomers(ErpSyncFilter filter) {
		String location = storeLocation.defaultLocationCode();
		location = location == null ? "" : location.trim();
		if (location.isEmpty()) {
			log.warn("ERP connector parafendri: no customer read: DEFAULT_LOCATION is not configured");
			return Collections.emptyList();
		}
		String customerNo = client.readCustomerNo(location);
		if (customerNo == null) {
			log.warn("ERP connector parafendri: no customer read: no customerNo on the stockPoints rows of location {}",
					location);
			return Collections.emptyList();
		}
		customerOfLocation = new String[] { location, customerNo };
		String address = client.customerUri(customerNo).toString();
		LAST_PULL.set(new PullOperationResult<>(null, address, null));
		List<ParafendriCustomerRow> rows;
		boolean wholePage = false;
		try {
			rows = client.readCustomer(customerNo);
		} catch (ParafendriReadException e) {
			if (!notFilterable(e)) {
				throw e;
			}
			wholePage = true;
			address = client.customersAddress();
			LAST_PULL.set(new PullOperationResult<>(null, address, null));
			rows = client.readCustomers();
		}
		ErpRead<ErpCustomerDTO> read = mapper.customer(customerNo, rows);
		Map<String, Object> summary = summary(read);
		summary.put("location", location);
		summary.put("customerNo", customerNo);
		summary.put("wholePage", wholePage);
		LAST_PULL.set(new PullOperationResult<>(read.getRows(), address, summary));
		if (read.getRows().isEmpty()) {
			log.warn("ERP connector parafendri: customer {} of location {} not found in customers ({} read)", customerNo,
					location, read.getRead());
		} else if (wholePage) {
			log.warn("ERP connector parafendri: customers: number is not filterable in BC, the page was read whole ({}"
					+ " rows) for customer {}", read.getRead(), customerNo);
		}
		return read.getRows();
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

	@Override
	public ErpOperationResult pushTicket(ErpTicketDTO ticket) {
		String address = client.salesOrdersAddress();
		String ticketNo = ticket == null || ticket.getTicketNumber() == null ? "" : ticket.getTicketNumber().trim();
		String location = storeLocation.defaultLocationCode();
		location = location == null ? "" : location.trim();
		if (ticketNo.isEmpty() || location.isEmpty()) {
			return ErpOperationResult.failure("parafendri: the ticket was not sent: "
					+ (ticketNo.isEmpty() ? "it has no number" : "DEFAULT_LOCATION is not configured"), ticket, null,
					address);
		}
		// 3.6.0, step 3 part 4a: the fiscal registration the order carries, at most BC's length (else BC refuses the whole
		// ticket at every run): refused here, nothing sent
		if (Boolean.TRUE.equals(ticket.getPosInvoice()) && ticket.getFiscalRegistration() != null
				&& ticket.getFiscalRegistration().trim().length() > ErpTicketDTO.INVOICE_FISCAL_REGISTRATION_MAX) {
			return ErpOperationResult.failure("parafendri: the ticket " + ticketNo + " was not sent: its fiscal registration "
					+ ticket.getFiscalRegistration().trim() + " has " + ticket.getFiscalRegistration().trim().length()
					+ " characters, the ERP takes " + ErpTicketDTO.INVOICE_FISCAL_REGISTRATION_MAX, ticket, null, address)
					.withFailure(ErpFailure.REFUSED);
		}
		ParafendriSalesOrder order = null;
		List<String> warnings = new ArrayList<>();
		try {
			// Never twice: a ticket already in Business Central (posted by an earlier run whose answer was lost) is
			// answered with its order, nothing posted. Business Central refusing the filter (ticketNo not a stored,
			// filterable field): posted anyway, the run warned once (TicketExportService)
			ParafendriSalesOrderRow known = null;
			try {
				known = client.readSalesOrdersOfTicket(ticketNo).stream().filter(row -> notBlank(row.getNumber()))
						.findFirst().orElse(null);
			} catch (ParafendriReadException e) {
				if (!notFilterable(e)) {
					throw e;
				}
				warnings.add(NO_DOUBLE_GUARD);
			}
			if (known != null) {
				ErpOperationResult result = ErpOperationResult.success(known.getNumber().trim(), ticket, known, address);
				result.setMessage("parafendri: ticket " + ticketNo + " is already in Business Central as sales order "
						+ known.getNumber().trim() + " (orderStatus " + known.getOrderStatus() + amounts(known, ticket)
						+ "): not posted again");
				// 3.6.0: what BC holds for it, compared by core with our total (ErpAmountConflict)
				return result.alreadyInErp(known.getAmountIncludingVAT(), null);
			}
			String customerNo = customerNo(location);
			if (customerNo == null) {
				return warned(ErpOperationResult.failure("parafendri: the ticket " + ticketNo + " was not sent: no"
						+ " customerNo on the stockPoints rows of location " + location, ticket, null, address), warnings);
			}
			order = mapper.salesOrder(ticket, customerNo, location, warnings);
			ParafendriSalesOrderRow created = client.postSalesOrder(order);
			if (created == null || !notBlank(created.getNumber())) {
				return warned(ErpOperationResult.failure("parafendri: Business Central answered the ticket " + ticketNo
						+ " without a sales order number", order, created, address), warnings);
			}
			ErpOperationResult result = ErpOperationResult.success(created.getNumber().trim(), order, created, address);
			result.setMessage("parafendri: ticket " + ticketNo + " posted as sales order " + created.getNumber().trim()
					+ " (orderStatus " + created.getOrderStatus() + amounts(created, ticket) + ")");
			return warned(result, warnings);
		} catch (ParafendriReadException e) {
			// 3.6.0: why (not reached, no answer after the POST, refused), for the "invoice now" click
			return warned(ErpOperationResult.failure(e.getMessage(), order != null ? order : ticket, null, address)
					.withFailure(e.getFailure()), warnings);
		}
	}

	/**
	 * Business Central's total TTC (amountIncludingVAT, computed by it from the lines: never sent) next to ours, so the
	 * two roundings can be compared (18.90756 × 1.19): ", BC amountIncludingVAT 22.5, our total TTC 22.500".
	 */
	static String amounts(ParafendriSalesOrderRow row, ErpTicketDTO ticket) {
		return ", BC amountIncludingVAT " + (row.getAmountIncludingVAT() == null ? "-"
				: row.getAmountIncludingVAT().toPlainString()) + ", our total TTC "
				+ (ticket.getTotalAmount() == null ? "-" : ticket.getTotalAmount().toPlainString());
	}

	/**
	 * Step 7: the invoice of a ticket already in Business Central (externalReference: its sales order number, the
	 * ticket's ERP number). Looked up first, shipAndInvoice?$filter=orderNo eq 'X' (its key), so never made twice: a row
	 * with its invoice number answers, nothing posted. Else one POST { orderNo }: Business Central ships and invoices the
	 * order and answers the invoice number and the PDF in base64 (decoded here). 3.6.0, step 3 part 4a: the fiscal
	 * registration and the name travel on the sales order (vatRegistrationNo, billToName, posted with the ticket); part
	 * 4b: before the POST the order is read and, without them, changed first ({@link #ensureOrderInvoiceFields}). A
	 * failed lookup posts nothing. The communications log gets the answer without the PDF.
	 */
	@Override
	public ErpInvoiceResult requestInvoice(String externalReference, String fiscalRegistration,
			String invoiceCustomerName) {
		String address = client.shipAndInvoiceAddress();
		String orderNo = externalReference == null ? "" : externalReference.trim();
		if (orderNo.isEmpty()) {
			return ErpInvoiceResult.of(ErpOperationResult.failure(
					"parafendri: no invoice asked: the ticket has no sales order number", null, null, address));
		}
		Map<String, String> request = ParafendriRestClient.shipAndInvoiceRequest(orderNo);
		try {
			ParafendriShipAndInvoiceRow known = client.readShipAndInvoice(orderNo).stream()
					.filter(row -> notBlank(row.getInvoiceNo())).findFirst().orElse(null);
			if (known != null) {
				return invoiced(known, request, address, "parafendri: sales order " + orderNo
						+ " is already invoiced in Business Central as " + known.getInvoiceNo().trim()
						+ ": not asked again");
			}
			InvoiceFields fields = ensureOrderInvoiceFields(orderNo, fiscalRegistration, invoiceCustomerName);
			if (fields.refusal != null) {
				return ErpInvoiceResult.of(ErpOperationResult.failure(fields.refusal, request, null, address)
						.withFailure(ErpFailure.REFUSED));
			}
			ParafendriShipAndInvoiceRow made = client.postShipAndInvoice(orderNo);
			if (made == null || !notBlank(made.getInvoiceNo())) {
				return ErpInvoiceResult.of(ErpOperationResult.failure("parafendri: Business Central answered the invoice"
						+ " of sales order " + orderNo + " without an invoice number", request,
						made == null ? null : withoutPdf(made), address));
			}
			return invoiced(made, request, address, "parafendri: sales order " + orderNo + " shipped and invoiced as "
					+ made.getInvoiceNo().trim() + (fields.modified
							? " (its invoice name and matricule set on the order first: " + fields.modifiedTo + ")"
							: ""));
		} catch (ParafendriReadException e) {
			return ErpInvoiceResult.of(ErpOperationResult.failure(e.getMessage(), request, null, address)
					.withFailure(e.getFailure()));
		}
	}

	/** 3.6.0, step 3 part 4b: what became of the order's invoice fields before shipAndInvoice. */
	static final class InvoiceFields {
		/** Why the invoice is refused (no shipAndInvoice); null: go on. */
		String refusal;
		/** True when the order was changed here first. */
		boolean modified;
		String modifiedTo;
	}

	/**
	 * 3.6.0, step 3 part 4b, THE place of the rule on the order's invoice fields (salesOrders is Updatable since
	 * 2026-11-30): the order read by its number (salesOrders?$filter=number eq 'X'); carrying the fiscal registration
	 * (vatRegistrationNo) and, when one is asked, the name (billToName), compared trimmed, case ignored: go on. Else they
	 * are set (PATCH salesOrders(id), If-Match its etag) and the order read again to confirm: kept, go on; not kept,
	 * refused. Nothing asked: go on, nothing read. The order not found: refused. A refused PATCH throws REFUSED with BC's
	 * text; no connection, no answer, or 412 (changed meanwhile) throws NOT_REACHABLE (QUEUED: the job does it again,
	 * the change is safe to repeat).
	 */
	InvoiceFields ensureOrderInvoiceFields(String orderNo, String fiscalRegistration, String invoiceCustomerName) {
		InvoiceFields fields = new InvoiceFields();
		if (!notBlank(fiscalRegistration) && !notBlank(invoiceCustomerName)) {
			return fields;
		}
		ParafendriSalesOrderRow order = readOrder(orderNo);
		if (order == null) {
			// 3.6.0: an order invoiced in Business Central leaves its orders: not found is no proof of "not invoiced"
			fields.refusal = "parafendri: sales order " + orderNo + " was not found in Business Central (already invoiced"
					+ " there, or deleted): its invoice cannot be asked or read through the API";
			return fields;
		}
		if (carries(order, fiscalRegistration, invoiceCustomerName)) {
			return fields;
		}
		if (!notBlank(order.getId())) {
			fields.refusal = "parafendri: not invoiced: sales order " + orderNo + " has no id in Business Central's answer"
					+ " (its invoice name and matricule cannot be set)";
			return fields;
		}
		String before = invoiceFieldsOf(order);
		client.patchSalesOrderInvoiceFields(order.getId(), order.getEtag(), trimmedOrNull(invoiceCustomerName),
				trimmedOrNull(fiscalRegistration));
		ParafendriSalesOrderRow after = readOrder(orderNo);
		if (after == null || !carries(after, fiscalRegistration, invoiceCustomerName)) {
			fields.refusal = "parafendri: not invoiced: Business Central did not keep the invoice name and matricule on"
					+ " sales order " + orderNo + " (now " + (after == null ? "not found" : invoiceFieldsOf(after)) + ")";
			return fields;
		}
		fields.modified = true;
		fields.modifiedTo = invoiceFieldsOf(after) + ", before " + before;
		log.info("ERP connector parafendri: sales order {}: invoice name and matricule set ({})", orderNo,
				fields.modifiedTo);
		return fields;
	}

	private ParafendriSalesOrderRow readOrder(String orderNo) {
		return client.readSalesOrdersByNumber(orderNo).stream().filter(row -> notBlank(row.getNumber())).findFirst()
				.orElse(null);
	}

	private static boolean carries(ParafendriSalesOrderRow order, String fiscalRegistration, String invoiceCustomerName) {
		return (!notBlank(fiscalRegistration) || same(order.getVatRegistrationNo(), fiscalRegistration))
				&& (!notBlank(invoiceCustomerName) || same(order.getBillToName(), invoiceCustomerName));
	}

	private static String invoiceFieldsOf(ParafendriSalesOrderRow order) {
		return "matricule " + (notBlank(order.getVatRegistrationNo()) ? order.getVatRegistrationNo().trim() : "none")
				+ ", name " + (notBlank(order.getBillToName()) ? order.getBillToName().trim() : "none");
	}

	private static String trimmedOrNull(String value) {
		return notBlank(value) ? value.trim() : null;
	}

	private static boolean same(String a, String b) {
		return notBlank(a) && notBlank(b) && a.trim().equalsIgnoreCase(b.trim());
	}

	/** Step 7: a row with its invoice number as a success, the PDF decoded (none, or not readable: said, no PDF). */
	private static ErpInvoiceResult invoiced(ParafendriShipAndInvoiceRow row, Object request, String address,
			String message) {
		byte[] pdf = null;
		String unreadable = null;
		if (notBlank(row.getInvoicePdfBase64())) {
			try {
				pdf = Base64.getMimeDecoder().decode(row.getInvoicePdfBase64().trim());
			} catch (IllegalArgumentException e) {
				unreadable = e.getMessage();
			}
		}
		ErpInvoiceResult result = ErpInvoiceResult.invoiced(row.getInvoiceNo().trim(), pdf, request, withoutPdf(row),
				address);
		result.setMessage(message + (pdf != null && pdf.length > 0 ? ""
				: unreadable != null ? "; its PDF could not be read (" + unreadable + ")" : "; no PDF in the answer"));
		return result;
	}

	/** Step 7: the row for the communications log, the PDF's base64 replaced by its length. */
	static Map<String, Object> withoutPdf(ParafendriShipAndInvoiceRow row) {
		Map<String, Object> logged = new LinkedHashMap<>();
		logged.put("orderNo", row.getOrderNo());
		logged.put("invoiceNo", row.getInvoiceNo());
		logged.put("lastModifiedDateTime", row.getLastModifiedDateTime());
		logged.put("invoicePdfBase64", notBlank(row.getInvoicePdfBase64())
				? row.getInvoicePdfBase64().trim().length() + " characters, not logged"
				: null);
		return logged;
	}

	/** Step 6: said once per export run when Business Central does not let the lookup filter on ticketNo. */
	public static final String NO_DOUBLE_GUARD = "no-double guard unavailable: ticketNo is not filterable in BC — ask the"
			+ " BC contact to make ticketNo a stored, filterable field";

	/**
	 * Business Central's answer to a filter on a field it cannot filter: HTTP 400, "Field 'ticketNo' is not filterable"
	 * in its status text (as seen live) or in its body (BadRequest_NotSupported).
	 */
	public static boolean notFilterable(ParafendriReadException e) {
		if (!Integer.valueOf(400).equals(e.getStatus())) {
			return false;
		}
		String body = e.getCause() instanceof HttpStatusCodeException
				? ((HttpStatusCodeException) e.getCause()).getResponseBodyAsString()
				: "";
		return String.valueOf(e.getMessage()).contains("is not filterable")
				|| String.valueOf(body).contains("is not filterable");
	}

	private static ErpOperationResult warned(ErpOperationResult result, List<String> warnings) {
		warnings.forEach(result::addWarning);
		return result;
	}

	/**
	 * Step 6: the point de vente's customer in Business Central (customerNo of its stockPoints rows), read once per
	 * location and kept; null when there is none (not kept: read again next time).
	 */
	private String customerNo(String location) {
		String[] known = customerOfLocation;
		if (known != null && known[0].equals(location)) {
			return known[1];
		}
		String customerNo = client.readCustomerNo(location);
		if (customerNo != null) {
			customerOfLocation = new String[] { location, customerNo };
		}
		return customerNo;
	}

	private static boolean notBlank(String value) {
		return value != null && !value.trim().isEmpty();
	}

	@Override
	public ErpOperationResult pushTicketHeader(ErpTicketDTO ticket) {
		return ErpOperationResult.failure(NOT_YET);
	}

	@Override
	public ErpOperationResult pushTicketLine(ErpTicketDTO ticket, String externalReference, ErpTicketLineDTO line) {
		return ErpOperationResult.failure(NOT_YET);
	}

	@Override
	public ErpOperationResult updateTicketStatus(String externalReference, boolean posOrder, Boolean posInvoice,
			String fiscalRegistration, String billToName2) {
		return ErpOperationResult.failure(NOT_YET);
	}

	@Override
	public ErpOperationResult pushPaymentHeader(ErpPaymentHeaderDTO headerDTO) {
		return ErpOperationResult.failure(NOT_YET);
	}

	@Override
	public ErpOperationResult pushPaymentLine(String paymentHeaderDocNo, ErpPaymentLineDTO lineDTO) {
		return ErpOperationResult.failure(NOT_YET);
	}

	/**
	 * 3.6.0: a return and its lines posted in one call as a sales return order (API v1.1, § 4.4), the shape of {@link
	 * #pushTicket}. Its ticketNo in Business Central is the store's code, "-" and the return number ({@link
	 * #returnTicketNo}, PV-GREMDA-RET-202611-000001): a store's return numbers are its own, the same RET-yyyyMM-n is
	 * another point de vente's return too; longer than Business Central's Code (30), nothing is sent. Never twice: looked
	 * up first by that ticketNo (salesReturnOrders?$filter=ticketNo eq 'X'); found, its first number answers (a row not
	 * in Double first, never a row of another location) and nothing is posted. Business Central refusing the filter: posted
	 * anyway, the run warned once ({@link #NO_RETURN_DOUBLE_GUARD}); any other failure of the lookup: not posted. Business
	 * Central does not refuse a number already received: it creates the return in status Double (never received in
	 * stock). Answered so, the return is a success with that number (it must never be posted again) and carries a
	 * warning naming it ({@link #doubleWarning}), written once as a WARNING row of the communications log.
	 */
	@Override
	public ErpOperationResult pushReturn(ErpReturnDTO returnDTO) {
		String address = client.salesReturnOrdersAddress();
		String returnNo = returnDTO == null || returnDTO.getReturnNumber() == null ? ""
				: returnDTO.getReturnNumber().trim();
		String location = storeLocation.defaultLocationCode();
		location = location == null ? "" : location.trim();
		if (returnNo.isEmpty() || location.isEmpty()) {
			return ErpOperationResult.failure("parafendri: the return was not sent: "
					+ (returnNo.isEmpty() ? "it has no number" : "DEFAULT_LOCATION is not configured"), returnDTO, null,
					address);
		}
		String ticketNo = returnTicketNo(location, returnNo);
		if (ticketNo.length() > TICKET_NO_MAX) {
			return ErpOperationResult.failure("parafendri: the return " + returnNo + " was not sent: its ticketNo "
					+ ticketNo + " has " + ticketNo.length() + " characters, Business Central takes " + TICKET_NO_MAX,
					returnDTO, null, address);
		}
		ParafendriSalesReturnOrder order = null;
		List<String> warnings = new ArrayList<>();
		try {
			ParafendriSalesOrderRow known = null;
			try {
				known = firstReturnOrder(client.readSalesReturnOrdersOfTicket(ticketNo), location);
			} catch (ParafendriReadException e) {
				if (!notFilterable(e)) {
					throw e;
				}
				warnings.add(NO_RETURN_DOUBLE_GUARD);
			}
			if (known != null) {
				ErpOperationResult result = ErpOperationResult.success(known.getNumber().trim(), returnDTO, known,
						address);
				result.setMessage("parafendri: return " + ticketNo + " is already in Business Central as sales return order "
						+ known.getNumber().trim() + " (orderStatus " + known.getOrderStatus()
						+ returnAmounts(known, returnDTO) + "): not posted again");
				// 3.6.0: what BC holds for it, compared by core with our total (ErpAmountConflict)
				return result.alreadyInErp(known.getAmountIncludingVAT(), null);
			}
			String customerNo = customerNo(location);
			if (customerNo == null) {
				return warned(ErpOperationResult.failure("parafendri: the return " + ticketNo + " was not sent: no"
						+ " customerNo on the stockPoints rows of location " + location, returnDTO, null, address),
						warnings);
			}
			order = mapper.salesReturnOrder(returnDTO, ticketNo, customerNo, location, warnings);
			ParafendriSalesOrderRow created = client.postSalesReturnOrder(order);
			if (created == null || !notBlank(created.getNumber())) {
				return warned(ErpOperationResult.failure("parafendri: Business Central answered the return " + ticketNo
						+ " without a sales return order number", order, created, address), warnings);
			}
			String number = created.getNumber().trim();
			ErpOperationResult result = ErpOperationResult.success(number, order, created, address);
			result.setMessage("parafendri: return " + ticketNo + " posted as sales return order " + number
					+ " (orderStatus " + created.getOrderStatus() + returnAmounts(created, returnDTO) + ")");
			if (isDouble(created)) {
				warnings.add(doubleWarning(ticketNo, number));
			}
			return warned(result, warnings);
		} catch (ParafendriReadException e) {
			return warned(ErpOperationResult.failure(e.getMessage(), order != null ? order : returnDTO, null, address),
					warnings);
		}
	}

	/** 3.6.0: Business Central's status of a return (or ticket) number received a second time. */
	static final String DOUBLE = "Double";

	/** 3.6.0: the length of ticketNo in Business Central (Code 30, API v1.1 § 4.4). */
	static final int TICKET_NO_MAX = 30;

	/**
	 * 3.6.0: the ticketNo of a return in Business Central, the store's code (DEFAULT_LOCATION), "-" and the return
	 * number: PV-GREMDA-RET-202611-000001. The return keeps its number in the store.
	 */
	public static String returnTicketNo(String location, String returnNumber) {
		return location.trim() + "-" + returnNumber.trim();
	}

	/** 3.6.0: said once per export run when Business Central does not let the lookup filter on ticketNo. */
	public static final String NO_RETURN_DOUBLE_GUARD = "no-double guard unavailable for returns: ticketNo is not"
			+ " filterable on salesReturnOrders in BC — ask the BC contact to make ticketNo a stored, filterable field";

	/** 3.6.0: the warning of a return Business Central created in status Double. */
	public static String doubleWarning(String returnNo, String number) {
		return "return " + returnNo + " answered Double by Business Central (sales return order " + number
				+ ", not received in stock): kept as synchronized with that number, never posted again — check it in BC";
	}

	private static boolean isDouble(ParafendriSalesOrderRow row) {
		return row.getOrderStatus() != null && DOUBLE.equalsIgnoreCase(row.getOrderStatus().trim());
	}

	/**
	 * 3.6.0: of the rows found for a return number, those of this point de vente (a row of another location is never
	 * this store's return, also when Business Central left the location out of its filter), the first with a number not
	 * in Double, else the first numbered.
	 */
	static ParafendriSalesOrderRow firstReturnOrder(List<ParafendriSalesOrderRow> rows, String location) {
		List<ParafendriSalesOrderRow> numbered = rows.stream().filter(row -> notBlank(row.getNumber()))
				.filter(row -> row.getLocationCode() == null || row.getLocationCode().trim().isEmpty()
						|| row.getLocationCode().trim().equalsIgnoreCase(location))
				.collect(Collectors.toList());
		return numbered.stream().filter(row -> !isDouble(row)).findFirst()
				.orElse(numbered.isEmpty() ? null : numbered.get(0));
	}

	/** 3.6.0: Business Central's total TTC of the return next to ours (the amount refunded), as for a ticket. */
	static String returnAmounts(ParafendriSalesOrderRow row, ErpReturnDTO returnDTO) {
		return ", BC amountIncludingVAT " + (row.getAmountIncludingVAT() == null ? "-"
				: row.getAmountIncludingVAT().toPlainString()) + ", our total TTC "
				+ (returnDTO.getTotalReturnAmount() == null ? "-" : returnDTO.getTotalReturnAmount().toPlainString());
	}

	@Override
	public ErpOperationResult pushReturnHeader(ErpReturnDTO returnDTO) {
		return ErpOperationResult.failure(NOT_YET);
	}

	@Override
	public ErpOperationResult pushReturnLine(ErpReturnDTO returnDTO, String externalReference, ErpReturnLineDTO lineDTO) {
		return ErpOperationResult.failure(NOT_YET);
	}

	@Override
	public ErpOperationResult updateReturnStatus(String externalReference, boolean posOrder) {
		return ErpOperationResult.failure(NOT_YET);
	}

	@Override
	public ErpOperationResult pushSession(ErpSessionDTO sessionDTO) {
		return ErpOperationResult.failure(NOT_YET);
	}

	/**
	 * 3.6.0: a cash session and its payments posted in one call (API v1.2 § 5: posClosings with its list payments, all
	 * or nothing). Never twice: looked up first by the point de vente and the session number (posClosings?$filter=
	 * locationCode eq 'L' and fenceNo eq 'F'); found, a success and nothing posted. Business Central refusing a second
	 * closing ("La clôture … a déjà été reçue", HTTP 400, e.g. after a timeout whose closing went in) is a success too:
	 * the call is all or nothing, so its payments went in with it. The reference kept (the session's erpNo) is the
	 * session number, as EMTOP's; Business Central's id and justification are in the message. Every payment's customer:
	 * the point de vente's (customerNo of its stockPoints rows), as the tickets'. A refusal (an unknown payment class,
	 * an amount of 0...) answers Business Central's own error text, nothing kept.
	 */
	@Override
	public ErpOperationResult pushClosing(ErpSessionDTO sessionDTO) {
		String address = client.posClosingsAddress();
		String fenceNo = sessionDTO == null || sessionDTO.getSessionNumber() == null ? ""
				: sessionDTO.getSessionNumber().trim();
		String location = storeLocation.defaultLocationCode();
		location = location == null ? "" : location.trim();
		if (fenceNo.isEmpty() || location.isEmpty()) {
			return ErpOperationResult.failure("parafendri: the closing was not sent: "
					+ (fenceNo.isEmpty() ? "the session has no number" : "DEFAULT_LOCATION is not configured"),
					sessionDTO, null, address);
		}
		ParafendriClosing closing = null;
		List<String> warnings = new ArrayList<>();
		try {
			ParafendriClosingRow known = null;
			try {
				known = client.readClosings(location, fenceNo).stream().findFirst().orElse(null);
			} catch (ParafendriReadException e) {
				if (!notFilterable(e)) {
					throw e;
				}
				warnings.add(NO_CLOSING_DOUBLE_GUARD);
			}
			if (known != null) {
				ErpOperationResult result = ErpOperationResult.success(fenceNo, sessionDTO, known, address);
				result.setMessage("parafendri: closing " + fenceNo + " of " + location + " is already in Business"
						+ " Central (" + closingState(known) + "): not posted again");
				// 3.6.0: its receipts and their count, compared by core with the payment lines we send (never its
				// closingAmount)
				return result.alreadyInErp(known.getReceiptsAmount(), known.getReceiptCount());
			}
			String customerNo = customerNo(location);
			if (customerNo == null) {
				return warned(ErpOperationResult.failure("parafendri: the closing " + fenceNo + " was not sent: no"
						+ " customerNo on the stockPoints rows of location " + location, sessionDTO, null, address),
						warnings);
			}
			closing = mapper.closing(sessionDTO, customerNo, location, warnings);
			ParafendriClosingRow created;
			try {
				created = client.postClosing(closing);
			} catch (ParafendriReadException e) {
				if (!alreadyReceived(e)) {
					throw e;
				}
				ErpOperationResult result = ErpOperationResult.success(fenceNo, closing, errorBody(e), address);
				result.setMessage("parafendri: closing " + fenceNo + " of " + location + " already received by"
						+ " Business Central (HTTP 400 \"déjà reçue\"): kept as sent, with its payments");
				return warned(result, warnings);
			}
			ErpOperationResult result = ErpOperationResult.success(fenceNo, closing, created, address);
			result.setMessage("parafendri: closing " + fenceNo + " of " + location + " posted with "
					+ closing.getPayments().size() + " payments (" + closingState(created) + ")");
			return warned(result, warnings);
		} catch (ParafendriReadException e) {
			return warned(ErpOperationResult.failure(e.getMessage(), closing != null ? closing : sessionDTO,
					errorBody(e), address), warnings);
		}
	}

	/** 3.6.0: said once per export run when Business Central does not let the lookup filter on the closing. */
	public static final String NO_CLOSING_DOUBLE_GUARD = "no-double guard unavailable for closings: locationCode or"
			+ " fenceNo is not filterable on posClosings in BC — the closing is posted, BC refuses a second one";

	/** 3.6.0: Business Central's answer to a closing already received (API v1.2 § 5.5): HTTP 400 "… a déjà été reçue". */
	static boolean alreadyReceived(ParafendriReadException e) {
		if (!Integer.valueOf(400).equals(e.getStatus())) {
			return false;
		}
		String body = String.valueOf(errorBody(e));
		String text = String.valueOf(e.getMessage()) + " " + body;
		return text.contains("déjà été reçue") || text.contains("deja ete recue");
	}

	/** Business Central's error body of a refused call (UTF-8 when it names no charset), for the log; null without one. */
	private static String errorBody(ParafendriReadException e) {
		return e.getCause() instanceof HttpStatusCodeException
				? ((HttpStatusCodeException) e.getCause()).getResponseBodyAsString(java.nio.charset.StandardCharsets.UTF_8)
				: null;
	}

	// ─── 3.6.0, Réception transfert (ErpAbility.TRANSFER_RECEPTION) ────────────

	private final ParafendriTransferMapper transferMapper = new ParafendriTransferMapper();

	/**
	 * Réception transfert: the transfers shipped to the store's point de vente (General Setup DEFAULT_LOCATION) and not
	 * fully received, transferOrders?$filter=transferToCode eq 'L', their headers only (no $expand). A row of another
	 * point de vente (Business Central not filtering) is left out with a WARN line. No DEFAULT_LOCATION: refused, nothing
	 * read. A failed read throws {@link ParafendriReadException} naming the page.
	 */
	@Override
	public List<ErpTransferOrderDTO> fetchTransfersInTransit() {
		String location = transferLocation();
		String address = client.transferOrdersUri(location).toString();
		LAST_PULL.set(new PullOperationResult<>(null, address, null));
		List<ErpTransferOrderDTO> transfers = new ArrayList<>();
		for (ParafendriTransferOrderRow row : ofLocation(client.readTransferOrders(location), location)) {
			transfers.add(transferMapper.transfer(row, false));
		}
		Map<String, Object> summary = new LinkedHashMap<>();
		summary.put("location", location);
		summary.put("transfers", transfers.size());
		LAST_PULL.set(new PullOperationResult<>(transfers, address, summary));
		return transfers;
	}

	/**
	 * Réception transfert: one transfer of the store's point de vente by its number, with its lines
	 * (transferOrders?$filter=number eq 'N' and transferToCode eq 'L'&$expand=transferOrderLines); every line Business
	 * Central gives, also one with nothing in transit. None listed: null (never shipped here, or fully received: Business
	 * Central deleted it). Two rows of that number: refused (never a guess). Lines in several pages: every page read
	 * (ParafendriRestClient.readTransferOrder); one that cannot be read: refused, never in part. No DEFAULT_LOCATION or no
	 * number: refused, nothing read.
	 */
	@Override
	public ErpTransferOrderDTO fetchTransferInTransit(String transferNo) {
		String location = transferLocation();
		String number = transferNo == null ? "" : transferNo.trim();
		if (number.isEmpty()) {
			throw new IllegalArgumentException("parafendri: no transfer read: its number is missing");
		}
		String address = client.transferOrderUri(location, number).toString();
		LAST_PULL.set(new PullOperationResult<>(null, address, null));
		List<ParafendriTransferOrderRow> rows = new ArrayList<>();
		for (ParafendriTransferOrderRow row : ofLocation(client.readTransferOrder(location, number), location)) {
			if (row.getNumber() != null && row.getNumber().trim().equalsIgnoreCase(number)) {
				rows.add(row);
			}
		}
		if (rows.size() > 1) {
			throw new ParafendriReadException(ParafendriConfig.TRANSFER_ORDERS, null, "parafendri: reading the transfer "
					+ number + " failed: Business Central listed it " + rows.size() + " times for " + location, null);
		}
		ErpTransferOrderDTO transfer = rows.isEmpty() ? null : transferMapper.transfer(rows.get(0), true);
		Map<String, Object> summary = new LinkedHashMap<>();
		summary.put("location", location);
		summary.put("number", number);
		summary.put("found", transfer != null);
		summary.put("lines", transfer == null ? 0 : transfer.getLines().size());
		LAST_PULL.set(new PullOperationResult<>(
				transfer == null ? Collections.emptyList() : Collections.singletonList(transfer), address, summary));
		return transfer;
	}

	/**
	 * Réception transfert: the quantity the next receipt receives on one line, PATCH transferOrders(id)/
	 * transferOrderLines(lineId) { qtyToReceive } (If-Match: *). Success: the line id as the external reference. A
	 * missing or negative quantity is refused before anything is sent (REFUSED); ids that are not GUIDs too. Business
	 * Central's refusal (above the quantity in transit): REFUSED with its text; no connection: NOT_REACHABLE; no answer
	 * after sending: NO_ANSWER (safe: the line is read again and set again).
	 */
	@Override
	public ErpOperationResult setTransferLineQuantityToReceive(String transferId, String lineId, BigDecimal quantity) {
		String address = transferId == null || lineId == null ? client.transferOrdersAddress()
				: client.transferOrderLineAddress(transferId, lineId);
		Map<String, Object> request = ParafendriRestClient.quantityToReceiveRequest(quantity);
		if (quantity == null || quantity.signum() < 0) {
			return ErpOperationResult.failure("parafendri: no quantity to receive set on line " + lineId + " of transfer "
					+ transferId + ": the quantity " + (quantity == null ? "is missing" : quantity.toPlainString()
							+ " is below 0") + "; nothing was sent", request, null, address)
					.withFailure(ErpFailure.REFUSED);
		}
		try {
			client.patchTransferOrderLine(transferId, lineId, quantity);
			return ErpOperationResult.success(lineId.trim(), request, null, address);
		} catch (ParafendriReadException e) {
			return ErpOperationResult.failure(e.getMessage(), request, errorBody(e), address).withFailure(e.getFailure());
		}
	}

	/**
	 * Réception transfert: the transfer received in Business Central, POST receiveTransfer { transferOrderNo,
	 * postingDate } (each line for its qtyToReceive, all or nothing). Success: the receipt number (the external
	 * reference) and completelyReceived. No number: refused, nothing sent. A 201 without a receipt number: NO_ANSWER (it
	 * may be received: read the transfer again). Business Central's refusal (400, French text): REFUSED; no connection:
	 * NOT_REACHABLE (nothing sent); no answer after sending: NO_ANSWER. Never sent twice here.
	 */
	@Override
	public ErpTransferReceiptResult receiveTransfer(String transferNo, LocalDate postingDate) {
		String address = client.receiveTransferAddress();
		String number = transferNo == null ? "" : transferNo.trim();
		Map<String, String> request = ParafendriRestClient.receiveTransferRequest(number, postingDate);
		if (number.isEmpty()) {
			return ErpTransferReceiptResult.of(ErpOperationResult.failure(
					"parafendri: no transfer received: its number is missing; nothing was sent", request, null, address)
					.withFailure(ErpFailure.REFUSED));
		}
		try {
			ParafendriReceiveTransferRow answer = client.postReceiveTransfer(number, postingDate);
			if (answer == null || !notBlank(answer.getReceiptNo())) {
				return ErpTransferReceiptResult.of(ErpOperationResult.failure("parafendri: Business Central answered the"
						+ " receipt of transfer " + number + " without a receipt number: it may be received, the transfer"
						+ " is read again before anything else", request, answer, address)
						.withFailure(ErpFailure.NO_ANSWER));
			}
			ErpTransferReceiptResult result = ErpTransferReceiptResult.received(number, postingDate,
					answer.getReceiptNo().trim(), answer.getCompletelyReceived(), request, answer, address);
			result.setMessage("parafendri: transfer " + number + " received in Business Central as "
					+ answer.getReceiptNo().trim() + (Boolean.TRUE.equals(answer.getCompletelyReceived())
							? ", completely" : Boolean.FALSE.equals(answer.getCompletelyReceived())
									? ", some still in transit" : ""));
			return result;
		} catch (ParafendriReadException e) {
			return ErpTransferReceiptResult.of(ErpOperationResult.failure(e.getMessage(), request, errorBody(e), address)
					.withFailure(e.getFailure()));
		}
	}

	/** The store's point de vente, trimmed; none: refused (ErpStoreLocationMissingException, a warning), nothing read or sent. */
	private String transferLocation() {
		String location = storeLocation.defaultLocationCode();
		location = location == null ? "" : location.trim();
		if (location.isEmpty()) {
			throw new ErpStoreLocationMissingException("parafendri: no transfer read or received: DEFAULT_LOCATION is not configured");
		}
		return location;
	}

	/** The rows whose transferToCode is this location (trimmed, case ignored); another one left out with a WARN line. */
	private static List<ParafendriTransferOrderRow> ofLocation(List<ParafendriTransferOrderRow> rows, String location) {
		List<ParafendriTransferOrderRow> kept = new ArrayList<>();
		for (ParafendriTransferOrderRow row : rows) {
			String to = row.getTransferToCode() == null ? "" : row.getTransferToCode().trim();
			if (to.equalsIgnoreCase(location)) {
				kept.add(row);
			} else {
				log.warn("ERP connector parafendri: transfer {} left out: shipped to '{}', not to this store ({})",
						row.getNumber(), to, location);
			}
		}
		return kept;
	}

	/** 3.6.0: what Business Central says of a closing: its id, justification, receipts. */
	private static String closingState(ParafendriClosingRow row) {
		return "id " + row.getId() + ", justification " + row.getJustification() + ", receipts "
				+ (row.getReceiptsAmount() == null ? "-" : row.getReceiptsAmount().toPlainString()) + " in "
				+ (row.getReceiptCount() == null ? "-" : row.getReceiptCount()) + " payments, net to justify "
				+ (row.getNetClosingAmount() == null ? "-" : row.getNetClosingAmount().toPlainString());
	}
}
