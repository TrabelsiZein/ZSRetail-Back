package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.dto.PromotionOfItemDTO;
import com.digithink.zsretail.core.link.dto.PromotionCopyDTO;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.PromotionTargetsScriptTest;
import com.digithink.zsretail.core.model.enumeration.PromotionAfterLast;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.12.0, topic 3 (docs/modules/promotion.md, "The progressive promotion"): the save's rule of a progressive promotion
 * through the real PromotionService.save and its lock, the bodies read by Jackson as a request is; then what travels (the
 * copy to the stores, the row of the promotions of an item) and the script's two columns.
 */
class PromotionStepsRuleTest {

	private static final String STEPS = ",\"progressiveSteps\":\"2:10;3:30;4:40\"";

	private final ObjectMapper json = new ObjectMapper().findAndRegisterModules()
			.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
	private Promotion stored;
	private boolean used;
	private PromotionService service;

	@BeforeEach
	void setUp() throws Exception {
		service = new PromotionService() {
			@Override
			public long getUsageCount(Long promotionId) {
				return used ? 1 : 0;
			}
		};
		PromotionRepository repository = (PromotionRepository) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { PromotionRepository.class }, (proxy, method, args) -> {
					switch (method.getName()) {
						case "findById": return Optional.ofNullable(stored);
						case "save":
							stored = (Promotion) args[0];
							stored.setId(1L);
							return stored;
						default: throw new UnsupportedOperationException(method.getName());
					}
				});
		inject(PromotionService.class, "promotionRepository", repository);
		inject(_BaseService.class, "currentUserProvider", new CurrentUserProvider() {
			@Override
			public String getCurrentUserName() {
				return "test";
			}
		});
	}

	// ─── What is stored ───────────────────────────────────────────

	@Test
	@DisplayName("Stored: the steps in their writing, a new cycle when nothing is said, the minimum quantity from the steps,"
			+ " no percentage, amount nor free quantity")
	void stored() throws Exception {
		Promotion p = save(",\"progressiveSteps\":\" 2 : 10,0 ; 3:30;4:40.00\",\"discountPercentage\":50,\"discountAmount\":5,"
				+ "\"freeQuantity\":1,\"minimumQuantity\":9");
		assertEquals("2:10;3:30;4:40", p.getProgressiveSteps());
		assertEquals(PromotionAfterLast.NEW_CYCLE, p.getProgressiveAfterLast());
		assertEquals(2, p.getMinimumQuantity());
		assertNull(p.getDiscountPercentage());
		assertNull(p.getDiscountAmount());
		assertNull(p.getFreeQuantity());
		p = save(",\"progressiveSteps\":\"2:0;3:20\",\"progressiveAfterLast\":\"KEEP_LAST\"");
		assertEquals(PromotionAfterLast.KEEP_LAST, p.getProgressiveAfterLast());
		assertEquals(3, p.getMinimumQuantity(), "buy 2, the 3rd at 20 %: nothing below 3 pieces");
	}

	@Test
	@DisplayName("Any other promotion keeps no steps, whatever is sent")
	void otherKinds() throws Exception {
		Promotion p = service.save(json.readValue("{\"code\":\"P\",\"name\":\"P\",\"promotionType\":\"SIMPLE_DISCOUNT\","
				+ "\"scope\":\"ALL_ITEMS\",\"benefitType\":\"PERCENTAGE_DISCOUNT\",\"discountPercentage\":50" + STEPS
				+ ",\"progressiveAfterLast\":\"KEEP_LAST\"}", Promotion.class));
		assertNull(p.getProgressiveSteps());
		assertNull(p.getProgressiveAfterLast());
		assertEquals(50.0, p.getDiscountPercentage());
	}

	// ─── Refused ──────────────────────────────────────────────────

	@Test
	@DisplayName("A missing step is refused, with the piece expected; 0 is allowed")
	void missingStep() throws Exception {
		assertEquals(3, refused(",\"progressiveSteps\":\"2:10;4:40\"", "PROMOTION_STEPS", "reason", "MISSING_STEP").getParams()
				.get("piece"));
		assertEquals(2, refused(",\"progressiveSteps\":\"3:20\"", "PROMOTION_STEPS", "reason", "MISSING_STEP").getParams()
				.get("piece"));
		assertEquals("2:0;3:20", save(",\"progressiveSteps\":\"2:0;3:20\"").getProgressiveSteps());
	}

	@Test
	@DisplayName("Refused: no steps, a text that is not steps, a percentage out of 0 to 100, no percentage above 0, a piece"
			+ " past the 20th")
	void steps() throws Exception {
		refused("", "PROMOTION_STEPS", "reason", "EMPTY");
		refused(",\"progressiveSteps\":\"\"", "PROMOTION_STEPS", "reason", "EMPTY");
		refused(",\"progressiveSteps\":\"2-10\"", "PROMOTION_STEPS", "reason", "FORMAT");
		refused(",\"progressiveSteps\":\"2:120\"", "PROMOTION_STEPS", "reason", "PERCENTAGE");
		refused(",\"progressiveSteps\":\"2:0;3:0\"", "PROMOTION_STEPS", "reason", "NO_DISCOUNT");
		StringBuilder many = new StringBuilder();
		for (int piece = 2; piece <= 21; piece++) {
			many.append(piece == 2 ? "" : ";").append(piece).append(":5");
		}
		assertEquals(20, refused(",\"progressiveSteps\":\"" + many + "\"", "PROMOTION_STEPS", "reason", "TOO_MANY").getParams()
				.get("most"));
		assertNull(stored, "nothing saved");
	}

	@Test
	@DisplayName("Kinds: always a quantity promotion on articles; never the whole ticket, never buy A get B, never with a"
			+ " remise supplémentaire")
	void kinds() throws Exception {
		assertEquals("CART", refused(STEPS + ",\"scope\":\"CART\"", "PROMOTION_STEPS_KIND", null, null).getParams().get("kind"));
		assertEquals("CART", refused(STEPS + ",\"promotionType\":\"CART_DISCOUNT\"", "PROMOTION_STEPS_KIND", null, null)
				.getParams().get("kind"));
		assertEquals("CROSS_PRODUCT", refused(STEPS + ",\"getNavItemNo\":\"N1\"", "PROMOTION_STEPS_KIND", null, null).getParams()
				.get("kind"));
		assertEquals("CROSS_PRODUCT", refused(STEPS + ",\"getItem\":{\"id\":3}", "PROMOTION_STEPS_KIND", null, null).getParams()
				.get("kind"));
		assertEquals("SIMPLE_DISCOUNT", refused(STEPS + ",\"promotionType\":\"SIMPLE_DISCOUNT\"", "PROMOTION_STEPS_KIND", null,
				null).getParams().get("kind"));
		assertEquals("PROGRESSIVE_DISCOUNT", refused(STEPS + ",\"extraDiscountPercentage\":20,\"extraStartDate\":\"2027-01-01\"",
				"PROMOTION_EXTRA_KIND", null, null).getParams().get("kind"));
		assertNull(stored, "nothing saved");
	}

	// ─── A promotion already used ─────────────────────────────────

	@Test
	@DisplayName("Used in a sale: the steps and what follows the last piece are locked; the same steps written another way, a"
			+ " body without its minimum quantity and the name pass")
	void used() throws Exception {
		save(STEPS);
		used = true;
		save(STEPS + ",\"name\":\"Autre nom\"");
		save(",\"progressiveSteps\":\"2:10.0;3:30;4:40\",\"progressiveAfterLast\":\"NEW_CYCLE\",\"minimumQuantity\":null");
		assertLocked(",\"progressiveSteps\":\"2:10;3:30;4:45\"", "progressiveSteps");
		assertLocked(",\"progressiveSteps\":\"2:10;3:30\"", "progressiveSteps");
		assertLocked(STEPS + ",\"progressiveAfterLast\":\"KEEP_LAST\"", "progressiveSteps");
		assertLocked(",\"progressiveSteps\":\"2:0;3:30;4:40\"", "minimumQuantity");
		Promotion percentage = json.readValue("{\"code\":\"PROG\",\"name\":\"P\",\"promotionType\":\"QUANTITY_PROMOTION\","
				+ "\"scope\":\"ALL_ITEMS\",\"benefitType\":\"PERCENTAGE_DISCOUNT\",\"discountPercentage\":10,\"minimumQuantity\":2}",
				Promotion.class);
		String message = assertThrows(IllegalStateException.class, () -> service.validateUpdateAllowed(1L, percentage))
				.getMessage();
		assertTrue(message.contains("benefitType") && message.contains("progressiveSteps"), message);
		assertEquals("2:10;3:30;4:40", stored.getProgressiveSteps());
	}

	// ─── What travels ─────────────────────────────────────────────

	@Test
	@DisplayName("The copy to the stores carries the steps; any other promotion's copy is the JSON of before, without the keys")
	void copy() throws Exception {
		Promotion progressive = save(STEPS + ",\"progressiveAfterLast\":\"KEEP_LAST\"");
		String copied = json.writeValueAsString(PromotionCopyDTO.of(progressive));
		assertTrue(copied.contains("\"progressiveSteps\":\"2:10;3:30;4:40\""), copied);
		assertTrue(copied.contains("\"progressiveAfterLast\":\"KEEP_LAST\""), copied);
		assertTrue(copied.contains("\"benefitType\":\"PROGRESSIVE_DISCOUNT\""), copied);
		PromotionCopyDTO read = json.readValue(copied, PromotionCopyDTO.class);
		assertEquals("2:10;3:30;4:40", read.getProgressiveSteps());
		assertEquals(PromotionAfterLast.KEEP_LAST, read.getProgressiveAfterLast());
		assertEquals(2, read.getMinimumQuantity());
		Promotion other = new Promotion();
		other.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
		assertFalse(json.writeValueAsString(PromotionCopyDTO.of(other)).contains("progressive"));
	}

	@Test
	@DisplayName("A row of the promotions of an item: the steps and what follows them; no key without them")
	void rowOfAnItem() throws Exception {
		LocalDate today = LocalDate.of(2027, 1, 10);
		assertFalse(json.writeValueAsString(PromotionOfItemDTO.of(new Promotion(), today)).contains("progressive"));
		PromotionOfItemDTO row = PromotionOfItemDTO.of(save(STEPS), today);
		assertEquals("2:10;3:30;4:40", row.getProgressiveSteps());
		assertEquals("NEW_CYCLE", row.getProgressiveAfterLast());
		assertEquals("PROGRESSIVE_DISCOUNT", row.getBenefitType());
	}

	// ─── The script ───────────────────────────────────────────────

	@Test
	@DisplayName("db/3.12.0/update.sql: the promotion's two columns, nullable, in Hibernate's form, each guarded; no data")
	void script() throws Exception {
		List<String> ddl = PromotionTargetsScriptTest.hibernateDdl();
		String table = ddl.stream().filter(s -> s.startsWith("create table promotion ")).findFirst().get();
		List<String> expected = new ArrayList<>();
		for (String column : new String[] { "progressive_steps varchar(255)", "progressive_after_last varchar(20)" }) {
			assertTrue(table.contains(" " + column + ","), "nullable, no default: " + table);
			expected.add("if object_id(n'promotion', n'u') is not null and col_length(n'promotion', n'" + column.split(" ")[0]
					+ "') is null alter table promotion add " + column + "; go");
		}
		assertEquals(String.join(" ", expected), PromotionTargetsScriptTest.section("3.12.0", "promotion-progressive"));
	}

	// ─── Helpers ──────────────────────────────────────────────────

	/** A progressive promotion on all the items, as PUT /promotion/{id} does once one is stored (the lock, then the save). */
	private Promotion save(String more) throws Exception {
		Promotion body = read(more);
		if (stored != null) {
			service.validateUpdateAllowed(1L, body);
			body.setId(1L);
		}
		return service.save(body);
	}

	private Promotion read(String more) throws Exception {
		String type = more.contains("\"promotionType\"") ? "" : ",\"promotionType\":\"QUANTITY_PROMOTION\"";
		String scope = more.contains("\"scope\"") ? "" : ",\"scope\":\"ALL_ITEMS\"";
		String name = more.contains("\"name\"") ? "" : ",\"name\":\"Progressive\"";
		return json.readValue("{\"code\":\"PROG\",\"benefitType\":\"PROGRESSIVE_DISCOUNT\"" + type + scope + name + more + "}",
				Promotion.class);
	}

	private ConventionException refused(String more, String code, String param, String value) {
		ConventionException e = assertThrows(ConventionException.class, () -> save(more), more);
		assertEquals(code, e.getCode(), more);
		assertEquals(400, e.getStatus());
		if (param != null) {
			assertEquals(value, e.getParams().get(param), more);
		}
		return e;
	}

	private void assertLocked(String more, String field) throws Exception {
		Promotion body = read(more);
		String message = assertThrows(IllegalStateException.class, () -> service.validateUpdateAllowed(1L, body)).getMessage();
		assertTrue(message.contains(field), message);
	}

	private void inject(Class<?> owner, String name, Object value) throws Exception {
		java.lang.reflect.Field field = owner.getDeclaredField(name);
		field.setAccessible(true);
		field.set(service, value);
	}
}
