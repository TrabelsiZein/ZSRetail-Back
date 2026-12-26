package com.digithink.zsretail.core.service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.persistence.criteria.CriteriaBuilder;
import javax.persistence.criteria.CriteriaQuery;
import javax.persistence.criteria.Join;
import javax.persistence.criteria.JoinType;
import javax.persistence.criteria.Path;
import javax.persistence.criteria.Predicate;
import javax.persistence.criteria.Root;
import javax.persistence.criteria.Subquery;

import org.springframework.data.jpa.domain.Specification;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionClearance;
import com.digithink.zsretail.core.model.enumeration.PromotionPartLevel;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;

/**
 * 3.11.0 (docs/modules/promotion.md, "The promotions that reach an item"): the one query of the promotions that reach an
 * item, whatever their level, to be combined with any other condition (state, dates, store, reservation): the filter "item"
 * of the promotions list, and what needs the promotions of an item. The levels are read as the till's engine reads them
 * (PromotionCalculationService.readLevel, PromotionRepository.findActiveBy...): a change there changes here.
 * <p>
 * It answers which promotions concern the item, not which one the till applies: the most specific level, the priority, the
 * days and hours, the quantities, the promo code and the customer are not looked at. A ticket discount (scope CART) is on
 * the ticket, never on an item.
 */
public final class PromotionsOfItem {

	private PromotionsOfItem() {
	}

	/**
	 * The promotions that reach one of these items (one item, or every variant of an ERP item number); none: no promotion.
	 * solde: the item is soldé (PricingService.solde: the till's rule), for a promotion with the soldé condition.
	 */
	public static Specification<Promotion> reaching(Collection<Item> items, java.util.function.Predicate<Item> solde) {
		Map<List<Object>, List<Item>> alike = new LinkedHashMap<>();
		for (Item item : items) {
			alike.computeIfAbsent(levelsOf(item, solde), key -> new ArrayList<>()).add(item);
		}
		return (root, query, cb) -> {
			Predicate[] reached = alike.values().stream().map(same -> reached(same, solde, root, query, cb)).toArray(Predicate[]::new);
			return cb.or(reached); // of nothing: false
		};
	}

	/** What decides the promotions of an item, its own row apart: the variants of an article mostly have the same. */
	private static List<Object> levelsOf(Item item, java.util.function.Predicate<Item> solde) {
		return Arrays.asList(blankToNull(item.getNavItemNo()), sectionCodeOf(item),
				item.getItemSubFamily() == null ? null : item.getItemSubFamily().getId(),
				item.getItemFamily() == null ? null : item.getItemFamily().getId(), categoryCodeOf(item),
				divisionCodeOf(item), solde.test(item));
	}

	private static Predicate reached(List<Item> same, java.util.function.Predicate<Item> solde, Root<Promotion> p,
			CriteriaQuery<?> query, CriteriaBuilder cb) {
		Item item = same.get(0);
		List<Long> ids = new ArrayList<>();
		same.forEach(one -> ids.add(one.getId()));
		String navItemNo = blankToNull(item.getNavItemNo());

		List<Predicate> target = new ArrayList<>();
		target.add(cb.equal(p.get("scope"), PromotionScope.ALL_ITEMS));
		target.add(p.get("item").get("id").in(ids));
		target.add(inGroup(p, query, cb, "groupItems", ids));
		if (navItemNo != null) {
			target.add(cb.and(cb.equal(p.get("scope"), PromotionScope.ITEM), cb.equal(p.get("navItemNo"), navItemNo)));
			target.add(inGroup(p, query, cb, "groupNavItemNos", Arrays.asList(navItemNo)));
		}
		// The four levels with a record of their own: alone in their column, or among several by code (Promotion.targets)
		Map<PromotionScope, String> codes = new LinkedHashMap<>();
		if (item.getItemSubFamily() != null) {
			target.add(cb.equal(p.get("itemSubFamily").get("id"), item.getItemSubFamily().getId()));
			codes.put(PromotionScope.ITEM_SUBFAMILY, item.getItemSubFamily().getCode());
		}
		if (item.getItemFamily() != null) {
			target.add(cb.equal(p.get("itemFamily").get("id"), item.getItemFamily().getId()));
			codes.put(PromotionScope.ITEM_FAMILY, item.getItemFamily().getCode());
		}
		if (sectionCodeOf(item) != null) {
			target.add(cb.and(cb.equal(p.get("scope"), PromotionScope.SECTION),
					cb.equal(p.join("itemSection", JoinType.LEFT).get("code"), sectionCodeOf(item))));
			codes.put(PromotionScope.SECTION, sectionCodeOf(item));
		}
		if (categoryCodeOf(item) != null) {
			target.add(cb.and(cb.equal(p.get("scope"), PromotionScope.CATEGORY),
					cb.equal(p.join("itemCategory", JoinType.LEFT).get("code"), categoryCodeOf(item))));
			codes.put(PromotionScope.CATEGORY, categoryCodeOf(item));
		}
		if (divisionCodeOf(item) != null) {
			codes.put(PromotionScope.DIVISION, divisionCodeOf(item)); // a division is always among the targets
		}
		if (!codes.isEmpty()) {
			target.add(amongTargets(p, query, cb, codes));
		}

		target.add(inParts(p, query, cb, same));

		// 3.10.0: the soldé condition, by the item's price of today (3.12.0: and its discounts, never a promotion's)
		boolean clearance = solde.test(item);
		Path<PromotionClearance> condition = p.get("clearanceCondition");
		Predicate forIt = cb.or(cb.isNull(condition), condition.in(PromotionClearance.ALL,
				clearance ? PromotionClearance.CLEARANCE_ONLY : PromotionClearance.NOT_CLEARANCE));

		// "Buy A, get B": it reaches B too, the article discounted
		Predicate benefit = p.get("getItem").get("id").in(ids);
		if (navItemNo != null) {
			benefit = cb.or(benefit, cb.and(cb.isNull(p.get("getItem").get("id")), cb.equal(p.get("getNavItemNo"), navItemNo)));
		}
		return cb.or(cb.and(cb.or(target.toArray(new Predicate[0])), forIt), benefit);
	}

	/**
	 * 3.11.0 (point 5): switched on (active = true, as the engine reads) and not ended on that day: in force or to come. With
	 * {@link #reaching}, the promotions of an item (the store's explanation, the head office's list), never an ended one.
	 */
	public static Specification<Promotion> inForceOrLater(java.time.LocalDate today) {
		return (root, query, cb) -> cb.and(cb.isTrue(root.get("active")),
				cb.or(cb.isNull(root.get("endDate")), cb.greaterThanOrEqualTo(root.get("endDate"), today)));
	}

	/**
	 * 3.12.0, topic 4b: every linked offer, whatever its articles. The store's explanation adds them to {@link #reaching}, so
	 * that it reads in the query it already runs those the other lines of the cart need.
	 */
	public static Specification<Promotion> linked() {
		return (root, query, cb) -> cb.equal(root.get("scope"), PromotionScope.LINKED);
	}

	/** An ITEM_GROUP promotion whose group holds one of these values. A subquery: a promotion comes once, whatever the page. */
	private static Predicate inGroup(Root<Promotion> p, CriteriaQuery<?> query, CriteriaBuilder cb, String group,
			Collection<?> values) {
		Subquery<Long> held = query.subquery(Long.class);
		Root<Promotion> q = held.from(Promotion.class);
		Join<Promotion, ?> member = q.join(group);
		held.select(q.get("id")).where("groupItems".equals(group) ? member.get("id").in(values) : member.in(values));
		return cb.and(cb.equal(p.get("scope"), PromotionScope.ITEM_GROUP), p.get("id").in(held));
	}

	/** 3.12.0: a linked offer that names one of these items in a part, to buy or as its gift (PromotionLinkedRule.reaches). */
	private static Predicate inParts(Root<Promotion> p, CriteriaQuery<?> query, CriteriaBuilder cb, List<Item> same) {
		Subquery<Long> held = query.subquery(Long.class);
		Root<Promotion> q = held.from(Promotion.class);
		Join<Promotion, ?> part = q.join("parts");
		List<Predicate> one = new ArrayList<>();
		for (PromotionPartLevel level : PromotionPartLevel.values()) {
			Set<String> codes = new LinkedHashSet<>();
			same.forEach(item -> codes.add(PromotionLinkedRule.key(PromotionLinkedRule.codeOf(level, item))));
			codes.remove(""); // the item has no code at this level
			if (!codes.isEmpty()) {
				one.add(cb.and(cb.equal(part.get("level"), level), cb.upper(part.get("code")).in(codes)));
			}
		}
		held.select(q.get("id")).where(cb.or(one.toArray(new Predicate[0])));
		return cb.and(cb.equal(p.get("scope"), PromotionScope.LINKED), p.get("id").in(held));
	}

	private static Predicate amongTargets(Root<Promotion> p, CriteriaQuery<?> query, CriteriaBuilder cb,
			Map<PromotionScope, String> codes) {
		Subquery<Long> held = query.subquery(Long.class);
		Root<Promotion> q = held.from(Promotion.class);
		Join<Promotion, ?> t = q.join("targets");
		Predicate[] one = codes.entrySet().stream().map(level -> cb.and(cb.equal(t.get("level"), level.getKey()),
				cb.equal(t.get("code"), level.getValue()))).toArray(Predicate[]::new);
		held.select(q.get("id")).where(cb.equal(q.get("scope"), t.get("level")), cb.or(one));
		return p.get("id").in(held);
	}

	// ─── The item's codes, as the promotions read them (the engine too) ──────

	/** 3.1.0 (ZEN): the item's section code; null when it has none (blank counts as none). */
	public static String sectionCodeOf(Item item) {
		return blankToNull(item.getSectionCode());
	}

	/** 3.1.0 (ZEN): the item's catégorie code, else its family's; null when neither has one (blank counts as none). */
	public static String categoryCodeOf(Item item) {
		String own = blankToNull(item.getCategoryCode());
		if (own != null || item.getItemFamily() == null) {
			return own;
		}
		return blankToNull(item.getItemFamily().getCategoryCode());
	}

	/** 3.10.0 (ZEN): the item's division code; null when it has none (blank counts as none). */
	public static String divisionCodeOf(Item item) {
		return blankToNull(item.getDivisionCode());
	}

	private static String blankToNull(String code) {
		return code == null || code.trim().isEmpty() ? null : code.trim();
	}
}
