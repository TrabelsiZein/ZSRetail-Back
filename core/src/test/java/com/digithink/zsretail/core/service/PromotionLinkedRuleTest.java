package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.link.dto.PromotionCopyDTO;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.PromotionPart;
import com.digithink.zsretail.core.model.PromotionTargetsScriptTest;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionPartLevel;
import com.digithink.zsretail.core.model.enumeration.PromotionPartRole;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.12.0, the linked offers (docs/modules/promotion.md, "Linked offers"): the save's rule through the real
 * PromotionService.save and its lock, the bodies read by Jackson as a request is; what travels to the stores; the script.
 */
class PromotionLinkedRuleTest {

	private static final String BUY = "{\"part\":\"BUY\",\"level\":\"ITEM_FAMILY\",\"code\":\"FA\"}";
	private static final String GIFT = "{\"part\":\"GIFT\",\"level\":\"ITEM\",\"code\":\"I5\"}";
	private static final String PARTS = ",\"parts\":[" + BUY + "," + GIFT + "]";
	private static final String FREE = ",\"benefitType\":\"FREE_QUANTITY\"";
	private static final String HALF = ",\"benefitType\":\"PERCENTAGE_DISCOUNT\",\"discountPercentage\":50";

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
	@DisplayName("Stored: scope LINKED and type LINKED_OFFER (either one sent), its parts cleaned, N 1 by default, a free gift of one piece")
	void stored() throws Exception {
		Promotion free = save(FREE + ",\"minimumQuantity\":2,\"freeQuantity\":3,\"discountAmount\":7,\"minimumAmount\":50,"
				+ "\"discountPerPiece\":true,\"giftLabel\":\"  un article offert  \",\"parts\":[" + BUY + "," + GIFT + "," + BUY
				+ ",{\"part\":\"GIFT\",\"level\":\"SECTION\",\"code\":\"  S1 \"},{\"part\":\"GIFT\",\"level\":\"SECTION\",\"code\":\" \"},"
				+ "{\"part\":\"GIFT\",\"code\":\"X\"},{\"level\":\"ITEM\",\"code\":\"X\"}]");
		assertEquals(PromotionScope.LINKED, free.getScope());
		assertEquals(PromotionType.LINKED_OFFER, free.getPromotionType());
		assertTrue(Promotion.isLinked(free));
		assertEquals(List.of("BUY ITEM_FAMILY FA", "GIFT ITEM I5", "GIFT SECTION S1"), parts(free), "each once, complete rows only");
		assertEquals(2, free.getMinimumQuantity());
		assertEquals(1, free.getFreeQuantity(), "one piece");
		assertNull(free.getDiscountAmount());
		assertNull(free.getMinimumAmount());
		assertNull(free.getDiscountPerPiece());
		assertEquals("un article offert", free.getGiftLabel());
		stored = null;
		Promotion half = service.save(json.readValue("{\"code\":\"L\",\"name\":\"L\",\"promotionType\":\"LINKED_OFFER\",\"scope\":\"ITEM\","
				+ "\"item\":{\"id\":9},\"freeQuantity\":2" + HALF + PARTS + "}", Promotion.class));
		assertEquals(PromotionScope.LINKED, half.getScope(), "by its type");
		assertNull(half.getItem(), "its articles are its parts");
		assertEquals(1, half.getMinimumQuantity());
		assertNull(half.getFreeQuantity());
		assertEquals(50.0, half.getDiscountPercentage());
		assertNull(half.getGiftLabel());
		stored = null;
		assertEquals(100, save(FREE + PARTS + ",\"giftLabel\":\"" + "x".repeat(140) + "\"").getGiftLabel().length());
	}

	@Test
	@DisplayName("Any other promotion keeps no part and no gift label")
	void otherPromotion() throws Exception {
		Promotion other = service.save(json.readValue("{\"code\":\"P\",\"name\":\"P\",\"promotionType\":\"SIMPLE_DISCOUNT\","
				+ "\"scope\":\"ALL_ITEMS\",\"giftLabel\":\"cadeau\"" + HALF + PARTS + "}", Promotion.class));
		assertTrue(other.getParts().isEmpty());
		assertNull(other.getGiftLabel());
		assertFalse(Promotion.isLinked(other));
	}

	// ─── Refused ──────────────────────────────────────────────────

	@Test
	@DisplayName("Refused: without the articles to buy or those of the gift; a benefit that is not free or a percentage up to 100")
	void refused() throws Exception {
		refused(FREE + ",\"parts\":[" + GIFT + "]", PromotionLinkedRule.PART, "part", "BUY");
		refused(FREE + ",\"parts\":[" + BUY + "]", PromotionLinkedRule.PART, "part", "GIFT");
		refused(FREE, PromotionLinkedRule.PART, "part", "BUY");
		refused(FREE + ",\"parts\":[" + BUY + ",{\"part\":\"GIFT\",\"level\":\"ITEM\",\"code\":\" \"}]", PromotionLinkedRule.PART, "part",
				"GIFT");
		refused(",\"benefitType\":\"FIXED_DISCOUNT\",\"discountAmount\":5" + PARTS, PromotionLinkedRule.BENEFIT, "benefitType",
				"FIXED_DISCOUNT");
		refused(",\"benefitType\":\"PERCENTAGE_DISCOUNT\"" + PARTS, PromotionLinkedRule.BENEFIT, "benefitType", "PERCENTAGE_DISCOUNT");
		refused(",\"benefitType\":\"PERCENTAGE_DISCOUNT\",\"discountPercentage\":0" + PARTS, PromotionLinkedRule.BENEFIT, "benefitType",
				"PERCENTAGE_DISCOUNT");
		refused(",\"benefitType\":\"PERCENTAGE_DISCOUNT\",\"discountPercentage\":101" + PARTS, PromotionLinkedRule.BENEFIT, "benefitType",
				"PERCENTAGE_DISCOUNT");
		refused(PARTS, PromotionLinkedRule.BENEFIT, "benefitType", null);
		assertNull(stored, "nothing saved");
		assertEquals(100.0, save(",\"benefitType\":\"PERCENTAGE_DISCOUNT\",\"discountPercentage\":100" + PARTS).getDiscountPercentage());
	}

	@Test
	@DisplayName("Refused: for the members, with a soldé condition, with a remise supplémentaire: a linked offer is for everybody")
	void notAllowed() throws Exception {
		refused(HALF + PARTS + ",\"memberOnly\":true", PromotionLinkedRule.NOT_ALLOWED, "field", "memberOnly");
		refused(HALF + PARTS + ",\"clearanceCondition\":\"CLEARANCE_ONLY\"", PromotionLinkedRule.NOT_ALLOWED, "field",
				"clearanceCondition");
		refused(HALF + PARTS + ",\"extraDiscountPercentage\":10,\"extraStartDate\":\"2027-01-01\",\"extraEndDate\":\"2027-01-31\","
				+ "\"startDate\":\"2027-01-01\",\"endDate\":\"2027-01-31\"", PromotionLinkedRule.NOT_ALLOWED, "field",
				"extraDiscountPercentage");
		assertNull(stored, "nothing saved");
	}

	// ─── "A + B gives C free" ─────────────────────────────────────

	@Test
	@DisplayName("\"A + B gives C free\": a linked offer with a second list to buy (BUY_2): free only, one piece of each whatever N is"
			+ " sent; a percentage is refused; the second list is locked with the others; it travels in the copy")
	void pair() throws Exception {
		String with = "{\"part\":\"BUY_2\",\"level\":\"CATEGORY\",\"code\":\"C2\"}";
		Promotion pair = save(FREE + ",\"minimumQuantity\":3,\"parts\":[" + BUY + "," + with + "," + GIFT + "]");
		assertTrue(PromotionLinkedRule.pair(pair));
		assertEquals(List.of("BUY ITEM_FAMILY FA", "BUY_2 CATEGORY C2", "GIFT ITEM I5"), parts(pair));
		assertEquals(1, pair.getMinimumQuantity(), "once per ticket: one piece of each");
		assertEquals(1, pair.getFreeQuantity());
		String copied = json.writeValueAsString(PromotionCopyDTO.of(pair));
		assertTrue(copied.contains("{\"part\":\"BUY_2\",\"level\":\"CATEGORY\",\"code\":\"C2\"}"), copied);
		assertEquals(PromotionCopyDTO.of(pair), json.readValue(copied, PromotionCopyDTO.class));
		used = true;
		assertLocked(FREE + PARTS, "parts");
		assertLocked(FREE + ",\"parts\":[" + BUY + ",{\"part\":\"BUY_2\",\"level\":\"CATEGORY\",\"code\":\"C3\"}," + GIFT + "]", "parts");
		used = false;
		stored = null;
		refused(HALF + ",\"parts\":[" + BUY + "," + with + "," + GIFT + "]", PromotionLinkedRule.BENEFIT, "benefitType",
				"PERCENTAGE_DISCOUNT");
		refused(FREE + ",\"parts\":[" + with + "," + GIFT + "]", PromotionLinkedRule.PART, "part", "BUY");
		assertNull(stored);
		assertFalse(PromotionLinkedRule.pair(save(FREE + PARTS)), "without a second list: for N of A, one of B");
	}

	// ─── By the ticket's amount ───────────────────────────────────

	@Test
	@DisplayName("By the ticket's amount: no article to buy and a minimumAmount: kept, one piece per ticket, free or at a percentage; with a"
			+ " row to buy no amount is kept; no amount, 0, or a second list alone: refused; the amount is locked and travels")
	void byAmount() throws Exception {
		String gift = ",\"parts\":[" + GIFT + "]";
		Promotion half = save(HALF + ",\"minimumAmount\":200,\"minimumQuantity\":4" + gift);
		assertTrue(PromotionLinkedRule.byAmount(half));
		assertEquals("200.0 1 50.0 null", half.getMinimumAmount() + " " + half.getMinimumQuantity() + " " + half.getDiscountPercentage() + " "
				+ half.getFreeQuantity());
		stored = null;
		Promotion free = save(FREE + ",\"minimumAmount\":200" + gift);
		assertEquals("200.0 1 1", free.getMinimumAmount() + " " + free.getMinimumQuantity() + " " + free.getFreeQuantity());
		java.util.Map<String, String> said = com.digithink.zsretail.core.eventlog.service.AdminEvents.describe(free);
		assertEquals("Avantage sur d'autres articles", said.get("Type"), "the name of the form's card, its amount beside");
		assertTrue(said.get("Montant minimum").startsWith("200"), said.toString());
		String copied = json.writeValueAsString(PromotionCopyDTO.of(free));
		assertTrue(copied.contains("\"minimumAmount\":200.0"), copied);
		used = true;
		assertLocked(FREE + ",\"minimumAmount\":150" + gift, "minimumAmount");
		used = false;
		stored = null;
		Promotion bought = save(FREE + ",\"minimumAmount\":200" + PARTS);
		assertNull(bought.getMinimumAmount(), "with articles to buy: as before");
		assertFalse(PromotionLinkedRule.byAmount(bought));
		stored = null;
		refused(FREE + ",\"minimumAmount\":0" + gift, PromotionLinkedRule.PART, "part", "BUY");
		refused(FREE + ",\"minimumAmount\":-5" + gift, PromotionLinkedRule.PART, "part", "BUY");
		refused(FREE + ",\"minimumAmount\":200,\"parts\":[{\"part\":\"BUY_2\",\"level\":\"CATEGORY\",\"code\":\"C2\"}," + GIFT + "]",
				PromotionLinkedRule.PART, "part", "BUY");
		refused(FREE + ",\"minimumAmount\":200", PromotionLinkedRule.PART, "part", "GIFT");
	}

	// ─── A promotion already used ─────────────────────────────────

	@Test
	@DisplayName("Used in a sale: the parts are locked (one added, one removed, one changed); the same parts in another order and the label pass")
	void used() throws Exception {
		save(HALF + PARTS);
		used = true;
		save(HALF + ",\"parts\":[" + GIFT + ",{\"part\":\"BUY\",\"level\":\"ITEM_FAMILY\",\"code\":\" FA \"}],\"giftLabel\":\"un cadeau\"");
		assertEquals("un cadeau", stored.getGiftLabel());
		assertLocked(HALF + ",\"parts\":[" + BUY + "," + GIFT + ",{\"part\":\"GIFT\",\"level\":\"ITEM\",\"code\":\"I6\"}]", "parts");
		assertLocked(HALF + ",\"parts\":[" + BUY + ",{\"part\":\"GIFT\",\"level\":\"ITEM\",\"code\":\"I6\"}]", "parts");
		assertLocked(HALF + ",\"parts\":[" + BUY + ",{\"part\":\"GIFT\",\"level\":\"NAV_ITEM\",\"code\":\"I5\"}]", "parts");
		assertEquals(List.of("BUY ITEM_FAMILY FA", "GIFT ITEM I5"), parts(stored));
	}

	// ─── An item against a part ───────────────────────────────────

	@Test
	@DisplayName("An item is of a part by its code at the row's level, in any case, the spaces around left out; never by an empty code")
	void reaches() throws Exception {
		Promotion offer = save(FREE + ",\"parts\":[{\"part\":\"BUY\",\"level\":\"ITEM_FAMILY\",\"code\":\"fa\"},"
				+ "{\"part\":\"BUY\",\"level\":\"NAV_ITEM\",\"code\":\"N-1\"}," + GIFT + "]");
		Item item = new Item();
		item.setItemCode("I5 ");
		assertTrue(PromotionLinkedRule.reaches(offer, PromotionPartRole.GIFT, item));
		assertFalse(PromotionLinkedRule.reaches(offer, PromotionPartRole.BUY, item), "no famille, no ERP number");
		ItemFamily family = new ItemFamily();
		family.setCode("FA");
		item.setItemFamily(family);
		assertTrue(PromotionLinkedRule.reaches(offer, PromotionPartRole.BUY, item));
		Item variant = new Item();
		variant.setItemCode("V1");
		variant.setNavItemNo("n-1");
		assertTrue(PromotionLinkedRule.reaches(offer, PromotionPartRole.BUY, variant));
		assertFalse(PromotionLinkedRule.reaches(offer, PromotionPartRole.GIFT, variant));
		assertEquals("", PromotionLinkedRule.key("  "));
		assertNull(PromotionLinkedRule.codeOf(PromotionPartLevel.SECTION, new Item()));
	}

	// ─── What travels ─────────────────────────────────────────────

	@Test
	@DisplayName("The copy to the stores carries the parts, sorted, and the label; any other promotion's copy has neither key")
	void copy() throws Exception {
		String copied = json.writeValueAsString(PromotionCopyDTO.of(save(HALF + ",\"giftLabel\":\"un cadeau\",\"parts\":[" + GIFT + "," + BUY
				+ "]")));
		assertTrue(copied.contains("\"parts\":[{\"part\":\"BUY\",\"level\":\"ITEM_FAMILY\",\"code\":\"FA\"},"
				+ "{\"part\":\"GIFT\",\"level\":\"ITEM\",\"code\":\"I5\"}]"), copied);
		assertTrue(copied.contains("\"giftLabel\":\"un cadeau\""), copied);
		assertTrue(copied.contains("\"scope\":\"LINKED\""), copied);
		PromotionCopyDTO read = json.readValue(copied, PromotionCopyDTO.class);
		assertEquals(2, read.getParts().size());
		assertEquals(new PromotionPart(PromotionPartRole.GIFT, PromotionPartLevel.ITEM, "I5"), read.getParts().get(1));
		assertEquals(PromotionCopyDTO.of(stored), read, "the store compares what it holds with what comes");
		Promotion other = new Promotion();
		other.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
		String plain = json.writeValueAsString(PromotionCopyDTO.of(other));
		assertFalse(plain.contains("parts"), plain);
		assertFalse(plain.contains("giftLabel"), plain);
	}

	// ─── The script ───────────────────────────────────────────────

	@Test
	@DisplayName("db/3.12.0/update.sql: the table of the parts and the label's column, in Hibernate's form, guarded; no data")
	void script() throws Exception {
		List<String> ddl = PromotionTargetsScriptTest.hibernateDdl();
		String table = ddl.stream().filter(s -> s.startsWith("create table promotion_part ")).findFirst().get();
		String key = ddl.stream().filter(s -> s.contains("fk_promotion_part_promotion")).findFirst().get();
		String promotion = ddl.stream().filter(s -> s.startsWith("create table promotion ")).findFirst().get();
		assertTrue(promotion.contains(" gift_label varchar(100),"), "nullable: " + promotion);
		String section = PromotionTargetsScriptTest.section("3.12.0", "promotion-linked");
		assertTrue(section.contains("if object_id(n'promotion', n'u') is not null and object_id(n'promotion_part', n'u') is null "
				+ table), table + "\n" + section);
		assertTrue(section.contains(key), key + "\n" + section);
		assertTrue(section.contains("if object_id(n'promotion', n'u') is not null and col_length(n'promotion', n'gift_label') is null"
				+ " alter table promotion add gift_label varchar(100)"), section);
		assertFalse(section.contains("insert "), "no data");
	}

	// ─── Helpers ──────────────────────────────────────────────────

	/** A linked offer, as POST then PUT /promotion/{id} do (the lock, then the save). */
	private Promotion save(String more) throws Exception {
		Promotion body = read(more);
		if (stored != null) {
			service.validateUpdateAllowed(1L, body);
			body.setId(1L);
		}
		return service.save(body);
	}

	private Promotion read(String more) throws Exception {
		return json.readValue("{\"code\":\"LIE\",\"name\":\"Offre liée\",\"scope\":\"LINKED\"" + more + "}", Promotion.class);
	}

	private static List<String> parts(Promotion promotion) {
		return promotion.getParts().stream().map(part -> part.getPart() + " " + part.getLevel() + " " + part.getCode()).sorted()
				.collect(Collectors.toList());
	}

	private void refused(String more, String code, String param, String value) {
		ConventionException e = assertThrows(ConventionException.class, () -> save(more), more);
		assertEquals(code, e.getCode(), more);
		assertEquals(400, e.getStatus());
		assertEquals(value, e.getParams().get(param), more);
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
