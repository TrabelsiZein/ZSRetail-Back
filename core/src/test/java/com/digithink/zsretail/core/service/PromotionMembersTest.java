package com.digithink.zsretail.core.service;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.env.MockEnvironment;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.controller.PromotionAPI;
import com.digithink.zsretail.core.controller._BaseController;
import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.LoyaltyProgramLevel;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.repository.LoyaltyProgramRepository;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.support.InMemoryEventLog;
import com.digithink.zsretail.core.support.InMemoryItems;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 3.10.0, promotions for loyalty members, step B2 (docs/modules/promotion.md, "For loyalty members"): PromotionMemberRule
 * through the real PromotionService and PromotionAPI, the bodies read by Jackson as a request is: the two fields saved,
 * an absent one kept, each refused combination and its code, the keys checked only when new, the lock, the copy of the
 * page's "Dupliquer", the events, the promotions of before untouched.
 */
class PromotionMembersTest {

	private static final String SILVER = "11111111-1111-1111-1111-111111111111";
	private static final String GOLD = "22222222-2222-2222-2222-222222222222";
	private static final String MEMBERS = ",\"memberOnly\":true";
	private static final String EVERYBODY = ",\"memberOnly\":false";

	private final ObjectMapper json = new ObjectMapper().findAndRegisterModules()
			.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
	private final Map<Long, Promotion> table = new LinkedHashMap<>();
	private LoyaltyProgram program;
	private int programReads;
	private long usages;
	private long nextId = 1;
	private PromotionService service;

	@BeforeEach
	void setUp() throws Exception {
		program = new LoyaltyProgram();
		program.setLevels(new ArrayList<>(Arrays.asList(new LoyaltyProgramLevel("Silver", 0, SILVER),
				new LoyaltyProgramLevel("Gold", 500, GOLD))));
		service = new PromotionService();
		inject(service, PromotionService.class, "promotionRepository", promotions());
		inject(service, PromotionService.class, "itemRepository", new InMemoryItems(10).itemRepository());
		inject(service, PromotionService.class, "memberRule", new PromotionMemberRule(
				proxy(LoyaltyProgramRepository.class, (method, args) -> {
					if (!"findCurrentActivePrograms".equals(method)) {
						return UNHANDLED;
					}
					programReads++;
					return program == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(program));
				}), LocalDate::now));
		inject(service, _BaseService.class, "currentUserProvider", new CurrentUserProvider() {
			@Override
			public String getCurrentUserName() {
				return "admin";
			}
		});
	}

	// ─── The save ───────────────────────────────────────────────────

	@Test
	@DisplayName("For members: every member, or some levels by their keys (trimmed, once each); nothing sent: everybody")
	void saved() throws Exception {
		assertFields(save(null, MEMBERS), true, null);
		assertFields(save(null, MEMBERS + levels("")), true, null);
		assertFields(save(null, MEMBERS + levels(" " + GOLD + " ,," + SILVER + "," + GOLD)), true, GOLD + "," + SILVER);
		assertFields(save(null, ""), null, null);
		assertFields(save(null, EVERYBODY + levels("")), null, null);
	}

	@Test
	@DisplayName("An update: a field absent keeps the stored one, false is everybody, true is members")
	void update() throws Exception {
		Long id = save(null, MEMBERS + levels(GOLD)).getId();
		assertFields(save(id, ""), true, GOLD); // a page that does not know the fields
		assertFields(save(id, ",\"memberOnly\":null,\"memberLevelKeys\":null"), true, GOLD);
		assertFields(save(id, MEMBERS), true, GOLD);
		assertFields(save(id, levels(SILVER)), true, SILVER);
		assertFields(save(id, levels("")), true, null); // every member
		assertFields(save(id, levels(GOLD)), true, GOLD);
		assertFields(save(id, EVERYBODY), null, null);
		assertFields(save(id, ""), null, null); // the levels are not kept aside
		assertFields(save(id, MEMBERS), true, null);
	}

	@Test
	@DisplayName("Never for members and for a convention, whichever came first; from one to the other in one save")
	void neverBoth() throws Exception {
		String convention = ",\"conventionId\":5";
		assertRefused("PROMOTION_MEMBERS_AND_CONVENTION", null, MEMBERS + convention);
		Long members = save(null, MEMBERS).getId();
		assertRefused("PROMOTION_MEMBERS_AND_CONVENTION", members, convention); // the field absent: members kept
		Long reserved = save(null, convention).getId();
		assertRefused("PROMOTION_MEMBERS_AND_CONVENTION", reserved, MEMBERS + convention);
		assertFields(table.get(reserved), null, null);
		assertFields(save(members, EVERYBODY + convention), null, null);
		assertEquals(5L, table.get(members).getConventionId());
		assertFields(save(reserved, MEMBERS), true, null);
	}

	@Test
	@DisplayName("Level keys only for members")
	void levelsWithoutMembers() throws Exception {
		assertRefused("PROMOTION_LEVELS_WITHOUT_MEMBERS", null, levels(GOLD));
		assertRefused("PROMOTION_LEVELS_WITHOUT_MEMBERS", null, EVERYBODY + levels(GOLD));
		assertRefused("PROMOTION_LEVELS_WITHOUT_MEMBERS", save(null, "").getId(), levels(GOLD));
	}

	@Test
	@DisplayName("Buy N, get M free and buy A, get B: refused for members (kind); \"from N pieces\" accepted")
	void kinds() throws Exception {
		String quantity = MEMBERS + ",\"promotionType\":\"QUANTITY_PROMOTION\",\"minimumQuantity\":2";
		assertEquals("FREE_QUANTITY", assertRefused("PROMOTION_MEMBERS_KIND", null,
				quantity + ",\"benefitType\":\"FREE_QUANTITY\",\"freeQuantity\":1").getParams().get("kind"));
		assertEquals("CROSS_PRODUCT", assertRefused("PROMOTION_MEMBERS_KIND", null,
				quantity + ",\"getNavItemNo\":\"N1\"").getParams().get("kind"));
		assertEquals("CROSS_PRODUCT", assertRefused("PROMOTION_MEMBERS_KIND", null,
				quantity + ",\"getItem\":{\"id\":3}").getParams().get("kind"));
		// 3.12.0, topic 3: nor a progressive promotion
		assertEquals("PROGRESSIVE_DISCOUNT", assertRefused("PROMOTION_MEMBERS_KIND", null, MEMBERS
				+ ",\"promotionType\":\"QUANTITY_PROMOTION\",\"benefitType\":\"PROGRESSIVE_DISCOUNT\",\"progressiveSteps\":\"2:10\"")
				.getParams().get("kind"));
		assertFields(save(null, quantity), true, null);
	}

	@Test
	@DisplayName("An unknown level key is refused, alone or beside a known one, a level's name too; nothing saved")
	void unknownKey() throws Exception {
		assertRefused("PROMOTION_LEVEL_UNKNOWN", null, MEMBERS + levels("nope"));
		assertRefused("PROMOTION_LEVEL_UNKNOWN", null, MEMBERS + levels(GOLD + ",nope"));
		assertRefused("PROMOTION_LEVEL_UNKNOWN", null, MEMBERS + levels("Gold"));
		assertTrue(table.isEmpty());
	}

	@Test
	@DisplayName("No active programme: every member accepted, any level key refused")
	void noProgram() throws Exception {
		program = null;
		assertFields(save(null, MEMBERS), true, null);
		assertRefused("PROMOTION_LEVELS_NO_PROGRAM", null, MEMBERS + levels(GOLD));
	}

	@Test
	@DisplayName("A level deleted since never blocks another change; a new key is still checked; a copy of it is refused")
	void deletedLevel() throws Exception {
		Long id = save(null, MEMBERS + levels(GOLD)).getId();
		program.getLevels().remove(1);
		assertFalse(save(id, MEMBERS + levels(GOLD) + ",\"active\":false").getActive());
		assertFields(save(id, levels(GOLD + "," + SILVER)), true, GOLD + "," + SILVER);
		assertRefused("PROMOTION_LEVEL_UNKNOWN", id, levels(GOLD + ",nope"));
		assertRefused("PROMOTION_LEVEL_UNKNOWN", null, MEMBERS + levels(GOLD));
		program = null;
		assertFields(save(id, MEMBERS + levels(GOLD)), true, GOLD);
	}

	// ─── The lock, the copy, the promotions of before ─────────────────

	@Test
	@DisplayName("Used in a sale: the two fields locked (409) as conventionId; the same values, or the fields absent, pass")
	void lock() throws Exception {
		Long chosen = save(null, MEMBERS + levels(GOLD + "," + SILVER)).getId();
		Long everybody = save(null, "").getId();
		usages = 1;
		service.validateUpdateAllowed(chosen, promotion(chosen, ""));
		service.validateUpdateAllowed(chosen, promotion(chosen, MEMBERS + levels(SILVER + "," + GOLD))); // the same levels
		service.validateUpdateAllowed(everybody, promotion(everybody, EVERYBODY + levels("")));
		assertLocked("[memberLevelKeys]", chosen, levels(GOLD));
		assertLocked("[memberLevelKeys]", chosen, levels(""));
		assertLocked("[memberOnly, memberLevelKeys]", chosen, EVERYBODY);
		assertLocked("[memberOnly]", everybody, MEMBERS);
		assertEquals(409, api(null).update(everybody, promotion(everybody, MEMBERS)).getStatusCodeValue());
		usages = 0;
		service.validateUpdateAllowed(everybody, promotion(everybody, MEMBERS));
	}

	@Test
	@DisplayName("Dupliquer: the answer's JSON posted again without its id, under another code: the two fields kept")
	void duplicate() throws Exception {
		Promotion original = save(null, MEMBERS + levels(GOLD));
		ObjectNode body = json.valueToTree(original);
		assertFalse(body.has("memberLevelNames"), "the event log's names stay out of the JSON");
		body.remove("id");
		body.put("code", "COPY");
		ResponseEntity<?> answer = api(null).create(json.treeToValue(body, Promotion.class));
		assertEquals(201, answer.getStatusCodeValue());
		Promotion copy = (Promotion) answer.getBody();
		assertFalse(original.getId().equals(copy.getId()));
		assertFields(copy, true, GOLD);
	}

	@Test
	@DisplayName("A promotion of before, saved again: the two fields null, nothing traced, the programme never read")
	void existingUntouched() throws Exception {
		InMemoryEventLog log = new InMemoryEventLog();
		Promotion before = promotion(1L, "");
		table.put(1L, before);
		Map<String, String> described = AdminEvents.describe(before);
		assertFalse(described.containsKey("Réservée à"));
		Promotion after = (Promotion) api(log).update(1L, promotion(1L, "")).getBody();
		assertFields(after, null, null);
		assertEquals(described, AdminEvents.describe(after));
		assertTrue(log.rows.isEmpty(), "nothing changed, nothing traced");
		assertEquals(0, programReads);
	}

	@Test
	@DisplayName("Events: \"Réservée à\" at the creation and at a change, the levels by name; the coded answer of a refusal")
	void events() throws Exception {
		InMemoryEventLog log = new InMemoryEventLog();
		PromotionAPI api = api(log);
		Long id = ((Promotion) api.create(promotion(null, MEMBERS)).getBody()).getId();
		api.update(id, promotion(id, levels(GOLD + "," + SILVER)));
		api.update(id, promotion(id, levels(SILVER + "," + GOLD))); // the same levels: nothing traced
		api.update(id, promotion(id, EVERYBODY));
		List<String> details = log.rows.stream().map(r -> r.getDetails()).collect(Collectors.toList());
		assertEquals(3, details.size(), details.toString());
		assertTrue(details.get(0).contains("Réservée à membres fidélité"), details.get(0));
		assertTrue(details.get(1).endsWith("Réservée à : membres fidélité → membres fidélité (Gold, Silver)."), details.get(1));
		assertTrue(details.get(2).endsWith("Réservée à : membres fidélité (Gold, Silver) → —."), details.get(2));

		ResponseEntity<?> refused = api.create(promotion(null, MEMBERS + levels("nope")));
		assertEquals(400, refused.getStatusCodeValue());
		assertEquals("PROMOTION_LEVEL_UNKNOWN", ((Map<?, ?>) refused.getBody()).get("code"));
	}

	// ─── Helpers ─────────────────────────────────────────────────────

	private static String levels(String keys) {
		return ",\"memberLevelKeys\":\"" + keys + "\"";
	}

	private static void assertFields(Promotion p, Boolean memberOnly, String keys) {
		assertEquals(memberOnly, p.getMemberOnly());
		assertEquals(keys, p.getMemberLevelKeys());
	}

	private ConventionException assertRefused(String code, Long id, String more) {
		ConventionException refused = assertThrows(ConventionException.class, () -> save(id, more));
		assertEquals(code, refused.getCode());
		assertEquals(400, refused.getStatus());
		return refused;
	}

	private void assertLocked(String fields, Long id, String more) {
		String message = assertThrows(IllegalStateException.class,
				() -> service.validateUpdateAllowed(id, promotion(id, more))).getMessage();
		assertTrue(message.endsWith(fields), message);
	}

	private Promotion save(Long id, String more) throws Exception {
		return table.get(service.save(promotion(id, more)).getId());
	}

	/** A 10 % discount on every item as the form sends it, then more fields. */
	private Promotion promotion(Long id, String more) throws Exception {
		String type = more.contains("\"promotionType\"") ? "" : ",\"promotionType\":\"SIMPLE_DISCOUNT\"";
		String benefit = more.contains("\"benefitType\"") ? ""
				: ",\"benefitType\":\"PERCENTAGE_DISCOUNT\",\"discountPercentage\":10";
		return json.readValue("{" + (id == null ? "" : "\"id\":" + id + ",") + "\"code\":\"M-" + (id == null ? nextId : id)
				+ "\",\"name\":\"Membres\",\"scope\":\"ALL_ITEMS\"" + type + benefit + more + "}", Promotion.class);
	}

	private PromotionAPI api(InMemoryEventLog log) throws Exception {
		ApplicationModeService mode = new ApplicationModeService();
		inject(mode, ApplicationModeService.class, "environment", new MockEnvironment());
		Method init = ApplicationModeService.class.getDeclaredMethod("initOwnership");
		init.setAccessible(true);
		init.invoke(mode);
		PromotionAPI api = new PromotionAPI();
		inject(api, _BaseController.class, "service", service);
		inject(api, PromotionAPI.class, "promotionService", service);
		inject(api, PromotionAPI.class, "applicationModeService", mode);
		if (log != null) {
			inject(api, PromotionAPI.class, "adminEvents", new AdminEvents(log.eventLog()));
		}
		return api;
	}

	private PromotionRepository promotions() {
		return proxy(PromotionRepository.class, (method, args) -> {
			switch (method) {
				case "findById":
					return Optional.ofNullable(table.get(args[0]));
				case "countUsages":
					return usages;
				case "save": {
					Promotion saved = (Promotion) args[0];
					if (saved.getId() == null) {
						saved.setId(nextId++);
					}
					table.put(saved.getId(), saved);
					return saved;
				}
				default:
					return UNHANDLED;
			}
		});
	}

	private static void inject(Object target, Class<?> declaringClass, String fieldName, Object value) throws Exception {
		Field field = declaringClass.getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(target, value);
	}
}
