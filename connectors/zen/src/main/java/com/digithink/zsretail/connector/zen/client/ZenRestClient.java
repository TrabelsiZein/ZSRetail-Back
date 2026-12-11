package com.digithink.zsretail.connector.zen.client;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import com.digithink.zsretail.connector.zen.ZenConnectorDescriptor;
import com.digithink.zsretail.connector.zen.config.ZenConfig;
import com.digithink.zsretail.connector.zen.config.ZenProperties;
import com.digithink.zsretail.connector.zen.dto.ZenBarcodeRow;
import com.digithink.zsretail.connector.zen.dto.ZenCategoryRow;
import com.digithink.zsretail.connector.zen.dto.ZenCollection;
import com.digithink.zsretail.connector.zen.dto.ZenCompanyRow;
import com.digithink.zsretail.connector.zen.dto.ZenCustomerRow;
import com.digithink.zsretail.connector.zen.dto.ZenClosing;
import com.digithink.zsretail.connector.zen.dto.ZenClosingRow;
import com.digithink.zsretail.connector.zen.dto.ZenInvoiceAnswerRow;
import com.digithink.zsretail.connector.zen.dto.ZenInvoiceLineRow;
import com.digithink.zsretail.connector.zen.dto.ZenInvoiceRow;
import com.digithink.zsretail.connector.zen.dto.ZenLocationRow;
import com.digithink.zsretail.connector.zen.dto.ZenSalesOrder;
import com.digithink.zsretail.connector.zen.dto.ZenSalesOrderRow;
import com.digithink.zsretail.connector.zen.dto.ZenReceiveTransferRow;
import com.digithink.zsretail.connector.zen.dto.ZenSalesReturnOrder;
import com.digithink.zsretail.connector.zen.dto.ZenStoreStockLevelRow;
import com.digithink.zsretail.connector.zen.dto.ZenStockPointRow;
import com.digithink.zsretail.connector.zen.dto.ZenTransferOrderLineRow;
import com.digithink.zsretail.connector.zen.dto.ZenTransferOrderRow;
import com.digithink.zsretail.connector.zen.mapper.ZenMapper;
import com.digithink.zsretail.connector.zen.mapper.ZenOrderFields;
import com.digithink.zsretail.erp.api.ConditionalOnErpConnector;
import com.digithink.zsretail.erp.api.ErpQuickCalls;
import com.digithink.zsretail.erp.api.dto.ErpFailure;
import com.digithink.zsretail.erp.api.dto.ErpVariantStockDTO;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Item variants (ZEN), step 8: the reads of ZEN's API, GET only, as the other NAV connectors. The tree and the rows of
 * one location follow @odata.nextLink to the end; the rows of a location are filtered by locationCode, and from a
 * checkpoint by lastModifiedDateTime ge (the time in UTC). No $select on these two pages: the fields not used are
 * ignored, and active and vat are read when the API gives them. Step 12a, ZEN's page barCodes: the barcodes are read
 * one page per call, after a position (lastModifiedDateTime in epoch milliseconds, {@link ZenMapper#position}), the
 * caller asking again from the highest position received; a full page is completed to the end of its last
 * millisecond, so that a page never ends in the middle of one; those of some items by itemNo and variantCode. An HTTP
 * error, a timeout or no answer throws {@link ZenReadException} naming the page and the status.
 * No retry. Step 10: every page is under companies(id) of the custom API; the id is erp.zen.company-id, or looked up once
 * by the company's name ({@link #companyId()}). Step 9: the supply invoices are on ZEN's second custom API,
 * api/sat/franchise/v1.0, page salesInvoices under the same companies(id) ({@link ZenInvoiceSource}, the same client
 * and credentials), read by number per year prefix, only those of the stores' customers.
 */
@Component
@ConditionalOnErpConnector(ZenConnectorDescriptor.NAME)
public class ZenRestClient implements ZenSource, ZenInvoiceSource {

	/** Step 10: the page of the companies of the API, read to find the id of company (the name). */
	static final String COMPANIES = "companies";
	/** Step 12a: the field of the barcodes' cursor. */
	static final String MODIFIED = "lastModifiedDateTime";
	private static final ParameterizedTypeReference<ZenCollection<ZenBarcodeRow>> BARCODES =
			new ParameterizedTypeReference<ZenCollection<ZenBarcodeRow>>() {
			};
	private static final ParameterizedTypeReference<ZenCollection<ZenInvoiceRow>> INVOICES =
			new ParameterizedTypeReference<ZenCollection<ZenInvoiceRow>>() {
			};

	private final RestTemplate restTemplate;
	private final ZenProperties properties;
	/** Step 10: the company's id, from company-id or looked up once by name, kept until the application stops. */
	private volatile String companyId;

	/** 3.7.0, step Z5: the short timeouts, inside ErpQuickCalls.run (the "invoice now" click). */
	private final RestTemplate quickTemplate;
	/** 3.7.0, step Z9: the receipt's timeouts (POST receiveTransfer, ZenConfig.RECEIPT_READ_SECONDS). */
	private final RestTemplate receiptTemplate;

	/** One RestTemplate for every call (the tests). */
	public ZenRestClient(RestTemplate restTemplate, ZenProperties properties) {
		this(restTemplate, restTemplate, restTemplate, properties);
	}

	/** The job's and the quick RestTemplates, the receipt through the quick one (the tests). */
	public ZenRestClient(RestTemplate restTemplate, RestTemplate quickTemplate, ZenProperties properties) {
		this(restTemplate, quickTemplate, quickTemplate, properties);
	}

	@Autowired
	public ZenRestClient(@Qualifier(ZenConfig.REST_TEMPLATE) RestTemplate restTemplate,
			@Qualifier(ZenConfig.QUICK_REST_TEMPLATE) RestTemplate quickTemplate,
			@Qualifier(ZenConfig.RECEIPT_REST_TEMPLATE) RestTemplate receiptTemplate, ZenProperties properties) {
		this.restTemplate = restTemplate;
		this.quickTemplate = quickTemplate;
		this.receiptTemplate = receiptTemplate;
		this.properties = properties;
	}

	@Override
	public List<ZenCategoryRow> readCategories() {
		String page = properties.getPage().getCategories();
		return readAll(page, page(page).build().encode().toUri(),
				new ParameterizedTypeReference<ZenCollection<ZenCategoryRow>>() {
				});
	}

	@Override
	public List<ZenStockPointRow> readStockPoints(String locationCode, OffsetDateTime since) {
		String page = properties.getPage().getStockPoints();
		URI uri = page(page).queryParam("$filter", stockPointsFilter(locationCode, since)).build().encode().toUri();
		return readAll(page, uri, new ParameterizedTypeReference<ZenCollection<ZenStockPointRow>>() {
		});
	}

	/**
	 * locationCode eq 'X' (a quote doubled), and from a checkpoint: and lastModifiedDateTime ge the time in UTC, ISO
	 * (2026-10-11T16:53:37.15Z: no + in the address).
	 */
	public static String stockPointsFilter(String locationCode, OffsetDateTime since) {
		String filter = "locationCode eq '" + quoted(locationCode) + "'";
		if (since == null) {
			return filter;
		}
		return filter + " and lastModifiedDateTime ge "
				+ since.withOffsetSameInstant(ZoneOffset.UTC).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
	}

	/**
	 * Step 12a: one page by lastModifiedDateTime, $top barcode-page-size, the rows above the position
	 * ({@link #barcodesAfterFilter}). A full page may end in the middle of a time whose other rows are on the next
	 * page, past the cursor: then every row of its last time is read too ({@link #barcodesAtFilter}, the next links
	 * followed), those already on the page (same id) once.
	 */
	@Override
	public List<ZenBarcodeRow> readBarcodesAfter(long position) {
		String page = properties.getPage().getBarcodes();
		int size = properties.getBarcodePageSize();
		UriComponentsBuilder first = page(page);
		String filter = barcodesAfterFilter(position);
		if (filter != null) {
			first.queryParam("$filter", filter);
		}
		URI uri = first.queryParam("$orderby", MODIFIED).queryParam("$top", size)
				.queryParam("$select", ZenBarcodeRow.FIELDS).build().encode().toUri();
		ZenCollection<ZenBarcodeRow> body = get(page, uri, BARCODES);
		List<ZenBarcodeRow> rows = body == null || body.getValue() == null ? new ArrayList<>()
				: new ArrayList<>(body.getValue());
		if (rows.size() < size) {
			return rows;
		}
		long last = rows.stream().mapToLong(row -> ZenMapper.position(row.getLastModifiedDateTime())).max()
				.getAsLong();
		URI rest = page(page).queryParam("$filter", barcodesAtFilter(last)).queryParam("$select", ZenBarcodeRow.FIELDS)
				.build().encode().toUri();
		Set<String> seen = rows.stream().map(ZenRestClient::rowKey).collect(Collectors.toCollection(HashSet::new));
		for (ZenBarcodeRow row : readAll(page, rest, BARCODES)) {
			if (seen.add(rowKey(row))) {
				rows.add(row);
			}
		}
		return rows;
	}

	/**
	 * The rows above a position: none at 0 or below (every row, NAV's empty date included); else lastModifiedDateTime gt
	 * the position itself, in UTC (2026-10-11T16:53:37.150Z). Never the position + 1 ms: NAV keeps these dates in SQL
	 * datetime (ticks of 1/300 s, .000 .003 .007, shown to the millisecond), and SQL rounds a time it is given to a
	 * tick: ge .208 is ge .207, the rows at the cursor came back and the engine's guard stopped the run (step 12a
	 * follow-up). The position is a time NAV gave, so gt and eq on it land on its own tick.
	 */
	public static String barcodesAfterFilter(long position) {
		return position <= 0 ? null : MODIFIED + " gt " + instant(position);
	}

	/**
	 * Every row of one position: lastModifiedDateTime eq it; for {@link ZenMapper#EMPTY_DATE_POSITION}, every row
	 * before 1970 (NAV's empty date 0001-01-01 included).
	 */
	public static String barcodesAtFilter(long position) {
		if (position <= ZenMapper.EMPTY_DATE_POSITION) {
			return MODIFIED + " lt " + instant(0);
		}
		return MODIFIED + " eq " + instant(position);
	}

	private static String instant(long millis) {
		return DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(millis));
	}

	/** The row's id; without one, its values (never the case in the API: two such rows are then one). */
	private static String rowKey(ZenBarcodeRow row) {
		String id = row.getId() == null ? "" : row.getId().trim();
		return !id.isEmpty() ? id
				: "|" + row.getItemNo() + "|" + row.getVariantCode() + "|" + row.getBarCode() + "|"
						+ row.getLastModifiedDateTime();
	}

	@Override
	public List<ZenBarcodeRow> readBarcodesOfItems(List<String> itemCodes) {
		if (itemCodes == null || itemCodes.isEmpty()) {
			return new ArrayList<>();
		}
		String page = properties.getPage().getBarcodes();
		URI uri = page(page).queryParam("$filter", barcodesOfItemsFilter(itemCodes))
				.queryParam("$select", ZenBarcodeRow.FIELDS).build().encode().toUri();
		return readAll(page, uri, BARCODES);
	}

	/**
	 * itemNo eq 'A' or itemNo eq 'B' (as ParaFendri's itemsFilter): the itemNo of each item code (the part before its
	 * first ~, the whole code without one), each itemNo once, in the order of the codes, quotes doubled. No variantCode:
	 * Business Central refuses an or between different fields (3.7.0, HTTP 501 "The OData filter expression is not
	 * supported" on (itemNo eq 'A' and variantCode eq '001') or ...). The answer then holds every variant of these
	 * items: the head office keeps the codes asked ({@link ZenCatalogueSource#barcodesOfItems}), a store imports each
	 * row on its own variant or leaves it out (item not in this store).
	 */
	public static String barcodesOfItemsFilter(List<String> itemCodes) {
		Set<String> itemNos = new LinkedHashSet<>();
		for (String code : itemCodes) {
			itemNos.add(ZenMapper.itemParts(code)[0]);
		}
		StringBuilder filter = new StringBuilder();
		for (String itemNo : itemNos) {
			filter.append(filter.length() == 0 ? "" : " or ").append("itemNo eq '").append(quoted(itemNo)).append("'");
		}
		return filter.toString();
	}

	@Override
	public String pageUrl(String page) {
		return page(page).build().toUriString();
	}

	// ─── 3.7.0, ZEN own stores (step Z2): the store's reads ──────

	/** The stores of the API (marked "magasin ZS Retail"), under companies(id). */
	static final String LOCATIONS = "locations";
	/** The customers of the API, under companies(id). */
	static final String CUSTOMERS = "customers";
	/** Business Central's barcodes per GET when those of some items are read (a short URL), as the engine's calls. */
	public static final int ITEMS_PER_BARCODE_READ = 20;
	private static final ParameterizedTypeReference<ZenCollection<ZenLocationRow>> LOCATION_ROWS =
			new ParameterizedTypeReference<ZenCollection<ZenLocationRow>>() {
			};
	private static final ParameterizedTypeReference<ZenCollection<ZenCustomerRow>> CUSTOMER_ROWS =
			new ParameterizedTypeReference<ZenCollection<ZenCustomerRow>>() {
			};

	/** The rows of one location as {@link #readStockPoints} asks them, for the communications log. */
	public URI stockPointsUri(String locationCode, OffsetDateTime since) {
		return page(properties.getPage().getStockPoints()).queryParam("$filter", stockPointsFilter(locationCode, since))
				.build().encode().toUri();
	}

	/** Every store of the API, GET locations?$select=code,name,customerNo,lastModifiedDateTime, next links followed. */
	public List<ZenLocationRow> readLocations() {
		return readAll(LOCATIONS, locationsUri(), LOCATION_ROWS);
	}

	/** The address {@link #readLocations} reads. */
	public URI locationsUri() {
		return page(LOCATIONS).queryParam("$select", ZenLocationRow.FIELDS).build().encode().toUri();
	}

	/** One store, GET locations?$filter=code eq 'X' (a quote doubled), its fields selected. */
	public URI locationUri(String code) {
		return page(LOCATIONS).queryParam("$filter", "code eq '" + quoted(code) + "'")
				.queryParam("$select", ZenLocationRow.FIELDS).build().encode().toUri();
	}

	/**
	 * 3.7.0 (extension 1.0.0.4): one store with its reference point de stock, GET locations?$filter=code eq 'X'
	 * &amp;$select={@link ZenLocationRow#FIELDS_WITH_REFERENCE}.
	 */
	public URI locationReferenceUri(String code) {
		return page(LOCATIONS).queryParam("$filter", "code eq '" + quoted(code) + "'")
				.queryParam("$select", ZenLocationRow.FIELDS_WITH_REFERENCE).build().encode().toUri();
	}

	/** 3.7.0: the rows {@link #locationReferenceUri} reads (one, or none when the store is not in locations). */
	public List<ZenLocationRow> readLocationReference(String code) {
		return readAll(LOCATIONS, locationReferenceUri(code == null ? "" : code.trim()), LOCATION_ROWS);
	}

	/**
	 * The store's customer in Business Central, customerNo of its row of locations ("Client ZS Retail du magasin"); null
	 * when the location is not there (not marked "magasin ZS Retail") or has no customerNo.
	 */
	public String readCustomerNo(String locationCode) {
		String code = locationCode == null ? "" : locationCode.trim();
		for (ZenLocationRow row : readAll(LOCATIONS, locationUri(code), LOCATION_ROWS)) {
			String rowCode = row.getCode() == null ? "" : row.getCode().trim();
			String customerNo = row.getCustomerNo() == null ? "" : row.getCustomerNo().trim();
			if (rowCode.equalsIgnoreCase(code) && !customerNo.isEmpty()) {
				return customerNo;
			}
		}
		return null;
	}

	/** One customer, GET customers?$filter=number eq 'X' (a quote doubled). */
	public URI customerUri(String number) {
		return page(CUSTOMERS).queryParam("$filter", "number eq '" + quoted(number) + "'").build().encode().toUri();
	}

	/** The rows of one customer number, next links followed. */
	public List<ZenCustomerRow> readCustomer(String number) {
		return readAll(CUSTOMERS, customerUri(number), CUSTOMER_ROWS);
	}

	/** The address of every customer (when number cannot be filtered). */
	public URI customersUri() {
		return page(CUSTOMERS).build().encode().toUri();
	}

	/** Every customer of the company (when number cannot be filtered), next links followed. */
	public List<ZenCustomerRow> readCustomers() {
		return readAll(CUSTOMERS, customersUri(), CUSTOMER_ROWS);
	}

	/**
	 * The barcodes of the company (no location), every row without a checkpoint, else the rows with lastModifiedDateTime
	 * ge its time in UTC (ge as stockPoints), next links followed.
	 */
	public List<ZenBarcodeRow> readBarcodes(OffsetDateTime since) {
		return readAll(properties.getPage().getBarcodes(), barcodesUri(since), BARCODES);
	}

	/** barCodes[?$filter=lastModifiedDateTime ge <time in UTC>]&$select=id,itemNo,variantCode,barCode,... */
	public URI barcodesUri(OffsetDateTime since) {
		UriComponentsBuilder builder = page(properties.getPage().getBarcodes());
		if (since != null) {
			builder.queryParam("$filter", MODIFIED + " ge "
					+ since.withOffsetSameInstant(ZoneOffset.UTC).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
		}
		return builder.queryParam("$select", ZenBarcodeRow.FIELDS).build().encode().toUri();
	}

	// ─── 3.7.0, ZEN own stores (steps Z4 and Z5): tickets and their invoices ─

	/** The sales orders page: the tickets posted with their lines, the invoice fields changed (a store's writes). */
	public static final String SALES_ORDERS = "salesOrders";
	/** The page that ships and invoices a sales order ({ orderNo }); the request is not kept by Business Central. */
	public static final String SHIP_AND_INVOICE = "shipAndInvoice";
	/** The posted sales invoices of the tickets, with their PDF (read only). */
	public static final String SALES_INVOICES = "salesInvoices";
	private static final ParameterizedTypeReference<ZenCollection<ZenSalesOrderRow>> SALES_ORDER_ROWS =
			new ParameterizedTypeReference<ZenCollection<ZenSalesOrderRow>>() {
			};
	private static final ParameterizedTypeReference<ZenCollection<ZenInvoiceAnswerRow>> SALES_INVOICE_ROWS =
			new ParameterizedTypeReference<ZenCollection<ZenInvoiceAnswerRow>>() {
			};

	/** The job's timeouts, or the short ones inside ErpQuickCalls.run. */
	private RestTemplate template() {
		return ErpQuickCalls.active() ? quickTemplate : restTemplate;
	}

	/** base-url / api-path / companies(id) / salesOrders. */
	public String salesOrdersAddress() {
		return page(SALES_ORDERS).build().toUriString();
	}

	/** The sales orders of one ticket, GET salesOrders?$filter=ticketNo eq 'X' (a quote doubled). */
	public List<ZenSalesOrderRow> readSalesOrdersOfTicket(String ticketNo) {
		URI uri = page(SALES_ORDERS).queryParam("$filter", "ticketNo eq '" + quoted(ticketNo) + "'").build().encode()
				.toUri();
		return readAll(SALES_ORDERS, uri, SALES_ORDER_ROWS);
	}

	/** The sales order of this number, GET salesOrders?$filter=number eq 'X', to read its invoice fields. */
	public List<ZenSalesOrderRow> readSalesOrdersByNumber(String number) {
		URI uri = page(SALES_ORDERS).queryParam("$filter", "number eq '" + quoted(number) + "'").build().encode()
				.toUri();
		return readAll(SALES_ORDERS, uri, SALES_ORDER_ROWS);
	}

	/**
	 * One ticket posted, its lines in the same POST; Business Central's answer, the header with its number and
	 * orderStatus. A refusal throws {@link ZenReadException} REFUSED with Business Central's text; no answer after
	 * sending: NO_ANSWER (the ticket may have been created: the next run's lookup finds it); no connection: NOT_REACHABLE.
	 */
	public ZenSalesOrderRow postSalesOrder(ZenSalesOrder order) {
		return write(SALES_ORDERS, URI.create(salesOrdersAddress()), HttpMethod.POST, order, null,
				ZenSalesOrderRow.class, "posting the ticket " + order.getTicketNo() + " to " + SALES_ORDERS,
				"the next run looks it up before posting again");
	}

	/**
	 * The invoice fields of one sales order changed, PATCH salesOrders(<id>) {vatRegistrationNo[, billToName]} with
	 * If-Match its etag (read just before; none: "*"), as ParaFendri's. Safe to repeat. A refusal throws REFUSED with
	 * Business Central's text; 412 (changed meanwhile), no answer or no connection: NOT_REACHABLE (asked again).
	 */
	public void patchSalesOrderInvoiceFields(String id, String etag, String billToName, String vatRegistrationNo) {
		Map<String, String> body = new LinkedHashMap<>();
		if (vatRegistrationNo != null && !vatRegistrationNo.trim().isEmpty()) {
			body.put("vatRegistrationNo", vatRegistrationNo.trim());
		}
		if (billToName != null && !billToName.trim().isEmpty()) {
			body.put("billToName", billToName.trim());
		}
		URI uri = URI.create(salesOrdersAddress() + "(" + id.trim() + ")");
		String what = "changing the invoice name and matricule of sales order " + id;
		try {
			write(SALES_ORDERS, uri, HttpMethod.PATCH, body, etag == null || etag.trim().isEmpty() ? "*" : etag.trim(),
					String.class, what, "asked again next run");
		} catch (ZenReadException e) {
			throw Integer.valueOf(412).equals(e.getStatus())
					|| e.getCause() instanceof org.springframework.web.client.ResourceAccessException
					? e.withFailure(ErpFailure.NOT_REACHABLE)
					: e;
		}
	}

	/** base-url / api-path / companies(id) / shipAndInvoice. */
	public String shipAndInvoiceAddress() {
		return page(SHIP_AND_INVOICE).build().toUriString();
	}

	/**
	 * One sales order shipped and invoiced, POST { "orderNo": "X" }: the invoice number, its PDF in base64 and pdfError.
	 * A refusal throws REFUSED with Business Central's text; no answer after sending: NO_ANSWER (the invoice may have
	 * been made: looked up in salesInvoices).
	 */
	public ZenInvoiceAnswerRow postShipAndInvoice(String orderNo) {
		return write(SHIP_AND_INVOICE, URI.create(shipAndInvoiceAddress()), HttpMethod.POST,
				shipAndInvoiceRequest(orderNo), null, ZenInvoiceAnswerRow.class,
				"asking the invoice of sales order " + orderNo + " from " + SHIP_AND_INVOICE,
				"it is looked up in " + SALES_INVOICES + " before asking again");
	}

	/** The body of the POST, { "orderNo": "X" }. */
	public static Map<String, String> shipAndInvoiceRequest(String orderNo) {
		return Collections.singletonMap("orderNo", orderNo);
	}

	/**
	 * The posted invoices of one sales order, GET salesInvoices?$filter=orderNo eq 'X' (always filtered: Business
	 * Central makes the PDF for the first 10 invoices of a call only), with their PDF.
	 */
	public List<ZenInvoiceAnswerRow> readSalesInvoicesOfOrder(String orderNo) {
		return readAll(SALES_INVOICES, salesInvoicesUri(orderNo), SALES_INVOICE_ROWS);
	}

	/** The address of the lookup of one sales order's invoices. */
	public URI salesInvoicesUri(String orderNo) {
		return page(SALES_INVOICES).queryParam("$filter", "orderNo eq '" + quoted(orderNo) + "'").build().encode()
				.toUri();
	}

	// ─── 3.7.0, ZEN own stores (steps Z6 and Z7): returns and closings ─

	/** The page of the returns, posted with their lines (a store's write). */
	public static final String SALES_RETURN_ORDERS = "salesReturnOrders";
	/** The page of the cash sessions' closings, posted with their payments (a store's write). */
	public static final String POS_CLOSINGS = "posClosings";
	private static final ParameterizedTypeReference<ZenCollection<ZenClosingRow>> CLOSING_ROWS =
			new ParameterizedTypeReference<ZenCollection<ZenClosingRow>>() {
			};

	/** base-url / api-path / companies(id) / salesReturnOrders. */
	public String salesReturnOrdersAddress() {
		return page(SALES_RETURN_ORDERS).build().toUriString();
	}

	/**
	 * The sales return orders of one return, GET salesReturnOrders?$filter=ticketNo eq 'X' (a quote doubled), X the
	 * return's ticketNo in Business Central (the store's code, "-", the return number).
	 */
	public List<ZenSalesOrderRow> readSalesReturnOrdersOfTicket(String ticketNo) {
		URI uri = page(SALES_RETURN_ORDERS).queryParam("$filter", "ticketNo eq '" + quoted(ticketNo) + "'").build()
				.encode().toUri();
		return readAll(SALES_RETURN_ORDERS, uri, SALES_ORDER_ROWS);
	}

	/**
	 * One return posted, its lines in the same POST; Business Central's answer, the header with its number and
	 * orderStatus (Entered, or Double for a ticketNo already received). A refusal throws {@link ZenReadException}
	 * REFUSED with Business Central's text; no answer after sending: NO_ANSWER (the next run's lookup finds it).
	 */
	public ZenSalesOrderRow postSalesReturnOrder(ZenSalesReturnOrder order) {
		return write(SALES_RETURN_ORDERS, URI.create(salesReturnOrdersAddress()), HttpMethod.POST, order, null,
				ZenSalesOrderRow.class, "posting the return " + order.getTicketNo() + " to " + SALES_RETURN_ORDERS,
				"the next run looks it up before posting again");
	}

	/** base-url / api-path / companies(id) / posClosings. */
	public String posClosingsAddress() {
		return page(POS_CLOSINGS).build().toUriString();
	}

	/** The closing of one store and number, GET posClosings?$filter=locationCode eq 'L' and fenceNo eq 'F'. */
	public List<ZenClosingRow> readClosings(String locationCode, String fenceNo) {
		URI uri = page(POS_CLOSINGS)
				.queryParam("$filter", "locationCode eq '" + quoted(locationCode) + "' and fenceNo eq '"
						+ quoted(fenceNo) + "'")
				.build().encode().toUri();
		return readAll(POS_CLOSINGS, uri, CLOSING_ROWS);
	}

	/**
	 * One closing posted with its payments (one call, all or nothing); Business Central's answer, the closing's row. A
	 * refusal throws REFUSED with Business Central's own text (read as UTF-8: "déjà reçue" is read there); no answer
	 * after sending: NO_ANSWER (the next run looks it up before posting again).
	 */
	public ZenClosingRow postClosing(ZenClosing closing) {
		return write(POS_CLOSINGS, URI.create(posClosingsAddress()), HttpMethod.POST, closing, null, ZenClosingRow.class,
				"posting the closing " + closing.getFenceNo() + " of " + closing.getLocationCode() + " to "
						+ POS_CLOSINGS,
				"the next run looks it up before posting again");
	}

	// ─── 3.7.0, ZEN own stores (step Z8): stock in all locations ─

	/**
	 * One item's (and variant's) stock in every store of the company. GET only. 3.7.0 (extension 1.0.0.4): the page
	 * storeStockLevels, stock per store (the stores marked "magasin ZS Retail" only; a store absent from the answer has
	 * stock 0), no longer stockLevels (stock per point de stock: with one reference point de stock for every store, it
	 * would show only the reference). No fallback: a Business Central without the page answers 404, refused as any other
	 * error.
	 */
	public static final String STORE_STOCK_LEVELS = "storeStockLevels";
	private static final ParameterizedTypeReference<ZenCollection<ZenStoreStockLevelRow>> STORE_STOCK_LEVEL_ROWS =
			new ParameterizedTypeReference<ZenCollection<ZenStoreStockLevelRow>>() {
			};

	/**
	 * storeStockLevels?$filter=itemNo eq 'X' and variantCode eq 'V' (quotes doubled), the item code cut by {@link
	 * ZenMapper#itemParts}; a code without ~: itemNo eq 'X' only. No $select.
	 */
	public URI storeStockLevelsUri(String itemCode) {
		return page(STORE_STOCK_LEVELS).queryParam("$filter", storeStockLevelsFilter(itemCode)).build().encode().toUri();
	}

	/** The filter of {@link #storeStockLevelsUri}. */
	public static String storeStockLevelsFilter(String itemCode) {
		String[] parts = ZenMapper.itemParts(itemCode);
		return "itemNo eq '" + quoted(parts[0]) + "'"
				+ (parts[1] == null ? "" : " and variantCode eq '" + quoted(parts[1]) + "'");
	}

	/** The rows of one item code, one per location, next links followed (short timeouts inside ErpQuickCalls.run). */
	public List<ZenStoreStockLevelRow> readStoreStockLevels(String itemCode) {
		return readAll(STORE_STOCK_LEVELS, storeStockLevelsUri(itemCode), STORE_STOCK_LEVEL_ROWS);
	}

	// ─── 3.7.0, ZEN own stores (step Z9): transferOrders, receiveTransfer ─

	/** The transfers shipped and not fully received (GET; PATCH of a line's qtyToReceive). */
	public static final String TRANSFER_ORDERS = "transferOrders";
	/** The lines of a transfer, under it. */
	public static final String TRANSFER_ORDER_LINES = "transferOrderLines";
	/** The page that receives a transfer ({ transferOrderNo, postingDate }); the request is not kept. */
	public static final String RECEIVE_TRANSFER = "receiveTransfer";
	private static final ParameterizedTypeReference<ZenCollection<ZenTransferOrderRow>> TRANSFER_ORDER_ROWS =
			new ParameterizedTypeReference<ZenCollection<ZenTransferOrderRow>>() {
			};
	private static final ParameterizedTypeReference<ZenCollection<ZenTransferOrderLineRow>> TRANSFER_ORDER_LINE_ROWS =
			new ParameterizedTypeReference<ZenCollection<ZenTransferOrderLineRow>>() {
			};

	/** base-url / api-path / companies(id) / transferOrders. */
	public String transferOrdersAddress() {
		return page(TRANSFER_ORDERS).build().toUriString();
	}

	/** transferOrders?$filter=transferToCode eq 'L' (a quote doubled): the headers only, no $expand. */
	public URI transferOrdersUri(String locationCode) {
		return page(TRANSFER_ORDERS).queryParam("$filter", "transferToCode eq '" + quoted(locationCode) + "'").build()
				.encode().toUri();
	}

	/**
	 * transferOrders?$filter=number eq 'N' and transferToCode eq 'L'&$expand=transferOrderLines (quotes doubled): one
	 * transfer of this store, with its lines.
	 */
	public URI transferOrderUri(String locationCode, String number) {
		return page(TRANSFER_ORDERS)
				.queryParam("$filter", "number eq '" + quoted(number) + "' and transferToCode eq '" + quoted(locationCode)
						+ "'")
				.queryParam("$expand", TRANSFER_ORDER_LINES).build().encode().toUri();
	}

	/** The transfers shipped to this location and not fully received, their headers only, next links followed. */
	public List<ZenTransferOrderRow> readTransferOrders(String locationCode) {
		return readAll(TRANSFER_ORDERS, transferOrdersUri(locationCode), TRANSFER_ORDER_ROWS);
	}

	/**
	 * The rows of one transfer number of this location, with ALL their lines, as ParaFendri's: Business Central paging
	 * the expanded lines (transferOrderLines@odata.nextLink), the next links are followed to the last page; a line given
	 * twice (same id) is kept once. A page of lines that cannot be read refuses the whole transfer: never given in part.
	 */
	public List<ZenTransferOrderRow> readTransferOrder(String locationCode, String number) {
		URI first = transferOrderUri(locationCode, number);
		List<ZenTransferOrderRow> rows = readAll(TRANSFER_ORDERS, first, TRANSFER_ORDER_ROWS);
		for (ZenTransferOrderRow row : rows) {
			String next = row.getTransferOrderLinesNextLink();
			if (next == null || next.trim().isEmpty()) {
				continue;
			}
			List<ZenTransferOrderLineRow> rest;
			try {
				rest = readAll(TRANSFER_ORDER_LINES, first.resolve(next.trim()), TRANSFER_ORDER_LINE_ROWS);
			} catch (ZenReadException | IllegalArgumentException e) {
				throw new ZenReadException(TRANSFER_ORDER_LINES,
						e instanceof ZenReadException ? ((ZenReadException) e).getStatus() : null,
						"zen: reading the transfer " + number + " failed: its lines after the first page (" + next.trim()
								+ ") could not be read: " + e.getMessage() + "; a transfer is never read in part",
						e);
			}
			row.setTransferOrderLines(allLines(row.getTransferOrderLines(), rest));
			row.setTransferOrderLinesNextLink(null);
		}
		return rows;
	}

	/** The lines of the first page then the others, a line of the same id (trimmed, case ignored) once. */
	static List<ZenTransferOrderLineRow> allLines(List<ZenTransferOrderLineRow> firstPage,
			List<ZenTransferOrderLineRow> rest) {
		List<ZenTransferOrderLineRow> lines = new ArrayList<>();
		Set<String> seen = new HashSet<>();
		for (List<ZenTransferOrderLineRow> page : java.util.Arrays.asList(firstPage, rest)) {
			if (page == null) {
				continue;
			}
			for (ZenTransferOrderLineRow line : page) {
				String id = line.getId() == null ? "" : line.getId().trim().toLowerCase(Locale.ROOT);
				if (id.isEmpty() || seen.add(id)) {
					lines.add(line);
				}
			}
		}
		return lines;
	}

	/** base-url / api-path / companies(id) / transferOrders(id) / transferOrderLines(lineId). */
	public String transferOrderLineAddress(String transferId, String lineId) {
		return transferOrdersAddress() + "(" + transferId.trim() + ")/" + TRANSFER_ORDER_LINES + "(" + lineId.trim() + ")";
	}

	/** The body of the PATCH, { "qtyToReceive": n }. */
	public static Map<String, Object> quantityToReceiveRequest(BigDecimal quantity) {
		return Collections.singletonMap("qtyToReceive", quantity);
	}

	/**
	 * The quantity to receive of one line, PATCH transferOrders(id)/transferOrderLines(lineId) { "qtyToReceive": n }
	 * with If-Match: * (the API's rule), as ParaFendri's. Safe to repeat. Ids that are not GUIDs are refused before
	 * anything is sent. A refusal throws {@link ZenReadException} REFUSED with Business Central's text; no connection:
	 * NOT_REACHABLE; no answer after sending: NO_ANSWER (the line is read again and set again if need be).
	 */
	public void patchTransferOrderLine(String transferId, String lineId, BigDecimal quantity) {
		if (!ZenConfig.isGuid(transferId) || !ZenConfig.isGuid(lineId)) {
			throw new ZenReadException(TRANSFER_ORDER_LINES, null, "zen: setting the quantity to receive failed: the"
					+ " transfer id '" + transferId + "' or the line id '" + lineId + "' is not a Business Central id;"
					+ " nothing was sent", null);
		}
		write(template(), TRANSFER_ORDER_LINES, URI.create(transferOrderLineAddress(transferId, lineId)),
				HttpMethod.PATCH, quantityToReceiveRequest(quantity), "*", String.class,
				"setting the quantity to receive of line " + lineId.trim() + " of transfer " + transferId.trim() + " to "
						+ (quantity == null ? null : quantity.toPlainString()),
				"read again and set again if need be");
	}

	/** base-url / api-path / companies(id) / receiveTransfer. */
	public String receiveTransferAddress() {
		return page(RECEIVE_TRANSFER).build().toUriString();
	}

	/** The body of the POST, { "transferOrderNo": "N", "postingDate": "yyyy-MM-dd" } (no date: none). */
	public static Map<String, String> receiveTransferRequest(String transferOrderNo, LocalDate postingDate) {
		Map<String, String> body = new LinkedHashMap<>();
		body.put("transferOrderNo", transferOrderNo == null ? null : transferOrderNo.trim());
		if (postingDate != null) {
			body.put("postingDate", postingDate.format(DateTimeFormatter.ISO_LOCAL_DATE));
		}
		return body;
	}

	/**
	 * One transfer received, POST receiveTransfer { transferOrderNo, postingDate }, all or nothing, through the receipt's
	 * RestTemplate whoever calls, as ParaFendri's; Business Central's answer, the receipt's row. NOT safe to repeat. A
	 * refusal throws REFUSED with Business Central's text; the connection failed: NOT_REACHABLE (nothing sent); no answer
	 * after sending: NO_ANSWER (it may be received: the transfer is read again before anything else).
	 */
	public ZenReceiveTransferRow postReceiveTransfer(String transferOrderNo, LocalDate postingDate) {
		return write(receiptTemplate, RECEIVE_TRANSFER, URI.create(receiveTransferAddress()), HttpMethod.POST,
				receiveTransferRequest(transferOrderNo, postingDate), null, ZenReceiveTransferRow.class,
				"receiving the transfer " + transferOrderNo + " (" + RECEIVE_TRANSFER + ")",
				"the transfer is read again before anything else");
	}

	/** One write with a JSON body (If-Match when given); its answer, or a {@link ZenReadException} saying why. */
	private <T> T write(String page, URI uri, HttpMethod method, Object body, String ifMatch, Class<T> answer,
			String what, String after) {
		return write(template(), page, uri, method, body, ifMatch, answer, what, after);
	}

	/** {@link #write} through this RestTemplate. */
	private <T> T write(RestTemplate through, String page, URI uri, HttpMethod method, Object body, String ifMatch,
			Class<T> answer, String what, String after) {
		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(MediaType.APPLICATION_JSON);
		headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
		if (ifMatch != null) {
			headers.set(HttpHeaders.IF_MATCH, ifMatch);
		}
		try {
			return through.exchange(uri, method, new HttpEntity<>(body, headers), answer).getBody();
		} catch (HttpStatusCodeException e) {
			throw new ZenReadException(page, e.getRawStatusCode(), "zen: " + what + " failed: HTTP "
					+ e.getRawStatusCode() + " " + e.getStatusText() + ": "
					+ errorText(e.getResponseBodyAsString(java.nio.charset.StandardCharsets.UTF_8)), e);
		} catch (ResourceAccessException e) {
			throw new ZenReadException(page, null, "zen: " + what + " failed: no answer or timeout (" + e.getMessage()
					+ "); " + after, e).withFailure(ZenReadException.ofPost(e));
		} catch (RestClientException e) {
			throw new ZenReadException(page, null, "zen: " + what + " failed: " + e.getMessage(), e);
		}
	}

	/** Business Central's error text (error.code: error.message), else the body as it is (500 characters at most). */
	static String errorText(String body) {
		String text = body == null ? "" : body.trim();
		try {
			JsonNode error = JSON.readTree(text).path("error");
			if (error.hasNonNull("message")) {
				String code = error.path("code").asText("");
				return (code.isEmpty() ? "" : code + ": ") + error.get("message").asText();
			}
		} catch (Exception e) {
			// not JSON: the body as it is
		}
		return text.length() > 500 ? text.substring(0, 500) + "..." : text;
	}

	// ─── Step 9: the invoices (ZEN's franchise API) ──────────────

	/** Invoice numbers per GET when they are read again by number (a short URL), as Happyness. */
	static final int NUMBERS_PER_READ = 20;

	/**
	 * {@link #invoicesAfterFilter}, $orderby=number, $top=invoices.page-size, the next links followed up to page-size,
	 * the lines expanded with their own $select. No $select on the header: cancelled and corrective are read once the
	 * page gives them, and a field named there that the page does not have would fail the read (HTTP 400).
	 */
	@Override
	public List<ZenInvoiceRow> readInvoicesAfter(String yearPrefix, String afterNumber,
			Collection<String> customerNumbers) {
		if (customerNumbers == null || customerNumbers.isEmpty()) {
			return new ArrayList<>();
		}
		return readInvoices(invoicesAfterFilter(yearPrefix, afterNumber, customerNumbers),
				properties.getInvoices().getPageSize());
	}

	/** $filter=number eq '..' or number eq '..', {@link #NUMBERS_PER_READ} numbers per GET, the lines of the read. */
	@Override
	public List<ZenInvoiceRow> readInvoicesByNumbers(List<String> numbers) {
		List<ZenInvoiceRow> rows = new ArrayList<>();
		if (numbers == null) {
			return rows;
		}
		for (int from = 0; from < numbers.size(); from += NUMBERS_PER_READ) {
			List<String> some = numbers.subList(from, Math.min(from + NUMBERS_PER_READ, numbers.size()));
			rows.addAll(readInvoices(numbersFilter(some), some.size()));
		}
		return rows;
	}

	/** One GET: $filter={@link #firstInvoiceFilter}, $orderby=number, $top=1, $select=number. */
	@Override
	public String readFirstInvoiceNumber(String numberPrefix, Collection<String> customerNumbers) {
		if (customerNumbers == null || customerNumbers.isEmpty()) {
			return null;
		}
		String page = properties.getInvoices().getPage().trim();
		URI uri = invoicesPage().queryParam("$filter", firstInvoiceFilter(numberPrefix, customerNumbers))
				.queryParam("$orderby", ZenInvoiceRow.NO).queryParam("$top", 1).queryParam("$select", ZenInvoiceRow.NO)
				.build().encode().toUri();
		ZenCollection<ZenInvoiceRow> body = get(page, uri, INVOICES);
		if (body == null || body.getValue() == null || body.getValue().isEmpty()) {
			return null;
		}
		String number = body.getValue().get(0).getNumber();
		return number.isEmpty() ? null : number;
	}

	@Override
	public String invoicesPageUrl() {
		return invoicesPage().build().toUriString();
	}

	/**
	 * startswith(number,'FVE26') [and number gt 'FVE2600001'] and ({@link #customersFilter}): only startswith on a first
	 * read; number gt alone would also give the later years (the numbers are compared as text). Quotes doubled.
	 */
	public static String invoicesAfterFilter(String yearPrefix, String afterNumber, Collection<String> customerNumbers) {
		return "startswith(" + ZenInvoiceRow.NO + ",'" + quoted(yearPrefix) + "')"
				+ (afterNumber == null || afterNumber.trim().isEmpty() ? ""
						: " and " + ZenInvoiceRow.NO + " gt '" + quoted(afterNumber) + "'")
				+ " and " + customersFilter(customerNumbers);
	}

	/** startswith(number,'FVE') and ({@link #customersFilter}). */
	public static String firstInvoiceFilter(String numberPrefix, Collection<String> customerNumbers) {
		return "startswith(" + ZenInvoiceRow.NO + ",'" + quoted(numberPrefix) + "') and " + customersFilter(customerNumbers);
	}

	/**
	 * (sellToCustomerNo eq 'A' or sellToCustomerNo eq 'B'), in brackets (and binds before or): each number trimmed,
	 * in upper case (a NAV customer number is a code, upper case; the head office matches a store at any case), once, a
	 * blank one left out, quotes doubled.
	 */
	public static String customersFilter(Collection<String> customerNumbers) {
		Set<String> numbers = new LinkedHashSet<>();
		for (String number : customerNumbers == null ? new ArrayList<String>() : customerNumbers) {
			String text = number == null ? "" : number.trim().toUpperCase(Locale.ROOT);
			if (!text.isEmpty()) {
				numbers.add(text);
			}
		}
		StringBuilder filter = new StringBuilder();
		for (String number : numbers) {
			filter.append(filter.length() == 0 ? "" : " or ").append(ZenInvoiceRow.CUSTOMER_NO).append(" eq '")
					.append(quoted(number)).append("'");
		}
		return "(" + filter + ")";
	}

	/** number eq 'x' or number eq 'y', quotes doubled. */
	public static String numbersFilter(List<String> numbers) {
		StringBuilder filter = new StringBuilder();
		for (String number : numbers) {
			filter.append(filter.length() == 0 ? "" : " or ").append(ZenInvoiceRow.NO).append(" eq '")
					.append(quoted(number)).append("'");
		}
		return filter.toString();
	}

	/**
	 * The invoices of the filter, by number, at most max (the next links followed until then), their lines resolved. No
	 * $select on the header ({@link #readInvoicesAfter}).
	 */
	private List<ZenInvoiceRow> readInvoices(String filter, int max) {
		ZenProperties.Invoices settings = properties.getInvoices();
		String page = settings.getPage().trim();
		String expand = settings.getLinesExpand().trim();
		URI uri = invoicesPage().queryParam("$filter", filter).queryParam("$orderby", ZenInvoiceRow.NO)
				.queryParam("$top", max).queryParam("$expand", expand + "($select=" + ZenInvoiceLineRow.FIELDS + ")")
				.build().encode().toUri();
		List<ZenInvoiceRow> rows = new ArrayList<>();
		URI next = uri;
		while (next != null && rows.size() < max) {
			ZenCollection<ZenInvoiceRow> body = get(page, next, INVOICES);
			if (body == null || body.getValue() == null) {
				break;
			}
			rows.addAll(body.getValue());
			String link = body.getNextLink();
			next = link == null || link.trim().isEmpty() ? null : URI.create(link.trim());
		}
		List<ZenInvoiceRow> kept = rows.size() > max ? new ArrayList<>(rows.subList(0, max)) : rows;
		for (ZenInvoiceRow row : kept) {
			row.resolveLines(expand);
		}
		return kept;
	}

	/**
	 * base-url / invoices.api-path / companies(id) / the invoices page (the id found first, as for the other pages), or a
	 * whole address as it is (no lookup).
	 */
	private UriComponentsBuilder invoicesPage() {
		return UriComponentsBuilder.fromHttpUrl(
				properties.invoicesPageAddress(properties.invoicesPageIsAddress() ? null : companyId()));
	}

	/** A page under companies(id) (the id found first), or a whole address as it is (no lookup). */
	private UriComponentsBuilder page(String page) {
		String name = page == null ? "" : page.trim();
		boolean whole = name.startsWith("http://") || name.startsWith("https://");
		return UriComponentsBuilder.fromHttpUrl(properties.pageAddress(page, whole ? null : companyId()));
	}

	/**
	 * Step 10: the company's id in the API: company-id when set (no call); else looked up once by company (the name),
	 * GET api-path/companies?$filter=name eq '<name>' (a quote doubled, the address encoded as for Happyness), then kept.
	 * No company of that name: {@link ZenReadException} naming it.
	 */
	public String companyId() {
		String known = companyId;
		if (known != null) {
			return known;
		}
		String configured = properties.getCompanyId() == null ? "" : properties.getCompanyId().trim();
		if (!configured.isEmpty()) {
			companyId = configured;
			return configured;
		}
		String name = properties.getCompany() == null ? "" : properties.getCompany().trim();
		URI uri = UriComponentsBuilder.fromHttpUrl(properties.apiAddress() + COMPANIES)
				.queryParam("$filter", "name eq '" + quoted(name) + "'").build().encode().toUri();
		ZenCollection<ZenCompanyRow> body = get(COMPANIES, uri, new ParameterizedTypeReference<ZenCollection<ZenCompanyRow>>() {
		});
		List<ZenCompanyRow> rows = body == null || body.getValue() == null ? new ArrayList<>() : body.getValue();
		if (rows.isEmpty() || rows.get(0).getId() == null || rows.get(0).getId().trim().isEmpty()) {
			throw new ZenReadException(COMPANIES, "zen: no company named '" + name + "' in the API (" + uri
					+ "): check erp.zen.company, or set erp.zen.company-id", null);
		}
		companyId = rows.get(0).getId().trim();
		return companyId;
	}

	private <T> List<T> readAll(String page, URI first, ParameterizedTypeReference<ZenCollection<T>> type) {
		List<T> rows = new ArrayList<>();
		URI next = first;
		while (next != null) {
			ZenCollection<T> body = get(page, next, type);
			if (body == null || body.getValue() == null) {
				break;
			}
			rows.addAll(body.getValue());
			String link = body.getNextLink();
			next = link == null || link.trim().isEmpty() ? null : URI.create(link.trim());
		}
		return rows;
	}

	private <T> ZenCollection<T> get(String page, URI uri, ParameterizedTypeReference<ZenCollection<T>> type) {
		try {
			ResponseEntity<ZenCollection<T>> answer = template().exchange(uri, HttpMethod.GET, null, type);
			return answer.getBody();
		} catch (HttpStatusCodeException e) {
			throw new ZenReadException(page, "zen: reading the page " + page + " failed: HTTP " + e.getRawStatusCode() + " "
					+ e.getStatusText() + " (" + uri + ")", e);
		} catch (ResourceAccessException e) {
			throw new ZenReadException(page, "zen: reading the page " + page + " failed: no answer or timeout ("
					+ e.getMessage() + ")", e);
		} catch (RestClientException e) {
			throw new ZenReadException(page, "zen: reading the page " + page + " failed: " + e.getMessage(), e);
		}
	}

	static String quoted(String value) {
		return value == null ? "" : value.trim().replace("'", "''");
	}

	// ─── 3.1.1: the store orders (infoArticles, commandesVente) ─

	private static final ObjectMapper JSON = new ObjectMapper();

	/**
	 * GET infoArticles?$filter=article eq '..' and client eq '..': NAV's stock of every variant of the item for the
	 * store's ERP customer (ZEN's page has no location).
	 */
	public List<ErpVariantStockDTO> readVariantStock(String itemNo, String customerNo) {
		String name = ZenOrderFields.VARIANT_STOCK_PAGE;
		URI uri = page(name).queryParam("$filter", ZenOrderFields.stockFilter(itemNo, customerNo)).build().encode()
				.toUri();
		return ZenOrderFields.stockRows(json(name, uri, HttpMethod.GET, null), ZoneId.systemDefault());
	}

	/**
	 * GET commandesVente?$filter=referenceZS eq '..'&amp;$expand=lignesCommande: NAV's order of this store order number
	 * with its lines; null when there is none. A page that cannot answer it throws (the order is then
	 * not posted).
	 */
	public JsonNode findSalesOrder(String externalDocumentNo) {
		String name = ZenOrderFields.SALES_ORDERS_PAGE;
		URI uri = page(name).queryParam("$filter", ZenOrderFields.lookupFilter(externalDocumentNo))
				.queryParam("$expand", ZenOrderFields.ORDER_LINES).build().encode().toUri();
		return ZenOrderFields.orderOf(json(name, uri, HttpMethod.GET, null));
	}

	/** GET commandesVente(id)?$expand=lignesCommande: NAV's order of this id with its lines. */
	public JsonNode readSalesOrder(String id) {
		String name = ZenOrderFields.orderPage(id);
		URI uri = page(name).queryParam("$expand", ZenOrderFields.ORDER_LINES).build().encode().toUri();
		return ZenOrderFields.orderOf(json(name, uri, HttpMethod.GET, null));
	}

	/** POST commandesVente with the order's body (JSON; the header, its lines nested or not): NAV's answer. */
	public JsonNode postSalesOrder(JsonNode body) {
		String name = ZenOrderFields.SALES_ORDERS_PAGE;
		return json(name, page(name).build().encode().toUri(), HttpMethod.POST, body);
	}

	/** POST commandesVente(id)/lignesCommande with one line: NAV's answer. */
	public JsonNode postSalesOrderLine(String orderId, JsonNode line) {
		String name = ZenOrderFields.orderLinesPage(orderId);
		return json(name, page(name).build().encode().toUri(), HttpMethod.POST, line);
	}

	/** The address of the sales orders page (the communications log; the interceptor allows a POST there only). */
	public String salesOrdersUrl() {
		return page(ZenOrderFields.SALES_ORDERS_PAGE).build().toUriString();
	}

	/** One call with a JSON body or none, its JSON answer (null when empty); an error throws as a read does. */
	private JsonNode json(String page, URI uri, HttpMethod method, JsonNode body) {
		String what = method == HttpMethod.GET ? "reading the page " + page : "posting to the page " + page;
		try {
			HttpHeaders headers = new HttpHeaders();
			headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
			HttpEntity<String> entity;
			if (body == null) {
				entity = new HttpEntity<>(headers);
			} else {
				headers.setContentType(MediaType.APPLICATION_JSON);
				entity = new HttpEntity<>(JSON.writeValueAsString(body), headers);
			}
			ResponseEntity<String> answer = template().exchange(uri, method, entity, String.class);
			String text = answer.getBody();
			return text == null || text.trim().isEmpty() ? null : JSON.readTree(text);
		} catch (HttpStatusCodeException e) {
			String detail = e.getResponseBodyAsString();
			throw new ZenReadException(page, "zen: " + what + " failed: HTTP " + e.getRawStatusCode() + " "
					+ e.getStatusText() + " (" + uri + ")" + (detail == null || detail.trim().isEmpty() ? ""
							: ": " + (detail.length() > 500 ? detail.substring(0, 500) : detail)), e);
		} catch (ResourceAccessException e) {
			throw new ZenReadException(page, "zen: " + what + " failed: no answer or timeout (" + e.getMessage() + ")", e);
		} catch (RestClientException | IOException e) {
			throw new ZenReadException(page, "zen: " + what + " failed: " + e.getMessage(), e);
		}
	}
}
