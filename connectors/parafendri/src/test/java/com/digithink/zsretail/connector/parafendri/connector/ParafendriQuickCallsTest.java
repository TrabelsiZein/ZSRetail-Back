package com.digithink.zsretail.connector.parafendri.connector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.ConnectException;
import java.net.SocketTimeoutException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import com.digithink.zsretail.connector.parafendri.ParafendriTickets;
import com.digithink.zsretail.connector.parafendri.client.ParafendriReadException;
import com.digithink.zsretail.connector.parafendri.client.ParafendriRestClient;
import com.digithink.zsretail.connector.parafendri.config.ParafendriConfig;
import com.digithink.zsretail.connector.parafendri.config.ParafendriProperties;
import com.digithink.zsretail.erp.api.ErpQuickCalls;
import com.digithink.zsretail.erp.api.dto.ErpFailure;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;

/**
 * 3.6.0, ParaFendri step 3: the calls inside ErpQuickCalls.run go through the quick RestTemplate (5 s / 30 s), the
 * others through the job's; a failed POST says why: the ERP not reached (the connection failed: nothing sent), no
 * answer after sending (a read timeout: it may be done), or refused (an HTTP answer); a read (GET) that got no answer is
 * "not reached" (nothing was sent).
 */
class ParafendriQuickCallsTest {

	private MockRestServiceServer jobServer;
	private MockRestServiceServer quickServer;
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
		jobServer = MockRestServiceServer.bindTo(job).build();
		quickServer = MockRestServiceServer.bindTo(quick).build();
		connector = new ParafendriConnector(new ParafendriRestClient(job, quick, properties),
				ParafendriConnectorTest.location(() -> "PV-GREMDA"));
	}

	private static ResponseCreator throwing(java.io.IOException e) {
		return request -> {
			throw e;
		};
	}

	@Test
	@DisplayName("Inside ErpQuickCalls.run: the quick RestTemplate; outside: the job's")
	void quickTemplateChosen() {
		quickServer.expect(requestTo(ParafendriTicketExportTest.LOOKUP))
				.andRespond(withSuccess("{\"value\":[{\"number\":\"CV-1\",\"ticketNo\":\"" + ParafendriTickets.TICKET_NO
						+ "\"}]}", MediaType.APPLICATION_JSON));
		assertEquals("CV-1", ErpQuickCalls.run(() -> connector.pushTicket(ParafendriTickets.ticket())).getExternalReference());
		quickServer.verify();
		jobServer.expect(requestTo(ParafendriTicketExportTest.LOOKUP))
				.andRespond(withSuccess("{\"value\":[{\"number\":\"CV-2\",\"ticketNo\":\"" + ParafendriTickets.TICKET_NO
						+ "\"}]}", MediaType.APPLICATION_JSON));
		assertEquals("CV-2", connector.pushTicket(ParafendriTickets.ticket()).getExternalReference());
		jobServer.verify();
	}

	private void upToThePost() {
		jobServer.expect(requestTo(ParafendriTicketExportTest.LOOKUP))
				.andRespond(withSuccess(ParafendriTicketExportTest.NONE, MediaType.APPLICATION_JSON));
		jobServer.expect(requestTo(ParafendriTicketExportTest.CUSTOMER))
				.andRespond(withSuccess(ParafendriTicketExportTest.CUSTOMER_ROW, MediaType.APPLICATION_JSON));
	}

	@Test
	@DisplayName("POST: a read timeout = NO_ANSWER (it may be in BC); the connection refused = NOT_REACHABLE")
	void postFailures() {
		upToThePost();
		jobServer.expect(requestTo(ParafendriTicketExportTest.SALES_ORDERS)).andExpect(method(HttpMethod.POST))
				.andRespond(throwing(new SocketTimeoutException("Read timed out")));
		ErpOperationResult noAnswer = connector.pushTicket(ParafendriTickets.ticket());
		jobServer.verify();
		assertFalse(noAnswer.isSuccess());
		assertEquals(ErpFailure.NO_ANSWER, noAnswer.getFailure());

		jobServer.reset();
		jobServer.expect(requestTo(ParafendriTicketExportTest.LOOKUP)) // the customerNo kept from the first round
				.andRespond(withSuccess(ParafendriTicketExportTest.NONE, MediaType.APPLICATION_JSON));
		jobServer.expect(requestTo(ParafendriTicketExportTest.SALES_ORDERS)).andExpect(method(HttpMethod.POST))
				.andRespond(throwing(new ConnectException("Connection refused: connect")));
		ErpOperationResult notReached = connector.pushTicket(ParafendriTickets.ticket());
		jobServer.verify();
		assertEquals(ErpFailure.NOT_REACHABLE, notReached.getFailure());
	}

	@Test
	@DisplayName("A GET with no answer = NOT_REACHABLE (nothing sent); an HTTP refusal = REFUSED")
	void readAndRefusal() {
		jobServer.expect(requestTo(ParafendriTicketExportTest.LOOKUP))
				.andRespond(throwing(new SocketTimeoutException("Read timed out")));
		assertEquals(ErpFailure.NOT_REACHABLE, connector.pushTicket(ParafendriTickets.ticket()).getFailure());
		jobServer.verify();

		jobServer.reset();
		upToThePost();
		jobServer.expect(requestTo(ParafendriTicketExportTest.SALES_ORDERS)).andExpect(method(HttpMethod.POST))
				.andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
						.body("{\"error\":{\"code\":\"x\",\"message\":\"Article inconnu\"}}"));
		assertEquals(ErpFailure.REFUSED, connector.pushTicket(ParafendriTickets.ticket()).getFailure());
		jobServer.verify();
	}

	@Test
	@DisplayName("ofPost: the connection's failures vs the rest")
	void ofPost() {
		assertEquals(ErpFailure.NOT_REACHABLE, ParafendriReadException.ofPost(
				new ResourceAccessException("x", new ConnectException("refused"))));
		assertEquals(ErpFailure.NOT_REACHABLE, ParafendriReadException.ofPost(new ResourceAccessException("x",
				new org.apache.http.conn.ConnectTimeoutException("connect timed out"))));
		assertEquals(ErpFailure.NOT_REACHABLE, ParafendriReadException.ofPost(
				new ResourceAccessException("x", new java.net.UnknownHostException("bc.test"))));
		assertEquals(ErpFailure.NO_ANSWER, ParafendriReadException.ofPost(
				new ResourceAccessException("x", new SocketTimeoutException("Read timed out"))));
		assertEquals(ErpFailure.NO_ANSWER, ParafendriReadException.ofPost(
				new ResourceAccessException("x", new java.net.SocketException("Connection reset"))));
	}
}
