package com.digithink.zsretail.core.erp.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import com.digithink.zsretail.core.erp.enumeration.ErpCommunicationStatus;
import com.digithink.zsretail.core.erp.enumeration.ErpSyncOperation;
import com.digithink.zsretail.core.erp.model.ErpCommunication;
import com.digithink.zsretail.core.erp.repository.ErpCommunicationRepository;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.erp.api.ErpCallRecorder;
import com.digithink.zsretail.erp.api.ErpCallTrace;
import com.digithink.zsretail.erp.api.ErpConnector;
import com.digithink.zsretail.erp.api.ErpHttpCall;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.erp.api.dto.ErpTicketDTO;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.6.0: the communications log, one row per HTTP call. ErpCallRecorder (erp-api, on every connector's RestTemplates)
 * records the calls of a trace; ErpSynchronizationManager writes them, the last one with the operation's outcome.
 */
class ErpCallTraceTest {

	private static final String ERP = "http://erp.test/api";

	private RestTemplate template;
	private MockRestServiceServer server;
	private final List<ErpCommunication> rows = new ArrayList<>();
	private ErpCommunicationService communications;

	@BeforeEach
	void setUp() {
		template = new RestTemplate();
		template.getInterceptors().add(new ErpCallRecorder());
		server = MockRestServiceServer.bindTo(template).build();
		ErpCommunicationRepository repository = mock(ErpCommunicationRepository.class);
		when(repository.save(any())).thenAnswer(call -> {
			rows.add(call.getArgument(0));
			return call.getArgument(0);
		});
		GeneralSetupService setup = mock(GeneralSetupService.class);
		when(setup.findValueByCode(ErpCommunicationService.GENERAL_SETUP_TRACKING_KEY)).thenReturn("ALL");
		communications = new ErpCommunicationService(repository, setup, new ObjectMapper());
	}

	@AfterEach
	void noTraceLeft() {
		assertTrue(!ErpCallTrace.active(), "a trace was left on the thread");
	}

	@Test
	@DisplayName("Outside a trace the recorder only passes the call on")
	void outsideATrace() {
		server.expect(requestTo(ERP + "/items")).andRespond(withSuccess("[1]", MediaType.APPLICATION_JSON));
		assertEquals("[1]", template.getForObject(ERP + "/items", String.class));
		server.verify();
		assertEquals(0, ErpCallTrace.stop(ErpCallTrace.start()).size());
	}

	@Test
	@DisplayName("Inside a trace: method, url, status, bodies; the caller still reads the answer, an error's body too")
	void callsRecorded() {
		server.expect(requestTo(ERP + "/orders?$filter=number%20eq%20'A'")).andExpect(method(HttpMethod.GET))
				.andRespond(withSuccess("{\"value\":[]}", MediaType.APPLICATION_JSON));
		server.expect(requestTo(ERP + "/orders")).andExpect(method(HttpMethod.POST))
				.andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
						.body("{\"error\":{\"message\":\"refusé\"}}"));
		List<ErpHttpCall> outer = ErpCallTrace.start();
		List<ErpHttpCall> calls;
		try {
			assertEquals("{\"value\":[]}", template.getForObject(ERP + "/orders?$filter=number eq 'A'", String.class));
			HttpClientErrorException refused = assertThrows(HttpClientErrorException.class,
					() -> template.postForObject(ERP + "/orders", json("{\"ticketNo\":\"T1\"}"), String.class));
			assertEquals("{\"error\":{\"message\":\"refusé\"}}", refused.getResponseBodyAsString());
		} finally {
			calls = ErpCallTrace.stop(outer);
		}
		server.verify();
		assertEquals(2, calls.size());
		ErpHttpCall lookup = calls.get(0);
		assertEquals("GET", lookup.getMethod());
		assertEquals(ERP + "/orders?$filter=number%20eq%20'A'", lookup.getUrl());
		assertEquals(200, lookup.getStatus());
		assertNull(lookup.getRequestBody());
		assertEquals("{\"value\":[]}", lookup.getResponseBody());
		ErpHttpCall post = calls.get(1);
		assertEquals("POST", post.getMethod());
		assertEquals(400, post.getStatus());
		assertEquals("{\"ticketNo\":\"T1\"}", post.getRequestBody());
		assertEquals("{\"error\":{\"message\":\"refusé\"}}", post.getResponseBody());
		assertNull(post.getError());
	}

	@Test
	@DisplayName("No answer: no status, the exception kept; a long body cut, a binary one described")
	void noAnswerLongAndBinary() {
		StringBuilder longBody = new StringBuilder("\"");
		for (int i = 0; i < ErpCallRecorder.MAX_BODY_CHARS + 10; i++) {
			longBody.append('x');
		}
		longBody.append('"');
		server.expect(requestTo(ERP + "/down")).andRespond(request -> {
			throw new SocketTimeoutException("Read timed out");
		});
		server.expect(requestTo(ERP + "/long")).andRespond(withSuccess(longBody.toString(), MediaType.APPLICATION_JSON));
		server.expect(requestTo(ERP + "/pdf")).andRespond(withSuccess(new byte[] { 1, 2, 3 }, MediaType.APPLICATION_PDF));
		List<ErpHttpCall> outer = ErpCallTrace.start();
		List<ErpHttpCall> calls;
		try {
			assertThrows(ResourceAccessException.class, () -> template.getForObject(ERP + "/down", String.class));
			assertEquals(longBody.toString(), template.getForObject(ERP + "/long", String.class));
			assertEquals(3, template.getForObject(ERP + "/pdf", byte[].class).length);
		} finally {
			calls = ErpCallTrace.stop(outer);
		}
		assertNull(calls.get(0).getStatus());
		assertEquals("SocketTimeoutException: Read timed out", calls.get(0).getError());
		assertEquals(longBody.substring(0, ErpCallRecorder.MAX_BODY_CHARS) + "… [cut: " + longBody.length()
				+ " characters in all]", calls.get(1).getResponseBody());
		assertEquals("<3 bytes, application/pdf>", calls.get(2).getResponseBody());
	}

	@Test
	@DisplayName("A trace inside another takes its own calls; the outer one gets the others")
	void nestedTraces() {
		server.expect(requestTo(ERP + "/a")).andRespond(withSuccess("1", MediaType.TEXT_PLAIN));
		server.expect(requestTo(ERP + "/b")).andRespond(withSuccess("2", MediaType.TEXT_PLAIN));
		List<ErpHttpCall> job = ErpCallTrace.start();
		template.getForObject(ERP + "/a", String.class);
		List<ErpHttpCall> operation = ErpCallTrace.start();
		template.getForObject(ERP + "/b", String.class);
		List<ErpHttpCall> inner = ErpCallTrace.stop(operation);
		List<ErpHttpCall> outer = ErpCallTrace.stop(job);
		assertEquals(ERP + "/b", inner.get(0).getUrl());
		assertEquals(1, outer.size());
		assertEquals(ERP + "/a", outer.get(0).getUrl());
	}

	@Test
	@DisplayName("The manager: one row per call, the last one with the operation's outcome and message")
	void oneRowPerCall() {
		server.expect(requestTo(ERP + "/orders")).andExpect(method(HttpMethod.GET))
				.andRespond(withSuccess("{\"value\":[]}", MediaType.APPLICATION_JSON));
		server.expect(requestTo(ERP + "/orders")).andExpect(method(HttpMethod.POST))
				.andRespond(withSuccess("{\"number\":\"SO1\"}", MediaType.APPLICATION_JSON));
		ErpConnector connector = mock(ErpConnector.class);
		when(connector.pushTicket(any())).thenAnswer(call -> {
			template.getForObject(ERP + "/orders", String.class);
			template.postForObject(ERP + "/orders", json("{\"ticketNo\":\"T1\"}"), String.class);
			ErpOperationResult kept = ErpOperationResult.failure("parafendri: BC did not keep it");
			return kept;
		});
		new ErpSynchronizationManager(connector, communications).pushTicket(new ErpTicketDTO());
		server.verify();
		assertEquals(2, rows.size());
		ErpCommunication lookup = rows.get(0);
		assertEquals(ErpSyncOperation.EXPORT_TICKET, lookup.getOperation());
		assertEquals("GET", lookup.getHttpMethod());
		assertEquals(200, lookup.getHttpStatus());
		assertEquals(ErpCommunicationStatus.SUCCESS, lookup.getStatus());
		assertNull(lookup.getErrorMessage());
		assertEquals("{\"value\":[]}", lookup.getResponsePayload());
		ErpCommunication post = rows.get(1);
		assertEquals("POST", post.getHttpMethod());
		assertEquals(200, post.getHttpStatus());
		assertEquals("{\"ticketNo\":\"T1\"}", post.getRequestPayload());
		assertEquals(ErpCommunicationStatus.ERROR, post.getStatus(), "the operation failed after answers in 2xx");
		assertEquals("parafendri: BC did not keep it", post.getErrorMessage());
		assertTrue(post.getDurationMs() >= 0);
	}

	@Test
	@DisplayName("The manager: an operation that made no call keeps its one row of before (no method, no status)")
	void noCallOneRow() {
		ErpConnector connector = mock(ErpConnector.class);
		when(connector.pushTicket(any())).thenReturn(ErpOperationResult.failure("parafendri: no location"));
		new ErpSynchronizationManager(connector, communications).pushTicket(new ErpTicketDTO());
		assertEquals(1, rows.size());
		assertNull(rows.get(0).getHttpMethod());
		assertNull(rows.get(0).getHttpStatus());
		assertEquals("parafendri: no location", rows.get(0).getErrorMessage());
	}

	@Test
	@DisplayName("The tracking level applies to each row: ERRORS_ONLY keeps the failed call and the failed outcome")
	void trackingLevelPerRow() {
		GeneralSetupService setup = mock(GeneralSetupService.class);
		when(setup.findValueByCode(ErpCommunicationService.GENERAL_SETUP_TRACKING_KEY)).thenReturn("ERRORS_ONLY");
		ErpCommunicationRepository repository = mock(ErpCommunicationRepository.class);
		when(repository.save(any())).thenAnswer(call -> {
			rows.add(call.getArgument(0));
			return call.getArgument(0);
		});
		ErpCommunicationService errorsOnly = new ErpCommunicationService(repository, setup, new ObjectMapper());
		List<ErpHttpCall> calls = new ArrayList<>();
		calls.add(new ErpHttpCall("GET", ERP + "/a", 200, java.time.LocalDateTime.now(), 5, null, "{}", null));
		calls.add(new ErpHttpCall("GET", ERP + "/b", 400, java.time.LocalDateTime.now(), 5, null, "{}", null));
		calls.add(new ErpHttpCall("POST", ERP + "/c", 400, java.time.LocalDateTime.now(), 5, "{}", "{}", null));
		errorsOnly.logCalls(ErpSyncOperation.EXPORT_SESSION, calls, ErpCommunicationStatus.SUCCESS, "already received");
		assertEquals(1, rows.size(), "the lookup refused is kept; the success on an accepted 400 is not an error");
		assertEquals(ERP + "/b", rows.get(0).getUrl());
	}

	@Test
	@DisplayName("3.6.0, stock in all locations: a read that succeeds writes no row; a read that fails writes its call as"
			+ " READ_LOCATION_STOCK, ERROR, and throws")
	void locationStockErrorsOnly() {
		server.expect(requestTo(ERP + "/stockLevels")).andRespond(withSuccess("{\"value\":[]}", MediaType.APPLICATION_JSON));
		server.expect(requestTo(ERP + "/stockLevels")).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE)
				.contentType(MediaType.APPLICATION_JSON).body("{\"error\":{\"message\":\"down\"}}"));
		ErpConnector connector = mock(ErpConnector.class);
		when(connector.fetchLocationStock(any())).thenAnswer(call -> {
			template.getForObject(ERP + "/stockLevels", String.class);
			return new ArrayList<>();
		});
		ErpSynchronizationManager manager = new ErpSynchronizationManager(connector, communications);
		assertTrue(manager.readLocationStock("ITM001").isEmpty());
		assertEquals(0, rows.size(), "a success writes nothing");
		assertThrows(org.springframework.web.client.HttpServerErrorException.class,
				() -> manager.readLocationStock("ITM001"));
		server.verify();
		assertEquals(1, rows.size());
		assertEquals(ErpSyncOperation.READ_LOCATION_STOCK, rows.get(0).getOperation());
		assertEquals(ErpCommunicationStatus.ERROR, rows.get(0).getStatus());
		assertEquals(503, rows.get(0).getHttpStatus());
	}

	private static HttpEntity<String> json(String body) {
		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(MediaType.APPLICATION_JSON);
		return new HttpEntity<>(body, headers);
	}
}
