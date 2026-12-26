package com.digithink.zsretail.core.convention;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.env.MockEnvironment;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.controller.PromotionAPI;
import com.digithink.zsretail.core.controller._BaseController;
import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.service.ConventionService;
import com.digithink.zsretail.core.convention.service.PromotionConventionRule;
import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.PromotionService;
import com.digithink.zsretail.core.service._BaseService;
import com.digithink.zsretail.core.support.InMemoryEventLog;
import com.digithink.zsretail.core.support.InMemoryItems;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.6.0, conventions step 2, part B1: "Réservée à" (docs/modules/promotion.md). The rules of PromotionConventionRule over
 * the real conventions (ConventionTestBed, H2), through the real PromotionService (its promotions in memory, as
 * PromotionGroupItemsTest), the bodies read by Jackson as a request is: each refusal and its code, the stored value kept
 * while the module is off (the full PUT of a form without the field), the lock once used, the delete refused, the
 * form's choices, the code on the promotions shown, the event log's line.
 */
class PromotionReservedTest {

	private final ObjectMapper json = new ObjectMapper().findAndRegisterModules()
			.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
	private final Map<Long, Promotion> table = new LinkedHashMap<>();
	private ConventionTestBed bed;
	private boolean enabled = true;
	private long usages;
	private long nextId = 1;
	private PromotionConventionRule rule;
	private PromotionService service;
	private long minSante;
	private long poste;

	@BeforeEach
	void setUp() throws Exception {
		bed = new ConventionTestBed();
		bed.tx(() -> bed.session.createQuery("delete from Promotion").executeUpdate());
		minSante = bed.create(ConventionTestBed.form("MIN-SANTE"));
		poste = bed.create(ConventionTestBed.form("POSTE"));
		rule = new PromotionConventionRule(bed.conventions, () -> enabled, () -> bed.today);
		service = new PromotionService();
		inject(service, PromotionService.class, "promotionRepository", promotions());
		inject(service, PromotionService.class, "itemRepository", new InMemoryItems(10).itemRepository());
		inject(service, PromotionService.class, "conventionRule", rule);
		inject(service, _BaseService.class, "currentUserProvider", new CurrentUserProvider() {
			@Override
			public String getCurrentUserName() {
				return "admin";
			}
		});
	}

	@AfterEach
	void tearDown() {
		bed.tx(() -> bed.session.createQuery("delete from Promotion").executeUpdate());
		bed.close();
	}

	// ─── The save ───────────────────────────────────────────────────

	@Test
	@DisplayName("Reserved to MIN-SANTE: saved with its convention, its code shown; null is everybody, as before")
	void savedReserved() throws Exception {
		Promotion saved = service.save(promotion(null, minSante, ""));
		assertEquals(minSante, table.get(saved.getId()).getConventionId());
		assertEquals("MIN-SANTE", saved.getConventionCode());
		Promotion everybody = service.save(promotion(null, null, ""));
		assertNull(table.get(everybody.getId()).getConventionId());
		assertNull(everybody.getConventionCode());
	}

	@Test
	@DisplayName("Changed from MIN-SANTE to POSTE, then back to everybody (not used yet)")
	void changed() throws Exception {
		Promotion saved = service.save(promotion(null, minSante, ""));
		service.save(promotion(saved.getId(), poste, ""));
		assertEquals(poste, table.get(saved.getId()).getConventionId());
		service.save(promotion(saved.getId(), null, ""));
		assertNull(table.get(saved.getId()).getConventionId());
	}

	@Test
	@DisplayName("A convention that does not exist: CONVENTION_PROMOTION_UNKNOWN (400, its id), nothing saved")
	void unknown() {
		ConventionException refused = assertThrows(ConventionException.class, () -> service.save(promotion(null, 999L, "")));
		assertEquals("CONVENTION_PROMOTION_UNKNOWN", refused.getCode());
		assertEquals(400, refused.getStatus());
		assertEquals(999L, refused.getParams().get("id"));
		assertTrue(table.isEmpty());
	}

	@Test
	@DisplayName("Buy N, get M free and buy A, get B (an item or an ERP item number): CONVENTION_PROMOTION_KIND")
	void kinds() throws Exception {
		ConventionException free = assertThrows(ConventionException.class, () -> service.save(promotion(null, minSante,
				",\"promotionType\":\"QUANTITY_PROMOTION\",\"benefitType\":\"FREE_QUANTITY\",\"minimumQuantity\":2,"
						+ "\"freeQuantity\":1")));
		assertEquals("CONVENTION_PROMOTION_KIND", free.getCode());
		assertEquals("FREE_QUANTITY", free.getParams().get("kind"));
		ConventionException cross = assertThrows(ConventionException.class, () -> service.save(promotion(null, minSante,
				",\"promotionType\":\"QUANTITY_PROMOTION\",\"minimumQuantity\":2,\"getNavItemNo\":\"N1\"")));
		assertEquals("CONVENTION_PROMOTION_KIND", cross.getCode());
		assertEquals("CROSS_PRODUCT", cross.getParams().get("kind"));
		// 3.12.0, topic 3: nor a progressive promotion
		ConventionException progressive = assertThrows(ConventionException.class, () -> service.save(promotion(null, minSante,
				",\"promotionType\":\"QUANTITY_PROMOTION\",\"benefitType\":\"PROGRESSIVE_DISCOUNT\",\"progressiveSteps\":\"2:10\"")));
		assertEquals("CONVENTION_PROMOTION_KIND", progressive.getCode());
		assertEquals("PROGRESSIVE_DISCOUNT", progressive.getParams().get("kind"));
		assertTrue(table.isEmpty());
		// "From 2 pieces, 10 %" (no benefit item) may be reserved
		Promotion quantity = assertSaved(promotion(null, minSante,
				",\"promotionType\":\"QUANTITY_PROMOTION\",\"minimumQuantity\":2"));
		assertEquals(minSante, quantity.getConventionId());
	}

	@Test
	@DisplayName("Step 6, D4: a head office saves a reserved promotion with the same rules as a store (no refusal of its own)")
	void headOffice() throws Exception {
		Promotion reserved = assertSaved(promotion(null, minSante, ""));
		assertEquals(minSante, reserved.getConventionId());
		Promotion everybody = service.save(promotion(null, null, ""));
		assertEquals(poste, service.save(promotion(everybody.getId(), poste, "")).getConventionId(), "made reserved");
		assertEquals("CONVENTION_PROMOTION_KIND", assertThrows(ConventionException.class, () -> service.save(promotion(null,
				minSante, ",\"promotionType\":\"QUANTITY_PROMOTION\",\"benefitType\":\"FREE_QUANTITY\","
						+ "\"minimumQuantity\":2,\"freeQuantity\":1"))).getCode(), "the kinds refused there too");
		assertEquals("CONVENTION_PROMOTION_UNKNOWN", assertThrows(ConventionException.class,
				() -> service.save(promotion(null, 999L, ""))).getCode());
	}

	@Test
	@DisplayName("A suspended or expired convention keeps its promotions and takes new ones (nothing special stored)")
	void suspendedOrExpired() throws Exception {
		bed.tx(() -> {
			Convention c = bed.session.get(Convention.class, minSante);
			c.setStatus(ConventionStatus.SUSPENDED);
			return null;
		});
		assertEquals(minSante, service.save(promotion(null, minSante, "")).getConventionId());
	}

	@Test
	@DisplayName("Module off: the value sent is ignored, the stored one kept (a full PUT without the field never clears it)")
	void moduleOffKeepsStored() throws Exception {
		Promotion saved = service.save(promotion(null, minSante, ""));
		enabled = false;
		service.save(promotion(saved.getId(), null, ""));
		assertEquals(minSante, table.get(saved.getId()).getConventionId(), "the field absent: kept");
		service.save(promotion(saved.getId(), poste, ""));
		assertEquals(minSante, table.get(saved.getId()).getConventionId(), "another one sent: ignored");
		Promotion fresh = service.save(promotion(null, poste, ""));
		assertNull(table.get(fresh.getId()).getConventionId(), "a new one: everybody");
		// off: nothing is taken, a head office or a store alike
		assertNull(service.save(promotion(null, minSante, "")).getConventionId());
	}

	@Test
	@DisplayName("Used in a sale: the reservation is locked (conventionId), the rest as before; off, the stored one passes")
	void lockedOnceUsed() throws Exception {
		Promotion saved = service.save(promotion(null, minSante, ""));
		usages = 1;
		service.validateUpdateAllowed(saved.getId(), promotion(saved.getId(), minSante, ""));
		String locked = assertThrows(IllegalStateException.class,
				() -> service.validateUpdateAllowed(saved.getId(), promotion(saved.getId(), poste, ""))).getMessage();
		assertTrue(locked.endsWith("[conventionId]"), locked);
		assertThrows(IllegalStateException.class,
				() -> service.validateUpdateAllowed(saved.getId(), promotion(saved.getId(), null, "")));
		enabled = false;
		service.validateUpdateAllowed(saved.getId(), promotion(saved.getId(), null, "")); // the form without the field
	}

	@Test
	@DisplayName("The promotion's JSON: conventionId read, conventionCode never read from a request")
	void json() throws Exception {
		Promotion read = json.readValue("{\"code\":\"X\",\"conventionId\":" + minSante + ",\"conventionCode\":\"FAKE\"}",
				Promotion.class);
		assertEquals(minSante, read.getConventionId());
		assertNull(read.getConventionCode());
	}

	// ─── The convention's delete, the choices, the codes, the event log ──

	@Test
	@DisplayName("A convention with a promotion reserved to it: CONVENTION_HAS_PROMOTIONS (its count); without, deleted")
	void deleteRefused() {
		persisted("RES-1", poste);
		ConventionService conventions = bed.service;
		ConventionException refused = assertThrows(ConventionException.class, () -> bed.tx(() -> conventions.delete(poste)));
		assertEquals("CONVENTION_HAS_PROMOTIONS", refused.getCode());
		assertEquals(1L, ((Number) refused.getParams().get("promotions")).longValue());
		bed.tx(() -> bed.session.createQuery("delete from Promotion").executeUpdate());
		bed.tx(() -> conventions.delete(poste));
		assertFalse(bed.conventions.findById(poste).isPresent());
	}

	@Test
	@DisplayName("Cards still refuse the delete first (CONVENTION_HAS_CARDS), as in step 1")
	void cardsFirst() {
		persisted("RES-2", minSante);
		bed.card(minSante, "MIN-SANTE-00001", ConventionCardStatus.ACTIVE);
		assertEquals("CONVENTION_HAS_CARDS", assertThrows(ConventionException.class,
				() -> bed.tx(() -> bed.service.delete(minSante))).getCode());
	}

	@Test
	@DisplayName("Choices: in force and to come, by code; never suspended nor expired, but the promotion's own whatever")
	void choices() {
		long upcoming = bed.create(form("BANQUE", bed.today.plusDays(3), null));
		long expired = bed.create(form("ANCIENNE", bed.today.minusDays(60), bed.today.minusDays(1)));
		bed.tx(() -> {
			bed.session.get(Convention.class, poste).setStatus(ConventionStatus.SUSPENDED);
			return null;
		});
		assertEquals(List.of("BANQUE", "MIN-SANTE"), codes(rule.choices(null)));
		assertEquals("UPCOMING", String.valueOf(rule.choices(null).get(0).get("state")));
		assertEquals(List.of("BANQUE", "MIN-SANTE", "POSTE"), codes(rule.choices(poste)), "its own, suspended");
		assertEquals("SUSPENDED", String.valueOf(rule.choices(poste).get(2).get("state")));
		assertEquals(List.of("BANQUE", "MIN-SANTE", "ANCIENNE"), codes(rule.choices(expired)), "its own, expired");
		assertEquals(List.of("BANQUE", "MIN-SANTE"), codes(rule.choices(upcoming)), "its own among them: once");
		assertTrue(rule.choices(null).get(0).keySet().containsAll(List.of("id", "code", "name", "organisation",
				"recognition", "state")));
	}

	@Test
	@DisplayName("The codes on promotions shown (the list): one read for the page, null for everybody")
	void label() {
		Promotion a = new Promotion();
		a.setConventionId(minSante);
		Promotion b = new Promotion();
		b.setConventionId(poste);
		Promotion c = new Promotion();
		rule.label(List.of(a, b, c));
		assertEquals("MIN-SANTE", a.getConventionCode());
		assertEquals("POSTE", b.getConventionCode());
		assertNull(c.getConventionCode());
	}

	@Test
	@DisplayName("Event log: \"Réservée à\" only for a reserved promotion, its code; the details unchanged otherwise")
	void eventLine() throws Exception {
		Promotion everybody = promotion(null, null, "");
		Map<String, String> plain = AdminEvents.describe(everybody);
		assertFalse(plain.containsKey("Réservée à"));
		Promotion reserved = promotion(null, minSante, "");
		rule.label(reserved);
		Map<String, String> withIt = AdminEvents.describe(reserved);
		assertEquals("MIN-SANTE", withIt.get("Réservée à"));
		withIt.remove("Réservée à");
		assertEquals(plain, withIt, "the other details as before");

		// through PROMOTION_SAVED: set, changed, taken off (a detail gone is a change to "—")
		InMemoryEventLog log = new InMemoryEventLog();
		AdminEvents events = new AdminEvents(log.eventLog());
		reserved.setId(41L);
		Promotion toPoste = promotion(null, poste, "");
		toPoste.setId(41L);
		rule.label(toPoste);
		Promotion off = promotion(null, null, "");
		off.setId(41L);
		events.promotionSaved(AdminEvents.describe(everybody), reserved);
		events.promotionSaved(AdminEvents.describe(reserved), toPoste);
		events.promotionSaved(AdminEvents.describe(toPoste), off);
		events.promotionSaved(AdminEvents.describe(off), off);
		List<String> details = log.rows.stream().map(r -> r.getDetails()).collect(Collectors.toList());
		assertEquals(3, details.size(), "the last save changes nothing: " + details);
		assertTrue(details.get(0).endsWith("modifié : Réservée à : — → MIN-SANTE."), details.get(0));
		assertTrue(details.get(1).endsWith("modifié : Réservée à : MIN-SANTE → POSTE."), details.get(1));
		assertTrue(details.get(2).endsWith("modifié : Réservée à : POSTE → —."), details.get(2));
	}

	// ─── Through the API ─────────────────────────────────────────────

	@Test
	@DisplayName("API: a refusal answers {error, code, params} with its status; the lock 409 [conventionId]; the code shown")
	void apiAnswers() throws Exception {
		PromotionAPI api = api();
		ResponseEntity<?> unknown = api.create(promotion(null, 999L, ""));
		assertEquals(400, unknown.getStatusCodeValue());
		Map<?, ?> body = (Map<?, ?>) unknown.getBody();
		assertEquals("CONVENTION_PROMOTION_UNKNOWN", body.get("code"));
		assertEquals(999L, ((Map<?, ?>) body.get("params")).get("id"));
		assertTrue(String.valueOf(body.get("error")).length() > 0);

		ResponseEntity<?> created = api.create(promotion(null, minSante, ""));
		assertEquals(201, created.getStatusCodeValue());
		Promotion saved = (Promotion) created.getBody();
		assertEquals("MIN-SANTE", saved.getConventionCode());
		assertEquals("MIN-SANTE", json.valueToTree(saved).get("conventionCode").asText(), "sent to the form");

		ResponseEntity<?> kind = api.update(saved.getId(), promotion(saved.getId(), minSante,
				",\"benefitType\":\"FREE_QUANTITY\",\"promotionType\":\"QUANTITY_PROMOTION\",\"minimumQuantity\":2,"
						+ "\"freeQuantity\":1"));
		assertEquals(400, kind.getStatusCodeValue());
		assertEquals("CONVENTION_PROMOTION_KIND", ((Map<?, ?>) kind.getBody()).get("code"));

		ResponseEntity<?> updated = api.update(saved.getId(), promotion(saved.getId(), poste, ""));
		assertEquals(200, updated.getStatusCodeValue());
		assertEquals("POSTE", ((Promotion) updated.getBody()).getConventionCode());

		usages = 3;
		ResponseEntity<?> locked = api.update(saved.getId(), promotion(saved.getId(), minSante, ""));
		assertEquals(409, locked.getStatusCodeValue());
		assertTrue(String.valueOf(locked.getBody()).contains("conventionId"), String.valueOf(locked.getBody()));
		assertEquals(poste, table.get(saved.getId()).getConventionId());
	}

	@Test
	@DisplayName("API choices: 404 while the module is off; the promotion's own convention with its state")
	void apiChoices() throws Exception {
		PromotionAPI api = api();
		Promotion saved = service.save(promotion(null, poste, ""));
		bed.tx(() -> {
			bed.session.get(Convention.class, poste).setStatus(ConventionStatus.SUSPENDED);
			return null;
		});
		ResponseEntity<?> none = api.conventionChoices(null);
		assertEquals(200, none.getStatusCodeValue());
		assertEquals(List.of("MIN-SANTE"), codes(choicesOf(none)));
		ResponseEntity<?> own = api.conventionChoices(saved.getId());
		assertEquals(List.of("MIN-SANTE", "POSTE"), codes(choicesOf(own)));
		assertEquals(List.of("MIN-SANTE"), codes(choicesOf(api.conventionChoices(424242L))), "an unknown promotion");
		enabled = false;
		assertEquals(404, api.conventionChoices(null).getStatusCodeValue());
		assertEquals(404, api.conventionChoices(saved.getId()).getStatusCodeValue());
	}

	@Test
	@DisplayName("API events: created, changed and deleted name the convention by its code (store B, 2026-11-28: the delete said \"convention 2\")")
	void apiEvents() throws Exception {
		PromotionAPI api = api();
		InMemoryEventLog log = new InMemoryEventLog();
		inject(api, PromotionAPI.class, "adminEvents", new AdminEvents(log.eventLog()));
		Promotion saved = (Promotion) api.create(promotion(null, minSante, "")).getBody();
		api.update(saved.getId(), promotion(saved.getId(), poste, ""));
		assertEquals(204, api.deleteById(saved.getId()).getStatusCodeValue());
		List<String> details = log.rows.stream().map(r -> r.getDetails()).collect(Collectors.toList());
		assertEquals(3, details.size(), details.toString());
		assertTrue(details.get(0).contains("Réservée à MIN-SANTE"), details.get(0));
		assertTrue(details.get(1).contains("Réservée à : MIN-SANTE → POSTE"), details.get(1));
		assertTrue(details.get(2).contains("supprimé") && details.get(2).contains("Réservée à POSTE"), details.get(2));
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> choicesOf(ResponseEntity<?> answer) {
		return (List<Map<String, Object>>) answer.getBody();
	}

	/** The real PromotionAPI over this test's service, on a store whose promotions are its own. */
	private PromotionAPI api() throws Exception {
		ApplicationModeService mode = new ApplicationModeService();
		inject(mode, ApplicationModeService.class, "environment", new MockEnvironment());
		Method init = ApplicationModeService.class.getDeclaredMethod("initOwnership");
		init.setAccessible(true);
		init.invoke(mode);
		PromotionAPI api = new PromotionAPI();
		inject(api, _BaseController.class, "service", service);
		inject(api, PromotionAPI.class, "promotionService", service);
		inject(api, PromotionAPI.class, "applicationModeService", mode);
		return api;
	}

	// ─── Helpers ─────────────────────────────────────────────────────

	/** A 10 % discount on every item as the form sends it, its id and convention given, then more fields. */
	private Promotion promotion(Long id, Long conventionId, String more) throws Exception {
		String type = more.contains("\"promotionType\"") ? "" : ",\"promotionType\":\"SIMPLE_DISCOUNT\"";
		String benefit = more.contains("\"benefitType\"") ? "" : ",\"benefitType\":\"PERCENTAGE_DISCOUNT\",\"discountPercentage\":10";
		return json.readValue("{" + (id == null ? "" : "\"id\":" + id + ",") + "\"code\":\"RES-" + (id == null ? nextId : id)
				+ "\",\"name\":\"Réservée\",\"scope\":\"ALL_ITEMS\"" + type + benefit
				+ (conventionId == null ? "" : ",\"conventionId\":" + conventionId) + more + "}", Promotion.class);
	}

	private Promotion assertSaved(Promotion promotion) {
		try {
			return table.get(service.save(promotion).getId());
		} catch (Exception e) {
			throw new AssertionError(e);
		}
	}

	/** A promotion row in the H2 tables, reserved to a convention (the delete's count). */
	private void persisted(String code, long conventionId) {
		bed.tx(() -> {
			Promotion p = new Promotion();
			p.setCode(code);
			p.setName(code);
			p.setPromotionType(PromotionType.SIMPLE_DISCOUNT);
			p.setScope(PromotionScope.ALL_ITEMS);
			p.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
			p.setDiscountPercentage(10.0);
			p.setConventionId(conventionId);
			bed.session.persist(p);
			return null;
		});
	}

	private static ConventionService.Form form(String code, LocalDate start, LocalDate end) {
		ConventionService.Form f = ConventionTestBed.form(code);
		f.startDate = start;
		f.endDate = end;
		return f;
	}

	private static List<String> codes(List<Map<String, Object>> choices) {
		return choices.stream().map(c -> (String) c.get("code")).collect(Collectors.toList());
	}

	private PromotionRepository promotions() {
		return proxy(PromotionRepository.class, (method, args) -> {
			switch (method) {
				case "findById":
					return Optional.ofNullable(table.get(args[0]));
				case "countUsages":
					return usages;
				case "deleteById":
					table.remove(args[0]);
					return null;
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
