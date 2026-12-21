package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.lang.reflect.Field;
import java.util.List;

import org.hibernate.Hibernate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import com.digithink.zsretail.core.convention.ConventionTestBed;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 3.10.0 (ZEN): the list of promotions sends how many items a group holds (groupCount), not the items, and does not read
 * them; every other value, and every other promotion, as before. Real queries over H2 (ConventionTestBed).
 */
class PromotionListTest {

	private final ObjectMapper json = Jackson2ObjectMapperBuilder.json().build();
	private ConventionTestBed bed;
	private PromotionService service;

	@BeforeEach
	void setUp() throws Exception {
		bed = new ConventionTestBed();
		service = new PromotionService();
		Field field = PromotionService.class.getDeclaredField("promotionRepository");
		field.setAccessible(true);
		field.set(service, new JpaRepositoryFactory(bed.session).getRepository(PromotionRepository.class));
	}

	@AfterEach
	void tearDown() {
		bed.tx(() -> {
			bed.session.createQuery("from Promotion", Promotion.class).list().forEach(bed.session::remove);
			bed.session.flush();
			bed.session.createQuery("from Item", Item.class).list().forEach(bed.session::remove);
			return null;
		});
		bed.close();
	}

	@Test
	@DisplayName("Groups of items, of ERP numbers, of both and an empty one: counted, not read; the rest of the answer the same")
	void groupsCounted() {
		bed.tx(() -> {
			promotion("ROWS", PromotionScope.ITEM_GROUP, 3, 0);
			promotion("ERP", PromotionScope.ITEM_GROUP, 0, 2);
			promotion("BOTH", PromotionScope.ITEM_GROUP, 2, 2);
			promotion("EMPTY", PromotionScope.ITEM_GROUP, 0, 0);
			promotion("ALL", PromotionScope.ALL_ITEMS, 0, 0);
			return null;
		});
		bed.tx(() -> {
			bed.session.clear();
			Page<Promotion> page = service.findAllPaginated(0, 20, (String) null);
			Page<Promotion> list = service.forList(page);
			assertEquals(5, list.getTotalElements());
			for (int i = 0; i < 5; i++) {
				Promotion whole = page.getContent().get(i);
				Promotion line = list.getContent().get(i);
				if (whole.getScope() == PromotionScope.ALL_ITEMS) {
					assertSame(whole, line);
					continue;
				}
				ObjectNode sent = json.valueToTree(line);
				assertFalse(Hibernate.isInitialized(whole.getGroupItems()), "the items not read");
				assertFalse(Hibernate.isInitialized(whole.getGroupNavItemNos()), "nor the ERP numbers");
				ObjectNode before = json.valueToTree(whole);
				int count = before.remove("groupItems").size() + before.remove("groupNavItemNos").size();
				assertEquals(List.of(3, 2, 4, 0).get(List.of("ROWS", "ERP", "BOTH", "EMPTY").indexOf(whole.getCode())), count);
				assertEquals(count, sent.remove("groupCount").asInt(), whole.getCode());
				assertEquals(before, sent, whole.getCode());
			}
			return null;
		});
	}

	private void promotion(String code, PromotionScope scope, int items, int numbers) {
		Promotion p = new Promotion();
		p.setCode(code);
		p.setName(code);
		p.setPromotionType(PromotionType.SIMPLE_DISCOUNT);
		p.setScope(scope);
		p.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
		p.setDiscountPercentage(10.0);
		for (int i = 0; i < items; i++) {
			Item item = new Item();
			item.setItemCode(code + i);
			item.setName("Item " + code + i);
			bed.session.persist(item);
			p.getGroupItems().add(item);
		}
		for (int i = 0; i < numbers; i++) {
			p.getGroupNavItemNos().add("N" + i);
		}
		bed.session.persist(p);
	}
}
