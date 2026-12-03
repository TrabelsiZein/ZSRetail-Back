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
import java.math.BigDecimal;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.time.LocalDate;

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
import com.digithink.zsretail.erp.api.ErpQuickCalls;
import com.digithink.zsretail.erp.api.dto.ErpFailure;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.erp.api.dto.ErpTransferReceiptResult;

/**
 * 3.6.0, Réception transfert, step C2: the two writes against mock servers (no live call; API "Ordres de transfert"
 * v1.0, § 5 and § 6). A line's quantity to receive: PATCH transferOrders(id)/transferOrderLines(lineId) with If-Match: *
 * and { qtyToReceive }; refused before sending for a missing or negative quantity or ids that are not GUIDs. The
 * receipt: POST receiveTransfer { transferOrderNo, postingDate }, its receipt number and completelyReceived; through the
 * receipt's RestTemplate whoever calls. Every failure says why: refused (Business Central's French text), not reached
 * (nothing sent) or no answer (it may be done).
 */
class ParafendriTransferReceiveTest {

	static final String COMPANY = ParafendriTicketExportTest.COMPANY;
	static final String TRANSFER_ID = "5b2c0a11-0001-f111-9a06-00155d66bd01";
	static final String LINE_ID = "9e41aa03-0001-f111-9a06-00155d66bd01";
	static final String LINE = COMPANY + "transferOrders(" + TRANSFER_ID + ")/transferOrderLines(" + LINE_ID + ")";
	static final String RECEIVE = COMPANY + "receiveTransfer";
	static final LocalDate TODAY = LocalDate.of(2026, 12, 3);

	private MockRestServiceServer jobServer;
	private MockRestServiceServer quickServer;
	private MockRestServiceServer receiptServer;
	private ParafendriConnector connector;

	@BeforeEach
	void setUp() {
		ParafendriProperties properties = new ParafendriProperties();
		properties.setBaseUrl("http://bc.test:7048/BC280");
		properties.setCompanyId(ParafendriConnectorTest.COMPANY_ID);
		properties.setUsername("user");
		properties.setPassword("secret");
		RestTemplate job = ParafendriConfig.restTemplate(properties);
		RestTemplate quick = ParafendriConfig.restTemplate(properties, ParafendriConfig.QUICK_CONNECT_SECONDS,
				ParafendriConfig.QUICK_READ_SECONDS);
		RestTemplate receipt = ParafendriConfig.restTemplate(properties, ParafendriConfig.QUICK_CONNECT_SECONDS,
				ParafendriConfig.RECEIPT_READ_SECONDS);
		jobServer = MockRestServiceServer.bindTo(job).build();
		quickServer = MockRestServiceServer.bindTo(quick).build();
		receiptServer = MockRestServiceServer.bindTo(receipt).build();
		connector = new ParafendriConnector(new ParafendriRestClient(job, quick, receipt, properties),
				ParafendriConnectorTest.location(() -> "PV-GREMDA"));
	}

	private static ResponseCreator throwing(IOException e) {
		return request -> {
			throw e;
		};
	}

	private static String badRequest(String message) {
		return "{\"error\":{\"code\":\"Internal_ServerError\",\"message\":\"" + message + "\"}}";
	}

	private void verifyAll() {
		jobServer.verify();
		quickServer.verify();
		receiptServer.verify();
	}

	// ─── PATCH transferOrderLines ────────────

	@Test
	@DisplayName("A line's quantity: PATCH transferOrders(id)/transferOrderLines(lineId), If-Match *, { qtyToReceive: 7 };"
			+ " success, the line id as the external reference")
	void patchLine() {
		jobServer.expect(requestTo(LINE)).andExpect(method(HttpMethod.PATCH)).andExpect(header("If-Match", "*"))
				.andExpect(content().json("{\"qtyToReceive\":7}", true))
				.andRespond(withSuccess("{\"id\":\"" + LINE_ID + "\",\"qtyToReceive\":7}", MediaType.APPLICATION_JSON));
		ErpOperationResult result = connector.setTransferLineQuantityToReceive(TRANSFER_ID, LINE_ID, new BigDecimal("7"));
		verifyAll();
		assertTrue(result.isSuccess(), result.getMessage());
		assertEquals(LINE_ID, result.getExternalReference());
		assertEquals(LINE, result.getUrl());
		assertNull(result.getFailure());
	}

	@Test
	@DisplayName("A line's quantity 0 (not received now) and a decimal quantity are sent as numbers")
	void patchZeroAndDecimal() {
		jobServer.expect(requestTo(LINE)).andExpect(content().json("{\"qtyToReceive\":0}", true))
				.andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
		jobServer.expect(requestTo(LINE)).andExpect(content().json("{\"qtyToReceive\":2.5}", true))
				.andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
		assertTrue(connector.setTransferLineQuantityToReceive(TRANSFER_ID, LINE_ID, BigDecimal.ZERO).isSuccess());
		assertTrue(connector.setTransferLineQuantityToReceive(TRANSFER_ID, LINE_ID, new BigDecimal("2.5")).isSuccess());
		verifyAll();
	}

	@Test
	@DisplayName("A line's quantity missing or below 0, or ids that are not GUIDs: refused, nothing sent")
	void patchRefusedBeforeSending() {
		ErpOperationResult negative = connector.setTransferLineQuantityToReceive(TRANSFER_ID, LINE_ID,
				new BigDecimal("-1"));
		assertFalse(negative.isSuccess());
		assertEquals(ErpFailure.REFUSED, negative.getFailure());
		assertTrue(negative.getMessage().endsWith("the quantity -1 is below 0; nothing was sent"), negative.getMessage());
		ErpOperationResult missing = connector.setTransferLineQuantityToReceive(TRANSFER_ID, LINE_ID, null);
		assertEquals(ErpFailure.REFUSED, missing.getFailure());
		assertTrue(missing.getMessage().contains("the quantity is missing"), missing.getMessage());
		ErpOperationResult notGuid = connector.setTransferLineQuantityToReceive("TO-000123", LINE_ID, BigDecimal.ONE);
		assertEquals(ErpFailure.REFUSED, notGuid.getFailure());
		assertTrue(notGuid.getMessage().contains("is not a Business Central id; nothing was sent"), notGuid.getMessage());
		ErpOperationResult noIds = connector.setTransferLineQuantityToReceive(null, null, BigDecimal.ONE);
		assertEquals(ErpFailure.REFUSED, noIds.getFailure());
		verifyAll();
	}

	@Test
	@DisplayName("A line's quantity refused by Business Central (above the quantity in transit): REFUSED, its French text")
	void patchRefusedByBc() {
		jobServer.expect(requestTo(LINE)).andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(
				MediaType.APPLICATION_JSON).body(badRequest("La quantité à recevoir ne peut pas dépasser 2.")));
		ErpOperationResult result = connector.setTransferLineQuantityToReceive(TRANSFER_ID, LINE_ID, BigDecimal.TEN);
		verifyAll();
		assertFalse(result.isSuccess());
		assertEquals(ErpFailure.REFUSED, result.getFailure());
		assertTrue(result.getMessage().endsWith(
				"HTTP 400 Bad Request: Internal_ServerError: La quantité à recevoir ne peut pas dépasser 2."),
				result.getMessage());
	}

	@Test
	@DisplayName("A line's quantity: no connection NOT_REACHABLE, no answer NO_ANSWER; inside ErpQuickCalls the quick"
			+ " RestTemplate")
	void patchNoAnswer() {
		quickServer.expect(requestTo(LINE)).andRespond(throwing(new ConnectException("Connection refused: connect")));
		quickServer.expect(requestTo(LINE)).andRespond(throwing(new SocketTimeoutException("Read timed out")));
		ErpOperationResult notReached = ErpQuickCalls
				.run(() -> connector.setTransferLineQuantityToReceive(TRANSFER_ID, LINE_ID, BigDecimal.ONE));
		ErpOperationResult noAnswer = ErpQuickCalls
				.run(() -> connector.setTransferLineQuantityToReceive(TRANSFER_ID, LINE_ID, BigDecimal.ONE));
		verifyAll();
		assertEquals(ErpFailure.NOT_REACHABLE, notReached.getFailure());
		assertEquals(ErpFailure.NO_ANSWER, noAnswer.getFailure());
		assertTrue(noAnswer.getMessage().contains("no answer or timeout"), noAnswer.getMessage());
	}

	// ─── POST receiveTransfer ────────────

	@Test
	@DisplayName("The receipt: POST receiveTransfer { transferOrderNo, postingDate }; the receipt number and"
			+ " completelyReceived; through the receipt's RestTemplate")
	void receive() throws IOException {
		receiptServer.expect(requestTo(RECEIVE)).andExpect(method(HttpMethod.POST))
				.andExpect(content().json("{\"transferOrderNo\":\"TO-000123\",\"postingDate\":\"2026-12-03\"}", true))
				.andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON)
						.body(ParafendriClosingExportTest.sample("receiveTransfer-answer.json")));
		ErpTransferReceiptResult result = connector.receiveTransfer(" TO-000123 ", TODAY);
		verifyAll();
		assertTrue(result.isSuccess(), result.getMessage());
		assertEquals("PTR-000045", result.getReceiptNo());
		assertEquals("PTR-000045", result.getExternalReference());
		assertEquals(Boolean.TRUE, result.getCompletelyReceived());
		assertEquals("TO-000123", result.getTransferOrderNo());
		assertEquals(TODAY, result.getPostingDate());
		assertEquals(RECEIVE, result.getUrl());
		assertEquals("parafendri: transfer TO-000123 received in Business Central as PTR-000045, completely",
				result.getMessage());
	}

	@Test
	@DisplayName("The receipt, some still in transit: completelyReceived false; inside ErpQuickCalls still the receipt's"
			+ " RestTemplate; no date: none sent")
	void receivePartly() {
		receiptServer.expect(requestTo(RECEIVE)).andExpect(content().json("{\"transferOrderNo\":\"TO-000123\"}", true))
				.andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON)
						.body("{\"transferOrderNo\":\"TO-000123\",\"receiptNo\":\"PTR-000046\",\"completelyReceived\":false}"));
		ErpTransferReceiptResult result = ErpQuickCalls.run(() -> connector.receiveTransfer("TO-000123", null));
		verifyAll();
		assertTrue(result.isSuccess());
		assertEquals(Boolean.FALSE, result.getCompletelyReceived());
		assertTrue(result.getMessage().endsWith(", some still in transit"), result.getMessage());
	}

	@Test
	@DisplayName("The receipt refused by Business Central (400 « n'existe pas »): REFUSED with its French text")
	void receiveRefused() {
		receiptServer.expect(requestTo(RECEIVE)).andRespond(withStatus(HttpStatus.BAD_REQUEST)
				.contentType(MediaType.APPLICATION_JSON)
				.body(badRequest("L'ordre de transfert TO-000123 n'existe pas (déjà reçu complètement ?).")));
		ErpTransferReceiptResult result = connector.receiveTransfer("TO-000123", TODAY);
		verifyAll();
		assertFalse(result.isSuccess());
		assertEquals(ErpFailure.REFUSED, result.getFailure());
		assertNull(result.getReceiptNo());
		assertTrue(result.getMessage().endsWith("n'existe pas (déjà reçu complètement ?)."), result.getMessage());
		assertTrue(String.valueOf(result.getActualResponsePayload()).contains("déjà reçu"));
	}

	@Test
	@DisplayName("The receipt: no connection NOT_REACHABLE (nothing sent); no answer after sending NO_ANSWER (it may be"
			+ " received)")
	void receiveNoAnswer() {
		receiptServer.expect(requestTo(RECEIVE)).andRespond(throwing(new ConnectException("Connection refused: connect")));
		receiptServer.expect(requestTo(RECEIVE)).andRespond(throwing(new SocketTimeoutException("Read timed out")));
		ErpTransferReceiptResult notReached = connector.receiveTransfer("TO-000123", TODAY);
		ErpTransferReceiptResult noAnswer = connector.receiveTransfer("TO-000123", TODAY);
		verifyAll();
		assertEquals(ErpFailure.NOT_REACHABLE, notReached.getFailure());
		assertEquals(ErpFailure.NO_ANSWER, noAnswer.getFailure());
		assertTrue(noAnswer.getMessage().endsWith("the transfer is read again before anything else"),
				noAnswer.getMessage());
	}

	@Test
	@DisplayName("The receipt answered without a receipt number: NO_ANSWER (it may be received), never a success")
	void receiveWithoutNumber() {
		receiptServer.expect(requestTo(RECEIVE)).andRespond(withStatus(HttpStatus.CREATED)
				.contentType(MediaType.APPLICATION_JSON).body("{\"transferOrderNo\":\"TO-000123\",\"receiptNo\":\"\"}"));
		ErpTransferReceiptResult result = connector.receiveTransfer("TO-000123", TODAY);
		verifyAll();
		assertFalse(result.isSuccess());
		assertEquals(ErpFailure.NO_ANSWER, result.getFailure());
	}

	@Test
	@DisplayName("The receipt without a number: refused, nothing sent")
	void receiveNoNumber() {
		ErpTransferReceiptResult result = connector.receiveTransfer("  ", TODAY);
		verifyAll();
		assertFalse(result.isSuccess());
		assertEquals(ErpFailure.REFUSED, result.getFailure());
		assertEquals("parafendri: no transfer received: its number is missing; nothing was sent", result.getMessage());
	}

	@Test
	@DisplayName("The receipt's timeouts: 5 s to connect, 120 s to answer")
	void receiptTimeouts() {
		assertEquals(5, ParafendriConfig.QUICK_CONNECT_SECONDS);
		assertEquals(120, ParafendriConfig.RECEIPT_READ_SECONDS);
	}
}
