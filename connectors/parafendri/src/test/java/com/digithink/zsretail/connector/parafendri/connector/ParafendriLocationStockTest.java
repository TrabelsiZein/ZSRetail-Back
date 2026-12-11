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
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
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
import com.digithink.zsretail.connector.parafendri.dto.ParafendriStoreStockLevelRow;
import com.digithink.zsretail.connector.parafendri.mapper.ParafendriMapper;
import com.digithink.zsretail.erp.api.ErpCallFailure;
import com.digithink.zsretail.erp.api.ErpRead;
import com.digithink.zsretail.erp.api.dto.ErpFailure;
import com.digithink.zsretail.erp.api.dto.ErpLocationStockDTO;
import com.digithink.zsretail.erp.api.dto.PullOperationResult;

/**
 * 3.6.0 (stock in all locations): fetchLocationStock against a mock server (no live call): GET
 * storeStockLevels?$filter=itemNo eq 'X' (a quote doubled), one row per location of storeStockLevels.json in the ERP's order, the
 * quantity as given (0, a decimal, a negative), the address in the communications log; the rows left out; a refusal and
 * no answer told apart through ErpCallFailure.
 */
class ParafendriLocationStockTest {

	static final String STORE_STOCK_LEVELS = ParafendriTicketExportTest.COMPANY + "storeStockLevels";
	static final String ITM001 = STORE_STOCK_LEVELS + "?$filter=itemNo%20eq%20'ITM001'";

	private MockRestServiceServer server;
	private ParafendriConnector connector;
	private final ParafendriMapper mapper = new ParafendriMapper();

	@BeforeEach
	void setUp() {
		ParafendriProperties properties = new ParafendriProperties();
		properties.setBaseUrl("http://bc.test:7048/BC280");
		properties.setCompanyId(ParafendriConnectorTest.COMPANY_ID);
		properties.setUsername("user");
		properties.setPassword("secret");
		RestTemplate template = ParafendriConfig.restTemplate(properties);
		server = MockRestServiceServer.bindTo(template).build();
		connector = new ParafendriConnector(new ParafendriRestClient(template, properties),
				ParafendriConnectorTest.location(() -> "PV-GREMDA"));
	}

	@AfterEach
	void tearDown() {
		connector.clearLastPullOperationResult();
	}

	@Test
	@DisplayName("One GET of storeStockLevels filtered by the item, its six locations in the ERP's order, the quantities as"
			+ " given, the empty date as null; the address in the communications log")
	void sixLocations() throws IOException {
		server.expect(requestTo(ITM001)).andExpect(method(HttpMethod.GET))
				.andRespond(withSuccess(ParafendriLocationsCustomersTest.sample("storeStockLevels.json"),
						MediaType.APPLICATION_JSON));
		List<ErpLocationStockDTO> rows = connector.fetchLocationStock(" ITM001 ");
		server.verify();
		assertEquals(Arrays.asList("PV-GREMDA 12", "PV-LAFRANE 0", "PV-MALL-SF 3.5", "PV-NABEUL -2", "PV-SOUSSE 40",
				"DEPOT 250"),
				rows.stream().map(row -> row.getLocationCode() + " " + row.getInventory().toPlainString())
						.collect(Collectors.toList()));
		assertEquals(OffsetDateTime.parse("2026-12-03T08:41:10.117Z"), rows.get(0).getLastModified());
		assertNull(rows.get(4).getLastModified(), "Business Central's empty date");
		PullOperationResult<?> pull = connector.getLastPullOperationResult();
		assertTrue(pull.getUrl().contains("storeStockLevels?$filter=itemNo"), pull.getUrl());
	}

	@Test
	@DisplayName("A quote in the item number doubled in the filter; a blank item number reads nothing")
	void quotedAndBlank() {
		server.expect(requestTo(STORE_STOCK_LEVELS + "?$filter=itemNo%20eq%20'O''NEIL'")).andExpect(method(HttpMethod.GET))
				.andRespond(withSuccess("{\"value\":[]}", MediaType.APPLICATION_JSON));
		assertTrue(connector.fetchLocationStock("O'NEIL").isEmpty());
		server.verify();
		assertTrue(connector.fetchLocationStock("  ").isEmpty(), "no call");
		assertTrue(connector.fetchLocationStock(null).isEmpty(), "no call");
	}

	@Test
	@DisplayName("Left out: a blank location, a row of another item, the same location twice (the first kept); a null"
			+ " quantity stays null")
	void leftOut() {
		List<ParafendriStoreStockLevelRow> rows = Arrays.asList(row("PV-GREMDA", "ITM001", "5"), row(" ", "ITM001", "1"),
				row("PV-NABEUL", "ITM002", "1"), row("pv-gremda", "itm001", "9"), row("DEPOT", "itm001", null),
				row("PV-SOUSSE", null, "2"));
		ErpRead<ErpLocationStockDTO> read = mapper.storeStockLevels("ITM001", rows);
		assertEquals(Arrays.asList("PV-GREMDA", "DEPOT", "PV-SOUSSE"),
				read.getRows().stream().map(ErpLocationStockDTO::getLocationCode).collect(Collectors.toList()));
		assertEquals(new BigDecimal("5"), read.getRows().get(0).getInventory());
		assertNull(read.getRows().get(1).getInventory());
		assertEquals(Integer.valueOf(1), read.getLeftOut().get(ParafendriMapper.BLANK_CODE));
		assertEquals(Integer.valueOf(1), read.getLeftOut().get(ParafendriMapper.OTHER_ITEM));
		assertEquals(Integer.valueOf(1), read.getLeftOut().get(ParafendriMapper.SAME_CODE));
	}

	@Test
	@DisplayName("An HTTP error: REFUSED, naming the page and the status; no answer: NOT_REACHABLE (ErpCallFailure)")
	void failures() {
		server.expect(requestTo(ITM001)).andRespond(withStatus(HttpStatus.BAD_REQUEST)
				.contentType(MediaType.APPLICATION_JSON)
				.body("{\"error\":{\"code\":\"BadRequest\",\"message\":\"Unknown field\"}}"));
		ParafendriReadException refused = assertThrows(ParafendriReadException.class,
				() -> connector.fetchLocationStock("ITM001"));
		assertEquals(ErpFailure.REFUSED, ((ErpCallFailure) refused).getFailure());
		assertEquals(Integer.valueOf(400), refused.getStatus());
		assertTrue(refused.getMessage().contains("storeStockLevels"), refused.getMessage());
		server.verify();

		server.reset();
		server.expect(requestTo(ITM001)).andRespond(request -> {
			throw new java.net.ConnectException("Connection refused: connect");
		});
		ParafendriReadException notReached = assertThrows(ParafendriReadException.class,
				() -> connector.fetchLocationStock("ITM001"));
		assertEquals(ErpFailure.NOT_REACHABLE, notReached.getFailure());
		server.verify();
	}

	@Test
	@DisplayName("3.7.0: a Business Central without storeStockLevels (404): REFUSED, one GET only, never stockLevels;"
			+ " the next click asks storeStockLevels again (nothing remembered)")
	void pageMissing() {
		for (int click = 0; click < 2; click++) {
			server.reset();
			server.expect(requestTo(ITM001)).andRespond(withStatus(HttpStatus.NOT_FOUND)
					.contentType(MediaType.APPLICATION_JSON)
					.body("{\"error\":{\"code\":\"BadRequest_NotFound\",\"message\":\"The request URI is not valid.\"}}"));
			ParafendriReadException refused = assertThrows(ParafendriReadException.class,
					() -> connector.fetchLocationStock("ITM001"));
			assertEquals(ErpFailure.REFUSED, ((ErpCallFailure) refused).getFailure());
			assertEquals(Integer.valueOf(404), refused.getStatus());
			server.verify(); // an unexpected second GET (stockLevels) would fail here
		}
	}

	private static ParafendriStoreStockLevelRow row(String location, String itemNo, String inventory) {
		ParafendriStoreStockLevelRow row = new ParafendriStoreStockLevelRow();
		row.setLocationCode(location);
		row.setItemNo(itemNo);
		row.setInventory(inventory == null ? null : new BigDecimal(inventory));
		return row;
	}
}
