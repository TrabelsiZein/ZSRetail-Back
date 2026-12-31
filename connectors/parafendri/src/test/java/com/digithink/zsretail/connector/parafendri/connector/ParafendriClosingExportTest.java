package com.digithink.zsretail.connector.parafendri.connector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import com.digithink.zsretail.connector.parafendri.client.ParafendriRestClient;
import com.digithink.zsretail.connector.parafendri.config.ParafendriConfig;
import com.digithink.zsretail.connector.parafendri.config.ParafendriProperties;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriClosing;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriClosingRow;
import com.digithink.zsretail.erp.api.dto.ErpClosingPaymentDTO;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.erp.api.dto.ErpSessionDTO;

/**
 * 3.6.0: pushClosing against a mock server (no live POST). A session and its payments in ONE POST posClosings (API v1.2
 * § 5, the sample posClosing-request.json: cash and cheque, the point de vente's customer on each payment). Looked up
 * first by locationCode and fenceNo: found, nothing posted. Business Central's 400 "déjà reçue": a success. An unknown
 * payment class: Business Central's refusal, a failure.
 */
class ParafendriClosingExportTest {

	static final String COMPANY = ParafendriTicketExportTest.COMPANY;
	static final String CLOSINGS = COMPANY + "posClosings";
	static final String LOOKUP = CLOSINGS
			+ "?$filter=locationCode%20eq%20'PV-GREMDA'%20and%20fenceNo%20eq%20'SES-0051'";

	private MockRestServiceServer server;
	private ParafendriConnector connector;

	@BeforeEach
	void setUp() {
		connector = connector(() -> "PV-GREMDA");
	}

	private ParafendriConnector connector(java.util.function.Supplier<String> location, String... b2cPaymentClasses) {
		ParafendriProperties properties = new ParafendriProperties();
		properties.setBaseUrl("http://bc.test:7048/BC280");
		properties.setCompanyId(ParafendriConnectorTest.COMPANY_ID);
		properties.setUsername("user");
		properties.setPassword("secret");
		properties.setB2cPaymentClasses(java.util.Arrays.asList(b2cPaymentClasses));
		RestTemplate template = ParafendriConfig.restTemplate(properties);
		server = MockRestServiceServer.bindTo(template).build();
		return new ParafendriConnector(new ParafendriRestClient(template, properties),
				ParafendriConnectorTest.location(location), properties);
	}

	static String sample(String name) throws IOException {
		try (InputStream in = ParafendriClosingExportTest.class.getResourceAsStream("/parafendri/" + name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	/** The store's closing: a cash payment of 90 and a cheque of 50.5, a cash refund of 20. */
	static ErpSessionDTO session() {
		ErpSessionDTO session = new ErpSessionDTO();
		session.setSessionNumber("SES-0051");
		session.setLocationCode("PV-GREMDA");
		session.setPostingDate(LocalDate.of(2026, 11, 30));
		session.setTicketCount(2);
		session.setReturnCount(1);
		session.setClosingAmount(140.5);
		session.setReturnCashedCount(1);
		session.setReturnCashedAmount(20.0);
		session.setCashierName("Caissier 1");
		session.setCashierClosingAmount(120.5);
		session.setResponsibleName("Responsable 1");
		session.setResponsibleClosingAmount(120.5);
		ErpClosingPaymentDTO cash = new ErpClosingPaymentDTO();
		cash.setPaymentClass("CLT-ESP");
		cash.setAmount(new BigDecimal("90.0"));
		cash.setTicketNo("PV-GREMDA251130001");
		ErpClosingPaymentDTO cheque = new ErpClosingPaymentDTO();
		cheque.setPaymentClass("CLT-CHQ");
		cheque.setAmount(new BigDecimal("50.5"));
		cheque.setTicketNo("PV-GREMDA251130002");
		cheque.setTitleNo("CHQ123456");
		cheque.setDueDate(LocalDate.of(2026, 12, 15));
		cheque.setDrawerName("Nom du tireur");
		session.getPayments().add(cash);
		session.getPayments().add(cheque);
		return session;
	}

	@Test
	@DisplayName("Cash + cheque: looked up (none), the customerNo read, ONE POST with the payments inside; BC's row")
	void cashAndCheque() throws IOException {
		server.expect(requestTo(LOOKUP)).andExpect(method(HttpMethod.GET))
				.andRespond(withSuccess(ParafendriTicketExportTest.NONE, MediaType.APPLICATION_JSON));
		server.expect(requestTo(ParafendriTicketExportTest.CUSTOMER))
				.andRespond(withSuccess(ParafendriTicketExportTest.CUSTOMER_ROW, MediaType.APPLICATION_JSON));
		server.expect(requestTo(CLOSINGS)).andExpect(method(HttpMethod.POST))
				.andExpect(content().json(sample("posClosing-request.json"), true))
				.andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON)
						.body(sample("posClosing-answer.json")));
		ErpOperationResult result = connector.pushClosing(session());
		server.verify();
		assertTrue(result.isSuccess(), result.getMessage());
		assertEquals("SES-0051", result.getExternalReference(), "the session number, as EMTOP's");
		assertEquals("parafendri: closing SES-0051 of PV-GREMDA posted with 2 payments (id"
				+ " c0ffee00-0003-f111-9a06-00155d66bd01, justification Exceeded, receipts 140.5 in 2 payments, net to"
				+ " justify 120.5)", result.getMessage());
		assertEquals(CLOSINGS, result.getUrl());
		assertTrue(result.getActualRequestPayload() instanceof ParafendriClosing, "the body sent, for the log");
		assertTrue(result.getActualResponsePayload() instanceof ParafendriClosingRow, "BC's answer, for the log");
	}

	private static ErpClosingPaymentDTO payment(String paymentClass, String ticketNo, String titleNo) {
		ErpClosingPaymentDTO payment = new ErpClosingPaymentDTO();
		payment.setPaymentClass(paymentClass);
		payment.setAmount(new BigDecimal("10.0"));
		payment.setTicketNo(ticketNo);
		payment.setTitleNo(titleNo);
		return payment;
	}

	/** A payment of payment() as it is posted: titleNo and the end of the line as given. */
	private static String posted(String paymentClass, String ticketNo, String end) {
		return "{\"paymentClass\":\"" + paymentClass + "\",\"customerNo\":\"C-GREMDA\",\"amount\":10.0,\"ticketNo\":\""
				+ ticketNo + "\"" + end + "}";
	}

	@Test
	@DisplayName("3.13.1: each B2C payment has creditSale true and its own N° titre as partnerOrderNo, two on one ticket"
			+ " too; titleNo as before; missing or over 35 characters: left out, warned; the cash and the cheque: the sample's")
	void b2cPayments() throws IOException {
		connector = connector(() -> "PV-GREMDA", "ARAMEX", "GLOVO");
		String number35 = "12345678901234567890123456789012345";
		ErpSessionDTO session = session();
		session.getPayments().add(payment("ARAMEX", "T-3", " AWB-1 "));
		session.getPayments().add(payment("glovo", "T-3", number35));
		session.getPayments().add(payment("ARAMEX", "T-4", number35 + "6"));
		session.getPayments().add(payment("GLOVO", "T-5", null));
		com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper();
		com.fasterxml.jackson.databind.node.ObjectNode expected = (com.fasterxml.jackson.databind.node.ObjectNode) json
				.readTree(sample("posClosing-request.json"));
		com.fasterxml.jackson.databind.node.ArrayNode payments = (com.fasterxml.jackson.databind.node.ArrayNode) expected
				.get("payments");
		payments.add(json.readTree(posted("ARAMEX", "T-3", ",\"titleNo\":\"AWB-1\",\"partnerOrderNo\":\"AWB-1\",\"creditSale\":true")));
		payments.add(json.readTree(posted("glovo", "T-3", ",\"titleNo\":\"" + number35 + "\",\"partnerOrderNo\":\"" + number35
				+ "\",\"creditSale\":true")));
		payments.add(json.readTree(posted("ARAMEX", "T-4", ",\"titleNo\":\"" + number35 + "6\",\"creditSale\":true")));
		payments.add(json.readTree(posted("GLOVO", "T-5", ",\"creditSale\":true")));
		server.expect(requestTo(LOOKUP))
				.andRespond(withSuccess(ParafendriTicketExportTest.NONE, MediaType.APPLICATION_JSON));
		server.expect(requestTo(ParafendriTicketExportTest.CUSTOMER))
				.andRespond(withSuccess(ParafendriTicketExportTest.CUSTOMER_ROW, MediaType.APPLICATION_JSON));
		server.expect(requestTo(CLOSINGS)).andExpect(method(HttpMethod.POST))
				.andExpect(content().json(expected.toString(), true))
				.andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON)
						.body(sample("posClosing-answer.json")));
		ErpOperationResult result = connector.pushClosing(session);
		server.verify();
		assertTrue(result.isSuccess(), result.getMessage());
		assertEquals(java.util.Arrays.asList("partnerOrderNo not sent: the ARAMEX payment of ticket T-4 has a N° titre of 36"
				+ " characters (" + number35 + "6), Business Central takes 35; the closing is sent without it",
				"partnerOrderNo not sent: the GLOVO payment of ticket T-5 has no N° titre; the closing is sent without it"),
				result.getWarnings());
	}

	@Test
	@DisplayName("3.13.1: the key names the B2C classes and the closing has none, or the key is empty: exactly the body of"
			+ " before, no warning")
	void noB2cPayment() throws IOException {
		for (String[] classes : new String[][] { { "ARAMEX", "GLOVO" }, {} }) {
			connector = connector(() -> "PV-GREMDA", classes);
			server.expect(requestTo(LOOKUP))
					.andRespond(withSuccess(ParafendriTicketExportTest.NONE, MediaType.APPLICATION_JSON));
			server.expect(requestTo(ParafendriTicketExportTest.CUSTOMER))
					.andRespond(withSuccess(ParafendriTicketExportTest.CUSTOMER_ROW, MediaType.APPLICATION_JSON));
			server.expect(requestTo(CLOSINGS)).andExpect(content().json(sample("posClosing-request.json"), true))
					.andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON)
							.body(sample("posClosing-answer.json")));
			ErpOperationResult result = connector.pushClosing(session());
			server.verify();
			assertTrue(result.isSuccess(), result.getMessage());
			assertTrue(result.getWarnings().isEmpty(), result.getWarnings().toString());
		}
	}

	@Test
	@DisplayName("The same closing sent twice: the second finds it (lookup), nothing posted")
	void sentTwiceFound() throws IOException {
		server.expect(requestTo(LOOKUP)).andRespond(withSuccess("{\"value\":[" + sample("posClosing-answer.json")
				+ "]}", MediaType.APPLICATION_JSON));
		ErpOperationResult result = connector.pushClosing(session());
		server.verify();
		assertTrue(result.isSuccess());
		assertEquals("SES-0051", result.getExternalReference());
		assertTrue(result.getMessage().endsWith("): not posted again"), result.getMessage());
		// 3.6.0: BC's receipts and their count (never its closingAmount), for core's comparison (ErpAmountConflict)
		assertTrue(result.isAlreadyInErp());
		assertEquals(0, new BigDecimal("140.5").compareTo(result.getErpAmount()), String.valueOf(result.getErpAmount()));
		assertEquals(Integer.valueOf(2), result.getErpCount());
	}

	@Test
	@DisplayName("Sent again after a lost answer: BC's 400 \"déjà reçue\" is a success (its payments went in with it)")
	void alreadyReceived() throws IOException {
		server.expect(requestTo(LOOKUP))
				.andRespond(withSuccess(ParafendriTicketExportTest.NONE, MediaType.APPLICATION_JSON));
		server.expect(requestTo(ParafendriTicketExportTest.CUSTOMER))
				.andRespond(withSuccess(ParafendriTicketExportTest.CUSTOMER_ROW, MediaType.APPLICATION_JSON));
		server.expect(requestTo(CLOSINGS)).andExpect(method(HttpMethod.POST))
				.andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
						.body(("{\"error\":{\"code\":\"Internal_ServerError\",\"message\":\"La clôture SES-0051 du"
								+ " magasin PV-GREMDA a déjà été reçue.\"}}").getBytes(StandardCharsets.UTF_8)));
		ErpOperationResult result = connector.pushClosing(session());
		server.verify();
		assertTrue(result.isSuccess(), result.getMessage());
		assertEquals("SES-0051", result.getExternalReference());
		assertTrue(result.getMessage().contains("already received"), result.getMessage());
	}

	@Test
	@DisplayName("An unknown payment class: BC refuses the whole call, a failure with its text")
	void unknownPaymentClass() {
		server.expect(requestTo(LOOKUP))
				.andRespond(withSuccess(ParafendriTicketExportTest.NONE, MediaType.APPLICATION_JSON));
		server.expect(requestTo(ParafendriTicketExportTest.CUSTOMER))
				.andRespond(withSuccess(ParafendriTicketExportTest.CUSTOMER_ROW, MediaType.APPLICATION_JSON));
		server.expect(requestTo(CLOSINGS)).andExpect(method(HttpMethod.POST))
				.andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
						.body(("{\"error\":{\"code\":\"Internal_ServerError\",\"message\":\"La classe de paiement"
								+ " CLT-XXX n'est pas activée (clôture SES-0051).\"}}").getBytes(StandardCharsets.UTF_8)));
		ErpOperationResult result = connector.pushClosing(session());
		server.verify();
		assertFalse(result.isSuccess());
		assertTrue(result.getMessage().startsWith("parafendri: posting the closing SES-0051 of PV-GREMDA to posClosings"
				+ " failed: HTTP 400 "), result.getMessage());
		assertTrue(result.getMessage().endsWith("La classe de paiement CLT-XXX n'est pas activée (clôture SES-0051)."),
				result.getMessage());
		assertTrue(result.getActualRequestPayload() instanceof ParafendriClosing);
	}

	@Test
	@DisplayName("Another failure of the lookup (a 503): nothing posted, a failure")
	void lookupFails() {
		server.expect(requestTo(LOOKUP)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
		ErpOperationResult result = connector.pushClosing(session());
		server.verify();
		assertFalse(result.isSuccess());
		assertTrue(result.getMessage().startsWith("parafendri: reading the page posClosings failed: HTTP 503"),
				result.getMessage());
	}

	@Test
	@DisplayName("No DEFAULT_LOCATION: a failure, nothing sent")
	void noLocation() {
		ErpOperationResult result = connector(() -> " ").pushClosing(session());
		server.verify();
		assertFalse(result.isSuccess());
		assertEquals("parafendri: the closing was not sent: DEFAULT_LOCATION is not configured", result.getMessage());
	}
}
