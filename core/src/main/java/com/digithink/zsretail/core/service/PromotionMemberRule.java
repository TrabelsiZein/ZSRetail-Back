package com.digithink.zsretail.core.service;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.model.LoyaltyProgramLevel;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.repository.LoyaltyProgramRepository;

/**
 * 3.10.0, promotions for loyalty members, step B2 (docs/modules/promotion.md, "For loyalty members"): the save rules of
 * memberOnly and memberLevelKeys, beside PromotionConventionRule's. In a request each field absent (null) keeps the
 * stored one, so a page that does not know them never makes a member promotion one for everybody. Refused (400, {error,
 * code, params}, the ConventionException of "Réservée à"):
 * <ul>
 * <li>PROMOTION_MEMBERS_AND_CONVENTION: for members and reserved to a convention;</li>
 * <li>PROMOTION_MEMBERS_KIND (kind): "buy N, get M free" or "buy A, get B", as for a convention;</li>
 * <li>PROMOTION_LEVELS_WITHOUT_MEMBERS: level keys on a promotion that is not for members;</li>
 * <li>PROMOTION_LEVELS_NO_PROGRAM: level keys without a current loyalty programme;</li>
 * <li>PROMOTION_LEVEL_UNKNOWN: a key that is none of the current programme's levels. Only the keys the stored promotion
 * does not hold are checked: a level deleted since never blocks another change.</li>
 * </ul>
 */
@Component
public class PromotionMemberRule {

	private final LoyaltyProgramRepository programs;
	private final Supplier<LocalDate> today;

	@Autowired
	public PromotionMemberRule(LoyaltyProgramRepository programs) {
		this(programs, LocalDate::now);
	}

	/** Tests: the day given. */
	public PromotionMemberRule(LoyaltyProgramRepository programs, Supplier<LocalDate> today) {
		this.programs = programs;
		this.today = today;
	}

	/** For members once saved: as sent, the stored value when absent. */
	public static boolean wantedMembers(Promotion sent, Promotion stored) {
		return sent.getMemberOnly() != null ? sent.getMemberOnly() : stored != null && Promotion.isForMembers(stored);
	}

	/** The level keys once saved: none when not for members, as sent, the stored ones when absent. */
	public static Set<String> wantedKeys(Promotion sent, Promotion stored) {
		if (!wantedMembers(sent, stored)) {
			return new LinkedHashSet<>();
		}
		return sent.getMemberLevelKeys() != null ? keysOf(sent) : keysOf(stored);
	}

	/** The level keys of a promotion, trimmed, without blanks or repeats; empty: none. */
	public static Set<String> keysOf(Promotion promotion) {
		if (promotion == null || promotion.getMemberLevelKeys() == null) {
			return new LinkedHashSet<>();
		}
		return Arrays.stream(promotion.getMemberLevelKeys().split(",")).map(String::trim).filter(key -> !key.isEmpty())
				.collect(Collectors.toCollection(LinkedHashSet::new));
	}

	/**
	 * Before a save (PromotionService.save, after the convention's rule: its final conventionId is read): the two fields
	 * set from what was sent and stored, then checked. stored: the promotion as saved before, null for a new one.
	 */
	public void apply(Promotion promotion, Promotion stored) {
		boolean members = wantedMembers(promotion, stored);
		Set<String> keys = wantedKeys(promotion, stored);
		if (!members) {
			if (!keysOf(promotion).isEmpty()) {
				throw ConventionException.refused("PROMOTION_LEVELS_WITHOUT_MEMBERS",
						"Loyalty levels can be chosen only for a promotion for loyalty members.");
			}
			promotion.setMemberOnly(null);
			promotion.setMemberLevelKeys(null);
			return;
		}
		if (promotion.getConventionId() != null) {
			throw ConventionException.refused("PROMOTION_MEMBERS_AND_CONVENTION",
					"A promotion is for loyalty members or for a convention, never both.");
		}
		if (promotion.getBenefitType() == PromotionBenefitType.FREE_QUANTITY) {
			throw ConventionException.refused("PROMOTION_MEMBERS_KIND", "A free-piece promotion (buy N, get M free) cannot be"
					+ " for loyalty members only.", "kind", "FREE_QUANTITY");
		}
		if (promotion.getBenefitType() == PromotionBenefitType.PROGRESSIVE_DISCOUNT) { // 3.12.0, topic 3
			throw ConventionException.refused("PROMOTION_MEMBERS_KIND", "A progressive promotion cannot be for loyalty members"
					+ " only.", "kind", "PROGRESSIVE_DISCOUNT");
		}
		if (promotion.getGetItem() != null || (promotion.getGetNavItemNo() != null && !promotion.getGetNavItemNo().trim()
				.isEmpty())) {
			throw ConventionException.refused("PROMOTION_MEMBERS_KIND", "A promotion on another item (buy A, get B) cannot be"
					+ " for loyalty members only.", "kind", "CROSS_PRODUCT");
		}
		if (keys.equals(keysOf(stored))) {
			keys = keysOf(stored); // the same levels in another order: nothing changed
		}
		Set<String> added = new LinkedHashSet<>(keys);
		added.removeAll(keysOf(stored));
		if (!added.isEmpty()) {
			List<LoyaltyProgramLevel> levels = levels();
			if (levels == null) {
				throw ConventionException.refused("PROMOTION_LEVELS_NO_PROGRAM",
						"There is no active loyalty programme: the promotion can be for all members, not for chosen levels.");
			}
			if (!LoyaltyLevels.keys(levels).containsAll(added)) {
				throw ConventionException.refused("PROMOTION_LEVEL_UNKNOWN",
						"A chosen level does not exist (or no longer) in the current loyalty programme.");
			}
		}
		promotion.setMemberOnly(true);
		promotion.setMemberLevelKeys(keys.isEmpty() ? null : String.join(",", keys));
	}

	/** The names of the promotion's levels, for the event log ("?" for a level deleted since); the promotion itself. */
	public Promotion label(Promotion promotion) {
		Set<String> keys = keysOf(promotion);
		if (!keys.isEmpty()) {
			List<LoyaltyProgramLevel> levels = levels();
			promotion.setMemberLevelNames(keys.stream().map(key -> levels == null ? "?" : levels.stream()
					.filter(level -> key.equals(level.getLevelKey())).map(LoyaltyProgramLevel::getName).findFirst().orElse("?"))
					.collect(Collectors.joining(", ")));
		}
		return promotion;
	}

	/** The levels of the current loyalty programme (LoyaltyService.getActiveProgram's); null: no programme. */
	private List<LoyaltyProgramLevel> levels() {
		return programs.findCurrentActivePrograms(today.get()).stream().findFirst().map(LoyaltyLevels::sorted).orElse(null);
	}
}
