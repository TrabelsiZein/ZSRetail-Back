package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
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
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.PromotionTargetsScriptTest;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.11.0 (ZEN, docs/modules/promotion.md, "Remise supplémentaire"): the save rule of the extra discount through the real
 * PromotionService.save and its lock, the bodies read by Jackson as a request is; one promotion stored, valid from the
 * 1st to the 31st of January 2027.
 */
class PromotionExtraRuleTest {

	private static final String DATES = ",\"startDate\":\"2027-01-01\",\"endDate\":\"2027-01-31\"";
	private static final String EXTRA = extra("20", "2027-01-25", "2027-01-31");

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
	@DisplayName("Stored as sent; no extra: three nulls, as every promotion of before")
	void stored() throws Exception {
		assertExtra(save(DATES), null, null, null);
		assertExtra(save(DATES + EXTRA), 20.0, "2027-01-25", "2027-01-31");
		assertExtra(save(DATES + extra("12.5", "2027-01-01", null)), 12.5, "2027-01-01", null);
	}

	@Test
	@DisplayName("Absent: the stored extra kept; a date alone changes that date; 0 removes; a percentage comes with its dates,"
			+ " an empty end removing the stored one")
	void absentOrRemoved() throws Exception {
		save(DATES + EXTRA);
		assertExtra(save(DATES + ",\"name\":\"other\""), 20.0, "2027-01-25", "2027-01-31");
		assertExtra(save(DATES + ",\"extraEndDate\":\"2027-01-30\""), 20.0, "2027-01-25", "2027-01-30");
		assertExtra(save(DATES + extra("30", "2027-01-26", null)), 30.0, "2027-01-26", null);
		refused(DATES + ",\"extraDiscountPercentage\":40", "PROMOTION_EXTRA_DATES", "reason", "START_REQUIRED");
		assertExtra(save(DATES + extra("0", "2027-01-26", "2027-01-28")), null, null, null);
		assertExtra(save(DATES), null, null, null);
	}

	// ─── Refused ──────────────────────────────────────────────────

	@Test
	@DisplayName("The percentage above 0 and below 100; dates without a percentage refused")
	void percentage() throws Exception {
		for (String wrong : new String[] { "-5", "100", "140" }) {
			refused(DATES + extra(wrong, "2027-01-25", null), "PROMOTION_EXTRA_PERCENTAGE", null, null);
		}
		refused(DATES + ",\"extraStartDate\":\"2027-01-25\"", "PROMOTION_EXTRA_PERCENTAGE", null, null);
		save(DATES + extra("99.5", "2027-01-25", null));
		save(DATES + extra("0.5", "2027-01-25", null));
	}

	@Test
	@DisplayName("The start needed; inside the promotion's dates, their first and last day included; no limit where it has none")
	void dates() throws Exception {
		save(DATES + extra("20", "2027-01-01", "2027-01-31"));
		save(DATES + extra("20", "2027-01-31", "2027-01-31"));
		refused(DATES + extra("20", null, "2027-01-31"), "PROMOTION_EXTRA_DATES", "reason", "START_REQUIRED");
		refused(DATES + extra("20", "2027-01-25", "2027-01-24"), "PROMOTION_EXTRA_DATES", "reason", "END_BEFORE_START");
		refused(DATES + extra("20", "2026-12-31", "2027-01-31"), "PROMOTION_EXTRA_DATES", "reason", "BEFORE_PROMOTION");
		refused(DATES + extra("20", "2027-01-25", "2027-02-01"), "PROMOTION_EXTRA_DATES", "reason", "AFTER_PROMOTION");
		refused(DATES + extra("20", "2027-02-01", null), "PROMOTION_EXTRA_DATES", "reason", "AFTER_PROMOTION");
		save(extra("20", "2020-01-01", "2030-01-01")); // the promotion without dates
	}

	@Test
	@DisplayName("The promotion's own dates changed: the kept extra checked again, the message says what to do")
	void promotionDatesChanged() throws Exception {
		save(DATES + EXTRA);
		ConventionException e = refused(",\"startDate\":\"2027-01-01\",\"endDate\":\"2027-01-28\"", "PROMOTION_EXTRA_DATES",
				"reason", "AFTER_PROMOTION");
		assertEquals("The extra discount ends on 2027-01-31, after the end of the promotion (2027-01-28): change the dates of"
				+ " the extra discount or remove it.", e.getMessage());
		assertEquals("2027-01-28", e.getParams().get("promotionEnd"));
		refused(",\"startDate\":\"2027-01-26\",\"endDate\":\"2027-01-31\"", "PROMOTION_EXTRA_DATES", "reason",
				"BEFORE_PROMOTION");
		assertExtra(save(",\"startDate\":\"2027-01-01\",\"endDate\":\"2027-02-28\""), 20.0, "2027-01-25", "2027-01-31");
		save(DATES + extra("20", "2027-01-25", null)); // without an end it follows the promotion's
		assertExtra(save(",\"startDate\":\"2027-01-01\",\"endDate\":\"2027-01-28\""), 20.0, "2027-01-25", null);
	}

	@Test
	@DisplayName("Kinds: a percentage or a fixed amount, from N pieces, for members or a convention; never free pieces, buy A"
			+ " get B, nor the whole ticket")
	void kinds() throws Exception {
		Promotion fixed = promotion();
		fixed.setBenefitType(PromotionBenefitType.FIXED_DISCOUNT);
		Promotion fromThree = promotion();
		fromThree.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		fromThree.setMinimumQuantity(3);
		Promotion members = promotion();
		members.setMemberOnly(true);
		Promotion reserved = promotion();
		reserved.setConventionId(1L);
		for (Promotion p : new Promotion[] { promotion(), fixed, fromThree, members, reserved }) {
			assertDoesNotThrow(() -> PromotionExtraRule.apply(p, null));
		}

		Promotion free = promotion();
		free.setBenefitType(PromotionBenefitType.FREE_QUANTITY);
		Promotion cross = promotion();
		cross.setGetItem(new Item());
		Promotion crossNav = promotion();
		crossNav.setGetNavItemNo("1000");
		Promotion cart = promotion();
		cart.setScope(PromotionScope.CART);
		Object[][] refused = { { free, "FREE_QUANTITY" }, { cross, "CROSS_PRODUCT" }, { crossNav, "CROSS_PRODUCT" },
				{ cart, "CART" } };
		for (Object[] each : refused) {
			ConventionException e = assertThrows(ConventionException.class,
					() -> PromotionExtraRule.apply((Promotion) each[0], null));
			assertEquals("PROMOTION_EXTRA_KIND", e.getCode());
			assertEquals(each[1], e.getParams().get("kind"));
		}
	}

	// ─── A promotion already used ─────────────────────────────────

	@Test
	@DisplayName("Used in a sale: the extra added, changed and removed; the promotion's own percentage stays locked")
	void used() throws Exception {
		save(DATES);
		used = true;
		assertExtra(save(DATES + EXTRA), 20.0, "2027-01-25", "2027-01-31");
		assertExtra(save(DATES + extra("30", "2027-01-26", null)), 30.0, "2027-01-26", null);
		assertExtra(save(DATES + extra("0", null, null)), null, null, null);
		Promotion other = read(DATES);
		other.setDiscountPercentage(60.0);
		assertThrows(IllegalStateException.class, () -> service.validateUpdateAllowed(1L, other));
	}

	// ─── The promotions of an item ────────────────────────────────

	@Test
	@DisplayName("A row of the promotions of an item: the extra percentage and its dates; no key without one")
	void rowOfAnItem() throws Exception {
		com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper()
				.findAndRegisterModules();
		LocalDate today = LocalDate.of(2027, 1, 10);
		Promotion p = new Promotion();
		assertTrue(!json.writeValueAsString(com.digithink.zsretail.core.dto.PromotionOfItemDTO.of(p, today)).contains("extra"));
		p.setExtraDiscountPercentage(20.0);
		p.setExtraStartDate(LocalDate.of(2027, 1, 25)); // to come: shown all the same
		com.digithink.zsretail.core.dto.PromotionOfItemDTO row = com.digithink.zsretail.core.dto.PromotionOfItemDTO.of(p, today);
		assertEquals(20.0, row.getExtraDiscountPercentage());
		assertEquals(LocalDate.of(2027, 1, 25), row.getExtraStartDate());
		assertTrue(!json.writeValueAsString(row).contains("extraEndDate"), "no end: with the promotion");
		p.setExtraEndDate(LocalDate.of(2027, 1, 31));
		assertEquals(LocalDate.of(2027, 1, 31), com.digithink.zsretail.core.dto.PromotionOfItemDTO.of(p, today).getExtraEndDate());
	}

	// ─── The script ───────────────────────────────────────────────

	@Test
	@DisplayName("db/3.11.0/update.sql: nullable columns in Hibernate's form, each guarded: the promotion's three, the sale"
			+ " line's two, the head office copy's two (HoPromotionExtraColumnsTest); no data")
	void script() throws Exception {
		List<String> ddl = PromotionTargetsScriptTest.hibernateDdl();
		List<String> expected = new ArrayList<>();
		for (String[] c : new String[][] { { "promotion", "extra_discount_percentage double precision" },
				{ "promotion", "extra_start_date date" }, { "promotion", "extra_end_date date" },
				{ "sales_line", "promotion_extra_percentage double precision" },
				{ "sales_line", "promotion_extra_amount double precision" },
				{ "ho_ticket_line", "promotion_extra_percentage double precision" },
				{ "ho_ticket_line", "promotion_extra_amount double precision" } }) {
			if (!c[0].startsWith("ho_")) { // core does not know the head office's tables
				String table = ddl.stream().filter(s -> s.startsWith("create table " + c[0] + " ")).findFirst().get();
				assertTrue(table.contains(" " + c[1] + ","), "nullable, no default: " + table);
			}
			expected.add("if object_id(n'" + c[0] + "', n'u') is not null and col_length(n'" + c[0] + "', n'"
					+ c[1].split(" ")[0] + "') is null alter table " + c[0] + " add " + c[1] + "; go");
		}
		assertEquals(String.join(" ", expected), PromotionTargetsScriptTest.section("3.11.0", "promotion-extra"));
	}

	// ─── Helpers ──────────────────────────────────────────────────

	private static String extra(String percentage, String start, String end) {
		return ",\"extraDiscountPercentage\":" + percentage + ",\"extraStartDate\":" + quoted(start) + ",\"extraEndDate\":"
				+ quoted(end);
	}

	private static String quoted(String date) {
		return date == null ? "null" : "\"" + date + "\"";
	}

	/** A 50 % promotion on all the items, as PUT /promotion/{id} does once one is stored (the lock, then the save). */
	private Promotion save(String more) throws Exception {
		Promotion body = read(more);
		if (stored != null) {
			service.validateUpdateAllowed(1L, body);
			body.setId(1L);
		}
		return service.save(body);
	}

	private Promotion read(String more) throws Exception {
		return json.readValue("{\"code\":\"HOMME50\",\"name\":\"Homme\",\"promotionType\":\"SIMPLE_DISCOUNT\","
				+ "\"scope\":\"ALL_ITEMS\",\"benefitType\":\"PERCENTAGE_DISCOUNT\",\"discountPercentage\":50" + more + "}",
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

	private static Promotion promotion() {
		Promotion p = new Promotion();
		p.setPromotionType(PromotionType.SIMPLE_DISCOUNT);
		p.setScope(PromotionScope.ALL_ITEMS);
		p.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
		p.setExtraDiscountPercentage(20.0);
		p.setExtraStartDate(LocalDate.of(2027, 1, 25));
		return p;
	}

	private static void assertExtra(Promotion p, Double percentage, String start, String end) {
		assertEquals(percentage, p.getExtraDiscountPercentage());
		if (start == null) {
			assertNull(p.getExtraStartDate());
		} else {
			assertEquals(LocalDate.parse(start), p.getExtraStartDate());
		}
		assertEquals(end == null ? null : LocalDate.parse(end), p.getExtraEndDate());
	}

	private void inject(Class<?> owner, String name, Object value) throws Exception {
		java.lang.reflect.Field field = owner.getDeclaredField(name);
		field.setAccessible(true);
		field.set(service, value);
	}
}
