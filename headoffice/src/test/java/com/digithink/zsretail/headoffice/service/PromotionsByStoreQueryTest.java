package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.stream.Collectors;

import javax.persistence.Entity;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.data.domain.Page;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;

import com.digithink.zsretail.core.dto.PromotionListFilter;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.service.PromotionHeadOfficeHooks;
import com.digithink.zsretail.core.service.PromotionService;
import com.digithink.zsretail.headoffice.model.HoPromotionStore;

/**
 * 3.11.0: the promotions list of a head office by store (HoPromotionService.addressedTo), the real query over H2: a store's
 * promotions are those with its row and those without any row, for every store.
 */
class PromotionsByStoreQueryTest {

	@Test
	@DisplayName("A store: its own promotions and those for every store, never another store's alone; a new store: those for all; the total too")
	void byStore() throws Exception {
		Configuration configuration = new Configuration().addAnnotatedClass(HoPromotionStore.class);
		ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
		scan.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
		for (BeanDefinition entity : scan.findCandidateComponents("com.digithink.zsretail.core.model")) {
			configuration.addAnnotatedClass(Class.forName(entity.getBeanClassName()));
		}
		try (SessionFactory sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:promotionsbystore;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
				Session session = sessions.openSession()) {
			session.beginTransaction();
			promotion(session, "EVERY-STORE");
			promotion(session, "ONE", 1L);
			promotion(session, "ONE-TWO", 1L, 2L);
			promotion(session, "TWO", 2L);
			session.getTransaction().commit();

			PromotionService service = new PromotionService();
			PromotionRepository promotions = new JpaRepositoryFactory(session).getRepository(PromotionRepository.class);
			inject(service, "promotionRepository", promotions);
			inject(service, "headOfficeHooks", new StaticListableBeanFactory(Collections.singletonMap("hooks",
					new HoPromotionService(promotions, (com.digithink.zsretail.headoffice.repository.HoPromotionStoreRepository) null, null, null, () -> null, () -> null))).getBeanProvider(PromotionHeadOfficeHooks.class));
			assertEquals("EVERY-STORE ONE ONE-TWO TWO", codes(service, null));
			assertEquals("EVERY-STORE ONE ONE-TWO", codes(service, 1L));
			assertEquals("EVERY-STORE ONE-TWO TWO", codes(service, 2L));
			assertEquals("EVERY-STORE", codes(service, 3L));
		}
	}

	private static String codes(PromotionService service, Long storeId) {
		PromotionListFilter filter = new PromotionListFilter();
		filter.setStoreId(storeId);
		Page<Promotion> first = service.findAllPaginated(0, 1, filter);
		Page<Promotion> all = service.findAllPaginated(0, 20, filter);
		assertEquals(all.getContent().size(), first.getTotalElements(), "the total is the filtered one");
		return all.getContent().stream().map(Promotion::getCode).sorted().collect(Collectors.joining(" "));
	}

	private static void promotion(Session session, String code, Long... stores) {
		Promotion p = new Promotion();
		p.setCode(code);
		p.setName(code);
		p.setPromotionType(PromotionType.SIMPLE_DISCOUNT);
		p.setScope(PromotionScope.ALL_ITEMS);
		p.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
		p.setDiscountPercentage(10.0);
		session.persist(p);
		for (Long store : stores) {
			HoPromotionStore row = new HoPromotionStore();
			row.setPromotionId(p.getId());
			row.setStoreId(store);
			session.persist(row);
		}
	}

	private static void inject(PromotionService service, String name, Object value) throws Exception {
		Field field = PromotionService.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(service, value);
	}
}
