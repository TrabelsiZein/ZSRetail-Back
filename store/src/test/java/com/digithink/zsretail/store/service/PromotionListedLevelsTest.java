package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;

import com.digithink.zsretail.core.convention.ConventionTestBed;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemCategory;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.ItemSection;
import com.digithink.zsretail.core.model.ItemSubFamily;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.PromotionTarget;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.store.service.PromotionReads.Level;
import com.digithink.zsretail.store.service.PromotionReads.Listed;
import com.digithink.zsretail.store.service.PromotionReads.Reads;

/**
 * 3.12.0, topic 3 (A1): the members' run and a convention's take their promotions from one list, matched to each item in
 * memory (PromotionReads.Listed), where each level's query read them. Here the two are compared over the real repository
 * (H2, ConventionTestBed): for every item and every level, the list matched in memory gives the promotions the level's
 * query gives (those of the run), in the same order. And the list is one statement, whatever its promotions name (an item,
 * a family, several targets): no hidden read. H2 compares codes by their case, SQL Server does not: no code here differs
 * by its case only.
 */
class PromotionListedLevelsTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 12, 25);

	private ConventionTestBed bed;
	private PromotionRepository promotions;
	private PromotionCalculationService engine;
	private final Map<String, Item> items = new LinkedHashMap<>();
	private long convention;
	private int priority = 1000;

	@BeforeEach
	void setUp() {
		bed = new ConventionTestBed();
		clean();
		convention = bed.create(ConventionTestBed.form("LISTED"));
		bed.tx(() -> {
			ItemFamily famA = family("FAM-A", "CAT-A"), famB = family("FAM-B", null);
			ItemSubFamily subA = subFamily("SUB-A", famA), subB = subFamily("SUB-B", famA);
			ItemCategory catA = category("CAT-A"), catB = category("CAT-B");
			ItemSection secA = section("SEC-A"), secB = section("SEC-B");
			item("ONE", famA, subA, "NAV-1", "SEC-A", null, "DIV-1"); // its catégorie by its family
			item("TWO", famA, subB, "NAV-1", "SEC-B", "CAT-B", "DIV-2");
			item("THREE", famB, null, "NAV-2", null, null, null);
			item("FOUR", null, null, null, null, null, null);
			item("FIVE", famB, null, null, "SEC-A", "CAT-A", "DIV-1");
			for (String who : new String[] { "MB", "CV", "PUB" }) { // for members, reserved to the convention, public
				promotion(who, "ROW", PromotionScope.ITEM, p -> p.setItem(items.get("ONE")));
				promotion(who, "NAV", PromotionScope.ITEM, p -> p.setNavItemNo("NAV-1"));
				promotion(who, "GROUP-ITEMS", PromotionScope.ITEM_GROUP,
						p -> p.setGroupItems(new HashSet<>(Arrays.asList(items.get("TWO"), items.get("THREE")))));
				promotion(who, "GROUP-NAV", PromotionScope.ITEM_GROUP, p -> p.setGroupNavItemNos(new HashSet<>(Arrays.asList("NAV-1"))));
				promotion(who, "SECTION", PromotionScope.SECTION, p -> p.setItemSection(secA));
				promotion(who, "SECTIONS", PromotionScope.SECTION, p -> targets(p, "SEC-B", "SEC-C"));
				promotion(who, "SUB", PromotionScope.ITEM_SUBFAMILY, p -> p.setItemSubFamily(subA));
				promotion(who, "SUBS", PromotionScope.ITEM_SUBFAMILY, p -> targets(p, "SUB-A", "SUB-B"));
				promotion(who, "FAMILY", PromotionScope.ITEM_FAMILY, p -> p.setItemFamily(famB));
				promotion(who, "FAMILIES", PromotionScope.ITEM_FAMILY, p -> targets(p, "FAM-A", "FAM-B"));
				promotion(who, "CATEGORY", PromotionScope.CATEGORY, p -> p.setItemCategory(catA));
				promotion(who, "CATEGORIES", PromotionScope.CATEGORY, p -> targets(p, "CAT-B", "CAT-C"));
				promotion(who, "DIVISION", PromotionScope.DIVISION, p -> targets(p, "DIV-1"));
				promotion(who, "DIVISIONS", PromotionScope.DIVISION, p -> targets(p, "DIV-2", "DIV-3"));
				promotion(who, "ALL", PromotionScope.ALL_ITEMS, p -> { });
				// what the queries leave out, or keep, whatever one would expect
				promotion(who, "OFF", PromotionScope.ALL_ITEMS, p -> p.setActive(false));
				promotion(who, "ENDED", PromotionScope.ALL_ITEMS, p -> p.setEndDate(TODAY.minusDays(1)));
				promotion(who, "LATER", PromotionScope.ALL_ITEMS, p -> p.setStartDate(TODAY.plusDays(1)));
				promotion(who, "LAST-DAY", PromotionScope.ALL_ITEMS, p -> p.setEndDate(TODAY));
				promotion(who, "ALL-KEPT-AN-ITEM", PromotionScope.ALL_ITEMS, p -> p.setItem(items.get("TWO"))); // the row's query has no scope
				promotion(who, "ALL-KEPT-A-FAMILY", PromotionScope.ALL_ITEMS, p -> p.setItemFamily(famA));
				promotion(who, "ALL-KEPT-A-SECTION", PromotionScope.ALL_ITEMS, p -> p.setItemSection(secB)); // the section's has one
				promotion(who, "FAMILY-KEPT-A-NAV", PromotionScope.ITEM_FAMILY, p -> {
					p.setItemFamily(famB);
					p.setNavItemNo("NAV-1");
				});
				promotion(who, "SECTION-WITH-A-FAMILY-TARGET", PromotionScope.SECTION, p -> {
					p.setItemSection(secB);
					p.setTargets(new HashSet<>(Arrays.asList(new PromotionTarget(PromotionScope.ITEM_FAMILY, "FAM-B"))));
				});
				promotion(who, "FREE", PromotionScope.ALL_ITEMS, p -> {
					p.setBenefitType(PromotionBenefitType.FREE_QUANTITY);
					p.setMinimumQuantity(2);
					p.setFreeQuantity(1);
				});
			}
			return null;
		});
		promotions = new JpaRepositoryFactory(bed.session).getRepository(PromotionRepository.class);
		engine = new PromotionCalculationService();
		engine.promotionRepository = promotions;
	}

	@AfterEach
	void tearDown() {
		clean();
		bed.close();
	}

	private void clean() {
		bed.tx(() -> {
			for (String table : new String[] { "promotion_target", "promotion_group_item", "promotion_group_nav_item" }) {
				bed.session.createNativeQuery("delete from " + table).executeUpdate();
			}
			for (String entity : new String[] { "Promotion", "Item", "ItemSubFamily", "ItemFamily", "ItemCategory", "ItemSection" }) {
				bed.session.createQuery("delete from " + entity).executeUpdate();
			}
			return null;
		});
	}

	@Test
	@DisplayName("every item, every level: the members' list matched in memory is what the level's query reads for the members")
	void members() {
		same(promotions.findActiveForMembers(TODAY), p -> Promotion.isForMembers(p) && PromotionRules.discountOnly(p), 21);
	}

	@Test
	@DisplayName("the same for a convention's list")
	void convention() {
		same(promotions.findActiveReservedTo(convention, TODAY), PromotionRules.reservedTo(convention), 21);
	}

	@Test
	@DisplayName("the list is one statement, and its run then reads the item groups only: one statement an item, one an ERP item number")
	void oneStatement() {
		Statistics statistics = bed.session.getSessionFactory().getStatistics();
		statistics.setStatisticsEnabled(true);
		try {
			bed.session.clear(); // nothing known: a promotion's item, family, section and targets come with the list or cost a statement
			long before = statistics.getPrepareStatementCount();
			List<Promotion> read = promotions.findActiveForMembers(TODAY);
			assertEquals(1, statistics.getPrepareStatementCount() - before, "the list");
			Listed listed = new Listed(read, Promotion::isForMembers);
			Reads reads = new Reads(TODAY, day -> null, () -> null);
			List<Item> cart = bed.tx(() -> new ArrayList<>(bed.session.createQuery("from Item order by itemCode", Item.class).list()));
			before = statistics.getPrepareStatementCount();
			for (int twice = 0; twice < 2; twice++) {
				for (Item item : cart) {
					for (Level level : Level.values()) {
						engine.reading.read(level, item, listed, reads).forEach(p -> assertTrue(Promotion.isForMembers(p)));
					}
				}
			}
			long numbers = cart.stream().map(Item::getNavItemNo).filter(java.util.Objects::nonNull).distinct().count();
			assertEquals(cart.size() + numbers, statistics.getPrepareStatementCount() - before, "the items' groups, once each");
		} finally {
			statistics.setStatisticsEnabled(false);
		}
	}

	/** listed: what the run's query read; run: its pool, as the engine builds it; expected: how many of the list are found at least once. */
	private void same(List<Promotion> read, Predicate<Promotion> run, int expected) {
		Listed listed = new Listed(read, run);
		Reads byQuery = new Reads(TODAY, day -> null, () -> null), inMemory = new Reads(TODAY, day -> null, () -> null);
		List<Item> cart = bed.tx(() -> new ArrayList<>(bed.session.createQuery("from Item order by itemCode", Item.class).list()));
		assertEquals(5, cart.size());
		java.util.Set<String> found = new java.util.TreeSet<>();
		for (Item item : cart) {
			for (Level level : Level.values()) {
				List<String> queried = engine.reading.read(level, item, TODAY, byQuery).stream().filter(run).map(Promotion::getCode)
						.collect(Collectors.toList());
				List<String> matched = engine.reading.read(level, item, listed, inMemory).stream().map(Promotion::getCode)
						.collect(Collectors.toList());
				assertEquals(queried, matched, level + " for " + item.getItemCode());
				found.addAll(matched);
			}
		}
		assertEquals(expected, found.size(), found.toString());
		assertFalse(found.stream().anyMatch(code -> code.endsWith("-OFF") || code.endsWith("-ENDED") || code.endsWith("-LATER")
				|| code.endsWith("-FREE")), found.toString());
	}

	// ─── the rows ───

	private ItemFamily family(String code, String categoryCode) {
		ItemFamily family = new ItemFamily();
		family.setCode(code);
		family.setName(code);
		family.setCategoryCode(categoryCode);
		bed.session.persist(family);
		return family;
	}

	private ItemSubFamily subFamily(String code, ItemFamily family) {
		ItemSubFamily subFamily = new ItemSubFamily();
		subFamily.setCode(code);
		subFamily.setName(code);
		subFamily.setItemFamily(family);
		bed.session.persist(subFamily);
		return subFamily;
	}

	private ItemCategory category(String code) {
		ItemCategory category = new ItemCategory();
		category.setCode(code);
		category.setName(code);
		bed.session.persist(category);
		return category;
	}

	private ItemSection section(String code) {
		ItemSection section = new ItemSection();
		section.setCode(code);
		section.setName(code);
		bed.session.persist(section);
		return section;
	}

	private void item(String code, ItemFamily family, ItemSubFamily subFamily, String navItemNo, String section, String category,
			String division) {
		Item item = new Item();
		item.setItemCode(code);
		item.setName(code);
		item.setItemFamily(family);
		item.setItemSubFamily(subFamily);
		item.setNavItemNo(navItemNo);
		item.setSectionCode(section);
		item.setCategoryCode(category);
		item.setDivisionCode(division);
		bed.session.persist(item);
		items.put(code, item);
	}

	private static void targets(Promotion p, String... codes) {
		p.setTargets(Arrays.stream(codes).map(code -> new PromotionTarget(p.getScope(), code)).collect(Collectors.toSet()));
	}

	/** Each at its own priority: the order of a level's promotions is then the queries' own. */
	private void promotion(String who, String name, PromotionScope scope, Consumer<Promotion> more) {
		Promotion p = new Promotion();
		p.setCode(who + "-" + name);
		p.setName(p.getCode());
		p.setPromotionType(PromotionType.SIMPLE_DISCOUNT);
		p.setScope(scope);
		p.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
		p.setDiscountPercentage(10.0);
		p.setActive(true);
		p.setPriority(priority--);
		p.setMemberOnly("MB".equals(who) ? true : null);
		p.setConventionId("CV".equals(who) ? convention : null);
		more.accept(p);
		bed.session.persist(p);
	}
}
