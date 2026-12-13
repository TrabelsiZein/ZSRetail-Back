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
import com.digithink.zsretail.store.holink.service.ForeignVouchers;
import com.digithink.zsretail.store.holink.service.HeadOfficeLinkStatus;
import com.digithink.zsretail.store.holink.service.LinkExchangeLog;

/**
 * 3.7.0, exchange step 3, part 3a: "Accepte les bons des autres magasins" travels with the heartbeat answer and is
 * saved in hol_link_right (one row, code FOREIGN_VOUCHERS): off by default and nothing saved; written only when it
 * changes; kept after a restart and with an older head office (no field). The table is in memory; the transport is
 * MockRestServiceServer.
 */
class ForeignVouchersHeartbeatTest {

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
		provide(new ForeignVouchers(rights));
	}

	private void provide(ForeignVouchers bean) throws Exception {
		Field field = HeartbeatJob.class.getDeclaredField("foreignVouchers");
		field.setAccessible(true);
		field.set(job, new StaticListableBeanFactory(Collections.singletonMap("s1", bean))
				.getBeanProvider(ForeignVouchers.class));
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
	@DisplayName("Switch off is the default: never received, off and no row; an answer without the field writes nothing")
	void offByDefault() {
		ForeignVouchers s = new ForeignVouchers(rights);
		beat(answer("\"conventionRequiresOnline\":true"));
		assertFalse(s.on());
		assertNull(row);
		assertEquals(0, saves);
	}

	@Test
	@DisplayName("Received on: one row FOREIGN_VOUCHERS granted; the same value not written again; off saved")
	void savedWhenReceived() {
		LocalDateTime before = LocalDateTime.now();
		beat(answer("\"foreignVouchers\":true"));
		assertEquals(ForeignVouchers.CODE, row.getCode());
		assertEquals(Boolean.TRUE, row.getGranted());
		assertFalse(row.getReceivedAt().isBefore(before));
		beat(answer("\"foreignVouchers\":true"));
		assertEquals(1, saves, "the same value is not written again");
		beat(answer("\"foreignVouchers\":false"));
		assertEquals(Boolean.FALSE, row.getGranted());
		assertEquals(2, saves);
	}

	@Test
	@DisplayName("Kept after a restart with the head office unreachable, and with an older head office (no field)")
	void kept() throws Exception {
		beat(answer("\"foreignVouchers\":true"));
		ForeignVouchers afterRestart = new ForeignVouchers(rights);
		provide(afterRestart);
		beat(withServerError());
		assertTrue(afterRestart.on());
		beat(answer("\"redeemRequiresOnline\":false"));
		assertTrue(afterRestart.on());
		assertEquals(1, saves);
	}

	@Test
	@DisplayName("On every store linked to a head office (none elsewhere: never takes part)")
	void condition() {
		assertEquals(Installation.LINKED_TO_HEAD_OFFICE,
				ForeignVouchers.class.getAnnotation(ConditionalOnInstallation.class).value());
	}
}
