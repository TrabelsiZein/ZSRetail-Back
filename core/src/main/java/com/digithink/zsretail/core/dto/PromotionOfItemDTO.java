package com.digithink.zsretail.core.dto;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.PromotionTarget;
import com.digithink.zsretail.core.model.enumeration.PromotionPartRole;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.service.PromotionLinkedRule;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.11.0 (ZEN, point 5): one promotion that reaches an item, with its conditions (docs/modules/promotion.md, "The
 * promotions of an item"). A store's explanation adds what the till does with it (status, reason, beatenBy); a head
 * office's list adds its stores (allStores, stores). Never a ticket discount (scope CART).
 */
@Data
@NoArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class PromotionOfItemDTO {

	/** Today: in force (CURRENT) or to come (UPCOMING); an ended or switched off promotion is never listed. */
	public enum State {
		CURRENT, UPCOMING
	}

	private Long promotionId;
	private String code;
	private String name;
	private String description;
	private String promotionType;
	private String scope;
	/**
	 * The codes of its target at its level: the item's code or the ERP item number (ITEM), the sub-family's, family's,
	 * section's or catégorie's code, the divisions'; empty for a group and for every article.
	 */
	private List<String> targetCodes = new ArrayList<>();
	private String benefitType;
	private Double discountPercentage;
	private Double discountAmount;
	/** 3.12.0, topic 4c: true when the fixed amount is taken on each piece of the line; absent: once for the line. */
	private Boolean discountPerPiece;
	/** 3.12.0, a linked offer (scope LINKED): what the cashier is told of its gift; absent: every other promotion. */
	private String giftLabel;
	/** 3.12.0, a linked offer: the parts that name the item: BUY, BUY_2 ("A + B gives C") or GIFT, one or several. */
	private List<String> linkedParts;
	/** 3.12.0: true on the row of an offer "A + B gives C" (it has a second list to buy); absent: every other promotion. */
	private Boolean secondCondition;
	private Integer minimumQuantity;
	private Integer freeQuantity;
	private Double minimumAmount;
	private Integer priority;
	private LocalDate startDate;
	private LocalDate endDate;
	/** 3.11.0 (ZEN, "Remise supplémentaire"): its extra percentage and its dates, in force today or not; no end: with it. */
	private Double extraDiscountPercentage;
	private LocalDate extraStartDate;
	private LocalDate extraEndDate;
	/** 3.12.0, topic 3: a progressive promotion's steps ("2:10;3:30;4:40") and what follows the last piece (NEW_CYCLE, KEEP_LAST). */
	private String progressiveSteps;
	private String progressiveAfterLast;
	private Boolean requiresCode;
	private String dayOfWeek;
	private LocalTime timeStart;
	private LocalTime timeEnd;
	private String clearanceCondition;
	private Boolean memberOnly;
	/** The keys of the loyalty levels it is for (LoyaltyProgramLevel.levelKey); null: every member. */
	private String memberLevelKeys;
	private Long conventionId;
	private String conventionCode;
	/** "Buy A, get B": the article given (its id or its ERP item number). */
	private Long getItemId;
	private String getItemCode;
	private String getNavItemNo;
	private State state;

	// ─── A store's explanation (PromotionCalculationService.explainItemPromotions) ───

	/** APPLIED (the line's promotion, the price call's), CART (given on this item by the cart's "buy A, get B" pass), NOT_APPLIED. */
	private String status;
	/** Why NOT_APPLIED (PromotionCalculationService.Reason); null otherwise. */
	private String reason;
	/** The promotion that took the line instead, when one did (a more precise target, a higher priority...). */
	private Long beatenById;
	private String beatenByCode;
	/**
	 * 3.12.0, with the reason AMOUNT_NOT_REACHED: what the ticket still misses, in TND, as the cart says it
	 * (LinkedOfferDTO.missingAmount). Absent: any other reason, and an article asked without a ticket (minimumAmount says it all).
	 */
	private Double missingAmount;

	// ─── A head office's list ───

	/** No row in ho_promotion_store: every store. */
	private Boolean allStores;
	private List<StoreDTO> stores;

	@Data
	@NoArgsConstructor
	public static class StoreDTO {
		private Long id;
		private String code;
		private String name;

		public StoreDTO(Long id, String code, String name) {
			this.id = id;
			this.code = code;
			this.name = name;
		}
	}

	/** The promotion's conditions, its state on that day. */
	public static PromotionOfItemDTO of(Promotion p, LocalDate today) {
		PromotionOfItemDTO dto = new PromotionOfItemDTO();
		dto.setPromotionId(p.getId());
		dto.setCode(p.getCode());
		dto.setName(p.getName());
		dto.setDescription(p.getDescription());
		dto.setPromotionType(p.getPromotionType() == null ? null : p.getPromotionType().name());
		dto.setScope(p.getScope() == null ? null : p.getScope().name());
		dto.setTargetCodes(targetCodes(p));
		dto.setBenefitType(p.getBenefitType() == null ? null : p.getBenefitType().name());
		dto.setDiscountPercentage(p.getDiscountPercentage());
		dto.setDiscountAmount(p.getDiscountAmount());
		dto.setDiscountPerPiece(Promotion.isPerPiece(p) ? Boolean.TRUE : null);
		dto.setGiftLabel(Promotion.isLinked(p) ? p.getGiftLabel() != null ? p.getGiftLabel() : p.getName() : null);
		dto.setMinimumQuantity(p.getMinimumQuantity());
		dto.setFreeQuantity(p.getFreeQuantity());
		dto.setMinimumAmount(p.getMinimumAmount());
		dto.setPriority(p.getPriority());
		dto.setStartDate(p.getStartDate());
		dto.setEndDate(p.getEndDate());
		dto.setExtraDiscountPercentage(p.getExtraDiscountPercentage());
		dto.setExtraStartDate(p.getExtraStartDate());
		dto.setExtraEndDate(p.getExtraEndDate());
		dto.setProgressiveSteps(p.getProgressiveSteps());
		dto.setProgressiveAfterLast(p.getProgressiveAfterLast() == null ? null : p.getProgressiveAfterLast().name());
		dto.setRequiresCode(Boolean.TRUE.equals(p.getRequiresCode()));
		dto.setDayOfWeek(p.getDayOfWeek());
		dto.setTimeStart(p.getTimeStart());
		dto.setTimeEnd(p.getTimeEnd());
		dto.setClearanceCondition(p.getClearanceCondition() == null ? null : p.getClearanceCondition().name());
		dto.setMemberOnly(Promotion.isForMembers(p) ? true : null);
		dto.setMemberLevelKeys(Promotion.isForMembers(p) ? p.getMemberLevelKeys() : null);
		dto.setConventionId(p.getConventionId());
		dto.setConventionCode(p.getConventionCode());
		if (p.getGetItem() != null) {
			dto.setGetItemId(p.getGetItem().getId());
			dto.setGetItemCode(p.getGetItem().getItemCode());
		}
		dto.setGetNavItemNo(p.getGetNavItemNo());
		dto.setState(p.getStartDate() != null && p.getStartDate().isAfter(today) ? State.UPCOMING : State.CURRENT);
		return dto;
	}

	/** 3.12.0: with the parts of a linked offer that name one of these items, and secondCondition; any other promotion: unchanged. */
	public PromotionOfItemDTO linkedParts(Promotion p, java.util.Collection<Item> items) {
		if (Promotion.isLinked(p)) {
			linkedParts = java.util.Arrays.stream(PromotionPartRole.values())
					.filter(role -> items.stream().anyMatch(item -> PromotionLinkedRule.reaches(p, role, item)))
					.map(Enum::name).collect(java.util.stream.Collectors.toList());
			secondCondition = PromotionLinkedRule.pair(p) ? Boolean.TRUE : null;
		}
		return this;
	}

	private static List<String> targetCodes(Promotion p) {
		List<String> codes = new ArrayList<>();
		PromotionScope scope = p.getScope();
		if (scope == null) {
			return codes;
		}
		switch (scope) {
			case ITEM:
				if (p.getItem() != null) {
					codes.add(p.getItem().getItemCode());
				} else if (p.getNavItemNo() != null) {
					codes.add(p.getNavItemNo());
				}
				break;
			case ITEM_SUBFAMILY:
				if (p.getItemSubFamily() != null) codes.add(p.getItemSubFamily().getCode());
				break;
			case ITEM_FAMILY:
				if (p.getItemFamily() != null) codes.add(p.getItemFamily().getCode());
				break;
			case SECTION:
				if (p.getItemSection() != null) codes.add(p.getItemSection().getCode());
				break;
			case CATEGORY:
				if (p.getItemCategory() != null) codes.add(p.getItemCategory().getCode());
				break;
			default:
				break;
		}
		if (codes.isEmpty() && p.getTargets() != null && scope != PromotionScope.ITEM && scope != PromotionScope.ITEM_GROUP) {
			p.getTargets().stream().map(PromotionTarget::getCode).sorted().forEach(codes::add);
		}
		return codes;
	}
}
