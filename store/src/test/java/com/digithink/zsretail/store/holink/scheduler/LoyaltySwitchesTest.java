package com.digithink.zsretail.store.holink.scheduler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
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
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.client.RestTemplate;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.repository.LoyaltyMemberRepository;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.model.LinkRight;
import com.digithink.zsretail.store.holink.repository.LinkExchangeRepository;
import com.digithink.zsretail.store.holink.repository.LinkRightRepository;
import com.digithink.zsretail.store.holink.repository.LoyaltyMemberCopyRepository;
import com.digithink.zsretail.store.holink.service.HeadOfficeLinkStatus;
import com.digithink.zsretail.store.holink.service.LinkExchangeLog;
import com.digithink.zsretail.store.holink.service.LoyaltyFreshness;
import com.digithink.zsretail.store.holink.service.LoyaltySwitches;
import com.digithink.zsretail.store.holink.service.StoreLoyaltyHooks;

/**
 * 3.6.0, conventions step 6, part L1: the store's two loyalty switches (redeemRequiresOnline, enrolRequiresOnline) are
 * saved in hol_link_right at each heartbeat answer, overwritten by every later answer in both directions, read after a
 * restart before any answer, and "never set" behaves as before L1 (not required). Through HeartbeatJob and the client
 * (MockRestServiceServer); the table in memory; the spending hook (StoreLoyaltyHooks) as the reader that refuses.
 */
class LoyaltySwitchesTest {

	private static final String HEARTBEAT = "http://localhost:888/zsretail/api/ho/heartbeat";

	private MockRestServiceServer server;
	private HeartbeatJob job;
	private HeadOfficeLinkStatus status;
	private LinkRightRepository rights;
	private final Map<String, LinkRight> rows = new HashMap<>();
	private int saves;

	@BeforeEach
	void setUp() throws Exception {
		RestTemplate restTemplate = new RestTemplate();
		server = MockRestServiceServer.bindTo(restTemplate).build();
		GeneralSetupService generalSetup = new GeneralSetupService() {
			@Override
			public String findValueByCode(String code) {
				return "STORE-B";
			}
		};
		HeadOfficeClient client = new HeadOfficeClient(restTemplate, generalSetup, "http://localhost:888/zsretail/api",
				"AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_abcde", "3.6.0");
		LinkExchangeRepository exchanges = (LinkExchangeRepository) Proxy.newProxyInstance(
				LinkExchangeRepository.class.getClassLoader(), new Class<?>[] { LinkExchangeRepository.class },
				(proxy, method, args) -> args == null ? null : args[0]);
		rights = (LinkRightRepository) Proxy.newProxyInstance(LinkRightRepository.class.getClassLoader(),
				new Class<?>[] { LinkRightRepository.class }, (proxy, method, args) -> {
					switch (method.getName()) {
						case "findByCode":
							return Optional.ofNullable(rows.get(args[0]));
						case "save":
							saves++;
							LinkRight row = (LinkRight) args[0];
							rows.put(row.getCode(), row);
							return row;
						default:
							throw new UnsupportedOperationException(method.getName());
					}
				});
		start(client, exchanges);
	}

	/** A (re)start of the store: a new status (PENDING, nothing in memory) and new switches on the same table. */
	private void start(HeadOfficeClient client, LinkExchangeRepository exchanges) throws Exception {
		status = new HeadOfficeLinkStatus();
		LoyaltySwitches switches = new LoyaltySwitches(rights);
		Method set = HeadOfficeLinkStatus.class.getDeclaredMethod("setLoyaltySwitches", LoyaltySwitches.class);
		set.setAccessible(true);
		set.invoke(status, switches);
		job = new HeartbeatJob(client, status, new LinkExchangeLog(exchanges, TransactionOperations.withoutTransaction(), 30),
				180);
		Field field = HeartbeatJob.class.getDeclaredField("loyaltySwitches");
		field.setAccessible(true);
		field.set(job, new StaticListableBeanFactory(Collections.singletonMap("l1", switches))
				.getBeanProvider(LoyaltySwitches.class));
	}

	private void restart() throws Exception {
		Field client = HeartbeatJob.class.getDeclaredField("client");
		client.setAccessible(true);
		Field log = HeartbeatJob.class.getDeclaredField("exchangeLog");
		log.setAccessible(true);
		HeadOfficeClient c = (HeadOfficeClient) client.get(job);
		LinkExchangeLog l = (LinkExchangeLog) log.get(job);
		Field repo = LinkExchangeLog.class.getDeclaredField("repository");
		repo.setAccessible(true);
		start(c, (LinkExchangeRepository) repo.get(l));
	}

	private void beat(ResponseCreator response) {
		server.reset();
		server.expect(requestTo(HEARTBEAT)).andRespond(response);
		job.run();
		server.verify();
	}

	private static ResponseCreator answer(Boolean redeem, Boolean enrol) {
		return withSuccess("{\"storeCode\":\"STORE-B\",\"serverTime\":\"2026-12-02T20:00:00.000+01:00\""
				+ (redeem == null ? "" : ",\"redeemRequiresOnline\":" + redeem)
				+ (enrol == null ? "" : ",\"enrolRequiresOnline\":" + enrol) + "}", MediaType.APPLICATION_JSON);
	}

	/** The spending hook as the till calls it: refused (the existing sentence) or not, for a member never refreshed. */
	private boolean spendRefused() {
		LoyaltyFreshness freshness = mock(LoyaltyFreshness.class);
		when(freshness.isFresh(anyString())).thenReturn(false);
		StoreLoyaltyHooks hooks = new StoreLoyaltyHooks(null, mock(LoyaltyMemberRepository.class),
				mock(LoyaltyMemberCopyRepository.class), status, freshness);
		LoyaltyMember member = new LoyaltyMember();
		member.setCardNumber("HO-000001");
		try {
			hooks.beforeRedeem(member, 50);
			return false;
		} catch (IllegalStateException refused) {
			assertEquals(StoreLoyaltyHooks.FRESH_BALANCE_REQUIRED, refused.getMessage());
			return true;
		}
	}

	@Test
	@DisplayName("Never set: no row, null (not required): spending and enrolling behave as before L1")
	void neverSet() {
		assertNull(status.redeemRequiresOnline());
		assertNull(status.enrolRequiresOnline());
		assertEquals(false, spendRefused());
		beat(withServerError()); // a failed heartbeat writes nothing
		assertEquals(0, saves);
	}

	@Test
	@DisplayName("Saved at the answer: one row per switch, read at once; the same value not written again")
	void savedAtTheAnswer() {
		beat(answer(true, true));
		assertEquals(Boolean.TRUE, rows.get(LoyaltySwitches.REDEEM).getGranted());
		assertEquals(Boolean.TRUE, rows.get(LoyaltySwitches.ENROL).getGranted());
		assertEquals(Boolean.TRUE, status.redeemRequiresOnline());
		assertEquals(Boolean.TRUE, status.enrolRequiresOnline());
		assertEquals(true, spendRefused());
		beat(answer(true, true));
		assertEquals(2, saves, "written only when it changes");
	}

	@Test
	@DisplayName("Overwritten by every later answer, in both directions (off at the head office: no longer applied)")
	void overwritten() {
		beat(answer(true, false));
		assertEquals(true, spendRefused());
		beat(answer(false, true));
		assertEquals(Boolean.FALSE, status.redeemRequiresOnline());
		assertEquals(Boolean.TRUE, status.enrolRequiresOnline());
		assertEquals(false, spendRefused(), "turned off at the head office: the store spends again");
		beat(answer(true, false));
		assertEquals(Boolean.TRUE, status.redeemRequiresOnline());
		assertEquals(Boolean.FALSE, status.enrolRequiresOnline());
		beat(answer(null, null)); // an older head office (no field): the saved values kept
		assertEquals(Boolean.TRUE, status.redeemRequiresOnline());
	}

	@Test
	@DisplayName("Read after a restart with no answer yet (the head office unreachable): the saved switch still applies")
	void afterARestart() throws Exception {
		beat(answer(true, true));
		restart();
		beat(withServerError());
		assertEquals(Boolean.TRUE, status.redeemRequiresOnline());
		assertEquals(Boolean.TRUE, status.enrolRequiresOnline());
		assertEquals(true, spendRefused(), "before L1: null after a restart, the spend allowed offline");
	}

	@Test
	@DisplayName("On every linked store (the rows are read only while linked)")
	void condition() {
		assertEquals(Installation.LINKED_TO_HEAD_OFFICE,
				LoyaltySwitches.class.getAnnotation(ConditionalOnInstallation.class).value());
	}
}
