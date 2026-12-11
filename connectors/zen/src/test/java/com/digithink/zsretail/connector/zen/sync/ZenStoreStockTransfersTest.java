package com.digithink.zsretail.connector.zen.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import com.digithink.zsretail.connector.zen.client.ZenReadException;
import com.digithink.zsretail.connector.zen.client.ZenRestClient;
import com.digithink.zsretail.connector.zen.config.ZenConfig;
import com.digithink.zsretail.connector.zen.config.ZenProperties;
import com.digithink.zsretail.connector.zen.connector.ZenConnector;
import com.digithink.zsretail.connector.zen.mapper.ZenMapper;
import com.digithink.zsretail.erp.api.ErpNotSupportedException;
import com.digithink.zsretail.erp.api.ErpStoreLocation;
import com.digithink.zsretail.erp.api.ErpStoreLocationMissingException;
import com.digithink.zsretail.erp.api.dto.ErpFailure;
import com.digithink.zsretail.erp.api.dto.ErpLocationStockDTO;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.erp.api.dto.ErpTransferOrderDTO;
import com.digithink.zsretail.erp.api.dto.ErpTransferOrderLineDTO;
import com.digithink.zsretail.erp.api.dto.ErpTransferReceiptResult;
import com.digithink.zsretail.erp.api.dto.PullOperationResult;

/**
 * 3.7.0, ZEN own stores (steps Z8 and Z9) against a mock server (no live call): the stock of one store item in every
 * location (storeStockLevels filtered on itemNo and variantCode cut from the item code, on itemNo alone without ~; another
 * variant, a blank or repeated location left out); a transfer read with its variant lines (itemNo and variantCode kept
 * apart, the lines' next page followed), each line's quantity to receive set by its own id (If-Match *), the receipt;
 * the refusals (ids that are not GUIDs, a negative quantity, Business Central's 400, no answer, no receipt number, no
 * DEFAULT_LOCATION, a transfer listed twice); the guard; the franchise head office (none of these beans) as before.
 */
class ZenStoreStockTransfersTest {

	static final String ROOT = ZenStoreSalesTest.ROOT;
	static final String TRANSFER_ID = "1a2b3c4d-0000-4e3a-8b5c-6d7e8f900001";
	static final String LINE_1 = "1a2b3c4d-0000-4e3a-8b5c-6d7e8f900011";
	static final String LINE_2 = "1a2b3c4d-0000-4e3a-8b5c-6d7e8f900012";
	static final String LINE_3 = "1a2b3c4d-0000-4e3a-8b5c-6d7e8f900013";
	static final String TRANSFERS = "transferOrders?$filter=transferToCode%20eq%20'MAG01'";
	static final String TRANSFER = "transferOrders?$filter=number%20eq%20'TO-0001'%20and%20transferToCode%20eq%20'MAG01'"
			+ "&$expand=transferOrderLines";

	private MockRestServiceServer server;
	private ZenStoreReads reads;
	private ZenStoreTransfers transfers;
	private String location = "MAG01";
	private final List<PullOperationResult<?>> reported = new ArrayList<>();

	@BeforeEach
	void setUp() {
		ZenProperties properties = new ZenProperties();
		properties.setBaseUrl("http://bc.test:7048/ZEN");
		properties.setCompany("ESP");
		properties.setCompanyId(ZenStoreSalesTest.COMPANY_ID);
		properties.setUsername("user");
		properties.setPassword("secret");
		properties.setDefaultVat(19);
		RestTemplate template = ZenConfig.restTemplate(properties, true);
		server = MockRestServiceServer.bindTo(template).build();
		ErpStoreLocation store = new ErpStoreLocation() {
			@Override
			public String defaultLocationCode() {
				return location;
			}

			@Override
			public List<String> defaultResponsibilityCenters() {
				return Collections.emptyList();
			}
		};
		ZenRestClient client = new ZenRestClient(template, properties);
		reads = new ZenStoreReads(client, store, properties, new ZenMapper(19));
		transfers = new ZenStoreTransfers(client, store);
	}

	// ─── Z8: storeStockLevels ─

	@Test
	@DisplayName("The filter: itemNo and variantCode cut from the item code; no ~: itemNo only; quotes doubled")
	void storeStockLevelsFilter() {
		assertEquals("itemNo eq '43ZCTUD00' and variantCode eq '003'", ZenRestClient.storeStockLevelsFilter("43ZCTUD00~003"));
		assertEquals("itemNo eq 'TIMBRE'", ZenRestClient.storeStockLevelsFilter("TIMBRE"));
		assertEquals("itemNo eq 'A''B' and variantCode eq 'C''D'", ZenRestClient.storeStockLevelsFilter("A'B~C'D"));
	}

	@Test
	@DisplayName("A variant's stock in every location: GET storeStockLevels on itemNo and variantCode; another variant, a blank"
			+ " or repeated location left out; the quantity as given (null stays null); the read reported")
	void stockOfAVariant() {
		server.expect(requestTo(ROOT + "storeStockLevels?$filter=itemNo%20eq%20'43ZCTUD00'%20and%20variantCode%20eq%20'003'"))
				.andExpect(method(HttpMethod.GET))
				.andRespond(withSuccess("{\"value\":["
						+ "{\"locationCode\":\"MAG01\",\"itemNo\":\"43ZCTUD00\",\"variantCode\":\"003\",\"inventory\":5,"
						+ "\"lastModifiedDateTime\":\"2026-12-08T09:00:00Z\"},"
						+ "{\"locationCode\":\"MAG02\",\"itemNo\":\"43ZCTUD00\",\"variantCode\":\"003\",\"inventory\":-1},"
						+ "{\"locationCode\":\"MAG03\",\"itemNo\":\"43ZCTUD00\",\"variantCode\":\"004\",\"inventory\":9},"
						+ "{\"locationCode\":\"mag01\",\"itemNo\":\"43ZCTUD00\",\"variantCode\":\"003\",\"inventory\":7},"
						+ "{\"locationCode\":\" \",\"itemNo\":\"43ZCTUD00\",\"variantCode\":\"003\",\"inventory\":1},"
						+ "{\"locationCode\":\"DEPOT\",\"itemNo\":\"43ZCTUD00\",\"variantCode\":\"003\"}]}",
						MediaType.APPLICATION_JSON));
		List<ErpLocationStockDTO> stock = reads.locationStock("43ZCTUD00~003", reported::add);
		server.verify();
		assertEquals(3, stock.size());
		assertEquals("MAG01", stock.get(0).getLocationCode());
		assertEquals(0, new BigDecimal("5").compareTo(stock.get(0).getInventory()));
		assertEquals("MAG02", stock.get(1).getLocationCode());
		assertEquals(0, new BigDecimal("-1").compareTo(stock.get(1).getInventory()));
		assertEquals("DEPOT", stock.get(2).getLocationCode());
		assertNull(stock.get(2).getInventory(), "unknown, never 0");
		assertEquals(2, reported.size(), "the address before the read, then its rows and counts");
		assertTrue(reported.get(1).getUrl().contains("variantCode%20eq%20'003'"), reported.get(1).getUrl());
	}

	@Test
	@DisplayName("An item without variant: GET storeStockLevels on itemNo only, every row of that item kept; a blank code reads"
			+ " nothing; Business Central down or refusing: the read throws")
	void stockWithoutVariant() {
		server.expect(requestTo(ROOT + "storeStockLevels?$filter=itemNo%20eq%20'SAC'")).andRespond(withSuccess("{\"value\":["
				+ "{\"locationCode\":\"MAG01\",\"itemNo\":\"SAC\",\"variantCode\":\"\",\"inventory\":12},"
				+ "{\"locationCode\":\"MAG02\",\"itemNo\":\"AUTRE\",\"inventory\":3}]}", MediaType.APPLICATION_JSON));
		List<ErpLocationStockDTO> stock = reads.locationStock("SAC", reported::add);
		server.verify();
		assertEquals(1, stock.size());
		assertEquals("MAG01", stock.get(0).getLocationCode());
		assertTrue(reads.locationStock(" ", reported::add).isEmpty());

		server.reset();
		server.expect(requestTo(ROOT + "storeStockLevels?$filter=itemNo%20eq%20'SAC'"))
				.andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
		ZenReadException refused = assertThrows(ZenReadException.class, () -> reads.locationStock("SAC", reported::add));
		assertEquals(ErpFailure.REFUSED, refused.getFailure());
		server.verify();
	}

	@Test
	@DisplayName("3.7.0: a Business Central without storeStockLevels (404): REFUSED, one GET only, never stockLevels;"
			+ " the next click asks storeStockLevels again (nothing remembered)")
	void storeStockLevelsMissing() {
		for (int click = 0; click < 2; click++) {
			server.reset();
			server.expect(requestTo(ROOT + "storeStockLevels?$filter=itemNo%20eq%20'SAC'"))
					.andRespond(withStatus(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON)
							.body("{\"error\":{\"code\":\"BadRequest_NotFound\",\"message\":\"The request URI is not valid.\"}}"));
			ZenReadException refused = assertThrows(ZenReadException.class,
					() -> reads.locationStock("SAC", reported::add));
			assertEquals(ErpFailure.REFUSED, refused.getFailure());
			assertEquals(Integer.valueOf(404), refused.getStatus());
			server.verify(); // an unexpected second GET (stockLevels) would fail here
		}
	}

	// ─── Z9: transfers ─

	private static String line(String id, int lineNo, String itemNo, String variant, String inTransit) {
		return "{\"id\":\"" + id + "\",\"documentNo\":\"TO-0001\",\"lineNo\":" + lineNo + ",\"itemNo\":\"" + itemNo + "\","
				+ "\"variantCode\":\"" + variant + "\",\"description\":\"Chemise\",\"unitOfMeasureCode\":\"PCS\","
				+ "\"quantity\":" + inTransit + ",\"quantityShipped\":" + inTransit + ",\"quantityReceived\":0,"
				+ "\"qtyInTransit\":" + inTransit + ",\"qtyToReceive\":" + inTransit + "}";
	}

	@Test
	@DisplayName("The transfers of the store: headers only, a row of another location left out")
	void transfersOfTheStore() {
		server.expect(requestTo(ROOT + TRANSFERS)).andExpect(method(HttpMethod.GET)).andRespond(withSuccess("{\"value\":["
				+ "{\"id\":\"" + TRANSFER_ID + "\",\"number\":\"TO-0001\",\"transferFromCode\":\"DEPOT\","
				+ "\"transferToCode\":\"MAG01\",\"shipmentDate\":\"2026-12-07\",\"receiptDate\":\"0001-01-01\"},"
				+ "{\"number\":\"TO-0009\",\"transferToCode\":\"MAG02\"}]}", MediaType.APPLICATION_JSON));
		List<ErpTransferOrderDTO> list = transfers.transfersInTransit(reported::add);
		server.verify();
		assertEquals(1, list.size());
		assertEquals("TO-0001", list.get(0).getNumber());
		assertEquals(TRANSFER_ID, list.get(0).getId());
		assertEquals(LocalDate.of(2026, 12, 7), list.get(0).getShipmentDate());
		assertNull(list.get(0).getReceiptDate(), "BC's empty date");
		assertTrue(list.get(0).getLines().isEmpty());
	}

	@Test
	@DisplayName("A transfer with variant lines read (the lines' next page followed), each line's quantity to receive set"
			+ " by its own id (If-Match *), then received: itemNo and variantCode kept apart on each line")
	void transferReadCountedReceived() {
		server.expect(requestTo(ROOT + TRANSFER)).andExpect(method(HttpMethod.GET)).andRespond(withSuccess("{\"value\":[{"
				+ "\"id\":\"" + TRANSFER_ID + "\",\"number\":\"TO-0001\",\"transferToCode\":\"MAG01\","
				+ "\"transferOrderLines\":[" + line(LINE_1, 10000, "43ZCTUD00", "003", "2") + ","
				+ line(LINE_2, 20000, "43ZCTUD00", "004", "1") + "],"
				+ "\"transferOrderLines@odata.nextLink\":\"" + ROOT + "transferOrders(" + TRANSFER_ID
				+ ")/transferOrderLines?$skiptoken=2\"}]}", MediaType.APPLICATION_JSON));
		server.expect(requestTo(ROOT + "transferOrders(" + TRANSFER_ID + ")/transferOrderLines?$skiptoken=2"))
				.andRespond(withSuccess("{\"value\":[" + line(LINE_2, 20000, "43ZCTUD00", "004", "1") + ","
						+ line(LINE_3, 30000, "SAC", "", "3") + "]}", MediaType.APPLICATION_JSON));
		ErpTransferOrderDTO transfer = transfers.transferInTransit("TO-0001", reported::add);
		server.verify();
		assertEquals(3, transfer.getLines().size(), "the line given twice kept once");
		ErpTransferOrderLineDTO first = transfer.getLines().get(0);
		assertEquals("43ZCTUD00", first.getItemNo(), "the NAV item number, the store finds its item by it and the variant");
		assertEquals("003", first.getVariantCode());
		assertEquals(LINE_1, first.getId());
		assertEquals("004", transfer.getLines().get(1).getVariantCode());
		assertEquals("SAC", transfer.getLines().get(2).getItemNo());
		assertEquals("", transfer.getLines().get(2).getVariantCode(), "an item without variants");
		assertEquals(0, new BigDecimal("3").compareTo(transfer.getLines().get(2).getQtyInTransit()));

		server.reset();
		server.expect(requestTo(ROOT + "transferOrders(" + TRANSFER_ID + ")/transferOrderLines(" + LINE_1 + ")"))
				.andExpect(method(HttpMethod.PATCH)).andExpect(header("If-Match", "*"))
				.andExpect(content().json("{\"qtyToReceive\":2}"))
				.andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
		server.expect(requestTo(ROOT + "transferOrders(" + TRANSFER_ID + ")/transferOrderLines(" + LINE_2 + ")"))
				.andExpect(method(HttpMethod.PATCH)).andExpect(content().json("{\"qtyToReceive\":0}"))
				.andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
		ErpOperationResult counted = transfers.setTransferLineQuantityToReceive(TRANSFER_ID, LINE_1, new BigDecimal("2"));
		ErpOperationResult notCounted = transfers.setTransferLineQuantityToReceive(TRANSFER_ID, LINE_2, BigDecimal.ZERO);
		server.verify();
		assertTrue(counted.isSuccess(), counted.getMessage());
		assertEquals(LINE_1, counted.getExternalReference());
		assertTrue(notCounted.isSuccess(), notCounted.getMessage());

		server.reset();
		server.expect(requestTo(ROOT + "receiveTransfer")).andExpect(method(HttpMethod.POST))
				.andExpect(jsonPath("$.transferOrderNo").value("TO-0001"))
				.andExpect(jsonPath("$.postingDate").value("2026-12-08"))
				.andRespond(withSuccess("{\"transferOrderNo\":\"TO-0001\",\"receiptNo\":\"PTR-0001\","
						+ "\"completelyReceived\":false}", MediaType.APPLICATION_JSON));
		ErpTransferReceiptResult received = transfers.receiveTransfer("TO-0001", LocalDate.of(2026, 12, 8));
		server.verify();
		assertTrue(received.isSuccess(), received.getMessage());
		assertEquals("PTR-0001", received.getExternalReference());
		assertTrue(received.getMessage().contains("some still in transit"), received.getMessage());
	}

	@Test
	@DisplayName("Refusals: ids that are not GUIDs or a negative quantity, nothing sent; BC's 400 on a line or on the"
			+ " receipt: REFUSED with its text; the receipt without an answer or without a receipt number: NO_ANSWER")
	void refusals() {
		ErpOperationResult notGuid = transfers.setTransferLineQuantityToReceive(TRANSFER_ID, "line-1", BigDecimal.ONE);
		assertFalse(notGuid.isSuccess());
		assertEquals(ErpFailure.REFUSED, notGuid.getFailure());
		ErpOperationResult negative = transfers.setTransferLineQuantityToReceive(TRANSFER_ID, LINE_1, new BigDecimal("-1"));
		assertEquals(ErpFailure.REFUSED, negative.getFailure());
		server.verify();

		server.expect(requestTo(ROOT + "transferOrders(" + TRANSFER_ID + ")/transferOrderLines(" + LINE_1 + ")"))
				.andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
						.body(("{\"error\":{\"code\":\"BadRequest\",\"message\":\"La quantité à recevoir ne peut pas"
								+ " dépasser 2.\"}}").getBytes(StandardCharsets.UTF_8)));
		ErpOperationResult above = transfers.setTransferLineQuantityToReceive(TRANSFER_ID, LINE_1, new BigDecimal("5"));
		server.verify();
		assertEquals(ErpFailure.REFUSED, above.getFailure());
		assertTrue(above.getMessage().contains("ne peut pas dépasser 2"), above.getMessage());

		server.reset();
		server.expect(requestTo(ROOT + "receiveTransfer")).andRespond(withStatus(HttpStatus.BAD_REQUEST)
				.contentType(MediaType.APPLICATION_JSON).body(("{\"error\":{\"message\":\"Il n'y a rien à"
						+ " réceptionner.\"}}").getBytes(StandardCharsets.UTF_8)));
		server.expect(requestTo(ROOT + "receiveTransfer"))
				.andRespond(withException(new SocketTimeoutException("Read timed out")));
		server.expect(requestTo(ROOT + "receiveTransfer")).andRespond(withSuccess("{\"transferOrderNo\":\"TO-0001\"}",
				MediaType.APPLICATION_JSON));
		ErpTransferReceiptResult refused = transfers.receiveTransfer("TO-0001", null);
		ErpTransferReceiptResult noAnswer = transfers.receiveTransfer("TO-0001", null);
		ErpTransferReceiptResult noNumber = transfers.receiveTransfer("TO-0001", null);
		server.verify();
		assertEquals(ErpFailure.REFUSED, refused.getFailure());
		assertTrue(refused.getMessage().contains("rien à réceptionner"), refused.getMessage());
		assertEquals(ErpFailure.NO_ANSWER, noAnswer.getFailure());
		assertEquals(ErpFailure.NO_ANSWER, noNumber.getFailure());
		assertEquals(ErpFailure.REFUSED, transfers.receiveTransfer(" ", null).getFailure(), "no number, nothing sent");
	}

	@Test
	@DisplayName("No DEFAULT_LOCATION: nothing read; a transfer Business Central lists twice: refused, never a guess;"
			+ " none listed: null")
	void readRefusals() {
		location = " ";
		assertThrows(ErpStoreLocationMissingException.class, () -> transfers.transfersInTransit(reported::add));
		server.verify();

		location = "MAG01";
		server.expect(requestTo(ROOT + TRANSFER)).andRespond(withSuccess("{\"value\":["
				+ "{\"number\":\"TO-0001\",\"transferToCode\":\"MAG01\"},{\"number\":\"TO-0001\",\"transferToCode\":\"MAG01\"}]}",
				MediaType.APPLICATION_JSON));
		assertThrows(ZenReadException.class, () -> transfers.transferInTransit("TO-0001", reported::add));
		server.verify();

		server.reset();
		server.expect(requestTo(ROOT + TRANSFER)).andRespond(withSuccess("{\"value\":[]}", MediaType.APPLICATION_JSON));
		assertNull(transfers.transferInTransit("TO-0001", reported::add));
		server.verify();
	}

	// ─── The guard and the connector ─

	@Test
	@DisplayName("The guard: a ZEN own store may PATCH one transfer line by its GUIDs and POST receiveTransfer, nothing"
			+ " else there; the franchise head office neither")
	void guard() {
		ZenConfig.GetOnly store = new ZenConfig.GetOnly("commandesVente", true);
		ZenConfig.GetOnly headOffice = new ZenConfig.GetOnly("commandesVente");
		String oneLine = ROOT + "transferOrders(" + TRANSFER_ID + ")/transferOrderLines(" + LINE_1 + ")";
		assertTrue(store.storeWriteAllowed(ZenStoreSalesTest.request(HttpMethod.PATCH, oneLine)));
		assertTrue(store.storeWriteAllowed(ZenStoreSalesTest.request(HttpMethod.POST, ROOT + "receiveTransfer")));
		assertFalse(store.storeWriteAllowed(ZenStoreSalesTest.request(HttpMethod.PATCH,
				ROOT + "transferOrders(" + TRANSFER_ID + ")")), "never the transfer's header");
		assertFalse(store.storeWriteAllowed(ZenStoreSalesTest.request(HttpMethod.PATCH,
				ROOT + "transferOrders(" + TRANSFER_ID + ")/transferOrderLines(line-1)")), "ids that are not GUIDs");
		assertFalse(store.storeWriteAllowed(ZenStoreSalesTest.request(HttpMethod.POST, ROOT + "transferOrders")));
		assertFalse(store.storeWriteAllowed(ZenStoreSalesTest.request(HttpMethod.DELETE, oneLine)));
		assertFalse(headOffice.storeWriteAllowed(ZenStoreSalesTest.request(HttpMethod.PATCH, oneLine)));
		assertFalse(headOffice.storeWriteAllowed(ZenStoreSalesTest.request(HttpMethod.POST, ROOT + "receiveTransfer")));
		assertTrue(ZenConfig.isGuid(" " + LINE_1 + " "));
		assertFalse(ZenConfig.isGuid("line-1"));
	}

	@Test
	@DisplayName("The connector: a ZEN own store's stock and transfers through its beans, the read reported for the"
			+ " communications log; the franchise head office (none) answers not supported, as before, nothing sent")
	void connector() {
		ZenConnector headOffice = new ZenConnector((ZenInvoices) null, null, null, null, null);
		assertThrows(ErpNotSupportedException.class, () -> headOffice.fetchLocationStock("43ZCTUD00~003"));
		assertThrows(ErpNotSupportedException.class, () -> headOffice.fetchTransfersInTransit());
		assertThrows(ErpNotSupportedException.class, () -> headOffice.fetchTransferInTransit("TO-0001"));
		assertThrows(ErpNotSupportedException.class,
				() -> headOffice.setTransferLineQuantityToReceive(TRANSFER_ID, LINE_1, BigDecimal.ONE));
		assertThrows(ErpNotSupportedException.class, () -> headOffice.receiveTransfer("TO-0001", null));
		server.verify();

		ZenConnector store = new ZenConnector((ZenInvoices) null, null, reads, null, transfers);
		server.expect(requestTo(ROOT + "storeStockLevels?$filter=itemNo%20eq%20'SAC'")).andRespond(withSuccess(
				"{\"value\":[{\"locationCode\":\"MAG01\",\"itemNo\":\"SAC\",\"inventory\":4}]}", MediaType.APPLICATION_JSON));
		assertEquals(1, store.fetchLocationStock("SAC").size());
		assertTrue(store.getLastPullOperationResult().getUrl().endsWith("storeStockLevels?$filter=itemNo%20eq%20'SAC'"));
		server.verify();
	}
}
