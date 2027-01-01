package com.digithink.zsretail.core.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.env.MockEnvironment;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.controller._BaseController;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.model.enumeration.RecordOrigin;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.PromotionService;
import com.digithink.zsretail.core.service._BaseService;
import com.digithink.zsretail.core.support.TestModes;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Head office plan, task 3.2 (with Zein's correction of 2026-10-03): on a store whose promotions are owned by the head
 * office, every promotion is only consulted (create, edit, deactivate, delete: 409, whatever its origin). Elsewhere (rule
 * fix of step 3) the store owns every promotion of its table: one that came from the head office is written like a
 * local one and keeps its origin; the client never sets the origin, and local promotions behave as before (usage lock,
 * delete refusal). Real PromotionAPI and PromotionService over an in-memory promotion table; no Spring context.
 */
class PromotionAPIGuardTest {

	private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

	/** The promotion table, by id. */
	private final Map<Long, Promotion> table = new LinkedHashMap<>();

	/** Sales lines + headers that reference each promotion. */
	private final Map<Long, Long> usages = new HashMap<>();

	private long nextId;

	@BeforeEach
	void setUp() {
		table.clear();
		usages.clear();
		nextId = 1;
		table.put(1L, promotion(1L, "LOCAL1", null));
		table.put(2L, promotion(2L, "HO1", RecordOrigin.HEAD_OFFICE));
		table.put(3L, promotion(3L, "LOCAL2", RecordOrigin.LOCAL));
		nextId = 4;
	}

	private static Promotion promotion(Long id, String code, RecordOrigin origin) {
		Promotion p = new Promotion();
		p.setId(id);
		p.setCode(code);
		p.setName("Promo " + code);
		p.setPromotionType(PromotionType.SIMPLE_DISCOUNT);
		p.setScope(PromotionScope.CART);
		p.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
		p.setDiscountPercentage(10.0);
		p.setOrigin(origin);
		return p;
	}

	/** A copy, as a request body would arrive. */
	private Promotion body(Long id, String code) {
		Promotion p = promotion(id, code, null);
		p.setName("Edited " + code);
		return p;
	}

	private Map<Long, String> snapshot() {
		Map<Long, String> rows = new LinkedHashMap<>();
		table.forEach((id, p) -> rows.put(id, p.getCode() + "|" + p.getName() + "|" + p.getActive() + "|" + p.getOrigin()));
		return rows;
	}

	@Test
	@DisplayName("Promotions owned by the head office: create, edit, deactivate and delete refused for every origin; nothing written")
	void ownedByHeadOffice() throws Exception {
		PromotionAPI api = api(owned());
		Map<Long, String> before = snapshot();

		assertConflict(api.create(body(null, "NEW")), PromotionAPI.OWNED_BY_HEAD_OFFICE);
		for (long id = 1; id <= 3; id++) {
			Promotion deactivate = body(id, table.get(id).getCode());
			deactivate.setActive(false);
			assertConflict(api.update(id, deactivate), PromotionAPI.OWNED_BY_HEAD_OFFICE);
			assertConflict(api.deleteById(id), PromotionAPI.OWNED_BY_HEAD_OFFICE);
		}
		assertEquals(before, snapshot());
		assertEquals(404, api.update(99L, body(99L, "X")).getStatusCodeValue());

		assertEquals(200, api.getById(2L).getStatusCodeValue(), "consulting stays allowed");
		assertEquals(200, api.getAllPaginated(0, 20, new com.digithink.zsretail.core.dto.PromotionListFilter()).getStatusCodeValue());
	}

	@Test
	@DisplayName("3.10.0, B5: a promotion for loyalty members received from the head office is only consulted, as the others")
	void memberPromotionOwnedByHeadOffice() throws Exception {
		table.get(2L).setMemberOnly(true);
		table.get(2L).setMemberLevelKeys("k1,k2");
		PromotionAPI api = api(owned());
		Promotion everybody = body(2L, "HO1");
		everybody.setMemberOnly(false);
		assertConflict(api.update(2L, everybody), PromotionAPI.OWNED_BY_HEAD_OFFICE);
		assertConflict(api.deleteById(2L), PromotionAPI.OWNED_BY_HEAD_OFFICE);
		assertEquals(Boolean.TRUE, table.get(2L).getMemberOnly());
		assertEquals("k1,k2", table.get(2L).getMemberLevelKeys());
		assertEquals(200, api.getById(2L).getStatusCodeValue());
	}

	@Test
	@DisplayName("Promotions local (rule fix): a promotion that came from the head office is edited, deactivated and deleted like a local one; origin kept")
	void headOfficeRecordOnLocalStore() throws Exception {
		PromotionAPI api = api(local());

		assertEquals(200, api.update(2L, body(2L, "HO1")).getStatusCodeValue());
		assertEquals("Edited HO1", table.get(2L).getName());
		assertEquals(RecordOrigin.HEAD_OFFICE, table.get(2L).getOrigin(), "origin kept, for the badge");

		Promotion deactivate = body(2L, "HO1");
		deactivate.setActive(false);
		assertEquals(200, api.update(2L, deactivate).getStatusCodeValue());
		assertFalse(table.get(2L).getActive());

		Promotion again = body(2L, "HO1");
		again.setName("Through the generic create");
		assertEquals(201, api.create(again).getStatusCodeValue());
		assertEquals(RecordOrigin.HEAD_OFFICE, table.get(2L).getOrigin(), "a create with its id keeps its origin");

		usages.put(2L, 1L);
		Promotion locked = body(2L, "HO1");
		locked.setDiscountPercentage(70.0);
		assertEquals(409, api.update(2L, locked).getStatusCodeValue(), "the usage lock applies as to a local one");
		usages.remove(2L);

		assertEquals(204, api.deleteById(2L).getStatusCodeValue());
		assertFalse(table.containsKey(2L));
	}

	@Test
	@DisplayName("Promotions local: local promotions as before; the origin is never taken from the request")
	void localUnchanged() throws Exception {
		PromotionAPI api = api(local());

		Promotion created = mapper.readValue("{\"code\":\"NEW\",\"name\":\"New\",\"promotionType\":\"SIMPLE_DISCOUNT\","
				+ "\"scope\":\"CART\",\"benefitType\":\"PERCENTAGE_DISCOUNT\",\"discountPercentage\":5,"
				+ "\"origin\":\"HEAD_OFFICE\"}", Promotion.class);
		assertNull(created.getOrigin(), "origin is read-only in JSON");
		ResponseEntity<?> answer = api.create(created);
		assertEquals(201, answer.getStatusCodeValue());
		assertNull(((Promotion) answer.getBody()).getOrigin());
		assertNull(table.get(4L).getOrigin());

		Promotion sneaky = body(1L, "LOCAL1");
		sneaky.setOrigin(RecordOrigin.HEAD_OFFICE); // set in Java, not reachable from JSON
		assertEquals(200, api.update(1L, sneaky).getStatusCodeValue());
		assertNull(table.get(1L).getOrigin(), "a local promotion stays local");
		assertEquals("Edited LOCAL1", table.get(1L).getName());

		Promotion deactivate = body(3L, "LOCAL2");
		deactivate.setActive(false);
		assertEquals(200, api.update(3L, deactivate).getStatusCodeValue());
		assertFalse(table.get(3L).getActive());
		assertEquals(RecordOrigin.LOCAL, table.get(3L).getOrigin());

		usages.put(1L, 2L);
		Promotion locked = body(1L, "LOCAL1");
		locked.setDiscountPercentage(50.0);
		ResponseEntity<?> refused = api.update(1L, locked);
		assertEquals(409, refused.getStatusCodeValue());
		assertTrue(refused.getBody().toString().startsWith("Promotion has been used in 2 sale(s). Cannot modify"));
		ResponseEntity<?> deleteUsed = api.deleteById(1L);
		assertEquals(409, deleteUsed.getStatusCodeValue());
		assertEquals("This promotion has been used in 2 sale(s) and cannot be deleted. Deactivate it instead.",
				deleteUsed.getBody());

		assertEquals(204, api.deleteById(3L).getStatusCodeValue());
		assertFalse(table.containsKey(3L));
	}

	// ─── 3.12.0: promotion.new-offers.enabled ─────────────────────

	private static final String[] NEW_KINDS = {
			"PROGRESSIVE|\"promotionType\":\"QUANTITY_PROMOTION\",\"scope\":\"ALL_ITEMS\",\"benefitType\":\"PROGRESSIVE_DISCOUNT\","
					+ "\"progressiveSteps\":\"2:10;3:30\"",
			"PER_PIECE|\"promotionType\":\"SIMPLE_DISCOUNT\",\"scope\":\"ALL_ITEMS\",\"benefitType\":\"FIXED_DISCOUNT\","
					+ "\"discountAmount\":5,\"discountPerPiece\":true",
			"LINKED|\"scope\":\"LINKED\",\"benefitType\":\"FREE_QUANTITY\",\"giftLabel\":\"une ceinture\",\"parts\":[{\"part\":\"BUY\","
					+ "\"level\":\"ITEM\",\"code\":\"A\"},{\"part\":\"GIFT\",\"level\":\"ITEM\",\"code\":\"B\"}]",
			"LINKED|\"scope\":\"LINKED\",\"benefitType\":\"PERCENTAGE_DISCOUNT\",\"discountPercentage\":50,\"minimumAmount\":200,"
					+ "\"parts\":[{\"part\":\"GIFT\",\"level\":\"ITEM\",\"code\":\"B\"}]" };

	private Promotion read(String fields) throws Exception {
		return mapper.readValue("{\"code\":\"NEW\",\"name\":\"New\",\"priority\":3,\"startDate\":\"2027-01-10\",\"timeStart\":\"08:30:00\","
				+ fields + "}", Promotion.class);
	}

	/** What the front sends to stop a promotion: the row it read, active false. */
	private Promotion sentBack(Long id) throws Exception {
		Promotion row = mapper.readValue(mapper.writeValueAsString(table.get(id)), Promotion.class);
		row.setActive(false);
		return row;
	}

	private void assertOff(String kind, ResponseEntity<?> answer) {
		assertEquals(400, answer.getStatusCodeValue());
		JsonNode body = mapper.valueToTree(answer.getBody());
		assertEquals("PROMOTION_NEW_OFFERS_OFF " + kind, body.get("code").asText() + " " + body.get("params").get("kind").asText());
	}

	@Test
	@DisplayName("3.12.0, promotion.new-offers.enabled=false or a wrong value: a new kind refused, created or changed, used or not; stopped as"
			+ " it is and deleted: accepted; true, and 3.14.0 missing or empty: everything accepted")
	void newOffersSwitch() throws Exception {
		PromotionAPI on = api(mode(new MockEnvironment().withProperty("promotion.new-offers.enabled", "true"), true));
		for (MockEnvironment shown : new MockEnvironment[] { new MockEnvironment(),
				new MockEnvironment().withProperty("promotion.new-offers.enabled", "") }) {
			for (String one : NEW_KINDS) {
				assertEquals(201, api(mode(shown, true)).create(read(one.split("\\|")[1])).getStatusCodeValue(), one);
			}
		}
		for (String value : new String[] { "false", "yes" }) {
			MockEnvironment env = new MockEnvironment().withProperty("promotion.new-offers.enabled", value);
			PromotionAPI off = api(mode(env, true));
			for (String one : NEW_KINDS) {
				String kind = one.split("\\|")[0], fields = one.split("\\|")[1];
				int rows = table.size();
				assertOff(kind, off.create(read(fields)));
				Promotion inactive = read(fields);
				inactive.setActive(false);
				assertOff(kind, off.create(inactive)); // a new one, even inactive
				assertEquals(rows, table.size(), "nothing written");

				ResponseEntity<?> created = on.create(read(fields));
				assertEquals(201, created.getStatusCodeValue());
				Long id = ((Promotion) created.getBody()).getId();
				Map<Long, String> before = snapshot();
				for (long used : new long[] { 0, 1 }) {
					usages.put(id, used);
					Promotion changed = sentBack(id);
					changed.setPriority(9);
					assertOff(kind, off.update(id, changed)); // stopped with something else changed
					changed = sentBack(id);
					changed.setDescription("x");
					assertOff(kind, off.update(id, changed));
					Promotion running = sentBack(id);
					running.setActive(true);
					assertOff(kind, off.update(id, running));
					Promotion older = sentBack(id); // a caller that does not know the kind
					older.setDiscountPerPiece(null);
					older.setProgressiveSteps(null);
					older.setParts(null);
					assertOff(kind, off.update(id, older));
					assertOff(kind, off.update(id, body(id, "NEW"))); // made a kind of before
				}
				assertEquals(before, snapshot());
				assertEquals(200, off.update(id, sentBack(id)).getStatusCodeValue(), one);
				assertFalse(table.get(id).getActive());
				assertEquals(kind, com.digithink.zsretail.core.service.PromotionNewOffers.kindOf(table.get(id)), "stopped, not changed");
				assertEquals(201, off.create(sentBack(id)).getStatusCodeValue(), "the same through POST with its id");
				Promotion again = sentBack(id);
				again.setActive(true);
				assertOff(kind, off.update(id, again)); // never started again
				assertEquals(200, on.update(id, again).getStatusCodeValue());
				usages.remove(id);
				assertEquals(204, off.deleteById(id).getStatusCodeValue());
			}
			assertOff("PROGRESSIVE", off.update(1L, withId(read(NEW_KINDS[0].split("\\|")[1])))); // a kind of before made a new one
		}
	}

	private static Promotion withId(Promotion promotion) {
		promotion.setId(1L);
		promotion.setActive(false);
		return promotion;
	}

	@Test
	@DisplayName("3.12.0, the switch off: the kinds of before are saved as before; one received from the headoffice is never refused")
	void newOffersSwitchLeavesTheRest() throws Exception {
		PromotionAPI off = api(local());
		for (String fields : new String[] {
				"\"promotionType\":\"SIMPLE_DISCOUNT\",\"scope\":\"ALL_ITEMS\",\"benefitType\":\"FIXED_DISCOUNT\",\"discountAmount\":5,"
						+ "\"discountPerPiece\":false",
				"\"promotionType\":\"QUANTITY_PROMOTION\",\"scope\":\"ALL_ITEMS\",\"benefitType\":\"FREE_QUANTITY\",\"minimumQuantity\":2,"
						+ "\"freeQuantity\":1",
				"\"promotionType\":\"QUANTITY_PROMOTION\",\"scope\":\"ALL_ITEMS\",\"benefitType\":\"PERCENTAGE_DISCOUNT\","
						+ "\"discountPercentage\":50,\"minimumQuantity\":2,\"getNavItemNo\":\"B\"" }) {
			Promotion saved = (Promotion) off.create(read(fields)).getBody();
			assertEquals(200, off.update(saved.getId(), sentBack(saved.getId())).getStatusCodeValue());
			Promotion again = sentBack(saved.getId());
			again.setActive(true);
			again.setPriority(8);
			assertEquals(200, off.update(saved.getId(), again).getStatusCodeValue());
		}
		for (String one : NEW_KINDS) {
			assertTrue(off.service.saveReceived(read(one.split("\\|")[1])).getId() > 0);
		}
	}

	@Test
	@DisplayName("3.12.0: the switch is read by the save of a promotion and by GET /config, nowhere else")
	void newOffersSwitchReadBy() throws Exception {
		java.util.Set<String> readers = new java.util.TreeSet<>();
		for (String project : new String[] { "core", "store", "headoffice" }) {
			try (java.util.stream.Stream<java.nio.file.Path> files = java.nio.file.Files.walk(
					com.digithink.zsretail.core.support.Repo.ROOT.resolve(project).resolve("src/main/java"))) {
				for (java.nio.file.Path file : (Iterable<java.nio.file.Path>) files.filter(f -> f.toString().endsWith(".java"))::iterator) {
					String source = java.nio.file.Files.readString(file);
					if (source.contains("isPromotionNewOffers") || source.contains("PROMOTION_NEW_OFFERS_KEY")) {
						readers.add(file.getFileName().toString());
					}
				}
			}
		}
		assertEquals("[AppConfigAPI.java, ApplicationModeService.java, InstallationSummary.java, NodeOwnership.java, PromotionService.java]",
				readers.toString());
	}

	@Test
	@DisplayName("JSON: origin is sent (HEAD_OFFICE, LOCAL or null), never read back")
	void json() throws Exception {
		assertEquals("HEAD_OFFICE", mapper.valueToTree(table.get(2L)).get("origin").asText());
		JsonNode local = mapper.valueToTree(table.get(1L));
		assertTrue(local.has("origin") && local.get("origin").isNull());
		Promotion read = mapper.readValue(mapper.writeValueAsString(table.get(2L)), Promotion.class);
		assertNull(read.getOrigin());
	}

	@Test
	@DisplayName("isPromotionsOwnedByHeadOffice: only with headoffice.url and ownership.promotions=HEAD_OFFICE")
	void ownership() throws Exception {
		assertTrue(owned().isPromotionsOwnedByHeadOffice());
		assertFalse(local().isPromotionsOwnedByHeadOffice());
		assertFalse(mode(new MockEnvironment(), false).isPromotionsOwnedByHeadOffice(), "ERP");
		assertFalse(mode(link(), true).isPromotionsOwnedByHeadOffice(), "linked, promotions local");
	}

	// ─── Wiring ───────────────────────────────────────────────────

	private static void assertConflict(ResponseEntity<?> answer, String message) {
		assertEquals(409, answer.getStatusCodeValue());
		assertEquals(message, answer.getBody());
	}

	private static MockEnvironment link() {
		return new MockEnvironment().withProperty("headoffice.url", "http://localhost:888/zsretail/api")
				.withProperty("headoffice.api-key", "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_abcde");
	}

	private static ApplicationModeService owned() throws Exception {
		return mode(link().withProperty("ownership.promotions", "HEAD_OFFICE"), true);
	}

	private static ApplicationModeService local() throws Exception {
		return mode(new MockEnvironment(), true);
	}

	private static ApplicationModeService mode(MockEnvironment env, boolean standalone) throws Exception {
		ApplicationModeService mode = new ApplicationModeService();
		inject(mode, ApplicationModeService.class, "environment", env);
		if (!standalone) {
			TestModes.erpOwners(env); // task 9.3: the ERP owners instead of application.standalone=false
		}
		Method init = ApplicationModeService.class.getDeclaredMethod("initOwnership");
		init.setAccessible(true);
		init.invoke(mode);
		return mode;
	}

	private PromotionAPI api(ApplicationModeService mode) throws Exception {
		PromotionService service = new PromotionService();
		inject(service, PromotionService.class, "promotionRepository", repository());
		inject(service, PromotionService.class, "mode", mode);
		inject(service, _BaseService.class, "currentUserProvider", new CurrentUserProvider() {
			@Override
			public String getCurrentUserName() {
				return "admin";
			}
		});
		PromotionAPI api = new PromotionAPI();
		inject(api, _BaseController.class, "service", service);
		inject(api, PromotionAPI.class, "promotionService", service);
		inject(api, PromotionAPI.class, "applicationModeService", mode);
		return api;
	}

	private PromotionRepository repository() {
		return (PromotionRepository) Proxy.newProxyInstance(PromotionRepository.class.getClassLoader(),
				new Class<?>[] { PromotionRepository.class }, (proxy, method, args) -> {
					switch (method.getName()) {
						case "findById":
							Promotion found = table.get(args[0]);
							return Optional.ofNullable(found == null ? null : copy(found));
						case "save":
							Promotion saved = (Promotion) args[0];
							if (saved.getId() == null) {
								saved.setId(nextId++);
							}
							table.put(saved.getId(), saved);
							return saved;
						case "deleteById":
							table.remove(args[0]);
							return null;
						case "countUsages":
							return usages.getOrDefault(args[0], 0L);
						case "findAll":
							return new org.springframework.data.domain.PageImpl<>(new java.util.ArrayList<>(table.values()));
						default:
							throw new UnsupportedOperationException(method.getName());
					}
				});
	}

	/** A detached copy, like a fresh read: the API never edits the stored row in place. */
	private Promotion copy(Promotion p) {
		try {
			Promotion copy = mapper.readValue(mapper.writeValueAsString(p), Promotion.class);
			copy.setOrigin(p.getOrigin());
			return copy;
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	private static void inject(Object target, Class<?> declaringClass, String fieldName, Object value) throws Exception {
		Field field = declaringClass.getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(target, value);
	}
}
