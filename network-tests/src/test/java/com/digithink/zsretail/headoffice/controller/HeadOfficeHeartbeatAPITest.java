package com.digithink.zsretail.headoffice.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;

import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatAnswerDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficePingDTO;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.headoffice.enumeration.StoreKind;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.service.StoreService;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.dto.HeadOfficeCallResult;
import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Head office plan, task 1.4: POST /ho/heartbeat writes lastContact (head office clock) and appVersion by id, through
 * the repository's two-column update, never by saving the detached principal; the hash and the other fields stay as
 * they are. Blank version gives null, a long one is cut. Answers like GET /ho/ping. Plain JUnit with an in-memory
 * repository (no Spring context).
 */
class HeadOfficeHeartbeatAPITest {

	private static final String HASH = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
	private static final LocalDateTime UPDATED_AT = LocalDateTime.of(2026, 10, 1, 8, 0);

	/** The ho_store row, as in the database. */
	private Store row;
	private int saves;
	private final List<Object[]> contactUpdates = new ArrayList<>();
	private HeadOfficeHeartbeatAPI api;

	@BeforeEach
	void setUp() throws Exception {
		row = new Store();
		row.setId(1L);
		row.setCode("RS01");
		row.setName("Store Sousse");
		row.setKind(StoreKind.FRANCHISE);
		row.setActive(true);
		row.setApiKeyHash(HASH);
		row.setUpdatedAt(UPDATED_AT);

		StoreRepository repository = (StoreRepository) Proxy.newProxyInstance(StoreRepository.class.getClassLoader(),
				new Class<?>[] { StoreRepository.class }, (proxy, method, args) -> {
					switch (method.getName()) {
						case "findById":
							return Optional.ofNullable(row.getId().equals(args[0]) ? row : null);
						case "save":
							saves++;
							return args[0];
						case "findReported": // 3.10.0: what the store reported last
							return Collections.singletonList(
									new Object[] { row.getAppVersion(), row.getOwnerLoyalty(), row.getLoyaltyEnabled() });
						case "updateContact":
							// Same effect as the JPQL update: these columns of the row with this id (task 3.6: and the owners)
							contactUpdates.add(args);
							if (!row.getId().equals(args[0])) {
								return 0;
							}
							row.setLastContact((LocalDateTime) args[1]);
							row.setAppVersion((String) args[2]);
							row.setOwnerCatalogue((String) args[3]);
							row.setOwnerCustomers((String) args[4]);
							row.setOwnerPromotions((String) args[5]);
							row.setOwnerLoyalty((String) args[6]);
							row.setOwnerSupply((String) args[7]);
							row.setReportedSalesUpstreams((String) args[8]);
							row.setLoyaltyEnabled((Boolean) args[9]);
							row.setOwnerPaymentMethods((String) args[10]);
							return 1;
						default:
							throw new UnsupportedOperationException("Unexpected call: StoreRepository." + method.getName());
					}
				});
		StoreService service = new StoreService();
		Field field = StoreService.class.getDeclaredField("storeRepository");
		field.setAccessible(true);
		field.set(service, repository);
		api = new HeadOfficeHeartbeatAPI(service);
	}

	/** The principal set by the filter: a detached copy, here with in-memory changes that must not reach the row. */
	private Store principal() {
		Store store = new Store();
		store.setId(1L);
		store.setCode("RS01");
		store.setName("Changed in memory");
		store.setKind(StoreKind.OWN);
		store.setActive(false);
		store.setApiKeyHash("ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff");
		return store;
	}

	private String beat(String version) {
		api.heartbeat(principal(), new HeadOfficeHeartbeatDTO(version));
		return row.getAppVersion();
	}

	@Test
	@DisplayName("3.6.0, conventions S1: the answer carries the conventions' \"online only\" switch (null in the row:"
			+ " false), to an older store too; nothing saved")
	void answerCarriesConventionSwitch() throws Exception {
		assertEquals(Boolean.FALSE, api.heartbeat(principal(), new HeadOfficeHeartbeatDTO("3.6.0"))
				.getConventionRequiresOnline(), "null in the row is false");
		Store on = principal();
		on.setConventionRequiresOnline(true);
		assertEquals(Boolean.TRUE, api.heartbeat(on, new HeadOfficeHeartbeatDTO("3.6.0")).getConventionRequiresOnline());
		assertEquals(Boolean.TRUE, api.heartbeat(on, new HeadOfficeHeartbeatDTO("3.5.0")).getConventionRequiresOnline(),
				"an older store is sent it too and ignores it");
		assertEquals(0, saves);
	}

	@Test
	@DisplayName("3.7.0, exchange 2a: the answer carries \"takes part in the exchanges between stores\" (null in the row:"
			+ " false), to an older store too; the other switches unchanged; nothing saved")
	void answerCarriesForeignReturns() throws Exception {
		assertEquals(Boolean.FALSE, api.heartbeat(principal(), new HeadOfficeHeartbeatDTO("3.7.0")).getForeignReturns(),
				"null in the row is false");
		Store on = principal();
		on.setForeignReturns(true);
		assertEquals(Boolean.TRUE, api.heartbeat(on, new HeadOfficeHeartbeatDTO("3.7.0")).getForeignReturns());
		assertEquals(Boolean.TRUE, api.heartbeat(on, new HeadOfficeHeartbeatDTO("3.6.0")).getForeignReturns(),
				"an older store is sent it too and ignores it");
		assertEquals(Boolean.FALSE, api.heartbeat(on, new HeadOfficeHeartbeatDTO("3.7.0")).getConventionRequiresOnline());
		assertEquals(0, saves);
	}

	@Test
	@DisplayName("3.7.0, exchange 3a: the answer carries \"accepts the vouchers of the other stores\" (null in the row:"
			+ " false), to an older store too; the exchanges switch apart; nothing saved")
	void answerCarriesForeignVouchers() throws Exception {
		assertEquals(Boolean.FALSE, api.heartbeat(principal(), new HeadOfficeHeartbeatDTO("3.7.0")).getForeignVouchers(),
				"null in the row is false");
		Store on = principal();
		on.setForeignVouchers(true);
		assertEquals(Boolean.TRUE, api.heartbeat(on, new HeadOfficeHeartbeatDTO("3.7.0")).getForeignVouchers());
		assertEquals(Boolean.TRUE, api.heartbeat(on, new HeadOfficeHeartbeatDTO("3.6.0")).getForeignVouchers(),
				"an older store is sent it too and ignores it");
		assertEquals(Boolean.FALSE, api.heartbeat(on, new HeadOfficeHeartbeatDTO("3.7.0")).getForeignReturns());
		assertEquals(0, saves);
	}

	@Test
	@DisplayName("Step 4: the answer carries the store's loyalty rights (null in an older row: false); nothing else changes")
	void answerCarriesLoyaltyRights() throws Exception {
		HeadOfficeHeartbeatAnswerDTO none = api.heartbeat(principal(), new HeadOfficeHeartbeatDTO("2.1.0"));
		assertEquals(Boolean.FALSE, none.getCanEditMembers());
		assertEquals(Boolean.FALSE, none.getCanAdjustPoints());
		Store allowed = principal();
		allowed.setCanEditMembers(true);
		HeadOfficeHeartbeatAnswerDTO answer = api.heartbeat(allowed, new HeadOfficeHeartbeatDTO("2.1.0"));
		assertEquals(Boolean.TRUE, answer.getCanEditMembers());
		assertEquals(Boolean.FALSE, answer.getCanAdjustPoints());
		assertEquals(Boolean.FALSE, answer.getRedeemRequiresOnline(), "step 5: null in the row is false");
		allowed.setRedeemRequiresOnline(true);
		assertEquals(Boolean.TRUE, api.heartbeat(allowed, new HeadOfficeHeartbeatDTO("2.1.0")).getRedeemRequiresOnline());
		assertEquals(Boolean.FALSE, answer.getEnrolRequiresOnline(), "enrol switch: null in the row is false");
		allowed.setEnrolRequiresOnline(true);
		assertEquals(Boolean.TRUE, api.heartbeat(allowed, new HeadOfficeHeartbeatDTO("2.1.0")).getEnrolRequiresOnline());
		assertEquals(Boolean.FALSE, answer.getMayChangePrices(), "step 6: null in the row is false");
		assertEquals(Boolean.FALSE, answer.getCanPurchase(), "step 6: null in the row is false");
		allowed.setMayChangePrices(true);
		allowed.setCanPurchase(true);
		HeadOfficeHeartbeatAnswerDTO catalogue = api.heartbeat(allowed, new HeadOfficeHeartbeatDTO("2.1.0"));
		assertEquals(Boolean.TRUE, catalogue.getMayChangePrices());
		assertEquals(Boolean.TRUE, catalogue.getCanPurchase());
		// 3.5.0, ticket templates step 5: "Le headoffice gère les modèles de tickets" (null in the row is false)
		assertEquals(Boolean.FALSE, answer.getTicketTemplatesManaged());
		allowed.setManagesTicketTemplates(true);
		assertEquals(Boolean.TRUE, api.heartbeat(allowed, new HeadOfficeHeartbeatDTO("3.5.0")).getTicketTemplatesManaged());
		assertEquals("RS01", answer.getStoreCode());
		String json = new ObjectMapper().writeValueAsString(answer);
		assertTrue(json.contains("\"storeCode\":\"RS01\"") && json.contains("\"serverTime\":")
				&& json.contains("\"canEditMembers\":true"), json);
		// A store of an older version reads the ping fields only
		HeadOfficePingDTO old = new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
				.readValue(json, HeadOfficePingDTO.class);
		assertEquals("RS01", old.getStoreCode());
		assertEquals(0, saves);
	}

	@Test
	@DisplayName("Heartbeat: lastContact and appVersion written by id; hash, code, name, kind, active, updatedAt unchanged; nothing saved")
	void recordsContactById() throws Exception {
		OffsetDateTime before = OffsetDateTime.now();
		HeadOfficePingDTO answer = api.heartbeat(principal(), new HeadOfficeHeartbeatDTO("1.12.0"));

		assertEquals(1, contactUpdates.size());
		assertEquals(1L, contactUpdates.get(0)[0]);
		assertEquals("1.12.0", row.getAppVersion());
		assertNotNull(row.getLastContact());
		assertTrue(Duration.between(before.toLocalDateTime(), row.getLastContact()).abs().getSeconds() < 5);

		assertEquals(HASH, row.getApiKeyHash());
		assertEquals("RS01", row.getCode());
		assertEquals("Store Sousse", row.getName());
		assertEquals(StoreKind.FRANCHISE, row.getKind());
		assertEquals(Boolean.TRUE, row.getActive());
		assertEquals(UPDATED_AT, row.getUpdatedAt());
		assertEquals(0, saves, "the principal or the row must never be saved");

		assertEquals("RS01", answer.getStoreCode());
		assertTrue(answer.getServerTime().matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}([+-]\\d{2}:\\d{2}|Z)"),
				answer.getServerTime());
		assertEquals(OffsetDateTime.parse(answer.getServerTime()).toLocalDateTime(),
				row.getLastContact().truncatedTo(ChronoUnit.MILLIS), "lastContact and serverTime are the same instant");
		String json = new ObjectMapper().writeValueAsString(answer);
		// Step 4: the store's loyalty rights travel with the answer (decided); GET /ho/ping keeps its two fields
		assertEquals(new TreeSet<>(Arrays.asList("storeCode", "serverTime", "canEditMembers", "canAdjustPoints",
				"redeemRequiresOnline", "enrolRequiresOnline", "mayChangePrices", "canPurchase", "ticketTemplatesManaged", // 3.5.0, step 5
				"conventionRequiresOnline", // 3.6.0, conventions S1
				"foreignReturns", // 3.7.0, exchange 2a
				"foreignVouchers")), // 3.7.0, exchange 3a
				new TreeSet<>(new JSONObject(json).keySet()));
	}

	@Test
	@DisplayName("Version: trimmed; blank, empty, null or no body gives null; longer than the column is cut")
	void versionRules() {
		assertEquals("1.12.0", beat("  1.12.0 "));
		assertNull(beat("   "));
		assertNull(beat(""));
		assertNull(beat(null));

		row.setAppVersion("1.12.0");
		api.heartbeat(principal(), null);
		assertNull(row.getAppVersion());

		StringBuilder longVersion = new StringBuilder();
		while (longVersion.length() < Store.APP_VERSION_LENGTH + 45) {
			longVersion.append("1.12.0-");
		}
		String cut = beat(longVersion.toString());
		assertEquals(Store.APP_VERSION_LENGTH, cut.length());
		assertEquals(longVersion.substring(0, Store.APP_VERSION_LENGTH), cut);

		String exact = longVersion.substring(0, Store.APP_VERSION_LENGTH);
		assertEquals(exact, beat(exact));
		assertEquals(0, saves);
	}

	// ─── Task 3.6: what the store owns ────────────────────────────

	private static Map<String, String> owners(String... pairs) {
		Map<String, String> owners = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) {
			owners.put(pairs[i], pairs[i + 1]);
		}
		return owners;
	}

	@Test
	@DisplayName("Task 3.6: owners and sales upstreams saved in the same update; values read leniently; JSON ownership and salesUpstreams")
	void ownershipReported() throws Exception {
		api.heartbeat(principal(), new HeadOfficeHeartbeatDTO("2.1.0",
				owners("CATALOGUE", "ERP", " customers ", "erp", "PROMOTIONS", "HEAD_OFFICE", "LOYALTY", "ERP",
						"SUPPLY", "bogus", "SHOES", "LOCAL"),
				Arrays.asList(" head_office ", "X", "ERP", "ERP")));
		assertEquals(1, contactUpdates.size(), "one update with the contact");
		assertEquals("ERP", row.getOwnerCatalogue());
		assertEquals("ERP", row.getOwnerCustomers());
		assertEquals("HEAD_OFFICE", row.getOwnerPromotions());
		assertNull(row.getOwnerLoyalty(), "ERP is not an owner loyalty allows: unknown");
		assertNull(row.getOwnerSupply(), "unreadable: unknown");
		assertEquals("ERP,HEAD_OFFICE", row.getReportedSalesUpstreams(), "known names, enum order, once");
		assertEquals(0, saves);

		JsonNode json = new ObjectMapper().findAndRegisterModules().valueToTree(row);
		assertEquals("{\"CATALOGUE\":\"ERP\",\"CUSTOMERS\":\"ERP\",\"PROMOTIONS\":\"HEAD_OFFICE\",\"LOYALTY\":null,"
				+ "\"SUPPLY\":null}", json.get("ownership").toString());
		assertEquals("[\"ERP\",\"HEAD_OFFICE\"]", json.get("salesUpstreams").toString());
		assertFalse(json.has("ownerPromotions") || json.has("reportedSalesUpstreams"), json.toString());

		Store read = new ObjectMapper().findAndRegisterModules().readValue(json.toString(), Store.class);
		assertNull(read.getOwnerPromotions(), "never read from a client");

		api.heartbeat(principal(), new HeadOfficeHeartbeatDTO("2.1.0", owners("PROMOTIONS", "LOCAL"),
				Collections.emptyList()));
		assertEquals("LOCAL", row.getOwnerPromotions());
		assertNull(row.getOwnerCatalogue());
		assertEquals("", row.getReportedSalesUpstreams());
		assertEquals("[]", new ObjectMapper().findAndRegisterModules().valueToTree(row).get("salesUpstreams").toString(),
				"sales go nowhere");
	}

	@Test
	@DisplayName("Task 3.6: a store that sends nothing (older version, or no body) is unknown, also after an earlier report")
	void olderStoreUnknown() {
		api.heartbeat(principal(), new HeadOfficeHeartbeatDTO("2.1.0", owners("PROMOTIONS", "HEAD_OFFICE"),
				Collections.singletonList("HEAD_OFFICE")));
		api.heartbeat(principal(), new HeadOfficeHeartbeatDTO("1.12.0"));
		assertNull(row.getOwnership());
		assertNull(row.getSalesUpstreams());
		JsonNode json = new ObjectMapper().findAndRegisterModules().valueToTree(row);
		assertTrue(json.get("ownership").isNull());
		assertTrue(json.get("salesUpstreams").isNull());
		api.heartbeat(principal(), null);
		assertNull(row.getOwnership());
		assertEquals("1.12.0", beat("1.12.0"), "the version rules are unchanged");
	}

	@Test
	@DisplayName("Task 3.6: round trip from the store's client: owners and upstreams as GET /config gives them; no mode, version only")
	void fromTheStoreClient() throws Exception {
		ApplicationModeService mode = new ApplicationModeService();
		MockEnvironment env = new MockEnvironment().withProperty("headoffice.url", "http://ho:888/zsretail/api")
				.withProperty("headoffice.api-key", "k").withProperty("ownership.promotions", "HEAD_OFFICE")
				.withProperty("sales.upstream", "HEAD_OFFICE");
		inject(mode, "environment", env);
		Method init = ApplicationModeService.class.getDeclaredMethod("initOwnership");
		init.setAccessible(true);
		init.invoke(mode);
		GeneralSetupService setup = new GeneralSetupService() {
			@Override
			public String findValueByCode(String code) {
				return "LOYALTY_ENABLED".equals(code) ? "true" : "RS01";
			}
		};
		List<String> bodies = new ArrayList<>();
		for (ApplicationModeService withMode : Arrays.asList(mode, null)) {
			RestTemplate restTemplate = new RestTemplate();
			MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
			server.expect(requestTo("http://ho:888/zsretail/api/ho/heartbeat")).andRespond(request -> {
				bodies.add(((MockClientHttpRequest) request).getBodyAsString());
				return withSuccess("{\"storeCode\":\"RS01\",\"serverTime\":\"2026-10-03T12:00:00.000Z\"}",
						MediaType.APPLICATION_JSON).createResponse(request);
			});
			new HeadOfficeClient(restTemplate, setup, "http://ho:888/zsretail/api", "k", "2.1.0", withMode).heartbeat();
			server.verify();
		}
		assertEquals("{\"appVersion\":\"2.1.0\",\"ownership\":{\"CATALOGUE\":\"LOCAL\",\"CUSTOMERS\":\"LOCAL\",\"PAYMENT_METHODS\":\"LOCAL\","
				+ "\"PROMOTIONS\":\"HEAD_OFFICE\",\"LOYALTY\":\"LOCAL\",\"SUPPLY\":\"LOCAL\",\"SELLERS\":\"LOCAL\",\"USERS\":\"LOCAL\"},\"salesUpstreams\":[\"HEAD_OFFICE\"],"
				+ "\"loyaltyEnabled\":true,\"memory\":{\"usedMb\":0,\"maxMb\":0}}", bodies.get(0).replaceAll("Mb\":\\d+", "Mb\":0"),
				"3.14.0: with the memory of its Tomcat");
		assertEquals("{\"appVersion\":\"2.1.0\"}", bodies.get(1), "as before task 3.6");

		api.heartbeat(principal(), new ObjectMapper().readValue(bodies.get(0), HeadOfficeHeartbeatDTO.class));
		assertEquals("HEAD_OFFICE", row.getOwnerPromotions());
		assertEquals("LOCAL", row.getOwnerCatalogue());
		assertEquals("HEAD_OFFICE", row.getReportedSalesUpstreams());
		assertEquals(Boolean.TRUE, row.getLoyaltyEnabled(), "3.10.0: the store's loyalty switch");
	}

	// ─── 3.1.1: a head office that supplies no store (headoffice.supply.source=NONE) ───

	private StoreService service() throws Exception {
		Field field = HeadOfficeHeartbeatAPI.class.getDeclaredField("storeService");
		field.setAccessible(true);
		return (StoreService) field.get(api);
	}

	/** POST /ho/heartbeat through MockMvc on this API (the principal resolved as the filter sets it). */
	private MockHttpServletResponse post(HeadOfficeHeartbeatAPI on, Map<String, String> owners) throws Exception {
		MockMvc mvc = MockMvcBuilders.standaloneSetup(on).setCustomArgumentResolvers(new HandlerMethodArgumentResolver() {
			@Override
			public boolean supportsParameter(MethodParameter parameter) {
				return parameter.getParameterType() == Store.class;
			}

			@Override
			public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer container,
					NativeWebRequest request, WebDataBinderFactory binderFactory) {
				return principal();
			}
		}).build();
		String body = new ObjectMapper().writeValueAsString(new HeadOfficeHeartbeatDTO("3.1.1", owners,
				Collections.singletonList("HEAD_OFFICE")));
		return mvc.perform(MockMvcRequestBuilders.post("/ho/heartbeat").contentType(MediaType.APPLICATION_JSON)
				.accept(MediaType.APPLICATION_JSON)
				.content(body)).andReturn().getResponse();
	}

	private static Map<String, String> supply(String owner) {
		return owners("CATALOGUE", "LOCAL", "CUSTOMERS", "LOCAL", "PROMOTIONS", "HEAD_OFFICE", "LOYALTY", "HEAD_OFFICE",
				"SUPPLY", owner);
	}

	@Test
	@DisplayName("3.1.1: NONE refuses a store with ownership.supply=HEAD_OFFICE, 409 {\"error\"}, after recording its contact; LOCAL, an older store and every other head office answer 200")
	void supplyNoneRefusesSuppliedStore() throws Exception {
		HeadOfficeHeartbeatAPI none = new HeadOfficeHeartbeatAPI(service(), true);
		MockHttpServletResponse refused = post(none, supply(" head_office "));
		assertEquals(409, refused.getStatus());
		assertEquals(HeadOfficeHeartbeatAPI.SUPPLY_NONE_REFUSAL,
				new ObjectMapper().readTree(refused.getContentAsString()).get("error").asText());
		assertEquals("HEAD_OFFICE", row.getOwnerSupply(), "the contact and what the store reported are recorded");
		assertNotNull(row.getLastContact());

		assertEquals(200, post(none, supply("LOCAL")).getStatus());
		assertEquals(200, post(none, supply("ERP")).getStatus());
		assertNotNull(none.heartbeat(principal(), new HeadOfficeHeartbeatDTO("2.1.0")), "an older store sends no owners");
		assertNotNull(none.heartbeat(principal(), null));
		assertEquals(200, post(api, supply("HEAD_OFFICE")).getStatus(), "a head office that supplies its stores");
		assertEquals(0, saves);
	}

	@Test
	@DisplayName("3.1.1: round trip, the store's client reads the 409 as REFUSED with the head office's reason; a 409 without one stays an error")
	void supplyNoneReachesTheStore() throws Exception {
		MockHttpServletResponse refused = post(new HeadOfficeHeartbeatAPI(service(), true), supply("HEAD_OFFICE"));
		GeneralSetupService setup = new GeneralSetupService() {
			@Override
			public String findValueByCode(String code) {
				return "RS01";
			}
		};
		RestTemplate restTemplate = new RestTemplate();
		MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
		server.expect(requestTo("http://ho:888/zsretail/api/ho/heartbeat")).andRespond(withStatus(HttpStatus.CONFLICT)
				.contentType(MediaType.APPLICATION_JSON).body(refused.getContentAsString()));
		server.expect(requestTo("http://ho:888/zsretail/api/ho/heartbeat")).andRespond(withStatus(HttpStatus.CONFLICT));
		HeadOfficeClient client = new HeadOfficeClient(restTemplate, setup, "http://ho:888/zsretail/api", "k", "3.1.1",
				(ApplicationModeService) null);
		HeadOfficeCallResult result = client.heartbeat();
		assertEquals(HeadOfficeLinkState.REFUSED, result.getState());
		assertEquals(HeadOfficeHeartbeatAPI.SUPPLY_NONE_REFUSAL, result.getMessage());
		HeadOfficeCallResult bare = client.heartbeat();
		assertEquals(HeadOfficeLinkState.ERROR, bare.getState());
		assertEquals("unexpected answer from the head office: HTTP 409", bare.getMessage());
		server.verify();
	}

	private static void inject(Object target, String field, Object value) throws Exception {
		Field f = ApplicationModeService.class.getDeclaredField(field);
		f.setAccessible(true);
		f.set(target, value);
	}
}
