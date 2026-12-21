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

	@Test
	@DisplayName("3.11.0, point 5: the promotions of an item, in force and to come, with their stores (every store, or the"
			+ " stores named by code and name); never an ended or switched off one; an unknown item: none")
	void ofItem() throws Exception {
		Configuration configuration = new Configuration().addAnnotatedClass(HoPromotionStore.class)
				.addAnnotatedClass(com.digithink.zsretail.headoffice.model.Store.class);
		ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
		scan.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
		for (BeanDefinition entity : scan.findCandidateComponents("com.digithink.zsretail.core.model")) {
			configuration.addAnnotatedClass(Class.forName(entity.getBeanClassName()));
		}
		try (SessionFactory sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:promotionsofitem;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
				Session session = sessions.openSession()) {
			session.beginTransaction();
			Long b = store(session, "STORE-B", "Boutique B");
			Long a = store(session, "STORE-A", "Boutique A");
			com.digithink.zsretail.core.model.Item item = new com.digithink.zsretail.core.model.Item();
			item.setItemCode("ART-1");
			item.setName("Article 1");
			item.setUnitPrice(10.0);
			session.persist(item);
			promotion(session, "EVERY-STORE");
			promotion(session, "B-AND-A", b, a);
			promotion(session, "TOMORROW").setStartDate(java.time.LocalDate.now().plusDays(1));
			promotion(session, "ENDED").setEndDate(java.time.LocalDate.now().minusDays(1));
			promotion(session, "OFF").setActive(false);
			session.flush();
			session.getTransaction().commit();

			JpaRepositoryFactory repositories = new JpaRepositoryFactory(session);
			PromotionRepository promotions = repositories.getRepository(PromotionRepository.class);
			PromotionService service = new PromotionService();
			inject(service, "promotionRepository", promotions);
			inject(service, "itemRepository", repositories.getRepository(com.digithink.zsretail.core.repository.ItemRepository.class));
			HoPromotionService ho = new HoPromotionService(promotions,
					repositories.getRepository(com.digithink.zsretail.headoffice.repository.HoPromotionStoreRepository.class),
					repositories.getRepository(com.digithink.zsretail.headoffice.repository.StoreRepository.class), null,
					() -> null, () -> service);
			java.util.List<com.digithink.zsretail.core.dto.PromotionOfItemDTO> rows = ho.ofItem(item.getId(), null);
			assertEquals("B-AND-A:CURRENT:false:STORE-A STORE-B EVERY-STORE:CURRENT:true: TOMORROW:UPCOMING:true:",
					rows.stream().map(r -> r.getCode() + ":" + r.getState() + ":" + r.getAllStores() + ":"
							+ r.getStores().stream().map(s -> s.getCode()).collect(Collectors.joining(" ")))
							.collect(Collectors.joining(" ")));
			assertEquals("Boutique A", rows.get(0).getStores().get(0).getName());
			assertEquals(0, ho.ofItem(424242L, null).size());
			assertEquals(0, ho.ofItem(null, null).size());
		}
	}

	private static Long store(Session session, String code, String name) {
		com.digithink.zsretail.headoffice.model.Store store = new com.digithink.zsretail.headoffice.model.Store();
		store.setCode(code);
		store.setName(name);
		store.setApiKeyHash("0".repeat(64));
		session.persist(store);
		return store.getId();
	}

	private static String codes(PromotionService service, Long storeId) {
		PromotionListFilter filter = new PromotionListFilter();
		filter.setStoreId(storeId);
		Page<Promotion> first = service.findAllPaginated(0, 1, filter);
		Page<Promotion> all = service.findAllPaginated(0, 20, filter);
		assertEquals(all.getContent().size(), first.getTotalElements(), "the total is the filtered one");
		return all.getContent().stream().map(Promotion::getCode).sorted().collect(Collectors.joining(" "));
	}

	private static Promotion promotion(Session session, String code, Long... stores) {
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
		return p;
	}

	private static void inject(PromotionService service, String name, Object value) throws Exception {
		Field field = PromotionService.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(service, value);
	}
}
