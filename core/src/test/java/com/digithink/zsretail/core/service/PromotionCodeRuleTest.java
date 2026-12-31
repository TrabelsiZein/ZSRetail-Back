package com.digithink.zsretail.core.service;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;

/**
 * 3.13.1: a promotion's code has 20 characters at most, through the real PromotionService: refused on a new promotion and on
 * a code that changes; a longer one stored before is saved as long as it stays; one received from the headoffice never refused.
 */
class PromotionCodeRuleTest {

	private static final String CODE_20 = "ABCDEFGHIJ1234567890";
	private static final String LONG = "Action Outwear & Footwear 50%"; // 29

	private final Map<Long, Promotion> table = new LinkedHashMap<>();
	private PromotionService service;

	@BeforeEach
	void setUp() throws Exception {
		service = new PromotionService();
		inject(PromotionService.class, "promotionRepository", proxy(PromotionRepository.class, (method, args) -> {
			switch (method) {
				case "findById":
					return Optional.ofNullable(table.get(args[0]));
				case "save": {
					Promotion saved = (Promotion) args[0];
					if (saved.getId() == null) {
						saved.setId(table.size() + 1L);
					}
					table.put(saved.getId(), saved);
					return saved;
				}
				default:
					return UNHANDLED;
			}
		}));
		inject(_BaseService.class, "currentUserProvider", new CurrentUserProvider() {
			@Override
			public String getCurrentUserName() {
				return "admin";
			}
		});
	}

	@Test
	@DisplayName("A new promotion: 20 characters saved (spaces around not counted), 21 refused with the limit; nothing saved")
	void created() throws Exception {
		service.save(promotion(null, CODE_20, "a"));
		service.save(promotion(null, " " + CODE_20.replace('A', 'B') + " ", "b"));
		assertEquals(2, table.size());
		ConventionException refused = refused(promotion(null, CODE_20 + "X", "c"));
		assertEquals(20, refused.getParams().get("max"));
		assertEquals(21, refused.getParams().get("length"));
		assertEquals(2, table.size());
	}

	@Test
	@DisplayName("A longer code of before: edited, switched off and saved while it stays; changed, to a longer one refused, to a"
			+ " shorter one saved")
	void codeOfBefore() throws Exception {
		table.put(7L, promotion(7L, LONG, "before"));
		service.save(promotion(7L, LONG, "renamed"));
		assertEquals("renamed", table.get(7L).getName());
		Promotion off = promotion(7L, LONG, "renamed");
		off.setActive(false);
		service.save(off);
		assertEquals(false, table.get(7L).getActive());
		refused(promotion(7L, LONG.substring(1), "renamed"));
		refused(promotion(7L, LONG.toLowerCase(), "renamed"));
		assertEquals(LONG, table.get(7L).getCode());
		service.save(promotion(7L, "SOLDES-50", "renamed"));
		assertEquals("SOLDES-50", table.get(7L).getCode());
		refused(promotion(7L, LONG, "renamed")); // not back to the longer one
	}

	@Test
	@DisplayName("Received from the headoffice: a longer code is saved, new or not")
	void received() {
		Promotion first = service.saveReceived(promotion(null, LONG, "headoffice"));
		service.saveReceived(promotion(first.getId(), LONG, "again"));
		assertEquals(LONG, table.get(first.getId()).getCode());
		assertEquals("again", table.get(first.getId()).getName());
	}

	private ConventionException refused(Promotion promotion) {
		ConventionException refused = assertThrows(ConventionException.class, () -> service.save(promotion));
		assertEquals("PROMOTION_CODE_TOO_LONG", refused.getCode());
		assertEquals(400, refused.getStatus());
		return refused;
	}

	private static Promotion promotion(Long id, String code, String name) {
		Promotion p = new Promotion();
		p.setId(id);
		p.setCode(code);
		p.setName(name);
		p.setScope(PromotionScope.ALL_ITEMS);
		p.setPromotionType(PromotionType.SIMPLE_DISCOUNT);
		p.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
		p.setDiscountPercentage(10.0);
		p.setActive(true);
		return p;
	}

	private void inject(Class<?> declaringClass, String fieldName, Object value) throws Exception {
		Field field = declaringClass.getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(service, value);
	}
}
