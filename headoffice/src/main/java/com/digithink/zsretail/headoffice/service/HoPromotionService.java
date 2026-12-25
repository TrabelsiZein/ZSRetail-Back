package com.digithink.zsretail.headoffice.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import javax.persistence.criteria.Root;
import javax.persistence.criteria.Subquery;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.link.dto.PromotionCopyDTO;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.model.enumeration.DataOwner;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.service.PromotionHeadOfficeHooks;
import com.digithink.zsretail.core.service.PromotionService;
import com.digithink.zsretail.core.service.PromotionStepsRule;
import com.digithink.zsretail.core.service.PromotionTargetRule;
import com.digithink.zsretail.headoffice.dto.PromotionTargetsDTO;
import com.digithink.zsretail.headoffice.dto.PromotionWithTargetsDTO;
import com.digithink.zsretail.headoffice.model.HoPromotionStore;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.HoPromotionStoreRepository;
import com.digithink.zsretail.headoffice.repository.HoTicketRepository;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * Head office plan, task 3.3: the promotions of a head office on the copies down mechanism. Target stores per
 * promotion (every store by default, or a list, in ho_promotion_store), the copies by codes for each store, the change
 * of every save, delete and target change, and the usage count of the whole network (the tickets received from the
 * stores). Head office only. See docs/modules/head-office.md, "Promotions owned by the head office".
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
public class HoPromotionService implements DownDomainProvider, PromotionHeadOfficeHooks {

	/** The copies: dates as ISO strings (2026-10-03, 10:00:00). */
	static final ObjectMapper COPY_MAPPER = new ObjectMapper().registerModule(new JavaTimeModule())
			.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

	static final String LIST_REQUIRED = "Choose every store, or at least one store.";

	private final PromotionRepository promotions;
	private final HoPromotionStoreRepository targets;
	private final StoreRepository stores;
	private final HoTicketRepository tickets;

	/** Looked up at the call: the feed itself collects the providers, this one included. */
	private final Supplier<CopiesDownFeed> feed;
	private final Supplier<PromotionService> promotionService;

	/** True while {@link #createWithTargets} saves the promotion: its change is recorded once, with its targets. */
	private final ThreadLocal<Boolean> creating = new ThreadLocal<>();

	@Autowired
	public HoPromotionService(PromotionRepository promotions, HoPromotionStoreRepository targets,
			StoreRepository stores, HoTicketRepository tickets, ObjectProvider<CopiesDownFeed> feed,
			ObjectProvider<PromotionService> promotionService) {
		this(promotions, targets, stores, tickets, (Supplier<CopiesDownFeed>) feed::getObject,
				(Supplier<PromotionService>) promotionService::getObject);
	}

	/** With given collaborators: used by the tests. */
	public HoPromotionService(PromotionRepository promotions, HoPromotionStoreRepository targets,
			StoreRepository stores, HoTicketRepository tickets, Supplier<CopiesDownFeed> feed,
			Supplier<PromotionService> promotionService) {
		this.promotions = promotions;
		this.targets = targets;
		this.stores = stores;
		this.tickets = tickets;
		this.feed = feed;
		this.promotionService = promotionService;
	}

	// ─── Copies down ─────────────────────────────────────────────

	@Override
	public DataDomain getDomain() {
		return DataDomain.PROMOTIONS;
	}

	@Override
	public Map<String, JsonNode> load(Store store, List<String> codes) {
		List<Promotion> found = promotions.findByCodeIn(codes);
		Map<Long, StoreTargets> targetsById = targetsOf(found.stream().map(Promotion::getId).collect(Collectors.toList()));
		boolean reservedAllowed = receivesReserved(store.getAppVersion());
		boolean membersAllowed = receivesMembers(store.getAppVersion(), store.getOwnerLoyalty(), store.getLoyaltyEnabled());
		boolean targetsAllowed = receivesTargets(store.getAppVersion());
		boolean extraAllowed = receivesExtra(store.getAppVersion());
		boolean progressiveAllowed = receivesProgressive(store.getAppVersion());
		Map<Long, String> conventionCodes = reservedAllowed ? conventionCodesOf(found) : new HashMap<>();
		Map<String, JsonNode> copies = new LinkedHashMap<>();
		for (Promotion promotion : found) {
			if (!targetsById.get(promotion.getId()).includes(store.getId())) {
				continue;
			}
			// 3.10.0, B5: a promotion for loyalty members goes only to a store that understands it and uses the head office's
			// loyalty programme; to any other its code goes as removed, so a store never holds it as a promotion for everybody
			if (!membersAllowed && Promotion.isForMembers(promotion)) {
				continue;
			}
			// 3.10.0: a promotion on several targets, on a division or with a soldé condition goes only to a store that
			// understands them; to an older one its code goes as removed, so it never gives the benefit to other articles
			if (!targetsAllowed && needsTargets(promotion)) {
				continue;
			}
			// 3.12.0, topic 3: a progressive promotion goes only to a store that knows the kind; an older one could not read the
			// copy (an unknown benefit type) and would keep what it held under that code: its code goes as removed. Topic 4c: a
			// fixed amount per piece too: an older store would take it once for the line
			if (!progressiveAllowed && needs312(promotion)) {
				continue;
			}
			// 3.6.0, conventions step 6, part D4: a promotion reserved to a convention goes with its convention's code,
			// only to a store of 3.6.0 or later (decision 5: an older store would ignore the code and give the benefit
			// to everybody); an older store, a version not reported yet, or a convention not found: not loaded, its
			// code goes as removed, so a store never keeps it as a promotion for everybody
			if (promotion.getConventionId() != null) {
				String conventionCode = conventionCodes.get(promotion.getConventionId());
				if (conventionCode == null) {
					continue;
				}
				promotion.setConventionCode(conventionCode); // read only: the copy's code
			}
			PromotionCopyDTO copy = PromotionCopyDTO.of(promotion);
			// 3.11.0 (ZEN): never held back for its extra percentage: an older store gives the promotion alone
			copies.put(promotion.getCode(), COPY_MAPPER.valueToTree(extraAllowed ? copy : copy.withoutExtra()));
		}
		return copies;
	}

	/** 3.6.0, D4: the first version that understands a reserved promotion's copy (decision 5 of step 6). */
	static final int[] RESERVED_FROM_VERSION = { 3, 6, 0 };

	/**
	 * 3.6.0, D4: whether a store reporting this version (ho_store.app_version, from its heartbeat) may receive a
	 * promotion reserved to a convention: 3.6.0 or later. Unknown (no heartbeat yet) or unreadable: no.
	 */
	static boolean receivesReserved(String version) {
		return atLeast(version, RESERVED_FROM_VERSION);
	}

	/** 3.10.0, B5: the first version that understands the copy of a promotion for loyalty members. */
	static final int[] MEMBERS_FROM_VERSION = { 3, 10, 0 };

	/**
	 * 3.10.0, B5: whether a store may receive a promotion for loyalty members, from what its heartbeat reports (ho_store):
	 * version 3.10.0 or later, its loyalty the head office's (owner_loyalty) and switched on (loyalty_enabled). Anything
	 * unknown: no.
	 */
	static boolean receivesMembers(String version, String loyaltyOwner, Boolean loyaltyEnabled) {
		return atLeast(version, MEMBERS_FROM_VERSION) && DataOwner.HEAD_OFFICE.name().equals(loyaltyOwner)
				&& Boolean.TRUE.equals(loyaltyEnabled);
	}

	/** 3.10.0 (ZEN): the first version that understands several targets, a division and the soldé condition in a copy. */
	static final int[] TARGETS_FROM_VERSION = { 3, 10, 0 };

	/** 3.10.0: whether a store reporting this version may receive them; unknown (no heartbeat yet): no. */
	static boolean receivesTargets(String version) {
		return atLeast(version, TARGETS_FROM_VERSION);
	}

	/** 3.10.0: a promotion on several targets, on a division, or for the soldé articles only (or the others only). */
	static boolean needsTargets(Promotion promotion) {
		return promotion.getScope() == PromotionScope.DIVISION || promotion.getClearanceCondition() != null
				|| PromotionTargetRule.hasTargets(promotion);
	}

	/** 3.12.0, topic 3: the first version that knows a progressive promotion (PromotionBenefitType.PROGRESSIVE_DISCOUNT). */
	static final int[] PROGRESSIVE_FROM_VERSION = { 3, 12, 0 };

	/** 3.12.0: whether a store reporting this version may receive one; unknown (no heartbeat yet): no. */
	static boolean receivesProgressive(String version) {
		return atLeast(version, PROGRESSIVE_FROM_VERSION);
	}

	/**
	 * 3.12.0: a promotion a store older than 3.12.0 cannot price, held back from it (receivesProgressive): a progressive one
	 * (topic 3), a fixed amount per piece (topic 4c).
	 */
	static boolean needs312(Promotion promotion) {
		return PromotionStepsRule.progressive(promotion) || Promotion.isPerPiece(promotion) || Promotion.isLinked(promotion);
	}

	/** 3.11.0 (ZEN): whether a store reporting this version gets the extra percentage of its promotions; unknown: no. */
	static boolean receivesExtra(String version) {
		return Store.knowsPromotionExtra(version);
	}

	/** {@link Store#versionAtLeast}. */
	static boolean atLeast(String version, int[] first) {
		return Store.versionAtLeast(version, first);
	}

	/** 3.6.0, D4: the conventions of these promotions, id to code, in one query; none without the repository. */
	private Map<Long, String> conventionCodesOf(Collection<Promotion> found) {
		List<Long> ids = found.stream().map(Promotion::getConventionId).filter(java.util.Objects::nonNull).distinct()
				.collect(Collectors.toList());
		Map<Long, String> codes = new HashMap<>();
		if (!ids.isEmpty() && conventions != null) {
			conventions.findCodes(ids).forEach(row -> codes.put(((Number) row[0]).longValue(), (String) row[1]));
		}
		return codes;
	}

	/**
	 * 3.6.0, D4: a store whose reported version just reached 3.6.0 (StoreService.recordContact): every promotion reserved
	 * to a convention and addressed to it is recorded again for it, so its next pull brings them (it got them as removed
	 * while older). Inside the heartbeat's transaction.
	 */
	public void reservedForStore(Long storeId) {
		recordAgain(storeId, p -> p.getConventionId() != null);
	}

	/**
	 * 3.10.0, B5: a store that starts to receive the promotions for loyalty members, or stops (StoreService.recordContact,
	 * {@link #receivesMembers}): each one addressed to it is recorded again for it, so its next pull brings them, or their
	 * removal. Inside the heartbeat's transaction.
	 */
	public void membersForStore(Long storeId) {
		recordAgain(storeId, Promotion::isForMembers);
	}

	/**
	 * 3.10.0: a store whose reported version just reached 3.10.0, or went back (StoreService.recordContact): the promotions
	 * on several targets, on a division or with a soldé condition addressed to it, in the same way.
	 */
	public void targetsForStore(Long storeId) {
		recordAgain(storeId, HoPromotionService::needsTargets);
	}

	/**
	 * 3.11.0 (ZEN): a store whose reported version just reached 3.11.0 (StoreService.recordContact): the promotions with an
	 * extra percentage addressed to it, in the same way: it had them without it.
	 */
	public void extrasForStore(Long storeId) {
		recordAgain(storeId, p -> p.getExtraDiscountPercentage() != null);
	}

	/**
	 * 3.12.0, topic 3: a store whose reported version just reached 3.12.0, or went back (StoreService.recordContact): the
	 * progressive promotions addressed to it, in the same way: it had them as removed while older. Topic 4c: the fixed amounts
	 * per piece too (needs312).
	 */
	public void progressiveForStore(Long storeId) {
		recordAgain(storeId, HoPromotionService::needs312);
	}

	private void recordAgain(Long storeId, Predicate<Promotion> which) {
		List<Promotion> found = promotions.findAll().stream().filter(which).collect(Collectors.toList());
		if (found.isEmpty()) {
			return;
		}
		Map<Long, StoreTargets> targetsById = targetsOf(found.stream().map(Promotion::getId).collect(Collectors.toList()));
		StoreTargets store = StoreTargets.of(java.util.Collections.singletonList(storeId));
		for (Promotion promotion : found) {
			if (targetsById.get(promotion.getId()).includes(storeId)) {
				feed.get().recordChange(DataDomain.PROMOTIONS, promotion.getCode(), store);
			}
		}
	}

	/** 3.6.0, D4: the conventions' codes for the copies (core: on every head office); none in tests built without it. */
	private ConventionRepository conventions;

	@Autowired(required = false)
	public void setConventions(ConventionRepository conventions) {
		this.conventions = conventions;
	}

	@Override
	public Map<String, StoreTargets> currentTargets() {
		List<Promotion> all = promotions.findAll();
		Map<Long, StoreTargets> targetsById = targetsOf(all.stream().map(Promotion::getId).collect(Collectors.toList()));
		Map<String, StoreTargets> result = new LinkedHashMap<>();
		for (Promotion promotion : all) {
			result.put(promotion.getCode(), targetsById.get(promotion.getId()));
		}
		return result;
	}

	// ─── Hooks of PromotionService ───────────────────────────────

	@Override
	@Transactional
	public void afterSave(String previousCode, Promotion saved) {
		if (Boolean.TRUE.equals(creating.get())) {
			return;
		}
		StoreTargets current = targetsOf(saved.getId());
		if (previousCode != null && !previousCode.equals(saved.getCode())) {
			feed.get().recordChange(DataDomain.PROMOTIONS, previousCode, current); // the old code is removed
		}
		feed.get().recordChange(DataDomain.PROMOTIONS, saved.getCode(), current);
	}

	@Override
	@Transactional
	public void beforeDelete(Promotion promotion) {
		StoreTargets current = targetsOf(promotion.getId());
		List<HoPromotionStore> rows = targets.findByPromotionId(promotion.getId());
		if (!rows.isEmpty()) {
			targets.deleteAll(rows);
		}
		feed.get().recordChange(DataDomain.PROMOTIONS, promotion.getCode(), current);
	}

	/** 3.11.0: the filter "store" of the promotions list: no row at all (every store), or this store's. */
	@Override
	public Specification<Promotion> addressedTo(Long storeId) {
		return (root, query, cb) -> {
			Subquery<Long> withStores = query.subquery(Long.class);
			withStores.select(withStores.from(HoPromotionStore.class).get("promotionId"));
			Subquery<Long> itsOwn = query.subquery(Long.class);
			Root<HoPromotionStore> row = itsOwn.from(HoPromotionStore.class);
			itsOwn.select(row.get("promotionId")).where(cb.equal(row.get("storeId"), storeId));
			return cb.or(cb.not(root.get("id").in(withStores)), root.get("id").in(itsOwn));
		};
	}

	@Override
	public long networkUsageCount(String code) {
		if (code == null) {
			return 0;
		}
		return tickets.countByPromotionCode(code) + tickets.countLinesByPromotionCode(code);
	}

	// ─── Targets ─────────────────────────────────────────────────

	/** Every promotion with its targets, for the list page (without the stores' names). */
	public List<PromotionTargetsDTO> listTargets() {
		List<Promotion> all = promotions.findAll();
		Map<Long, StoreTargets> targetsById = targetsOf(all.stream().map(Promotion::getId).collect(Collectors.toList()));
		List<PromotionTargetsDTO> result = new ArrayList<>();
		for (Promotion promotion : all) {
			result.add(view(promotion, targetsById.get(promotion.getId()), false));
		}
		return result;
	}

	/**
	 * 3.11.0 (ZEN, point 5): the promotions of an item (PromotionService.ofItem) with their stores: allStores (no row in
	 * ho_promotion_store) or the stores named, code and name. What a store's version or loyalty keeps it from receiving is
	 * not looked at, as the list's filter by store. Two queries more: the rows, the stores.
	 */
	public List<com.digithink.zsretail.core.dto.PromotionOfItemDTO> ofItem(Long itemId, String navItemNo) {
		List<com.digithink.zsretail.core.dto.PromotionOfItemDTO> rows = promotionService.get().ofItem(itemId, navItemNo);
		if (rows.isEmpty()) {
			return rows;
		}
		Map<Long, StoreTargets> targetsById = targetsOf(rows.stream()
				.map(com.digithink.zsretail.core.dto.PromotionOfItemDTO::getPromotionId).collect(Collectors.toList()));
		java.util.Set<Long> named = new java.util.TreeSet<>();
		targetsById.values().forEach(t -> named.addAll(t.getStoreIds()));
		Map<Long, com.digithink.zsretail.core.dto.PromotionOfItemDTO.StoreDTO> storesById = new HashMap<>();
		if (!named.isEmpty()) {
			stores.findAllById(named).forEach(store -> storesById.put(store.getId(),
					new com.digithink.zsretail.core.dto.PromotionOfItemDTO.StoreDTO(store.getId(), store.getCode(),
							store.getName())));
		}
		for (com.digithink.zsretail.core.dto.PromotionOfItemDTO row : rows) {
			StoreTargets targets = targetsById.get(row.getPromotionId());
			row.setAllStores(targets.isAllStores());
			List<com.digithink.zsretail.core.dto.PromotionOfItemDTO.StoreDTO> list = new ArrayList<>();
			for (Long id : targets.getStoreIds()) {
				if (storesById.containsKey(id)) {
					list.add(storesById.get(id));
				}
			}
			list.sort((a, b) -> String.valueOf(a.getCode()).compareToIgnoreCase(String.valueOf(b.getCode())));
			row.setStores(list);
		}
		return rows;
	}

	/** One promotion's targets with the stores' code and name. Throws NoSuchElementException when unknown. */
	public PromotionTargetsDTO getTargets(Long promotionId) {
		Promotion promotion = promotions.findById(promotionId)
				.orElseThrow(() -> new NoSuchElementException("Not found"));
		return view(promotion, targetsOf(promotionId), true);
	}

	/**
	 * Changes a promotion's targets; the stores taken off get a removal, the stores added get the promotion. Unchanged
	 * targets record nothing. Throws NoSuchElementException (unknown promotion), IllegalArgumentException (empty list,
	 * unknown store).
	 */
	@Transactional
	public PromotionTargetsDTO setTargets(Long promotionId, PromotionTargetsDTO request) {
		Promotion promotion = promotions.findById(promotionId)
				.orElseThrow(() -> new NoSuchElementException("Not found"));
		StoreTargets wanted = parse(request == null ? null : request.getAllStores(),
				request == null ? null : request.getStoreIds(), false);
		StoreTargets old = targetsOf(promotionId);
		if (!old.equals(wanted)) {
			replaceRows(promotionId, wanted);
			feed.get().recordChange(DataDomain.PROMOTIONS, promotion.getCode(), old.union(wanted));
		}
		return view(promotion, wanted, true);
	}

	/**
	 * Creates a promotion with its targets in one transaction: no store outside the list ever receives it. Targets
	 * absent: every store. Throws IllegalArgumentException for invalid targets or an invalid promotion (as POST
	 * /promotion).
	 */
	@Transactional
	public Map<String, Object> createWithTargets(PromotionWithTargetsDTO request) throws Exception {
		if (request == null || request.getPromotion() == null) {
			throw new IllegalArgumentException("promotion is required");
		}
		StoreTargets wanted = parse(request.getAllStores(), request.getStoreIds(), true);
		Promotion promotion = request.getPromotion();
		promotion.setId(null);
		promotion.setOrigin(null);
		Promotion saved;
		creating.set(Boolean.TRUE);
		try {
			saved = promotionService.get().save(promotion);
		} finally {
			creating.remove();
		}
		replaceRows(saved.getId(), wanted);
		feed.get().recordChange(DataDomain.PROMOTIONS, saved.getCode(), wanted);
		Map<String, Object> answer = new LinkedHashMap<>();
		answer.put("promotion", saved);
		answer.put("targets", view(saved, wanted, true));
		return answer;
	}

	/**
	 * allStores true: every store. Otherwise the list, which must hold at least one existing store. Both absent: every
	 * store when {@code defaultAll}, refused otherwise.
	 */
	StoreTargets parse(Boolean allStores, List<Long> storeIds, boolean defaultAll) {
		if (Boolean.TRUE.equals(allStores)) {
			return StoreTargets.all();
		}
		StoreTargets list = StoreTargets.of(storeIds);
		if (list.getStoreIds().isEmpty()) {
			if (defaultAll && allStores == null) {
				return StoreTargets.all();
			}
			throw new IllegalArgumentException(LIST_REQUIRED);
		}
		Set<Long> known = new TreeSet<>();
		stores.findAllById(list.getStoreIds()).forEach(store -> known.add(store.getId()));
		Set<Long> unknown = new TreeSet<>(list.getStoreIds());
		unknown.removeAll(known);
		if (!unknown.isEmpty()) {
			throw new IllegalArgumentException("Unknown store id(s): " + unknown);
		}
		return list;
	}

	/**
	 * The rows of the stores taken off are deleted, the rows of the stores added are inserted, the others are kept. Never
	 * a delete and an insert of the same (promotion, store) in one transaction: Hibernate flushes the inserts before the
	 * deletes, so that would break uk_ho_promotion_store (found at L2: a store kept in a changed list).
	 */
	private void replaceRows(Long promotionId, StoreTargets wanted) {
		Set<Long> kept = new TreeSet<>();
		List<HoPromotionStore> takenOff = new ArrayList<>();
		for (HoPromotionStore row : targets.findByPromotionId(promotionId)) {
			if (wanted.getStoreIds().contains(row.getStoreId()) && kept.add(row.getStoreId())) {
				continue;
			}
			takenOff.add(row);
		}
		if (!takenOff.isEmpty()) {
			targets.deleteAll(takenOff);
		}
		for (Long storeId : wanted.getStoreIds()) {
			if (!kept.contains(storeId)) {
				HoPromotionStore row = new HoPromotionStore();
				row.setPromotionId(promotionId);
				row.setStoreId(storeId);
				targets.save(row);
			}
		}
	}

	StoreTargets targetsOf(Long promotionId) {
		List<Long> ids = new ArrayList<>();
		for (HoPromotionStore row : targets.findByPromotionId(promotionId)) {
			ids.add(row.getStoreId());
		}
		return ids.isEmpty() ? StoreTargets.all() : StoreTargets.of(ids);
	}

	/** The targets of each promotion, by id; every promotion of the list gets an entry. */
	private Map<Long, StoreTargets> targetsOf(Collection<Long> promotionIds) {
		Map<Long, List<Long>> rows = new HashMap<>();
		if (!promotionIds.isEmpty()) {
			for (HoPromotionStore row : targets.findByPromotionIdIn(promotionIds)) {
				rows.computeIfAbsent(row.getPromotionId(), id -> new ArrayList<>()).add(row.getStoreId());
			}
		}
		Map<Long, StoreTargets> result = new HashMap<>();
		for (Long id : promotionIds) {
			List<Long> storeIds = rows.get(id);
			result.put(id, storeIds == null ? StoreTargets.all() : StoreTargets.of(storeIds));
		}
		return result;
	}

	private PromotionTargetsDTO view(Promotion promotion, StoreTargets current, boolean withStores) {
		PromotionTargetsDTO dto = new PromotionTargetsDTO();
		dto.setPromotionId(promotion.getId());
		dto.setCode(promotion.getCode());
		dto.setAllStores(current.isAllStores());
		dto.setStoreIds(new ArrayList<>(current.getStoreIds()));
		if (withStores) {
			List<PromotionTargetsDTO.StoreOptionDTO> options = new ArrayList<>();
			if (!current.getStoreIds().isEmpty()) {
				stores.findAllById(current.getStoreIds()).forEach(store -> options.add(
						new PromotionTargetsDTO.StoreOptionDTO(store.getId(), store.getCode(), store.getName(),
								store.getActive(), store.getOwnership())));
			}
			options.sort((a, b) -> a.getCode().compareToIgnoreCase(b.getCode()));
			dto.setStores(options);
			if (promotion.getExtraDiscountPercentage() != null) {
				dto.setStoresWithoutExtra(withoutExtra(current));
			}
			if (needs312(promotion)) {
				dto.setStoresTooOld(tooOld(current));
			}
		}
		return dto;
	}

	/**
	 * 3.12.0, topic 3: the active stores among these that do not receive a progressive promotion, their version too old for the
	 * kind, by code. A store that has reported nothing is not in it, as for the extra.
	 */
	private List<PromotionTargetsDTO.StoreWithoutExtraDTO> tooOld(StoreTargets current) {
		List<Store> addressed = current.isAllStores() ? stores.findAll() : stores.findAllById(current.getStoreIds());
		return addressed.stream().filter(store -> !Boolean.FALSE.equals(store.getActive()) && store.getAppVersion() != null
				&& DataOwner.HEAD_OFFICE.name().equals(store.getOwnerPromotions()) && !receivesProgressive(store.getAppVersion()))
				.map(store -> new PromotionTargetsDTO.StoreWithoutExtraDTO(store.getId(), store.getCode(), store.getName(),
						store.getAppVersion()))
				.sorted((one, two) -> one.getCode().compareToIgnoreCase(two.getCode())).collect(Collectors.toList());
	}

	/** 3.11.0 (ZEN): the active stores among these that receive a promotion without its extra percentage, by code. */
	private List<PromotionTargetsDTO.StoreWithoutExtraDTO> withoutExtra(StoreTargets current) {
		List<Store> addressed = current.isAllStores() ? stores.findAll() : stores.findAllById(current.getStoreIds());
		return addressed.stream().filter(store -> !Boolean.FALSE.equals(store.getActive()) && store.isPromotionExtraIgnored())
				.map(store -> new PromotionTargetsDTO.StoreWithoutExtraDTO(store.getId(), store.getCode(), store.getName(),
						store.getAppVersion()))
				.sorted((one, two) -> one.getCode().compareToIgnoreCase(two.getCode())).collect(Collectors.toList());
	}
}
