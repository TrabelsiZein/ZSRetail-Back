package com.digithink.zsretail.core.model;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.HashSet;
import java.util.Set;

import javax.persistence.CollectionTable;
import javax.persistence.Column;
import javax.persistence.ElementCollection;
import javax.persistence.Entity;
import javax.persistence.EnumType;
import javax.persistence.Enumerated;
import javax.persistence.FetchType;
import javax.persistence.ForeignKey;
import javax.persistence.Index;
import javax.persistence.JoinColumn;
import javax.persistence.JoinTable;
import javax.persistence.ManyToMany;
import javax.persistence.ManyToOne;
import javax.persistence.OrderBy;
import javax.persistence.Table;

import org.hibernate.annotations.BatchSize;

import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionClearance;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.model.enumeration.RecordOrigin;

import com.digithink.zsretail.core.utils.WholeQuantityDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/**
 * Promotion entity — configurable commercial incentive rules.
 *
 * Scope determines the target (specific item, family, subfamily, or whole cart).
 * BenefitType determines what the customer gets (% off, fixed TND off, free units).
 *
 * Types supported (see PromotionType enum):
 *   SIMPLE_DISCOUNT    — scope=ITEM/ITEM_FAMILY/ITEM_SUBFAMILY, no threshold, benefitType=PERCENTAGE/FIXED
 *   QUANTITY_PROMOTION — scope=ITEM/ITEM_FAMILY/ITEM_SUBFAMILY, minimumQuantity required,
 *                        benefitType=PERCENTAGE/FIXED/FREE_QUANTITY (Buy N Get M Free)
 *   CART_DISCOUNT      — scope=CART, optional minimumAmount, benefitType=PERCENTAGE/FIXED
 */
@Entity
@Table(
	name = "promotion",
	indexes = {
		@Index(name = "idx_promotion_scope",              columnList = "scope"),
		@Index(name = "idx_promotion_active_dates",       columnList = "active,start_date,end_date"),
		@Index(name = "idx_promotion_item_id",            columnList = "item_id"),
		@Index(name = "idx_promotion_item_family_id",     columnList = "item_family_id"),
		@Index(name = "idx_promotion_item_sub_family_id", columnList = "item_sub_family_id"),
		@Index(name = "idx_promotion_item_category_id",   columnList = "item_category_id"),
		@Index(name = "idx_promotion_item_section_id",    columnList = "item_section_id"),
		@Index(name = "idx_promotion_nav_item_no",        columnList = "nav_item_no")
	}
)
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class Promotion extends _BaseEntity {

	// ─── Identity ────────────────────────────────────────────────────────────

	@Column(nullable = false, unique = true, length = 100)
	private String code;

	@Column(nullable = false)
	private String name;

	@Column(columnDefinition = "NVARCHAR(MAX)")
	private String description;

	// ─── Promotion Type ───────────────────────────────────────────────────────

	/**
	 * High-level promotion type — drives UI flow and POS calculation logic.
	 * SIMPLE_DISCOUNT: no quantity threshold, discount on item/family/subfamily.
	 * QUANTITY_PROMOTION: requires minimumQuantity; benefit can be % off, fixed off, or free items.
	 * CART_DISCOUNT: applied to whole cart total; optionally requires minimumAmount.
	 */
	@Enumerated(EnumType.STRING)
	@Column(name = "promotion_type", nullable = false, length = 30)
	private PromotionType promotionType;

	// ─── Scope & Target ──────────────────────────────────────────────────────

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 30)
	private PromotionScope scope;

	/** Populated when scope = ITEM */
	@ManyToOne
	@JoinColumn(name = "item_id")
	private Item item;

	/**
	 * Scope ITEM, 3.1.0 (ZEN): the NAV item number targeted instead of one item row: every item carrying it in
	 * item.nav_item_no (all the variants, also the ones synced after the promotion). Never set together with item.
	 */
	@Column(name = "nav_item_no")
	private String navItemNo;

	/** Populated when scope = ITEM_FAMILY */
	@ManyToOne
	@JoinColumn(name = "item_family_id")
	private ItemFamily itemFamily;

	/** Populated when scope = ITEM_SUBFAMILY */
	@ManyToOne
	@JoinColumn(name = "item_sub_family_id")
	private ItemSubFamily itemSubFamily;

	/** Populated when scope = CATEGORY (3.1.0, ZEN): the catégorie, the level above the family. */
	@ManyToOne
	@JoinColumn(name = "item_category_id")
	private ItemCategory itemCategory;

	/** Populated when scope = SECTION (3.1.0, ZEN): the section, the level below the sub-family. */
	@ManyToOne
	@JoinColumn(name = "item_section_id")
	private ItemSection itemSection;

	/**
	 * Populated when scope = ITEM_GROUP — an arbitrary curated set of items this
	 * promotion targets (not necessarily a family/subfamily).
	 * Kept LAZY and excluded from equals/hashCode/toString so the POS scan path
	 * (which matches promotions by item/family/subfamily FK) never loads it.
	 */
	@ManyToMany(fetch = FetchType.LAZY)
	@JoinTable(
		name = "promotion_group_item",
		joinColumns = @JoinColumn(name = "promotion_id"),
		inverseJoinColumns = @JoinColumn(name = "item_id"),
		indexes = @Index(name = "idx_promo_group_item_item", columnList = "item_id"))
	// Admin UI only needs id/itemCode/name per member — keep the JSON payload flat
	@com.fasterxml.jackson.annotation.JsonIgnoreProperties({"itemFamily", "itemSubFamily"})
	// 3.1.0: read by distinct id (Item equality leaves out the id: items sent as { id } were collapsed into one);
	// PromotionService.save loads them from the database
	@JsonDeserialize(using = com.digithink.zsretail.core.utils.GroupItemsDeserializer.class)
	@lombok.ToString.Exclude
	@lombok.EqualsAndHashCode.Exclude
	private Set<Item> groupItems = new HashSet<>();

	/**
	 * Scope ITEM_GROUP, 3.1.0 (ZEN): NAV item numbers of the group, each standing for all its variants (as
	 * {@link #navItemNo}); a group holds item rows, NAV item numbers or both. LAZY, read only for an item carrying a
	 * NAV item number.
	 */
	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(
		name = "promotion_group_nav_item",
		joinColumns = @JoinColumn(name = "promotion_id"),
		indexes = @Index(name = "idx_promo_group_nav_item_nav", columnList = "nav_item_no"))
	@Column(name = "nav_item_no", nullable = false)
	@lombok.ToString.Exclude
	@lombok.EqualsAndHashCode.Exclude
	private Set<String> groupNavItemNos = new HashSet<>();

	/**
	 * 3.10.0 (docs/modules/promotion.md, "Several targets of the same level"): the targets of an ITEM_FAMILY, ITEM_SUBFAMILY,
	 * SECTION or CATEGORY promotion that has two or more, by code, all of its scope; the scope's own column above is then
	 * null. Empty for every other promotion: one target stays in its own column, except a DIVISION promotion's, always here
	 * (a division has no record). In a request: absent keeps the stored ones (PromotionTargetRule). LAZY, read by the
	 * engine only for a promotion without its own target.
	 */
	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(
		name = "promotion_target",
		joinColumns = @JoinColumn(name = "promotion_id"),
		foreignKey = @ForeignKey(name = "fk_promotion_target_promotion"),
		indexes = @Index(name = "idx_promotion_target_code", columnList = "target_level,code"))
	@OrderBy("code")
	@BatchSize(size = 100)
	@lombok.ToString.Exclude
	@lombok.EqualsAndHashCode.Exclude
	private Set<PromotionTarget> targets;

	/**
	 * 3.12.0, the linked offers (docs/modules/promotion.md, "Linked offers"): the parts of a promotion of scope LINKED: the
	 * articles to buy and the articles the gift is taken from, each a list of rows (a level and a code). Empty for every
	 * other promotion (PromotionLinkedRule). LAZY: read by the engine only for a linked offer. Locked once the promotion is
	 * used in a sale.
	 */
	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(
		name = "promotion_part",
		joinColumns = @JoinColumn(name = "promotion_id"),
		foreignKey = @ForeignKey(name = "fk_promotion_part_promotion"))
	@BatchSize(size = 100)
	@lombok.ToString.Exclude
	@lombok.EqualsAndHashCode.Exclude
	private Set<PromotionPart> parts;

	/** 3.12.0, the linked offers: what the till calls the gift ("une ceinture"); null: the promotion's name. */
	@Column(name = "gift_label", length = 100)
	private String giftLabel;

	/**
	 * Optional cross-product benefit target (QUANTITY_PROMOTION only).
	 * When set, the benefit (percentage / fixed / free units) applies to THIS
	 * item instead of the purchased one: "buy N of <target> → benefit on getItem".
	 * Null = benefit applies to the purchased product itself (previous behavior).
	 * Cross-product promotions are evaluated exclusively by the cart pass —
	 * the per-item scan path skips them so the buy line is never discounted.
	 * LAZY: the scan path only null-checks / reads the id, which a proxy
	 * serves without loading the Item (and its EAGER family/subfamily).
	 */
	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "get_item_id")
	@com.fasterxml.jackson.annotation.JsonIgnoreProperties(
			{"itemFamily", "itemSubFamily", "hibernateLazyInitializer", "handler"})
	@lombok.ToString.Exclude
	private Item getItem;

	/**
	 * 3.1.0 (ZEN): the cross-product benefit on any variant of this NAV item number, instead of one item row (getItem).
	 * The cart pass gives its free pieces (or entitled units) to the cart lines of its variants; the per-item pass skips
	 * a promotion carrying it, as one carrying getItem.
	 */
	@Column(name = "get_nav_item_no")
	private String getNavItemNo;

	// ─── Thresholds (conditions) ──────────────────────────────────────────────

	/** Minimum quantity of matching items required to trigger the promotion (Types C & D). Null = no threshold. */
	@Column(name = "minimum_quantity")
	@JsonDeserialize(using = WholeQuantityDeserializer.class) // 2.2.1: whole only, 1.5 refused (400)
	private Integer minimumQuantity;

	/** Minimum cart total (TTC) to trigger the promotion (Type E / CART scope). Null = no threshold. */
	@Column(name = "minimum_amount")
	private Double minimumAmount;

	// ─── Benefit (action) ────────────────────────────────────────────────────

	@Enumerated(EnumType.STRING)
	@Column(name = "benefit_type", nullable = false, length = 30)
	private PromotionBenefitType benefitType;

	/** Discount percentage 0–100. Used when benefitType = PERCENTAGE_DISCOUNT. */
	@Column(name = "discount_percentage")
	private Double discountPercentage;

	/** Fixed discount in TND. Used when benefitType = FIXED_DISCOUNT. */
	@Column(name = "discount_amount")
	private Double discountAmount;

	/**
	 * 3.12.0, topic 4c (docs/modules/promotion.md, "A fixed amount per piece"): with a fixed amount, true: the amount is taken
	 * on each paid piece of the line (3 x 20 with 5 off pay 45); null: once for the line, as before (55). Kept by the save only
	 * on a fixed amount, never on a ticket's promotion nor with an article given, whose amount is per piece already
	 * (PromotionPerPieceRule). Read through {@link #isPerPiece}. Locked once the promotion is used in a sale.
	 */
	@Column(name = "discount_per_piece")
	private Boolean discountPerPiece;

	/**
	 * Number of units given for free.
	 * Used when benefitType = FREE_QUANTITY (Buy minimumQuantity Get freeQuantity free).
	 */
	@Column(name = "free_quantity")
	@JsonDeserialize(using = WholeQuantityDeserializer.class) // 2.2.1: whole only, 1.5 refused (400)
	private Integer freeQuantity;

	// ─── Validity ────────────────────────────────────────────────────────────

	/** Promotion valid from this date (inclusive). Null = no start restriction. */
	@Column(name = "start_date")
	private LocalDate startDate;

	/** Promotion valid until this date (inclusive). Null = open-ended. */
	@Column(name = "end_date")
	private LocalDate endDate;

	// ─── Promo Code ──────────────────────────────────────────────────────────

	/**
	 * When true, this promotion is NOT applied automatically by the engine.
	 * The cashier must manually enter the promotion's code at POS to activate it.
	 * The code field (already unique) serves as the promo code to enter.
	 */
	@Column(name = "requires_code", nullable = false)
	private Boolean requiresCode = false;

	// ─── Time Restriction (Happy Hour / Flash Sale) ───────────────────────────

	/**
	 * Comma-separated days of week this promotion is active.
	 * Values: MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY, SATURDAY, SUNDAY.
	 * Null = active every day.
	 * Example: "MONDAY,FRIDAY" = active only on Mondays and Fridays.
	 */
	@Column(name = "day_of_week", length = 100)
	private String dayOfWeek;

	/** Time of day from which the promotion is active. Null = no start time restriction. */
	@Column(name = "time_start")
	private LocalTime timeStart;

	/** Time of day until which the promotion is active. Null = no end time restriction. */
	@Column(name = "time_end")
	private LocalTime timeEnd;

	/**
	 * Resolution priority when multiple promotions match.
	 * Higher value = applied first. Default 0.
	 */
	@Column(nullable = false)
	private Integer priority = 0;

	// ─── Origin (head office plan, task 3.2) ──────────────────────────────────

	/**
	 * HEAD_OFFICE for a promotion received from the head office (read-only at the store); null or LOCAL for a promotion
	 * made at the store. Written only by the pull job: sent in JSON, never read from a request.
	 */
	@Enumerated(EnumType.STRING)
	@Column(length = 20)
	@com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
	private RecordOrigin origin;

	// ─── Réservée à (3.6.0, conventions step 2, part B1) ─────────────────────

	/**
	 * The convention this promotion is reserved to (docs/modules/promotion.md, "Réservée à"); null: everybody, as before.
	 * A plain id, not a relation: the promotion's JSON stays flat and the engine compares ids only. The foreign key
	 * fk_promotion_convention and the index ix_promotion_convention are the script's (db/3.6.0/update.sql). Its save rules:
	 * PromotionConventionRule (the convention exists; never a free or a cross-product promotion; never on a head office
	 * before step 6; ignored, the stored value kept, while convention.enabled is off; locked once the promotion is used).
	 */
	@Column(name = "convention_id")
	private Long conventionId;

	/**
	 * The convention's code, for reading only (the list, the event log): filled by PromotionConventionRule.label where a
	 * promotion is shown, never stored, never read from a request. Not a @Formula: core's other tables are read without
	 * the convention tables in many tests and screens.
	 */
	@javax.persistence.Transient
	@com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
	private String conventionCode;

	// ─── Soldé condition (3.10.0, ZEN) ───────────────────────────────────────

	/**
	 * Which articles of the target it is for: the soldé ones only, or those not soldé (docs/modules/promotion.md, "Soldé
	 * condition"); null: all, as before. In a request: absent keeps the stored value, ALL is stored as null. Never on a
	 * ticket discount (scope CART). Locked once the promotion is used.
	 */
	@Enumerated(EnumType.STRING)
	@Column(name = "clearance_condition", length = 20)
	private PromotionClearance clearanceCondition;

	// ─── For loyalty members (3.10.0, step B2) ───────────────────────────────

	/**
	 * True: for the loyalty members only (docs/modules/promotion.md, "For loyalty members"); null: everybody, as before.
	 * Never with a convention. In a request: absent keeps the stored value, false is everybody (stored as null). Its
	 * rules: PromotionMemberRule; locked once the promotion is used, as conventionId.
	 */
	@Column(name = "member_only")
	private Boolean memberOnly;

	/**
	 * With memberOnly: the fixed keys of the loyalty levels it is for (LoyaltyProgramLevel.levelKey), comma-separated as
	 * dayOfWeek; null: every member. In a request: absent keeps the stored keys, an empty text is every member.
	 */
	@Column(name = "member_level_keys", length = MEMBER_LEVEL_KEYS_MAX)
	private String memberLevelKeys;

	public static final int MEMBER_LEVEL_KEYS_MAX = 1000;

	/** The names of memberLevelKeys, for the event log only (PromotionMemberRule.label): never stored nor in the JSON. */
	@javax.persistence.Transient
	@com.fasterxml.jackson.annotation.JsonIgnore
	private String memberLevelNames;

	// ─── Remise supplémentaire (3.11.0, ZEN) ─────────────────────────────────

	/**
	 * An extra percentage taken automatically on the price after the promotion, on its own dates
	 * (docs/modules/promotion.md, "Remise supplémentaire"): 50 % then 20 % is 60 %. Null: none, every promotion of before.
	 * In a request: absent keeps the stored extra, 0 removes it. Its rules: PromotionExtraRule. Never locked: it may be
	 * added, changed or removed on a promotion already used.
	 */
	@Column(name = "extra_discount_percentage")
	private Double extraDiscountPercentage;

	/** With an extra: its first day (always set). */
	@Column(name = "extra_start_date")
	private LocalDate extraStartDate;

	/** With an extra: its last day, included; null: it stops with the promotion. */
	@Column(name = "extra_end_date")
	private LocalDate extraEndDate;

	// ─── The progressive promotion (3.12.0, topic 3) ─────────────────────────────────

	/**
	 * benefitType PROGRESSIVE_DISCOUNT only (docs/modules/promotion.md, "The progressive promotion"): the percentage of each
	 * piece from the 2nd to the last one, "piece:percentage" separated by ";": "2:10;3:30;4:40". Every piece has its step, 0
	 * allowed ("buy 2, the 3rd at 20 %" is "2:0;3:20"); the 1st piece has none. Read by PromotionSteps only; checked and
	 * written in its stored form by the save (PromotionStepsRule), which also sets minimumQuantity to the first piece with a
	 * percentage above 0. Null for every other promotion. Locked once the promotion is used in a sale.
	 */
	@Column(name = "progressive_steps", length = 255)
	private String progressiveSteps;

	/** With steps: what the pieces past the last one get; set by the save (NEW_CYCLE when nothing is sent). */
	@Enumerated(EnumType.STRING)
	@Column(name = "progressive_after_last", length = 20)
	private com.digithink.zsretail.core.model.enumeration.PromotionAfterLast progressiveAfterLast;

	/** For the loyalty members only. */
	public static boolean isForMembers(Promotion promotion) {
		return Boolean.TRUE.equals(promotion.getMemberOnly());
	}

	/** 3.12.0: a linked offer (scope LINKED): its articles are in its parts, the cart pass gives its gift (PromotionGifts). */
	public static boolean isLinked(Promotion promotion) {
		return promotion != null && promotion.getPromotionType() == PromotionType.LINKED_OFFER;
	}

	/** 3.12.0, topic 4c: a fixed amount taken on each paid piece of the line. */
	public static boolean isPerPiece(Promotion promotion) {
		return promotion != null && promotion.getBenefitType() == PromotionBenefitType.FIXED_DISCOUNT
				&& Boolean.TRUE.equals(promotion.getDiscountPerPiece());
	}
}
