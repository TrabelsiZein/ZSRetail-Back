package com.digithink.zsretail.headoffice.storesetting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.client.RestTemplate;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.dto.CompanyInformationDTO;
import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatAnswerDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.link.dto.StoreSettingDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.repository.CompanyInformationRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.CompanyInformationService;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.support.JpaContext;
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
import com.digithink.zsretail.store.holink.repository.DownRecordRepository;
import com.digithink.zsretail.store.holink.repository.LinkExchangeRepository;
import com.digithink.zsretail.store.holink.scheduler.HeartbeatJob;
import com.digithink.zsretail.store.holink.service.CompanyInfoDownHandler;
import com.digithink.zsretail.store.holink.service.CopiesDownPuller;
import com.digithink.zsretail.store.holink.service.DownRecordLog;
import com.digithink.zsretail.store.holink.service.HeadOfficeLinkStatus;
import com.digithink.zsretail.store.holink.service.LinkExchangeLog;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.13.0: the company information from the head office's page to the stores and back. Both sides are real, each on its own H2
 * database: the page's API, the feed, the heartbeat, the puller, the handler, the store's row. Only the HTTP between them is a mock
 * that calls the head office.
 */
class CompanyInfoRoundTripTest {

	private static final ObjectMapper JSON = new ObjectMapper();
	/** 2 MB, as the page takes it. */
	private static final String BIG_LOGO = "data:image/png;base64," + String.join("", Collections.nCopies(2_796_204 / 4, "QUJD"));

	/** One store: its database, its link. */
	private final class StoreSide {
		private final String code;
		private final AnnotationConfigApplicationContext context;
		private final List<String> events = new ArrayList<>();
		private final List<String> sent = new ArrayList<>();
		private final List<String> answered = new ArrayList<>();
		private final List<Integer> pulledBytes = new ArrayList<>();
		private String version = "3.13.0";
		private boolean offline;
		private boolean broken;
		private CompanyInfoDownHandler handler;
		private HeartbeatJob heartbeat;

		StoreSide(String code) {
			this.code = code;
			Map<String, Object> file = new HashMap<>();
			file.put("node.type", "STORE");
			file.put("headoffice.url", "http://ho/api");
			file.put("headoffice.api-key", "k");
			context = JpaContext.start("company_" + code, "store", file, CompanyInformationService.class, DownRecordLog.class);
			company().ensureExists();
			CompanyInformationDTO first = new CompanyInformationDTO();
			first.setCompanyName("Boutique " + code);
			first.setMatriculeFiscal("MF-" + code);
			first.setPhone("71 000 000");
			first.setCity("Tunis");
			company().update(first, "amira");
			start();
		}

		CompanyInformationService company() {
			return context.getBean(CompanyInformationService.class);
		}

		CompanyInformationDTO now() {
			return company().get();
		}

		/** The store's administrator, on the Company Information page opened with {@code page}: only these fields. */
		void save(CompanyInformationDTO page, String... fields) {
			page.setFields(fields.length == 0 ? null : Arrays.asList(fields));
			company().update(page, "amira");
		}

		/** The link after a start: nothing remembered but the database. */
		void start() {
			CompanyInformationService service = spy(new CompanyInformationService(context.getBean(CompanyInformationRepository.class)));
			doAnswer(call -> {
				if (broken) {
					throw new IllegalArgumentException("deadlock");
				}
				return call.callRealMethod();
			}).when(service).receive(anyMap());
			AdminEvents journal = mock(AdminEvents.class);
			doAnswer(call -> {
				events.addAll(Collections.singletonList(String.join(" ; ", AdminEvents.changes(call.getArgument(0), call.getArgument(1)))));
				return null;
			}).when(journal).companyInfoReceived(anyMap(), anyMap());
			handler = new CompanyInfoDownHandler(service, context.getBean(DownRecordLog.class),
					context.getBean(DownRecordRepository.class), context.getBean(DownCursorRepository.class),
					context.getBean(PlatformTransactionManager.class), provider(journal, AdminEvents.class));
			HeadOfficeClient client = client();
			LinkExchangeLog exchanges = new LinkExchangeLog(mock(LinkExchangeRepository.class),
					TransactionOperations.withoutTransaction(), 30);
			CopiesDownPuller puller = new CopiesDownPuller(client, Collections.singletonList(handler),
					context.getBean(DownCursorRepository.class), exchanges,
					new TransactionTemplate(context.getBean(PlatformTransactionManager.class)));
			heartbeat = new HeartbeatJob(client, new HeadOfficeLinkStatus(), exchanges, 180);
			ReflectionTestUtils.setField(heartbeat, "companyInfo", provider(handler, CompanyInfoDownHandler.class));
			ReflectionTestUtils.setField(heartbeat, "copiesDown", provider(puller, CopiesDownPuller.class));
		}

		private HeadOfficeClient client() {
			RestTemplate rest = new RestTemplate();
			MockRestServiceServer.bindTo(rest).build().expect(ExpectedCount.manyTimes(), requestTo("http://ho/api/ho/heartbeat"))
					.andRespond(request -> {
						if (offline) {
							throw new java.net.ConnectException("connection refused");
						}
						String body = ((MockClientHttpRequest) request).getBodyAsString();
						sent.add(body);
						HeadOfficeHeartbeatAnswerDTO answer = heartbeatApi().heartbeat(store(code),
								JSON.readValue(body, HeadOfficeHeartbeatDTO.class));
						answered.add(JSON.writeValueAsString(answer));
						return withSuccess(JSON.writeValueAsString(answer), MediaType.APPLICATION_JSON).createResponse(request);
					});
			ApplicationModeService mode = new ApplicationModeService();
			ReflectionTestUtils.setField(mode, "environment", new MockEnvironment().withProperty("node.type", "STORE")
					.withProperty("headoffice.url", "http://ho/api").withProperty("headoffice.api-key", "k"));
			ReflectionTestUtils.invokeMethod(mode, "initOwnership");
			GeneralSetupService setup = mock(GeneralSetupService.class);
			when(setup.findValueByCode("DEFAULT_LOCATION")).thenReturn(code);
			HeadOfficeClient real = spy(new HeadOfficeClient(rest, setup, "http://ho/api", "k", version, mode));
			ReflectionTestUtils.setField(real, "companyInfo", provider(handler, CompanyInfoDownHandler.class));
			doAnswer(call -> {
				if (offline) {
					return PullAnswer.failed(HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "connection refused"));
				}
				com.digithink.zsretail.core.link.dto.CopiesDownAnswerDTO page = office.getBean(CopiesDownFeed.class).pull(store(code),
						"company_info", call.getArgument(1), call.getArgument(2));
				pulledBytes.add(JSON.writeValueAsString(page).length());
				return PullAnswer.delivered(page);
			}).when(real).pull(eq(DataDomain.COMPANY_INFO), any(), anyInt());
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

		StoreSettingsState state() {
			return ((List<?>) api().stores().getBody()).stream().map(StoreSettingsState.class::cast)
					.filter(one -> one.getCode().equals(code)).findFirst().get();
		}

		/** What the head office's page says: "STATE", then its lines. */
		String shown() {
			StringBuilder text = new StringBuilder(state().getState().name());
			state().getDifferent().forEach(line -> text.append(" different ").append(line.getCode()).append(' ')
					.append(line.getHeadOfficeValue()).append('/').append(line.getStoreValue()));
			state().getRefused().forEach(line -> text.append(" refused ").append(line.getCode()).append(' ').append(line.getReason()));
			state().getWaiting().forEach(line -> text.append(" waiting ").append(line.getCode()));
			return text.toString();
		}
	}

	private static <T> org.springframework.beans.factory.ObjectProvider<T> provider(T bean, Class<T> type) {
		return new StaticListableBeanFactory(Collections.singletonMap("one", bean)).getBeanProvider(type);
	}

	private AnnotationConfigApplicationContext office;
	private final CurrentUserProvider users = mock(CurrentUserProvider.class);
	private final List<StoreSide> opened = new ArrayList<>();
	/** companyinfo.enabled is not true at the head office, or a head office of before. */
	private boolean hidden;

	@BeforeEach
	void setUp() {
		when(users.getCurrentUserName()).thenReturn("para");
		when(users.currentUserHasPermission(anyString())).thenReturn(true);
		Map<String, Object> file = new HashMap<>();
		file.put("node.type", "HEAD_OFFICE");
		file.put("headoffice.supply.source", "NONE");
		file.put("companyinfo.enabled", "true");
		office = JpaContext.start("company_office", "headoffice", file, users, CopiesDownFeed.class, HoCompanyInfos.class,
				HoCompanyInfoAPI.class, CompanyInformationService.class);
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

	private HoCompanyInfoAPI api() {
		return office.getBean(HoCompanyInfoAPI.class);
	}

	private HeadOfficeHeartbeatAPI heartbeatApi() {
		StoreService stores = new StoreService() { // as in the application: a transaction around the contact, none around the heartbeat
			@Override
			public void recordContact(Long id, HeadOfficeHeartbeatDTO heartbeat, LocalDateTime when) {
				new TransactionTemplate(office.getBean(PlatformTransactionManager.class))
						.executeWithoutResult(status -> super.recordContact(id, heartbeat, when));
			}
		};
		ReflectionTestUtils.setField(stores, "storeRepository", office.getBean(StoreRepository.class));
		HeadOfficeHeartbeatAPI api = new HeadOfficeHeartbeatAPI(stores);
		if (!hidden) {
			Field field = ReflectionUtils.findField(HeadOfficeHeartbeatAPI.class, "companyInfos");
			ReflectionUtils.makeAccessible(field);
			ReflectionUtils.setField(field, api, office.getBean(HoCompanyInfos.class));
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

	/** code, value, code, value... in one save. */
	private ResponseEntity<?> set(String... pairs) {
		Map<String, String> values = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) {
			values.put(pairs[i], pairs[i + 1]);
		}
		HoCompanyInfoAPI.Values body = new HoCompanyInfoAPI.Values();
		body.setValues(values);
		return api().change(body);
	}

	private void setOk(String... pairs) {
		ResponseEntity<?> answer = set(pairs);
		assertEquals(200, answer.getStatusCodeValue(), String.valueOf(answer.getBody()));
	}

	private static String refusal(ResponseEntity<?> answer) {
		return answer.getStatusCodeValue() + " " + ((Map<?, ?>) answer.getBody()).get("code");
	}

	private Map<?, ?> line(String code) {
		return ((List<?>) api().list().getBody()).stream().map(Map.class::cast).filter(one -> code.equals(one.get("code")))
				.findFirst().get();
	}

	@Test
	@DisplayName("Nothing set: nothing sent. Two fields saved together: these two alone, at every store, one event; the store's own"
			+ " fields and the head office's own company information unchanged")
	void onlyTheFieldsChanged() {
		StoreSide one = open("S1");
		StoreSide two = open("S2");
		assertEquals(2, one.beat(), "the second tells the company information of the store");
		assertTrue(one.pulledBytes.isEmpty());
		assertEquals("UP_TO_DATE", one.shown());
		assertEquals(9, ((List<?>) api().list().getBody()).size());

		setOk("companyName", " Para Fendri ", "bankName", "BIAT");
		assertEquals("WAITING waiting companyName waiting bankName", one.shown());
		one.beat();
		two.beat();
		for (StoreSide store : opened) {
			assertEquals("Para Fendri", store.now().getCompanyName());
			assertEquals("BIAT", store.now().getBankName());
			assertEquals("MF-" + store.code, store.now().getMatriculeFiscal());
			assertEquals("71 000 000", store.now().getPhone());
			assertEquals("Tunis", store.now().getCity());
			assertEquals(Collections.singletonList("Nom de la société : Boutique " + store.code + " → Para Fendri ; Banque : — → BIAT"),
					store.events);
			assertEquals("UP_TO_DATE", store.shown());
		}
		one.sent.clear();
		assertEquals(1, one.beat());
		assertFalse(one.sent.get(0).contains("companyInfo"), "nothing changed: nothing told");
		assertEquals("", String.valueOf(office.getBean(CompanyInformationService.class).get().getCompanyName()));

		int pulls = one.pulledBytes.size();
		setOk("companyName", "Para Fendri"); // the value it has
		one.beat();
		assertEquals(pulls, one.pulledBytes.size());
	}

	@Test
	@DisplayName("A logo of 2 MB: pulled once, never in a heartbeat, not again when another field changes; removed: none in the store")
	void logo() {
		StoreSide one = open("S1");
		one.beat();
		setOk("logoBase64", BIG_LOGO);
		one.beat();
		assertEquals(BIG_LOGO, one.now().getLogoBase64());
		assertEquals("UP_TO_DATE", one.shown());
		assertEquals(Collections.singletonList("Logo : — → nouvelle image"), one.events);
		assertTrue(one.pulledBytes.get(0) > 2_796_204);

		one.save(phone(one.now(), "71 111 111"), "phone");
		setOk("website", "parafendri.tn");
		one.beat();
		one.beat();
		assertEquals(2, one.pulledBytes.size());
		assertTrue(one.pulledBytes.get(1) < 1000, "the website alone: " + one.pulledBytes.get(1));
		one.sent.forEach(body -> assertTrue(body.length() < 5000, "a heartbeat of " + body.length()));
		one.answered.forEach(body -> assertTrue(body.length() < 5000, "an answer of " + body.length()));

		assertEquals(16, String.valueOf(line("logoBase64").get("value")).length(), "the list has the mark");
		assertEquals(BIG_LOGO, ((Map<?, ?>) api().logo().getBody()).get("value"));

		setOk("logoBase64", "");
		one.beat();
		assertEquals("", one.now().getLogoBase64());
		assertEquals("", ((Map<?, ?>) api().logo().getBody()).get("value"));
	}

	private static CompanyInformationDTO phone(CompanyInformationDTO page, String phone) {
		page.setPhone(phone);
		return page;
	}

	@Test
	@DisplayName("No lock, the last change wins: the store's change stays, is shown at both sides, until the head office's next one or"
			+ " \"send again\"")
	void lastChangeWins() {
		StoreSide one = open("S1");
		one.beat();
		setOk("companyName", "Para Fendri", "rib", "08 000");
		one.beat();
		assertTrue(one.handler.different().isEmpty());
		CompanyInformationDTO page = one.now();
		page.setCompanyName("Fendri Lac");
		one.save(page, "companyName");
		one.beat();
		assertEquals("DIFFERENT different companyName Para Fendri/Fendri Lac", one.shown());
		assertEquals(1L, ((Map<?, ?>) line("companyName").get("stores")).get("different"));
		assertEquals(Collections.singletonMap("companyName", "Para Fendri"), one.handler.different());

		setOk("rib", "08 111"); // another field
		one.start(); // and a restart of the store
		one.beat();
		assertEquals("Fendri Lac", one.now().getCompanyName());
		assertEquals("08 111", one.now().getRib());

		assertEquals(200, api().sendAgain("companyName").getStatusCodeValue());
		one.beat();
		assertEquals("Para Fendri", one.now().getCompanyName());
		assertEquals("UP_TO_DATE", one.shown());
	}

	@Test
	@DisplayName("A page of the store opened before a change arrived saves its phone only: the value of the head office stays")
	void pageOpenedBefore() {
		StoreSide one = open("S1");
		one.beat();
		CompanyInformationDTO page = one.now();
		setOk("companyName", "Para Fendri");
		one.beat();
		one.save(phone(page, "71 222 222"), "phone");
		assertEquals("Para Fendri", one.now().getCompanyName());
		assertEquals("71 222 222", one.now().getPhone());
		one.save(page); // a page of before: all its fields, as before
		assertEquals("Boutique S1", one.now().getCompanyName());
	}

	@Test
	@DisplayName("Offline: the last value of each field, once; a new store: every value set, one event")
	void offlineAndNew() {
		StoreSide one = open("S1");
		one.beat();
		one.offline = true;
		setOk("companyName", "A");
		setOk("companyName", "B", "country", "Tunisie");
		one.beat();
		assertEquals("Boutique S1", one.now().getCompanyName());
		one.offline = false;
		one.beat();
		assertEquals("B", one.now().getCompanyName());
		assertEquals(1, one.events.size());

		StoreSide late = open("S9");
		late.beat();
		assertEquals("B", late.now().getCompanyName());
		assertEquals("Tunisie", late.now().getCountry());
		assertEquals(1, late.events.size());
		assertEquals("UP_TO_DATE", late.shown());
	}

	@Test
	@DisplayName("An older store: told nothing it understands, shown too old. The switch off again: nothing announced, the values stay")
	void olderAndOff() {
		StoreSide old = open("S1");
		ReflectionTestUtils.setField(old.heartbeat, "companyInfo", null);
		HeadOfficeClient client = (HeadOfficeClient) ReflectionTestUtils.getField(old.heartbeat, "client");
		ReflectionTestUtils.setField(client, "companyInfo", null);
		ReflectionTestUtils.setField(client, "appVersion", "3.12.0");
		setOk("companyName", "Para Fendri");
		old.beat();
		assertEquals("TOO_OLD", old.shown());
		assertTrue(old.pulledBytes.isEmpty());

		StoreSide one = open("S2");
		one.beat();
		one.now();
		assertEquals("Para Fendri", one.now().getCompanyName());
		hidden = true;
		one.answered.clear();
		one.beat();
		assertFalse(one.answered.get(0).contains("companyInfo"));
		assertEquals("Para Fendri", one.now().getCompanyName());
		assertTrue(one.handler.different().isEmpty());
	}

	@Test
	@DisplayName("Refused at the head office: named, nothing of the save is kept; the rights; a field never set is not sent again")
	void refusals() {
		assertEquals("400 REQUIRED", refusal(set("website", "x.tn", "companyName", " ")));
		assertEquals("400 CHARACTERS_NOT_KEPT", refusal(set("country", "تونس")));
		assertEquals("404 UNKNOWN_FIELD", refusal(set("phone", "71")));
		assertEquals(Boolean.FALSE, line("website").get("set"));
		assertEquals("409 NOT_SET", refusal(api().sendAgain("rib")));
		assertEquals("404 UNKNOWN_FIELD", refusal(api().sendAgain("address")));

		when(users.currentUserHasPermission(anyString()))
				.thenAnswer(call -> "read:admin-headoffice-store-company-info".equals(call.getArgument(0)));
		assertEquals(200, api().list().getStatusCodeValue());
		assertEquals("403 FORBIDDEN", refusal(set("rib", "1")));
		assertEquals("403 FORBIDDEN", refusal(api().sendAgain("rib")));
		when(users.currentUserHasPermission(anyString())).thenReturn(false);
		for (ResponseEntity<?> read : Arrays.asList(api().list(), api().logo(), api().stores())) {
			assertEquals("403 FORBIDDEN", refusal(read));
		}
	}

	@Test
	@DisplayName("At the store: a field that is always its own, or one it does not know, is refused and the others applied; a technical"
			+ " failure is told and tried again")
	void refusedAtTheStore() {
		StoreSide one = open("S1");
		one.beat();
		one.handler.apply(Arrays.asList(JSON.valueToTree(new StoreSettingDTO("phone", "00", 5)),
				JSON.valueToTree(new StoreSettingDTO("slogan", "x", 5)), JSON.valueToTree(new StoreSettingDTO("rib", "08", 5))),
				Collections.emptyList());
		assertEquals("71 000 000", one.now().getPhone());
		assertEquals("08", one.now().getRib());
		assertNotNull(one.handler.report().getRefused().get("slogan"));
		assertNull(one.handler.lastReceived().get("phone"));

		one.broken = true;
		setOk("companyName", "Para Fendri");
		one.beat();
		assertEquals("Boutique S1", one.now().getCompanyName());
		assertEquals("REFUSED refused companyName TECHNICAL_ERROR", one.shown());
		one.broken = false;
		one.beat();
		assertEquals("Para Fendri", one.now().getCompanyName());
		assertEquals("UP_TO_DATE", one.shown());
	}
}
