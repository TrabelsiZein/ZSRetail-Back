package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.link.dto.PromotionCopyDTO;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.convention.service.PromotionConventionRule;
import com.digithink.zsretail.core.link.dto.CopiesDownAnswerDTO;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionClearance;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.PromotionHeadOfficeHooks;
import com.digithink.zsretail.core.service.PromotionService;
import com.digithink.zsretail.core.service.PromotionTargetRule;
import com.digithink.zsretail.core.service._BaseService;
import com.digithink.zsretail.core.support.InMemoryItems;
import com.digithink.zsretail.headoffice.dto.PromotionTargetsDTO;
import com.digithink.zsretail.headoffice.dto.PromotionWithTargetsDTO;
import com.digithink.zsretail.headoffice.model.HoPromotionStore;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.HoPromotionStoreRepository;
import com.digithink.zsretail.headoffice.repository.HoTicketRepository;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Head office plan, task 3.3: the head office side of the promotions. Every save, delete and target change reaches the
 * stores concerned through the copies down feed: every store by default (and a store created later), a list, a store
 * outside the list receives nothing (also when the promotion is created with its list), a store taken off gets a
 * removal, a renamed code is removed under its old code. The usage count of a head office is the consolidated tickets,
 * so the lock and the delete refusal work for the whole network. Real PromotionService, HoPromotionService and
 * CopiesDownFeed over in-memory tables; no Spring context.
 */
class HoPromotionServiceTest {

	private final InMemoryDownTables tables = new InMemoryDownTables();
	private final InMemoryItems catalogue = new InMemoryItems(1000);

	/** The head office promotion table, by id. */
	private final Map<Long, Promotion> promotions = new LinkedHashMap<>();
	private final List<HoPromotionStore> targetRows = new ArrayList<>();

	/**
	 * Rows deleted in the current transaction: Hibernate flushes inserts before deletes, so until the transaction ends
	 * they still hold the unique key (promotion_id, store_id). Cleared by {@link #newTransaction}.
	 */
	private final List<HoPromotionStore> pendingDeletes = new ArrayList<>();
	private final Map<Long, Store> stores = new LinkedHashMap<>();

	/** Consolidated tickets: promotion code to [headers, lines]. */
	private final Map<String, long[]> tickets = new HashMap<>();

	private long nextId;
	private PromotionService promotionService;
	private HoPromotionService service;
	private CopiesDownFeed feed;

	private Store a;
	private Store b;

	@BeforeEach
	void setUp() throws Exception {
		nextId = 100;
		a = store(1L, "RS01");
		b = store(2L, "RS02");
		promotionService = new PromotionService();
		inject(promotionService, PromotionService.class, "promotionRepository", promotionRepository());
		inject(promotionService, PromotionService.class, "itemRepository", catalogue.itemRepository());
		inject(promotionService, _BaseService.class, "currentUserProvider", new CurrentUserProvider() {
			@Override
			public String getCurrentUserName() {
				return "admin";
			}
		});
		service = new HoPromotionService(promotionRepository(), targetRepository(), storeRepository(),
				ticketRepository(), () -> feed, () -> promotionService);
		feed = tables.feed(Collections.singletonList(service));
		inject(promotionService, PromotionService.class, "headOfficeHooks",
				new StaticListableBeanFactory(Collections.singletonMap("hooks", service))
						.getBeanProvider(PromotionHeadOfficeHooks.class));
	}

	private Store store(Long id, String code) {
		Store store = new Store();
		store.setId(id);
		store.setCode(code);
		store.setName("Store " + code);
		stores.put(id, store);
		return store;
	}

	/** A new object, as a request body: never the stored instance. */
	private static Promotion promotion(Long id, String code) {
		Promotion p = new Promotion();
		p.setId(id);
		p.setCode(code);
		p.setName("Promo " + code);
		p.setPromotionType(PromotionType.SIMPLE_DISCOUNT);
		p.setScope(PromotionScope.CART);
		p.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
		p.setDiscountPercentage(10.0);
		return p;
	}

	private Promotion create(String code) throws Exception {
		return promotionService.save(promotion(null, code));
	}

	private Promotion createFor(String code, Long... storeIds) throws Exception {
		PromotionWithTargetsDTO body = new PromotionWithTargetsDTO();
		body.setPromotion(promotion(null, code));
		body.setAllStores(false);
		body.setStoreIds(Arrays.asList(storeIds));
		return (Promotion) service.createWithTargets(body).get("promotion");
	}

	private PromotionTargetsDTO targets(Boolean all, Long... storeIds) {
		PromotionTargetsDTO dto = new PromotionTargetsDTO();
		dto.setAllStores(all);
		dto.setStoreIds(Arrays.asList(storeIds));
		return dto;
	}

	private CopiesDownAnswerDTO pull(Store store, String cursor) {
		return feed.pull(store, "PROMOTIONS", cursor, null);
	}

	private static List<String> codes(CopiesDownAnswerDTO answer) {
		return answer.getRecords().stream().map(r -> r.get("code").asText()).collect(Collectors.toList());
	}

	private static void assertNothing(CopiesDownAnswerDTO answer) {
		assertTrue(answer.getRecords().isEmpty(), "records " + answer.getRecords());
		assertTrue(answer.getRemoved().isEmpty(), "removed " + answer.getRemoved());
	}

	@Test
	@DisplayName("Every store by default: a promotion created reaches each store and a store created later; its edit reaches them")
	void allStoresByDefault() throws Exception {
		Promotion p = create("P1");
		CopiesDownAnswerDTO forA = pull(a, "");
		assertEquals(Collections.singletonList("P1"), codes(forA));
		assertEquals(Collections.singletonList("P1"), codes(pull(b, "")));
		assertEquals(Collections.singletonList("P1"), codes(pull(store(9L, "RS09"), "")));

		Promotion edit = promotion(p.getId(), "P1");
		edit.setActive(false); // deactivated
		promotionService.save(edit);
		CopiesDownAnswerDTO next = pull(a, forA.getCursor());
		assertEquals(Collections.singletonList("P1"), codes(next));
		assertFalse(next.getRecords().get(0).get("active").asBoolean());
	}

	@Test
	@DisplayName("A list: only its stores receive the promotion, also when it is created with the list; edits reach only them")
	void list() throws Exception {
		Promotion p = createFor("P1", a.getId());
		CopiesDownAnswerDTO forA = pull(a, "");
		assertEquals(Collections.singletonList("P1"), codes(forA));
		CopiesDownAnswerDTO forB = pull(b, "");
		assertNothing(forB);

		promotionService.save(promotion(p.getId(), "P1"));
		assertEquals(Collections.singletonList("P1"), codes(pull(a, forA.getCursor())));
		assertNothing(pull(b, forB.getCursor()));
	}

	@Test
	@DisplayName("Targets changed: the store taken off gets a removal, the store added gets the promotion; same targets record nothing")
	void targetsChanged() throws Exception {
		Promotion p = create("P1");
		String cursorA = pull(a, "").getCursor();
		String cursorB = pull(b, "").getCursor();

		service.setTargets(p.getId(), targets(false, a.getId()));
		CopiesDownAnswerDTO forB = pull(b, cursorB);
		assertEquals(Collections.singletonList("P1"), forB.getRemoved());
		assertTrue(forB.getRecords().isEmpty());
		CopiesDownAnswerDTO forA = pull(a, cursorA);
		assertEquals(Collections.singletonList("P1"), codes(forA));

		service.setTargets(p.getId(), targets(false, b.getId()));
		assertEquals(Collections.singletonList("P1"), pull(a, forA.getCursor()).getRemoved());
		assertEquals(Collections.singletonList("P1"), codes(pull(b, forB.getCursor())));

		long version = tables.sequences.get(DataDomain.PROMOTIONS);
		PromotionTargetsDTO same = service.setTargets(p.getId(), targets(false, b.getId()));
		assertEquals(version, (long) tables.sequences.get(DataDomain.PROMOTIONS), "unchanged targets: no change");
		assertEquals(Collections.singletonList(b.getId()), same.getStoreIds());
	}

	@Test
	@DisplayName("Deleted: its stores get a removal, the others nothing; its target rows are deleted")
	void deleted() throws Exception {
		Promotion p = createFor("P1", a.getId());
		String cursorA = pull(a, "").getCursor();
		String cursorB = pull(b, "").getCursor();
		promotionService.deleteById(p.getId());
		assertEquals(Collections.singletonList("P1"), pull(a, cursorA).getRemoved());
		assertNothing(pull(b, cursorB));
		assertTrue(targetRows.isEmpty());
		assertFalse(promotions.containsKey(p.getId()));
	}

	@Test
	@DisplayName("Code changed (unused promotion): the old code is removed, the new one arrives")
	void renamed() throws Exception {
		Promotion p = create("P1");
		String cursor = pull(a, "").getCursor();
		promotionService.save(promotion(p.getId(), "P1X"));
		CopiesDownAnswerDTO answer = pull(a, cursor);
		assertEquals(Collections.singletonList("P1"), answer.getRemoved());
		assertEquals(Collections.singletonList("P1X"), codes(answer));
	}

	/** 3.6.0, D4: the head office's conventions, id to code, for the copies and the save rule. */
	private ConventionRepository conventions(Map<Long, String> codes) {
		return InMemoryDownTables.proxy(ConventionRepository.class, (method, args) -> {
			switch (method) {
				case "findCodes":
					List<Object[]> rows = new ArrayList<>();
					for (Object id : (java.util.Collection<?>) args[0]) {
						if (codes.containsKey(id)) {
							rows.add(new Object[] { id, codes.get(id) });
						}
					}
					return rows;
				case "findById": {
					Convention c = null;
					if (codes.containsKey(args[0])) {
						c = new Convention();
						c.setId((Long) args[0]);
						c.setCode(codes.get(args[0]));
					}
					return java.util.Optional.ofNullable(c);
				}
				default:
					throw new UnsupportedOperationException(method);
			}
		});
	}

	@Test
	@DisplayName("3.6.0, D4: a reserved promotion goes down with its convention's code, never an id, to a store of 3.6.0 or"
			+ " later; a store older, or whose version is not known yet, gets its removal, never a copy for everybody")
	void reservedGoesDownWithItsCode() throws Exception {
		service.setConventions(conventions(Collections.singletonMap(7L, "MIN-SANTE")));
		a.setAppVersion("3.6.0");
		b.setAppVersion("3.5.0");
		Store unknown = store(3L, "RS03"); // no heartbeat yet
		Promotion p = create("P1");
		Promotion reserved = promotion(p.getId(), "P1");
		reserved.setConventionId(7L);
		promotionService.save(reserved); // no PromotionConventionRule here: the value is stored as given

		CopiesDownAnswerDTO toA = pull(a, "");
		assertEquals(Collections.singletonList("P1"), codes(toA));
		JsonNode copy = toA.getRecords().get(0);
		assertEquals("MIN-SANTE", copy.get("conventionCode").asText());
		assertFalse(copy.has("conventionId"), "never an id");
		for (Store older : new Store[] { b, unknown }) {
			CopiesDownAnswerDTO answer = pull(older, "");
			assertTrue(answer.getRecords().isEmpty(), older.getCode());
			assertEquals(Collections.singletonList("P1"), answer.getRemoved(), older.getCode());
		}

		service.setConventions(null); // the convention not found (a head office without the repository): removed too
		assertTrue(service.load(a, Collections.singletonList("P1")).isEmpty());
	}

	@Test
	@DisplayName("3.6.0, D4: \"Réservée à\" accepted at a head office (the store's rules), created with its stores: the copy to"
			+ " those stores only; a public promotion's copy is the JSON of before (no conventionCode key)")
	void reservedAcceptedAtHeadOffice() throws Exception {
		ConventionRepository conventions = conventions(Collections.singletonMap(1L, "MIN-SANTE"));
		service.setConventions(conventions);
		inject(promotionService, PromotionService.class, "conventionRule",
				new PromotionConventionRule(conventions, () -> true, LocalDate::now));
		a.setAppVersion("3.6.0");
		b.setAppVersion("3.6.1");
		PromotionWithTargetsDTO body = new PromotionWithTargetsDTO();
		Promotion reserved = promotion(null, "R1");
		reserved.setConventionId(1L);
		body.setPromotion(reserved);
		body.setAllStores(false);
		body.setStoreIds(Collections.singletonList(b.getId()));
		Promotion saved = (Promotion) service.createWithTargets(body).get("promotion");
		assertEquals(1L, promotions.get(saved.getId()).getConventionId());
		assertNothing(pull(a, ""));
		CopiesDownAnswerDTO toB = pull(b, "");
		assertEquals("MIN-SANTE", toB.getRecords().get(0).get("conventionCode").asText());

		Promotion everybody = create("P2");
		JsonNode publicCopy = service.load(a, Collections.singletonList("P2")).get("P2");
		assertFalse(publicCopy.has("conventionCode"), "a public promotion: the copy of before");
		for (JsonNode copy : Arrays.asList(publicCopy, toB.getRecords().get(0))) { // 3.10.0, B5
			assertFalse(copy.has("memberOnly") || copy.has("memberLevelKeys"), "public and reserved: as before");
		}
		assertEquals(HoPromotionService.COPY_MAPPER.valueToTree(PromotionCopyDTO.of(promotions.get(everybody.getId()))),
				publicCopy);
		Promotion kind = promotion(null, "R2");
		kind.setConventionId(1L);
		kind.setBenefitType(PromotionBenefitType.FREE_QUANTITY);
		kind.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		kind.setMinimumQuantity(2);
		kind.setFreeQuantity(1);
		assertEquals("CONVENTION_PROMOTION_KIND",
				assertThrows(ConventionException.class, () -> promotionService.save(kind)).getCode(), "the same rules");
	}

	@Test
	@DisplayName("3.10.0, B5: a promotion for loyalty members goes, with its two fields as stored, to a store of 3.10.0 that"
			+ " uses the head office's programme; to 3.9.1, its own programme, the loyalty off or unknown: removed")
	void membersToTheStoresThatUseThem() throws Exception {
		uses(a, "3.10.0", "HEAD_OFFICE", true);
		uses(b, "3.9.1", "HEAD_OFFICE", true);
		Store own = uses(store(3L, "RS03"), "3.10.0", "LOCAL", true);
		Store off = uses(store(4L, "RS04"), "3.10.0", "HEAD_OFFICE", false);
		Store neverSaid = uses(store(5L, "RS05"), "3.10.0", "HEAD_OFFICE", null);
		Store silent = store(6L, "RS06");
		Promotion p = create("P1");
		create("P2");
		Map<Store, String> cursors = new java.util.IdentityHashMap<>();
		for (Store each : Arrays.asList(a, b, own, off, neverSaid, silent)) {
			CopiesDownAnswerDTO first = pull(each, "");
			assertEquals(Arrays.asList("P1", "P2"), codes(first), each.getCode() + ": public, every store has it");
			cursors.put(each, first.getCursor());
		}

		members(p, "P1", LEVELS);
		CopiesDownAnswerDTO toA = pull(a, cursors.get(a));
		assertTrue(toA.getRemoved().isEmpty());
		JsonNode copy = toA.getRecords().get(0);
		assertTrue(copy.get("memberOnly").asBoolean());
		assertEquals(LEVELS, copy.get("memberLevelKeys").asText(), "the keys intact");
		for (Store each : Arrays.asList(b, own, off, neverSaid, silent)) {
			CopiesDownAnswerDTO answer = pull(each, cursors.get(each));
			assertTrue(answer.getRecords().isEmpty(), each.getCode());
			assertEquals(Collections.singletonList("P1"), answer.getRemoved(), each.getCode());
		}

		members(p, "P1", "");
		CopiesDownAnswerDTO everyMember = pull(a, toA.getCursor());
		assertTrue(everyMember.getRecords().get(0).get("memberOnly").asBoolean());
		assertFalse(everyMember.getRecords().get(0).has("memberLevelKeys"), "every member: no key");

		Promotion everybody = promotion(p.getId(), "P1");
		everybody.setMemberOnly(false);
		everybody.setMemberLevelKeys("");
		promotionService.save(everybody);
		for (Store each : Arrays.asList(a, b, own)) {
			JsonNode again = service.load(each, Collections.singletonList("P1")).get("P1");
			assertFalse(again.has("memberOnly") || again.has("memberLevelKeys"), "the JSON of before");
		}
	}

	@Test
	@DisplayName("3.10.0, B5: the heartbeat that makes a store receive them sends them again without a save (upgraded, its"
			+ " loyalty now the head office's, switched on), the one that ends it removes them; only the member promotions"
			+ " addressed to it")
	void membersFollowTheHeartbeat() throws Exception {
		StoreService storeService = new StoreService();
		inject(storeService, StoreService.class, "storeRepository", storeRepository());
		inject(storeService, StoreService.class, "hoPromotions",
				new StaticListableBeanFactory(Collections.singletonMap("promotions", service))
						.getBeanProvider(HoPromotionService.class));
		members(create("ALL"), "ALL", LEVELS);
		members(createFor("ONLY-A", a.getId()), "ONLY-A", "");
		create("PUBLIC");

		beat(storeService, b, "3.9.1", "HEAD_OFFICE", null);
		CopiesDownAnswerDTO answer = pull(b, "");
		assertEquals(Collections.singletonList("PUBLIC"), codes(answer));
		beat(storeService, b, "3.10.0", "HEAD_OFFICE", true); // upgraded
		answer = pull(b, answer.getCursor());
		assertEquals(Collections.singletonList("ALL"), codes(answer));
		assertEquals(LEVELS, answer.getRecords().get(0).get("memberLevelKeys").asText());
		assertTrue(answer.getRemoved().isEmpty());

		beat(storeService, b, "3.10.0", "HEAD_OFFICE", true); // nothing changes
		beat(storeService, b, "3.10.1", "HEAD_OFFICE", null); // not said: the last value kept
		answer = pull(b, answer.getCursor());
		assertNothing(answer);

		beat(storeService, b, "3.10.1", "HEAD_OFFICE", false); // loyalty switched off
		answer = pull(b, answer.getCursor());
		assertTrue(answer.getRecords().isEmpty());
		assertEquals(Collections.singletonList("ALL"), answer.getRemoved());
		beat(storeService, b, "3.10.1", "HEAD_OFFICE", true);
		answer = pull(b, answer.getCursor());
		assertEquals(Collections.singletonList("ALL"), codes(answer));

		beat(storeService, b, "3.10.1", "LOCAL", true); // its own programme
		answer = pull(b, answer.getCursor());
		assertEquals(Collections.singletonList("ALL"), answer.getRemoved());
		beat(storeService, b, "3.10.1", "HEAD_OFFICE", true); // the head office's programme again
		answer = pull(b, answer.getCursor());
		assertEquals(Collections.singletonList("ALL"), codes(answer));
	}

	@Test
	@DisplayName("3.10.0 (ZEN): several targets, a division or the soldé condition go to a store of 3.10.0 or later, by their"
			+ " codes; an older store, or one never heard, gets them as removed; a promotion of before: the JSON of before")
	void targetsToTheStoresThatKnowThem() throws Exception {
		a.setAppVersion("3.10.0");
		b.setAppVersion("3.9.1");
		Store silent = store(6L, "RS06");
		Promotion families = promotion(null, "FAM");
		families.setScope(PromotionScope.ITEM_FAMILY);
		families.setTargets(PromotionTargetRule.targets(PromotionScope.ITEM_FAMILY, Arrays.asList("VET-M", "CHA-M")));
		promotionService.save(families);
		Promotion division = promotion(null, "DIV");
		division.setScope(PromotionScope.DIVISION);
		division.setTargets(PromotionTargetRule.targets(PromotionScope.DIVISION, Arrays.asList("HOMME")));
		promotionService.save(division);
		Promotion solde = promotion(null, "SOLDE");
		solde.setScope(PromotionScope.ALL_ITEMS);
		solde.setClearanceCondition(PromotionClearance.CLEARANCE_ONLY);
		promotionService.save(solde);
		Promotion all = promotion(null, "ALL");
		all.setScope(PromotionScope.ALL_ITEMS);
		all.setClearanceCondition(PromotionClearance.ALL);
		promotionService.save(all);

		Map<String, JsonNode> copies = service.load(a, Arrays.asList("FAM", "DIV", "SOLDE", "ALL"));
		assertEquals(4, copies.size());
		assertEquals("[\"CHA-M\",\"VET-M\"]", copies.get("FAM").get("targetCodes").toString());
		assertEquals("ITEM_FAMILY", copies.get("FAM").get("scope").asText());
		assertFalse(copies.get("FAM").has("clearanceCondition"));
		assertEquals("[\"HOMME\"]", copies.get("DIV").get("targetCodes").toString());
		assertEquals("CLEARANCE_ONLY", copies.get("SOLDE").get("clearanceCondition").asText());
		assertFalse(copies.get("SOLDE").has("targetCodes") || copies.get("ALL").has("targetCodes")
				|| copies.get("ALL").has("clearanceCondition"), "the JSON of before");

		for (Store older : Arrays.asList(b, silent)) {
			CopiesDownAnswerDTO answer = pull(older, "");
			assertEquals(Collections.singletonList("ALL"), codes(answer), older.getCode());
			assertEquals(1, service.load(older, Arrays.asList("FAM", "DIV", "SOLDE", "ALL")).size());
		}
	}

	@Test
	@DisplayName("3.10.0 (ZEN): they go out by themselves at the heartbeat of the store upgraded, once, without a save; only"
			+ " those addressed to it; a store gone back to an older version gets them as removed")
	void targetsFollowTheHeartbeat() throws Exception {
		StoreService storeService = new StoreService();
		inject(storeService, StoreService.class, "storeRepository", storeRepository());
		inject(storeService, StoreService.class, "hoPromotions",
				new StaticListableBeanFactory(Collections.singletonMap("promotions", service))
						.getBeanProvider(HoPromotionService.class));
		Promotion division = promotion(null, "DIV");
		division.setScope(PromotionScope.DIVISION);
		division.setTargets(PromotionTargetRule.targets(PromotionScope.DIVISION, Arrays.asList("HOMME", "FEMME")));
		promotionService.save(division);
		Promotion onlyA = promotion(createFor("ONLY-A", a.getId()).getId(), "ONLY-A");
		onlyA.setScope(PromotionScope.ALL_ITEMS);
		onlyA.setClearanceCondition(PromotionClearance.NOT_CLEARANCE);
		promotionService.save(onlyA);
		create("PUBLIC");

		beat(storeService, b, "3.9.1", "LOCAL", null);
		CopiesDownAnswerDTO answer = pull(b, "");
		assertEquals(Collections.singletonList("PUBLIC"), codes(answer));
		beat(storeService, b, "3.10.0", "LOCAL", null); // upgraded; its loyalty does not matter here
		answer = pull(b, answer.getCursor());
		assertEquals(Collections.singletonList("DIV"), codes(answer));
		assertTrue(answer.getRemoved().isEmpty());
		beat(storeService, b, "3.10.0", "LOCAL", null);
		beat(storeService, b, "3.10.1", "LOCAL", null);
		answer = pull(b, answer.getCursor());
		assertNothing(answer);
		beat(storeService, b, "3.9.1", "LOCAL", null); // the WAR of before put back
		answer = pull(b, answer.getCursor());
		assertTrue(answer.getRecords().isEmpty());
		assertEquals(Collections.singletonList("DIV"), answer.getRemoved());
	}

	/** The promotion saved again with this extra percentage, from the 25th to the 31st; 0 removes it. */
	private void extra(Promotion saved, double percentage) throws Exception {
		Promotion body = percentPromotion(saved);
		body.setExtraDiscountPercentage(percentage);
		if (percentage > 0) {
			body.setExtraStartDate(LocalDate.of(2027, 1, 25));
			body.setExtraEndDate(LocalDate.of(2027, 1, 31));
		}
		promotionService.validateUpdateAllowed(saved.getId(), body);
		promotionService.save(body);
	}

	/** On every item: an extra is refused on a ticket discount. */
	private static Promotion percentPromotion(Promotion saved) {
		Promotion body = promotion(saved.getId(), saved.getCode());
		body.setScope(PromotionScope.ALL_ITEMS);
		return body;
	}

	private Promotion onEveryItem(Promotion saved) throws Exception {
		return promotionService.save(percentPromotion(saved));
	}

	@Test
	@DisplayName("3.11.0 (ZEN): the extra percentage goes with its days to a store of 3.11.0; an older store, or one never heard,"
			+ " gets the same promotion without it, never held back; a promotion without an extra: the JSON of before")
	void extraToTheStoresThatKnowIt() throws Exception {
		a.setAppVersion("3.11.0");
		b.setAppVersion("3.10.0");
		Store silent = store(6L, "RS06");
		Promotion p = onEveryItem(create("P1"));
		String before = service.load(a, Collections.singletonList("P1")).get("P1").toString();
		assertFalse(before.toLowerCase().contains("extra"), before);
		extra(p, 20.0);

		JsonNode copy = pull(a, "").getRecords().get(0);
		assertEquals(20.0, copy.get("extraDiscountPercentage").asDouble());
		assertEquals("2027-01-25", copy.get("extraStartDate").asText());
		assertEquals("2027-01-31", copy.get("extraEndDate").asText());
		for (Store older : Arrays.asList(b, silent)) {
			CopiesDownAnswerDTO answer = pull(older, "");
			assertTrue(answer.getRemoved().isEmpty(), older.getCode());
			assertEquals(before, answer.getRecords().get(0).toString(), older.getCode());
		}
		assertEquals(20.0, promotions.get(p.getId()).getExtraDiscountPercentage(), "the promotion itself is not touched");
	}

	@Test
	@DisplayName("3.11.0 (ZEN): added, changed or removed on a promotion used in the network: a new copy each time")
	void extraOfAUsedPromotion() throws Exception {
		a.setAppVersion("3.11.0");
		Promotion p = onEveryItem(create("P1"));
		tickets.put("P1", new long[] { 2, 3 }); // used: its own percentage is locked
		String cursor = pull(a, "").getCursor();
		for (double percentage : new double[] { 20.0, 30.0, 0.0 }) {
			extra(p, percentage);
			CopiesDownAnswerDTO answer = pull(a, cursor);
			assertEquals(Collections.singletonList("P1"), codes(answer), percentage + " %");
			JsonNode copy = answer.getRecords().get(0);
			assertEquals(percentage, copy.path("extraDiscountPercentage").asDouble(0.0));
			assertEquals(percentage > 0, copy.has("extraStartDate") && copy.has("extraEndDate"));
			cursor = answer.getCursor();
		}
		assertNothing(pull(a, cursor));
	}

	@Test
	@DisplayName("3.11.0 (ZEN): the heartbeat that reaches 3.11.0 sends the promotions with an extra again, once, without a save;"
			+ " only those addressed to the store; the others not")
	void extrasFollowTheHeartbeat() throws Exception {
		StoreService storeService = new StoreService();
		inject(storeService, StoreService.class, "storeRepository", storeRepository());
		inject(storeService, StoreService.class, "hoPromotions",
				new StaticListableBeanFactory(Collections.singletonMap("promotions", service))
						.getBeanProvider(HoPromotionService.class));
		extra(onEveryItem(create("EXTRA")), 20.0);
		extra(onEveryItem(createFor("ONLY-A", a.getId())), 20.0);
		create("PLAIN");

		beat(storeService, b, "3.10.0", "LOCAL", null);
		CopiesDownAnswerDTO answer = pull(b, "");
		assertEquals(new java.util.TreeSet<>(Arrays.asList("EXTRA", "PLAIN")), new java.util.TreeSet<>(codes(answer)));
		assertTrue(answer.getRecords().stream().noneMatch(r -> r.has("extraDiscountPercentage")));
		beat(storeService, b, "3.10.1", "LOCAL", null);
		assertNothing(pull(b, answer.getCursor()));
		beat(storeService, b, "3.11.0", "LOCAL", null); // upgraded
		answer = pull(b, answer.getCursor());
		assertEquals(Collections.singletonList("EXTRA"), codes(answer));
		assertEquals(20.0, answer.getRecords().get(0).get("extraDiscountPercentage").asDouble());
		beat(storeService, b, "3.11.0", "LOCAL", null);
		beat(storeService, b, "3.11.1", "LOCAL", null);
		assertNothing(pull(b, answer.getCursor()));
	}

	@Test
	@DisplayName("3.11.0 (ZEN): storesWithoutExtra: the stores of the promotion too old for its extra, whose promotions are the"
			+ " head office's; every store or a list; absent without an extra and in the list of the promotions")
	void storesWithoutExtra() throws Exception {
		a.setAppVersion("3.10.0");
		a.setOwnerPromotions("HEAD_OFFICE");
		b.setAppVersion("3.11.0");
		b.setOwnerPromotions("HEAD_OFFICE");
		Store own = store(3L, "RS03");
		own.setAppVersion("3.9.1");
		own.setOwnerPromotions("LOCAL");
		Store closed = store(4L, "RS04");
		closed.setAppVersion("3.9.1");
		closed.setOwnerPromotions("HEAD_OFFICE");
		closed.setActive(false);
		store(5L, "RS05"); // never heard
		Store old = store(6L, "RS00");
		old.setAppVersion("3.9.1");
		old.setOwnerPromotions("HEAD_OFFICE");

		Promotion p = onEveryItem(create("P1"));
		assertNull(service.getTargets(p.getId()).getStoresWithoutExtra());
		String json = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(service.getTargets(p.getId()));
		assertFalse(json.contains("storesWithoutExtra"), json);
		extra(p, 20.0);
		assertEquals("[RS00 3.9.1, RS01 3.10.0]", without(service.getTargets(p.getId())));
		assertEquals("[RS01 3.10.0]", without(service.setTargets(p.getId(), targets(false, a.getId(), b.getId(), 3L, 4L, 5L))));
		assertEquals("[]", without(service.setTargets(p.getId(), targets(false, b.getId()))));
		assertNull(service.listTargets().get(0).getStoresWithoutExtra());

		PromotionWithTargetsDTO body = new PromotionWithTargetsDTO();
		Promotion created = percentPromotion(p);
		created.setId(null);
		created.setCode("P2");
		created.setExtraDiscountPercentage(10.0);
		created.setExtraStartDate(LocalDate.of(2027, 1, 25));
		body.setPromotion(created);
		assertEquals("[RS00 3.9.1, RS01 3.10.0]",
				without((PromotionTargetsDTO) service.createWithTargets(body).get("targets")), "the answer of the creation");
	}

	@Test
	@DisplayName("3.12.0, promotion.new-offers.enabled off: a new kind created with its stores is refused, nothing written; one of before is created")
	void newOffersOff() throws Exception {
		com.digithink.zsretail.core.config.ApplicationModeService off = new com.digithink.zsretail.core.config.ApplicationModeService();
		inject(promotionService, PromotionService.class, "mode", off);
		PromotionWithTargetsDTO body = new PromotionWithTargetsDTO();
		Promotion perPiece = promotion(null, "PIECE");
		perPiece.setBenefitType(PromotionBenefitType.FIXED_DISCOUNT);
		perPiece.setDiscountPercentage(null);
		perPiece.setDiscountAmount(5.0);
		perPiece.setDiscountPerPiece(true);
		body.setPromotion(perPiece);
		body.setAllStores(true);
		int before = promotions.size();
		assertEquals("PROMOTION_NEW_OFFERS_OFF", org.junit.jupiter.api.Assertions.assertThrows(
				com.digithink.zsretail.core.convention.ConventionException.class, () -> service.createWithTargets(body)).getCode());
		assertEquals(before, promotions.size());
		create("P1");
		assertEquals(before + 1, promotions.size());
	}

	@Test
	@DisplayName("3.13.1: created with its stores at the headoffice, a code over 20 characters is refused, nothing saved")
	void codeTooLong() {
		PromotionWithTargetsDTO body = new PromotionWithTargetsDTO();
		body.setPromotion(promotion(null, "ABCDEFGHIJ1234567890X"));
		body.setAllStores(true);
		int before = promotions.size();
		assertEquals("PROMOTION_CODE_TOO_LONG", org.junit.jupiter.api.Assertions.assertThrows(
				com.digithink.zsretail.core.convention.ConventionException.class, () -> service.createWithTargets(body)).getCode());
		assertEquals(before, promotions.size());
	}

	@Test
	@DisplayName("3.12.0, topic 3: a progressive promotion goes with its steps to a store of 3.12.0; an older store, or one never"
			+ " heard, gets it as removed (it could not read the kind); it goes out by itself at the heartbeat of the store"
			+ " upgraded, once; storesTooOld names the stores that do not receive it")
	void progressiveToTheStoresThatKnowIt() throws Exception {
		a.setAppVersion("3.12.0");
		a.setOwnerPromotions("HEAD_OFFICE");
		b.setAppVersion("3.11.0");
		b.setOwnerPromotions("HEAD_OFFICE");
		Store silent = store(6L, "RS06");
		Promotion body = promotion(null, "PROG");
		body.setScope(PromotionScope.ALL_ITEMS);
		body.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		body.setBenefitType(PromotionBenefitType.PROGRESSIVE_DISCOUNT);
		body.setProgressiveSteps("2:10;3:30;4:40");
		Promotion progressive = promotionService.save(body);
		create("PUBLIC");

		Map<String, JsonNode> copies = service.load(a, Arrays.asList("PROG", "PUBLIC"));
		assertEquals(2, copies.size());
		assertEquals("PROGRESSIVE_DISCOUNT", copies.get("PROG").get("benefitType").asText());
		assertEquals("2:10;3:30;4:40", copies.get("PROG").get("progressiveSteps").asText());
		assertEquals("NEW_CYCLE", copies.get("PROG").get("progressiveAfterLast").asText());
		assertEquals(2, copies.get("PROG").get("minimumQuantity").asInt());
		assertFalse(copies.get("PUBLIC").has("progressiveSteps") || copies.get("PUBLIC").has("progressiveAfterLast"),
				"the JSON of before");
		for (Store older : Arrays.asList(b, silent)) {
			assertEquals(Collections.singletonList("PUBLIC"), codes(pull(older, "")), older.getCode());
			assertEquals(1, service.load(older, Arrays.asList("PROG", "PUBLIC")).size());
		}
		assertTrue(HoPromotionService.receivesProgressive("3.12.0") && HoPromotionService.receivesProgressive("3.12.1")
				&& HoPromotionService.receivesProgressive("4.0.0"));
		assertFalse(HoPromotionService.receivesProgressive("3.11.9") || HoPromotionService.receivesProgressive(null)
				|| HoPromotionService.receivesProgressive("?"));

		// the stores that do not receive it: an active store of the head office's promotions that told an older version
		assertEquals("[RS02 3.11.0]", service.getTargets(progressive.getId()).getStoresTooOld().stream()
				.map(s -> s.getCode() + " " + s.getAppVersion()).collect(Collectors.toList()).toString());
		assertNull(service.getTargets(promotionService.save(promotion(null, "OTHER")).getId()).getStoresTooOld());

		StoreService storeService = new StoreService();
		inject(storeService, StoreService.class, "storeRepository", storeRepository());
		inject(storeService, StoreService.class, "hoPromotions",
				new StaticListableBeanFactory(Collections.singletonMap("promotions", service))
						.getBeanProvider(HoPromotionService.class));
		beat(storeService, b, "3.11.0", "LOCAL", null);
		CopiesDownAnswerDTO answer = pull(b, "");
		assertEquals(Arrays.asList("PUBLIC", "OTHER"), codes(answer));
		beat(storeService, b, "3.12.0", "LOCAL", null); // upgraded
		answer = pull(b, answer.getCursor());
		assertEquals(Collections.singletonList("PROG"), codes(answer));
		assertTrue(answer.getRemoved().isEmpty());
		beat(storeService, b, "3.12.0", "LOCAL", null);
		assertNothing(pull(b, answer.getCursor()));
		beat(storeService, b, "3.11.0", "LOCAL", null); // the WAR of before put back
		answer = pull(b, answer.getCursor());
		assertTrue(answer.getRecords().isEmpty());
		assertEquals(Collections.singletonList("PROG"), answer.getRemoved());
	}

	@Test
	@DisplayName("3.12.0, topic 4c: a fixed amount per piece goes with its mark to a store of 3.12.0; an older store gets it as"
			+ " removed (it would take the amount once for the line); it goes out by itself at the heartbeat of the store upgraded;"
			+ " storesTooOld names the stores that do not receive it; the same amount once for the line goes to every store")
	void amountPerPieceToTheStoresThatKnowIt() throws Exception {
		a.setAppVersion("3.12.0");
		a.setOwnerPromotions("HEAD_OFFICE");
		b.setAppVersion("3.11.0");
		b.setOwnerPromotions("HEAD_OFFICE");
		Promotion perPiece = promotionService.save(amount("PIECE", true));
		Promotion once = promotionService.save(amount("ONCE", null));
		assertEquals(Boolean.TRUE, perPiece.getDiscountPerPiece());
		assertTrue(HoPromotionService.needs312(perPiece));
		assertFalse(HoPromotionService.needs312(once));

		Map<String, JsonNode> copies = service.load(a, Arrays.asList("PIECE", "ONCE"));
		assertEquals(2, copies.size());
		assertTrue(copies.get("PIECE").get("discountPerPiece").asBoolean());
		assertEquals(5.0, copies.get("PIECE").get("discountAmount").asDouble());
		assertFalse(copies.get("ONCE").has("discountPerPiece"), "the JSON of before");
		assertEquals(Collections.singletonList("ONCE"), codes(pull(b, "")));
		assertEquals(1, service.load(b, Arrays.asList("PIECE", "ONCE")).size());
		assertEquals("[RS02 3.11.0]", service.getTargets(perPiece.getId()).getStoresTooOld().stream()
				.map(s -> s.getCode() + " " + s.getAppVersion()).collect(Collectors.toList()).toString());
		assertNull(service.getTargets(once.getId()).getStoresTooOld());

		StoreService storeService = new StoreService();
		inject(storeService, StoreService.class, "storeRepository", storeRepository());
		inject(storeService, StoreService.class, "hoPromotions",
				new StaticListableBeanFactory(Collections.singletonMap("promotions", service))
						.getBeanProvider(HoPromotionService.class));
		beat(storeService, b, "3.11.0", "LOCAL", null);
		CopiesDownAnswerDTO answer = pull(b, "");
		assertEquals(Collections.singletonList("ONCE"), codes(answer));
		beat(storeService, b, "3.12.0", "LOCAL", null); // upgraded
		answer = pull(b, answer.getCursor());
		assertEquals(Collections.singletonList("PIECE"), codes(answer));
		assertTrue(answer.getRemoved().isEmpty());
		beat(storeService, b, "3.11.0", "LOCAL", null); // the WAR of before put back
		answer = pull(b, answer.getCursor());
		assertTrue(answer.getRecords().isEmpty());
		assertEquals(Collections.singletonList("PIECE"), answer.getRemoved());
	}

	@Test
	@DisplayName("3.12.0, the linked offers: an offer goes with its parts to a store of 3.12.0; an older store gets it as removed (it"
			+ " does not know the scope); storesTooOld names the stores that do not receive it")
	void linkedOfferToTheStoresThatKnowIt() throws Exception {
		a.setAppVersion("3.12.0");
		a.setOwnerPromotions("HEAD_OFFICE");
		b.setAppVersion("3.11.0");
		b.setOwnerPromotions("HEAD_OFFICE");
		Promotion body = promotion(null, "LIE");
		body.setScope(PromotionScope.LINKED);
		body.setDiscountPercentage(50.0);
		body.setMinimumQuantity(2);
		body.setGiftLabel("un article à -50 %");
		body.setParts(new java.util.HashSet<>(Arrays.asList(
				new com.digithink.zsretail.core.model.PromotionPart(com.digithink.zsretail.core.model.enumeration.PromotionPartRole.BUY, com.digithink.zsretail.core.model.enumeration.PromotionPartLevel.ITEM_FAMILY, "FA"),
				new com.digithink.zsretail.core.model.PromotionPart(com.digithink.zsretail.core.model.enumeration.PromotionPartRole.GIFT, com.digithink.zsretail.core.model.enumeration.PromotionPartLevel.NAV_ITEM, "N-1"))));
		Promotion offer = promotionService.save(body);
		Promotion once = promotionService.save(amount("ONCE", null));
		assertTrue(Promotion.isLinked(offer));
		assertTrue(HoPromotionService.needs312(offer));

		Map<String, JsonNode> copies = service.load(a, Arrays.asList("LIE", "ONCE"));
		assertEquals(2, copies.size());
		assertEquals("LINKED", copies.get("LIE").get("scope").asText());
		assertEquals("LINKED_OFFER", copies.get("LIE").get("promotionType").asText());
		assertEquals("[{\"part\":\"BUY\",\"level\":\"ITEM_FAMILY\",\"code\":\"FA\"},{\"part\":\"GIFT\",\"level\":\"NAV_ITEM\",\"code\":\"N-1\"}]",
				copies.get("LIE").get("parts").toString());
		assertEquals("un article à -50 %", copies.get("LIE").get("giftLabel").asText());
		assertFalse(copies.get("ONCE").has("parts"), "the JSON of before");
		assertFalse(copies.get("ONCE").has("giftLabel"));
		assertEquals(Collections.singletonList("ONCE"), codes(pull(b, "")));
		assertEquals(1, service.load(b, Arrays.asList("LIE", "ONCE")).size());
		assertEquals("[RS02 3.11.0]", service.getTargets(offer.getId()).getStoresTooOld().stream()
				.map(s -> s.getCode() + " " + s.getAppVersion()).collect(Collectors.toList()).toString());
		assertEquals(Arrays.asList("LIE", "ONCE"), codes(pull(a, "")).stream().sorted().collect(Collectors.toList()));
	}

	/** 5 off on all the items, on each piece or once for the line. */
	private static Promotion amount(String code, Boolean perPiece) {
		Promotion body = promotion(null, code);
		body.setScope(PromotionScope.ALL_ITEMS);
		body.setBenefitType(PromotionBenefitType.FIXED_DISCOUNT);
		body.setDiscountPercentage(null);
		body.setDiscountAmount(5.0);
		body.setDiscountPerPiece(perPiece);
		return body;
	}

	private static String without(PromotionTargetsDTO view) {
		return view.getStoresWithoutExtra().stream().map(s -> s.getCode() + " " + s.getAppVersion())
				.collect(Collectors.toList()).toString();
	}

	private static final String LEVELS = "0f3c1f7e-8f4e-4a53-9a39-52f3e8f0a111,7b1d7a1c-2c55-4a0e-8f55-0c6a2f9be222";

	private static Store uses(Store store, String version, String loyaltyOwner, Boolean loyaltyEnabled) {
		store.setAppVersion(version);
		store.setOwnerLoyalty(loyaltyOwner);
		store.setLoyaltyEnabled(loyaltyEnabled);
		return store;
	}

	/** The promotion saved for the loyalty members; levels "" for every member. */
	private void members(Promotion saved, String code, String levels) throws Exception {
		Promotion body = promotion(saved.getId(), code);
		body.setMemberOnly(true);
		body.setMemberLevelKeys(levels.isEmpty() ? null : levels);
		promotionService.save(body);
	}

	private static void beat(StoreService storeService, Store store, String version, String loyaltyOwner,
			Boolean loyaltyEnabled) {
		HeadOfficeHeartbeatDTO heartbeat = new HeadOfficeHeartbeatDTO(version,
				Collections.singletonMap("LOYALTY", loyaltyOwner), Collections.emptyList());
		heartbeat.setLoyaltyEnabled(loyaltyEnabled);
		storeService.recordContact(store.getId(), heartbeat, java.time.LocalDateTime.now());
	}

	@Test
	@DisplayName("3.6.0, D4: a reserved promotion is never copied without its convention's code (it would travel as public)")
	void neverACopyWithoutItsCode() {
		Promotion reserved = promotion(5L, "R1");
		reserved.setConventionId(7L);
		IllegalStateException refused = assertThrows(IllegalStateException.class, () -> PromotionCopyDTO.of(reserved));
		assertTrue(refused.getMessage().contains("R1"));
	}

	@Test
	@DisplayName("3.6.0, D4: which versions receive a reserved promotion: 3.6.0 or later; older, unknown or unreadable, none")
	void versions() {
		for (String yes : new String[] { "3.6.0", "3.6.1", "3.7.0", "4.0.0", "3.6", " 3.6.0 ", "3.6.0-SNAPSHOT", "v3.6.0",
				"3.10.0" }) {
			assertTrue(HoPromotionService.receivesReserved(yes), yes);
		}
		for (String no : new String[] { "3.5.0", "3.5.9", "2.9.9", "1.12.0", "3", "", "  ", "unknown", null }) {
			assertFalse(HoPromotionService.receivesReserved(no), String.valueOf(no));
		}
	}

	@Test
	@DisplayName("3.6.0, D4: a store whose version just reached 3.6.0 gets its reserved promotions recorded again (the"
			+ " public ones and those of other stores not)")
	void reservedRecordedAgainForAStoreUpgraded() throws Exception {
		service.setConventions(conventions(Collections.singletonMap(7L, "MIN-SANTE")));
		b.setAppVersion("3.5.0");
		Promotion forAll = create("R-ALL");
		Promotion reserved = promotion(forAll.getId(), "R-ALL");
		reserved.setConventionId(7L);
		promotionService.save(reserved);
		Promotion forA = createFor("R-A", a.getId());
		Promotion onlyA = promotion(forA.getId(), "R-A");
		onlyA.setConventionId(7L);
		promotionService.save(onlyA);
		create("PUBLIC");
		CopiesDownAnswerDTO before = pull(b, "");
		assertTrue(codes(before).contains("PUBLIC"));
		assertTrue(before.getRemoved().contains("R-ALL"), "older: removed");

		b.setAppVersion("3.6.0"); // the heartbeat saved it
		service.reservedForStore(b.getId());
		CopiesDownAnswerDTO after = pull(b, before.getCursor());
		assertEquals(Collections.singletonList("R-ALL"), codes(after), "only its reserved ones");
		assertTrue(after.getRemoved().isEmpty());
		assertNothing(pull(a, pull(a, "").getCursor()));
	}

	@Test
	@DisplayName("Payload: codes only (item, group items sorted, benefit item), never a database id")
	void payloadByCodes() throws Exception {
		Promotion p = promotion(null, "Q1");
		p.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		p.setScope(PromotionScope.ITEM_GROUP);
		p.getGroupItems().add(item(501L, "I-B"));
		p.getGroupItems().add(item(502L, "I-A"));
		p.setGetItem(item(503L, "I-GIFT"));
		p.setMinimumQuantity(2);
		promotionService.save(p);
		JsonNode copy = pull(a, "").getRecords().get(0);
		assertEquals("[\"I-A\",\"I-B\"]", copy.get("groupItemCodes").toString());
		assertEquals("I-GIFT", copy.get("getItemCode").asText());
		assertTrue(copy.get("itemCode").isNull());
		Iterator<String> names = copy.fieldNames();
		while (names.hasNext()) {
			String name = names.next();
			assertFalse(name.equals("id") || name.endsWith("Id"), name);
		}
		assertFalse(copy.toString().contains("501"), "no item id");
		assertTrue(copy.get("navItemNo").isNull(), "no ERP item number target: null, as a copy of before reads");
		assertEquals("[]", copy.get("groupNavItemNos").toString());
	}

	@Test
	@DisplayName("3.1.0 (ZEN) payload: the ERP item number targets as they are, a group's sorted")
	void payloadNavTargets() throws Exception {
		Promotion item = promotion(null, "NAV1");
		item.setScope(PromotionScope.ITEM);
		item.setNavItemNo("N1");
		promotionService.save(item);
		Promotion group = promotion(null, "NAV2");
		group.setScope(PromotionScope.ITEM_GROUP);
		group.getGroupNavItemNos().addAll(Arrays.asList("N3", "N2"));
		promotionService.save(group);

		Map<String, JsonNode> byCode = new HashMap<>();
		pull(a, "").getRecords().forEach(record -> byCode.put(record.get("code").asText(), record));
		assertEquals("N1", byCode.get("NAV1").get("navItemNo").asText());
		assertTrue(byCode.get("NAV1").get("itemCode").isNull());
		assertEquals("[\"N2\",\"N3\"]", byCode.get("NAV2").get("groupNavItemNos").toString());
		assertEquals("[]", byCode.get("NAV2").get("groupItemCodes").toString());
	}

	@Test
	@DisplayName("Targets: empty list, unknown store and unknown promotion refused; get and list; create with every store")
	void targetRequests() throws Exception {
		Promotion p = create("P1");
		IllegalArgumentException empty = assertThrows(IllegalArgumentException.class,
				() -> service.setTargets(p.getId(), targets(false)));
		assertEquals(HoPromotionService.LIST_REQUIRED, empty.getMessage());
		assertThrows(IllegalArgumentException.class, () -> service.setTargets(p.getId(), null));
		IllegalArgumentException unknown = assertThrows(IllegalArgumentException.class,
				() -> service.setTargets(p.getId(), targets(false, a.getId(), 9L)));
		assertEquals("Unknown store id(s): [9]", unknown.getMessage());
		assertThrows(NoSuchElementException.class, () -> service.setTargets(999L, targets(true)));
		assertThrows(NoSuchElementException.class, () -> service.getTargets(999L));
		assertTrue(targetRows.isEmpty(), "nothing written");

		a.setOwnerPromotions("LOCAL"); // task 3.6: RS01 reported it owns its promotions
		service.setTargets(p.getId(), targets(false, b.getId(), a.getId()));
		PromotionTargetsDTO view = service.getTargets(p.getId());
		assertEquals("LOCAL", view.getStores().get(0).getOwnership().get("PROMOTIONS"),
				"task 3.6: accepted, and shown as owning its promotions");
		assertNull(view.getStores().get(1).getOwnership(), "RS02 reported nothing: unknown");
		assertFalse(view.getAllStores());
		assertEquals(Arrays.asList(1L, 2L), view.getStoreIds());
		assertEquals(Arrays.asList("RS01", "RS02"),
				view.getStores().stream().map(PromotionTargetsDTO.StoreOptionDTO::getCode).collect(Collectors.toList()));
		Promotion q = create("Q1");
		List<PromotionTargetsDTO> list = service.listTargets();
		assertEquals(2, list.size());
		assertTrue(list.stream().anyMatch(t -> t.getPromotionId().equals(q.getId()) && t.getAllStores()));

		PromotionWithTargetsDTO body = new PromotionWithTargetsDTO();
		body.setPromotion(promotion(null, "ALL1"));
		Map<String, Object> created = service.createWithTargets(body);
		assertTrue(((PromotionTargetsDTO) created.get("targets")).getAllStores(), "no targets given: every store");
		assertThrows(IllegalArgumentException.class, () -> service.createWithTargets(new PromotionWithTargetsDTO()));
	}

	@Test
	@DisplayName("Usage count on a head office: tickets and lines of every store with the code; lock and delete refusal follow it")
	void networkUsageCount() throws Exception {
		Promotion p = create("P1");
		assertEquals(0, promotionService.getUsageCount(p.getId()));
		tickets.put("P1", new long[] { 2, 3 });
		assertEquals(5, promotionService.getUsageCount(p.getId()));
		assertEquals(0, promotionService.getLocalUsageCount(p.getId()), "a head office never sells");

		Promotion changed = promotion(p.getId(), "P1");
		changed.setDiscountPercentage(50.0);
		IllegalStateException locked = assertThrows(IllegalStateException.class,
				() -> promotionService.validateUpdateAllowed(p.getId(), changed));
		assertTrue(locked.getMessage().startsWith("Promotion has been used in 5 sale(s)"), locked.getMessage());
		Promotion renamedOnly = promotion(p.getId(), "P1");
		renamedOnly.setName("Other name");
		promotionService.validateUpdateAllowed(p.getId(), renamedOnly);
	}

	@Test
	@DisplayName("Startup backfill: promotions made before step 3 reach their stores")
	void backfill() throws Exception {
		Promotion old = promotion(null, "OLD");
		old.setId(nextId++);
		promotions.put(old.getId(), old);
		HoPromotionStore row = new HoPromotionStore();
		row.setPromotionId(old.getId());
		row.setStoreId(a.getId());
		targetRows.add(row);
		feed.initialise();
		assertEquals(Collections.singletonList("OLD"), codes(pull(a, "")));
		assertNothing(pull(b, ""));
	}

	@Test
	@DisplayName("L2 fix: a store kept in a changed list keeps its row; never a delete and an insert of the same key in one transaction")
	void storeKeptInChangedList() throws Exception {
		Promotion p = createFor("P1", a.getId());
		newTransaction();
		HoPromotionStore rowOfA = targetRows.get(0);
		service.setTargets(p.getId(), targets(false, a.getId(), b.getId()));
		newTransaction();
		assertEquals(2, targetRows.size());
		assertTrue(targetRows.contains(rowOfA) && targetRows.stream().anyMatch(r -> r == rowOfA), "A's row kept, not re-inserted");
		service.setTargets(p.getId(), targets(false, b.getId()));
		newTransaction();
		assertEquals(Collections.singletonList(b.getId()),
				targetRows.stream().map(HoPromotionStore::getStoreId).collect(Collectors.toList()));
		service.setTargets(p.getId(), targets(false, a.getId(), b.getId()));
		newTransaction();
		service.setTargets(p.getId(), targets(true));
		assertTrue(targetRows.isEmpty(), "every store: no row");
	}

	private void newTransaction() {
		pendingDeletes.clear();
	}

	// ─── Stubs ────────────────────────────────────────────────────

	/** An item of the head office catalogue: a group is loaded from it by id at save (3.1.0). */
	private Item item(Long id, String code) {
		Item item = new Item();
		item.setId(id);
		item.setItemCode(code);
		item.setName(code);
		catalogue.items.put(id, item);
		return item;
	}

	private PromotionRepository promotionRepository() {
		return InMemoryDownTables.proxy(PromotionRepository.class, (method, args) -> {
			switch (method) {
				case "findById":
					return Optional.ofNullable(promotions.get(args[0]));
				case "findByCode":
					return promotions.values().stream().filter(p -> p.getCode().equals(args[0])).findFirst();
				case "findByCodeIn":
					Collection<?> codes = (Collection<?>) args[0];
					return promotions.values().stream().filter(p -> codes.contains(p.getCode()))
							.collect(Collectors.toList());
				case "findAll":
					return new ArrayList<>(promotions.values());
				case "save":
					Promotion saved = (Promotion) args[0];
					if (saved.getId() == null) {
						saved.setId(nextId++);
					}
					promotions.put(saved.getId(), saved);
					return saved;
				case "deleteById":
					promotions.remove(args[0]);
					return null;
				case "countUsages":
					return 0L;
				default:
					throw new UnsupportedOperationException(method);
			}
		});
	}

	private HoPromotionStoreRepository targetRepository() {
		return InMemoryDownTables.proxy(HoPromotionStoreRepository.class, (method, args) -> {
			switch (method) {
				case "findByPromotionId":
					return targetRows.stream().filter(r -> r.getPromotionId().equals(args[0])).collect(Collectors.toList());
				case "findByPromotionIdIn":
					Collection<?> ids = (Collection<?>) args[0];
					return targetRows.stream().filter(r -> ids.contains(r.getPromotionId())).collect(Collectors.toList());
				case "save":
					HoPromotionStore saved = (HoPromotionStore) args[0];
					List<HoPromotionStore> holdingKey = new ArrayList<>(targetRows);
					holdingKey.addAll(pendingDeletes);
					if (holdingKey.stream().anyMatch(r -> r != saved && r.getPromotionId().equals(saved.getPromotionId())
							&& r.getStoreId().equals(saved.getStoreId()))) {
						throw new IllegalStateException("Violation of UNIQUE KEY constraint 'uk_ho_promotion_store'");
					}
					targetRows.add(saved);
					return saved;
				case "deleteAll":
					for (Object row : (Iterable<?>) args[0]) {
						targetRows.removeIf(r -> r == row);
						pendingDeletes.add((HoPromotionStore) row);
					}
					return null;
				default:
					throw new UnsupportedOperationException(method);
			}
		});
	}

	private StoreRepository storeRepository() {
		return InMemoryDownTables.proxy(StoreRepository.class, (method, args) -> {
			if ("findAll".equals(method)) { // 3.11.0: every store, for the ones without the extra
				return new ArrayList<>(stores.values());
			}
			if ("findAllById".equals(method)) {
				List<Store> found = new ArrayList<>();
				for (Object id : (Iterable<?>) args[0]) {
					if (stores.containsKey(id)) {
						found.add(stores.get(id));
					}
				}
				return found;
			}
			if ("findReported".equals(method)) {
				Store store = stores.get(args[0]);
				return Collections.singletonList(
						new Object[] { store.getAppVersion(), store.getOwnerLoyalty(), store.getLoyaltyEnabled() });
			}
			if ("updateContact".equals(method)) {
				uses(stores.get(args[0]), (String) args[2], (String) args[6], (Boolean) args[9]);
				return 1;
			}
			throw new UnsupportedOperationException(method);
		});
	}

	private HoTicketRepository ticketRepository() {
		return InMemoryDownTables.proxy(HoTicketRepository.class, (method, args) -> {
			long[] counts = tickets.getOrDefault(args[0], new long[2]);
			switch (method) {
				case "countByPromotionCode":
					return counts[0];
				case "countLinesByPromotionCode":
					return counts[1];
				default:
					throw new UnsupportedOperationException(method);
			}
		});
	}

	private static void inject(Object target, Class<?> declaringClass, String fieldName, Object value) throws Exception {
		Field field = declaringClass.getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(target, value);
	}
}
