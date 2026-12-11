package com.digithink.zsretail.connector.parafendri.client;

import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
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
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import com.digithink.zsretail.connector.parafendri.ParafendriConnectorDescriptor;
import com.digithink.zsretail.connector.parafendri.config.ParafendriConfig;
import com.digithink.zsretail.connector.parafendri.config.ParafendriProperties;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriBarcodeRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriClosing;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriClosingRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriCollection;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriCompanyRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriCustomerRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriItemCategoryRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriLocationRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriReceiveTransferRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriSalesOrder;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriSalesOrderRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriSalesReturnOrder;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriShipAndInvoiceRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriStoreStockLevelRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriStockPointRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriTransferOrderLineRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriTransferOrderRow;
import com.digithink.zsretail.connector.parafendri.mapper.ParafendriMapper;
import com.digithink.zsretail.erp.api.ConditionalOnErpConnector;
import com.digithink.zsretail.erp.api.ErpQuickCalls;
import com.digithink.zsretail.erp.api.dto.ErpFailure;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * ParaFendri, step 0: the reads of the custom API, GET only, following @odata.nextLink to the end. Step 0 reads one
 * page, the companies of the API (api-path/companies), and checks that company-id is among them: the connection test.
 * Step 1: the locations of the company (the points de vente) and the check of one code. Step 2: the tree itemCategories. An HTTP error, a timeout or no
 * answer throws {@link ParafendriReadException} naming the page and the status. No retry. Called once after the start
 * by {@code ParafendriConnectionCheck}, on its own thread.
 */
@Component
@ConditionalOnErpConnector(ParafendriConnectorDescriptor.NAME)
public class ParafendriRestClient {

	/** The page of the companies of the API, under api-path (not under a company). */
	static final String COMPANIES = "companies";
	private static final ParameterizedTypeReference<ParafendriCollection<ParafendriCompanyRow>> COMPANY_ROWS =
			new ParameterizedTypeReference<ParafendriCollection<ParafendriCompanyRow>>() {
			};
	/** Step 1: the page of the points de vente, under companies(company-id). */
	static final String LOCATIONS = "locations";
	static final String LOCATION_FIELDS = "code,name,lastModifiedDateTime";
	private static final ParameterizedTypeReference<ParafendriCollection<ParafendriLocationRow>> LOCATION_ROWS =
			new ParameterizedTypeReference<ParafendriCollection<ParafendriLocationRow>>() {
			};
	private static final ParameterizedTypeReference<ParafendriCollection<ParafendriSalesOrderRow>> SALES_ORDER_ROWS =
			new ParameterizedTypeReference<ParafendriCollection<ParafendriSalesOrderRow>>() {
			};
	private static final ParameterizedTypeReference<ParafendriCollection<ParafendriShipAndInvoiceRow>> SHIP_AND_INVOICE_ROWS =
			new ParameterizedTypeReference<ParafendriCollection<ParafendriShipAndInvoiceRow>>() {
			};
	/** Step 4: the barcodes of the company, under companies(company-id). */
	static final String BARCODES = "barCodes";
	private static final ParameterizedTypeReference<ParafendriCollection<ParafendriBarcodeRow>> BARCODE_ROWS =
			new ParameterizedTypeReference<ParafendriCollection<ParafendriBarcodeRow>>() {
			};
	/** Step 3: the items of each point de vente, under companies(company-id). */
	static final String STOCK_POINTS = "stockPoints";
	private static final ParameterizedTypeReference<ParafendriCollection<ParafendriStockPointRow>> STOCK_POINT_ROWS =
			new ParameterizedTypeReference<ParafendriCollection<ParafendriStockPointRow>>() {
			};
	/** Step 2: the tree of catégories, familles, sous-familles and sections, under companies(company-id). */
	static final String ITEM_CATEGORIES = "itemCategories";
	private static final ParameterizedTypeReference<ParafendriCollection<ParafendriItemCategoryRow>> ITEM_CATEGORY_ROWS =
			new ParameterizedTypeReference<ParafendriCollection<ParafendriItemCategoryRow>>() {
			};

	private final RestTemplate restTemplate;
	/** 3.6.0: the short timeouts, inside ErpQuickCalls.run (the "invoice now" click). */
	private final RestTemplate quickTemplate;
	/** 3.6.0, Réception transfert: the receipt's timeouts (POST receiveTransfer, ParafendriConfig.RECEIPT_READ_SECONDS). */
	private final RestTemplate receiptTemplate;
	private final ParafendriProperties properties;

	/** One RestTemplate for every call (the tests). */
	public ParafendriRestClient(RestTemplate restTemplate, ParafendriProperties properties) {
		this(restTemplate, restTemplate, restTemplate, properties);
	}

	/** The job's and the quick RestTemplates, the receipt through the quick one (the tests). */
	public ParafendriRestClient(RestTemplate restTemplate, RestTemplate quickTemplate, ParafendriProperties properties) {
		this(restTemplate, quickTemplate, quickTemplate, properties);
	}

	@Autowired
	public ParafendriRestClient(@Qualifier(ParafendriConfig.REST_TEMPLATE) RestTemplate restTemplate,
			@Qualifier(ParafendriConfig.QUICK_REST_TEMPLATE) RestTemplate quickTemplate,
			@Qualifier(ParafendriConfig.RECEIPT_REST_TEMPLATE) RestTemplate receiptTemplate,
			ParafendriProperties properties) {
		this.restTemplate = restTemplate;
		this.quickTemplate = quickTemplate;
		this.receiptTemplate = receiptTemplate;
		this.properties = properties;
	}

	/** 3.6.0: the job's timeouts, or the short ones inside ErpQuickCalls.run. */
	private RestTemplate template() {
		return ErpQuickCalls.active() ? quickTemplate : restTemplate;
	}

	/** Every company of the API: GET base-url/api-path/companies. */
	public List<ParafendriCompanyRow> readCompanies() {
		return readAll(COMPANIES, URI.create(properties.apiAddress() + COMPANIES), COMPANY_ROWS);
	}

	/**
	 * The connection test: the companies read, and the row of company-id (its case ignored). None of that id:
	 * {@link ParafendriReadException} naming it and the companies found.
	 */
	public ParafendriCompanyRow checkCompany() {
		String wanted = properties.getCompanyId() == null ? "" : properties.getCompanyId().trim();
		List<ParafendriCompanyRow> rows = readCompanies();
		for (ParafendriCompanyRow row : rows) {
			if (row.getId() != null && row.getId().trim().equalsIgnoreCase(wanted)) {
				return row;
			}
		}
		String found = rows.isEmpty() ? "none"
				: rows.stream().map(row -> row.getId() + " (" + row.getName() + ")").collect(Collectors.joining(", "));
		throw new ParafendriReadException(COMPANIES, null, "parafendri: no company with id " + wanted + " in the API ("
				+ properties.apiAddress() + COMPANIES + "), companies found: " + found + ": check "
				+ ParafendriProperties.PREFIX + ".company-id", null);
	}

	/**
	 * Step 1: every location of the company, GET companies(company-id)/locations?$select=code,name,lastModifiedDateTime,
	 * next links followed.
	 */
	public List<ParafendriLocationRow> readLocations() {
		URI uri = UriComponentsBuilder.fromHttpUrl(properties.companyAddress() + LOCATIONS)
				.queryParam("$select", LOCATION_FIELDS).build().encode().toUri();
		return readAll(LOCATIONS, uri, LOCATION_ROWS);
	}

	/**
	 * Step 2: every row of the tree of the company, GET companies(company-id)/itemCategories, next links followed (no
	 * $select: the fields not used are ignored).
	 */
	public List<ParafendriItemCategoryRow> readItemCategories() {
		return readAll(ITEM_CATEGORIES, URI.create(itemCategoriesAddress()), ITEM_CATEGORY_ROWS);
	}

	/** Step 2: the address of the tree, for the communications log. */
	public String itemCategoriesAddress() {
		return properties.companyAddress() + ITEM_CATEGORIES;
	}

	/**
	 * Step 3: the rows of one point de vente, from a checkpoint when there is one (see {@link #stockPointsUri}), next
	 * links followed.
	 */
	public List<ParafendriStockPointRow> readStockPoints(String locationCode, OffsetDateTime since) {
		return readAll(STOCK_POINTS, stockPointsUri(locationCode, since), STOCK_POINT_ROWS);
	}

	/** Step 3: the first page only of the rows of one point de vente, its next link with it (the live test). */
	public ParafendriCollection<ParafendriStockPointRow> readStockPointsFirstPage(String locationCode,
			OffsetDateTime since) {
		return get(STOCK_POINTS, stockPointsUri(locationCode, since), STOCK_POINT_ROWS);
	}

	/**
	 * Step 3: companies(company-id)/stockPoints?$filter=locationCode eq 'X' (a quote doubled), and from a checkpoint
	 * "and lastModifiedDateTime ge" its time in UTC: ge as ZEN's, so that a row Business Central wrote in the same tick of
	 * its SQL datetime (1/300 s) as the newest row read before is never missed (the few rows of that time are read again;
	 * the import is the same). No $select: the fields not used are ignored.
	 */
	public URI stockPointsUri(String locationCode, OffsetDateTime since) {
		return UriComponentsBuilder.fromHttpUrl(properties.companyAddress() + STOCK_POINTS)
				.queryParam("$filter", stockPointsFilter(locationCode, since)).build().encode().toUri();
	}

	/** locationCode eq 'X' [and lastModifiedDateTime ge 2026-10-23T17:13:20.627Z]: the time in UTC, no + in the address. */
	public static String stockPointsFilter(String locationCode, OffsetDateTime since) {
		String filter = "locationCode eq '" + quoted(locationCode) + "'";
		return since == null ? filter : filter + " and lastModifiedDateTime ge " + utc(since);
	}

	/**
	 * Step 4: the barcodes of the company (company-wide, no location), every row without a checkpoint, else the rows with
	 * lastModifiedDateTime ge its time in UTC (ge as stockPoints), next links followed.
	 */
	public List<ParafendriBarcodeRow> readBarcodes(OffsetDateTime since) {
		return readAll(BARCODES, barcodesUri(since), BARCODE_ROWS);
	}

	/** Step 4: the first page only of {@link #readBarcodes}, its next link with it (the live test). */
	public ParafendriCollection<ParafendriBarcodeRow> readBarcodesFirstPage(OffsetDateTime since) {
		return get(BARCODES, barcodesUri(since), BARCODE_ROWS);
	}

	/** Step 4: companies(company-id)/barCodes[?$filter=lastModifiedDateTime ge <time in UTC>]. */
	public URI barcodesUri(OffsetDateTime since) {
		UriComponentsBuilder builder = UriComponentsBuilder.fromHttpUrl(properties.companyAddress() + BARCODES);
		if (since != null) {
			builder.queryParam("$filter", "lastModifiedDateTime ge " + utc(since));
		}
		return builder.build().encode().toUri();
	}

	/**
	 * Step 4: every barcode of these items, $filter=itemNo eq 'A' or itemNo eq 'B' (a quote doubled), {@link
	 * #ITEMS_PER_BARCODE_READ} items per GET, next links followed.
	 */
	public List<ParafendriBarcodeRow> readBarcodesOfItems(List<String> itemNos) {
		List<ParafendriBarcodeRow> rows = new ArrayList<>();
		if (itemNos == null) {
			return rows;
		}
		for (int from = 0; from < itemNos.size(); from += ITEMS_PER_BARCODE_READ) {
			List<String> batch = itemNos.subList(from, Math.min(from + ITEMS_PER_BARCODE_READ, itemNos.size()));
			URI uri = UriComponentsBuilder.fromHttpUrl(properties.companyAddress() + BARCODES)
					.queryParam("$filter", itemsFilter(batch)).build().encode().toUri();
			rows.addAll(readAll(BARCODES, uri, BARCODE_ROWS));
		}
		return rows;
	}

	/** Head office catalogue: the address of a page of the company (no query), for the communications log. */
	public String pageAddress(String page) {
		return properties.companyAddress() + page;
	}

	/** Head office catalogue: barcode rows per page of {@link #readBarcodesAfter} (the engine's cursor). */
	public static final int BARCODE_PAGE_SIZE = 1000;

	/**
	 * Head office catalogue, the engine's cursor (ZEN's contract, step 12a): one page by lastModifiedDateTime, $top
	 * {@link #BARCODE_PAGE_SIZE}, the rows above the position ({@link #barcodesAfterFilter}; none: from the start). A full
	 * page may end in the middle of a millisecond whose other rows are on the next page, past the cursor: then every row
	 * of its last millisecond is read too ({@link #barcodesAtFilter}, next links followed), a row already on the page
	 * (same id) once. Checked live on 2026-11-01: orderby, top, gt, lt and eq on a millisecond.
	 */
	public List<ParafendriBarcodeRow> readBarcodesAfter(long position) {
		UriComponentsBuilder first = UriComponentsBuilder.fromHttpUrl(properties.companyAddress() + BARCODES);
		String filter = barcodesAfterFilter(position);
		if (filter != null) {
			first.queryParam("$filter", filter);
		}
		URI uri = first.queryParam("$orderby", MODIFIED).queryParam("$top", BARCODE_PAGE_SIZE).build().encode().toUri();
		ParafendriCollection<ParafendriBarcodeRow> body = get(BARCODES, uri, BARCODE_ROWS);
		List<ParafendriBarcodeRow> rows = body == null || body.getValue() == null ? new ArrayList<>()
				: new ArrayList<>(body.getValue());
		if (rows.size() < BARCODE_PAGE_SIZE) {
			return rows;
		}
		long last = rows.stream().mapToLong(row -> ParafendriMapper.position(row.getLastModifiedDateTime())).max()
				.getAsLong();
		URI rest = UriComponentsBuilder.fromHttpUrl(properties.companyAddress() + BARCODES)
				.queryParam("$filter", barcodesAtFilter(last)).build().encode().toUri();
		Set<String> seen = rows.stream().map(ParafendriRestClient::rowKey).collect(Collectors.toCollection(HashSet::new));
		for (ParafendriBarcodeRow row : readAll(BARCODES, rest, BARCODE_ROWS)) {
			if (seen.add(rowKey(row))) {
				rows.add(row);
			}
		}
		return rows;
	}

	static final String MODIFIED = "lastModifiedDateTime";

	/** lastModifiedDateTime gt the position's instant; none for position 0 (the first read: every row). */
	public static String barcodesAfterFilter(long position) {
		return position <= 0 ? null : MODIFIED + " gt " + instant(position);
	}

	/** Every row of one position: eq its instant; for the empty date's position, every row before 1970. */
	public static String barcodesAtFilter(long position) {
		if (position <= ParafendriMapper.EMPTY_DATE_POSITION) {
			return MODIFIED + " lt " + instant(0);
		}
		return MODIFIED + " eq " + instant(position);
	}

	private static String instant(long millis) {
		return DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(millis));
	}

	/** The row's GUID id; without one, its value and item. */
	private static String rowKey(ParafendriBarcodeRow row) {
		String id = row.getId() == null ? "" : row.getId().trim();
		return id.isEmpty() ? "barCode:" + row.getBarCode() + "|" + row.getItemNo() : id;
	}

	/** itemNo eq 'A' or itemNo eq 'B' */
	static String itemsFilter(List<String> itemNos) {
		StringBuilder filter = new StringBuilder();
		for (String itemNo : itemNos) {
			filter.append(filter.length() == 0 ? "" : " or ").append("itemNo eq '").append(quoted(itemNo)).append("'");
		}
		return filter.toString();
	}

	// ─── Step 6: the tickets, posted as sales orders ────────────

	/** Step 6: base-url / api-path / companies(company-id) / salesOrders. */
	public String salesOrdersAddress() {
		return properties.companyAddress() + ParafendriConfig.SALES_ORDERS;
	}

	/** Step 6: the sales orders of one ticket, GET salesOrders?$filter=ticketNo eq 'X' (a quote doubled). */
	public List<ParafendriSalesOrderRow> readSalesOrdersOfTicket(String ticketNo) {
		URI uri = UriComponentsBuilder.fromHttpUrl(salesOrdersAddress())
				.queryParam("$filter", "ticketNo eq '" + quoted(ticketNo) + "'").build().encode().toUri();
		return readAll(ParafendriConfig.SALES_ORDERS, uri, SALES_ORDER_ROWS);
	}

	/**
	 * 3.6.0, step 3 part 4a: the sales order of this number, GET salesOrders?$filter=number eq 'X' (number filters in
	 * BC), to read the invoice fields it was posted with.
	 */
	public List<ParafendriSalesOrderRow> readSalesOrdersByNumber(String number) {
		URI uri = UriComponentsBuilder.fromHttpUrl(salesOrdersAddress())
				.queryParam("$filter", "number eq '" + quoted(number) + "'").build().encode().toUri();
		return readAll(ParafendriConfig.SALES_ORDERS, uri, SALES_ORDER_ROWS);
	}

	/**
	 * 3.6.0, step 3 part 4b: the invoice fields of one sales order changed, PATCH salesOrders(<id>) {vatRegistrationNo[,
	 * billToName]} with If-Match: its etag (read just before; none: "*"). Safe to repeat. A refusal throws
	 * {@link ParafendriReadException} REFUSED with Business Central's text; 412 (the order changed meanwhile), no
	 * answer or no connection: NOT_REACHABLE (nothing to fear in sending it again: the next run reads it again).
	 */
	public void patchSalesOrderInvoiceFields(String id, String etag, String billToName, String vatRegistrationNo) {
		String page = ParafendriConfig.SALES_ORDERS;
		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(MediaType.APPLICATION_JSON);
		headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
		headers.set(HttpHeaders.IF_MATCH, etag == null || etag.trim().isEmpty() ? "*" : etag.trim());
		Map<String, String> body = new java.util.LinkedHashMap<>();
		if (vatRegistrationNo != null && !vatRegistrationNo.trim().isEmpty()) {
			body.put("vatRegistrationNo", vatRegistrationNo.trim());
		}
		if (billToName != null && !billToName.trim().isEmpty()) {
			body.put("billToName", billToName.trim());
		}
		URI uri = URI.create(salesOrdersAddress() + "(" + id.trim() + ")");
		try {
			template().exchange(uri, HttpMethod.PATCH, new HttpEntity<>(body, headers), String.class);
		} catch (HttpStatusCodeException e) {
			ParafendriReadException failed = new ParafendriReadException(page, e.getRawStatusCode(),
					"parafendri: changing the invoice name and matricule of sales order " + id + " failed: HTTP "
							+ e.getRawStatusCode() + " " + e.getStatusText() + ": "
							+ errorText(e.getResponseBodyAsString(java.nio.charset.StandardCharsets.UTF_8)), e);
			throw e.getRawStatusCode() == 412 ? failed.withFailure(ErpFailure.NOT_REACHABLE) : failed;
		} catch (ResourceAccessException e) {
			throw new ParafendriReadException(page, null, "parafendri: changing the invoice name and matricule of sales"
					+ " order " + id + " failed: no answer or timeout (" + e.getMessage() + "); asked again next run", e)
					.withFailure(ErpFailure.NOT_REACHABLE);
		} catch (RestClientException e) {
			throw new ParafendriReadException(page, null, "parafendri: changing the invoice name and matricule of sales"
					+ " order " + id + " failed: " + e.getMessage(), e);
		}
	}

	/**
	 * Step 6: one ticket posted, its lines in the same POST (deep insert); Business Central's answer, the header with its
	 * number and orderStatus. A refusal throws {@link ParafendriReadException} naming the status and Business Central's
	 * own error text; no answer (a timeout) too: the ticket may have been created, which the next run's lookup finds.
	 */
	public ParafendriSalesOrderRow postSalesOrder(ParafendriSalesOrder order) {
		String page = ParafendriConfig.SALES_ORDERS;
		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(MediaType.APPLICATION_JSON);
		headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
		try {
			return template().exchange(URI.create(salesOrdersAddress()), HttpMethod.POST,
					new HttpEntity<>(order, headers), ParafendriSalesOrderRow.class).getBody();
		} catch (HttpStatusCodeException e) {
			throw new ParafendriReadException(page, e.getRawStatusCode(), "parafendri: posting the ticket "
					+ order.getTicketNo() + " to " + page + " failed: HTTP " + e.getRawStatusCode() + " "
					+ e.getStatusText() + ": " + errorText(e.getResponseBodyAsString()), e);
		} catch (ResourceAccessException e) {
			throw new ParafendriReadException(page, null, "parafendri: posting the ticket " + order.getTicketNo()
					+ " to " + page + " failed: no answer or timeout (" + e.getMessage() + "); the next run looks it up"
					+ " before posting again", e).withFailure(ParafendriReadException.ofPost(e));
		} catch (RestClientException e) {
			throw new ParafendriReadException(page, null, "parafendri: posting the ticket " + order.getTicketNo()
					+ " to " + page + " failed: " + e.getMessage(), e);
		}
	}

	// ─── 3.6.0: the returns, posted as sales return orders ────────────

	/** 3.6.0: base-url / api-path / companies(company-id) / salesReturnOrders. */
	public String salesReturnOrdersAddress() {
		return properties.companyAddress() + ParafendriConfig.SALES_RETURN_ORDERS;
	}

	/**
	 * 3.6.0: the sales return orders of one return, GET salesReturnOrders?$filter=ticketNo eq 'X' (a quote doubled), X
	 * the return's ticketNo in Business Central (the store's code, "-", the return number).
	 */
	public List<ParafendriSalesOrderRow> readSalesReturnOrdersOfTicket(String ticketNo) {
		URI uri = UriComponentsBuilder.fromHttpUrl(salesReturnOrdersAddress())
				.queryParam("$filter", "ticketNo eq '" + quoted(ticketNo) + "'").build().encode().toUri();
		return readAll(ParafendriConfig.SALES_RETURN_ORDERS, uri, SALES_ORDER_ROWS);
	}

	/**
	 * 3.6.0: one return posted, its lines in the same POST (deep insert); Business Central's answer, the header with its
	 * number and orderStatus (Entered, or Double for a ticketNo already received). A refusal throws {@link
	 * ParafendriReadException} naming the status and Business Central's own error text; no answer (a timeout) too: the
	 * return may have been created, which the next run's lookup finds.
	 */
	public ParafendriSalesOrderRow postSalesReturnOrder(ParafendriSalesReturnOrder order) {
		String page = ParafendriConfig.SALES_RETURN_ORDERS;
		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(MediaType.APPLICATION_JSON);
		headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
		try {
			return template().exchange(URI.create(salesReturnOrdersAddress()), HttpMethod.POST,
					new HttpEntity<>(order, headers), ParafendriSalesOrderRow.class).getBody();
		} catch (HttpStatusCodeException e) {
			throw new ParafendriReadException(page, e.getRawStatusCode(), "parafendri: posting the return "
					+ order.getTicketNo() + " to " + page + " failed: HTTP " + e.getRawStatusCode() + " "
					+ e.getStatusText() + ": " + errorText(e.getResponseBodyAsString()), e);
		} catch (ResourceAccessException e) {
			throw new ParafendriReadException(page, null, "parafendri: posting the return " + order.getTicketNo()
					+ " to " + page + " failed: no answer or timeout (" + e.getMessage() + "); the next run looks it up"
					+ " before posting again", e).withFailure(ParafendriReadException.ofPost(e));
		} catch (RestClientException e) {
			throw new ParafendriReadException(page, null, "parafendri: posting the return " + order.getTicketNo()
					+ " to " + page + " failed: " + e.getMessage(), e);
		}
	}

	// ─── 3.6.0: a cash session and its payments, posClosings ────────────

	private static final ParameterizedTypeReference<ParafendriCollection<ParafendriClosingRow>> CLOSING_ROWS =
			new ParameterizedTypeReference<ParafendriCollection<ParafendriClosingRow>>() {
			};

	/** 3.6.0: base-url / api-path / companies(company-id) / posClosings. */
	public String posClosingsAddress() {
		return properties.companyAddress() + ParafendriConfig.POS_CLOSINGS;
	}

	/**
	 * 3.6.0: the closing of one point de vente and number, GET posClosings?$filter=locationCode eq 'L' and fenceNo eq
	 * 'F' (quotes doubled; the filter of API v1.2 § 5.2).
	 */
	public List<ParafendriClosingRow> readClosings(String locationCode, String fenceNo) {
		URI uri = UriComponentsBuilder.fromHttpUrl(posClosingsAddress())
				.queryParam("$filter", "locationCode eq '" + quoted(locationCode) + "' and fenceNo eq '"
						+ quoted(fenceNo) + "'")
				.build().encode().toUri();
		return readAll(ParafendriConfig.POS_CLOSINGS, uri, CLOSING_ROWS);
	}

	/**
	 * 3.6.0: one closing posted with its payments (one call, all or nothing); Business Central's answer, the closing's
	 * row. A refusal throws {@link ParafendriReadException} naming the status and Business Central's own error text (the
	 * connector reads "déjà reçue" there); no answer (a timeout) too: the next run looks it up before posting again.
	 */
	public ParafendriClosingRow postClosing(ParafendriClosing closing) {
		String page = ParafendriConfig.POS_CLOSINGS;
		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(MediaType.APPLICATION_JSON);
		headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
		try {
			return template().exchange(URI.create(posClosingsAddress()), HttpMethod.POST,
					new HttpEntity<>(closing, headers), ParafendriClosingRow.class).getBody();
		} catch (HttpStatusCodeException e) {
			throw new ParafendriReadException(page, e.getRawStatusCode(), "parafendri: posting the closing "
					+ closing.getFenceNo() + " of " + closing.getLocationCode() + " to " + page + " failed: HTTP "
					+ e.getRawStatusCode() + " " + e.getStatusText() + ": "
					// BC's French text ("déjà reçue") read as UTF-8 when the answer names no charset
					+ errorText(e.getResponseBodyAsString(java.nio.charset.StandardCharsets.UTF_8)), e);
		} catch (ResourceAccessException e) {
			throw new ParafendriReadException(page, null, "parafendri: posting the closing " + closing.getFenceNo()
					+ " of " + closing.getLocationCode() + " to " + page + " failed: no answer or timeout ("
					+ e.getMessage() + "); the next run looks it up before posting again", e).withFailure(ParafendriReadException.ofPost(e));
		} catch (RestClientException e) {
			throw new ParafendriReadException(page, null, "parafendri: posting the closing " + closing.getFenceNo()
					+ " of " + closing.getLocationCode() + " to " + page + " failed: " + e.getMessage(), e);
		}
	}

	/** Business Central's error {"error":{"code":"..","message":".."}} as "code: message"; else the body (cut). */
	static String errorText(String body) {
		String text = body == null ? "" : body.trim();
		try {
			JsonNode error = new ObjectMapper().readTree(text).path("error");
			if (error.hasNonNull("message")) {
				String code = error.path("code").asText("");
				return (code.isEmpty() ? "" : code + ": ") + error.get("message").asText();
			}
		} catch (Exception e) {
			// not JSON: the body as it is
		}
		return text.length() > 500 ? text.substring(0, 500) + "..." : text;
	}

	// ─── Step 7: a ticket's invoice, shipAndInvoice ────────────

	/** Step 7: base-url / api-path / companies(company-id) / shipAndInvoice. */
	public String shipAndInvoiceAddress() {
		return properties.companyAddress() + ParafendriConfig.SHIP_AND_INVOICE;
	}

	/** Step 7: the rows of one sales order, GET shipAndInvoice?$filter=orderNo eq 'X' (its key; a quote doubled). */
	public List<ParafendriShipAndInvoiceRow> readShipAndInvoice(String orderNo) {
		return readAll(ParafendriConfig.SHIP_AND_INVOICE, shipAndInvoiceUri(orderNo), SHIP_AND_INVOICE_ROWS);
	}

	/** Step 7: the address of the lookup of one sales order's invoice. */
	public URI shipAndInvoiceUri(String orderNo) {
		return UriComponentsBuilder.fromHttpUrl(shipAndInvoiceAddress())
				.queryParam("$filter", "orderNo eq '" + quoted(orderNo) + "'").build().encode().toUri();
	}

	/**
	 * Step 7: one sales order shipped and invoiced, POST { "orderNo": "X" } (Business Central has no field for the
	 * customer's fiscal registration or name there); its answer, the row with invoiceNo and invoicePdfBase64. A refusal
	 * throws {@link ParafendriReadException} naming the status and Business Central's own error text; no answer (a
	 * timeout) too: the invoice may have been made, which the next run's lookup finds.
	 */
	public ParafendriShipAndInvoiceRow postShipAndInvoice(String orderNo) {
		String page = ParafendriConfig.SHIP_AND_INVOICE;
		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(MediaType.APPLICATION_JSON);
		headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
		try {
			return template().exchange(URI.create(shipAndInvoiceAddress()), HttpMethod.POST,
					new HttpEntity<>(shipAndInvoiceRequest(orderNo), headers), ParafendriShipAndInvoiceRow.class)
					.getBody();
		} catch (HttpStatusCodeException e) {
			throw new ParafendriReadException(page, e.getRawStatusCode(), "parafendri: asking the invoice of sales order "
					+ orderNo + " from " + page + " failed: HTTP " + e.getRawStatusCode() + " " + e.getStatusText() + ": "
					+ errorText(e.getResponseBodyAsString()), e);
		} catch (ResourceAccessException e) {
			throw new ParafendriReadException(page, null, "parafendri: asking the invoice of sales order " + orderNo
					+ " from " + page + " failed: no answer or timeout (" + e.getMessage() + "); the next run looks it up"
					+ " before asking again", e).withFailure(ParafendriReadException.ofPost(e));
		} catch (RestClientException e) {
			throw new ParafendriReadException(page, null, "parafendri: asking the invoice of sales order " + orderNo
					+ " from " + page + " failed: " + e.getMessage(), e);
		}
	}

	/** Step 7: the body of the POST, { "orderNo": "X" }. */
	public static Map<String, String> shipAndInvoiceRequest(String orderNo) {
		return Collections.singletonMap("orderNo", orderNo);
	}

	/**
	 * Step 6: the point de vente's customer in Business Central, customerNo of one stockPoints row of the location
	 * (GET stockPoints?$filter=locationCode eq 'X'&$top=1); null when the location has no row or no customerNo.
	 */
	public String readCustomerNo(String locationCode) {
		URI uri = UriComponentsBuilder.fromHttpUrl(properties.companyAddress() + STOCK_POINTS)
				.queryParam("$filter", stockPointsFilter(locationCode, null)).queryParam("$top", 1).build().encode()
				.toUri();
		ParafendriCollection<ParafendriStockPointRow> page = get(STOCK_POINTS, uri, STOCK_POINT_ROWS);
		if (page == null || page.getValue() == null || page.getValue().isEmpty()) {
			return null;
		}
		String customerNo = page.getValue().get(0).getCustomerNo();
		return customerNo == null || customerNo.trim().isEmpty() ? null : customerNo.trim();
	}

	// ─── The locations and the point de vente's customer ───────

	/** Step 1: the address of the locations page, as {@link #readLocations} reads it (the communications log). */
	public String locationsAddress() {
		return properties.companyAddress() + LOCATIONS + "?$select=" + LOCATION_FIELDS;
	}

	/** The customers of the company, under companies(company-id). */
	static final String CUSTOMERS = "customers";
	private static final ParameterizedTypeReference<ParafendriCollection<ParafendriCustomerRow>> CUSTOMER_ROWS =
			new ParameterizedTypeReference<ParafendriCollection<ParafendriCustomerRow>>() {
			};

	/** companies(company-id)/customers?$filter=number eq 'X' (a quote doubled). */
	public URI customerUri(String number) {
		return UriComponentsBuilder.fromHttpUrl(customersAddress())
				.queryParam("$filter", "number eq '" + quoted(number) + "'").build().encode().toUri();
	}

	/** base-url / api-path / companies(company-id) / customers. */
	public String customersAddress() {
		return properties.companyAddress() + CUSTOMERS;
	}

	/** The rows of one customer number, GET customers?$filter=number eq 'X', next links followed. */
	public List<ParafendriCustomerRow> readCustomer(String number) {
		return readAll(CUSTOMERS, customerUri(number), CUSTOMER_ROWS);
	}

	/** Every customer of the company (when number cannot be filtered), next links followed. */
	public List<ParafendriCustomerRow> readCustomers() {
		return readAll(CUSTOMERS, URI.create(customersAddress()), CUSTOMER_ROWS);
	}

	// ─── 3.6.0, stock in all locations ───────

	/**
	 * 3.6.0: one item's stock in every location of the company, under companies(company-id). GET only. 3.7.0: the page
	 * storeStockLevels (stock per store, the stores marked "magasin ZS Retail" only; a store absent from the answer has
	 * stock 0), no longer stockLevels (stock per point de stock); no fallback: a Business Central without the page answers
	 * 404, refused as any other error.
	 */
	static final String STORE_STOCK_LEVELS = "storeStockLevels";
	private static final ParameterizedTypeReference<ParafendriCollection<ParafendriStoreStockLevelRow>> STORE_STOCK_LEVEL_ROWS =
			new ParameterizedTypeReference<ParafendriCollection<ParafendriStoreStockLevelRow>>() {
			};

	/** 3.6.0: companies(company-id)/storeStockLevels?$filter=itemNo eq 'X' (a quote doubled). No $select. */
	public URI storeStockLevelsUri(String itemNo) {
		return UriComponentsBuilder.fromHttpUrl(properties.companyAddress() + STORE_STOCK_LEVELS)
				.queryParam("$filter", "itemNo eq '" + quoted(itemNo) + "'").build().encode().toUri();
	}

	/**
	 * 3.6.0: the rows of one item number, one per location, GET storeStockLevels?$filter=itemNo eq 'X', next links followed
	 * (with the short timeouts inside ErpQuickCalls.run).
	 */
	public List<ParafendriStoreStockLevelRow> readStoreStockLevels(String itemNo) {
		return readAll(STORE_STOCK_LEVELS, storeStockLevelsUri(itemNo), STORE_STOCK_LEVEL_ROWS);
	}

	/** Step 4: item numbers per GET of their barcodes (a short address). */
	static final int ITEMS_PER_BARCODE_READ = 20;

	/** The time in UTC, ISO (2026-10-25T08:15:42.317Z: no + in the address). */
	static String utc(OffsetDateTime time) {
		return time.withOffsetSameInstant(ZoneOffset.UTC).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
	}

	static String quoted(String value) {
		return value == null ? "" : value.trim().replace("'", "''");
	}

	/** Step 1: true when the code (trimmed, its case ignored) is one of the locations of the company. */
	public boolean checkLocation(String code) {
		return hasLocation(readLocations(), code);
	}

	static boolean hasLocation(List<ParafendriLocationRow> rows, String code) {
		String wanted = code == null ? "" : code.trim();
		if (wanted.isEmpty()) {
			return false;
		}
		for (ParafendriLocationRow row : rows) {
			if (row.getCode() != null && row.getCode().trim().equalsIgnoreCase(wanted)) {
				return true;
			}
		}
		return false;
	}

	// ─── 3.6.0, Réception transfert: transferOrders ────────────

	private static final ParameterizedTypeReference<ParafendriCollection<ParafendriTransferOrderRow>> TRANSFER_ORDER_ROWS =
			new ParameterizedTypeReference<ParafendriCollection<ParafendriTransferOrderRow>>() {
			};

	/** Réception transfert: base-url / api-path / companies(company-id) / transferOrders. */
	public String transferOrdersAddress() {
		return properties.companyAddress() + ParafendriConfig.TRANSFER_ORDERS;
	}

	/** transferOrders?$filter=transferToCode eq 'L' (a quote doubled): the headers only, no $expand. */
	public URI transferOrdersUri(String locationCode) {
		return UriComponentsBuilder.fromHttpUrl(transferOrdersAddress())
				.queryParam("$filter", "transferToCode eq '" + quoted(locationCode) + "'").build().encode().toUri();
	}

	/**
	 * transferOrders?$filter=number eq 'N' and transferToCode eq 'L'&$expand=transferOrderLines (quotes doubled): one
	 * transfer of this store, with its lines.
	 */
	public URI transferOrderUri(String locationCode, String number) {
		return UriComponentsBuilder.fromHttpUrl(transferOrdersAddress())
				.queryParam("$filter", "number eq '" + quoted(number) + "' and transferToCode eq '" + quoted(locationCode)
						+ "'")
				.queryParam("$expand", ParafendriConfig.TRANSFER_ORDER_LINES).build().encode().toUri();
	}

	/**
	 * Réception transfert: the transfers shipped to this location and not fully received, their headers only, next links
	 * followed. A failed read throws {@link ParafendriReadException} naming the page.
	 */
	public List<ParafendriTransferOrderRow> readTransferOrders(String locationCode) {
		return readAll(ParafendriConfig.TRANSFER_ORDERS, transferOrdersUri(locationCode), TRANSFER_ORDER_ROWS);
	}

	private static final ParameterizedTypeReference<ParafendriCollection<ParafendriTransferOrderLineRow>> TRANSFER_ORDER_LINE_ROWS =
			new ParameterizedTypeReference<ParafendriCollection<ParafendriTransferOrderLineRow>>() {
			};

	/**
	 * Réception transfert: the rows of one transfer number of this location, with ALL their lines (none: the transfer is
	 * not listed, never shipped here or fully received). Business Central paging the expanded lines (a next link of the
	 * lines, transferOrderLines@odata.nextLink): the next link is followed, and the next links of the pages it gives, to
	 * the last page; a line given twice (same id) is kept once. A page of lines that cannot be read refuses the whole
	 * transfer ({@link ParafendriReadException} on the page transferOrderLines): a transfer is never given in part.
	 */
	public List<ParafendriTransferOrderRow> readTransferOrder(String locationCode, String number) {
		URI first = transferOrderUri(locationCode, number);
		List<ParafendriTransferOrderRow> rows = readAll(ParafendriConfig.TRANSFER_ORDERS, first, TRANSFER_ORDER_ROWS);
		for (ParafendriTransferOrderRow row : rows) {
			String next = row.getTransferOrderLinesNextLink();
			if (next == null || next.trim().isEmpty()) {
				continue;
			}
			List<ParafendriTransferOrderLineRow> rest;
			try {
				rest = readAll(ParafendriConfig.TRANSFER_ORDER_LINES, first.resolve(next.trim()),
						TRANSFER_ORDER_LINE_ROWS);
			} catch (ParafendriReadException | IllegalArgumentException e) {
				throw new ParafendriReadException(ParafendriConfig.TRANSFER_ORDER_LINES,
						e instanceof ParafendriReadException ? ((ParafendriReadException) e).getStatus() : null,
						"parafendri: reading the transfer " + number + " failed: its lines after the first page ("
								+ next.trim() + ") could not be read: " + e.getMessage()
								+ "; a transfer is never read in part",
						e);
			}
			row.setTransferOrderLines(allLines(row.getTransferOrderLines(), rest));
			row.setTransferOrderLinesNextLink(null);
		}
		return rows;
	}

	/** The lines of the first page then the others, a line of the same id (trimmed, case ignored) once. */
	static List<ParafendriTransferOrderLineRow> allLines(List<ParafendriTransferOrderLineRow> firstPage,
			List<ParafendriTransferOrderLineRow> rest) {
		List<ParafendriTransferOrderLineRow> lines = new ArrayList<>();
		Set<String> seen = new HashSet<>();
		for (List<ParafendriTransferOrderLineRow> page : java.util.Arrays.asList(firstPage, rest)) {
			if (page == null) {
				continue;
			}
			for (ParafendriTransferOrderLineRow line : page) {
				String id = line.getId() == null ? "" : line.getId().trim().toLowerCase();
				if (id.isEmpty() || seen.add(id)) {
					lines.add(line);
				}
			}
		}
		return lines;
	}

	/** Réception transfert: base-url / api-path / companies(company-id) / transferOrders(id) / transferOrderLines(lineId). */
	public String transferOrderLineAddress(String transferId, String lineId) {
		return transferOrdersAddress() + "(" + transferId.trim() + ")/" + ParafendriConfig.TRANSFER_ORDER_LINES + "("
				+ lineId.trim() + ")";
	}

	/** Réception transfert: the body of the PATCH, { "qtyToReceive": n }. */
	public static Map<String, Object> quantityToReceiveRequest(BigDecimal quantity) {
		return Collections.singletonMap("qtyToReceive", quantity);
	}

	/**
	 * Réception transfert: the quantity to receive of one line, PATCH transferOrders(id)/transferOrderLines(lineId) {
	 * "qtyToReceive": n } with If-Match: * (API "Ordres de transfert" v1.0, § 5). Safe to repeat. Ids that are not GUIDs
	 * are refused before anything is sent. A refusal (Business Central's 400, its French text) throws
	 * {@link ParafendriReadException} REFUSED; no connection: NOT_REACHABLE; no answer after sending: NO_ANSWER (the
	 * quantity may be set: it is read again and set again if need be).
	 */
	public void patchTransferOrderLine(String transferId, String lineId, BigDecimal quantity) {
		String page = ParafendriConfig.TRANSFER_ORDER_LINES;
		if (!ParafendriConfig.isGuid(transferId) || !ParafendriConfig.isGuid(lineId)) {
			throw new ParafendriReadException(page, null, "parafendri: setting the quantity to receive failed: the"
					+ " transfer id '" + transferId + "' or the line id '" + lineId + "' is not a Business Central id;"
					+ " nothing was sent", null);
		}
		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(MediaType.APPLICATION_JSON);
		headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
		headers.set(HttpHeaders.IF_MATCH, "*");
		URI uri = URI.create(transferOrderLineAddress(transferId, lineId));
		String what = "parafendri: setting the quantity to receive of line " + lineId.trim() + " of transfer "
				+ transferId.trim() + " to " + (quantity == null ? null : quantity.toPlainString()) + " failed: ";
		try {
			template().exchange(uri, HttpMethod.PATCH, new HttpEntity<>(quantityToReceiveRequest(quantity), headers),
					String.class);
		} catch (HttpStatusCodeException e) {
			throw new ParafendriReadException(page, e.getRawStatusCode(), what + "HTTP " + e.getRawStatusCode() + " "
					+ e.getStatusText() + ": " + errorText(e.getResponseBodyAsString(StandardCharsets.UTF_8)), e);
		} catch (ResourceAccessException e) {
			throw new ParafendriReadException(page, null, what + "no answer or timeout (" + e.getMessage() + ")", e)
					.withFailure(ParafendriReadException.ofPost(e));
		} catch (RestClientException e) {
			throw new ParafendriReadException(page, null, what + e.getMessage(), e);
		}
	}

	/** Réception transfert: base-url / api-path / companies(company-id) / receiveTransfer. */
	public String receiveTransferAddress() {
		return properties.companyAddress() + ParafendriConfig.RECEIVE_TRANSFER;
	}

	/** Réception transfert: the body of the POST, { "transferOrderNo": "N", "postingDate": "yyyy-MM-dd" } (no date: none). */
	public static Map<String, String> receiveTransferRequest(String transferOrderNo, LocalDate postingDate) {
		Map<String, String> body = new java.util.LinkedHashMap<>();
		body.put("transferOrderNo", transferOrderNo == null ? null : transferOrderNo.trim());
		if (postingDate != null) {
			body.put("postingDate", postingDate.format(DateTimeFormatter.ISO_LOCAL_DATE));
		}
		return body;
	}

	/**
	 * Réception transfert: one transfer received, POST receiveTransfer { transferOrderNo, postingDate } (API "Ordres de
	 * transfert" v1.0, § 6), all or nothing, through the receipt's RestTemplate (5 s to connect, {@link
	 * ParafendriConfig#RECEIPT_READ_SECONDS} s to answer) whoever calls; Business Central's answer, the receipt's row. NOT
	 * safe to repeat. A refusal throws {@link ParafendriReadException} REFUSED with Business Central's French text; the
	 * connection failed: NOT_REACHABLE (nothing sent); no answer after sending: NO_ANSWER (it may be received: the
	 * transfer is read again before anything else).
	 */
	public ParafendriReceiveTransferRow postReceiveTransfer(String transferOrderNo, LocalDate postingDate) {
		String page = ParafendriConfig.RECEIVE_TRANSFER;
		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(MediaType.APPLICATION_JSON);
		headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
		String what = "parafendri: receiving the transfer " + transferOrderNo + " (" + page + ") failed: ";
		try {
			return receiptTemplate.exchange(URI.create(receiveTransferAddress()), HttpMethod.POST,
					new HttpEntity<>(receiveTransferRequest(transferOrderNo, postingDate), headers),
					ParafendriReceiveTransferRow.class).getBody();
		} catch (HttpStatusCodeException e) {
			throw new ParafendriReadException(page, e.getRawStatusCode(), what + "HTTP " + e.getRawStatusCode() + " "
					+ e.getStatusText() + ": " + errorText(e.getResponseBodyAsString(StandardCharsets.UTF_8)), e);
		} catch (ResourceAccessException e) {
			throw new ParafendriReadException(page, null, what + "no answer or timeout (" + e.getMessage()
					+ "); the transfer is read again before anything else", e).withFailure(ParafendriReadException.ofPost(e));
		} catch (RestClientException e) {
			throw new ParafendriReadException(page, null, what + e.getMessage(), e);
		}
	}

	private <T> List<T> readAll(String page, URI first, ParameterizedTypeReference<ParafendriCollection<T>> type) {
		List<T> rows = new ArrayList<>();
		URI next = first;
		while (next != null) {
			ParafendriCollection<T> body = get(page, next, type);
			if (body == null || body.getValue() == null) {
				break;
			}
			rows.addAll(body.getValue());
			String link = body.getNextLink();
			next = link == null || link.trim().isEmpty() ? null : URI.create(link.trim());
		}
		return rows;
	}

	private <T> ParafendriCollection<T> get(String page, URI uri,
			ParameterizedTypeReference<ParafendriCollection<T>> type) {
		try {
			return template().exchange(uri, HttpMethod.GET, null, type).getBody();
		} catch (HttpStatusCodeException e) {
			throw new ParafendriReadException(page, e.getRawStatusCode(), "parafendri: reading the page " + page
					+ " failed: HTTP " + e.getRawStatusCode() + " " + e.getStatusText() + " (" + uri + ")", e);
		} catch (ResourceAccessException e) {
			throw new ParafendriReadException(page, null, "parafendri: reading the page " + page
					+ " failed: no answer or timeout (" + e.getMessage() + ")", e);
		} catch (RestClientException e) {
			throw new ParafendriReadException(page, null, "parafendri: reading the page " + page + " failed: "
					+ e.getMessage(), e);
		}
	}
}
