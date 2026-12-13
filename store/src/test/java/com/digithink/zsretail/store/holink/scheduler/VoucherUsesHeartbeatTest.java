package com.digithink.zsretail.store.holink.scheduler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.client.RestTemplate;

import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.dto.HeadOfficeCallResult;
import com.digithink.zsretail.store.holink.dto.LinkJobRun;
import com.digithink.zsretail.store.holink.enumeration.LinkJobResult;
import com.digithink.zsretail.store.holink.model.DownCursor;
import com.digithink.zsretail.store.holink.model.LinkRight;
import com.digithink.zsretail.store.holink.repository.DownCursorRepository;
import com.digithink.zsretail.store.holink.repository.LinkExchangeRepository;
import com.digithink.zsretail.store.holink.repository.LinkRightRepository;
import com.digithink.zsretail.store.holink.service.CopiesDownPuller;
import com.digithink.zsretail.store.holink.service.ForeignVouchers;
import com.digithink.zsretail.store.holink.service.HeadOfficeLinkStatus;
import com.digithink.zsretail.store.holink.service.LinkExchangeLog;
import com.digithink.zsretail.store.holink.service.VoucherUsesDownHandler;

/**
 * 3.7.0, exchange step 3, part 3f: the heartbeat answer's voucherUsesVersion (the head office's last use of this store's
 * vouchers confirmed elsewhere) reaches the copies down handler: the switch off, the store still pulls until that
 * change is in; an answer without it (none, an older head office) pulls nothing. The transport is MockRestServiceServer.
 * After the screen test (A1): a change announced above the saved cursor is pulled at once (runDomain VOUCHER_USES).
 */
class VoucherUsesHeartbeatTest {

	private static final String BASE = "http://localhost:888/zsretail/api";

	private MockRestServiceServer server;
	private HeadOfficeClient client;
	private HeartbeatJob job;
	private VoucherUsesDownHandler handler;
	private final Map<String, LinkRight> rows = new HashMap<>();
	/** The saved VOUCHER_USES cursor; null: none yet. */
	private String cursorValue;
	private CopiesDownPuller puller;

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
		LinkRightRepository rights = (LinkRightRepository) Proxy.newProxyInstance(LinkRightRepository.class.getClassLoader(),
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
		ForeignVouchers foreignVouchers = new ForeignVouchers(rights);
		DownCursorRepository cursors = (DownCursorRepository) Proxy.newProxyInstance(
				DownCursorRepository.class.getClassLoader(), new Class<?>[] { DownCursorRepository.class },
				(proxy, method, args) -> {
					if (cursorValue == null) {
						return Optional.empty();
					}
					DownCursor saved = new DownCursor();
					saved.setDomain(DataDomain.VOUCHER_USES);
					saved.setCursorValue(cursorValue);
					return Optional.of(saved);
				});
		handler = new VoucherUsesDownHandler(foreignVouchers, null, null, cursors,
				TransactionOperations.withoutTransaction(), java.time.LocalDateTime::now);
		provide("foreignVouchers", ForeignVouchers.class, foreignVouchers);
		provide("voucherUses", VoucherUsesDownHandler.class, handler);
		puller = mock(CopiesDownPuller.class);
		provide("copiesDown", CopiesDownPuller.class, puller);
	}

	private <T> void provide(String name, Class<T> type, T bean) throws Exception {
		Field field = HeartbeatJob.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(job, new StaticListableBeanFactory(Collections.singletonMap("s1", bean)).getBeanProvider(type));
	}

	private LinkJobRun beat(String extra) {
		return beat(false, extra);
	}

	private LinkJobRun beat(boolean switchOn, String extra) {
		server.reset();
		server.expect(requestTo(BASE + "/ho/heartbeat")).andRespond(withSuccess("{\"storeCode\":\"STORE-D\","
				+ "\"serverTime\":\"2026-12-13T10:00:00.000+01:00\",\"foreignVouchers\":" + switchOn + extra + "}",
				MediaType.APPLICATION_JSON));
		LinkJobRun run = job.run();
		server.verify();
		return run;
	}

	@Test
	@DisplayName("The client reads voucherUsesVersion; absent: null")
	void clientReadsIt() {
		server.expect(requestTo(BASE + "/ho/heartbeat")).andRespond(withSuccess("{\"storeCode\":\"STORE-D\","
				+ "\"serverTime\":\"2026-12-13T10:00:00.000+01:00\",\"voucherUsesVersion\":42}", MediaType.APPLICATION_JSON));
		HeadOfficeCallResult result = client.heartbeat();
		assertEquals(42L, result.getVoucherUsesVersion());
		assertEquals(42L, result.withForeignVouchers(true).getVoucherUsesVersion(), "kept by the other copies");
		server.reset();
		server.expect(requestTo(BASE + "/ho/heartbeat")).andRespond(withSuccess("{\"storeCode\":\"STORE-D\","
				+ "\"serverTime\":\"2026-12-13T10:00:00.000+01:00\"}", MediaType.APPLICATION_JSON));
		assertNull(client.heartbeat().getVoucherUsesVersion());
	}

	@Test
	@DisplayName("Switch off: a use waiting at the head office is pulled; the next answer without it pulls nothing")
	void announcedToTheHandler() {
		beat("");
		assertFalse(handler.active(), "switch off, nothing waiting: no pull");
		beat(",\"voucherUsesVersion\":9");
		assertTrue(handler.active(), "switch off, the uses confirmed elsewhere still come down");
		beat("");
		assertFalse(handler.active());
	}

	@Test
	@DisplayName("A1: a change announced above the cursor is pulled at once; at the cursor or absent, nothing")
	void announcedAboveTheCursorPulledAtOnce() {
		cursorValue = "3";
		beat(true, ",\"voucherUsesVersion\":4");
		verify(puller, times(1)).runDomain(DataDomain.VOUCHER_USES);
		beat(true, ",\"voucherUsesVersion\":3");
		beat(true, "");
		verify(puller, times(1)).runDomain(DataDomain.VOUCHER_USES);
	}

	@Test
	@DisplayName("A1: switch off and nothing waiting: no voucher uses pull; a use still waiting: pulled at once")
	void switchOffPullsOnlyWhatIsWaiting() {
		beat("");
		verify(puller, never()).runDomain(DataDomain.VOUCHER_USES);
		beat(",\"voucherUsesVersion\":2");
		verify(puller, times(1)).runDomain(DataDomain.VOUCHER_USES);
	}

	@Test
	@DisplayName("A1: a pull skipped (another one running) or failing never fails the heartbeat")
	void pullSkippedOrFailingNeverFailsTheHeartbeat() {
		when(puller.runDomain(DataDomain.VOUCHER_USES)).thenReturn(null);
		assertEquals(LinkJobResult.SUCCESS, beat(true, ",\"voucherUsesVersion\":9").getResult());
		when(puller.runDomain(DataDomain.VOUCHER_USES)).thenThrow(new IllegalStateException("database down"));
		assertEquals(LinkJobResult.SUCCESS, beat(true, ",\"voucherUsesVersion\":9").getResult(),
				"the heartbeat stays ONLINE, one WARN line");
	}
}
