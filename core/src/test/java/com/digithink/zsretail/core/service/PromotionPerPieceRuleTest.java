package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.LocalDate;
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
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.utils.PromotionExtra;
import com.digithink.zsretail.core.utils.PromotionOffer;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.12.0, topic 4c (docs/modules/promotion.md, "A fixed amount per piece"): the save's rule of a fixed amount per piece through
 * the real PromotionService.save and its lock, the bodies read by Jackson as a request is; the amount of a line; then what
 * travels (the copy to the stores, the row of the promotions of an item) and the script's column.
 */
class PromotionPerPieceRuleTest {

	private static final String PER_PIECE = ",\"discountPerPiece\":true";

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

	// ─── The amount of a line ─────────────────────────────────────

	@Test
	@DisplayName("5 per piece: 15 on 3 pieces, 2.5 on half a piece, to the millime; nothing without an amount or a piece")
	void amount() {
		assertEquals(15.0, PromotionOffer.amountPerPiece(5.0, BigDecimal.valueOf(3)));
		assertEquals(2.5, PromotionOffer.amountPerPiece(5.0, new BigDecimal("0.5")));
		assertEquals(0.999, PromotionOffer.amountPerPiece(0.333, BigDecimal.valueOf(3)));
		assertEquals(0.111, PromotionOffer.amountPerPiece(0.333, new BigDecimal("0.333")), "0.110889 to the millime");
		assertEquals(0.0, PromotionOffer.amountPerPiece(null, BigDecimal.ONE));
		assertEquals(0.0, PromotionOffer.amountPerPiece(5.0, null));
		assertEquals(0.0, PromotionOffer.amountPerPiece(5.0, BigDecimal.ZERO));
	}

	// ─── What is stored ───────────────────────────────────────────

	@Test
	@DisplayName("Stored: true on a fixed amount asked per piece; nothing when it is not asked, false, or on another benefit")
	void stored() throws Exception {
		assertEquals(Boolean.TRUE, save(PER_PIECE).getDiscountPerPiece());
		assertTrue(Promotion.isPerPiece(stored));
		stored = null;
		assertNull(save("").getDiscountPerPiece());
		assertFalse(Promotion.isPerPiece(stored));
		stored = null;
		assertNull(save(",\"discountPerPiece\":false").getDiscountPerPiece());
		stored = null;
		Promotion percentage = service.save(json.readValue("{\"code\":\"P\",\"name\":\"P\",\"promotionType\":\"SIMPLE_DISCOUNT\","
				+ "\"scope\":\"ALL_ITEMS\",\"benefitType\":\"PERCENTAGE_DISCOUNT\",\"discountPercentage\":50" + PER_PIECE + "}",
				Promotion.class));
		assertNull(percentage.getDiscountPerPiece());
		stored = null;
		Promotion free = service.save(json.readValue("{\"code\":\"P\",\"name\":\"P\",\"promotionType\":\"QUANTITY_PROMOTION\","
				+ "\"scope\":\"ALL_ITEMS\",\"benefitType\":\"FREE_QUANTITY\",\"minimumQuantity\":2,\"freeQuantity\":1" + PER_PIECE + "}",
				Promotion.class));
		assertNull(free.getDiscountPerPiece());
		stored = null;
		assertEquals(Boolean.TRUE, save(PER_PIECE + ",\"promotionType\":\"QUANTITY_PROMOTION\",\"minimumQuantity\":3")
				.getDiscountPerPiece(), "from 3 pieces, 5 off each");
	}

	// ─── Refused ──────────────────────────────────────────────────

	@Test
	@DisplayName("Refused: on the whole ticket, and with an article given (its amount is per piece already)")
	void kinds() throws Exception {
		refused(PER_PIECE + ",\"promotionType\":\"CART_DISCOUNT\",\"scope\":\"CART\"", "CART");
		refused(PER_PIECE + ",\"promotionType\":\"QUANTITY_PROMOTION\",\"minimumQuantity\":2,\"getNavItemNo\":\"N1\"",
				"CROSS_PRODUCT");
		assertNull(stored, "nothing saved");
	}

	// ─── A promotion already used ─────────────────────────────────

	@Test
	@DisplayName("Used in a sale: per piece or once for the line is locked, both ways; the same body and the name pass")
	void used() throws Exception {
		save(PER_PIECE);
		used = true;
		save(PER_PIECE + ",\"name\":\"Autre nom\"");
		assertLocked("", "discountPerPiece");
		assertLocked(",\"discountPerPiece\":false", "discountPerPiece");
		assertEquals(Boolean.TRUE, stored.getDiscountPerPiece());
		used = false;
		stored = null;
		save("");
		used = true;
		save(",\"discountPerPiece\":false");
		assertLocked(PER_PIECE, "discountPerPiece");
		assertNull(stored.getDiscountPerPiece());
	}

	// ─── What travels ─────────────────────────────────────────────

	@Test
	@DisplayName("The copy to the stores carries it; any other promotion's copy is the JSON of before, without the key")
	void copy() throws Exception {
		String copied = json.writeValueAsString(PromotionCopyDTO.of(save(PER_PIECE)));
		assertTrue(copied.contains("\"discountPerPiece\":true"), copied);
		assertEquals(Boolean.TRUE, json.readValue(copied, PromotionCopyDTO.class).getDiscountPerPiece());
		stored = null;
		assertFalse(json.writeValueAsString(PromotionCopyDTO.of(save(""))).contains("discountPerPiece"));
		Promotion other = new Promotion();
		other.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
		other.setDiscountPerPiece(Boolean.TRUE); // never stored so: not sent
		assertFalse(json.writeValueAsString(PromotionCopyDTO.of(other)).contains("discountPerPiece"));
	}

	@Test
	@DisplayName("A row of the promotions of an item says it; no key without it")
	void rowOfAnItem() throws Exception {
		LocalDate today = LocalDate.of(2027, 1, 10);
		assertFalse(json.writeValueAsString(PromotionOfItemDTO.of(new Promotion(), today)).contains("discountPerPiece"));
		PromotionOfItemDTO row = PromotionOfItemDTO.of(save(PER_PIECE), today);
		assertEquals(Boolean.TRUE, row.getDiscountPerPiece());
		assertEquals(5.0, row.getDiscountAmount());
	}

	@Test
	@DisplayName("The extra's part of a sale line: 3 x 20 at 5 per piece then 20 %: 9 of the 24; once for the line: 11 of the 16")
	void extraPart() throws Exception {
		Promotion perPiece = save(PER_PIECE);
		assertEquals(9.0, PromotionExtra.partOf(perPiece, 20, 60, 24, BigDecimal.valueOf(3)));
		assertNull(PromotionExtra.partOf(perPiece, 20, 60, 16, BigDecimal.valueOf(3)), "not this promotion's amounts");
		stored = null;
		Promotion once = save("");
		assertEquals(11.0, PromotionExtra.partOf(once, 20, 60, 16, BigDecimal.valueOf(3)));
		assertEquals(11.0, PromotionExtra.partOf(once, 20, 60, 16));
	}

	// ─── The script ───────────────────────────────────────────────

	@Test
	@DisplayName("db/3.12.0/update.sql: the promotion's column, nullable, in Hibernate's form, guarded; no data")
	void script() throws Exception {
		List<String> ddl = PromotionTargetsScriptTest.hibernateDdl();
		String table = ddl.stream().filter(s -> s.startsWith("create table promotion ")).findFirst().get();
		assertTrue(table.contains(" discount_per_piece bit,"), "nullable, no default: " + table);
		assertEquals("if object_id(n'promotion', n'u') is not null and col_length(n'promotion', n'discount_per_piece') is null"
				+ " alter table promotion add discount_per_piece bit; go", PromotionTargetsScriptTest.section("3.12.0", "promotion-per-piece"));
	}

	// ─── Helpers ──────────────────────────────────────────────────

	/** A fixed amount of 5 on all the items, as PUT /promotion/{id} does once one is stored (the lock, then the save). */
	private Promotion save(String more) throws Exception {
		Promotion body = read(more);
		if (stored != null) {
			service.validateUpdateAllowed(1L, body);
			body.setId(1L);
		}
		return service.save(body);
	}

	private Promotion read(String more) throws Exception {
		String type = more.contains("\"promotionType\"") ? "" : ",\"promotionType\":\"SIMPLE_DISCOUNT\"";
		String scope = more.contains("\"scope\"") ? "" : ",\"scope\":\"ALL_ITEMS\"";
		String name = more.contains("\"name\"") ? "" : ",\"name\":\"Par pièce\"";
		return json.readValue("{\"code\":\"PIECE\",\"benefitType\":\"FIXED_DISCOUNT\",\"discountAmount\":5" + type + scope + name
				+ more + "}", Promotion.class);
	}

	private void refused(String more, String kind) {
		ConventionException e = assertThrows(ConventionException.class, () -> save(more), more);
		assertEquals(PromotionPerPieceRule.KIND, e.getCode(), more);
		assertEquals(400, e.getStatus());
		assertEquals(kind, e.getParams().get("kind"), more);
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
