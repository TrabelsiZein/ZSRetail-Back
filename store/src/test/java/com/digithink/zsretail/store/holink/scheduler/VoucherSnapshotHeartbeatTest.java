package com.digithink.zsretail.store.holink.scheduler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.client.RestTemplate;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.model.LinkRight;
import com.digithink.zsretail.store.holink.repository.LinkExchangeRepository;
import com.digithink.zsretail.store.holink.repository.LinkRightRepository;
import com.digithink.zsretail.store.holink.service.ForeignVouchers;
import com.digithink.zsretail.store.holink.service.HeadOfficeLinkStatus;
import com.digithink.zsretail.store.holink.service.LinkExchangeLog;
import com.digithink.zsretail.store.holink.service.VoucherSnapshot;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.7.0, exchange step 3, part 3c: when the vouchers switch is on, the store's open vouchers are sent once to the head
 * office (POST /ho/vouchers/snapshot) after a heartbeat, again at each heartbeat until acknowledged, never again once
 * acknowledged (saved in hol_link_right, code FOREIGN_VOUCHERS_SNAPSHOT, kept after a restart); the switch off forgets
 * it, so turned on again a new snapshot is sent. Off, no call at all. The table is in memory; the transport is
 * MockRestServiceServer (an unexpected call fails the test).
 */
class VoucherSnapshotHeartbeatTest {

	private static final String BASE = "http://localhost:888/zsretail/api";
	private static final String HEARTBEAT = BASE + "/ho/heartbeat";
	private static final String SNAPSHOT = BASE + "/ho/vouchers/snapshot";
	private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 13, 10, 0);

	private final ObjectMapper json = new ObjectMapper();
	private MockRestServiceServer server;
	private HeartbeatJob job;
	private HeadOfficeClient client;
	private LinkRightRepository rights;
	private final Map<String, LinkRight> rows = new HashMap<>();
	private final List<ReturnVoucher> open = new ArrayList<>();
	private final List<String> bodies = new ArrayList<>();

	@BeforeEach
	void setUp() throws Exception {
		RestTemplate restTemplate = new RestTemplate();
		server = MockRestServiceServer.bindTo(restTemplate).build();
		GeneralSetupService generalSetup = new GeneralSetupService() {
			@Override
			public String findValueByCode(String code) {
				return "STORE-D";
			}
		};
		client = new HeadOfficeClient(restTemplate, generalSetup, BASE, "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_abcde",
				"3.7.0");
		LinkExchangeRepository exchanges = (LinkExchangeRepository) Proxy.newProxyInstance(
				LinkExchangeRepository.class.getClassLoader(), new Class<?>[] { LinkExchangeRepository.class },
				(proxy, method, args) -> args == null ? null : args[0]);
		job = new HeartbeatJob(client, new HeadOfficeLinkStatus(),
				new LinkExchangeLog(exchanges, TransactionOperations.withoutTransaction(), 30), 180);
		rights = (LinkRightRepository) Proxy.newProxyInstance(LinkRightRepository.class.getClassLoader(),
				new Class<?>[] { LinkRightRepository.class }, (proxy, method, args) -> {
					switch (method.getName()) {
						case "findByCode":
							return Optional.ofNullable(rows.get(args[0]));
						case "save":
							LinkRight row = (LinkRight) args[0];
							rows.put(row.getCode(), row);
							return row;
						default:
							throw new UnsupportedOperationException(method.getName());
					}
				});
		provide("foreignVouchers", ForeignVouchers.class, new ForeignVouchers(rights));
		provide("voucherSnapshot", VoucherSnapshot.class, snapshot());
		open.add(voucher("VOU-202611-000004", "RET-202611-000004", 40.0, 15.0, null));
		open.add(voucher("VOU-STORE-D-202612-000001", "RET-202612-000001", 30.0, 0.0, null));
		open.add(voucher("VOU-202610-000002", "RET-202610-000002", 20.0, 20.0, null)); // nothing left: not sent
		open.add(voucher("VOU-202612-000003", "RET-202612-000003", 25.0, 5.0, 20.0)); // given up: not sent
	}

	/** As Spring makes it, the vouchers and the clock given; its call is the real client's. */
	private VoucherSnapshot snapshot() {
		return new VoucherSnapshot(rights, () -> open, client::pushVoucherSnapshot, () -> NOW);
	}

	private <T> void provide(String name, Class<T> type, T bean) throws Exception {
		Field field = HeartbeatJob.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(job, new StaticListableBeanFactory(Collections.singletonMap("s1", bean)).getBeanProvider(type));
	}

	private static ReturnVoucher voucher(String number, String returnNumber, double amount, double used, Double forfeited) {
		ReturnHeader header = new ReturnHeader();
		header.setReturnNumber(returnNumber);
		ReturnVoucher voucher = new ReturnVoucher();
		voucher.setVoucherNumber(number);
		voucher.setReturnHeader(header);
		voucher.setVoucherDate(NOW.minusDays(3));
		voucher.setVoucherAmount(amount);
		voucher.setUsedAmount(used);
		voucher.setForfeitedAmount(forfeited);
		voucher.setExpiryDate(LocalDate.of(2027, 1, 12));
		voucher.setStatus(TransactionStatus.PENDING);
		return voucher;
	}

	private static ResponseCreator heartbeat(boolean vouchers) {
		return withSuccess("{\"storeCode\":\"STORE-D\",\"serverTime\":\"2026-12-13T10:00:00.000+01:00\",\"foreignVouchers\":"
				+ vouchers + "}", MediaType.APPLICATION_JSON);
	}

	private static ResponseCreator acknowledged(int received) {
		return withSuccess("{\"received\":" + received + ",\"closed\":0}", MediaType.APPLICATION_JSON);
	}

	/** One heartbeat; {@code snapshot} the answer of the snapshot call expected after it, null when none is expected. */
	private void beat(boolean vouchers, ResponseCreator snapshot) {
		server.reset();
		server.expect(requestTo(HEARTBEAT)).andRespond(heartbeat(vouchers));
		if (snapshot != null) {
			server.expect(requestTo(SNAPSHOT)).andExpect(method(HttpMethod.POST)).andExpect(request -> bodies
					.add(((org.springframework.mock.http.client.MockClientHttpRequest) request).getBodyAsString()))
					.andRespond(snapshot);
		}
		job.run();
		server.verify();
	}

	private boolean acknowledgedSaved() {
		LinkRight row = rows.get(VoucherSnapshot.CODE);
		return row != null && Boolean.TRUE.equals(row.getGranted());
	}

	@Test
	@DisplayName("Switch on: the open vouchers with something left sent once with their figures; acknowledged, never again")
	void sentOnce() throws Exception {
		beat(true, acknowledged(2));
		assertTrue(acknowledgedSaved());
		JsonNode sent = json.readTree(bodies.get(0));
		assertEquals("2026-12-13T10:00:00", sent.get("takenAt").asText());
		assertEquals(2, sent.get("vouchers").size());
		JsonNode first = sent.get("vouchers").get(0);
		assertEquals("VOU-202611-000004", first.get("voucherNumber").asText());
		assertEquals("RET-202611-000004", first.get("returnNumber").asText());
		assertEquals(40.0, first.get("amount").asDouble());
		assertEquals(15.0, first.get("usedAmount").asDouble());
		assertEquals("2027-01-12", first.get("expiryDate").asText());
		assertEquals("PENDING", first.get("status").asText());
		assertEquals("VOU-STORE-D-202612-000001", sent.get("vouchers").get(1).get("voucherNumber").asText());

		beat(true, null); // acknowledged: no snapshot call
		provide("voucherSnapshot", VoucherSnapshot.class, snapshot()); // a restart
		beat(true, null);
		assertEquals(1, bodies.size());
	}

	@Test
	@DisplayName("Not acknowledged (head office error, an older head office without the route): sent again at the next"
			+ " heartbeat")
	void retried() {
		beat(true, withServerError());
		assertFalse(acknowledgedSaved());
		beat(true, withStatus(HttpStatus.NOT_FOUND));
		assertFalse(acknowledgedSaved());
		beat(true, withSuccess("{}", MediaType.APPLICATION_JSON)); // no received count: not an acknowledgement
		assertFalse(acknowledgedSaved());
		beat(true, acknowledged(2));
		assertTrue(acknowledgedSaved());
		assertEquals(4, bodies.size());
	}

	@Test
	@DisplayName("Switch off: no snapshot call, the acknowledgement forgotten; on again: a new snapshot")
	void offForgets() {
		beat(false, null);
		assertNull(rows.get(VoucherSnapshot.CODE));
		beat(true, acknowledged(2));
		beat(false, null);
		assertFalse(acknowledgedSaved());
		beat(true, acknowledged(2));
		assertTrue(acknowledgedSaved());
		assertEquals(2, bodies.size());
	}

	@Test
	@DisplayName("A failing snapshot never breaks the heartbeat; the class is on every store linked to a head office")
	void neverBreaksHeartbeat() throws Exception {
		provide("voucherSnapshot", VoucherSnapshot.class,
				new VoucherSnapshot(rights, () -> {
					throw new IllegalStateException("database down");
				}, client::pushVoucherSnapshot, () -> NOW));
		beat(true, null);
		assertFalse(acknowledgedSaved());
		assertEquals(Installation.LINKED_TO_HEAD_OFFICE,
				VoucherSnapshot.class.getAnnotation(ConditionalOnInstallation.class).value());
	}
}
