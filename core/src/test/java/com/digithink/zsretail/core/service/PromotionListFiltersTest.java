package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.digithink.zsretail.core.controller.PromotionAPI;
import com.digithink.zsretail.core.convention.ConventionTestBed;
import com.digithink.zsretail.core.dto.PromotionListFilter;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemCategory;
import com.digithink.zsretail.core.model.ItemDiscount;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.ItemSection;
import com.digithink.zsretail.core.model.ItemSubFamily;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.PromotionPart;
import com.digithink.zsretail.core.model.PromotionTarget;
import com.digithink.zsretail.core.model.SalesDiscount;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionClearance;
import com.digithink.zsretail.core.model.enumeration.PromotionKind;
import com.digithink.zsretail.core.model.enumeration.PromotionPartLevel;
import com.digithink.zsretail.core.model.enumeration.PromotionPartRole;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.model.enumeration.SalesDiscountSalesType;
import com.digithink.zsretail.core.model.enumeration.SalesDiscountType;
import com.digithink.zsretail.core.repository.ItemDiscountRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.repository.SalesDiscountRepository;
import com.digithink.zsretail.core.repository.SalesPriceRepository;

/**
 * 3.11.0: the filters of the promotions list and the promotions that reach an item (PromotionsOfItem), the real queries over
 * H2 (ConventionTestBed). The levels are proved equal to the queries the till's engine reads.
 */
class PromotionListFiltersTest {

	private static final LocalDate D10 = LocalDate.of(2027, 1, 10);
	private static final LocalDate D20 = LocalDate.of(2027, 1, 20);

	private ConventionTestBed bed;
	private PromotionRepository promotions;
	private PromotionService service;

	/** An article of every level, its ERP item number N1, not soldé. */
	private Item shirt;
	/** Its other variant, soldé. */
	private Item shirtSolde;
	/** Nothing but its row. */
	private Item bare;
	private ItemFamily family;
	private ItemSubFamily subFamily;
	private ItemSection section;
	private ItemCategory category;

	@BeforeEach
	void setUp() throws Exception {
		bed = new ConventionTestBed();
		JpaRepositoryFactory repositories = new JpaRepositoryFactory(bed.session);
		promotions = repositories.getRepository(PromotionRepository.class);
		service = new PromotionService();
		inject(service, "promotionRepository", promotions);
		inject(service, "itemRepository", repositories.getRepository(ItemRepository.class));
		inject(service, "headOfficeHooks", new org.springframework.beans.factory.support.StaticListableBeanFactory()
				.getBeanProvider(PromotionHeadOfficeHooks.class)); // a store
		bed.tx(() -> {
			category = new ItemCategory();
			category.setCode("CAT");
			category.setName("Femme");
			bed.session.persist(category);
			family = new ItemFamily();
			family.setCode("FAM");
			family.setName("Hauts");
			family.setCategoryCode("CAT");
			bed.session.persist(family);
			subFamily = new ItemSubFamily();
			subFamily.setCode("SUB");
			subFamily.setName("Chemises");
			subFamily.setItemFamily(family);
			bed.session.persist(subFamily);
			section = new ItemSection();
			section.setCode("SEC");
			section.setName("Manches longues");
			bed.session.persist(section);
			shirt = item("SHIRT-S", i -> levels(i));
			shirtSolde = item("SHIRT-M", i -> {
				levels(i);
				i.setClearance(true);
				i.setPublicPrice(100.0);
			});
			bare = item("BARE", i -> { });
			return null;
		});
	}

	@AfterEach
	void tearDown() {
		bed.session.clear();
		bed.tx(() -> {
			bed.session.createQuery("from Promotion", Promotion.class).list().forEach(bed.session::remove);
			bed.session.flush();
			for (String entity : new String[] { "Item", "ItemSection", "ItemSubFamily", "ItemFamily", "ItemCategory" }) {
				bed.session.createQuery("from " + entity).list().forEach(bed.session::remove);
				bed.session.flush();
			}
			return null;
		});
		bed.close();
	}

	@Test
	@DisplayName("Period: at least one day in common, both ends included; an empty date is no limit; from or to alone; reversed: refused")
	void period() {
		promotion("ALWAYS", p -> { });
		promotion("BEFORE", p -> p.setEndDate(D10.minusDays(1)));
		promotion("ENDS-FIRST-DAY", p -> p.setEndDate(D10));
		promotion("INSIDE", p -> dates(p, D10.plusDays(2), D10.plusDays(3)));
		promotion("AROUND", p -> dates(p, D10.minusDays(9), D20.plusDays(9)));
		promotion("STARTS-LAST-DAY", p -> p.setStartDate(D20));
		promotion("AFTER", p -> p.setStartDate(D20.plusDays(1)));
		assertEquals("ALWAYS AROUND ENDS-FIRST-DAY INSIDE STARTS-LAST-DAY", codes(f -> { f.setFrom(D10); f.setTo(D20); }));
		assertEquals("AFTER ALWAYS AROUND ENDS-FIRST-DAY INSIDE STARTS-LAST-DAY", codes(f -> f.setFrom(D10)));
		assertEquals("ALWAYS AROUND BEFORE ENDS-FIRST-DAY INSIDE STARTS-LAST-DAY", codes(f -> f.setTo(D20)));
		assertEquals("ALWAYS AROUND ENDS-FIRST-DAY", codes(f -> { f.setFrom(D10); f.setTo(D10); }), "one day");
		assertThrows(IllegalArgumentException.class, () -> codes(f -> { f.setFrom(D20); f.setTo(D10); }));
	}

	@Test
	@DisplayName("Type with the search (the bug: both went into the search), level, soldé, promo code; together with the state")
	void typeLevelConditions() {
		promotion("SHIRT-10", p -> { });
		promotion("SHIRT-3FOR2", p -> p.setPromotionType(PromotionType.QUANTITY_PROMOTION));
		promotion("SHIRT-OFF", p -> p.setActive(false));
		promotion("SOLDE", p -> p.setClearanceCondition(PromotionClearance.CLEARANCE_ONLY));
		promotion("NOT-SOLDE", p -> p.setClearanceCondition(PromotionClearance.NOT_CLEARANCE));
		promotion("CODE", p -> { p.setRequiresCode(true); p.setScope(PromotionScope.CART); p.setPromotionType(PromotionType.CART_DISCOUNT); });
		assertEquals("SHIRT-10 SHIRT-OFF", codes(f -> { f.setSearch("shirt"); f.setType(PromotionType.SIMPLE_DISCOUNT); }));
		assertEquals("SHIRT-10", codes(f -> { f.setSearch("shirt"); f.setType(PromotionType.SIMPLE_DISCOUNT); f.setActive(true); }));
		assertEquals("SHIRT-3FOR2", codes(f -> f.setType(PromotionType.QUANTITY_PROMOTION)));
		assertEquals("CODE", codes(f -> f.setScope(PromotionScope.CART)));
		assertEquals("CODE", codes(f -> f.setRequiresCode(true)));
		assertEquals("NOT-SOLDE SHIRT-10 SHIRT-3FOR2 SHIRT-OFF SOLDE", codes(f -> f.setRequiresCode(false)));
		assertEquals("SOLDE", codes(f -> f.setClearance(PromotionClearance.CLEARANCE_ONLY)));
		assertEquals("NOT-SOLDE", codes(f -> f.setClearance(PromotionClearance.NOT_CLEARANCE)));
		assertEquals("CODE SHIRT-10 SHIRT-3FOR2 SHIRT-OFF", codes(f -> f.setClearance(PromotionClearance.ALL)));
		assertEquals(6, codes(f -> f.setStoreId(1L)).split(" ").length, "a store ignores the filter by store");
	}

	@Test
	@DisplayName("Item: by its row, ERP number, group, each level alone or among several, all the articles, the article given; not"
			+ " the ticket's, nor another item's; soldé by its price; an ERP number: every variant")
	void reachesAnItem() {
		everyLevel();
		String all = "ALL BENEFIT BENEFIT-NAV CAT CATS DIV FAM FAMS GROUP GROUP-NAV NAV ROW SEC SECS SUB SUBS";
		assertEquals(sorted(all + " NOT-SOLDE"), codes(f -> f.setItemId(shirt.getId())));
		assertEquals("ALL BENEFIT-NAV CAT CATS DIV FAM FAMS GROUP-NAV NAV ONLY-M SEC SECS SOLDE SUB SUBS",
				codes(f -> f.setItemId(shirtSolde.getId())), "its own row, soldé");
		assertEquals("ALL NOT-SOLDE", codes(f -> f.setItemId(bare.getId())), "no level: no read by level");
		assertEquals(sorted(all + " NOT-SOLDE SOLDE ONLY-M"), codes(f -> f.setNavItemNo(" N1 ")), "both variants");
		assertEquals("", codes(f -> f.setItemId(424242L)), "an item that does not exist: none, not all");
		assertEquals("", codes(f -> f.setNavItemNo("N9")));
		assertEquals("CAT CATS", codes(f -> { f.setItemId(shirt.getId()); f.setSearch("cat"); f.setType(PromotionType.SIMPLE_DISCOUNT);
			f.setActive(true); f.setFrom(D10); f.setTo(D20); }), "with the other filters");
	}

	@Test
	@DisplayName("3.12.0, the kinds: progressive and linked, with the other filters; from the address, another value: 400")
	void kinds() throws Exception {
		promotion("PLAIN", p -> { });
		promotion("FROM3", p -> p.setPromotionType(PromotionType.QUANTITY_PROMOTION));
		promotion("PROG", p -> progressive(p));
		promotion("PROG-OFF", p -> { progressive(p); p.setActive(false); });
		linked("LINKED", part(PromotionPartRole.BUY, PromotionPartLevel.SECTION, "SEC"));
		assertEquals("PROG PROG-OFF", codes(f -> f.setKind(PromotionKind.PROGRESSIVE)));
		assertEquals("PROG", codes(f -> { f.setKind(PromotionKind.PROGRESSIVE); f.setActive(true); }));
		assertEquals("LINKED", codes(f -> f.setKind(PromotionKind.LINKED)));
		assertEquals("", codes(f -> { f.setKind(PromotionKind.LINKED); f.setSearch("prog"); }));
	}

	private static void progressive(Promotion p) {
		p.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		p.setBenefitType(PromotionBenefitType.PROGRESSIVE_DISCOUNT);
		p.setProgressiveSteps("2:10;3:30");
	}

	@Test
	@DisplayName("3.12.0, the linked offers of an item: named by any level of any part, in any case, a variant's own code only for it;"
			+ " in the list's filter and in ofItem, which says the parts; once each; never another item's")
	void linkedOffers() {
		linked("L-ITEM", part(PromotionPartRole.BUY, PromotionPartLevel.ITEM, "shirt-s"));
		linked("L-NAV", part(PromotionPartRole.GIFT, PromotionPartLevel.NAV_ITEM, "n1"));
		linked("L-FAM", part(PromotionPartRole.BUY_2, PromotionPartLevel.ITEM_FAMILY, "FAM"));
		linked("L-SUB", part(PromotionPartRole.BUY, PromotionPartLevel.ITEM_SUBFAMILY, "SUB"));
		linked("L-SEC", part(PromotionPartRole.GIFT, PromotionPartLevel.SECTION, "SEC"));
		linked("L-CAT", part(PromotionPartRole.BUY, PromotionPartLevel.CATEGORY, "CAT"));
		linked("L-DIV", part(PromotionPartRole.BUY, PromotionPartLevel.DIVISION, "DIV"));
		linked("L-BOTH", part(PromotionPartRole.BUY, PromotionPartLevel.SECTION, "SEC"),
				part(PromotionPartRole.BUY, PromotionPartLevel.ITEM_FAMILY, "FAM"),
				part(PromotionPartRole.GIFT, PromotionPartLevel.NAV_ITEM, "N1"));
		linked("L-M", part(PromotionPartRole.BUY, PromotionPartLevel.ITEM, "SHIRT-M"));
		linked("L-OTHER", part(PromotionPartRole.BUY, PromotionPartLevel.SECTION, "FAM"),
				part(PromotionPartRole.GIFT, PromotionPartLevel.ITEM_FAMILY, "SEC"));
		String all = "L-BOTH L-CAT L-DIV L-FAM L-ITEM L-NAV L-SEC L-SUB";
		assertEquals(all, codes(f -> f.setItemId(shirt.getId())));
		assertEquals("L-BOTH L-CAT L-DIV L-FAM L-M L-NAV L-SEC L-SUB", codes(f -> f.setItemId(shirtSolde.getId())));
		assertEquals(sorted(all + " L-M"), codes(f -> f.setNavItemNo("N1")), "both variants");
		assertEquals("", codes(f -> f.setItemId(bare.getId())));
		assertEquals("L-BOTH", codes(f -> { f.setItemId(shirt.getId()); f.setKind(PromotionKind.LINKED); f.setSearch("both"); }));
		assertEquals(all, ofItem(shirt));
		assertEquals("[BUY, GIFT]", linkedParts("L-BOTH"));
		assertEquals("[BUY_2]", linkedParts("L-FAM"));
		promotion("PLAIN", p -> { });
		assertEquals("null", linkedParts("PLAIN"), "not written for any other promotion");
		assertEquals("L-FAM", service.ofItem(shirt.getId(), null).stream().filter(r -> Boolean.TRUE.equals(r.getSecondCondition()))
				.map(r -> r.getCode()).collect(Collectors.joining(" ")), "the one with a second list to buy");
		assertTrue(service.ofItem(shirt.getId(), null).stream().filter(r -> !"L-FAM".equals(r.getCode()))
				.allMatch(r -> r.getSecondCondition() == null), "absent on every other row");
	}

	private String linkedParts(String code) {
		return String.valueOf(service.ofItem(shirt.getId(), null).stream().filter(r -> code.equals(r.getCode())).findFirst().get()
				.getLinkedParts());
	}

	private static PromotionPart part(PromotionPartRole role, PromotionPartLevel level, String code) {
		return new PromotionPart(role, level, code);
	}

	private void linked(String code, PromotionPart... parts) {
		promotion(code, p -> {
			p.setScope(PromotionScope.LINKED);
			p.setPromotionType(PromotionType.LINKED_OFFER);
			p.setBenefitType(PromotionBenefitType.FREE_QUANTITY);
			p.setParts(new java.util.LinkedHashSet<>(Arrays.asList(parts)));
		});
	}

	@Test
	@DisplayName("The levels are the engine's: the same promotions as its queries, for each item")
	void sameAsTheEngine() {
		everyLevel();
		for (Item item : Arrays.asList(shirt, bare)) {
			List<Promotion> engine = new ArrayList<>(promotions.findActiveByItemId(item.getId(), D10));
			engine.addAll(promotions.findActiveByGroupItemId(item.getId(), D10));
			engine.addAll(promotions.findActiveByScope(PromotionScope.ALL_ITEMS, D10));
			if (item == shirt) {
				engine.addAll(promotions.findActiveByNavItemNo("N1", D10));
				engine.addAll(promotions.findActiveByGroupNavItemNo("N1", D10));
				engine.addAll(promotions.findActiveBySectionCode("SEC", D10));
				engine.addAll(promotions.findActiveByItemSubFamilyId(subFamily.getId(), D10));
				engine.addAll(promotions.findActiveByItemFamilyId(family.getId(), D10));
				engine.addAll(promotions.findActiveByCategoryCode("CAT", D10));
				engine.addAll(promotions.findActiveByDivisionCode("DIV", D10));
			}
			String read = engine.stream().filter(p -> p.getClearanceCondition() != PromotionClearance.CLEARANCE_ONLY)
					.map(Promotion::getCode).collect(Collectors.joining(" "));
			String reaching = promotions.findAll(PromotionsOfItem.reaching(Collections.singletonList(item),
					i -> LoyaltyEligibility.clearancePrice(i, i.getUnitPrice()))).stream()
					.map(Promotion::getCode).filter(code -> !code.startsWith("BENEFIT")).collect(Collectors.joining(" "));
			assertEquals(sorted(read), sorted(reaching), item.getItemCode());
		}
	}

	@Test
	@DisplayName("3.11.0, point 5: the promotions of an item (ofItem): the same as the list's filter, in force and to come"
			+ " only, in force first; its conditions; every variant of an ERP number; none for an unknown item")
	void ofItem() {
		everyLevel();
		LocalDate today = LocalDate.now();
		promotion("TOMORROW", p -> p.setStartDate(today.plusDays(1)));
		promotion("ENDED", p -> p.setEndDate(today.minusDays(1)));
		promotion("OFF", p -> p.setActive(false));
		promotion("MEMBERS", p -> { p.setMemberOnly(true); p.setMemberLevelKeys("K-GOLD"); p.setRequiresCode(true);
			p.setMinimumQuantity(2); p.setDayOfWeek("MONDAY"); });
		List<com.digithink.zsretail.core.dto.PromotionOfItemDTO> rows = service.ofItem(shirt.getId(), null);
		String all = "ALL BENEFIT BENEFIT-NAV CAT CATS DIV FAM FAMS GROUP GROUP-NAV NAV ROW SEC SECS SUB SUBS";
		assertEquals(sorted(all + " NOT-SOLDE MEMBERS TOMORROW"), sorted(rows.stream()
				.map(com.digithink.zsretail.core.dto.PromotionOfItemDTO::getCode).collect(Collectors.joining(" "))));
		assertEquals("TOMORROW", rows.get(rows.size() - 1).getCode(), "to come: last");
		assertEquals(com.digithink.zsretail.core.dto.PromotionOfItemDTO.State.UPCOMING, rows.get(rows.size() - 1).getState());
		com.digithink.zsretail.core.dto.PromotionOfItemDTO members = rows.stream().filter(r -> "MEMBERS".equals(r.getCode()))
				.findFirst().get();
		assertEquals("K-GOLD 2 MONDAY true true", members.getMemberLevelKeys() + " " + members.getMinimumQuantity() + " "
				+ members.getDayOfWeek() + " " + members.getRequiresCode() + " " + members.getMemberOnly());
		assertEquals(Arrays.asList("FAM", "FAM2"), rows.stream().filter(r -> "FAMS".equals(r.getCode())).findFirst().get()
				.getTargetCodes());
		assertEquals(Arrays.asList("SHIRT-S"), rows.stream().filter(r -> "ROW".equals(r.getCode())).findFirst().get()
				.getTargetCodes());
		assertTrue(service.ofItem(null, " N1 ").stream().anyMatch(r -> "ONLY-M".equals(r.getCode())), "both variants");
		assertEquals(0, service.ofItem(424242L, null).size());
		assertEquals(0, service.ofItem(null, " ").size());
	}

	@Test
	@DisplayName("3.12.0: soldé is a discount before any promotion, as the till's: its clearance price, its own percentage in force,"
			+ " an ERP discount with the setting on; the discounts are read only when a promotion has the condition")
	void soldeByItsDiscounts() throws Exception {
		JpaRepositoryFactory repositories = new JpaRepositoryFactory(bed.session);
		int[] reads = { 0 };
		PricingService pricing = new PricingService() {
			@Override
			public java.util.function.Predicate<Item> soldeToday(java.util.Collection<Item> items) {
				reads[0]++;
				return super.soldeToday(items);
			}
		};
		org.springframework.test.util.ReflectionTestUtils.setField(pricing, "itemDiscounts", new ItemDiscounts(repositories.getRepository(ItemDiscountRepository.class)));
		org.springframework.test.util.ReflectionTestUtils.setField(pricing, "salesPriceRepository", repositories.getRepository(SalesPriceRepository.class));
		org.springframework.test.util.ReflectionTestUtils.setField(pricing, "salesDiscountRepository", repositories.getRepository(SalesDiscountRepository.class));
		inject(service, "pricingService", pricing);
		LocalDate today = LocalDate.now();
		List<Object> written = new ArrayList<>();
		try {
			bed.tx(() -> written.add(persisted(discount("SHIRT-S", "20", today.plusDays(1)))));
			promotion("PLAIN", p -> { });
			assertEquals("PLAIN", ofItem(shirt));
			assertEquals(0, reads[0], "no promotion with the condition: nothing read");
			promotion("SOLDE", p -> p.setClearanceCondition(PromotionClearance.CLEARANCE_ONLY));
			promotion("NEUF", p -> p.setClearanceCondition(PromotionClearance.NOT_CLEARANCE));
			assertEquals("NEUF PLAIN", ofItem(shirt), "its percentage starts tomorrow");
			assertEquals("PLAIN SOLDE", ofItem(shirtSolde), "its clearance price");
			bed.tx(() -> written.add(persisted(discount("N1", "10", today))));
			assertEquals("PLAIN SOLDE", ofItem(shirt), "its ERP number's percentage");
			assertEquals("PLAIN SOLDE", codes(f -> f.setItemId(shirt.getId())), "the list's filter too");
			assertEquals("NEUF PLAIN", ofItem(bare));

			bed.tx(() -> {
				SalesDiscount erp = new SalesDiscount();
				erp.setType(SalesDiscountType.ITEM);
				erp.setCode("BARE");
				erp.setSalesType(SalesDiscountSalesType.ALL_CUSTOMERS);
				erp.setSalesCode("");
				erp.setResponsibilityCenter("");
				erp.setStartingDate(today);
				erp.setLineDiscount(15.0);
				erp.setAuxiliaryIndex1("");
				erp.setAuxiliaryIndex2("");
				erp.setAuxiliaryIndex3("");
				erp.setAuxiliaryIndex4(0);
				return written.add(persisted(erp));
			});
			assertEquals("NEUF PLAIN", ofItem(bare), "the setting off");
			org.springframework.test.util.ReflectionTestUtils.setField(pricing, "priceGroupEnabled", true);
			assertEquals("PLAIN SOLDE", ofItem(bare), "the setting on");
		} finally {
			bed.tx(() -> {
				written.forEach(row -> bed.session.remove(bed.session.merge(row)));
				return null;
			});
			ItemDiscounts.written();
		}
	}

	private Object persisted(Object row) {
		bed.session.persist(row);
		return row;
	}

	private static ItemDiscount discount(String code, String percentage, LocalDate start) {
		ItemDiscount row = new ItemDiscount();
		row.setCode(code);
		row.setPercentage(new java.math.BigDecimal(percentage));
		row.setStartDate(start);
		return row;
	}

	private String ofItem(Item item) {
		return service.ofItem(item.getId(), null).stream().map(com.digithink.zsretail.core.dto.PromotionOfItemDTO::getCode)
				.sorted().collect(Collectors.joining(" "));
	}

	@Test
	@DisplayName("Pages: the total and each page are the filtered ones, no promotion twice nor missing with the same priority and date")
	void pages() {
		everyLevel();
		bed.tx(() -> bed.session.createQuery("update Promotion set createdAt = :t")
				.setParameter("t", D10.atStartOfDay()).executeUpdate());
		PromotionListFilter filter = new PromotionListFilter();
		filter.setItemId(shirt.getId());
		List<String> seen = new ArrayList<>();
		for (int page = 0; page < 5; page++) {
			Page<Promotion> one = service.findAllPaginated(page, 4, filter);
			assertEquals(17, one.getTotalElements());
			one.forEach(p -> seen.add(p.getCode()));
		}
		assertEquals(17, seen.size());
		assertEquals(17, new TreeSet<>(seen).size());
	}

	@Test
	@DisplayName("The state today: in force (active, started or no start, not ended or no end), to come (active), ended"
			+ " (active or not), switched off; with the other filters")
	void state() {
		LocalDate today = LocalDate.now();
		promotion("ALWAYS", p -> { });
		promotion("NULL-ACTIVE", p -> p.setActive(null));
		promotion("TODAY-ONLY", p -> dates(p, today, today));
		promotion("STARTED", p -> dates(p, today.minusDays(5), today.plusDays(5)));
		promotion("TOMORROW", p -> p.setStartDate(today.plusDays(1)));
		promotion("YESTERDAY", p -> p.setEndDate(today.minusDays(1)));
		promotion("OFF", p -> p.setActive(false));
		promotion("OFF-ENDED", p -> { p.setActive(false); p.setEndDate(today.minusDays(1)); });
		promotion("OFF-TOMORROW", p -> { p.setActive(false); p.setStartDate(today.plusDays(1)); });
		assertEquals("ALWAYS NULL-ACTIVE STARTED TODAY-ONLY", codes(f -> f.setState(PromotionListFilter.State.CURRENT)));
		assertEquals("TOMORROW", codes(f -> f.setState(PromotionListFilter.State.UPCOMING)));
		assertEquals("OFF-ENDED YESTERDAY", codes(f -> f.setState(PromotionListFilter.State.ENDED)));
		assertEquals("OFF OFF-ENDED OFF-TOMORROW", codes(f -> f.setState(PromotionListFilter.State.DISABLED)));
		assertEquals("STARTED", codes(f -> { f.setState(PromotionListFilter.State.CURRENT); f.setSearch("started"); }));
		assertEquals("", codes(f -> { f.setState(PromotionListFilter.State.UPCOMING); f.setSearch("started"); }));
	}

	@Test
	@DisplayName("GET /promotion/paginated reads every filter from the address; a value it cannot read or a reversed period: 400")
	void endpoint() throws Exception {
		everyLevel();
		PromotionAPI api = new PromotionAPI();
		for (Class<?> c = api.getClass(); c != null; c = c.getSuperclass()) {
			for (Field field : c.getDeclaredFields()) {
				if (field.getName().equals("service") || field.getType() == PromotionService.class) {
					field.setAccessible(true);
					field.set(api, service);
				}
			}
		}
		MockMvc mvc = MockMvcBuilders.standaloneSetup(api)
				.setMessageConverters(new MappingJackson2HttpMessageConverter()).build();
		assertEquals(200, status(mvc, "?from=2027-01-10&to=2027-01-20&type=SIMPLE_DISCOUNT&scope=ITEM&clearance=ALL"
				+ "&requiresCode=false&storeId=1&itemId=" + shirt.getId() + "&navItemNo=&active=true&search=&state=CURRENT"));
		assertEquals(400, status(mvc, "?state=SOON"));
		assertEquals(200, status(mvc, "?kind=PROGRESSIVE"));
		assertEquals(200, status(mvc, "?kind=LINKED&itemId=" + shirt.getId()));
		assertEquals(400, status(mvc, "?kind=NOTHING"));
		assertEquals(400, status(mvc, "?from=2027-01-20&to=2027-01-10"));
		assertEquals(400, status(mvc, "?type=NOTHING"));
		assertEquals(400, status(mvc, "?from=20/01/2027"));
		String body = mvc.perform(MockMvcRequestBuilders.get("/promotion/paginated?scope=DIVISION")).andReturn().getResponse()
				.getContentAsString();
		assertTrue(body.contains("\"code\":\"DIV\"") && body.contains("\"totalElements\":2"), body);
	}

	private static int status(MockMvc mvc, String query) throws Exception {
		return mvc.perform(MockMvcRequestBuilders.get("/promotion/paginated" + query)).andReturn().getResponse().getStatus();
	}

	// ─── Fixtures ────────────────────────────────────────────────

	private void everyLevel() {
		promotion("ALL", p -> { });
		promotion("SOLDE", p -> p.setClearanceCondition(PromotionClearance.CLEARANCE_ONLY));
		promotion("NOT-SOLDE", p -> p.setClearanceCondition(PromotionClearance.NOT_CLEARANCE));
		promotion("ROW", p -> { p.setScope(PromotionScope.ITEM); p.setItem(shirt); });
		promotion("ONLY-M", p -> { p.setScope(PromotionScope.ITEM); p.setItem(shirtSolde); });
		promotion("NAV", p -> { p.setScope(PromotionScope.ITEM); p.setNavItemNo("N1"); });
		promotion("GROUP", p -> { p.setScope(PromotionScope.ITEM_GROUP); p.getGroupItems().add(shirt); });
		promotion("GROUP-NAV", p -> { p.setScope(PromotionScope.ITEM_GROUP); p.getGroupNavItemNos().addAll(Arrays.asList("N1", "N2")); });
		promotion("FAM", p -> { p.setScope(PromotionScope.ITEM_FAMILY); p.setItemFamily(family); });
		promotion("SUB", p -> { p.setScope(PromotionScope.ITEM_SUBFAMILY); p.setItemSubFamily(subFamily); });
		promotion("SEC", p -> { p.setScope(PromotionScope.SECTION); p.setItemSection(section); });
		promotion("CAT", p -> { p.setScope(PromotionScope.CATEGORY); p.setItemCategory(category); });
		promotion("DIV", p -> targets(p, PromotionScope.DIVISION, "DIV"));
		promotion("FAMS", p -> targets(p, PromotionScope.ITEM_FAMILY, "FAM", "FAM2"));
		promotion("SUBS", p -> targets(p, PromotionScope.ITEM_SUBFAMILY, "SUB", "SUB2"));
		promotion("SECS", p -> targets(p, PromotionScope.SECTION, "SEC", "SEC2"));
		promotion("CATS", p -> targets(p, PromotionScope.CATEGORY, "CAT", "CAT2"));
		promotion("BENEFIT", p -> { p.setScope(PromotionScope.ITEM); p.setNavItemNo("N7"); p.setGetItem(shirt); });
		promotion("BENEFIT-NAV", p -> { p.setScope(PromotionScope.ITEM); p.setNavItemNo("N7"); p.setGetNavItemNo("N1"); });
		// never the shirt's
		promotion("CART", p -> p.setScope(PromotionScope.CART));
		promotion("OTHER-NAV", p -> { p.setScope(PromotionScope.ITEM); p.setNavItemNo("N2"); });
		promotion("OTHER-FAMS", p -> targets(p, PromotionScope.ITEM_FAMILY, "FAM2", "SUB"));
		promotion("OTHER-DIV", p -> targets(p, PromotionScope.DIVISION, "FAM"));
	}

	private void levels(Item i) {
		i.setNavItemNo("N1");
		i.setItemFamily(family);
		i.setItemSubFamily(subFamily);
		i.setSectionCode("SEC");
		i.setDivisionCode("DIV"); // its catégorie: its family's
	}

	private Item item(String code, Consumer<Item> values) {
		Item item = new Item();
		item.setItemCode(code);
		item.setName(code);
		item.setUnitPrice(50.0);
		values.accept(item);
		bed.session.persist(item);
		return item;
	}

	private void promotion(String code, Consumer<Promotion> values) {
		bed.tx(() -> {
			Promotion p = new Promotion();
			p.setCode(code);
			p.setName(code);
			p.setPromotionType(PromotionType.SIMPLE_DISCOUNT);
			p.setScope(PromotionScope.ALL_ITEMS);
			p.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
			p.setDiscountPercentage(10.0);
			p.setActive(true);
			values.accept(p);
			bed.session.persist(p);
			return null;
		});
	}

	private static void targets(Promotion p, PromotionScope level, String... codes) {
		p.setScope(level);
		p.setTargets(Arrays.stream(codes).map(code -> new PromotionTarget(level, code)).collect(Collectors.toSet()));
	}

	private static void dates(Promotion p, LocalDate from, LocalDate to) {
		p.setStartDate(from);
		p.setEndDate(to);
	}

	private String codes(Consumer<PromotionListFilter> values) {
		PromotionListFilter filter = new PromotionListFilter();
		values.accept(filter);
		return sorted(service.findAllPaginated(0, 50, filter).getContent().stream().map(Promotion::getCode)
				.collect(Collectors.joining(" ")));
	}

	private static String sorted(String codes) {
		return Arrays.stream(codes.split(" ")).sorted().collect(Collectors.joining(" "));
	}

	private static void inject(Object target, String fieldName, Object value) throws Exception {
		Field field = PromotionService.class.getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(target, value);
	}
}
