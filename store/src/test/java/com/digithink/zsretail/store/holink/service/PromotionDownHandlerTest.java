package com.digithink.zsretail.store.holink.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

import com.digithink.zsretail.core.link.dto.PromotionCopyDTO;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemCategory;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.ItemSection;
import com.digithink.zsretail.core.model.ItemSubFamily;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionClearance;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.model.enumeration.RecordOrigin;
import com.digithink.zsretail.core.repository.ItemCategoryRepository;
import com.digithink.zsretail.core.repository.ItemFamilyRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.ItemSectionRepository;
import com.digithink.zsretail.core.repository.ItemSubFamilyRepository;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.service.PromotionService;
import com.digithink.zsretail.core.service.PromotionTargetRule;
import com.digithink.zsretail.store.holink.dto.DownApplyResult;
import com.digithink.zsretail.store.holink.enumeration.DownRecordStatus;
import com.digithink.zsretail.store.holink.model.DownRecord;
import com.digithink.zsretail.store.holink.repository.DownRecordRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * Head office plan, task 3.3: the store side of the promotions. Mapping by codes for every scope (ITEM_GROUP and the
 * benefit item included) to this store's records; saved by code with origin HEAD_OFFICE, normalised, without the usage
 * lock; the same copy twice changes nothing; a code used by a local promotion is not saved; removal (unused deleted,
 * used deactivated, local left alone, targeted again updated); local promotions set inactive (Zein's correction).
 * Task 3.5: missing targets WAITING and retried until they apply, ITEM_GROUP information, the tracking rows. The
 * copies are built from head office promotions with other database ids and go through JSON. In-memory store tables.
 */
class PromotionDownHandlerTest {

	private final ObjectMapper wire = new ObjectMapper().registerModule(new JavaTimeModule())
			.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

	/** The store's tables. */
	private final Map<Long, Promotion> promotions = new LinkedHashMap<>();
	private final Map<String, Item> items = new HashMap<>();
	private final Map<String, ItemFamily> families = new HashMap<>();
	private final Map<String, ItemSubFamily> subFamilies = new HashMap<>();
	private final Map<String, ItemCategory> categories = new HashMap<>();
	private final Map<String, ItemSection> sections = new HashMap<>();
	private final Map<Long, Long> usages = new HashMap<>();
	private int saves;

	/** hol_down_record, by code, and its writes. */
	private final Map<String, DownRecord> tracking = new LinkedHashMap<>();
	private int trackingWrites;
	private long nextId;
	/** 3.1.0: the ERP item numbers the handler looked for in the store's items (the info line). */
	private final List<String> numbersChecked = new ArrayList<>();
	/** 3.10.0: how many codes each query of a group's items asked for. */
	private final List<Integer> codesRead = new ArrayList<>();

	private PromotionDownHandler handler;

	@BeforeEach
	void setUp() throws Exception {
		promotions.clear();
		items.clear();
		families.clear();
		subFamilies.clear();
		usages.clear();
		saves = 0;
		numbersChecked.clear();
		tracking.clear();
		trackingWrites = 0;
		nextId = 1;
		ItemFamily family = new ItemFamily();
		family.setId(7101L);
		family.setCode("F1");
		families.put("F1", family);
		ItemSubFamily subFamily = new ItemSubFamily();
		subFamily.setId(7201L);
		subFamily.setCode("SF1");
		subFamilies.put("SF1", subFamily);
		categories.clear();
		sections.clear();
		ItemCategory category = new ItemCategory();
		category.setId(7301L);
		category.setCode("VET");
		categories.put("VET", category);
		ItemSection section = new ItemSection();
		section.setId(7401L);
		section.setCode("MANCHE");
		sections.put("MANCHE", section);
		for (int i = 1; i <= 3; i++) {
			Item item = new Item();
			item.setId(7000L + i);
			item.setItemCode("I" + i);
			item.setName("Item " + i);
			items.put(item.getItemCode(), item);
		}
		PromotionService promotionService = new PromotionService();
		Field repository = PromotionService.class.getDeclaredField("promotionRepository");
		repository.setAccessible(true);
		repository.set(promotionService, promotionRepository());
		handler = new PromotionDownHandler(promotionService, promotionRepository(), itemRepository(),
				familyRepository(), subFamilyRepository(), categoryRepository(), sectionRepository(),
				new DownRecordLog(trackingRepository()),
				TransactionOperations.withoutTransaction());
	}

	// ─── Head office promotions (other ids) and their copies ──────

	private static Item hoItem(String code) {
		Item item = new Item();
		item.setId(90L + code.hashCode() % 7);
		item.setItemCode(code);
		return item;
	}

	private static Promotion hoPromotion(String code, PromotionScope scope) {
		Promotion p = new Promotion();
		p.setId(555L);
		p.setCode(code);
		p.setName("HO " + code);
		p.setDescription("from the head office");
		p.setPromotionType(PromotionType.SIMPLE_DISCOUNT);
		p.setScope(scope);
		p.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
		p.setDiscountPercentage(15.0);
		p.setStartDate(LocalDate.of(2026, 10, 1));
		p.setEndDate(LocalDate.of(2026, 10, 31));
		p.setDayOfWeek("MONDAY,FRIDAY");
		p.setTimeStart(LocalTime.of(10, 0));
		p.setTimeEnd(LocalTime.of(12, 30));
		p.setPriority(4);
		p.setRequiresCode(true);
		return p;
	}

	private JsonNode copy(Promotion headOffice) throws Exception {
		return wire.readTree(wire.writeValueAsString(PromotionCopyDTO.of(headOffice)));
	}

	private DownApplyResult apply(Promotion... headOffice) throws Exception {
		List<JsonNode> records = new ArrayList<>();
		for (Promotion p : headOffice) {
			records.add(copy(p));
		}
		return handler.apply(records, Collections.emptyList());
	}

	private DownApplyResult remove(String... codes) {
		return handler.apply(Collections.emptyList(), Arrays.asList(codes));
	}

	private DownRecord tracked(String code) {
		return tracking.get(code);
	}

	private void addItem(String code, long id) {
		Item item = new Item();
		item.setId(id);
		item.setItemCode(code);
		item.setName(code);
		items.put(code, item);
	}

	private Promotion stored(String code) {
		return promotions.values().stream().filter(p -> p.getCode().equals(code)).findFirst().orElse(null);
	}

	private Promotion local(String code, RecordOrigin origin, boolean active) {
		Promotion p = hoPromotion(code, PromotionScope.CART);
		p.setId(nextId++);
		p.setOrigin(origin);
		p.setActive(active);
		promotions.put(p.getId(), p);
		return p;
	}

	// ─── Tests ────────────────────────────────────────────────────

	@Test
	@DisplayName("Every scope: codes resolved to this store's records, every field copied, origin HEAD_OFFICE")
	void everyScope() throws Exception {
		Promotion item = hoPromotion("ITEM", PromotionScope.ITEM);
		item.setItem(hoItem("I1"));
		Promotion family = hoPromotion("FAM", PromotionScope.ITEM_FAMILY);
		ItemFamily hoFamily = new ItemFamily();
		hoFamily.setId(3L);
		hoFamily.setCode("F1");
		family.setItemFamily(hoFamily);
		Promotion subFamily = hoPromotion("SUB", PromotionScope.ITEM_SUBFAMILY);
		ItemSubFamily hoSub = new ItemSubFamily();
		hoSub.setId(4L);
		hoSub.setCode("SF1");
		subFamily.setItemSubFamily(hoSub);
		Promotion group = hoPromotion("GRP", PromotionScope.ITEM_GROUP);
		group.getGroupItems().add(hoItem("I1"));
		group.getGroupItems().add(hoItem("I2"));
		Promotion all = hoPromotion("ALL", PromotionScope.ALL_ITEMS);
		Promotion cart = hoPromotion("CART", PromotionScope.CART);
		cart.setMinimumAmount(100.0);
		cart.setActive(false);
		Promotion gift = hoPromotion("GIFT", PromotionScope.ITEM);
		gift.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		gift.setBenefitType(PromotionBenefitType.FREE_QUANTITY);
		gift.setMinimumQuantity(2);
		gift.setFreeQuantity(1);
		gift.setItem(hoItem("I1"));
		gift.setGetItem(hoItem("I3"));

		DownApplyResult result = apply(item, family, subFamily, group, all, cart, gift);
		assertEquals(7, result.getApplied(), String.valueOf(result));
		assertEquals(0, result.getProblems());

		for (Promotion p : promotions.values()) {
			assertEquals(RecordOrigin.HEAD_OFFICE, p.getOrigin(), p.getCode());
			assertEquals("from the head office", p.getDescription());
			assertEquals(LocalDate.of(2026, 10, 1), p.getStartDate());
			assertEquals(LocalTime.of(12, 30), p.getTimeEnd());
			assertEquals("MONDAY,FRIDAY", p.getDayOfWeek());
			assertEquals(4, p.getPriority());
			assertTrue(p.getRequiresCode());
			assertEquals(PromotionService.HEAD_OFFICE_USER, p.getCreatedBy());
		}
		assertSame(items.get("I1"), stored("ITEM").getItem(), "the store's item, id 7001");
		assertSame(families.get("F1"), stored("FAM").getItemFamily());
		assertSame(subFamilies.get("SF1"), stored("SUB").getItemSubFamily());
		assertEquals(Arrays.asList(7001L, 7002L), stored("GRP").getGroupItems().stream().map(Item::getId).sorted()
				.collect(Collectors.toList()));
		assertNull(stored("ALL").getItem());
		assertFalse(stored("CART").getActive());
		assertEquals(100.0, stored("CART").getMinimumAmount());
		assertSame(items.get("I3"), stored("GIFT").getGetItem());
		assertEquals(PromotionBenefitType.FREE_QUANTITY, stored("GIFT").getBenefitType());
		assertEquals(PromotionCopyDTO.of(gift), PromotionCopyDTO.of(stored("GIFT")), "same promotion, by codes");
	}

	// ─── 3.6.0, conventions step 6, D4: promotions reserved to a convention ─────

	/** The store's conventions by code (origin as given), for the handler's link by code. */
	private final Map<String, com.digithink.zsretail.core.convention.model.Convention> conventionRows = new HashMap<>();

	private void convention(String code, long id, RecordOrigin origin) {
		com.digithink.zsretail.core.convention.model.Convention c = new com.digithink.zsretail.core.convention.model.Convention();
		c.setId(id);
		c.setCode(code);
		c.setOrigin(origin);
		conventionRows.put(code, c);
	}

	private void withConventions() {
		handler.setConventions((com.digithink.zsretail.core.convention.repository.ConventionRepository) java.lang.reflect.Proxy
				.newProxyInstance(getClass().getClassLoader(),
						new Class<?>[] { com.digithink.zsretail.core.convention.repository.ConventionRepository.class },
						(proxy, method, args) -> {
							switch (method.getName()) {
								case "findByCode":
									return java.util.Optional.ofNullable(conventionRows.get(args[0]));
								case "findById":
									return conventionRows.values().stream().filter(c -> c.getId().equals(args[0])).findFirst();
								default:
									throw new UnsupportedOperationException(method.getName());
							}
						}));
	}

	/** A head office promotion reserved to its convention: its copy carries the code, never an id. */
	private static Promotion reserved(String code, String conventionCode) {
		Promotion p = hoPromotion(code, PromotionScope.ALL_ITEMS);
		p.setConventionId(900L); // the head office's id: never travels
		p.setConventionCode(conventionCode);
		return p;
	}

	@Test
	@DisplayName("3.10.0, B5: a copy for loyalty members stored with its two fields, the level keys intact (none checked: a"
			+ " level not here yet waits for nothing); twice, nothing written; other levels, then everybody; removed when the"
			+ " store no longer uses them")
	void forMembers() throws Exception {
		String levels = "0f3c1f7e-8f4e-4a53-9a39-52f3e8f0a111,7b1d7a1c-2c55-4a0e-8f55-0c6a2f9be222";
		Promotion gold = hoPromotion("GOLD", PromotionScope.ALL_ITEMS);
		gold.setMemberOnly(true);
		gold.setMemberLevelKeys(levels);
		assertEquals(1, apply(gold).getApplied());
		assertEquals(Boolean.TRUE, stored("GOLD").getMemberOnly());
		assertEquals(levels, stored("GOLD").getMemberLevelKeys());
		assertEquals(RecordOrigin.HEAD_OFFICE, stored("GOLD").getOrigin());
		assertEquals(1, apply(gold).getUnchanged());

		gold.setMemberLevelKeys(null);
		usages.put(stored("GOLD").getId(), 3L); // used here: the head office's change is applied all the same
		assertEquals(1, apply(gold).getApplied());
		assertEquals(Boolean.TRUE, stored("GOLD").getMemberOnly());
		assertNull(stored("GOLD").getMemberLevelKeys());

		remove("GOLD");
		assertFalse(stored("GOLD").getActive(), "used: kept, inactive");
		assertEquals(Boolean.TRUE, stored("GOLD").getMemberOnly(), "never for everybody");
		assertEquals(1, apply(gold).getApplied());
		assertTrue(stored("GOLD").getActive(), "sent again: active");

		gold.setMemberOnly(null);
		assertFalse(copy(gold).has("memberOnly"), "for everybody: the JSON of before");
		assertEquals(1, apply(gold).getApplied());
		assertNull(stored("GOLD").getMemberOnly());
	}

	@Test
	@DisplayName("3.10.0 (ZEN): several targets, stored by their codes (one not in this store yet waits for nothing); twice,"
			+ " nothing written; another list, one target, then none; a division and the soldé condition the same way")
	void severalTargets() throws Exception {
		Promotion families = hoPromotion("FAM", PromotionScope.ITEM_FAMILY);
		families.setTargets(PromotionTargetRule.targets(PromotionScope.ITEM_FAMILY, Arrays.asList("VET-M", "NOT-HERE")));
		assertEquals(1, apply(families).getApplied());
		assertEquals(families.getTargets(), stored("FAM").getTargets());
		assertNull(stored("FAM").getItemFamily());
		assertEquals(DownRecordStatus.APPLIED, tracked("FAM").getStatus());
		assertEquals(1, apply(families).getUnchanged());

		families.setTargets(PromotionTargetRule.targets(PromotionScope.ITEM_FAMILY, Arrays.asList("VET-M", "CHA-M")));
		usages.put(stored("FAM").getId(), 3L); // used here: the head office's change is applied all the same
		assertEquals(1, apply(families).getApplied());
		assertEquals(families.getTargets(), stored("FAM").getTargets());

		families.setScope(PromotionScope.ALL_ITEMS);
		families.setTargets(null);
		assertFalse(copy(families).has("targetCodes"), "the JSON of before");
		assertEquals(1, apply(families).getApplied());
		assertTrue(stored("FAM").getTargets().isEmpty());

		Promotion division = hoPromotion("DIV", PromotionScope.DIVISION);
		division.setTargets(PromotionTargetRule.targets(PromotionScope.DIVISION, Arrays.asList("HOMME")));
		division.setClearanceCondition(PromotionClearance.NOT_CLEARANCE);
		assertEquals(1, apply(division).getApplied());
		assertEquals(division.getTargets(), stored("DIV").getTargets());
		assertEquals(PromotionClearance.NOT_CLEARANCE, stored("DIV").getClearanceCondition());
		assertEquals(1, apply(division).getUnchanged());
		division.setClearanceCondition(PromotionClearance.ALL);
		assertFalse(copy(division).has("clearanceCondition"));
		assertEquals(1, apply(division).getApplied());
		assertNull(stored("DIV").getClearanceCondition());
	}

	@Test
	@DisplayName("3.11.0 (ZEN): the extra percentage and its days stored as they come; twice, nothing written; changed on a used"
			+ " promotion; removed at the head office: removed here; a copy of before compares equal")
	void extraPercentage() throws Exception {
		Promotion p = hoPromotion("SOLDES", PromotionScope.ALL_ITEMS);
		assertFalse(copy(p).toString().toLowerCase().contains("extra"), "without one: the JSON of before");
		assertEquals(1, apply(p).getApplied());
		p.setExtraDiscountPercentage(20.0);
		p.setExtraStartDate(LocalDate.of(2026, 10, 25));
		p.setExtraEndDate(LocalDate.of(2026, 10, 31));
		assertEquals(1, apply(p).getApplied());
		assertEquals(20.0, stored("SOLDES").getExtraDiscountPercentage());
		assertEquals(LocalDate.of(2026, 10, 25), stored("SOLDES").getExtraStartDate());
		assertEquals(LocalDate.of(2026, 10, 31), stored("SOLDES").getExtraEndDate());
		assertEquals(1, apply(p).getUnchanged());

		usages.put(stored("SOLDES").getId(), 3L); // used here: the head office's change is applied all the same
		p.setExtraDiscountPercentage(30.0);
		p.setExtraEndDate(null);
		assertEquals(1, apply(p).getApplied());
		assertEquals(30.0, stored("SOLDES").getExtraDiscountPercentage());
		assertNull(stored("SOLDES").getExtraEndDate());

		p.setExtraDiscountPercentage(null);
		p.setExtraStartDate(null);
		assertEquals(1, apply(p).getApplied());
		assertNull(stored("SOLDES").getExtraDiscountPercentage());
		assertNull(stored("SOLDES").getExtraStartDate());
		assertEquals(1, apply(p).getUnchanged(), "a copy of before");
	}

	@Test
	@DisplayName("3.12.0, topic 3: a progressive promotion stored with its steps and what follows the last piece, as they"
			+ " come; twice, nothing written; another promotion's copy: the JSON of before, no steps stored")
	void progressive() throws Exception {
		Promotion p = hoPromotion("PROG", PromotionScope.ALL_ITEMS);
		assertFalse(copy(p).toString().contains("progressive"), "any other promotion: the JSON of before");
		p.setPromotionType(com.digithink.zsretail.core.model.enumeration.PromotionType.QUANTITY_PROMOTION);
		p.setBenefitType(com.digithink.zsretail.core.model.enumeration.PromotionBenefitType.PROGRESSIVE_DISCOUNT);
		p.setDiscountPercentage(null);
		p.setMinimumQuantity(2);
		p.setProgressiveSteps("2:10;3:30;4:40");
		p.setProgressiveAfterLast(com.digithink.zsretail.core.model.enumeration.PromotionAfterLast.KEEP_LAST);
		assertEquals(1, apply(p).getApplied());
		Promotion here = stored("PROG");
		assertEquals(com.digithink.zsretail.core.model.enumeration.PromotionBenefitType.PROGRESSIVE_DISCOUNT, here.getBenefitType());
		assertEquals("2:10;3:30;4:40", here.getProgressiveSteps());
		assertEquals(com.digithink.zsretail.core.model.enumeration.PromotionAfterLast.KEEP_LAST, here.getProgressiveAfterLast());
		assertEquals(2, here.getMinimumQuantity());
		assertEquals(1, apply(p).getUnchanged());
		p.setProgressiveSteps("2:10;3:30;4:45");
		assertEquals(1, apply(p).getApplied());
		assertEquals("2:10;3:30;4:45", stored("PROG").getProgressiveSteps());
	}

	@Test
	@DisplayName("3.12.0, the linked offers: stored with its parts and its gift's label as they come, by their codes (an article not in"
			+ " this store yet does not hold it back); twice, nothing written; a part more: written; another promotion's copy has neither")
	void linkedOffer() throws Exception {
		Promotion p = hoPromotion("LIE", PromotionScope.LINKED);
		assertFalse(copy(hoPromotion("AUTRE", PromotionScope.ALL_ITEMS)).toString().contains("parts"), "the JSON of before");
		p.setPromotionType(com.digithink.zsretail.core.model.enumeration.PromotionType.LINKED_OFFER);
		p.setBenefitType(com.digithink.zsretail.core.model.enumeration.PromotionBenefitType.FREE_QUANTITY);
		p.setDiscountPercentage(null);
		p.setFreeQuantity(1);
		p.setMinimumQuantity(2);
		p.setGiftLabel("un article offert");
		p.setParts(new java.util.HashSet<>(java.util.Arrays.asList(
				new com.digithink.zsretail.core.model.PromotionPart(com.digithink.zsretail.core.model.enumeration.PromotionPartRole.BUY, com.digithink.zsretail.core.model.enumeration.PromotionPartLevel.ITEM_FAMILY, "FA"),
				new com.digithink.zsretail.core.model.PromotionPart(com.digithink.zsretail.core.model.enumeration.PromotionPartRole.GIFT, com.digithink.zsretail.core.model.enumeration.PromotionPartLevel.ITEM, "PAS-ICI"))));
		assertEquals(1, apply(p).getApplied());
		Promotion here = stored("LIE");
		assertTrue(Promotion.isLinked(here));
		assertEquals(PromotionScope.LINKED, here.getScope());
		assertEquals(p.getParts(), here.getParts());
		assertEquals("un article offert", here.getGiftLabel());
		assertEquals(2, here.getMinimumQuantity());
		assertEquals(1, apply(p).getUnchanged());
		p.getParts().add(new com.digithink.zsretail.core.model.PromotionPart(com.digithink.zsretail.core.model.enumeration.PromotionPartRole.GIFT, com.digithink.zsretail.core.model.enumeration.PromotionPartLevel.SECTION, "S1"));
		assertEquals(1, apply(p).getApplied());
		assertEquals(3, stored("LIE").getParts().size());
		p.setGiftLabel(null);
		assertEquals(1, apply(p).getApplied());
		assertNull(stored("LIE").getGiftLabel());
	}

	@Test
	@DisplayName("D4: a reserved copy is linked by code to the head office's convention at this store; the same copy twice"
			+ " changes nothing; a public copy carries no convention, stored for everybody as before")
	void reservedLinkedByCode() throws Exception {
		withConventions();
		convention("MIN-SANTE", 41L, RecordOrigin.HEAD_OFFICE);
		JsonNode wireCopy = copy(reserved("RES", "MIN-SANTE"));
		assertEquals("MIN-SANTE", wireCopy.get("conventionCode").asText());
		assertFalse(wireCopy.has("conventionId"), "never an id");
		assertEquals(1, apply(reserved("RES", "MIN-SANTE")).getApplied());
		assertEquals(41L, stored("RES").getConventionId(), "the store's own id of the convention");
		assertEquals(DownRecordStatus.APPLIED, tracked("RES").getStatus());
		assertEquals(1, apply(reserved("RES", "MIN-SANTE")).getUnchanged(), "the same copy twice: nothing written");

		Promotion everybody = hoPromotion("PUB", PromotionScope.ALL_ITEMS);
		assertFalse(copy(everybody).has("conventionCode"), "a public copy: the JSON of before");
		assertEquals(1, apply(everybody).getApplied());
		assertNull(stored("PUB").getConventionId());
	}

	@Test
	@DisplayName("D4: its convention not at the store yet: WAITING, never saved as public (a row the store has stops"
			+ " applying); applied by the retry once the convention came")
	void reservedWaitsForItsConvention() throws Exception {
		withConventions();
		apply(hoPromotion("RES", PromotionScope.ALL_ITEMS)); // public before: the store has it, active
		DownApplyResult result = apply(reserved("RES", "NEW-CONV"));
		assertEquals(1, result.getWaiting());
		assertEquals(0, result.getApplied());
		assertEquals("not in this store: convention NEW-CONV", tracked("RES").getReason());
		assertNull(stored("RES").getConventionId(), "the old row kept as it was...");
		assertFalse(stored("RES").getActive(), "...but inactive: it never gives the reserved benefit to everybody");
		handler.retry(); // end of the pull's cycle

		convention("NEW-CONV", 42L, RecordOrigin.HEAD_OFFICE);
		assertEquals(1, handler.retry().getApplied());
		assertEquals(42L, stored("RES").getConventionId());
		assertTrue(stored("RES").getActive());
	}

	@Test
	@DisplayName("D4: a local convention of that code is not the head office's: WAITING, never linked to it")
	void localConventionNotLinked() throws Exception {
		withConventions();
		convention("MIN-SANTE", 43L, RecordOrigin.LOCAL);
		assertEquals(1, apply(reserved("RES", "MIN-SANTE")).getWaiting());
		assertNull(stored("RES"));
	}

	@Test
	@DisplayName("D4: without the conventions (a handler built without them): a reserved copy waits, never applied as public")
	void withoutTheConventionsWaits() throws Exception {
		assertEquals(1, apply(reserved("RES", "MIN-SANTE")).getWaiting());
		assertNull(stored("RES"));
	}

	@Test
	@DisplayName("D4: made public at the head office (its copy without a convention): the store follows, for everybody")
	void madePublicAtTheHeadOffice() throws Exception {
		withConventions();
		convention("MIN-SANTE", 41L, RecordOrigin.HEAD_OFFICE);
		apply(reserved("RES", "MIN-SANTE"));
		assertEquals(41L, stored("RES").getConventionId());
		assertEquals(1, apply(hoPromotion("RES", PromotionScope.ALL_ITEMS)).getApplied());
		assertNull(stored("RES").getConventionId());
	}

	@Test
	@DisplayName("The same copy twice changes nothing: no save; a changed copy updates the same row")
	void sameCopyTwice() throws Exception {
		Promotion group = hoPromotion("GRP", PromotionScope.ITEM_GROUP);
		group.getGroupItems().add(hoItem("I2"));
		group.getGroupItems().add(hoItem("I1"));
		apply(group);
		Promotion first = stored("GRP");
		int savesBefore = saves;

		DownApplyResult again = apply(group);
		assertEquals(1, again.getUnchanged());
		assertEquals(0, again.getApplied());
		assertEquals(savesBefore, saves, "nothing written");

		group.setName("Renamed at the head office");
		assertEquals(1, apply(group).getApplied());
		assertEquals(1, promotions.size());
		assertEquals(first.getId(), stored("GRP").getId(), "saved by code: same row");
		assertEquals("Renamed at the head office", stored("GRP").getName());
	}

	@Test
	@DisplayName("Normalisation of PromotionService.save kept; the usage lock skipped (the head office decides)")
	void normalisedNotLocked() throws Exception {
		Promotion p = hoPromotion("P1", PromotionScope.ALL_ITEMS);
		p.setItem(hoItem("I1")); // a stray target on an ALL_ITEMS promotion
		p.setGetItem(hoItem("I3")); // a benefit item on a simple discount
		apply(p);
		assertNull(stored("P1").getItem());
		assertNull(stored("P1").getGetItem());

		usages.put(stored("P1").getId(), 4L);
		p.setDiscountPercentage(40.0);
		assertEquals(1, apply(p).getApplied());
		assertEquals(40.0, stored("P1").getDiscountPercentage());
	}

	@Test
	@DisplayName("3.13.1: a code over 20 characters from the headoffice is applied, new and changed: never refused for its length")
	void longCode() throws Exception {
		Promotion p = hoPromotion("Action Outwear & Footwear 50%", PromotionScope.ALL_ITEMS);
		assertEquals(1, apply(p).getApplied());
		p.setDiscountPercentage(40.0);
		assertEquals(1, apply(p).getApplied());
		assertEquals(40.0, stored("Action Outwear & Footwear 50%").getDiscountPercentage());
	}

	@Test
	@DisplayName("Code used by a local promotion: not saved, reported as an error; the local promotion untouched")
	void codeClash() throws Exception {
		Promotion mine = local("SALE", null, true);
		mine.setName("Mine");
		DownApplyResult result = apply(hoPromotion("SALE", PromotionScope.CART));
		assertEquals(1, result.getErrors());
		assertEquals("SALE: " + PromotionDownHandler.CODE_CLASH, result.getFirstProblem());
		assertEquals("Mine", stored("SALE").getName());
		assertNull(stored("SALE").getOrigin());
		assertEquals(1, promotions.size());
	}

	@Test
	@DisplayName("Removal: unused deleted, used deactivated and kept, local or unknown left alone; targeted again: updated")
	void removal() throws Exception {
		apply(hoPromotion("UNUSED", PromotionScope.CART), hoPromotion("USED", PromotionScope.CART));
		usages.put(stored("USED").getId(), 2L);
		local("MINE", RecordOrigin.LOCAL, true);
		Long usedId = stored("USED").getId();

		DownApplyResult result = remove("UNUSED", "USED", "MINE", "NEVER_HAD");
		assertEquals(2, result.getRemoved());
		assertNull(stored("UNUSED"));
		assertFalse(stored("USED").getActive());
		assertEquals(RecordOrigin.HEAD_OFFICE, stored("USED").getOrigin());
		assertTrue(stored("MINE").getActive());

		assertEquals(1, remove("USED").getUnchanged(), "already inactive");

		Promotion back = hoPromotion("USED", PromotionScope.CART);
		back.setName("Back");
		assertEquals(1, apply(back).getApplied());
		assertEquals(usedId, stored("USED").getId());
		assertTrue(stored("USED").getActive());
		assertEquals("Back", stored("USED").getName());
	}

	@Test
	@DisplayName("Task 3.5: an item not in the store: WAITING with the reason, retried at every cycle, applies by itself once the item exists")
	void missingItemWaitingThenApplied() throws Exception {
		Promotion missing = hoPromotion("MISS", PromotionScope.ITEM);
		missing.setItem(hoItem("I9"));
		DownApplyResult result = apply(missing);
		assertEquals(1, result.getWaiting());
		assertEquals("MISS: not in this store: item I9", result.getFirstProblem());
		assertNull(stored("MISS"), "not applied");
		DownRecord row = tracked("MISS");
		assertEquals(DownRecordStatus.WAITING, row.getStatus());
		assertEquals("not in this store: item I9", row.getReason());
		assertEquals("HO MISS", row.getRecordName());
		handler.retry(); // end of the pull's cycle: the record it just tried is not retried

		int rowWrites = trackingWrites;
		DownApplyResult retry = handler.retry();
		assertEquals(1, retry.getWaiting(), "still waiting");
		assertEquals(rowWrites, trackingWrites, "a retry that changes nothing writes nothing");
		assertNull(stored("MISS"));

		addItem("I9", 7009L);
		retry = handler.retry();
		assertEquals(1, retry.getApplied());
		assertEquals(7009L, stored("MISS").getItem().getId());
		assertEquals(DownRecordStatus.APPLIED, tracked("MISS").getStatus());
		assertNull(tracked("MISS").getReason());
		assertEquals(0, handler.retry().getApplied(), "an applied record is not retried");
	}

	@Test
	@DisplayName("3.1.0 (ZEN): catégorie and section travel by code, resolved to this store's copied rows")
	void categoryAndSection() throws Exception {
		Promotion category = hoPromotion("CAT", PromotionScope.CATEGORY);
		category.setItemCategory(hoCategory("VET"));
		Promotion section = hoPromotion("SEC", PromotionScope.SECTION);
		section.setItemSection(hoSection("MANCHE"));
		JsonNode wireCopy = copy(category);
		assertEquals("VET", wireCopy.get("itemCategoryCode").asText());
		assertFalse(wireCopy.toString().contains("\"id\""), "no database id");

		DownApplyResult result = apply(category, section);
		assertEquals(2, result.getApplied(), String.valueOf(result));
		assertSame(categories.get("VET"), stored("CAT").getItemCategory(), "the store's catégorie, id 7301");
		assertSame(sections.get("MANCHE"), stored("SEC").getItemSection());
		assertNull(stored("CAT").getItemSection());
		assertEquals(PromotionCopyDTO.of(category), PromotionCopyDTO.of(stored("CAT")), "same promotion, by codes");
		assertEquals(PromotionCopyDTO.of(section), PromotionCopyDTO.of(stored("SEC")));
	}

	@Test
	@DisplayName("3.1.0 (ZEN): a catégorie or section missing: WAITING, an existing copy becomes inactive, applies once the row exists")
	void missingCategoryAndSection() throws Exception {
		Promotion category = hoPromotion("CAT", PromotionScope.CATEGORY);
		category.setItemCategory(hoCategory("VET"));
		apply(category);
		assertTrue(stored("CAT").getActive());

		category.setItemCategory(hoCategory("MEUBLES")); // the head office now targets a catégorie not here yet
		Promotion section = hoPromotion("SEC", PromotionScope.SECTION);
		section.setItemSection(hoSection("COL"));
		DownApplyResult result = apply(category, section);
		assertEquals(2, result.getWaiting(), String.valueOf(result));
		assertEquals("not in this store: catégorie MEUBLES", tracked("CAT").getReason());
		assertEquals("not in this store: section COL", tracked("SEC").getReason());
		assertFalse(stored("CAT").getActive(), "the copy it had is deactivated");
		assertSame(categories.get("VET"), stored("CAT").getItemCategory(), "its target unchanged");
		assertNull(stored("SEC"));
		handler.retry(); // end of the pull's cycle

		ItemCategory meubles = new ItemCategory();
		meubles.setId(7302L);
		meubles.setCode("MEUBLES");
		categories.put("MEUBLES", meubles);
		ItemSection col = new ItemSection();
		col.setId(7402L);
		col.setCode("COL");
		sections.put("COL", col);
		DownApplyResult retry = handler.retry();
		assertEquals(2, retry.getApplied(), String.valueOf(retry));
		assertSame(meubles, stored("CAT").getItemCategory());
		assertTrue(stored("CAT").getActive());
		assertSame(col, stored("SEC").getItemSection());
	}

	private static ItemCategory hoCategory(String code) {
		ItemCategory category = new ItemCategory();
		category.setId(31L);
		category.setCode(code);
		return category;
	}

	private static ItemSection hoSection(String code) {
		ItemSection section = new ItemSection();
		section.setId(41L);
		section.setCode(code);
		return section;
	}

	@Test
	@DisplayName("Task 3.5: family, sub-family and benefit item missing are WAITING too; a promotion the store has becomes inactive")
	void otherTargetsAndExisting() throws Exception {
		Promotion family = hoPromotion("FAM", PromotionScope.ITEM_FAMILY);
		ItemFamily f9 = new ItemFamily();
		f9.setCode("F9");
		family.setItemFamily(f9);
		Promotion sub = hoPromotion("SUB", PromotionScope.ITEM_SUBFAMILY);
		ItemSubFamily s9 = new ItemSubFamily();
		s9.setCode("SF9");
		sub.setItemSubFamily(s9);
		Promotion gift = hoPromotion("GIFT", PromotionScope.ITEM);
		gift.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		gift.setMinimumQuantity(2);
		gift.setItem(hoItem("I1"));
		gift.setGetItem(hoItem("I7"));
		assertEquals(3, apply(family, sub, gift).getWaiting());
		assertEquals("not in this store: family F9", tracked("FAM").getReason());
		assertEquals("not in this store: sub-family SF9", tracked("SUB").getReason());
		assertEquals("not in this store: benefit item I7", tracked("GIFT").getReason());

		Promotion item = hoPromotion("P1", PromotionScope.ITEM);
		item.setItem(hoItem("I1"));
		apply(item);
		assertTrue(stored("P1").getActive());
		item.setItem(hoItem("I9")); // the head office now targets an item this store does not have
		assertEquals(1, apply(item).getWaiting());
		assertFalse(stored("P1").getActive(), "not applied: inactive until its item is here");
		assertEquals(7001L, stored("P1").getItem().getId(), "the rest unchanged");
		int writes = saves;
		apply(item);
		assertEquals(writes, saves, "the same answer again writes nothing");
		handler.retry(); // end of the cycle
		addItem("I9", 7009L);
		handler.retry();
		assertTrue(stored("P1").getActive());
		assertEquals(7009L, stored("P1").getItem().getId());
	}

	@Test
	@DisplayName("Task 3.5: ITEM_GROUP saved with the items the store has, the missing codes as information; none present: WAITING")
	void groupItems() throws Exception {
		Promotion none = hoPromotion("NONE", PromotionScope.ITEM_GROUP);
		none.getGroupItems().add(hoItem("I8"));
		none.getGroupItems().add(hoItem("I9"));
		Promotion some = hoPromotion("SOME", PromotionScope.ITEM_GROUP);
		some.getGroupItems().add(hoItem("I1"));
		some.getGroupItems().add(hoItem("I9"));
		DownApplyResult result = apply(none, some);
		assertEquals(1, result.getWaiting());
		assertEquals(1, result.getApplied());
		assertNull(stored("NONE"));
		assertEquals("not in this store: group items I8, I9", tracked("NONE").getReason());
		assertEquals(Collections.singletonList(7001L), stored("SOME").getGroupItems().stream().map(Item::getId)
				.collect(Collectors.toList()));
		assertEquals(DownRecordStatus.APPLIED, tracked("SOME").getStatus());
		assertEquals("group items not in this store: I9", tracked("SOME").getInfo());
	}

	@Test
	@DisplayName("3.10.0 (ZEN): the items of a large group read 200 a query, whatever the letter case of the codes")
	void largeGroup() throws Exception {
		Promotion group = hoPromotion("ROWS", PromotionScope.ITEM_GROUP);
		for (int i = 0; i < 450; i++) {
			addItem("B" + i, 10000L + i);
			Item item = hoItem(i == 5 ? "b5" : "B" + i);
			item.setId(20000L + i);
			group.getGroupItems().add(item);
		}
		assertEquals(1, apply(group).getApplied());
		assertEquals(Arrays.asList(200, 200, 50), codesRead);
		assertEquals(450, stored("ROWS").getGroupItems().size());
		assertNull(tracked("ROWS").getInfo());
	}

	@Test
	@DisplayName("3.1.0 (ZEN): ERP item number targets travel as they are, never WAITING, a number not here only logged")
	void navTargets() throws Exception {
		items.get("I1").setNavItemNo("N1");
		Promotion item = hoPromotion("NAV", PromotionScope.ITEM);
		item.setNavItemNo("N1");
		Promotion navs = hoPromotion("NAVS", PromotionScope.ITEM_GROUP);
		navs.getGroupNavItemNos().addAll(Arrays.asList("N2", "N1"));
		Promotion mixed = hoPromotion("MIXED", PromotionScope.ITEM_GROUP);
		mixed.getGroupItems().add(hoItem("I9")); // no such item here
		mixed.getGroupNavItemNos().add("N3"); // no item carries it here yet

		DownApplyResult result = apply(item, navs, mixed);
		assertEquals(3, result.getApplied(), String.valueOf(result));
		assertEquals(0, result.getWaiting());
		assertEquals("N1", stored("NAV").getNavItemNo());
		assertNull(stored("NAV").getItem());
		assertEquals(new HashSet<>(Arrays.asList("N1", "N2")), stored("NAVS").getGroupNavItemNos());
		assertTrue(stored("NAVS").getGroupItems().isEmpty());
		assertEquals(Collections.singleton("N3"), stored("MIXED").getGroupNavItemNos());
		assertTrue(stored("MIXED").getGroupItems().isEmpty());
		assertEquals(DownRecordStatus.APPLIED, tracked("MIXED").getStatus());
		assertEquals("group items not in this store: I9", tracked("MIXED").getInfo());
		assertEquals(Arrays.asList("N1", "N1", "N2", "N3"), numbersChecked.stream().sorted().collect(Collectors.toList()),
				"each number looked for once per promotion written (the info line for N2 and N3)");
		for (Promotion p : Arrays.asList(item, navs)) {
			assertEquals(PromotionCopyDTO.of(p), PromotionCopyDTO.of(stored(p.getCode())), "same promotion, by codes");
		}
		assertEquals(Arrays.asList("N1", "N2"), PromotionCopyDTO.of(navs).getGroupNavItemNos(), "sorted");

		int savesBefore = saves;
		numbersChecked.clear();
		DownApplyResult again = apply(item, navs, mixed);
		assertEquals(3, again.getUnchanged());
		assertEquals(savesBefore, saves, "nothing written");
		assertTrue(numbersChecked.isEmpty(), "nothing logged for a copy unchanged");
	}

	@Test
	@DisplayName("3.1.0: a copy of before (without the ERP item number fields) compares equal: nothing rewritten")
	void copyOfBeforeEqual() throws Exception {
		Promotion item = hoPromotion("ITEM", PromotionScope.ITEM);
		item.setItem(hoItem("I1"));
		Promotion group = hoPromotion("GRP", PromotionScope.ITEM_GROUP);
		group.getGroupItems().add(hoItem("I1"));
		group.getGroupItems().add(hoItem("I2"));
		apply(item, group);
		int savesBefore = saves;

		List<JsonNode> before = new ArrayList<>();
		for (Promotion p : Arrays.asList(item, group)) {
			ObjectNode old = (ObjectNode) copy(p);
			old.remove(Arrays.asList("navItemNo", "getNavItemNo", "groupNavItemNos"));
			before.add(old);
		}
		DownApplyResult result = handler.apply(before, Collections.emptyList());
		assertEquals(2, result.getUnchanged(), String.valueOf(result));
		assertEquals(savesBefore, saves, "no promotion written");
		assertTrue(numbersChecked.isEmpty());
		// The tracking row keeps the copy's text as received (another text: the row's payload is rewritten, its status
		// stays APPLIED), as for any copy whose text changes
		assertEquals(DownRecordStatus.APPLIED, tracked("GRP").getStatus());
		assertFalse(tracked("GRP").getPayload().contains("groupNavItemNos"));
	}

	@Test
	@DisplayName("Task 3.5: a code clash is ERROR, retried; once the local promotion is gone, the head office one applies")
	void clashRetried() throws Exception {
		Promotion mine = local("SALE", null, true);
		apply(hoPromotion("SALE", PromotionScope.CART));
		assertEquals(DownRecordStatus.ERROR, tracked("SALE").getStatus());
		assertEquals(PromotionDownHandler.CODE_CLASH, tracked("SALE").getReason());
		handler.retry(); // end of the cycle
		assertEquals(1, handler.retry().getErrors());
		promotions.remove(mine.getId());
		assertEquals(1, handler.retry().getApplied());
		assertEquals(RecordOrigin.HEAD_OFFICE, stored("SALE").getOrigin());
		assertEquals(DownRecordStatus.APPLIED, tracked("SALE").getStatus());
	}

	@Test
	@DisplayName("Task 3.5: the same answer twice writes no tracking row; a removal deletes the row; this cycle's records are not retried")
	void trackingRows() throws Exception {
		Promotion p = hoPromotion("P1", PromotionScope.CART);
		Promotion w = hoPromotion("W1", PromotionScope.ITEM);
		w.setItem(hoItem("I9"));
		apply(p, w);
		int writes = trackingWrites;
		apply(p, w);
		assertEquals(writes, trackingWrites, "same answer: no write");
		assertEquals(0, handler.retry().getWaiting(), "W1 was just tried by this cycle's pull");
		assertEquals(1, handler.retry().getWaiting(), "next cycle: retried");

		remove("P1", "W1");
		assertNull(tracked("P1"));
		assertNull(tracked("W1"));
		assertTrue(tracking.isEmpty());
	}

	@Test
	@DisplayName("Local promotions set inactive (kept, origin unchanged); head office ones untouched; the next time none")
	void deactivateLocal() {
		local("L-NULL", null, true);
		local("L-LOCAL", RecordOrigin.LOCAL, true);
		local("L-OFF", null, false);
		local("H-ON", RecordOrigin.HEAD_OFFICE, true);
		assertEquals(2, handler.deactivateLocal());
		assertFalse(stored("L-NULL").getActive());
		assertNull(stored("L-NULL").getOrigin());
		assertFalse(stored("L-LOCAL").getActive());
		assertEquals(RecordOrigin.LOCAL, stored("L-LOCAL").getOrigin());
		assertTrue(stored("H-ON").getActive());
		assertEquals(4, promotions.size());
		assertEquals(0, handler.deactivateLocal());
	}

	@Test
	@DisplayName("An unreadable record or one without a code is an error; the next records are applied")
	void unreadable() throws Exception {
		List<JsonNode> records = Arrays.asList(wire.readTree("{\"code\":\"BAD\",\"startDate\":\"not a date\"}"),
				wire.readTree("{\"name\":\"no code\"}"), copy(hoPromotion("OK", PromotionScope.CART)));
		DownApplyResult result = handler.apply(records, Collections.emptyList());
		assertEquals(2, result.getErrors());
		assertTrue(result.getFirstProblem().startsWith("BAD: unreadable record"), result.getFirstProblem());
		assertEquals(1, result.getApplied());
	}

	// ─── Stubs ────────────────────────────────────────────────────

	private PromotionRepository promotionRepository() {
		return proxy(PromotionRepository.class, (method, args) -> {
			switch (method) {
				case "findByCode":
					return Optional.ofNullable(stored((String) args[0]));
				case "save":
					Promotion saved = (Promotion) args[0];
					if (saved.getId() == null) {
						saved.setId(nextId++);
					}
					promotions.put(saved.getId(), saved);
					saves++;
					return saved;
				case "delete":
					promotions.remove(((Promotion) args[0]).getId());
					return null;
				case "countUsages":
					return usages.getOrDefault(args[0], 0L);
				case "findActiveNotFrom":
					return promotions.values().stream()
							.filter(p -> Boolean.TRUE.equals(p.getActive()) && p.getOrigin() != args[0])
							.collect(Collectors.toList());
				default:
					throw new UnsupportedOperationException(method);
			}
		});
	}

	private DownRecordRepository trackingRepository() {
		return proxy(DownRecordRepository.class, (method, args) -> {
			switch (method) {
				case "findByDomainAndRecordCode":
					return Optional.ofNullable(tracking.get(args[1]));
				case "save":
					DownRecord row = (DownRecord) args[0];
					tracking.put(row.getRecordCode(), row);
					trackingWrites++;
					return row;
				case "delete":
					tracking.remove(((DownRecord) args[0]).getRecordCode());
					return null;
				case "findByDomainAndStatusIn":
					java.util.Collection<?> statuses = (java.util.Collection<?>) args[1];
					return tracking.values().stream().filter(r -> statuses.contains(r.getStatus()))
							.collect(Collectors.toList());
				default:
					throw new UnsupportedOperationException(method);
			}
		});
	}

	private ItemRepository itemRepository() {
		return proxy(ItemRepository.class, (method, args) -> {
			if ("findByItemCode".equals(method)) {
				return Optional.ofNullable(items.get(args[0]));
			}
			if ("findByItemCodeIn".equals(method)) { // as the database: whatever the letter case
				codesRead.add(((Collection<?>) args[0]).size());
				return ((Collection<?>) args[0]).stream().flatMap(code -> items.values().stream()
						.filter(i -> i.getItemCode().equalsIgnoreCase((String) code))).collect(Collectors.toList());
			}
			if ("existsByNavItemNo".equals(method)) {
				numbersChecked.add((String) args[0]);
				return items.values().stream().anyMatch(i -> args[0].equals(i.getNavItemNo()));
			}
			throw new UnsupportedOperationException(method);
		});
	}

	private ItemFamilyRepository familyRepository() {
		return proxy(ItemFamilyRepository.class, (method, args) -> {
			if ("findByCode".equals(method)) {
				return Optional.ofNullable(families.get(args[0]));
			}
			throw new UnsupportedOperationException(method);
		});
	}

	private ItemCategoryRepository categoryRepository() {
		return proxy(ItemCategoryRepository.class, (method, args) -> {
			if ("findByCode".equals(method)) {
				return Optional.ofNullable(categories.get(args[0]));
			}
			throw new UnsupportedOperationException(method);
		});
	}

	private ItemSectionRepository sectionRepository() {
		return proxy(ItemSectionRepository.class, (method, args) -> {
			if ("findByCode".equals(method)) {
				return Optional.ofNullable(sections.get(args[0]));
			}
			throw new UnsupportedOperationException(method);
		});
	}

	private ItemSubFamilyRepository subFamilyRepository() {
		return proxy(ItemSubFamilyRepository.class, (method, args) -> {
			if ("findByCode".equals(method)) {
				return Optional.ofNullable(subFamilies.get(args[0]));
			}
			throw new UnsupportedOperationException(method);
		});
	}

	private interface Handler {
		Object handle(String method, Object[] args);
	}

	@SuppressWarnings("unchecked")
	private static <T> T proxy(Class<T> type, Handler handler) {
		return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (proxy, method, args) -> {
			switch (method.getName()) {
				case "hashCode": return System.identityHashCode(proxy);
				case "equals": return proxy == args[0];
				case "toString": return type.getSimpleName() + "Stub";
				default: return handler.handle(method.getName(), args == null ? new Object[0] : args);
			}
		});
	}
}
