package com.digithink.zsretail.connector.parafendri.connector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import com.digithink.zsretail.connector.parafendri.ParafendriReturns;
import com.digithink.zsretail.connector.parafendri.client.ParafendriRestClient;
import com.digithink.zsretail.connector.parafendri.config.ParafendriConfig;
import com.digithink.zsretail.connector.parafendri.config.ParafendriProperties;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriSalesOrderRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriSalesReturnOrder;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.erp.api.dto.ErpReturnDTO;

/**
 * 3.6.0: pushReturn against a mock server (no live POST: the page is not installed in Business Central yet). The
 * return's ticketNo in Business Central is the store's code, "-" and the return number (PV-GREMDA-RET-202611-000001),
 * at most 30 characters. It is looked up first by that ticketNo: found, its first number answers and nothing is posted;
 * else the point de vente's customerNo and one POST with the lines inside (the sample salesReturnOrder-request.json),
 * ticketAmount the return's TTC. Business Central answering Double: a success with that number and a warning naming
 * it. A refusal answers Business Central's own error text.
 */
class ParafendriReturnExportTest {

	static final String COMPANY = ParafendriTicketExportTest.COMPANY;
	static final String RETURN_ORDERS = COMPANY + "salesReturnOrders";
	static final String BC_TICKET_NO = "PV-GREMDA-" + ParafendriReturns.RETURN_NO;
	static final String LOOKUP = RETURN_ORDERS + "?$filter=ticketNo%20eq%20'" + BC_TICKET_NO + "'";
	static final String CUSTOMER = ParafendriTicketExportTest.CUSTOMER;
	static final String CUSTOMER_ROW = ParafendriTicketExportTest.CUSTOMER_ROW;
	static final String NONE = ParafendriTicketExportTest.NONE;

	private MockRestServiceServer server;
	private ParafendriConnector connector;

	@BeforeEach
	void setUp() {
		connector = connector(() -> "PV-GREMDA");
	}

	private ParafendriConnector connector(java.util.function.Supplier<String> location) {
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
		try (InputStream in = ParafendriReturnExportTest.class.getResourceAsStream("/parafendri/" + name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private static String row(String number, String location, String status) throws IOException {
		return sample("salesReturnOrder-answer.json").replace("CRV-000001", number)
				.replace("\"locationCode\": \"PV-GREMDA\"", "\"locationCode\": \"" + location + "\"")
				.replace("\"orderStatus\": \"Entered\"", "\"orderStatus\": \"" + status + "\"");
	}

	@Test
	@DisplayName("A new return: looked up (none), the customerNo read, one POST of header and lines; BC's number and status")
	void posts() throws IOException {
		server.expect(requestTo(LOOKUP)).andExpect(method(HttpMethod.GET))
				.andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		server.expect(requestTo(CUSTOMER)).andRespond(withSuccess(CUSTOMER_ROW, MediaType.APPLICATION_JSON));
		server.expect(requestTo(RETURN_ORDERS)).andExpect(method(HttpMethod.POST))
				.andExpect(content().json(sample("salesReturnOrder-request.json"), true))
				.andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON)
						.body(sample("salesReturnOrder-answer.json")));
		ErpOperationResult result = connector.pushReturn(ParafendriReturns.ret());
		server.verify();
		assertTrue(result.isSuccess(), result.getMessage());
		assertEquals("CRV-000001", result.getExternalReference());
		assertEquals("parafendri: return PV-GREMDA-RET-202611-000001 posted as sales return order CRV-000001 (orderStatus Entered,"
				+ " BC amountIncludingVAT 73.31, our total TTC 73.3125)", result.getMessage());
		assertEquals(RETURN_ORDERS, result.getUrl());
		assertTrue(result.getActualRequestPayload() instanceof ParafendriSalesReturnOrder, "the body sent, for the log");
		assertEquals("Entered", ((ParafendriSalesOrderRow) result.getActualResponsePayload()).getOrderStatus(),
				"BC's answer, for the log");
		assertTrue(result.getWarnings().isEmpty());
	}

	@Test
	@DisplayName("3.13.1: the original ticket's promotion and convention in the header; a code over 20 characters is left"
			+ " out, the return posted, the result warned")
	void headerCodes() throws IOException {
		ErpReturnDTO ret = ParafendriReturns.ret();
		ret.setPromotionCode("PANIER10");
		ret.setConventionCode("CONVENTION-STEG-TUNIS-2026");
		server.expect(requestTo(LOOKUP)).andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		server.expect(requestTo(CUSTOMER)).andRespond(withSuccess(CUSTOMER_ROW, MediaType.APPLICATION_JSON));
		server.expect(requestTo(RETURN_ORDERS)).andExpect(method(HttpMethod.POST))
				.andExpect(jsonPath("$.promotionNo").value("PANIER10"))
				.andExpect(jsonPath("$.conventionNo").doesNotExist())
				.andRespond(withSuccess(sample("salesReturnOrder-answer.json"), MediaType.APPLICATION_JSON));
		ErpOperationResult result = connector.pushReturn(ret);
		server.verify();
		assertTrue(result.isSuccess(), result.getMessage());
		assertEquals(Collections.singletonList("conventionNo not sent: the code CONVENTION-STEG-TUNIS-2026 has 26"
				+ " characters, Business Central takes 20; the tickets and returns are sent without it"),
				result.getWarnings());
	}

	@Test
	@DisplayName("ticketAmount is the return's TTC (the amount refunded), not its HT")
	void ticketAmountTtc() throws IOException {
		ErpReturnDTO ret = ParafendriReturns.ret();
		ret.setTotalReturnAmount(new BigDecimal("22.5"));
		ret.getLines().remove(1);
		server.expect(requestTo(LOOKUP)).andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		server.expect(requestTo(CUSTOMER)).andRespond(withSuccess(CUSTOMER_ROW, MediaType.APPLICATION_JSON));
		server.expect(requestTo(RETURN_ORDERS)).andExpect(method(HttpMethod.POST))
				.andExpect(jsonPath("$.ticketAmount").value(22.5))
				.andExpect(jsonPath("$.salesReturnOrderLines[0].unitPrice").value(18.90756))
				.andExpect(jsonPath("$.salesReturnOrderLines.length()").value(1))
				.andRespond(withSuccess(sample("salesReturnOrder-answer.json"), MediaType.APPLICATION_JSON));
		ErpOperationResult result = connector.pushReturn(ret);
		server.verify();
		assertTrue(result.isSuccess(), result.getMessage());
		assertEquals(new BigDecimal("22.5"),
				((ParafendriSalesReturnOrder) result.getActualRequestPayload()).getTicketAmount());
	}

	@Test
	@DisplayName("A return already in Business Central: its first number answers, nothing posted (never twice)")
	void alreadyThere() throws IOException {
		server.expect(requestTo(LOOKUP)).andRespond(withSuccess("{\"value\":[" + row("CRV-000001", "PV-GREMDA",
				"Posted") + "]}", MediaType.APPLICATION_JSON));
		ErpOperationResult result = connector.pushReturn(ParafendriReturns.ret());
		server.verify();
		assertTrue(result.isSuccess());
		assertEquals("CRV-000001", result.getExternalReference());
		assertEquals("parafendri: return PV-GREMDA-RET-202611-000001 is already in Business Central as sales return order"
				+ " CRV-000001 (orderStatus Posted, BC amountIncludingVAT 73.31, our total TTC 73.3125): not posted again",
				result.getMessage());
		assertTrue(result.getWarnings().isEmpty());
		// 3.6.0: what BC holds, for core's comparison (ErpAmountConflict); no count for a return
		assertTrue(result.isAlreadyInErp());
		assertEquals(new BigDecimal("73.31"), result.getErpAmount());
		assertEquals(null, result.getErpCount());
	}

	@Test
	@DisplayName("Found twice (a Double after the first): the first number not in Double; another location's row never")
	void alreadyThereTwice() throws IOException {
		server.expect(requestTo(LOOKUP)).andRespond(withSuccess("{\"value\":[" + row("CRV-000009", "PV-TANIOUR",
				"Entered") + "," + row("CRV-000002", "PV-GREMDA", "Double") + "," + row("CRV-000001", "PV-GREMDA",
						"Entered") + "]}", MediaType.APPLICATION_JSON));
		ErpOperationResult result = connector.pushReturn(ParafendriReturns.ret());
		server.verify();
		assertTrue(result.isSuccess());
		assertEquals("CRV-000001", result.getExternalReference());
	}

	@Test
	@DisplayName("Business Central answers Double: a success with that number (never posted again) and a warning naming it")
	void doubleAnswer() throws IOException {
		server.expect(requestTo(LOOKUP)).andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		server.expect(requestTo(CUSTOMER)).andRespond(withSuccess(CUSTOMER_ROW, MediaType.APPLICATION_JSON));
		server.expect(requestTo(RETURN_ORDERS)).andExpect(method(HttpMethod.POST))
				.andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON)
						.body(row("CRV-000002", "PV-GREMDA", "Double")));
		ErpOperationResult result = connector.pushReturn(ParafendriReturns.ret());
		server.verify();
		assertTrue(result.isSuccess(), result.getMessage());
		assertEquals("CRV-000002", result.getExternalReference());
		assertTrue(result.getMessage().contains("(orderStatus Double,"), result.getMessage());
		assertEquals(Collections.singletonList("return PV-GREMDA-RET-202611-000001 answered Double by Business Central (sales"
				+ " return order CRV-000002, not received in stock): kept as synchronized with that number, never posted"
				+ " again — check it in BC"), result.getWarnings());
	}

	@Test
	@DisplayName("ticketNo not filterable in BC (400): posted anyway, the result carries the no-double warning")
	void guardUnavailable() throws IOException {
		server.expect(requestTo(LOOKUP)).andRespond(withStatus(HttpStatus.BAD_REQUEST)
				.contentType(MediaType.APPLICATION_JSON).body("{\"error\":{\"code\":\"BadRequest_NotSupported\","
						+ "\"message\":\"Field 'ticketNo' is not filterable.\"}}"));
		server.expect(requestTo(CUSTOMER)).andRespond(withSuccess(CUSTOMER_ROW, MediaType.APPLICATION_JSON));
		server.expect(requestTo(RETURN_ORDERS)).andExpect(method(HttpMethod.POST))
				.andRespond(withSuccess(sample("salesReturnOrder-answer.json"), MediaType.APPLICATION_JSON));
		ErpOperationResult result = connector.pushReturn(ParafendriReturns.ret());
		server.verify();
		assertTrue(result.isSuccess(), result.getMessage());
		assertEquals(Collections.singletonList(ParafendriConnector.NO_RETURN_DOUBLE_GUARD), result.getWarnings());
	}

	@Test
	@DisplayName("Another failure of the lookup (a 503): nothing posted, a failure")
	void lookupFails() {
		server.expect(requestTo(LOOKUP)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
		ErpOperationResult result = connector.pushReturn(ParafendriReturns.ret());
		server.verify();
		assertFalse(result.isSuccess());
		assertTrue(result.getMessage().startsWith("parafendri: reading the page salesReturnOrders failed: HTTP 503"),
				result.getMessage());
	}

	@Test
	@DisplayName("Business Central refuses the POST: a failure with its status and its own error text")
	void refused() throws IOException {
		server.expect(requestTo(LOOKUP)).andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		server.expect(requestTo(CUSTOMER)).andRespond(withSuccess(CUSTOMER_ROW, MediaType.APPLICATION_JSON));
		server.expect(requestTo(RETURN_ORDERS)).andExpect(method(HttpMethod.POST))
				.andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
						.body("{\"error\":{\"code\":\"Internal_ServerError\",\"message\":\"Le n° article est"
								+ " obligatoire sur les lignes.\"}}"));
		ErpOperationResult result = connector.pushReturn(ParafendriReturns.ret());
		server.verify();
		assertFalse(result.isSuccess());
		assertTrue(result.getMessage().startsWith("parafendri: posting the return PV-GREMDA-RET-202611-000001 to"
				+ " salesReturnOrders failed: HTTP 400 "), result.getMessage());
		assertTrue(result.getMessage().endsWith(": Internal_ServerError: Le n° article est obligatoire sur les lignes."),
				result.getMessage());
		assertTrue(result.getActualRequestPayload() instanceof ParafendriSalesReturnOrder);
	}

	@Test
	@DisplayName("ticketNo in BC = store code + '-' + return number, in the lookup and the POST; the POS number unchanged")
	void prefixedTicketNo() throws IOException {
		assertEquals("PV-GREMDA-RET-202611-000001", ParafendriConnector.returnTicketNo(" PV-GREMDA ",
				"RET-202611-000001 "));
		assertEquals(27, BC_TICKET_NO.length(), "PV-GREMDA, a code of BC's 10 at most: 28 at most, under 30");
		ErpReturnDTO ret = ParafendriReturns.ret();
		server.expect(requestTo(LOOKUP)).andExpect(method(HttpMethod.GET))
				.andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		server.expect(requestTo(CUSTOMER)).andRespond(withSuccess(CUSTOMER_ROW, MediaType.APPLICATION_JSON));
		server.expect(requestTo(RETURN_ORDERS)).andExpect(method(HttpMethod.POST))
				.andExpect(jsonPath("$.ticketNo").value(BC_TICKET_NO))
				.andRespond(withSuccess(sample("salesReturnOrder-answer.json"), MediaType.APPLICATION_JSON));
		assertTrue(connector.pushReturn(ret).isSuccess());
		server.verify();
		assertEquals("RET-202611-000001", ret.getReturnNumber(), "the POS number is not touched");
	}

	@Test
	@DisplayName("A store code making ticketNo longer than 30 characters: a failure naming it, nothing sent")
	void ticketNoTooLong() {
		ParafendriConnector longCode = connector(() -> "PV-GREMDA-NORD");
		ErpOperationResult result = longCode.pushReturn(ParafendriReturns.ret());
		server.verify();
		assertFalse(result.isSuccess());
		assertEquals("parafendri: the return RET-202611-000001 was not sent: its ticketNo"
				+ " PV-GREMDA-NORD-RET-202611-000001 has 32 characters, Business Central takes 30", result.getMessage());
	}

	@Test
	@DisplayName("No DEFAULT_LOCATION: a failure, nothing sent")
	void noLocation() {
		ParafendriConnector without = connector(() -> null);
		ErpReturnDTO ret = ParafendriReturns.ret();
		ErpOperationResult result = without.pushReturn(ret);
		server.verify();
		assertFalse(result.isSuccess());
		assertEquals("parafendri: the return was not sent: DEFAULT_LOCATION is not configured", result.getMessage());
		assertSame(ret, result.getActualRequestPayload());
	}
}
