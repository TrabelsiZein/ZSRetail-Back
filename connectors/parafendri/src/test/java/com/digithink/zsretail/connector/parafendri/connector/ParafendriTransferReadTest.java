package com.digithink.zsretail.connector.parafendri.connector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import com.digithink.zsretail.connector.parafendri.client.ParafendriReadException;
import com.digithink.zsretail.connector.parafendri.client.ParafendriRestClient;
import com.digithink.zsretail.connector.parafendri.config.ParafendriConfig;
import com.digithink.zsretail.connector.parafendri.config.ParafendriProperties;
import com.digithink.zsretail.erp.api.ErpStoreLocationMissingException;
import com.digithink.zsretail.erp.api.ErpSyncWarningException;
import com.digithink.zsretail.erp.api.dto.ErpTransferOrderDTO;
import com.digithink.zsretail.erp.api.dto.ErpTransferOrderLineDTO;

/**
 * 3.6.0, Réception transfert, step C1: the reads of transferOrders against a mock server (no live call; the samples of
 * the API "Ordres de transfert" v1.0, § 4). The list: the store's point de vente filtered, headers only (no $expand),
 * next links followed, another point de vente left out. One transfer: its number and the point de vente filtered, its
 * lines expanded, every line kept (also one with nothing in transit), dates and texts as the plug gives them. None
 * listed: null. Lines in several pages: every page read, never one missed. Refusals: no DEFAULT_LOCATION, no number, an
 * HTTP error, a page of lines that cannot be read, two rows of a number.
 */
class ParafendriTransferReadTest {

	static final String COMPANY = ParafendriTicketExportTest.COMPANY;
	static final String TRANSFERS = COMPANY + "transferOrders";
	static final String LIST = TRANSFERS + "?$filter=transferToCode%20eq%20'PV-GREMDA'";
	static final String ONE = TRANSFERS
			+ "?$filter=number%20eq%20'TO-000123'%20and%20transferToCode%20eq%20'PV-GREMDA'&$expand=transferOrderLines";
	static final String NONE = "{\"value\":[]}";

	private MockRestServiceServer server;
	private ParafendriConnector connector;

	@BeforeEach
	void setUp() {
		connector = connector(() -> " PV-GREMDA ");
	}

	private ParafendriConnector connector(Supplier<String> location) {
		ParafendriProperties properties = new ParafendriProperties();
		properties.setBaseUrl("http://bc.test:7048/BC280");
		properties.setCompanyId(ParafendriConnectorTest.COMPANY_ID);
		properties.setUsername("user");
		properties.setPassword("secret");
		RestTemplate template = ParafendriConfig.restTemplate(properties);
		server = MockRestServiceServer.bindTo(template).build();
		return new ParafendriConnector(new ParafendriRestClient(template, properties),
				ParafendriConnectorTest.location(location));
	}

	private static String sample(String name) throws IOException {
		return ParafendriClosingExportTest.sample(name);
	}

	@Test
	@DisplayName("The list: GET transferOrders filtered on the store's point de vente, no $expand, next links followed;"
			+ " another point de vente left out; headers only")
	void list() throws IOException {
		server.expect(requestTo(LIST)).andExpect(method(HttpMethod.GET))
				.andRespond(withSuccess(sample("transferOrders.json"), MediaType.APPLICATION_JSON));
		server.expect(requestTo(LIST + "&$skiptoken=TO-000124")).andExpect(method(HttpMethod.GET))
				.andRespond(withSuccess("{\"value\":[{\"id\":\"5b2c0a13-0001-f111-9a06-00155d66bd01\",\"number\":"
						+ "\"TO-000125\",\"transferToCode\":\"PV-TANIOUR\"}]}", MediaType.APPLICATION_JSON));
		List<ErpTransferOrderDTO> transfers = connector.fetchTransfersInTransit();
		server.verify();
		assertEquals("TO-000123, TO-000124",
				transfers.stream().map(ErpTransferOrderDTO::getNumber).collect(Collectors.joining(", ")));
		ErpTransferOrderDTO first = transfers.get(0);
		assertEquals("5b2c0a11-0001-f111-9a06-00155d66bd01", first.getId());
		assertEquals("CENTRAL", first.getTransferFromCode());
		assertEquals("Dépôt central", first.getTransferFromName());
		assertEquals("PV-GREMDA", first.getTransferToCode());
		assertEquals("Para Gremda", first.getTransferToName());
		assertEquals(LocalDate.of(2026, 12, 2), first.getPostingDate());
		assertEquals(LocalDate.of(2026, 12, 2), first.getShipmentDate());
		assertEquals(LocalDate.of(2026, 12, 3), first.getReceiptDate());
		assertTrue(first.getLines().isEmpty(), "headers only");
		// the second: its point de vente in another case and spaces (kept), an empty date and BC's empty date (none)
		ErpTransferOrderDTO second = transfers.get(1);
		assertEquals("pv-gremda", second.getTransferToCode());
		assertNull(second.getShipmentDate());
		assertNull(second.getReceiptDate());
		// the communications log: the address and the counts
		Map<?, ?> summary = (Map<?, ?>) connector.getLastPullOperationResult().getRawResponse();
		assertEquals(LIST, connector.getLastPullOperationResult().getUrl());
		assertEquals("PV-GREMDA", summary.get("location"));
		assertEquals(2, summary.get("transfers"));
	}

	@Test
	@DisplayName("The list, none in transit: an empty list")
	void listEmpty() {
		server.expect(requestTo(LIST)).andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		assertTrue(connector.fetchTransfersInTransit().isEmpty());
		server.verify();
	}

	@Test
	@DisplayName("A quote in the point de vente or the number is doubled in the filter")
	void quotes() {
		ParafendriConnector quoted = connector(() -> "PV'X");
		server.expect(requestTo(TRANSFERS + "?$filter=transferToCode%20eq%20'PV''X'"))
				.andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		server.expect(requestTo(TRANSFERS + "?$filter=number%20eq%20'TO''1'%20and%20transferToCode%20eq%20'PV''X'"
				+ "&$expand=transferOrderLines")).andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		assertTrue(quoted.fetchTransfersInTransit().isEmpty());
		assertNull(quoted.fetchTransferInTransit("TO'1"));
		server.verify();
	}

	@Test
	@DisplayName("One transfer: its number and point de vente filtered, its lines expanded, every line kept (also one with"
			+ " nothing in transit), the same item on two lines, a decimal quantity")
	void one() throws IOException {
		server.expect(requestTo(ONE)).andExpect(method(HttpMethod.GET))
				.andRespond(withSuccess(sample("transferOrder.json"), MediaType.APPLICATION_JSON));
		ErpTransferOrderDTO transfer = connector.fetchTransferInTransit(" TO-000123 ");
		server.verify();
		assertEquals("TO-000123", transfer.getNumber());
		assertEquals("5b2c0a11-0001-f111-9a06-00155d66bd01", transfer.getId());
		assertNull(transfer.getReceiptDate(), "0001-01-01: none");
		assertEquals("10000 1000123 10 10, 20000 1000456 0 0, 30000 1000123 2 2, 40000 1000789 2.5 2.5",
				transfer.getLines().stream()
						.map(line -> line.getLineNo() + " " + line.getItemNo() + " " + line.getQtyInTransit().toPlainString()
								+ " " + line.getQtyToReceive().toPlainString())
						.collect(Collectors.joining(", ")));
		ErpTransferOrderLineDTO first = transfer.getLines().get(0);
		assertEquals("9e41aa01-0001-f111-9a06-00155d66bd01", first.getId());
		assertEquals("", first.getVariantCode(), "no variant: empty");
		assertEquals("Crème hydratante 50 ml", first.getDescription());
		assertEquals("PCS", first.getUnitOfMeasureCode());
		assertEquals(0, new BigDecimal("10").compareTo(first.getQuantity()));
		assertEquals(0, new BigDecimal("10").compareTo(first.getQuantityShipped()));
		assertEquals(0, BigDecimal.ZERO.compareTo(first.getQuantityReceived()));
		ErpTransferOrderLineDTO received = transfer.getLines().get(1);
		assertEquals(0, new BigDecimal("6").compareTo(received.getQuantityReceived()));
		ErpTransferOrderLineDTO bulk = transfer.getLines().get(3);
		assertEquals("V01", bulk.getVariantCode(), "trimmed");
		assertEquals("KG", bulk.getUnitOfMeasureCode());
		Map<?, ?> summary = (Map<?, ?>) connector.getLastPullOperationResult().getRawResponse();
		assertEquals(ONE, connector.getLastPullOperationResult().getUrl());
		assertEquals(Boolean.TRUE, summary.get("found"));
		assertEquals(4, summary.get("lines"));
	}

	@Test
	@DisplayName("One transfer not listed (never shipped here, or fully received and deleted): null")
	void oneGone() {
		server.expect(requestTo(ONE)).andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		assertNull(connector.fetchTransferInTransit("TO-000123"));
		server.verify();
		assertEquals(Boolean.FALSE,
				((Map<?, ?>) connector.getLastPullOperationResult().getRawResponse()).get("found"));
	}

	@Test
	@DisplayName("One transfer: a row of another number or another point de vente is not taken")
	void oneOtherRowsIgnored() {
		server.expect(requestTo(ONE)).andRespond(withSuccess("{\"value\":[{\"number\":\"TO-000124\",\"transferToCode\":"
				+ "\"PV-GREMDA\"},{\"number\":\"TO-000123\",\"transferToCode\":\"PV-TANIOUR\"}]}",
				MediaType.APPLICATION_JSON));
		assertNull(connector.fetchTransferInTransit("TO-000123"));
		server.verify();
	}

	@Test
	@DisplayName("One transfer listed twice: refused, never a guess")
	void oneTwice() {
		server.expect(requestTo(ONE)).andRespond(withSuccess("{\"value\":[{\"number\":\"TO-000123\",\"transferToCode\":"
				+ "\"PV-GREMDA\"},{\"number\":\"TO-000123\",\"transferToCode\":\"PV-GREMDA\"}]}",
				MediaType.APPLICATION_JSON));
		ParafendriReadException refused = assertThrows(ParafendriReadException.class,
				() -> connector.fetchTransferInTransit("TO-000123"));
		assertEquals("parafendri: reading the transfer TO-000123 failed: Business Central listed it 2 times for"
				+ " PV-GREMDA", refused.getMessage());
	}

	static final String LINES = TRANSFERS + "(5b2c0a11-0001-f111-9a06-00155d66bd01)/transferOrderLines";

	/** One transfer of the store whose expanded lines are these, with a next link of the lines when not null. */
	private static String transferWithLines(String lines, String linesNextLink) {
		return "{\"value\":[{\"id\":\"5b2c0a11-0001-f111-9a06-00155d66bd01\",\"number\":\"TO-000123\",\"transferToCode\":"
				+ "\"PV-GREMDA\",\"transferOrderLines\":[" + lines + "]"
				+ (linesNextLink == null ? "" : ",\"transferOrderLines@odata.nextLink\":\"" + linesNextLink + "\"") + "}]}";
	}

	private static String line(int lineNo) {
		return "{\"id\":\"9e41aa" + String.format("%02d", lineNo) + "-0001-f111-9a06-00155d66bd01\",\"lineNo\":"
				+ (lineNo * 10000) + ",\"itemNo\":\"I" + lineNo + "\",\"qtyInTransit\":1,\"qtyToReceive\":1}";
	}

	private static String linesPage(String lines, String nextLink) {
		return "{\"value\":[" + lines + "]" + (nextLink == null ? "" : ",\"@odata.nextLink\":\"" + nextLink + "\"") + "}";
	}

	private static String lineNos(ErpTransferOrderDTO transfer) {
		return transfer.getLines().stream().map(line -> String.valueOf(line.getLineNo())).collect(Collectors.joining(","));
	}

	@Test
	@DisplayName("A transfer on two pages: the next link of its lines followed, every line read, in order")
	void linesOnTwoPages() {
		server.expect(requestTo(ONE)).andRespond(withSuccess(transferWithLines(line(1) + "," + line(2),
				LINES + "?$skiptoken=20000"), MediaType.APPLICATION_JSON));
		server.expect(requestTo(LINES + "?$skiptoken=20000")).andExpect(method(HttpMethod.GET))
				.andRespond(withSuccess(linesPage(line(3) + "," + line(4), null), MediaType.APPLICATION_JSON));
		ErpTransferOrderDTO transfer = connector.fetchTransferInTransit("TO-000123");
		server.verify();
		assertEquals("10000,20000,30000,40000", lineNos(transfer));
		assertEquals(4, ((Map<?, ?>) connector.getLastPullOperationResult().getRawResponse()).get("lines"));
	}

	@Test
	@DisplayName("Lines on three pages (the next link of a page of lines followed too); a line given twice kept once")
	void linesOnThreePages() {
		server.expect(requestTo(ONE)).andRespond(withSuccess(transferWithLines(line(1), LINES + "?$skiptoken=10000"),
				MediaType.APPLICATION_JSON));
		server.expect(requestTo(LINES + "?$skiptoken=10000")).andRespond(withSuccess(
				linesPage(line(1) + "," + line(2), LINES + "?$skiptoken=20000"), MediaType.APPLICATION_JSON));
		server.expect(requestTo(LINES + "?$skiptoken=20000"))
				.andRespond(withSuccess(linesPage(line(3), null), MediaType.APPLICATION_JSON));
		ErpTransferOrderDTO transfer = connector.fetchTransferInTransit("TO-000123");
		server.verify();
		assertEquals("10000,20000,30000", lineNos(transfer));
	}

	@Test
	@DisplayName("A relative next link of the lines: resolved against the address read")
	void linesRelativeLink() {
		server.expect(requestTo(ONE)).andRespond(withSuccess(transferWithLines(line(1),
				"transferOrders(5b2c0a11-0001-f111-9a06-00155d66bd01)/transferOrderLines?$skiptoken=10000"),
				MediaType.APPLICATION_JSON));
		server.expect(requestTo(LINES + "?$skiptoken=10000"))
				.andRespond(withSuccess(linesPage(line(2), null), MediaType.APPLICATION_JSON));
		assertEquals("10000,20000", lineNos(connector.fetchTransferInTransit("TO-000123")));
		server.verify();
	}

	@Test
	@DisplayName("A page of lines that cannot be read: the transfer refused, never given in part")
	void linesPageFails() {
		server.expect(requestTo(ONE)).andRespond(withSuccess(transferWithLines(line(1), LINES + "?$skiptoken=10000"),
				MediaType.APPLICATION_JSON));
		server.expect(requestTo(LINES + "?$skiptoken=10000")).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
		ParafendriReadException refused = assertThrows(ParafendriReadException.class,
				() -> connector.fetchTransferInTransit("TO-000123"));
		server.verify();
		assertEquals("transferOrderLines", refused.getPage());
		assertEquals(Integer.valueOf(500), refused.getStatus());
		assertTrue(refused.getMessage().startsWith("parafendri: reading the transfer TO-000123 failed: its lines after the"
				+ " first page (" + LINES + "?$skiptoken=10000) could not be read: "), refused.getMessage());
		assertTrue(refused.getMessage().endsWith("; a transfer is never read in part"), refused.getMessage());
	}

	@Test
	@DisplayName("A next link of the lines that is not an address: the transfer refused, never given in part")
	void linesBadLink() {
		server.expect(requestTo(ONE)).andRespond(withSuccess(transferWithLines(line(1), "http://bc test/ bad"),
				MediaType.APPLICATION_JSON));
		ParafendriReadException refused = assertThrows(ParafendriReadException.class,
				() -> connector.fetchTransferInTransit("TO-000123"));
		server.verify();
		assertEquals("transferOrderLines", refused.getPage());
	}

	@Test
	@DisplayName("An HTTP error: refused naming the page transferOrders and the status")
	void httpError() {
		server.expect(requestTo(LIST)).andRespond(withStatus(HttpStatus.FORBIDDEN));
		ParafendriReadException refused = assertThrows(ParafendriReadException.class, connector::fetchTransfersInTransit);
		assertEquals("transferOrders", refused.getPage());
		assertEquals(Integer.valueOf(403), refused.getStatus());
		assertTrue(refused.getMessage().startsWith("parafendri: reading the page transferOrders failed: HTTP 403 "),
				refused.getMessage());
	}

	@Test
	@DisplayName("No DEFAULT_LOCATION, or no number: refused, nothing read")
	void refusedBeforeReading() {
		ParafendriConnector noLocation = connector(() -> " ");
		ErpSyncWarningException list = assertThrows(ErpStoreLocationMissingException.class, noLocation::fetchTransfersInTransit);
		assertEquals("parafendri: no transfer read or received: DEFAULT_LOCATION is not configured", list.getMessage());
		assertThrows(ErpStoreLocationMissingException.class, () -> noLocation.fetchTransferInTransit("TO-000123"));
		ParafendriConnector nullLocation = connector(() -> null);
		assertThrows(ErpSyncWarningException.class, nullLocation::fetchTransfersInTransit);
		assertThrows(ErpSyncWarningException.class, () -> nullLocation.fetchTransferInTransit(null),
				"the point de vente is checked first");
		server.verify();
	}

	@Test
	@DisplayName("No number: refused, nothing read")
	void noNumber() {
		IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
				() -> connector.fetchTransferInTransit("  "));
		assertEquals("parafendri: no transfer read: its number is missing", refused.getMessage());
		assertThrows(IllegalArgumentException.class, () -> connector.fetchTransferInTransit(null));
		server.verify();
	}
}
