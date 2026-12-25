package com.digithink.zsretail.core.service;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.PromotionPart;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionClearance;
import com.digithink.zsretail.core.model.enumeration.PromotionPartLevel;
import com.digithink.zsretail.core.model.enumeration.PromotionPartRole;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;

/**
 * 3.12.0, the linked offers (docs/modules/promotion.md, "Linked offers"): what the save asks of a promotion of scope LINKED,
 * and what it sets itself. "For N pieces of A, one piece of B free or at a percentage": the articles to buy (parts BUY), the
 * articles the gift is taken from (parts GIFT), N (minimumQuantity, 1 when absent) and the benefit: FREE_QUANTITY (one piece)
 * or PERCENTAGE_DISCOUNT. A group may be in both parts: a piece is then never both bought and given (the engine's rule).
 * "A + B gives C free" (offer 5): the same promotion with a second list to buy (parts BUY_2): one piece of each list gives one
 * piece of the gift's list, free only, once per ticket: its minimumQuantity is 1 whatever is sent.
 * Offer 4a, "the ticket reaches an amount": no row to buy and a minimumAmount above 0 ({@link #byAmount}); one piece per ticket, its
 * minimumQuantity is 1 whatever is sent. With a row to buy the amount is not kept.
 * Refused with 400 {error, code, params}:
 * <ul>
 * <li>PROMOTION_LINKED_PART (part: BUY or GIFT): the part has no row (BUY: and there is no amount);</li>
 * <li>PROMOTION_LINKED_BENEFIT (benefitType): another benefit than a free piece or a percentage, or a percentage not above
 * 0 and at most 100; with a second list to buy: anything but a free piece;</li>
 * <li>PROMOTION_LINKED_NOT_ALLOWED (field: clearanceCondition, conventionId, memberOnly, extraDiscountPercentage): a linked
 * offer is public, without a soldé condition nor a remise supplémentaire.</li>
 * </ul>
 * Every other promotion keeps no part and no gift label.
 */
public final class PromotionLinkedRule {

	public static final String PART = "PROMOTION_LINKED_PART";
	public static final String BENEFIT = "PROMOTION_LINKED_BENEFIT";
	public static final String NOT_ALLOWED = "PROMOTION_LINKED_NOT_ALLOWED";
	public static final int LABEL_MAX = 100;

	private PromotionLinkedRule() {
	}

	/** The promotion is sent as a linked offer: by its scope or by its type. */
	public static boolean wanted(Promotion promotion) {
		return promotion.getScope() == PromotionScope.LINKED || promotion.getPromotionType() == PromotionType.LINKED_OFFER;
	}

	/** Offer 5, "A + B gives C free": a linked offer with a second list to buy. */
	public static boolean pair(Promotion promotion) {
		return Promotion.isLinked(promotion) && promotion.getParts() != null
				&& promotion.getParts().stream().anyMatch(part -> part != null && part.getPart() == PromotionPartRole.BUY_2);
	}

	/**
	 * Offer 4a, "the ticket reaches an amount, one piece of B free or at a percentage": a linked offer without any article to buy,
	 * with a minimum amount.
	 */
	public static boolean byAmount(Promotion promotion) {
		return Promotion.isLinked(promotion) && byAmount(promotion.getMinimumAmount(), promotion.getParts());
	}

	private static boolean byAmount(Double amount, Set<PromotionPart> parts) {
		return amount != null && amount > 0 && !amount.isInfinite() && (parts == null
				|| parts.stream().noneMatch(part -> part != null && part.getPart() != PromotionPartRole.GIFT));
	}

	/** At the save, once the promotion is normalised. The collection is never null (a null one would be skipped by merge). */
	public static void apply(Promotion promotion) {
		if (!wanted(promotion)) {
			if (promotion.getParts() == null) {
				promotion.setParts(new LinkedHashSet<>());
			} else if (!promotion.getParts().isEmpty()) {
				promotion.getParts().clear();
			}
			promotion.setGiftLabel(null);
			return;
		}
		promotion.setScope(PromotionScope.LINKED);
		promotion.setPromotionType(PromotionType.LINKED_OFFER);
		Set<PromotionPart> parts = clean(promotion.getParts());
		boolean byAmount = byAmount(promotion.getMinimumAmount(), parts);
		for (PromotionPartRole role : new PromotionPartRole[] { PromotionPartRole.BUY, PromotionPartRole.GIFT }) {
			if (!(byAmount && role == PromotionPartRole.BUY) && parts.stream().noneMatch(part -> part.getPart() == role)) {
				throw ConventionException.refused(PART, role == PromotionPartRole.BUY ? "A linked offer needs the articles to buy, or an amount."
						: "A linked offer needs the articles the gift is taken from.", "part", role.name());
			}
		}
		if (promotion.getParts() == null) {
			promotion.setParts(parts);
		} else if (!promotion.getParts().equals(parts)) {
			promotion.getParts().clear();
			promotion.getParts().addAll(parts);
		}
		boolean pair = parts.stream().anyMatch(part -> part.getPart() == PromotionPartRole.BUY_2);
		if (promotion.getBenefitType() == PromotionBenefitType.FREE_QUANTITY) {
			promotion.setFreeQuantity(1);
			promotion.setDiscountPercentage(null);
		} else if (!pair && promotion.getBenefitType() == PromotionBenefitType.PERCENTAGE_DISCOUNT
				&& promotion.getDiscountPercentage() != null && promotion.getDiscountPercentage() > 0
				&& promotion.getDiscountPercentage() <= 100) {
			promotion.setFreeQuantity(null);
		} else {
			throw ConventionException.refused(BENEFIT, pair ? "The gift of \"A + B gives C\" is free."
					: "The gift of a linked offer is free or at a percentage above 0, at most 100.",
					"benefitType", promotion.getBenefitType() == null ? null : promotion.getBenefitType().name());
		}
		promotion.setDiscountAmount(null);
		promotion.setDiscountPerPiece(null);
		if (!byAmount) {
			promotion.setMinimumAmount(null);
		}
		if (pair || byAmount || promotion.getMinimumQuantity() == null || promotion.getMinimumQuantity() < 1) {
			promotion.setMinimumQuantity(1); // "A + B gives C": one piece of each, once per ticket; by amount: once per ticket
		}
		if (promotion.getClearanceCondition() != null && promotion.getClearanceCondition() != PromotionClearance.ALL) {
			throw notAllowed("clearanceCondition");
		}
		String label = promotion.getGiftLabel() == null ? "" : promotion.getGiftLabel().trim();
		promotion.setGiftLabel(label.isEmpty() ? null : label.length() > LABEL_MAX ? label.substring(0, LABEL_MAX) : label);
	}

	/** After the rules of the convention, of the members and of the remise supplémentaire: a linked offer has none of them. */
	public static void checkAllowed(Promotion promotion) {
		if (!Promotion.isLinked(promotion)) {
			return;
		}
		if (promotion.getConventionId() != null) {
			throw notAllowed("conventionId");
		}
		if (Promotion.isForMembers(promotion)) {
			throw notAllowed("memberOnly");
		}
		if (promotion.getExtraDiscountPercentage() != null) {
			throw notAllowed("extraDiscountPercentage");
		}
	}

	private static ConventionException notAllowed(String field) {
		return ConventionException.refused(NOT_ALLOWED, "A linked offer is for everybody, without a soldé condition nor a remise"
				+ " supplémentaire: " + field + " is not allowed.", "field", field);
	}

	/** The parts as the save stores them: complete rows only, their codes trimmed, each once. */
	public static Set<PromotionPart> clean(Set<PromotionPart> sent) {
		Set<PromotionPart> parts = new LinkedHashSet<>();
		if (sent != null) {
			for (PromotionPart part : sent) {
				String code = part == null || part.getCode() == null ? "" : part.getCode().trim();
				if (part != null && part.getPart() != null && part.getLevel() != null && !code.isEmpty()) {
					parts.add(new PromotionPart(part.getPart(), part.getLevel(), code));
				}
			}
		}
		return parts;
	}

	/** The parts of a linked offer as the save would store them; none for any other promotion (its parts are not read). */
	public static Set<PromotionPart> partsOf(Promotion promotion) {
		return promotion != null && wanted(promotion) ? clean(promotion.getParts()) : Collections.emptySet();
	}

	// ─── An item against a part ──────────────────────────────────────

	/** The item is among the articles of this part of the offer. */
	public static boolean reaches(Promotion promotion, PromotionPartRole role, Item item) {
		if (promotion.getParts() == null) {
			return false;
		}
		for (PromotionPart part : promotion.getParts()) {
			if (part.getPart() == role && part.getLevel() != null && part.getCode() != null
					&& key(part.getCode()).equals(key(codeOf(part.getLevel(), item)))) {
				return true;
			}
		}
		return false;
	}

	/** The code an item carries at a level; null: none. */
	public static String codeOf(PromotionPartLevel level, Item item) {
		switch (level) {
			case ITEM:
				return item.getItemCode();
			case NAV_ITEM:
				return item.getNavItemNo();
			case ITEM_FAMILY:
				return item.getItemFamily() == null ? null : item.getItemFamily().getCode();
			case ITEM_SUBFAMILY:
				return item.getItemSubFamily() == null ? null : item.getItemSubFamily().getCode();
			case SECTION:
				return PromotionsOfItem.sectionCodeOf(item);
			case CATEGORY:
				return PromotionsOfItem.categoryCodeOf(item);
			default:
				return PromotionsOfItem.divisionCodeOf(item);
		}
	}

	/** A code as the database compares it: in any case, the spaces around it left out; "" for none (it matches no row). */
	public static String key(String code) {
		return code == null || code.trim().isEmpty() ? "" : code.trim().toUpperCase(Locale.ROOT);
	}
}
