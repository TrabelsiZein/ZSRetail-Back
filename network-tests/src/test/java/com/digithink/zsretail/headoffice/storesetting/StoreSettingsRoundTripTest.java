package com.digithink.zsretail.headoffice.storesetting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestTemplate;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatAnswerDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.enumeration.ConfigType;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.GeneralSetupChangeListener;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.service.TaxStampRule;
import com.digithink.zsretail.core.storesetting.StoreSettingRefusal;
import com.digithink.zsretail.core.support.JpaContext;
import com.digithink.zsretail.erp.api.GeneralSetupValueCheck;
import com.digithink.zsretail.headoffice.controller.HeadOfficeHeartbeatAPI;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.service.CopiesDownFeed;
import com.digithink.zsretail.headoffice.service.StoreService;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.dto.HeadOfficeCallResult;
import com.digithink.zsretail.store.holink.dto.PullAnswer;
import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;
import com.digithink.zsretail.store.holink.repository.DownCursorRepository;
import com.digithink.zsretail.store.holink.repository.LinkExchangeRepository;
import com.digithink.zsretail.store.holink.scheduler.CopiesDownJob;
import com.digithink.zsretail.store.holink.scheduler.HeartbeatJob;
import com.digithink.zsretail.store.holink.service.CopiesDownPuller;
import com.digithink.zsretail.store.holink.service.DownRecordLog;
import com.digithink.zsretail.store.holink.service.HeadOfficeLinkStatus;
import com.digithink.zsretail.store.holink.service.LinkExchangeLog;
import com.digithink.zsretail.store.holink.service.StoreSettingsDownHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 3.12.0 (ZEN): the settings from the head office's page to the stores and back. Both sides are real, each on its own H2
 * database: the page's API, the feed, the heartbeat, the puller, the handler, the store's settings. Only the HTTP between them is a
 * mock that calls the head office.
 */
class StoreSettingsRoundTripTest {

	private static final String DAYS = "MAX_DAYS_FOR_RETURN";
	private static final String IMAGES = "POS_SHOW_IMAGES";

	/** Refuses 77 days, as a rule of the store would; and fails as a database would, on demand. */
	private static final class Check implements GeneralSetupValueCheck {
		private boolean broken;

		@Override
		public void check(String code, String value) {
			if (broken && IMAGES.equals(code)) {
				throw new IllegalArgumentException("deadlock " + System.nanoTime());
			}
			if (DAYS.equals(code) && "77".equals(value)) {
				throw new IllegalStateException("77 days refused here");
			}
		}
	}

	/** One store: its database, its link. */
	private final class StoreSide {
		private final String code;
		private final AnnotationConfigApplicationContext context;
		private final List<String> events = new ArrayList<>();
		private final Check check = new Check();
		private final List<HeadOfficeHeartbeatDTO> told = new ArrayList<>();
		private String version = "3.12.0";
		private boolean offline;
		/** A build of before: no handler, and its JSON has none of the new fields. */
		private boolean older;
		private int pulls;
		private StoreSettingsDownHandler handler;
		private HeartbeatJob heartbeat;
		private CopiesDownJob copiesDown;

		StoreSide(String code) {
			this.code = code;
			Map<String, Object> file = new HashMap<>();
			file.put("node.type", "STORE");
			file.put("headoffice.url", "http://ho/api");
			file.put("headoffice.api-key", "k");
			class Journal implements GeneralSetupChangeListener {
				@Override
				public void changed(String setting, String before, String after) {
					events.add(setting + " " + before + " -> " + after);
				}

				@Override
				public void changedByHeadOffice(String setting, String before, String after) {
					events.add("HO " + setting + " " + before + " -> " + after);
				}
			}
			context = JpaContext.start("settings_" + code, "store", file, CurrentUserProvider.class, new Journal(), check,
					GeneralSetupService.class,
					TaxStampRule.class, DownRecordLog.class, StoreSettingsDownHandler.class);
			row(DAYS, "10", ConfigType.NUMBER);
			row(IMAGES, "true", ConfigType.BOOLEAN);
			row("ENABLE_TAX_STAMP", "true", ConfigType.BOOLEAN);
			row("TAX_STAMP_VALUE_MILLIMES", "100", ConfigType.NUMBER);
			row("DEFAULT_LOCATION", code, ConfigType.STRING);
			start();
		}

		private void row(String setting, String value, ConfigType type) {
			GeneralSetup row = new GeneralSetup();
			row.setCode(setting);
			row.setValeur(value);
			row.setConfigType(type);
			context.getBean(GeneralSetupRepository.class).save(row);
		}

		String value(String setting) {
			return context.getBean(GeneralSetupRepository.class).findByCode(setting).get().getValeur();
		}

		/** The store's administrator, on the General setup page. */
		void change(String setting, String value) {
			GeneralSetup sent = new GeneralSetup();
			GeneralSetup row = context.getBean(GeneralSetupRepository.class).findByCode(setting).get();
			sent.setValeur(value);
			sent.setDescription(row.getDescription());
			SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("amira", "-"));
			try {
				context.getBean(GeneralSetupService.class).updateFromAdmin(row.getId(), sent, null);
			} catch (Exception e) {
				throw new IllegalStateException(e);
			} finally {
				SecurityContextHolder.clearContext(); // the link's thread has no user, as in the application
			}
		}

		List<String> sources() {
			return context.getBean(JdbcTemplate.class).queryForList(
					"select source from general_setup_change_log order by id", String.class);
		}

		/** The link after a start: nothing remembered but the database. */
		void start() {
			handler = new StoreSettingsDownHandler(context.getBean(GeneralSetupService.class),
					context.getBean(GeneralSetupRepository.class), context.getBean(DownRecordLog.class),
					context.getBean(com.digithink.zsretail.store.holink.repository.DownRecordRepository.class),
					context.getBean(DownCursorRepository.class), context.getBean(PlatformTransactionManager.class));
			HeadOfficeClient client = client();
			LinkExchangeLog exchanges = new LinkExchangeLog(mock(LinkExchangeRepository.class),
					TransactionOperations.withoutTransaction(), 30);
			CopiesDownPuller puller = new CopiesDownPuller(client, Collections.singletonList(handler),
					context.getBean(DownCursorRepository.class), exchanges,
					new TransactionTemplate(context.getBean(PlatformTransactionManager.class)));
			copiesDown = new CopiesDownJob(puller, 1800);
			heartbeat = new HeartbeatJob(client, new HeadOfficeLinkStatus(), exchanges, 180);
			if (!older) {
				ReflectionTestUtils.setField(heartbeat, "storeSettings", new StaticListableBeanFactory(
						Collections.singletonMap("one", handler)).getBeanProvider(StoreSettingsDownHandler.class));
			}
			ReflectionTestUtils.setField(heartbeat, "copiesDown", new StaticListableBeanFactory(
					Collections.singletonMap("one", puller)).getBeanProvider(CopiesDownPuller.class));
		}

		private HeadOfficeClient client() {
			RestTemplate rest = new RestTemplate();
			MockRestServiceServer.bindTo(rest).build().expect(ExpectedCount.manyTimes(), requestTo("http://ho/api/ho/heartbeat"))
					.andRespond(request -> {
						if (offline) {
							throw new java.net.ConnectException("connection refused");
						}
						ObjectMapper json = new ObjectMapper();
						ObjectNode sent = (ObjectNode) json.readTree(((MockClientHttpRequest) request).getBodyAsString());
						HeadOfficeHeartbeatDTO body = json.treeToValue(sent, HeadOfficeHeartbeatDTO.class);
						told.add(body);
						HeadOfficeHeartbeatAnswerDTO answer = new TransactionTemplate(office.getBean(PlatformTransactionManager.class))
								.execute(status -> heartbeatApi().heartbeat(store(code), body));
						return withSuccess(json.writeValueAsString(answer), MediaType.APPLICATION_JSON).createResponse(request);
					});
			ApplicationModeService mode = new ApplicationModeService();
			ReflectionTestUtils.setField(mode, "environment", new MockEnvironment().withProperty("node.type", "STORE")
					.withProperty("headoffice.url", "http://ho/api").withProperty("headoffice.api-key", "k"));
			ReflectionTestUtils.invokeMethod(mode, "initOwnership");
			HeadOfficeClient real = spy(new HeadOfficeClient(rest, context.getBean(GeneralSetupService.class), "http://ho/api", "k",
					version, mode));
			if (!older) {
				ReflectionTestUtils.setField(real, "storeSettings", new StaticListableBeanFactory(
						Collections.singletonMap("one", handler)).getBeanProvider(StoreSettingsDownHandler.class));
			}
			doAnswer(call -> {
				pulls++;
				return offline ? PullAnswer.failed(HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "connection refused"))
						: PullAnswer.delivered(office.getBean(CopiesDownFeed.class).pull(store(code), "store_settings",
								call.getArgument(1), call.getArgument(2)));
			}).when(real).pull(eq(DataDomain.STORE_SETTINGS), any(), anyInt());
			return real;
		}

		/** Heartbeats until the store does not ask for another at once; how many. */
		int beat() {
			int count = 1;
			while (heartbeat.run().isRunAgainSoon()) {
				assertTrue(++count < 6, "endless");
			}
			return count;
		}

		/** What the head office's page says: "STATE", then its lines. */
		String shown() {
			StoreSettingsState state = ((List<?>) api().stores().getBody()).stream().map(StoreSettingsState.class::cast)
					.filter(one -> one.getCode().equals(code)).findFirst().get();
			List<String> lines = new ArrayList<>();
			state.getDifferent().forEach(line -> lines.add("different " + line.getCode() + " " + line.getHeadOfficeValue() + "/"
					+ line.getStoreValue()));
			state.getRefused().forEach(line -> lines.add("refused " + line.getCode() + " " + line.getHeadOfficeValue() + "/"
					+ line.getStoreValue() + " " + line.getReason()));
			state.getWaiting().forEach(line -> lines.add("waiting " + line.getCode() + " " + line.getHeadOfficeValue() + "/"
					+ line.getStoreValue()));
			return state.getState() + (lines.isEmpty() ? "" : " " + String.join(", ", lines));
		}
	}

	private AnnotationConfigApplicationContext office;
	private final CurrentUserProvider users = mock(CurrentUserProvider.class);
	private final List<StoreSide> opened = new ArrayList<>();
	/** storesettings.enabled is not true at the head office, or a head office of before: nothing of it in the answer. */
	private boolean hidden;

	@BeforeEach
	void setUp() {
		when(users.getCurrentUserName()).thenReturn("zen");
		when(users.currentUserHasPermission(anyString())).thenReturn(true);
		Map<String, Object> file = new HashMap<>();
		file.put("node.type", "HEAD_OFFICE");
		file.put("storesettings.enabled", "true");
		office = JpaContext.start("settings_office", "headoffice", file, users, CopiesDownFeed.class, HoStoreSettings.class,
				HoStoreSettingAPI.class);
	}

	@AfterEach
	void tearDown() {
		opened.forEach(one -> one.context.close());
		office.close();
	}

	private StoreSide open(String code) {
		StoreSide one = new StoreSide(code);
		opened.add(one);
		return one;
	}

	private HoStoreSettingAPI api() {
		return office.getBean(HoStoreSettingAPI.class);
	}

	private HeadOfficeHeartbeatAPI heartbeatApi() {
		StoreService stores = new StoreService();
		ReflectionTestUtils.setField(stores, "storeRepository", office.getBean(StoreRepository.class));
		HeadOfficeHeartbeatAPI api = new HeadOfficeHeartbeatAPI(stores);
		if (!hidden) {
			ReflectionTestUtils.setField(api, "storeSettings", office.getBean(HoStoreSettings.class));
		}
		return api;
	}

	private Store store(String code) {
		StoreRepository stores = office.getBean(StoreRepository.class);
		return stores.findByCodeIgnoreCase(code).orElseGet(() -> {
			Store store = new Store();
			store.setCode(code);
			store.setName("Store " + code);
			store.setApiKeyHash("hash-" + code);
			return stores.save(store);
		});
	}

	private ResponseEntity<?> set(String code, String value) {
		HoStoreSettingAPI.Value body = new HoStoreSettingAPI.Value();
		body.setValue(value);
		return api().change(code, body);
	}

	private void setOk(String code, String value) {
		assertEquals(200, set(code, value).getStatusCodeValue());
	}

	private static String refusal(ResponseEntity<?> answer) {
		return answer.getStatusCodeValue() + " " + ((Map<?, ?>) answer.getBody()).get("code");
	}

	private Map<?, ?> line(String code) {
		return ((List<?>) api().list().getBody()).stream().map(Map.class::cast).filter(one -> code.equals(one.get("code")))
				.findFirst().get();
	}

	@Test
	@DisplayName("Nothing set: nothing sent. One setting changed: only that one, at every store, once in the change log and the"
			+ " events; then the head office knows it and no store tells its settings again")
	void onlyTheSettingChanged() {
		StoreSide one = open("S1");
		StoreSide two = open("S2");
		assertEquals(2, one.beat(), "the second tells the settings of the store");
		assertEquals(0, one.pulls);
		assertEquals("UP_TO_DATE", one.shown());
		assertEquals(Boolean.FALSE, line(DAYS).get("set"));
		assertEquals(36, ((List<?>) api().list().getBody()).size());

		setOk(DAYS, "30");
		assertEquals("waiting MAX_DAYS_FOR_RETURN 30/10", one.shown().substring("WAITING ".length()));
		one.beat();
		two.beat();
		for (StoreSide store : Arrays.asList(one, two)) {
			assertEquals("30", store.value(DAYS));
			assertEquals("true", store.value(IMAGES));
			assertEquals(Collections.singletonList("HO MAX_DAYS_FOR_RETURN 10 -> 30"), store.events);
			assertEquals(Collections.singletonList("HEAD_OFFICE"), store.sources());
			assertEquals(1, store.pulls);
			assertEquals("UP_TO_DATE", store.shown());
		}
		one.told.clear();
		assertEquals(1, one.beat());
		assertNull(one.told.get(0).getStoreSettings(), "nothing changed: nothing told");
		one.copiesDown.run();
		assertEquals(Collections.singletonList("HO MAX_DAYS_FOR_RETURN 10 -> 30"), one.events);
	}

	@Test
	@DisplayName("The last change wins: the store changes after the head office and keeps its value, whatever is pulled again; the head"
			+ " office's next change replaces it; send again puts its value back everywhere")
	void theLastChangeWins() {
		StoreSide one = open("S1");
		one.beat();
		setOk(DAYS, "30");
		one.beat();
		one.change(DAYS, "15");
		one.beat();
		assertEquals("DIFFERENT different MAX_DAYS_FOR_RETURN 30/15", one.shown());
		assertEquals(1L, ((Map<?, ?>) line(DAYS).get("stores")).get("different"));

		one.context.getBean(DownCursorRepository.class).deleteAll(); // everything received again
		one.start();
		one.beat();
		one.copiesDown.run();
		assertEquals("15", one.value(DAYS), "a change received is never applied twice");
		setOk(IMAGES, "false"); // another setting: this one only
		one.beat();
		assertEquals("15", one.value(DAYS));
		assertEquals("false", one.value(IMAGES));
		setOk(DAYS, "30"); // the value it has already: nothing is sent
		one.beat();
		assertEquals("15", one.value(DAYS));

		assertEquals(200, api().sendAgain(DAYS).getStatusCodeValue());
		assertEquals("WAITING waiting MAX_DAYS_FOR_RETURN 30/15", one.shown());
		one.beat();
		assertEquals("30", one.value(DAYS));
		assertEquals("UP_TO_DATE", one.shown());

		one.change(DAYS, "20");
		one.beat();
		setOk(DAYS, "40"); // the store, then the head office
		one.beat();
		assertEquals("40", one.value(DAYS));
		assertEquals(Arrays.asList("HEAD_OFFICE", "ADMIN_UI", "HEAD_OFFICE", "HEAD_OFFICE", "ADMIN_UI", "HEAD_OFFICE"), one.sources());
	}

	@Test
	@DisplayName("Offline, then back: the last value of each setting missed, applied once; the store works meanwhile, a start included")
	void offlineThenBack() {
		StoreSide one = open("S1");
		one.beat();
		one.offline = true;
		setOk(DAYS, "30");
		setOk(DAYS, "45"); // two changes in a row
		setOk(IMAGES, "false");
		one.beat();
		one.copiesDown.run();
		assertEquals("10", one.value(DAYS));
		one.change("TAX_STAMP_VALUE_MILLIMES", "600");
		one.start();
		one.beat();
		one.offline = false;
		one.beat();
		assertEquals("45", one.value(DAYS));
		assertEquals("false", one.value(IMAGES));
		assertEquals("600", one.value("TAX_STAMP_VALUE_MILLIMES"), "never set at the head office");
		assertEquals(Arrays.asList("HO MAX_DAYS_FOR_RETURN 10 -> 45", "HO POS_SHOW_IMAGES true -> false",
				"TAX_STAMP_VALUE_MILLIMES 100 -> 600"), one.events.stream().sorted().collect(Collectors.toList()));
		assertEquals("UP_TO_DATE", one.shown());
	}

	@Test
	@DisplayName("A new store receives every value set, once; then it may change them")
	void newStore() {
		setOk(DAYS, "30");
		setOk(IMAGES, "false");
		StoreSide late = open("S9");
		late.beat();
		assertEquals("30", late.value(DAYS));
		assertEquals("false", late.value(IMAGES));
		late.change(IMAGES, "true");
		late.beat();
		late.copiesDown.run();
		assertEquals("true", late.value(IMAGES));
		assertEquals("DIFFERENT different POS_SHOW_IMAGES false/true", late.shown());
	}

	@Test
	@DisplayName("A setting refused by the store: said with its reason, the others applied, not tried again; the next change clears it")
	void refused() {
		StoreSide one = open("S1");
		one.beat();
		setOk(DAYS, "77");
		setOk("SELLER_MODE", "MANDATORY"); // a store without the sellers has no such row
		setOk(IMAGES, "false");
		one.beat();
		assertEquals("10", one.value(DAYS));
		assertEquals("false", one.value(IMAGES));
		assertEquals("REFUSED refused MAX_DAYS_FOR_RETURN 77/10 REFUSED, refused SELLER_MODE MANDATORY/null SETTING_ABSENT",
				one.shown());
		int pulls = one.pulls;
		assertEquals(1, one.beat());
		assertEquals(pulls, one.pulls, "refused once, not asked again");
		assertEquals(Collections.singletonList("HO POS_SHOW_IMAGES true -> false"), one.events);
		setOk(DAYS, "60");
		one.beat();
		assertEquals("60", one.value(DAYS));
		assertEquals("REFUSED refused SELLER_MODE MANDATORY/null SETTING_ABSENT", one.shown());
	}

	@Test
	@DisplayName("A technical error on one setting: the others applied once, this one tried again at each heartbeat; what the store"
			+ " changed meanwhile on the others stays; one quick heartbeat, no endless loop")
	void technicalError() {
		StoreSide one = open("S1");
		one.beat();
		one.check.broken = true;
		setOk(DAYS, "30");
		setOk(IMAGES, "false");
		one.beat();
		assertEquals("30", one.value(DAYS));
		assertEquals("true", one.value(IMAGES));
		assertEquals("REFUSED refused POS_SHOW_IMAGES false/true TECHNICAL_ERROR", one.shown());
		one.change(DAYS, "12");
		one.beat();
		assertEquals("12", one.value(DAYS));
		assertEquals(1, one.beat(), "the same error tells nothing new");
		one.check.broken = false;
		one.beat();
		assertEquals("false", one.value(IMAGES));
		assertEquals("12", one.value(DAYS));
		assertEquals("DIFFERENT different MAX_DAYS_FOR_RETURN 30/12", one.shown());
	}

	@Test
	@DisplayName("A code this store does not know (a newer head office): reported and skipped, never written, even for a row it has")
	void unknownCode() {
		StoreSide one = open("S1");
		one.beat();
		setOk(DAYS, "30");
		office.getBean(JdbcTemplate.class).update("update ho_store_setting set code = 'DEFAULT_LOCATION', setting_value = 'X'");
		office.getBean(JdbcTemplate.class).update("update ho_down_change set record_code = 'DEFAULT_LOCATION' where domain = 'STORE_SETTINGS'");
		one.beat();
		assertEquals("S1", one.value("DEFAULT_LOCATION"));
		assertEquals("10", one.value(DAYS));
		assertEquals(StoreSettingRefusal.UNKNOWN_SETTING, one.told.stream().map(HeadOfficeHeartbeatDTO::getStoreSettings)
				.filter(told -> told != null && !told.getRefused().isEmpty()).findFirst().get().getRefused().get("DEFAULT_LOCATION")
				.getReason());
	}

	@Test
	@DisplayName("A store of before 3.12.0: its heartbeat works, it receives nothing and the page says it is too old; updated, it"
			+ " receives everything")
	void olderStore() {
		setOk(DAYS, "30");
		StoreSide old = open("S1");
		old.older = true;
		old.version = "3.11.0";
		old.start();
		assertEquals(1, old.beat());
		assertEquals("TOO_OLD", old.shown());
		assertEquals("10", old.value(DAYS));
		old.older = false;
		old.version = "3.12.0";
		old.start();
		old.beat();
		assertEquals("30", old.value(DAYS));
		assertEquals("UP_TO_DATE", old.shown());
	}

	@Test
	@DisplayName("The function off at the head office (or a head office of before): nothing told, nothing pulled, the store keeps its"
			+ " values; on again, it goes on")
	void hidden() {
		StoreSide one = open("S1");
		setOk(DAYS, "30");
		one.beat();
		hidden = true;
		setOk(DAYS, "50");
		one.change(IMAGES, "false");
		one.told.clear();
		int pulls = one.pulls;
		one.beat();
		one.beat();
		one.copiesDown.run();
		assertEquals(pulls, one.pulls);
		assertNull(one.told.get(1).getStoreSettings());
		assertEquals("30", one.value(DAYS));
		hidden = false;
		one.beat();
		assertEquals("50", one.value(DAYS));
	}

	@Test
	@DisplayName("The store keeps the last value received of each setting, applied, refused or changed since; nothing of a head office"
			+ " that no longer sends any")
	void lastReceivedKept() {
		StoreSide one = open("S1");
		one.beat();
		assertEquals(Collections.emptyMap(), one.handler.lastReceived());
		setOk(DAYS, "30");
		setOk(IMAGES, "false");
		one.beat();
		one.change(DAYS, "15");
		assertEquals("{MAX_DAYS_FOR_RETURN=30, POS_SHOW_IMAGES=false}", one.handler.lastReceived().toString());
		setOk(DAYS, "77");
		one.beat();
		assertEquals("15 77", one.value(DAYS) + " " + one.handler.lastReceived().get(DAYS), "refused, received all the same");
		setOk(DAYS, "");
		one.offline = true;
		one.beat();
		one.start();
		assertEquals("77", one.handler.lastReceived().get(DAYS), "offline, after a start: the last one received");
		one.offline = false;
		one.beat();
		assertEquals("", one.handler.lastReceived().get(DAYS));
		hidden = true;
		one.beat();
		assertEquals(Collections.emptyMap(), one.handler.lastReceived());
	}

	@Test
	@DisplayName("The stamp's amount kept in memory follows the head office's value at once")
	void listeners() {
		StoreSide one = open("S1");
		one.beat();
		com.digithink.zsretail.core.model.Item stamp = new com.digithink.zsretail.core.model.Item();
		stamp.setItemCode(TaxStampRule.ITEM_CODE);
		stamp.setName("Timbre");
		one.context.getBean(com.digithink.zsretail.core.repository.ItemRepository.class).save(stamp);
		TaxStampRule rule = one.context.getBean(TaxStampRule.class);
		assertEquals(0.1, rule.amount());
		setOk("TAX_STAMP_VALUE_MILLIMES", "1000");
		one.beat();
		assertEquals(1.0, rule.amount());
	}

	@Test
	@DisplayName("The head office's database restored from a backup: a new change still reaches a store that had later ones")
	void headOfficeRestored() {
		StoreSide one = open("S1");
		setOk(DAYS, "30");
		setOk(DAYS, "31");
		setOk(IMAGES, "false");
		one.beat();
		JdbcTemplate jdbc = office.getBean(JdbcTemplate.class);
		jdbc.update("delete from ho_down_change where record_code = ?", IMAGES);
		jdbc.update("delete from ho_store_setting where code = ?", IMAGES);
		jdbc.update("update ho_down_change set change_version = 1");
		jdbc.update("update ho_down_sequence set last_version = 1");
		jdbc.update("update ho_store_setting set setting_value = '30', revision = revision - 5000");
		one.change(DAYS, "15");
		one.beat();
		assertEquals("15", one.value(DAYS), "the old change comes again and is not applied");
		setOk(DAYS, "32");
		one.beat();
		assertEquals("32", one.value(DAYS));
	}

	@Test
	@DisplayName("The API: refusals with a code, and nothing without the right")
	void refusalsAndRights() {
		assertEquals("400 INVALID_VALUE", refusal(set(DAYS, "-1")));
		assertEquals("404 UNKNOWN_SETTING", refusal(set("DEFAULT_LOCATION", "S1")));
		assertEquals("404 UNKNOWN_SETTING", refusal(api().sendAgain("NOPE")));
		assertEquals("409 NOT_SET", refusal(api().sendAgain(DAYS)));
		setOk(DAYS, "");
		assertEquals("", line(DAYS).get("value"));
		assertEquals("zen", line(DAYS).get("changedBy"));
		assertEquals(Boolean.TRUE, line(DAYS).get("set"));
		when(users.currentUserHasPermission("write:admin-headoffice-store-settings")).thenReturn(false);
		assertEquals("403 FORBIDDEN", refusal(set(DAYS, "1")));
		assertEquals("403 FORBIDDEN", refusal(api().sendAgain(DAYS)));
		assertEquals(200, api().stores().getStatusCodeValue());
		when(users.currentUserHasPermission(anyString())).thenReturn(false);
		assertEquals("403 FORBIDDEN", refusal(api().list()));
		assertEquals("403 FORBIDDEN", refusal(api().stores()));
		assertFalse(office.getBean(HoStoreSettings.class).all().isEmpty());
	}
}
