package com.digithink.zsretail.connector.parafendri.connector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.RestTemplate;

import com.digithink.zsretail.connector.parafendri.client.ParafendriRestClient;
import com.digithink.zsretail.connector.parafendri.config.ParafendriConfig;
import com.digithink.zsretail.connector.parafendri.config.ParafendriProperties;
import com.digithink.zsretail.erp.api.dto.ErpFailure;
import com.digithink.zsretail.erp.api.dto.ErpInvoiceResult;

/**
 * ParaFendri, step 7: requestInvoice against a mock server (no live POST). The sales order is looked up first in
 * shipAndInvoice by orderNo: invoiced already, its invoice answers (never made twice); else one POST { orderNo }
 * (shipAndInvoice-request.json), Business Central's invoice number and PDF (base64, decoded) in the result. The fiscal
 * registration and name cannot be sent: said in the message, one warning. A refusal answers Business Central's own error
 * text; a failed lookup posts nothing.
 */
class ParafendriInvoiceTest {

	static final String SHIP_AND_INVOICE = ParafendriTicketExportTest.COMPANY + "shipAndInvoice";
	static final String LOOKUP = SHIP_AND_INVOICE + "?$filter=orderNo%20eq%20'CV-000001'";
	static final String NONE = "{\"value\":[]}";
	/** 3.6.0, step 3 part 4a: the sales order read before the POST, with or without its invoice fields. */
	static final String ORDER = ParafendriTicketExportTest.SALES_ORDERS + "?$filter=number%20eq%20'CV-000001'";
	static final String ORDER_WITH_FIELDS = "{\"value\":[{\"number\":\"CV-000001\",\"ticketNo\":\"PV-GREMDA251031001\","
			+ "\"vatRegistrationNo\":\"1234567A/M/000\",\"billToName\":\"Société Test\"}]}";
	static final String ORDER_ID = "c0ffee00-0001-f111-9a06-00155d66bd01";
	/** 3.6.0, step 3 part 4b: the address of the PATCH of the order. */
	static final String ONE_ORDER = ParafendriTicketExportTest.SALES_ORDERS + "(" + ORDER_ID + ")";
	static final String ORDER_WITHOUT_FIELDS = "{\"value\":[{\"@odata.etag\":\"W/\\\"JzE5OzEyOzA7Jw==\\\"\",\"id\":\"" + ORDER_ID
			+ "\",\"number\":\"CV-000001\",\"ticketNo\":\"PV-GREMDA251031001\",\"vatRegistrationNo\":\"\","
			+ "\"billToName\":\"PASSAGER GREMDA\"}]}";
	/** The PDF of the sample answer (49 bytes). */
	static final String PDF = "%PDF-1.4\n%ZS Retail test invoice FV-000001\n%%EOF\n";

	private MockRestServiceServer server;
	private ParafendriConnector connector;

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

	private static String sample(String name) throws IOException {
		try (InputStream in = ParafendriInvoiceTest.class.getResourceAsStream("/parafendri/" + name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	@Test
	@DisplayName("Not invoiced yet: looked up (none), the order carries the fields, one POST { orderNo }; the number, the PDF")
	void posts() throws IOException {
		server.expect(requestTo(LOOKUP)).andExpect(method(HttpMethod.GET))
				.andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		server.expect(requestTo(ORDER)).andExpect(method(HttpMethod.GET))
				.andRespond(withSuccess(ORDER_WITH_FIELDS.getBytes(StandardCharsets.UTF_8), MediaType.APPLICATION_JSON));
		server.expect(requestTo(SHIP_AND_INVOICE)).andExpect(method(HttpMethod.POST))
				.andExpect(content().json(sample("shipAndInvoice-request.json"), true))
				.andRespond(withSuccess(sample("shipAndInvoice-answer.json"), MediaType.APPLICATION_JSON));
		ErpInvoiceResult result = connector.requestInvoice("CV-000001", "1234567A/M/000", "Société Test");
		server.verify();
		assertTrue(result.isSuccess(), result.getMessage());
		assertEquals("FV-000001", result.getInvoiceNo());
		assertEquals("FV-000001", result.getExternalReference());
		assertEquals(PDF, new String(result.getPdf(), StandardCharsets.UTF_8));
		assertEquals("parafendri: sales order CV-000001 shipped and invoiced as FV-000001", result.getMessage());
		assertEquals(Collections.emptyList(), result.getWarnings(), "the fields are on the order: nothing to warn");
		assertEquals(SHIP_AND_INVOICE, result.getUrl());
		assertEquals(Collections.singletonMap("orderNo", "CV-000001"), result.getActualRequestPayload());
		Map<?, ?> logged = (Map<?, ?>) result.getActualResponsePayload();
		assertEquals("FV-000001", logged.get("invoiceNo"));
		assertEquals("68 characters, not logged", logged.get("invoicePdfBase64"), "the PDF not in the log");
	}

	@Test
	@DisplayName("Step 3 part 4b: the order without the fields: PATCH salesOrders(id) with If-Match, read again, then shipAndInvoice")
	void orderUpdatedThenInvoiced() throws IOException {
		server.expect(requestTo(LOOKUP)).andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		server.expect(requestTo(ORDER)).andRespond(withSuccess(ORDER_WITHOUT_FIELDS, MediaType.APPLICATION_JSON));
		server.expect(requestTo(ONE_ORDER)).andExpect(method(HttpMethod.PATCH))
				.andExpect(header("If-Match", "W/\"JzE5OzEyOzA7Jw==\""))
				.andExpect(content().json("{\"vatRegistrationNo\":\"1234567A/M/000\",\"billToName\":\"Société Test\"}",
						true))
				.andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
		server.expect(requestTo(ORDER)).andRespond(withSuccess(ORDER_WITH_FIELDS.getBytes(StandardCharsets.UTF_8),
				MediaType.APPLICATION_JSON));
		server.expect(requestTo(SHIP_AND_INVOICE)).andExpect(method(HttpMethod.POST))
				.andRespond(withSuccess(sample("shipAndInvoice-answer.json"), MediaType.APPLICATION_JSON));
		ErpInvoiceResult result = connector.requestInvoice("CV-000001", "1234567A/M/000", "Société Test");
		server.verify();
		assertTrue(result.isSuccess(), result.getMessage());
		assertEquals("FV-000001", result.getInvoiceNo());
		assertTrue(result.getMessage().contains("its invoice name and matricule set on the order first: matricule"
				+ " 1234567A/M/000, name Société Test, before matricule none, name PASSAGER GREMDA"), result.getMessage());
	}

	@Test
	@DisplayName("Step 3 part 4b: no name asked: the PATCH carries the matricule alone")
	void patchMatriculeAlone() throws IOException {
		server.expect(requestTo(LOOKUP)).andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		server.expect(requestTo(ORDER)).andRespond(withSuccess(ORDER_WITHOUT_FIELDS, MediaType.APPLICATION_JSON));
		server.expect(requestTo(ONE_ORDER)).andExpect(method(HttpMethod.PATCH))
				.andExpect(content().json("{\"vatRegistrationNo\":\"1234567A/M/000\"}", true))
				.andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
		server.expect(requestTo(ORDER)).andRespond(withSuccess(ORDER_WITH_FIELDS.getBytes(StandardCharsets.UTF_8),
				MediaType.APPLICATION_JSON));
		server.expect(requestTo(SHIP_AND_INVOICE)).andRespond(withSuccess(sample("shipAndInvoice-answer.json"),
				MediaType.APPLICATION_JSON));
		assertTrue(connector.requestInvoice("CV-000001", "1234567A/M/000", null).isSuccess());
		server.verify();
	}

	@Test
	@DisplayName("Step 3 part 4b: BC refuses the modification: REFUSED with its text, no shipAndInvoice")
	void patchRefused() {
		server.expect(requestTo(LOOKUP)).andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		server.expect(requestTo(ORDER)).andRespond(withSuccess(ORDER_WITHOUT_FIELDS, MediaType.APPLICATION_JSON));
		server.expect(requestTo(ONE_ORDER)).andExpect(method(HttpMethod.PATCH))
				.andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
						.body(("{\"error\":{\"code\":\"Internal_ServerError\",\"message\":\"La commande CV-000001 est"
								+ " déjà facturée.\"}}").getBytes(StandardCharsets.UTF_8)));
		ErpInvoiceResult result = connector.requestInvoice("CV-000001", "1234567A/M/000", "Société Test");
		server.verify(); // no POST
		assertFalse(result.isSuccess());
		assertEquals(ErpFailure.REFUSED, result.getFailure());
		assertTrue(result.getMessage().endsWith("La commande CV-000001 est déjà facturée."), result.getMessage());
	}

	@Test
	@DisplayName("Step 3 part 4b: the modification not reachable, no answer, or 412: NOT_REACHABLE (QUEUED), no shipAndInvoice")
	void patchNotReachable() {
		ResponseCreator[] failures = { request -> {
			throw new java.net.ConnectException("Connection refused: connect");
		}, request -> {
			throw new java.net.SocketTimeoutException("Read timed out");
		}, withStatus(HttpStatus.PRECONDITION_FAILED).contentType(MediaType.APPLICATION_JSON)
				.body("{\"error\":{\"code\":\"Request_EntityChanged\",\"message\":\"Another user has modified the record\"}}") };
		for (ResponseCreator failure : failures) {
			server.reset();
			server.expect(requestTo(LOOKUP)).andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
			server.expect(requestTo(ORDER)).andRespond(withSuccess(ORDER_WITHOUT_FIELDS, MediaType.APPLICATION_JSON));
			server.expect(requestTo(ONE_ORDER)).andExpect(method(HttpMethod.PATCH)).andRespond(failure);
			ErpInvoiceResult result = connector.requestInvoice("CV-000001", "1234567A/M/000", null);
			server.verify();
			assertFalse(result.isSuccess());
			assertEquals(ErpFailure.NOT_REACHABLE, result.getFailure(), result.getMessage());
		}
	}

	@Test
	@DisplayName("Step 3 part 4b: BC did not keep the values (read again): REFUSED; the order not found: REFUSED")
	void notKeptOrNotFound() {
		server.expect(requestTo(LOOKUP)).andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		server.expect(requestTo(ORDER)).andRespond(withSuccess(ORDER_WITHOUT_FIELDS, MediaType.APPLICATION_JSON));
		server.expect(requestTo(ONE_ORDER)).andExpect(method(HttpMethod.PATCH))
				.andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
		server.expect(requestTo(ORDER)).andRespond(withSuccess(ORDER_WITHOUT_FIELDS, MediaType.APPLICATION_JSON));
		ErpInvoiceResult notKept = connector.requestInvoice("CV-000001", "1234567A/M/000", null);
		server.verify();
		assertEquals(ErpFailure.REFUSED, notKept.getFailure());
		assertEquals("parafendri: not invoiced: Business Central did not keep the invoice name and matricule on sales"
				+ " order CV-000001 (now matricule none, name PASSAGER GREMDA)", notKept.getMessage());

		server.reset();
		server.expect(requestTo(LOOKUP)).andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		server.expect(requestTo(ORDER)).andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		ErpInvoiceResult missing = connector.requestInvoice("CV-000001", "1234567A/M/000", null);
		server.verify();
		assertEquals("parafendri: sales order CV-000001 was not found in Business Central (already invoiced there, or"
				+ " deleted): its invoice cannot be asked or read through the API",
				missing.getMessage());
	}

	@Test
	@DisplayName("Invoiced already (an earlier run whose answer was lost): its invoice answers, nothing posted")
	void alreadyInvoiced() throws IOException {
		server.expect(requestTo(LOOKUP))
				.andRespond(withSuccess("{\"value\":[" + sample("shipAndInvoice-answer.json") + "]}",
						MediaType.APPLICATION_JSON));
		ErpInvoiceResult result = connector.requestInvoice("CV-000001", "1234567A/M/000", null);
		server.verify();
		assertTrue(result.isSuccess());
		assertEquals("FV-000001", result.getInvoiceNo());
		assertEquals(PDF, new String(result.getPdf(), StandardCharsets.UTF_8));
		assertEquals("parafendri: sales order CV-000001 is already invoiced in Business Central as FV-000001: not asked"
				+ " again", result.getMessage());
		assertTrue(result.getWarnings().isEmpty(), "nothing sent, nothing to warn");
	}

	@Test
	@DisplayName("Business Central refuses the POST: a failure with its status and its own error text, no invoice")
	void refused() {
		server.expect(requestTo(LOOKUP)).andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		server.expect(requestTo(ORDER)).andRespond(withSuccess(ORDER_WITH_FIELDS, MediaType.APPLICATION_JSON));
		server.expect(requestTo(SHIP_AND_INVOICE)).andExpect(method(HttpMethod.POST))
				.andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
						.body("{\"error\":{\"code\":\"Application_DialogException\",\"message\":\"There is nothing to"
								+ " post.\"}}"));
		ErpInvoiceResult result = connector.requestInvoice("CV-000001", "1234567A/M/000", null);
		server.verify();
		assertFalse(result.isSuccess());
		assertNull(result.getInvoiceNo());
		assertNull(result.getPdf());
		assertTrue(result.getMessage().startsWith("parafendri: asking the invoice of sales order CV-000001 from"
				+ " shipAndInvoice failed: HTTP 400 "), result.getMessage());
		assertTrue(result.getMessage().endsWith(": Application_DialogException: There is nothing to post."),
				result.getMessage());
		assertTrue(result.getWarnings().isEmpty());
	}

	@Test
	@DisplayName("The lookup fails (503): nothing posted, a failure")
	void lookupFails() {
		server.expect(requestTo(LOOKUP)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
		ErpInvoiceResult result = connector.requestInvoice("CV-000001", "1234567A/M/000", null);
		server.verify();
		assertFalse(result.isSuccess());
		assertTrue(result.getMessage().startsWith("parafendri: reading the page shipAndInvoice failed: HTTP 503"),
				result.getMessage());
	}

	@Test
	@DisplayName("An answer without a PDF: the invoice number kept, said in the message; no fiscal field given, no warning")
	void noPdf() throws IOException {
		server.expect(requestTo(LOOKUP)).andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		server.expect(requestTo(SHIP_AND_INVOICE)).andRespond(withSuccess(sample("shipAndInvoice-answer.json")
				.replaceAll("\"invoicePdfBase64\": \"[^\"]*\"", "\"invoicePdfBase64\": \"\""), MediaType.APPLICATION_JSON));
		ErpInvoiceResult result = connector.requestInvoice("CV-000001", null, null);
		server.verify();
		assertTrue(result.isSuccess());
		assertEquals("FV-000001", result.getInvoiceNo());
		assertNull(result.getPdf());
		assertEquals("parafendri: sales order CV-000001 shipped and invoiced as FV-000001; no PDF in the answer",
				result.getMessage());
		assertTrue(result.getWarnings().isEmpty());
	}

	@Test
	@DisplayName("An answer without an invoice number: a failure; no sales order number: nothing sent")
	void noNumbers() {
		server.expect(requestTo(LOOKUP)).andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		server.expect(requestTo(SHIP_AND_INVOICE)).andRespond(withSuccess("{\"orderNo\":\"CV-000001\"}",
				MediaType.APPLICATION_JSON));
		ErpInvoiceResult result = connector.requestInvoice("CV-000001", null, null);
		assertFalse(result.isSuccess());
		assertEquals("parafendri: Business Central answered the invoice of sales order CV-000001 without an invoice"
				+ " number", result.getMessage());
		ErpInvoiceResult none = connector.requestInvoice(" ", "1234567A/M/000", null);
		server.verify();
		assertFalse(none.isSuccess());
		assertEquals("parafendri: no invoice asked: the ticket has no sales order number", none.getMessage());
	}
}
