package com.digithink.zsretail.core.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import javax.persistence.criteria.Predicate;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.convention.service.PromotionConventionRule;
import com.digithink.zsretail.core.dto.PromotionListFilter;
import com.digithink.zsretail.core.dto.PromotionListLine;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.PromotionTarget;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionClearance;
import com.digithink.zsretail.core.model.enumeration.PromotionKind;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.model.enumeration.RecordOrigin;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.repository._BaseRepository;

import lombok.extern.log4j.Log4j2;

@Service
@Log4j2
public class PromotionService extends _BaseService<Promotion, Long> {

	@Autowired
	private PromotionRepository promotionRepository;

	/** 3.1.0: the items of a group, loaded by id at save ({@link #loadGroupItems}). */
	@Autowired
	private ItemRepository itemRepository;

	/** Audit user of a promotion received from the head office (task 3.3). */
	public static final String HEAD_OFFICE_USER = "HEAD_OFFICE";

	/** Task 3.3: present on a head office only. */
	@Autowired
	private ObjectProvider<PromotionHeadOfficeHooks> headOfficeHooks;

	/** 3.6.0, conventions step 2, part B1: the rules of "Réservée à" (always present; null in the older unit tests). */
	@Autowired(required = false)
	private PromotionConventionRule conventionRule;

	public PromotionConventionRule getConventionRule() {
		return conventionRule;
	}

	/** 3.10.0, B2: the rules of a promotion for loyalty members (always present; null in the older unit tests). */
	@Autowired(required = false)
	private PromotionMemberRule memberRule;

	public PromotionMemberRule getMemberRule() {
		return memberRule;
	}

	/** 3.10.0: the rules of a promotion on several targets of a level (always present; null in the older unit tests). */
	@Autowired(required = false)
	private PromotionTargetRule targetRule;

	/** 3.12.0: promotion.new-offers.enabled (always present; null in the older unit tests: nothing is refused). */
	@Autowired(required = false)
	private ApplicationModeService mode;

	/** 3.12.0: whether an item is soldé, for the promotions of an item (always present; null in the older unit tests). */
	@Autowired(required = false)
	private PricingService pricingService;

	/**
	 * 3.12.0: these items' "soldé" as the till's (PricingService.solde): their discounts are read only when an item may have one
	 * and a promotion has the soldé condition; else the clearance price alone, without a query.
	 */
	private java.util.function.Predicate<Item> solde(List<Item> items) {
		if (pricingService != null && pricingService.mayDiscount() && promotionRepository.anyWithSoldeCondition() != null) {
			return pricingService.soldeToday(items);
		}
		return item -> LoyaltyEligibility.clearancePrice(item, item.getUnitPrice());
	}

	private Specification<Promotion> reaching(List<Item> items) {
		return PromotionsOfItem.reaching(items, solde(items));
	}

	@Override
	protected _BaseRepository<Promotion, Long> getRepository() {
		return promotionRepository;
	}

	public PromotionRepository getPromotionRepository() {
		return promotionRepository;
	}

	/** True for a promotion received from the head office (task 3.2); null origin means local. */
	public static boolean isFromHeadOffice(Promotion promotion) {
		return promotion.getOrigin() == RecordOrigin.HEAD_OFFICE;
	}

	/** Returns total number of sales lines + headers that reference this promotion. */
	public long getUsageCount(Long promotionId) {
		long local = promotionRepository.countUsages(promotionId);
		PromotionHeadOfficeHooks hooks = headOfficeHooks();
		if (hooks == null) {
			return local;
		}
		// Head office (task 3.3): it never sells, its count is the tickets of every store with this code
		return local + promotionRepository.findById(promotionId)
				.map(promotion -> hooks.networkUsageCount(promotion.getCode())).orElse(0L);
	}

	/** Usages in this store's own sales only (lines + headers), never the network count. */
	public long getLocalUsageCount(Long promotionId) {
		return promotionRepository.countUsages(promotionId);
	}

	/**
	 * Validates and normalizes the ITEM_GROUP target before delegating to the base save.
	 * ITEM_GROUP scope requires at least one group item and owns the target exclusively
	 * (single-target FKs are cleared); all other scopes must not carry group items.
	 * ALL_ITEMS scope carries no target at all (single-target FKs and group items cleared).
	 * On a head office (task 3.3) the stores of the promotion get the change.
	 */
	@Override
	@Transactional
	public Promotion save(Promotion promotion) throws Exception {
		PromotionCodeRule.check(promotion, promotion.getId() == null ? null
				: promotionRepository.findById(promotion.getId()).orElse(null)); // 3.13.1: 20 characters at most
		checkNewOffers(promotion.getId(), promotion); // 3.12.0
		loadGroupItems(promotion);
		if (targetRule != null) { // 3.10.0: several families, sub-families, sections or catégories
			targetRule.apply(promotion, promotion.getId() == null ? null
					: promotionRepository.findById(promotion.getId()).orElse(null));
		}
		applyClearance(promotion); // 3.10.0: the soldé condition
		normalise(promotion);
		PromotionStepsRule.apply(promotion); // 3.12.0, topic 3: the steps of a progressive promotion, its minimum quantity
		PromotionPerPieceRule.apply(promotion); // 3.12.0, topic 4c: a fixed amount per piece
		PromotionLinkedRule.apply(promotion); // 3.12.0: a linked offer's parts and benefit; no part for any other promotion
		// 3.6.0, conventions step 2, part B1: "Réservée à", its rules (PromotionConventionRule); the stored value kept
		// while convention.enabled is off
		if (conventionRule != null) {
			conventionRule.apply(promotion, promotion.getId() == null ? null
					: promotionRepository.findById(promotion.getId()).orElse(null));
		}
		// 3.10.0, B2: for loyalty members, after the convention's rule (never both)
		if (memberRule != null) {
			memberRule.apply(promotion, promotion.getId() == null ? null
					: promotionRepository.findById(promotion.getId()).orElse(null));
		}
		// 3.11.0 (ZEN): the extra discount, once the promotion is normalised; never locked (validateUpdateAllowed)
		PromotionExtraRule.apply(promotion, promotion.getId() == null ? null
				: promotionRepository.findById(promotion.getId()).orElse(null));
		PromotionLinkedRule.checkAllowed(promotion); // 3.12.0: a linked offer is public, without an extra
		PromotionHeadOfficeHooks hooks = headOfficeHooks();
		String previousCode = hooks == null || promotion.getId() == null ? null
				: promotionRepository.findById(promotion.getId()).map(Promotion::getCode).orElse(null);
		Promotion saved = super.save(promotion);
		if (hooks != null) {
			hooks.afterSave(previousCode, saved);
		}
		return saved;
	}

	/**
	 * 3.12.0, promotion.new-offers.enabled off: a promotion of a new kind, sent or stored, is refused (PromotionNewOffers), unless
	 * it is stored and sent back as it is with active false. A stored one sent as another kind is refused too: a caller that does
	 * not know "per piece" would make its amount one for the whole line.
	 */
	private void checkNewOffers(Long id, Promotion sent) {
		if (mode == null || mode.isPromotionNewOffersEnabled()) {
			return;
		}
		Promotion stored = id == null ? null : promotionRepository.findById(id).orElse(null);
		String kind = PromotionNewOffers.kindOf(sent);
		String storedKind = PromotionNewOffers.kindOf(stored);
		if (kind == null && storedKind == null) {
			return;
		}
		if (storedKind == null || !Boolean.FALSE.equals(sent.getActive()) || changed(stored, sent)) {
			throw PromotionNewOffers.refused(kind != null ? kind : storedKind);
		}
	}

	private boolean changed(Promotion stored, Promotion sent) {
		try {
			return otherChange(stored, sent) || !lockedChanges(stored, sent).isEmpty();
		} catch (ConventionException e) { // sent as the save's rules refuse it: not what is stored
			return true;
		}
	}

	/** A change of what stays free on a used promotion (validateUpdateAllowed), its state left out. */
	private static boolean otherChange(Promotion stored, Promotion sent) {
		boolean sameExtra = sent.getExtraDiscountPercentage() == null && sent.getExtraStartDate() == null
				&& sent.getExtraEndDate() == null // absent: kept (PromotionExtraRule)
				|| Objects.equals(stored.getExtraDiscountPercentage(), sent.getExtraDiscountPercentage())
						&& Objects.equals(stored.getExtraStartDate(), sent.getExtraStartDate())
						&& Objects.equals(stored.getExtraEndDate(), sent.getExtraEndDate());
		return !sameExtra || !Objects.equals(trimToNull(stored.getName()), trimToNull(sent.getName()))
				|| !Objects.equals(trimToNull(stored.getDescription()), trimToNull(sent.getDescription()))
				|| !Objects.equals(trimToNull(stored.getGiftLabel()), trimToNull(sent.getGiftLabel()))
				|| !Objects.equals(stored.getPriority(), sent.getPriority())
				|| !Objects.equals(stored.getStartDate(), sent.getStartDate())
				|| !Objects.equals(stored.getEndDate(), sent.getEndDate())
				|| !Objects.equals(trimToNull(stored.getDayOfWeek()), trimToNull(sent.getDayOfWeek()))
				|| !Objects.equals(stored.getTimeStart(), sent.getTimeStart())
				|| !Objects.equals(stored.getTimeEnd(), sent.getTimeEnd());
	}

	/** 3.10.0: the soldé condition set from what was sent and stored; refused on a ticket discount. */
	private void applyClearance(Promotion promotion) {
		PromotionClearance sent = promotion.getClearanceCondition();
		if (promotion.getScope() == PromotionScope.CART && sent != null && sent != PromotionClearance.ALL) {
			throw ConventionException.refused("PROMOTION_CLEARANCE_CART", "A discount on the whole ticket cannot be for the"
					+ " sale articles only, nor for the others only.");
		}
		Promotion stored = sent != null || promotion.getId() == null ? null
				: promotionRepository.findById(promotion.getId()).orElse(null);
		promotion.setClearanceCondition(wantedClearance(promotion, stored));
	}

	/** The soldé condition once saved: as sent (ALL is null), the stored one when absent, none on a ticket discount. */
	private static PromotionClearance wantedClearance(Promotion sent, Promotion stored) {
		PromotionClearance wanted = sent.getClearanceCondition() != null ? sent.getClearanceCondition()
				: stored == null ? null : stored.getClearanceCondition();
		return wanted == PromotionClearance.ALL || sent.getScope() == PromotionScope.CART ? null : wanted;
	}

	/**
	 * Task 3.3: saves a promotion received from the head office (the pull job, no user). Same normalisation as
	 * {@link #save}, without the "used promotion" lock (the head office decides); audit user {@value #HEAD_OFFICE_USER}.
	 */
	@Transactional
	public Promotion saveReceived(Promotion promotion) {
		normalise(promotion);
		if (promotion.getId() == null) {
			promotion.setCreatedBy(HEAD_OFFICE_USER);
			promotion.setCreatedAt(LocalDateTime.now());
		} else {
			promotion.setUpdatedBy(HEAD_OFFICE_USER);
			promotion.setUpdatedAt(LocalDateTime.now());
		}
		return promotionRepository.save(promotion);
	}

	/** On a head office (task 3.3) the stores of the promotion get a removal before it is deleted. */
	@Override
	@Transactional
	public void deleteById(Long id) {
		PromotionHeadOfficeHooks hooks = headOfficeHooks();
		if (hooks != null) {
			promotionRepository.findById(id).ifPresent(hooks::beforeDelete);
		}
		super.deleteById(id);
	}

	/**
	 * 3.1.0: the items of an ITEM_GROUP promotion, rebuilt from the distinct ids received and loaded from the database,
	 * so the group never depends on what the caller sent for each item ({@code { id }} only or a full item) nor on
	 * {@link Item} equality, which leaves out the id. An item without an id, or an id unknown here, is refused. Other
	 * scopes are left to {@link #normalise}, which empties their group.
	 */
	void loadGroupItems(Promotion promotion) {
		if (promotion.getScope() != PromotionScope.ITEM_GROUP || promotion.getGroupItems() == null
				|| promotion.getGroupItems().isEmpty()) {
			return;
		}
		Set<Long> ids = new LinkedHashSet<>();
		for (Item item : promotion.getGroupItems()) {
			if (item == null || item.getId() == null) {
				throw new IllegalArgumentException("Every item of an ITEM_GROUP promotion needs its id");
			}
			ids.add(item.getId());
		}
		Map<Long, Item> found = new LinkedHashMap<>();
		// 3.10.0: in parts, SQL Server takes 2,100 parameters at most (a group filled from Excel may hold more)
		List<Long> all = new ArrayList<>(ids);
		for (int from = 0; from < all.size(); from += 1000) {
			for (Item item : itemRepository.findAllById(all.subList(from, Math.min(from + 1000, all.size())))) {
				found.put(item.getId(), item);
			}
		}
		List<Long> unknown = ids.stream().filter(id -> !found.containsKey(id)).collect(Collectors.toList());
		if (!unknown.isEmpty()) {
			throw new IllegalArgumentException("Unknown item id(s) in the group: " + unknown);
		}
		// Loaded items: distinct item codes (unique column), so the set keeps each of them
		Set<Item> items = new LinkedHashSet<>();
		ids.forEach(id -> items.add(found.get(id)));
		promotion.setGroupItems(items);
	}

	/** The head office hooks; null on a store (no such bean) and in tests that do not set them. */
	private PromotionHeadOfficeHooks headOfficeHooks() {
		return headOfficeHooks == null ? null : headOfficeHooks.getIfAvailable();
	}

	/** The target normalisation of {@link #save}, also applied to a promotion received from the head office. */
	public void normalise(Promotion promotion) {
		// 3.12.0: a linked offer, sent by its scope or by its type: both, before the rules of the scope (its articles are its parts)
		if (PromotionLinkedRule.wanted(promotion)) {
			promotion.setScope(PromotionScope.LINKED);
			promotion.setPromotionType(PromotionType.LINKED_OFFER);
		}
		// 3.1.0 (ZEN): the NAV item number targets, trimmed, blank = none
		promotion.setNavItemNo(trimToNull(promotion.getNavItemNo()));
		promotion.setGetNavItemNo(trimToNull(promotion.getGetNavItemNo()));
		cleanNavItemNos(promotion);

		if (promotion.getScope() == PromotionScope.ITEM_GROUP) {
			if ((promotion.getGroupItems() == null || promotion.getGroupItems().isEmpty())
					&& promotion.getGroupNavItemNos().isEmpty()) {
				throw new IllegalArgumentException("An ITEM_GROUP promotion must target at least one item");
			}
			promotion.setItem(null);
			promotion.setItemFamily(null);
			promotion.setItemSubFamily(null);
			if (promotion.getGroupItems() == null) {
				promotion.setGroupItems(new HashSet<>());
			}
		} else {
			if (promotion.getGroupItems() == null) {
				// A null collection would be skipped by merge and could leave stale join rows
				promotion.setGroupItems(new HashSet<>());
			} else {
				promotion.getGroupItems().clear();
			}
			promotion.getGroupNavItemNos().clear();
		}

		// 3.1.0 (ZEN): an ITEM promotion targets one item row or one NAV item number (all its variants), never both;
		// only ITEM keeps a NAV item number (its lookup filters on the scope, this keeps the rows clean).
		if (promotion.getScope() == PromotionScope.ITEM) {
			if (promotion.getItem() != null && promotion.getNavItemNo() != null) {
				throw new IllegalArgumentException(
						"An ITEM promotion targets one item or one ERP item number (all its variants), not both");
			}
		} else {
			promotion.setNavItemNo(null);
		}

		// 3.10.0: several targets of the scope's level own it alone, as a group does; any other promotion keeps none. The
		// collection is never null (as groupItems: a null one would be skipped by merge)
		if (promotion.getTargets() == null) {
			promotion.setTargets(new LinkedHashSet<>());
		}
		promotion.getTargets().removeIf(target -> target.getLevel() != promotion.getScope()
				|| !PromotionTargetRule.LEVELS.contains(target.getLevel()));
		boolean several = !promotion.getTargets().isEmpty();
		if (several) {
			clearSingleTargets(promotion);
			promotion.setItemCategory(null);
			promotion.setItemSection(null);
		} else if (promotion.getScope() == PromotionScope.DIVISION) { // its targets are all it has (PromotionTargetRule)
			throw new IllegalArgumentException("A DIVISION promotion must target at least one division");
		}

		// ALL_ITEMS has no target. The per-item lookups match by FK without a scope filter,
		// so a leftover FK would make this promotion win at a more specific scope. 3.12.0: nor has a linked offer (its parts)
		if (promotion.getScope() == PromotionScope.ALL_ITEMS || promotion.getScope() == PromotionScope.LINKED) {
			promotion.setItem(null);
			promotion.setItemFamily(null);
			promotion.setItemSubFamily(null);
		}

		// 3.1.0 (ZEN): catégorie and section. Each of the two scopes needs its target and owns it alone (the item, family
		// and sub-family lookups have no scope filter: a leftover FK would match there); any other scope keeps neither.
		if (promotion.getScope() == PromotionScope.CATEGORY && !several) {
			if (promotion.getItemCategory() == null || promotion.getItemCategory().getId() == null) {
				throw new IllegalArgumentException("A CATEGORY promotion must target a catégorie");
			}
			clearSingleTargets(promotion);
		} else {
			promotion.setItemCategory(null);
		}
		if (promotion.getScope() == PromotionScope.SECTION && !several) {
			if (promotion.getItemSection() == null || promotion.getItemSection().getId() == null) {
				throw new IllegalArgumentException("A SECTION promotion must target a section");
			}
			clearSingleTargets(promotion);
		} else {
			promotion.setItemSection(null);
		}

		// Cross-product benefit target: only meaningful for quantity promotions;
		// "benefit on the same purchased product" is expressed as getItem = null.
		if (promotion.getPromotionType() != PromotionType.QUANTITY_PROMOTION) {
			promotion.setGetItem(null);
			promotion.setGetNavItemNo(null);
		} else if (promotion.getGetItem() != null && promotion.getScope() == PromotionScope.ITEM
				&& promotion.getItem() != null
				&& entityIdEqual(promotion.getGetItem(), promotion.getItem())) {
			promotion.setGetItem(null);
		}

		// 3.1.0 (ZEN): the benefit on one item or on every variant of an ERP item number, never both; "buy N of an ERP
		// item, get M of the same ERP item" is a same-item promotion (decision 6c), as getItem equal to item above
		if (promotion.getGetItem() != null && promotion.getGetNavItemNo() != null) {
			throw new IllegalArgumentException(
					"The benefit item is one item or one ERP item number (all its variants), not both");
		}
		if (promotion.getGetNavItemNo() != null && promotion.getScope() == PromotionScope.ITEM
				&& promotion.getGetNavItemNo().equals(promotion.getNavItemNo())) {
			promotion.setGetNavItemNo(null);
		}
	}

	/** Trimmed; null when blank. */
	private static String trimToNull(String value) {
		return value == null || value.trim().isEmpty() ? null : value.trim();
	}

	/**
	 * 3.1.0: the NAV item numbers of the group trimmed, without blanks or repeats, in the same collection (never null,
	 * as groupItems: a null collection would be skipped by merge).
	 */
	private static void cleanNavItemNos(Promotion promotion) {
		Set<String> values = promotion.getGroupNavItemNos();
		if (values == null) {
			promotion.setGroupNavItemNos(new HashSet<>());
			return;
		}
		Set<String> clean = navItemNos(values);
		if (!clean.equals(values)) {
			values.clear();
			values.addAll(clean);
		}
	}

	/** 3.1.0: NAV item numbers trimmed, without blanks or repeats; never null. */
	private static Set<String> navItemNos(Set<String> values) {
		Set<String> clean = new LinkedHashSet<>();
		if (values != null) {
			for (String value : values) {
				String no = trimToNull(value);
				if (no != null) {
					clean.add(no);
				}
			}
		}
		return clean;
	}

	/** The item, family and sub-family targets, cleared for a CATEGORY or SECTION promotion. */
	private static void clearSingleTargets(Promotion promotion) {
		promotion.setItem(null);
		promotion.setItemFamily(null);
		promotion.setItemSubFamily(null);
	}

	/**
	 * Validates that an update does not change locked fields when the promotion
	 * has already been used in sales. Throws IllegalStateException if violations found.
	 *
	 * Locked fields (when used): promotionType, benefitType, discountPercentage,
	 * discountAmount, freeQuantity, scope, item, itemFamily, itemSubFamily, itemCategory, itemSection (3.1.0),
	 * groupItems, getItem, navItemNo, groupNavItemNos, getNavItemNo (3.1.0), minimumQuantity, minimumAmount,
	 * requiresCode, code, conventionId (3.6.0: "Réservée à", as the save gives it),
	 * memberOnly, memberLevelKeys (3.10.0, as the save gives them), targets (3.10.0: adding or taking off one is refused),
	 * clearanceCondition (3.10.0, as the save gives it), progressiveSteps with what follows the last piece (3.12.0, as the
	 * save gives them: a return reads the steps of the sale), parts (3.12.0, a linked offer's, as the save gives them).
	 *
	 * Allowed fields (always): name, description, startDate, endDate, active,
	 * priority, timeStart, timeEnd, dayOfWeek.
	 */
	public void validateUpdateAllowed(Long promotionId, Promotion updated) {
		Promotion existing = findById(promotionId)
				.orElseThrow(() -> new IllegalArgumentException("Promotion not found: " + promotionId));
		checkNewOffers(promotionId, updated); // 3.12.0: its own refusal first, on a used promotion too

		long usageCount = getUsageCount(promotionId);
		if (usageCount == 0) return; // Never used — full edit allowed

		List<String> violations = lockedChanges(existing, updated);
		if (!violations.isEmpty()) {
			throw new IllegalStateException(
				"Promotion has been used in " + usageCount + " sale(s). Cannot modify: " + violations);
		}
	}

	/** The fields of {@link #validateUpdateAllowed} that the save would change. */
	private List<String> lockedChanges(Promotion existing, Promotion updated) {
		// 3.10.0: the target, or targets, as the save stores them, so the same ones sent the other way are no change
		if (targetRule != null) {
			targetRule.apply(updated, existing);
		}

		// 3.12.0: a linked offer as the save stores it (its scope and type, its one free piece, N), so the same one sent again
		// is no change
		if (PromotionLinkedRule.wanted(updated)) {
			PromotionLinkedRule.apply(updated);
		}

		List<String> violations = new ArrayList<>();

		if (!PromotionLinkedRule.partsOf(existing).equals(PromotionLinkedRule.partsOf(updated)))
			violations.add("parts"); // 3.12.0, the linked offers
		if (!Objects.equals(existing.getPromotionType(), updated.getPromotionType()))
			violations.add("promotionType");
		if (!Objects.equals(existing.getBenefitType(), updated.getBenefitType()))
			violations.add("benefitType");
		if (!Objects.equals(existing.getDiscountPercentage(), updated.getDiscountPercentage()))
			violations.add("discountPercentage");
		if (!Objects.equals(existing.getDiscountAmount(), updated.getDiscountAmount()))
			violations.add("discountAmount");
		if (!Objects.equals(PromotionPerPieceRule.wanted(existing), PromotionPerPieceRule.wanted(updated)))
			violations.add("discountPerPiece"); // 3.12.0, topic 4c
		if (!Objects.equals(existing.getFreeQuantity(), updated.getFreeQuantity()))
			violations.add("freeQuantity");
		if (!Objects.equals(existing.getScope(), updated.getScope()))
			violations.add("scope");
		if (!entityIdEqual(existing.getItem(), updated.getItem()))
			violations.add("item");
		if (!Objects.equals(trimToNull(existing.getNavItemNo()), trimToNull(updated.getNavItemNo())))
			violations.add("navItemNo");
		if (!navItemNos(existing.getGroupNavItemNos()).equals(navItemNos(updated.getGroupNavItemNos())))
			violations.add("groupNavItemNos");
		if (!entityIdEqual(existing.getItemFamily(), updated.getItemFamily()))
			violations.add("itemFamily");
		if (!entityIdEqual(existing.getItemCategory(), updated.getItemCategory()))
			violations.add("itemCategory");
		if (!entityIdEqual(existing.getItemSection(), updated.getItemSection()))
			violations.add("itemSection");
		if (!entityIdEqual(existing.getItemSubFamily(), updated.getItemSubFamily()))
			violations.add("itemSubFamily");
		if (!Objects.equals(targetsOf(existing), targetsOf(updated)))
			violations.add("targets");
		if (existing.getClearanceCondition() != wantedClearance(updated, existing))
			violations.add("clearanceCondition");
		if (!groupItemIdsEqual(existing.getGroupItems(), updated.getGroupItems()))
			violations.add("groupItems");
		if (!entityIdEqual(existing.getGetItem(), updated.getGetItem()))
			violations.add("getItem");
		if (!Objects.equals(trimToNull(existing.getGetNavItemNo()), trimToNull(updated.getGetNavItemNo())))
			violations.add("getNavItemNo");
		// 3.12.0, topic 3: a progressive promotion's minimum quantity is its steps' (the save sets it, whatever is sent)
		if (!Objects.equals(existing.getMinimumQuantity(), PromotionStepsRule.wantedMinimum(updated)))
			violations.add("minimumQuantity");
		if (!PromotionStepsRule.same(existing, updated))
			violations.add("progressiveSteps");
		if (!Objects.equals(existing.getMinimumAmount(), updated.getMinimumAmount()))
			violations.add("minimumAmount");
		if (!Objects.equals(existing.getRequiresCode(), updated.getRequiresCode()))
			violations.add("requiresCode");
		if (!Objects.equals(existing.getCode(), updated.getCode()))
			violations.add("code");
		// 3.6.0, conventions step 2: "Réservée à", as the save gives it (the stored value while the module is off)
		Long wantedConvention = conventionRule == null ? updated.getConventionId()
				: conventionRule.wanted(updated.getConventionId(), existing.getConventionId());
		if (!Objects.equals(existing.getConventionId(), wantedConvention))
			violations.add("conventionId");
		// 3.10.0, B2: for loyalty members, as the save gives it (a field absent keeps the stored one)
		if (PromotionMemberRule.wantedMembers(updated, existing) != Promotion.isForMembers(existing))
			violations.add("memberOnly");
		if (!PromotionMemberRule.wantedKeys(updated, existing).equals(PromotionMemberRule.keysOf(existing)))
			violations.add("memberLevelKeys");
		return violations;
	}

	/** 3.10.0: the targets of a promotion on several, as a plain set; empty for any other (its own column says it). */
	private static Set<PromotionTarget> targetsOf(Promotion promotion) {
		return PromotionTargetRule.hasTargets(promotion) ? new HashSet<>(promotion.getTargets()) : Collections.emptySet();
	}

	/** Compares two group-item sets by item IDs (order-independent; null == empty). */
	private boolean groupItemIdsEqual(Set<Item> a, Set<Item> b) {
		Set<Long> idsA = (a == null) ? Collections.emptySet()
				: a.stream().map(Item::getId).collect(Collectors.toSet());
		Set<Long> idsB = (b == null) ? Collections.emptySet()
				: b.stream().map(Item::getId).collect(Collectors.toSet());
		return idsA.equals(idsB);
	}

	private boolean entityIdEqual(Object a, Object b) {
		if (a == null && b == null) return true;
		if (a == null || b == null) return false;
		try {
			Object idA = a.getClass().getMethod("getId").invoke(a);
			Object idB = b.getClass().getMethod("getId").invoke(b);
			return Objects.equals(idA, idB);
		} catch (Exception e) {
			return Objects.equals(a, b);
		}
	}

	/**
	 * Get paginated promotions with optional full-text search.
	 * Results are ordered by priority DESC, then createdAt DESC.
	 */
	public Page<Promotion> findAllPaginated(int page, int size, String searchTerm) {
		return findAllPaginated(page, size, searchTerm, null);
	}

	/**
	 * The list page: active true = the active promotions (active null counts as active, as the page shows it), false =
	 * the inactive ones, null = all.
	 */
	public Page<Promotion> findAllPaginated(int page, int size, String searchTerm, Boolean active) {
		return findAllPaginated(page, size, searchTerm, active, null);
	}

	/**
	 * 3.6.0, conventions step 2, part F1: also by "Réservée à" (byConvention), null or blank for every promotion. The
	 * caller passes a convention's value only while the module is on (PromotionAPI).
	 */
	public Page<Promotion> findAllPaginated(int page, int size, String searchTerm, Boolean active, String convention) {
		PromotionListFilter filter = new PromotionListFilter();
		filter.setSearch(searchTerm);
		filter.setActive(active);
		filter.setConvention(convention);
		return findAllPaginated(page, size, filter);
	}

	/**
	 * 3.11.0: the list page with all its filters, each in the query, so that the pages and their total stay right. The id last
	 * in the order: promotions of the same priority and time (a copy, an import) keep their place from a page to the next.
	 */
	public Page<Promotion> findAllPaginated(int page, int size, PromotionListFilter filter) {
		Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "priority", "createdAt", "id"));
		Boolean active = filter.getActive();
		String convention = filter.getConvention();

		Specification<Promotion> spec = StringUtils.hasText(filter.getSearch()) ? buildSearchSpecification(filter.getSearch()) : null;
		if (active != null) {
			Specification<Promotion> byActive = (root, query, cb) -> active
					? cb.or(cb.isNull(root.get("active")), cb.isTrue(root.get("active")))
					: cb.isFalse(root.get("active"));
			spec = spec == null ? byActive : spec.and(byActive);
		}
		if (StringUtils.hasText(convention)) {
			Specification<Promotion> reserved = byConvention(convention);
			spec = spec == null ? reserved : spec.and(reserved);
		}
		for (Specification<Promotion> one : byFilter(filter)) {
			spec = spec == null ? one : spec.and(one);
		}
		return spec == null ? promotionRepository.findAll(pageable) : promotionRepository.findAll(spec, pageable);
	}

	/** 3.11.0: the period, the type, the target level, the conditions, the store and the item. */
	private List<Specification<Promotion>> byFilter(PromotionListFilter filter) {
		List<Specification<Promotion>> all = new ArrayList<>();
		LocalDate from = filter.getFrom();
		LocalDate to = filter.getTo();
		if (from != null && to != null && to.isBefore(from)) {
			throw new IllegalArgumentException("The end of the period is before its start");
		}
		if (from != null) { // an empty date of the promotion is no limit
			all.add((root, query, cb) -> cb.or(cb.isNull(root.get("endDate")),
					cb.greaterThanOrEqualTo(root.get("endDate"), from)));
		}
		if (to != null) {
			all.add((root, query, cb) -> cb.or(cb.isNull(root.get("startDate")),
					cb.lessThanOrEqualTo(root.get("startDate"), to)));
		}
		if (filter.getType() != null) {
			all.add((root, query, cb) -> cb.equal(root.get("promotionType"), filter.getType()));
		}
		if (filter.getKind() != null) { // 3.12.0
			all.add((root, query, cb) -> filter.getKind() == PromotionKind.PROGRESSIVE
					? cb.equal(root.get("benefitType"), PromotionBenefitType.PROGRESSIVE_DISCOUNT)
					: cb.equal(root.get("promotionType"), PromotionType.LINKED_OFFER));
		}
		if (filter.getScope() != null) {
			all.add((root, query, cb) -> cb.equal(root.get("scope"), filter.getScope()));
		}
		if (filter.getClearance() == PromotionClearance.ALL) {
			all.add((root, query, cb) -> cb.or(cb.isNull(root.get("clearanceCondition")),
					cb.equal(root.get("clearanceCondition"), PromotionClearance.ALL)));
		} else if (filter.getClearance() != null) {
			all.add((root, query, cb) -> cb.equal(root.get("clearanceCondition"), filter.getClearance()));
		}
		if (filter.getState() != null) {
			all.add(byState(filter.getState(), LocalDate.now()));
		}
		if (filter.getRequiresCode() != null) {
			all.add((root, query, cb) -> cb.equal(root.get("requiresCode"), filter.getRequiresCode()));
		}
		PromotionHeadOfficeHooks hooks = filter.getStoreId() == null ? null : headOfficeHooks();
		if (hooks != null) {
			all.add(hooks.addressedTo(filter.getStoreId()));
		}
		if (filter.getItemId() != null) {
			all.add(reaching(itemRepository.findById(filter.getItemId()).map(Collections::singletonList)
					.orElse(Collections.emptyList())));
		} else if (StringUtils.hasText(filter.getNavItemNo())) {
			String number = filter.getNavItemNo().trim();
			all.add(reaching(itemRepository.findAll(
					(Specification<Item>) (root, query, cb) -> cb.equal(root.get("navItemNo"), number))));
		}
		return all;
	}

	/**
	 * 3.11.0 (ZEN, point 5): the promotions in force or to come that reach an item (itemId; else every variant of an ERP item
	 * number, navItemNo), with their conditions (PromotionOfItemDTO; the convention's code shown); never what the till applies
	 * (a store's explanation, PromotionCalculationService.explainItemPromotions). In force first, then by start, priority,
	 * code. None for an unknown item. One query for the item(s), one for the promotions.
	 */
	public List<com.digithink.zsretail.core.dto.PromotionOfItemDTO> ofItem(Long itemId, String navItemNo) {
		List<Item> items;
		if (itemId != null) {
			items = itemRepository.findById(itemId).map(Collections::singletonList).orElse(Collections.emptyList());
		} else if (StringUtils.hasText(navItemNo)) {
			String number = navItemNo.trim();
			items = itemRepository.findAll((Specification<Item>) (root, query, cb) -> cb.equal(root.get("navItemNo"), number));
		} else {
			items = Collections.emptyList();
		}
		if (items.isEmpty()) {
			return new ArrayList<>();
		}
		LocalDate today = LocalDate.now();
		List<Promotion> found = promotionRepository.findAll(reaching(items)
				.and(PromotionsOfItem.inForceOrLater(today)));
		if (conventionRule != null) {
			conventionRule.label(found);
		}
		return found.stream().map(p -> com.digithink.zsretail.core.dto.PromotionOfItemDTO.of(p, today).linkedParts(p, items))
				.sorted(java.util.Comparator.comparing((com.digithink.zsretail.core.dto.PromotionOfItemDTO row) -> row.getState())
						.thenComparing(row -> row.getStartDate() != null ? row.getStartDate() : LocalDate.MIN)
						.thenComparing(row -> -(row.getPriority() != null ? row.getPriority() : 0))
						.thenComparing(row -> row.getCode() != null ? row.getCode() : ""))
				.collect(Collectors.toList());
	}

	/** 3.11.0: the state of the list's filter on a day (PromotionListFilter.State); active null is active, as the engine. */
	static Specification<Promotion> byState(PromotionListFilter.State state, LocalDate today) {
		return (root, query, cb) -> {
			javax.persistence.criteria.Predicate active = cb.or(cb.isNull(root.get("active")), cb.isTrue(root.get("active")));
			switch (state) {
			case CURRENT:
				return cb.and(active,
						cb.or(cb.isNull(root.get("startDate")), cb.lessThanOrEqualTo(root.get("startDate"), today)),
						cb.or(cb.isNull(root.get("endDate")), cb.greaterThanOrEqualTo(root.get("endDate"), today)));
			case UPCOMING:
				return cb.and(active, cb.greaterThan(root.get("startDate"), today));
			case ENDED:
				return cb.lessThan(root.get("endDate"), today);
			default:
				return cb.isFalse(root.get("active"));
			}
		};
	}

	/** 3.10.0 (ZEN): the page as the list shows it: how many items a group holds, not the items (PromotionListLine). */
	public Page<Promotion> forList(Page<Promotion> page) {
		List<Long> groups = page.getContent().stream().filter(p -> p.getScope() == PromotionScope.ITEM_GROUP)
				.map(Promotion::getId).collect(Collectors.toList());
		if (groups.isEmpty()) {
			return page;
		}
		Map<Long, Long> counts = promotionRepository.countGroups(groups).stream().collect(Collectors.toMap(
				row -> (Long) row[0], row -> ((Number) row[1]).longValue() + ((Number) row[2]).longValue()));
		return page.map(p -> p.getScope() == PromotionScope.ITEM_GROUP
				? new PromotionListLine(p, counts.getOrDefault(p.getId(), 0L)) : p);
	}

	/** 3.10.0, F3: the values of the list's filter that do not need the Conventions module: for everybody, for members. */
	public static boolean filterWithoutConventions(String value) {
		return value != null && ("public".equalsIgnoreCase(value.trim()) || "members".equalsIgnoreCase(value.trim()));
	}

	/**
	 * 3.6.0: "public" (for everybody: no convention, 3.10.0 nor for members), "reserved" (to any convention), 3.10.0, F3:
	 * "members" (for loyalty members), or a convention's id (its promotions: the convention page's Promotions tab). Another
	 * value: CONVENTION_PROMOTION_FILTER (400).
	 */
	static Specification<Promotion> byConvention(String convention) {
		String value = convention.trim();
		if ("public".equalsIgnoreCase(value)) {
			return (root, query, cb) -> cb.and(cb.isNull(root.get("conventionId")),
					cb.or(cb.isNull(root.get("memberOnly")), cb.isFalse(root.get("memberOnly"))));
		}
		if ("reserved".equalsIgnoreCase(value)) {
			return (root, query, cb) -> cb.isNotNull(root.get("conventionId"));
		}
		if ("members".equalsIgnoreCase(value)) {
			return (root, query, cb) -> cb.isTrue(root.get("memberOnly"));
		}
		if (value.matches("\\d{1,18}")) {
			long id = Long.parseLong(value);
			return (root, query, cb) -> cb.equal(root.get("conventionId"), id);
		}
		throw com.digithink.zsretail.core.convention.ConventionException.refused("CONVENTION_PROMOTION_FILTER",
				"Unknown filter of the promotions by convention '" + value + "': public, reserved, members or a convention's id.",
				"value", value);
	}

	/**
	 * Build search specification: searches across code, name, description,
	 * promotionType (enum match), scope (enum match), benefitType (enum match), and numeric fields.
	 */
	private Specification<Promotion> buildSearchSpecification(String searchTerm) {
		return (root, query, cb) -> {
			String pattern = "%" + searchTerm.toLowerCase() + "%";

			// String LIKE predicates
			Predicate codePredicate        = cb.like(cb.lower(root.get("code")),        pattern);
			Predicate namePredicate        = cb.like(cb.lower(root.get("name")),        pattern);
			Predicate descriptionPredicate = cb.like(cb.lower(root.get("description")), pattern);

			// Enum predicates (exact match on enum name or displayName)
			Predicate promotionTypePredicate = null;
			PromotionType matchedType = PromotionType.fromString(searchTerm.trim());
			if (matchedType != null) {
				promotionTypePredicate = cb.equal(root.get("promotionType"), matchedType);
			}

			Predicate scopePredicate = null;
			PromotionScope matchedScope = PromotionScope.fromString(searchTerm.trim());
			if (matchedScope != null) {
				scopePredicate = cb.equal(root.get("scope"), matchedScope);
			}

			Predicate benefitTypePredicate = null;
			PromotionBenefitType matchedBenefit = PromotionBenefitType.fromString(searchTerm.trim());
			if (matchedBenefit != null) {
				benefitTypePredicate = cb.equal(root.get("benefitType"), matchedBenefit);
			}

			// Numeric predicates
			Predicate discountPctPredicate = null;
			Predicate discountAmtPredicate = null;
			Predicate minQtyPredicate      = null;
			try {
				Double numericValue = Double.parseDouble(searchTerm);
				discountPctPredicate = cb.equal(root.get("discountPercentage"), numericValue);
				discountAmtPredicate = cb.equal(root.get("discountAmount"),     numericValue);
				minQtyPredicate      = cb.equal(root.get("minimumQuantity"),    numericValue.intValue());
			} catch (NumberFormatException e) {
				// Not a number — skip numeric predicates
			}

			// Base OR across string fields
			Predicate combined = cb.or(codePredicate, namePredicate, descriptionPredicate);

			if (promotionTypePredicate != null) combined = cb.or(combined, promotionTypePredicate);
			if (scopePredicate         != null) combined = cb.or(combined, scopePredicate);
			if (benefitTypePredicate   != null) combined = cb.or(combined, benefitTypePredicate);
			if (discountPctPredicate   != null) combined = cb.or(combined, discountPctPredicate);
			if (discountAmtPredicate   != null) combined = cb.or(combined, discountAmtPredicate);
			if (minQtyPredicate        != null) combined = cb.or(combined, minQtyPredicate);

			return combined;
		};
	}
}
