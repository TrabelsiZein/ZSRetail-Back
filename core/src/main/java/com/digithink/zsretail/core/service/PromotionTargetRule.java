package com.digithink.zsretail.core.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.model.ItemCategory;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.ItemSection;
import com.digithink.zsretail.core.model.ItemSubFamily;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.PromotionTarget;
import com.digithink.zsretail.core.model._BaseEntity;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.repository.ItemCategoryRepository;
import com.digithink.zsretail.core.repository.ItemFamilyRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.ItemSectionRepository;
import com.digithink.zsretail.core.repository.ItemSubFamilyRepository;

import lombok.RequiredArgsConstructor;

/**
 * 3.10.0 (docs/modules/promotion.md, "Several targets of the same level"): what a save does with Promotion.targets, beside
 * PromotionMemberRule. A request names the targets by code, all of the promotion's scope: two or more are kept in
 * promotion_target, one becomes the promotion's own column (itemFamily, itemSubFamily, itemSection, itemCategory), so a
 * promotion on one target is stored as it always was. An absent list keeps the stored targets (a page that does not know
 * them), unless the request names one target the former way. A division has no record: one or several, always in
 * promotion_target, each a code some item carries. Refused (400, {error, code, params}):
 * <ul>
 * <li>PROMOTION_TARGETS_MIXED (scope, level): a target of another level than the promotion's scope;</li>
 * <li>PROMOTION_TARGET_UNKNOWN (code): no record of that level has this code. A target the stored promotion already has is
 * not checked again.</li>
 * <li>PROMOTION_DIVISION_REQUIRED: a DIVISION promotion without any division.</li>
 * </ul>
 * Idempotent: PromotionService applies it before the "used in a sale" lock, then at the save.
 */
@Component
@RequiredArgsConstructor
public class PromotionTargetRule {

	/** The scopes that may have several targets. */
	static final Set<PromotionScope> LEVELS = Collections.unmodifiableSet(EnumSet.of(PromotionScope.DIVISION,
			PromotionScope.CATEGORY, PromotionScope.ITEM_FAMILY, PromotionScope.ITEM_SUBFAMILY, PromotionScope.SECTION));

	private final ItemFamilyRepository families;
	private final ItemSubFamilyRepository subFamilies;
	private final ItemCategoryRepository categories;
	private final ItemSectionRepository sections;
	private final ItemRepository items;

	/** Before a save: the targets set from what was sent and stored. stored: as saved before, null for a new one. */
	public void apply(Promotion promotion, Promotion stored) {
		PromotionScope scope = promotion.getScope();
		if (!LEVELS.contains(scope)) {
			promotion.setTargets(new LinkedHashSet<>());
			return;
		}
		Map<String, String> before = stored != null && stored.getScope() == scope ? codesOf(stored.getTargets())
				: new TreeMap<>();
		if (promotion.getTargets() == null) {
			promotion.setTargets(single(promotion) == null ? targets(scope, before.values()) : new LinkedHashSet<>());
			requireDivision(promotion);
			return;
		}
		for (PromotionTarget target : promotion.getTargets()) {
			if (target.getLevel() != null && target.getLevel() != scope) {
				throw ConventionException.refused("PROMOTION_TARGETS_MIXED", "The targets of a promotion are all of the same"
						+ " level: " + target.getLevel().getDisplayName() + " " + target.getCode() + " cannot be a target of a "
						+ scope.getDisplayName() + " promotion. Make one promotion for each level.", "scope", scope.name(), "level",
						target.getLevel().name());
			}
		}
		Map<String, String> sent = codesOf(promotion.getTargets());
		if (sent.isEmpty()) {
			promotion.setTargets(new LinkedHashSet<>()); // the one target sent the former way, if any
			requireDivision(promotion);
			return;
		}
		boolean division = scope == PromotionScope.DIVISION;
		Map<String, _BaseEntity> found = division ? Collections.emptyMap() : records(scope, sent.values());
		Map<String, String> known = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		if (division) {
			items.findDivisionCodes().forEach(code -> known.put(code.trim(), code.trim()));
		} else {
			found.forEach((code, record) -> known.put(code, code));
		}
		List<String> codes = new ArrayList<>();
		for (String code : sent.values()) {
			String exact = known.get(code);
			if (exact == null && (sent.size() == 1 && !division || !before.containsKey(code))) {
				throw ConventionException.refused("PROMOTION_TARGET_UNKNOWN", "Unknown target of the promotion: "
						+ scope.getDisplayName() + " " + code + ".", "code", code);
			}
			codes.add(exact == null ? before.get(code) : exact);
		}
		if (codes.size() == 1 && !division) {
			setSingle(promotion, found.get(codes.get(0)));
			promotion.setTargets(new LinkedHashSet<>());
		} else {
			promotion.setTargets(targets(scope, codes));
		}
	}

	private static void requireDivision(Promotion promotion) {
		if (promotion.getScope() == PromotionScope.DIVISION && promotion.getTargets().isEmpty()) {
			throw ConventionException.refused("PROMOTION_DIVISION_REQUIRED", "A promotion on divisions needs at least one"
					+ " division.");
		}
	}

	/** This promotion has its targets in promotion_target. Reads the (lazy) list only when it names no single target. */
	public static boolean hasTargets(Promotion promotion) {
		return LEVELS.contains(promotion.getScope()) && single(promotion) == null && promotion.getTargets() != null
				&& !promotion.getTargets().isEmpty();
	}

	/** The targets of these codes, all of this level. */
	public static Set<PromotionTarget> targets(PromotionScope level, Collection<String> codes) {
		Set<PromotionTarget> targets = new LinkedHashSet<>();
		codes.forEach(code -> targets.add(new PromotionTarget(level, code)));
		return targets;
	}

	/** Their codes trimmed, without blanks, once each in any case: the code by itself. */
	private static Map<String, String> codesOf(Collection<PromotionTarget> targets) {
		Map<String, String> codes = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		for (PromotionTarget target : targets == null ? Collections.<PromotionTarget>emptySet() : targets) {
			String code = target.getCode() == null ? "" : target.getCode().trim();
			if (!code.isEmpty()) {
				codes.putIfAbsent(code, code);
			}
		}
		return codes;
	}

	/** The records of this level with these codes, by code in any case. */
	private Map<String, _BaseEntity> records(PromotionScope level, Collection<String> codes) {
		List<_BaseEntity> found = new ArrayList<>();
		switch (level) {
			case ITEM_FAMILY:
				found.addAll(families.findByCodeIn(codes));
				break;
			case ITEM_SUBFAMILY:
				found.addAll(subFamilies.findByCodeIn(codes));
				break;
			case CATEGORY:
				found.addAll(categories.findByCodeIn(codes));
				break;
			default:
				found.addAll(sections.findByCodeIn(codes));
		}
		Map<String, _BaseEntity> byCode = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		found.forEach(record -> byCode.put(codeOf(record), record));
		return byCode;
	}

	private static String codeOf(_BaseEntity record) {
		return record instanceof ItemFamily ? ((ItemFamily) record).getCode()
				: record instanceof ItemSubFamily ? ((ItemSubFamily) record).getCode()
						: record instanceof ItemCategory ? ((ItemCategory) record).getCode() : ((ItemSection) record).getCode();
	}

	/** The promotion's own column of its scope; null when empty. */
	private static _BaseEntity single(Promotion promotion) {
		switch (promotion.getScope()) {
			case ITEM_FAMILY:
				return promotion.getItemFamily();
			case ITEM_SUBFAMILY:
				return promotion.getItemSubFamily();
			case CATEGORY:
				return promotion.getItemCategory();
			case SECTION:
				return promotion.getItemSection();
			default:
				return null;
		}
	}

	private static void setSingle(Promotion promotion, _BaseEntity record) {
		switch (promotion.getScope()) {
			case ITEM_FAMILY:
				promotion.setItemFamily((ItemFamily) record);
				break;
			case ITEM_SUBFAMILY:
				promotion.setItemSubFamily((ItemSubFamily) record);
				break;
			case CATEGORY:
				promotion.setItemCategory((ItemCategory) record);
				break;
			default:
				promotion.setItemSection((ItemSection) record);
		}
	}
}
