package com.digithink.zsretail.store.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.util.StringUtils;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.store.dto.ConventionLimitDTO;

/**
 * 3.12.0, topic 3 (the promotion engine in several files): a promo code checked when the cashier types it: known, in force,
 * and for this ticket (its convention card, its loyalty member).
 */
final class PromoCodeCheck {

	private final PromotionCalculationService engine;

	PromoCodeCheck(PromotionCalculationService engine) {
		this.engine = engine;
	}

	/** PromotionCalculationService.validatePromoCode, the public call with every argument: its work. */
	public Map<String, Object> validatePromoCode(String code, String conventionCardNumber, Long loyaltyMemberId) {
		Map<String, Object> result = new HashMap<>();

		if (!StringUtils.hasText(code)) {
			result.put("valid", false);
			result.put("reason", "EMPTY_CODE");
			return result;
		}

		Optional<Promotion> opt = engine.promotionRepository.findByCode(code.trim());
		if (!opt.isPresent()) {
			result.put("valid", false);
			result.put("reason", "NOT_FOUND");
			return result;
		}

		Promotion p = opt.get();
		LocalDate today = LocalDate.now();

		// Must be active
		if (!Boolean.TRUE.equals(p.getActive())) {
			result.put("valid", false);
			result.put("reason", "INACTIVE");
			return result;
		}

		// Must require a code (auto promotions cannot be entered as promo codes)
		if (!Boolean.TRUE.equals(p.getRequiresCode())) {
			result.put("valid", false);
			result.put("reason", "NOT_A_PROMO_CODE");
			return result;
		}

		// Date validity
		if (p.getStartDate() != null && today.isBefore(p.getStartDate())) {
			result.put("valid", false);
			result.put("reason", "NOT_STARTED");
			return result;
		}
		if (p.getEndDate() != null && today.isAfter(p.getEndDate())) {
			result.put("valid", false);
			result.put("reason", "EXPIRED");
			return result;
		}

		// 3.10.0, B3: for loyalty members: only with one it is for
		if (Promotion.isForMembers(p)) {
			MemberPromotions.Holder holder = engine.memberPromotions == null ? null : engine.memberPromotions.holderOf(loyaltyMemberId);
			if (holder == null || !holder.matches(p)) {
				result.put("valid", false);
				result.put("reason", holder == null ? "RESERVED_TO_MEMBERS" : "RESERVED_TO_MEMBER_LEVELS");
				return result;
			}
		}

		// 3.6.0, B2: reserved to a convention: only with a card of that convention
		if (p.getConventionId() != null) {
			ConventionResolver.Resolution card = engine.conventionResolver == null ? ConventionResolver.Resolution.NONE
					: engine.conventionResolver.resolveCard(conventionCardNumber);
			if (card.convention == null || !p.getConventionId().equals(card.convention.getId())) {
				result.put("valid", false);
				result.put("reason", "RESERVED_TO_CONVENTION");
				result.put("conventionId", p.getConventionId());
				result.put("conventionCode", engine.conventionResolver == null ? null : engine.conventionResolver.codeOf(p.getConventionId()));
				return result;
			}
			result.put("conventionId", card.convention.getId());
			result.put("conventionCode", card.convention.getCode());
			// limits L2: the card's limit reached, the code gives nothing (only with a configured limit: else no query)
			if (card.limits != null && engine.conventionUsage != null) {
				ConventionLimitDTO limit = engine.conventionUsage.limitOf(card.cardId, card.limits, LocalDateTime.now());
				if (limit.reached()) {
					result.put("valid", false);
					result.put("reason", limit.getCode());
					result.put("conventionLimit", limit);
					return result;
				}
			}
		}

		// Valid — return metadata so frontend can decide which items to re-calculate
		result.put("valid", true);
		result.put("promotionId", p.getId());
		result.put("promotionName", p.getName());
		result.put("promotionType", p.getPromotionType().name());
		result.put("scope", p.getScope().name());
		result.put("benefitType", p.getBenefitType().name());
		result.put("itemId", p.getItem() != null ? p.getItem().getId() : null);
		result.put("itemFamilyId", p.getItemFamily() != null ? p.getItemFamily().getId() : null);
		result.put("itemSubFamilyId", p.getItemSubFamily() != null ? p.getItemSubFamily().getId() : null);
		// 3.1.0 (ZEN): by code, as the items carry them
		result.put("itemCategoryCode", p.getItemCategory() != null ? p.getItemCategory().getCode() : null);
		result.put("itemSectionCode", p.getItemSection() != null ? p.getItemSection().getCode() : null);
		result.put("groupItemIds", p.getScope() == PromotionScope.ITEM_GROUP
				? p.getGroupItems().stream().map(Item::getId).collect(Collectors.toList())
				: null);
		result.put("getItemId", p.getGetItem() != null ? p.getGetItem().getId() : null);
		// 3.1.0 (ZEN): the targets on every variant of an ERP item number
		result.put("navItemNo", p.getNavItemNo());
		result.put("groupNavItemNos", p.getScope() == PromotionScope.ITEM_GROUP
				? p.getGroupNavItemNos().stream().sorted().collect(Collectors.toList())
				: null);
		result.put("getNavItemNo", p.getGetNavItemNo());

		return result;
	}
}
