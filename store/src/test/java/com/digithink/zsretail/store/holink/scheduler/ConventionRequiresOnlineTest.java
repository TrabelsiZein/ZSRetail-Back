package com.digithink.zsretail.store.holink.scheduler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.client.RestTemplate;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.model.LinkRight;
import com.digithink.zsretail.store.holink.repository.LinkExchangeRepository;
import com.digithink.zsretail.store.holink.repository.LinkRightRepository;
import com.digithink.zsretail.store.holink.service.ConventionRequiresOnline;
import com.digithink.zsretail.store.holink.service.HeadOfficeLinkStatus;
import com.digithink.zsretail.store.holink.service.LinkExchangeLog;

/**
 * 3.6.0, conventions step 6, part S1: the conventions' "online only" switch travels with the heartbeat answer and is
 * saved in hol_link_right (one row, code CONVENTION_REQUIRES_ONLINE), so it holds after a restart and while the head
 * office is unreachable; written only when it changes; an older head office (no field) leaves the saved value; a store
 * reads an answer with fields it does not know. The table is in memory; the transport is MockRestServiceServer.
 */
class ConventionRequiresOnlineTest {

	private static final String HEARTBEAT = "http://localhost:888/zsretail/api/ho/heartbeat";

	private MockRestServiceServer server;
	private HeartbeatJob job;
	private HeadOfficeLinkStatus status;
	private LinkRightRepository rights;
	private LinkRight row;
	private int saves;

	@BeforeEach
	void setUp() throws Exception {
		RestTemplate restTemplate = new RestTemplate();
		server = MockRestServiceServer.bindTo(restTemplate).build();
		GeneralSetupService generalSetup = new GeneralSetupService() {
			@Override
			public String findValueByCode(String code) {
				return "STORE-E";
			}
		};
		HeadOfficeClient client = new HeadOfficeClient(restTemplate, generalSetup, "http://localhost:888/zsretail/api",
				"AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_abcde", "3.6.0");
		status = new HeadOfficeLinkStatus();
		LinkExchangeRepository exchanges = (LinkExchangeRepository) Proxy.newProxyInstance(
				LinkExchangeRepository.class.getClassLoader(), new Class<?>[] { LinkExchangeRepository.class },
				(proxy, method, args) -> args == null ? null : args[0]);
		job = new HeartbeatJob(client, status, new LinkExchangeLog(exchanges, TransactionOperations.withoutTransaction(), 30),
				180);
		rights = (LinkRightRepository) Proxy.newProxyInstance(LinkRightRepository.class.getClassLoader(),
				new Class<?>[] { LinkRightRepository.class }, (proxy, method, args) -> {
					switch (method.getName()) {
						case "findByCode":
							return Optional.ofNullable(row != null && row.getCode().equals(args[0]) ? row : null);
						case "save":
							saves++;
							row = (LinkRight) args[0];
							return row;
						default:
							throw new UnsupportedOperationException(method.getName());
					}
				});
		provide(new ConventionRequiresOnline(rights));
	}

	private void provide(ConventionRequiresOnline bean) throws Exception {
		Field field = HeartbeatJob.class.getDeclaredField("conventionRequiresOnline");
		field.setAccessible(true);
		field.set(job, new StaticListableBeanFactory(Collections.singletonMap("s1", bean))
				.getBeanProvider(ConventionRequiresOnline.class));
	}

	private void beat(ResponseCreator response) {
		server.reset();
		server.expect(requestTo(HEARTBEAT)).andRespond(response);
		job.run();
		server.verify();
	}

	private static ResponseCreator answer(String extra) {
		return withSuccess("{\"storeCode\":\"STORE-E\",\"serverTime\":\"2026-12-02T17:00:00.000+01:00\""
				+ (extra == null ? "" : "," + extra) + "}", MediaType.APPLICATION_JSON);
	}

	@Test
	@DisplayName("Never received: off, no row; received on: one row CONVENTION_REQUIRES_ONLINE granted, its time")
	void savedWhenReceived() {
		ConventionRequiresOnline s = new ConventionRequiresOnline(rights);
		assertFalse(s.on());
		assertNull(s.saved());
		LocalDateTime before = LocalDateTime.now();
		beat(answer("\"conventionRequiresOnline\":true"));
		assertEquals(ConventionRequiresOnline.CODE, row.getCode());
		assertEquals(Boolean.TRUE, row.getGranted());
		assertFalse(row.getReceivedAt().isBefore(before));
		assertEquals(1, saves);
		beat(answer("\"conventionRequiresOnline\":true"));
		assertEquals(1, saves, "the same value is not written again");
		beat(answer("\"conventionRequiresOnline\":false"));
		assertEquals(Boolean.FALSE, row.getGranted());
		assertEquals(2, saves);
	}

	@Test
	@DisplayName("Kept after a restart with the head office unreachable: a new bean reads the saved value; a failed"
			+ " heartbeat changes nothing")
	void keptAfterARestart() throws Exception {
		beat(answer("\"conventionRequiresOnline\":true"));
		ConventionRequiresOnline afterRestart = new ConventionRequiresOnline(rights); // a new start: memory empty
		provide(afterRestart);
		beat(withServerError());
		assertTrue(afterRestart.on());
		assertEquals(Boolean.TRUE, row.getGranted());
		assertEquals(1, saves);
	}

	@Test
	@DisplayName("An older head office (no field in its answer): the saved value kept; nothing written")
	void olderHeadOffice() {
		beat(answer("\"conventionRequiresOnline\":true"));
		ConventionRequiresOnline s = new ConventionRequiresOnline(rights);
		beat(answer("\"redeemRequiresOnline\":false"));
		assertTrue(s.on());
		assertEquals(1, saves);
	}

	@Test
	@DisplayName("A store reads an answer with a field it does not know (as an older store reads this one)")
	void unknownFieldRead() {
		beat(answer("\"conventionRequiresOnline\":true,\"aFieldOfALaterHeadOffice\":{\"x\":1}"));
		assertEquals(com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState.ONLINE, status.get().getState());
		assertEquals(Boolean.TRUE, row.getGranted());
	}

	@Test
	@DisplayName("Only at a store whose promotions are the head office's (a store owning its conventions: no bean)")
	void condition() {
		assertEquals(Installation.PROMOTIONS_FROM_HEAD_OFFICE,
				ConventionRequiresOnline.class.getAnnotation(ConditionalOnInstallation.class).value());
	}
}
