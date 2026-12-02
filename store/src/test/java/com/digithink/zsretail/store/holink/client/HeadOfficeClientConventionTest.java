package com.digithink.zsretail.store.holink.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.lang.reflect.Field;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.LocalDate;

import org.apache.http.client.config.RequestConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import com.digithink.zsretail.core.link.dto.ConventionUsageAnswerDTO;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.store.holink.dto.LiveAnswer;
import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;

/**
 * 3.6.0, conventions step 6, part N2: the store's question to N1, GET /ho/conventions/usage, with the store's key
 * headers and the store's day; a 5xx is no answer; and its own transport: connect 1 s, read 2 s (a head office that
 * accepts and never answers is left after 2 s).
 */
class HeadOfficeClientConventionTest {

	private static final String URL = "http://ho.example:888/zsretail/api/";
	private static final String KEY = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_abcde";
	private MockRestServiceServer server;
	private HeadOfficeClient client;

	@BeforeEach
	void setUp() {
		GeneralSetupService generalSetup = new GeneralSetupService() {
			@Override
			public String findValueByCode(String code) {
				return "STORE-E";
			}
		};
		RestTemplate restTemplate = new RestTemplate();
		server = MockRestServiceServer.bindTo(restTemplate).build();
		client = new HeadOfficeClient(restTemplate, generalSetup, URL, KEY, "3.6.0");
	}

	@Test
	@DisplayName("The question: the path, the convention, the card and the store's day; the store's key; the answer read")
	void question() {
		server.expect(requestTo("http://ho.example:888/zsretail/api/ho/conventions/usage"
				+ "?convention=D2-SANTE&card=D2-SANTE-00011&day=2026-12-02"))
				.andExpect(method(HttpMethod.GET)).andExpect(header("X-Store-Code", "STORE-E"))
				.andExpect(header("X-Store-Key", KEY))
				.andRespond(withSuccess("{\"found\":true,\"conventionCode\":\"D2-SANTE\",\"cardNumber\":"
						+ "\"D2-SANTE-00011\",\"day\":\"2026-12-02\",\"usesToday\":1,\"usesThisMonth\":1,"
						+ "\"amountThisMonth\":95.2,\"conventionStatus\":\"ACTIVE\",\"cardStatus\":\"ACTIVE\","
						+ "\"memberNumber\":\"later\"}", MediaType.APPLICATION_JSON));
		LiveAnswer<ConventionUsageAnswerDTO> answer = client.conventionUsage("D2-SANTE", "D2-SANTE-00011",
				LocalDate.of(2026, 12, 2));
		server.verify();
		assertTrue(answer.isOk());
		assertEquals(1L, answer.getBody().getUsesToday());
		assertEquals(95.2, answer.getBody().getAmountThisMonth());
		assertEquals("ACTIVE", answer.getBody().getCardStatus());
	}

	@Test
	@DisplayName("A head office error (5xx): no answer, never thrown")
	void serverError() {
		server.expect(requestTo("http://ho.example:888/zsretail/api/ho/conventions/usage"
				+ "?convention=D2-SANTE&card=D2-SANTE-00011&day=2026-12-02")).andRespond(withServerError());
		LiveAnswer<ConventionUsageAnswerDTO> answer = client.conventionUsage("D2-SANTE", "D2-SANTE-00011",
				LocalDate.of(2026, 12, 2));
		assertFalse(answer.isAnswered());
	}

	@Test
	@DisplayName("Its own timeouts: connect 1 s, read 2 s")
	void timeouts() throws Exception {
		HttpComponentsClientHttpRequestFactory factory = (HttpComponentsClientHttpRequestFactory) HeadOfficeClient
				.newConventionRestTemplate().getRequestFactory();
		Field field = HttpComponentsClientHttpRequestFactory.class.getDeclaredField("requestConfig");
		field.setAccessible(true);
		RequestConfig config = (RequestConfig) field.get(factory);
		assertEquals(1_000, config.getConnectTimeout());
		assertEquals(2_000, config.getSocketTimeout());
	}

	@Test
	@DisplayName("A head office that accepts and never answers: no answer after about 2 s (OFFLINE), the cashier freed")
	void readTimeout() throws Exception {
		try (ServerSocket silent = new ServerSocket(0)) {
			Thread acceptor = new Thread(() -> {
				try (Socket s = silent.accept()) {
					Thread.sleep(6_000);
				} catch (Exception ignored) {
					// the test is over
				}
			});
			acceptor.setDaemon(true);
			acceptor.start();
			RestTemplate template = HeadOfficeClient.newConventionRestTemplate();
			long start = System.nanoTime();
			assertThrows(ResourceAccessException.class,
					() -> template.getForEntity("http://127.0.0.1:" + silent.getLocalPort() + "/x", String.class));
			long ms = (System.nanoTime() - start) / 1_000_000;
			assertTrue(ms >= 1_900 && ms < 3_500, "read timeout after " + ms + " ms");
		}
	}

	@Test
	@DisplayName("Through the client: the read timeout is a question not answered (OFFLINE), never an exception")
	void readTimeoutIsNotAnswered() {
		// MockRestServiceServer cannot wait: an I/O failure stands for the timeout
		server.expect(requestTo("http://ho.example:888/zsretail/api/ho/conventions/usage"
				+ "?convention=C&card=N&day=2026-12-02")).andRespond(request -> {
					throw new java.net.SocketTimeoutException("Read timed out");
				});
		LiveAnswer<ConventionUsageAnswerDTO> answer = client.conventionUsage("C", "N", LocalDate.of(2026, 12, 2));
		assertFalse(answer.isAnswered());
		assertEquals(HeadOfficeLinkState.OFFLINE, answer.getState());
	}
}
