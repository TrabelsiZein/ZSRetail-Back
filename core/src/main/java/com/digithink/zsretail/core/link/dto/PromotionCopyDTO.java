package com.digithink.zsretail.core.link.dto;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.PromotionTarget;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionClearance;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.service.PromotionTargetRule;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import com.digithink.zsretail.core.utils.WholeQuantityDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Head office plan, task 3.3: a promotion as it travels down to the stores, by business codes only (promotion code,
 * item code, family code, sub-family code, group item codes, benefit item code; 3.1.0 the ERP item numbers of the
 * targets on every variant), never a database id. The store
 * resolves the codes to its own records. Also used by the store to compare what it has with what it receives: two
 * promotions with equal copies are the same promotion.
 */
@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class PromotionCopyDTO {

	private String code;
	private String name;
	private String description;
	private PromotionType promotionType;
	private PromotionScope scope;

	/** Item.itemCode of the target item; null when none. */
	private String itemCode;

	/** ItemFamily.code; null when none. */
	private String itemFamilyCode;

	/** ItemSubFamily.code; null when none. */
	private String itemSubFamilyCode;

	/** ItemCategory.code (3.1.0, ZEN, scope CATEGORY); null when none. A store of an older build ignores it. */
	private String itemCategoryCode;

	/** ItemSection.code (3.1.0, ZEN, scope SECTION); null when none. */
	private String itemSectionCode;

	/** Item codes of an ITEM_GROUP promotion, sorted; empty for the other scopes. */
	private List<String> groupItemCodes = new ArrayList<>();

	/** Item code of the cross-product benefit (getItem); null when none. */
	private String getItemCode;

	/**
	 * 3.1.0 (ZEN), promotions on every variant: the ERP item number of an ITEM promotion (Promotion.navItemNo), of the
	 * benefit (getNavItemNo) and of a group (groupNavItemNos, sorted); null / empty when none, as in a copy of before, so
	 * a copy without them compares equal. They travel as they are: the store never waits for an item carrying them.
	 */
	private String navItemNo;
	private String getNavItemNo;
	private List<String> groupNavItemNos = new ArrayList<>();

	@JsonDeserialize(using = WholeQuantityDeserializer.class) // 2.2.1: whole only, 1.5 refused (400)
	private Integer minimumQuantity;
	private Double minimumAmount;
	private PromotionBenefitType benefitType;
	private Double discountPercentage;
	private Double discountAmount;
	@JsonDeserialize(using = WholeQuantityDeserializer.class) // 2.2.1: whole only, 1.5 refused (400)
	private Integer freeQuantity;
	private LocalDate startDate;
	private LocalDate endDate;
	private Boolean requiresCode;
	private String dayOfWeek;
	private LocalTime timeStart;
	private LocalTime timeEnd;
	private Integer priority;
	private Boolean active;

	/**
	 * 3.6.0, conventions step 6, part D4: the code of the convention the promotion is reserved to (never an id), from
	 * Promotion.conventionCode (filled by the head office before the copy, and by the store before comparing); null:
	 * everybody, and then not written at all, so a public promotion's copy is the JSON of before. A store older than 3.6.0
	 * would ignore it and give the benefit to everybody: the head office never sends it one (HoPromotionService).
	 */
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private String conventionCode;

	/**
	 * 3.10.0: the promotion is for the loyalty members (Promotion.memberOnly), and the fixed keys of the chosen levels
	 * (Promotion.memberLevelKeys, as stored; null: every member). Not written for any other promotion, whose copy is the
	 * JSON of before. A store older than 3.10.0 would ignore them and give the benefit to everybody: the head office never
	 * sends it one (HoPromotionService.receivesMembers).
	 */
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private Boolean memberOnly;
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private String memberLevelKeys;

	/**
	 * 3.10.0 (ZEN): the codes of a promotion on several targets, or of a DIVISION promotion, all of its scope, sorted
	 * (Promotion.targets), and its soldé condition (Promotion.clearanceCondition). Not written for any other promotion,
	 * whose copy is the JSON of before. A store older than 3.10.0 would ignore them and give the benefit to other articles:
	 * the head office never sends it one (HoPromotionService.receivesTargets).
	 */
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private List<String> targetCodes;
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private PromotionClearance clearanceCondition;

	/**
	 * 3.11.0 (ZEN, "Remise supplémentaire"): the extra percentage and its days, as stored. Not written for a promotion
	 * without one, whose copy is the JSON of before. Never sent to a store older than 3.11.0, which gets the promotion
	 * without them (HoPromotionService.receivesExtra).
	 */
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private Double extraDiscountPercentage;
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private LocalDate extraStartDate;
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private LocalDate extraEndDate;

	/**
	 * 3.12.0, topic 3: the steps of a progressive promotion and what follows the last piece, as stored. Not written for any
	 * other promotion, whose copy is the JSON of before. A store older than 3.12.0 cannot read the kind: the head office never
	 * sends it one (HoPromotionService.receivesProgressive).
	 */
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private String progressiveSteps;
	/**
	 * 3.12.0, topic 4c: true for a fixed amount taken on each piece. Not written for any other promotion. A store older than
	 * 3.12.0 would take the amount once for the line: the head office never sends it one (HoPromotionService.needs312).
	 */
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private Boolean discountPerPiece;
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private com.digithink.zsretail.core.model.enumeration.PromotionAfterLast progressiveAfterLast;
	/**
	 * 3.12.0, the linked offers: the parts of a promotion of scope LINKED (the articles to buy, those of the gift), by codes,
	 * sorted, and the gift's label. Not written for any other promotion, whose copy is the JSON of before. A store older than
	 * 3.12.0 cannot read the scope: the head office never sends it one (HoPromotionService.needs312).
	 */
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private List<com.digithink.zsretail.core.model.PromotionPart> parts;
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private String giftLabel;

	/** The copy of a promotion; reads its lazy group items and benefit item (call inside a transaction). */
	public static PromotionCopyDTO of(Promotion promotion) {
		PromotionCopyDTO copy = new PromotionCopyDTO();
		copy.code = promotion.getCode();
		copy.name = promotion.getName();
		copy.description = promotion.getDescription();
		copy.promotionType = promotion.getPromotionType();
		copy.scope = promotion.getScope();
		copy.itemCode = promotion.getItem() == null ? null : promotion.getItem().getItemCode();
		copy.itemFamilyCode = promotion.getItemFamily() == null ? null : promotion.getItemFamily().getCode();
		copy.itemSubFamilyCode = promotion.getItemSubFamily() == null ? null : promotion.getItemSubFamily().getCode();
		copy.itemCategoryCode = promotion.getItemCategory() == null ? null : promotion.getItemCategory().getCode();
		copy.itemSectionCode = promotion.getItemSection() == null ? null : promotion.getItemSection().getCode();
		copy.groupItemCodes = promotion.getGroupItems() == null ? new ArrayList<>()
				: promotion.getGroupItems().stream().map(Item::getItemCode).sorted().collect(Collectors.toList());
		copy.getItemCode = promotion.getGetItem() == null ? null : promotion.getGetItem().getItemCode();
		copy.navItemNo = promotion.getNavItemNo();
		copy.getNavItemNo = promotion.getGetNavItemNo();
		copy.groupNavItemNos = promotion.getGroupNavItemNos() == null ? new ArrayList<>()
				: promotion.getGroupNavItemNos().stream().sorted().collect(Collectors.toList());
		copy.minimumQuantity = promotion.getMinimumQuantity();
		copy.minimumAmount = promotion.getMinimumAmount();
		copy.benefitType = promotion.getBenefitType();
		copy.discountPercentage = promotion.getDiscountPercentage();
		copy.discountAmount = promotion.getDiscountAmount();
		copy.freeQuantity = promotion.getFreeQuantity();
		copy.startDate = promotion.getStartDate();
		copy.endDate = promotion.getEndDate();
		copy.requiresCode = promotion.getRequiresCode();
		copy.dayOfWeek = promotion.getDayOfWeek();
		copy.timeStart = promotion.getTimeStart();
		copy.timeEnd = promotion.getTimeEnd();
		copy.priority = promotion.getPriority();
		copy.active = promotion.getActive();
		if (promotion.getConventionId() != null) {
			// never a reserved promotion's copy without its convention: it would travel as a public one
			if (promotion.getConventionCode() == null || promotion.getConventionCode().trim().isEmpty()) {
				throw new IllegalStateException("The promotion " + promotion.getCode() + " is reserved to a convention:"
						+ " its copy needs the convention's code (PromotionConventionRule.label)");
			}
			copy.conventionCode = promotion.getConventionCode();
		}
		if (Promotion.isForMembers(promotion)) {
			copy.memberOnly = Boolean.TRUE;
			copy.memberLevelKeys = promotion.getMemberLevelKeys();
		}
		if (PromotionTargetRule.hasTargets(promotion)) {
			copy.targetCodes = promotion.getTargets().stream().map(PromotionTarget::getCode).sorted()
					.collect(Collectors.toList());
		}
		copy.clearanceCondition = promotion.getClearanceCondition() == PromotionClearance.ALL ? null
				: promotion.getClearanceCondition();
		copy.extraDiscountPercentage = promotion.getExtraDiscountPercentage();
		copy.extraStartDate = promotion.getExtraStartDate();
		copy.extraEndDate = promotion.getExtraEndDate();
		copy.progressiveSteps = promotion.getProgressiveSteps();
		copy.progressiveAfterLast = promotion.getProgressiveAfterLast();
		copy.discountPerPiece = Promotion.isPerPiece(promotion) ? Boolean.TRUE : null;
		if (Promotion.isLinked(promotion)) { // the parts of any other promotion are not even read (LAZY)
			copy.parts = promotion.getParts() == null ? new ArrayList<>() : promotion.getParts().stream()
					.sorted(java.util.Comparator.comparing((com.digithink.zsretail.core.model.PromotionPart part) -> part.getPart())
							.thenComparing(part -> part.getLevel()).thenComparing(part -> part.getCode()))
					.collect(Collectors.toList());
			copy.giftLabel = promotion.getGiftLabel();
		}
		return copy;
	}

	/** 3.11.0: the same promotion without its extra percentage, for a store that does not know it: the copy of before. */
	public PromotionCopyDTO withoutExtra() {
		extraDiscountPercentage = null;
		extraStartDate = null;
		extraEndDate = null;
		return this;
	}
}
