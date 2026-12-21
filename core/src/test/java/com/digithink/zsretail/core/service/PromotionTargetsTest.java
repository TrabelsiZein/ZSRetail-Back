package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import javax.persistence.Entity;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;

import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.erp.service.ErpItemBootstrapService;
import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemCategory;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.ItemSection;
import com.digithink.zsretail.core.model.ItemSubFamily;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionClearance;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.repository.ItemCategoryRepository;
import com.digithink.zsretail.core.repository.ItemFamilyRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.ItemSectionRepository;
import com.digithink.zsretail.core.repository.ItemSubFamilyRepository;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.erp.api.dto.ErpItemCategoryDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemSectionDTO;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 3.10.0 (docs/modules/promotion.md, "Several targets of the same level"): the real PromotionService and its rule over the
 * real repositories (their JPQL as it is) and H2, the bodies read by Jackson as a request is: what is stored for one and
 * for several targets, an absent list, the refusals, the lock, a duplicate, the lookups of the engine, a code renamed
 * (a store's page, the ERP import) and a delete.
 */
class PromotionTargetsTest {

	private static final LocalDate TODAY = LocalDate.now();
	private static SessionFactory sessions;

	private final ObjectMapper json = new ObjectMapper().findAndRegisterModules()
			.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
	private Session session;
	private PromotionRepository promotions;
	private ItemFamilyRepository families;
	private ItemSubFamilyRepository subFamilies;
	private ItemCategoryRepository categories;
	private ItemSectionRepository sections;
	private ItemRepository items;
	private PromotionService service;
	private int nextCode = 1;
	private PromotionHeadOfficeHooks headOffice;
	/** The promotions used in a sale. */
	private final Set<Long> used = new HashSet<>();

	private static synchronized SessionFactory sessions() throws Exception {
		if (sessions == null) {
			Configuration configuration = new Configuration();
			ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
			scan.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
			for (BeanDefinition entity : scan.findCandidateComponents("com.digithink.zsretail.core.model")) {
				configuration.addAnnotatedClass(Class.forName(entity.getBeanClassName()));
			}
			configuration.setPhysicalNamingStrategy(new SpringPhysicalNamingStrategy());
			configuration.setImplicitNamingStrategy(new SpringImplicitNamingStrategy());
			sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
					.setProperty("hibernate.connection.url", "jdbc:h2:mem:promotiontargets;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
					.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
					.setProperty("hibernate.hbm2ddl.auto", "create").buildSessionFactory();
		}
		return sessions;
	}

	@BeforeEach
	void setUp() throws Exception {
		session = sessions().openSession();
		session.beginTransaction(); // rolled back at the end: each test starts with empty tables
		JpaRepositoryFactory repositories = new JpaRepositoryFactory(session);
		promotions = repositories.getRepository(PromotionRepository.class);
		families = repositories.getRepository(ItemFamilyRepository.class);
		subFamilies = repositories.getRepository(ItemSubFamilyRepository.class);
		categories = repositories.getRepository(ItemCategoryRepository.class);
		sections = repositories.getRepository(ItemSectionRepository.class);
		items = repositories.getRepository(ItemRepository.class);
		service = new PromotionService() {
			@Override
			public long getUsageCount(Long promotionId) {
				return used.contains(promotionId) ? 1 : 0;
			}
		};
		inject(service, PromotionService.class, "promotionRepository", promotions);
		inject(service, PromotionService.class, "targetRule",
				new PromotionTargetRule(families, subFamilies, categories, sections, items));
		inject(service, _BaseService.class, "currentUserProvider", user());
		for (String code : new String[] { "VET-M", "CHA-M", "ACC-M", "FRA-M", "VET-F" }) {
			ItemFamily family = new ItemFamily();
			family.setCode(code);
			family.setName(code);
			session.persist(family);
			ItemSubFamily subFamily = new ItemSubFamily();
			subFamily.setCode(code + "-1");
			subFamily.setName(code);
			subFamily.setItemFamily(family);
			session.persist(subFamily);
			ItemCategory category = new ItemCategory();
			category.setCode("C-" + code);
			category.setErpExternalId("ERP-" + code);
			category.setName(code);
			session.persist(category);
			ItemSection section = new ItemSection();
			section.setCode("S-" + code);
			section.setErpExternalId("ERP-" + code);
			section.setName(code);
			session.persist(section);
		}
		flush();
	}

	@AfterEach
	void tearDown() {
		session.getTransaction().rollback();
		session.close();
	}

	// ─── What is stored ───────────────────────────────────────────

	@Test
	@DisplayName("Four families: four rows, the family's column empty; the same for sub-families, sections and catégories")
	void severalTargets() throws Exception {
		assertTargets(save(null, "ITEM_FAMILY", targets("ITEM_FAMILY", "VET-M", "CHA-M", "ACC-M", "FRA-M")), "ACC-M", "CHA-M",
				"FRA-M", "VET-M");
		assertTargets(save(null, "ITEM_SUBFAMILY", targets("ITEM_SUBFAMILY", "VET-M-1", "CHA-M-1")), "CHA-M-1", "VET-M-1");
		assertTargets(save(null, "SECTION", targets("SECTION", "S-VET-M", "S-CHA-M")), "S-CHA-M", "S-VET-M");
		assertTargets(save(null, "CATEGORY", targets("CATEGORY", "C-VET-M", "C-CHA-M")), "C-CHA-M", "C-VET-M");
		assertEquals(10, rows());
	}

	@Test
	@DisplayName("One target stays in its own column, whichever way it is sent; blanks and repeats do not count")
	void oneTarget() throws Exception {
		for (String sent : Arrays.asList(",\"itemFamily\":{\"id\":" + family("VET-M").getId() + "}",
				",\"targets\":[{\"code\":\" VET-M \"},{\"code\":\"VET-M\"},{\"code\":\" \"}]")) {
			Promotion p = save(null, "ITEM_FAMILY", sent);
			assertEquals("VET-M", p.getItemFamily().getCode());
			assertTargets(p);
		}
		Promotion category = save(null, "CATEGORY", targets("CATEGORY", "C-VET-M"));
		assertEquals("C-VET-M", category.getItemCategory().getCode());
		assertEquals("S-VET-M", save(null, "SECTION", targets("SECTION", "S-VET-M")).getItemSection().getCode());
		assertEquals("VET-M-1", save(null, "ITEM_SUBFAMILY", targets("ITEM_SUBFAMILY", "VET-M-1")).getItemSubFamily().getCode());
		assertEquals(0, rows(), "no row for a promotion on one target");
	}

	@Test
	@DisplayName("An update: an absent list keeps the targets, one family sent the former way replaces them, another scope drops them")
	void update() throws Exception {
		Long id = save(null, "ITEM_FAMILY", targets("ITEM_FAMILY", "VET-M", "CHA-M")).getId();
		assertTargets(save(id, "ITEM_FAMILY", ",\"name\":\"other\""), "CHA-M", "VET-M"); // a page that does not know them
		assertTargets(save(id, "ITEM_FAMILY", targets("ITEM_FAMILY", "VET-M", "ACC-M", "FRA-M")), "ACC-M", "FRA-M", "VET-M");
		Promotion one = save(id, "ITEM_FAMILY", ",\"itemFamily\":{\"id\":" + family("VET-F").getId() + "}");
		assertEquals("VET-F", one.getItemFamily().getCode());
		assertTargets(one);
		assertTargets(save(id, "ITEM_FAMILY", targets("ITEM_FAMILY", "VET-M", "ACC-M")), "ACC-M", "VET-M");
		assertTargets(save(id, "ALL_ITEMS", ""));
		assertEquals(0, rows());
		assertTargets(save(id, "ITEM_FAMILY", ""), new String[0]); // not kept aside
	}

	@Test
	@DisplayName("Refused with their code: two levels on one promotion, an unknown target; a stored one gone since is kept")
	void refused() throws Exception {
		ConventionException mixed = assertThrows(ConventionException.class, () -> save(null, "ITEM_FAMILY",
				",\"targets\":[{\"level\":\"ITEM_FAMILY\",\"code\":\"VET-M\"},{\"level\":\"SECTION\",\"code\":\"S-VET-M\"}]"));
		assertEquals("PROMOTION_TARGETS_MIXED", mixed.getCode());
		assertTrue(mixed.getMessage().contains("same level"), mixed.getMessage());
		ConventionException unknown = assertThrows(ConventionException.class,
				() -> save(null, "ITEM_FAMILY", targets("ITEM_FAMILY", "VET-M", "NOPE")));
		assertEquals("PROMOTION_TARGET_UNKNOWN", unknown.getCode());
		assertEquals("NOPE", unknown.getParams().get("code"));
		assertThrows(ConventionException.class, () -> save(null, "ITEM_FAMILY", targets("ITEM_FAMILY", "NOPE")));
		assertEquals(0, promotions.count());

		Long id = save(null, "CATEGORY", targets("CATEGORY", "C-VET-M", "C-CHA-M")).getId();
		session.createQuery("delete from ItemCategory c where c.code = 'C-CHA-M'").executeUpdate();
		assertTargets(save(id, "CATEGORY", targets("CATEGORY", "C-VET-M", "C-CHA-M", "C-ACC-M")), "C-ACC-M", "C-CHA-M", "C-VET-M");
	}

	// ─── The divisions ────────────────────────────────────────────

	@Test
	@DisplayName("The division codes of the items, each once, in order; none where no item has one")
	void divisionCodes() {
		assertEquals(Collections.emptyList(), items.findDivisionCodes());
		item("I1", "HOMME");
		item("I2", "FEMME");
		item("I3", "HOMME");
		item("I4", null);
		item("I5", "");
		flush();
		assertEquals(Arrays.asList("FEMME", "HOMME"), items.findDivisionCodes());
	}

	@Test
	@DisplayName("A promotion on one division or on several: always rows, the single columns empty; found by the division's code")
	void divisions() throws Exception {
		item("I1", "HOMME");
		item("I2", "FEMME");
		item("I3", "ENFANT");
		Promotion one = save(null, "DIVISION", targets("DIVISION", "HOMME") + ",\"itemFamily\":{\"id\":" + family("VET-M").getId()
				+ "}");
		assertTargets(one, "HOMME");
		assertTargets(save(null, "DIVISION", targets("DIVISION", "HOMME", "FEMME")), "FEMME", "HOMME");
		assertFound(promotions.findActiveByDivisionCode("HOMME", TODAY), "P1", "P2");
		assertFound(promotions.findActiveByDivisionCode("FEMME", TODAY), "P2");
		assertFound(promotions.findActiveByDivisionCode("ENFANT", TODAY));
		assertFound(promotions.findActiveByItemFamilyId(family("VET-M").getId(), TODAY));
		assertTargets(save(one.getId(), "DIVISION", ",\"name\":\"other\""), "HOMME");
	}

	@Test
	@DisplayName("Refused: no division, a division no item has, a famille beside a division; a stored division gone since is kept")
	void divisionsRefused() throws Exception {
		item("I1", "HOMME");
		Item femme = item("I2", "FEMME");
		for (String none : new String[] { "", ",\"targets\":[]", ",\"targets\":[{\"code\":\" \"}]" }) {
			assertEquals("PROMOTION_DIVISION_REQUIRED",
					assertThrows(ConventionException.class, () -> save(null, "DIVISION", none)).getCode(), none);
		}
		assertEquals("PROMOTION_TARGET_UNKNOWN", assertThrows(ConventionException.class,
				() -> save(null, "DIVISION", targets("DIVISION", "ENFANT"))).getCode());
		assertEquals("PROMOTION_TARGETS_MIXED", assertThrows(ConventionException.class, () -> save(null, "DIVISION",
				",\"targets\":[{\"code\":\"HOMME\"},{\"level\":\"ITEM_FAMILY\",\"code\":\"VET-M\"}]")).getCode());
		assertThrows(IllegalArgumentException.class, () -> service.saveReceived(body("R", "DIVISION", "")));

		Long id = save(null, "DIVISION", targets("DIVISION", "FEMME")).getId();
		session.createQuery("update Item i set i.divisionCode = null where i.id = " + femme.getId()).executeUpdate();
		assertTargets(save(id, "DIVISION", targets("DIVISION", "FEMME")), "FEMME");
		use(id);
		Promotion more = body("P1", "DIVISION", targets("DIVISION", "FEMME", "HOMME"));
		assertThrows(IllegalStateException.class, () -> service.validateUpdateAllowed(id, more));
	}

	// ─── The soldé condition ──────────────────────────────────────

	@Test
	@DisplayName("The soldé condition: all stored as nothing, absent keeps it, none on a ticket discount, locked once used")
	void clearanceCondition() throws Exception {
		assertNull(save(null, "ALL_ITEMS", "").getClearanceCondition());
		assertNull(save(null, "ALL_ITEMS", clearance("ALL")).getClearanceCondition());
		Long id = save(null, "ALL_ITEMS", clearance("CLEARANCE_ONLY")).getId();
		assertEquals(PromotionClearance.CLEARANCE_ONLY, promotions.findById(id).get().getClearanceCondition());
		assertEquals(PromotionClearance.CLEARANCE_ONLY, save(id, "ALL_ITEMS", "").getClearanceCondition(), "a page without it");
		assertEquals(PromotionClearance.NOT_CLEARANCE,
				save(id, "ITEM_FAMILY", targets("ITEM_FAMILY", "VET-M", "CHA-M") + clearance("NOT_CLEARANCE"))
						.getClearanceCondition());

		use(id);
		String code = promotions.findById(id).get().getCode();
		String families = targets("ITEM_FAMILY", "VET-M", "CHA-M");
		service.validateUpdateAllowed(id, body(code, "ITEM_FAMILY", families));
		service.validateUpdateAllowed(id, body(code, "ITEM_FAMILY", families + clearance("NOT_CLEARANCE")));
		Promotion all = body(code, "ITEM_FAMILY", families + clearance("ALL"));
		assertTrue(assertThrows(IllegalStateException.class, () -> service.validateUpdateAllowed(id, all)).getMessage()
				.contains("[clearanceCondition]"));
	}

	@Test
	@DisplayName("A ticket discount with a soldé condition is refused; a promotion that becomes one loses it")
	void clearanceOnTheTicket() throws Exception {
		assertEquals("PROMOTION_CLEARANCE_CART", assertThrows(ConventionException.class,
				() -> save(null, "CART", clearance("NOT_CLEARANCE"))).getCode());
		assertNull(save(null, "CART", clearance("ALL")).getClearanceCondition());
		Long id = save(null, "ALL_ITEMS", clearance("CLEARANCE_ONLY")).getId();
		assertNull(save(id, "CART", "").getClearanceCondition());
	}

	@Test
	@DisplayName("The event log says the soldé condition only for a promotion that has one")
	void clearanceInTheEvent() throws Exception {
		assertFalse(AdminEvents.describe(save(null, "ALL_ITEMS", "")).containsKey("Articles soldés"));
		assertEquals("soldés seulement",
				AdminEvents.describe(save(null, "ALL_ITEMS", clearance("CLEARANCE_ONLY"))).get("Articles soldés"));
	}

	// ─── The lock, the duplicate, the event ───────────────────────

	@Test
	@DisplayName("Used in a sale: no target added, taken off or changed; the same ones, in any order or form, and no list, accepted")
	void lock() throws Exception {
		Long several = save(null, "ITEM_FAMILY", targets("ITEM_FAMILY", "VET-M", "CHA-M")).getId();
		Long one = save(null, "ITEM_FAMILY", targets("ITEM_FAMILY", "VET-M")).getId();
		service.validateUpdateAllowed(several, body("P1", "ITEM_FAMILY", targets("ITEM_FAMILY", "VET-M", "ACC-M"))); // not used yet
		use(several);
		use(one);
		for (String change : new String[] { targets("ITEM_FAMILY", "VET-M", "CHA-M", "ACC-M"), targets("ITEM_FAMILY", "VET-M"),
				targets("ITEM_FAMILY", "VET-M", "ACC-M"), ",\"itemFamily\":{\"id\":" + family("VET-M").getId() + "}" }) {
			IllegalStateException refused = assertThrows(IllegalStateException.class,
					() -> service.validateUpdateAllowed(several, body("P1", "ITEM_FAMILY", change)), change);
			assertTrue(refused.getMessage().contains("targets"), refused.getMessage());
		}
		assertTrue(assertThrows(IllegalStateException.class, () -> service.validateUpdateAllowed(one,
				body("P2", "ITEM_FAMILY", targets("ITEM_FAMILY", "VET-M", "CHA-M")))).getMessage().contains("targets"));

		service.validateUpdateAllowed(several, body("P1", "ITEM_FAMILY", targets("ITEM_FAMILY", "cha-m", "VET-M")));
		service.validateUpdateAllowed(several, body("P1", "ITEM_FAMILY", ",\"name\":\"other\""));
		service.validateUpdateAllowed(one, body("P2", "ITEM_FAMILY", targets("ITEM_FAMILY", "VET-M")));
		service.validateUpdateAllowed(one, body("P2", "ITEM_FAMILY",
				",\"targets\":[],\"itemFamily\":{\"id\":" + family("VET-M").getId() + "}"));
	}

	@Test
	@DisplayName("Dupliquer: the list's row sent back as a new promotion has the same targets, the original unchanged")
	void duplicate() throws Exception {
		Promotion original = save(null, "SECTION", targets("SECTION", "S-VET-M", "S-CHA-M"));
		ObjectNode row = (ObjectNode) json.readTree(json.writeValueAsString(original));
		assertEquals("[{\"level\":\"SECTION\",\"code\":\"S-CHA-M\"},{\"level\":\"SECTION\",\"code\":\"S-VET-M\"}]",
				row.get("targets").toString());
		row.remove("id");
		row.put("code", "COPY");
		Promotion copy = service.save(json.treeToValue(row, Promotion.class));
		flush();
		assertTargets(promotions.findById(copy.getId()).get(), "S-CHA-M", "S-VET-M");
		assertTargets(promotions.findById(original.getId()).get(), "S-CHA-M", "S-VET-M");
	}

	@Test
	@DisplayName("The event log names the targets only of a promotion on several")
	void event() throws Exception {
		assertEquals("CHA-M, VET-M", AdminEvents.describe(
				save(null, "ITEM_FAMILY", targets("ITEM_FAMILY", "VET-M", "CHA-M"))).get("Cibles"));
		assertFalse(AdminEvents.describe(save(null, "ITEM_FAMILY", targets("ITEM_FAMILY", "VET-M"))).containsKey("Cibles"));
	}

	// ─── The engine's lookups ─────────────────────────────────────

	@Test
	@DisplayName("Each lookup gives the promotions on this target, alone or among several, once each, active and in date only")
	void lookups() throws Exception {
		save(null, "ITEM_FAMILY", targets("ITEM_FAMILY", "VET-M")); // P1
		save(null, "ITEM_FAMILY", targets("ITEM_FAMILY", "VET-M", "CHA-M", "ACC-M") + ",\"priority\":5"); // P2
		save(null, "ITEM_FAMILY", targets("ITEM_FAMILY", "CHA-M", "VET-M") + ",\"active\":false"); // P3
		save(null, "ITEM_FAMILY", targets("ITEM_FAMILY", "CHA-M", "VET-M") + ",\"endDate\":\"2020-01-01\""); // P4
		save(null, "ITEM_SUBFAMILY", targets("ITEM_SUBFAMILY", "VET-M-1", "CHA-M-1")); // P5
		save(null, "SECTION", targets("SECTION", "S-VET-M", "S-CHA-M")); // P6
		save(null, "SECTION", targets("SECTION", "S-VET-M")); // P7
		save(null, "CATEGORY", targets("CATEGORY", "C-VET-M", "C-CHA-M")); // P8
		save(null, "CATEGORY", targets("CATEGORY", "C-CHA-M")); // P9

		assertFound(promotions.findActiveByItemFamilyId(family("VET-M").getId(), TODAY), "P2", "P1");
		assertFound(promotions.findActiveByItemFamilyId(family("CHA-M").getId(), TODAY), "P2");
		assertFound(promotions.findActiveByItemFamilyId(family("VET-F").getId(), TODAY));
		assertFound(promotions.findActiveByItemSubFamilyId(subFamilies.findByCode("CHA-M-1").get().getId(), TODAY), "P5");
		assertFound(promotions.findActiveBySectionCode("S-VET-M", TODAY), "P6", "P7");
		assertFound(promotions.findActiveBySectionCode("S-CHA-M", TODAY), "P6");
		assertFound(promotions.findActiveByCategoryCode("C-CHA-M", TODAY), "P8", "P9");
		assertFound(promotions.findActiveByCategoryCode("C-ACC-M", TODAY));
	}

	// ─── A code renamed, a record deleted ─────────────────────────

	@Test
	@DisplayName("A family or sub-family renamed on its page: the promotions follow, a used one too; the same code in another level does not")
	void renamedOnItsPage() throws Exception {
		Long id = save(null, "ITEM_FAMILY", targets("ITEM_FAMILY", "VET-M", "CHA-M")).getId();
		Long sub = save(null, "ITEM_SUBFAMILY", targets("ITEM_SUBFAMILY", "VET-M-1", "CHA-M-1")).getId();
		use(id);
		ItemFamily page = new ItemFamily();
		page.setId(family("VET-M").getId());
		page.setCode("VET-HOMME");
		page.setName("Homme");
		session.clear();
		familyService().save(page);
		ItemSubFamily subPage = new ItemSubFamily();
		subPage.setId(subFamilies.findByCode("VET-M-1").get().getId());
		subPage.setCode("VH1");
		subPage.setName("Homme");
		subPage.setItemFamily(family("VET-HOMME"));
		session.clear();
		subFamilyService().save(subPage);
		flush();
		assertTargets(promotions.findById(id).get(), "CHA-M", "VET-HOMME");
		assertTargets(promotions.findById(sub).get(), "CHA-M-1", "VH1");
		assertFound(promotions.findActiveByItemFamilyId(family("VET-HOMME").getId(), TODAY), "P1");
	}

	@Test
	@DisplayName("A catégorie and a section given a new code by the ERP (the same ERP id): the promotions follow")
	void renamedByTheErp() throws Exception {
		Long category = save(null, "CATEGORY", targets("CATEGORY", "C-VET-M", "C-CHA-M")).getId();
		Long section = save(null, "SECTION", targets("SECTION", "S-VET-M", "S-CHA-M")).getId();
		ErpItemBootstrapService erp = new ErpItemBootstrapService(families, subFamilies, null, null, null, null, null, null,
				null, null, categories, sections);
		inject(erp, ErpItemBootstrapService.class, "promotionTargets", targetCodes());
		ErpItemCategoryDTO c = new ErpItemCategoryDTO();
		c.setExternalId("ERP-VET-M");
		c.setCode("CNEW");
		erp.importItemCategories(Collections.singletonList(c));
		ErpItemSectionDTO s = new ErpItemSectionDTO();
		s.setExternalId("ERP-VET-M");
		s.setCode("SNEW");
		erp.importItemSections(Collections.singletonList(s));
		flush();
		assertTargets(promotions.findById(category).get(), "C-CHA-M", "CNEW");
		assertTargets(promotions.findById(section).get(), "S-CHA-M", "SNEW");
	}

	@Test
	@DisplayName("On a head office a new code sends the promotions that have it among their targets again, no other")
	void renamedAtTheHeadOffice() throws Exception {
		save(null, "ITEM_FAMILY", targets("ITEM_FAMILY", "VET-M", "CHA-M"));
		save(null, "ITEM_FAMILY", targets("ITEM_FAMILY", "ACC-M", "CHA-M"));
		save(null, "ITEM_FAMILY", targets("ITEM_FAMILY", "VET-M"));
		List<String> sent = new ArrayList<>();
		headOffice = new PromotionHeadOfficeHooks() {
			@Override
			public org.springframework.data.jpa.domain.Specification<Promotion> addressedTo(Long storeId) {
				throw new UnsupportedOperationException();
			}

			@Override
			public void afterSave(String previousCode, Promotion saved) {
				sent.add(previousCode + ">" + saved.getCode());
			}

			@Override
			public void beforeDelete(Promotion promotion) {
				throw new AssertionError();
			}

			@Override
			public long networkUsageCount(String code) {
				return 0;
			}
		};
		targetCodes().renamed(PromotionScope.ITEM_FAMILY, "VET-M", "VET-M");
		assertEquals(Collections.emptyList(), sent);
		targetCodes().renamed(PromotionScope.ITEM_FAMILY, "VET-M", "VET-HOMME");
		assertEquals(Collections.singletonList("P1>P1"), sent);
	}

	@Test
	@DisplayName("A family that is a target is not deleted; a promotion deleted takes its targets along")
	void deleted() throws Exception {
		Long id = save(null, "ITEM_SUBFAMILY", targets("ITEM_SUBFAMILY", "VET-M-1", "CHA-M-1")).getId();
		Long subFamily = subFamilies.findByCode("VET-M-1").get().getId();
		assertTrue(assertThrows(IllegalStateException.class, () -> subFamilyService().deleteById(subFamily)).getMessage()
				.contains("VET-M-1"));
		service.deleteById(id);
		flush();
		assertEquals(0, rows());
		subFamilyService().deleteById(subFamily);
		flush();
		assertFalse(subFamilies.findById(subFamily).isPresent());
	}

	// ─── Helpers ──────────────────────────────────────────────────

	private static String clearance(String condition) {
		return ",\"clearanceCondition\":\"" + condition + "\"";
	}

	private static String targets(String level, String... codes) {
		return ",\"targets\":[" + Arrays.stream(codes).map(code -> "{\"level\":\"" + level + "\",\"code\":\"" + code + "\"}")
				.collect(Collectors.joining(",")) + "]";
	}

	private Promotion body(String code, String scope, String fields) throws Exception {
		ObjectNode body = (ObjectNode) json.readTree("{\"name\":\"" + code + "\",\"promotionType\":\"SIMPLE_DISCOUNT\""
				+ ",\"benefitType\":\"PERCENTAGE_DISCOUNT\",\"discountPercentage\":10.0,\"active\":true" + fields + "}");
		body.put("code", code);
		body.put("scope", scope);
		return json.treeToValue(body, Promotion.class);
	}

	/** As the API saves it, then read again from the database. */
	private Promotion save(Long id, String scope, String fields) throws Exception {
		Promotion body = body(id == null ? "P" + nextCode++ : promotions.findById(id).get().getCode(), scope, fields);
		body.setId(id);
		Long saved = service.save(body).getId();
		flush();
		return promotions.findById(saved).get();
	}

	private void use(Long promotionId) {
		used.add(promotionId);
	}

	private void flush() {
		session.flush();
		session.clear();
	}

	private long rows() {
		return ((Number) session.createNativeQuery("select count(*) from promotion_target").getSingleResult()).longValue();
	}

	private Item item(String code, String division) {
		Item item = new Item();
		item.setItemCode(code);
		item.setName(code);
		item.setUnitPrice(10.0);
		item.setDivisionCode(division);
		session.persist(item);
		return item;
	}

	private ItemFamily family(String code) {
		return families.findByCode(code).get();
	}

	/** As on a head office when headOffice is set, as on a store otherwise (no hooks). */
	private PromotionTargetCodes targetCodes() {
		StaticListableBeanFactory beans = new StaticListableBeanFactory();
		if (headOffice != null) {
			beans.addBean("hooks", headOffice);
		}
		return new PromotionTargetCodes(promotions, beans.getBeanProvider(PromotionHeadOfficeHooks.class));
	}

	private ItemFamilyService familyService() throws Exception {
		ItemFamilyService page = new ItemFamilyService();
		inject(page, ItemFamilyService.class, "itemFamilyRepository", families);
		inject(page, ItemFamilyService.class, "promotionTargets", targetCodes());
		inject(page, _BaseService.class, "currentUserProvider", user());
		return page;
	}

	private ItemSubFamilyService subFamilyService() throws Exception {
		ItemSubFamilyService page = new ItemSubFamilyService();
		inject(page, ItemSubFamilyService.class, "itemSubFamilyRepository", subFamilies);
		inject(page, ItemSubFamilyService.class, "promotionTargets", targetCodes());
		inject(page, _BaseService.class, "currentUserProvider", user());
		return page;
	}

	private static CurrentUserProvider user() {
		return new CurrentUserProvider() {
			@Override
			public String getCurrentUserName() {
				return "admin";
			}
		};
	}

	/** Several targets: these codes, all of the promotion's scope, its own column empty. None given: no target in the list. */
	private static void assertTargets(Promotion promotion, String... codes) {
		assertEquals(Arrays.asList(codes), promotion.getTargets().stream().map(t -> t.getCode()).collect(Collectors.toList()));
		assertTrue(promotion.getTargets().stream().allMatch(t -> t.getLevel() == promotion.getScope()));
		assertEquals(codes.length > 0, PromotionTargetRule.hasTargets(promotion));
		if (codes.length > 0 || promotion.getScope() == PromotionScope.ALL_ITEMS) {
			assertNull(promotion.getItemFamily());
			assertNull(promotion.getItemSubFamily());
			assertNull(promotion.getItemCategory());
			assertNull(promotion.getItemSection());
		}
	}

	private static void assertFound(List<Promotion> found, String... codes) {
		assertEquals(Arrays.asList(codes).stream().sorted().collect(Collectors.toList()),
				found.stream().map(Promotion::getCode).sorted().collect(Collectors.toList()));
		for (int i = 1; i < found.size(); i++) {
			assertTrue(found.get(i - 1).getPriority() >= found.get(i).getPriority(), "by priority");
		}
	}

	private static void inject(Object target, Class<?> type, String name, Object value) throws Exception {
		Field field = type.getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}
}
