package com.digithink.zsretail.core.model;

import java.time.LocalDate;
import java.util.List;

import javax.persistence.CollectionTable;
import javax.persistence.Column;
import javax.persistence.ElementCollection;
import javax.persistence.Entity;
import javax.persistence.EnumType;
import javax.persistence.Enumerated;
import javax.persistence.FetchType;
import javax.persistence.JoinColumn;
import javax.persistence.Table;

import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;

import com.digithink.zsretail.core.model.enumeration.RecordOrigin;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/**
 * Loyalty program entity - the "rate card" configuration for the loyalty program.
 * Only one program can be active at a time. Creating a new program closes the previous one.
 * Past programs are immutable (audit trail).
 */
@Entity
@Table(name = "loyalty_program")
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class LoyaltyProgram extends _BaseEntity {

	@Column(name = "program_code", nullable = false, unique = true, length = 50)
	private String programCode;

	@Column(nullable = false, length = 200)
	private String name;

	@Column(columnDefinition = "TEXT")
	private String description;

	@Column(name = "start_date", nullable = false)
	private LocalDate startDate;

	/** Null means this is the currently active program */
	@Column(name = "end_date")
	private LocalDate endDate;

	/** Points earned per TND spent (e.g. 1.0 = 1 point per TND) */
	@Column(name = "points_per_dinar", nullable = false)
	private Double pointsPerDinar = 1.0;

	/** TND value of 1 point expressed in millimes (e.g. 10 = 0.010 TND per point → 100 pts = 1 TND) */
	@Column(name = "point_value_millimes", nullable = false)
	private Integer pointValueMillimes = 10;

	/** Minimum number of points required before redemption is allowed */
	@Column(name = "minimum_redemption_points", nullable = false)
	private Integer minimumRedemptionPoints = 100;

	/**
	 * 3.6.0, loyalty rule D: the balance a member who has never converted points must reach before the first conversion
	 * (LoyaltyMember.firstConversionAt null); after it, only minimumRedemptionPoints applies. Null or 0: off (every
	 * programme of before). Not locked by the programme's transactions: it may change at any time.
	 */
	@Column(name = "first_conversion_min_balance")
	private Integer firstConversionMinBalance;

	/**
	 * 3.10.0 (ZEN, the soldes): the days when points cannot be used, both included; earning and the points given back by a
	 * return are not concerned. Both or neither: null, no suspension (every programme of before). Not the programme's own
	 * period (startDate, endDate), and not locked by its transactions.
	 */
	@Column(name = "redemption_suspended_from")
	private LocalDate redemptionSuspendedFrom;

	@Column(name = "redemption_suspended_to")
	private LocalDate redemptionSuspendedTo;

	/**
	 * 3.11.0 (ZEN): the members' card numbers are made by the application only: a member created from a screen with a typed
	 * number is refused. Null or false: free entry (every programme of before). Not locked by the programme's transactions;
	 * the Excel import and the members a store sends keep their own numbers.
	 */
	@Column(name = "card_number_automatic")
	private Boolean cardNumberAutomatic;

	/**
	 * 3.6.0, loyalty rule A: whether lines with a promotion or a discount earn points. Null or true: yes (every programme
	 * of before). False: a line whose discount source is PROMOTION, MANUAL or SALES_DISCOUNT, or a convention line, earns
	 * nothing (SALES_PRICE earns), and a ticket with a header discount earns nothing at all (LoyaltyEligibility). Not
	 * locked by the programme's transactions.
	 */
	@Column(name = "promotion_lines_earn_points")
	private Boolean promotionLinesEarnPoints;

	/**
	 * 3.6.0, loyalty rule B: whether items at clearance price earn points. Null or true: yes. False: a line of an item
	 * flagged clearance sold below its public price earns nothing (LoyaltyEligibility). Not locked by the programme's
	 * transactions.
	 */
	@Column(name = "clearance_lines_earn_points")
	private Boolean clearanceLinesEarnPoints;

	/** Maximum percentage of the sale total that can be paid with loyalty points (e.g. 30.0 = 30%) */
	@Column(name = "maximum_redemption_percentage", nullable = false)
	private Double maximumRedemptionPercentage = 30.0;

	/** Days after earning before points expire. Null = points never expire */
	@Column(name = "points_expiry_days")
	private Integer pointsExpiryDays;

	/**
	 * Optional earning tiers ("above X TND: Y points per TND", applied to the whole
	 * ticket). Empty = pointsPerDinar for every ticket (flat program).
	 * Null in a create/update request = not provided (update leaves tiers unchanged).
	 * Loaded eagerly with its own SELECT so it is never join-fetched with other collections.
	 */
	@ElementCollection(fetch = FetchType.EAGER)
	@Fetch(FetchMode.SELECT)
	@CollectionTable(name = "loyalty_program_tier", joinColumns = @JoinColumn(name = "loyalty_program_id"))
	private List<LoyaltyEarningTier> earningTiers;

	/**
	 * 3.8.0, loyalty member levels (docs/modules/loyalty.md, "Levels (3.8.0)"): the switch. Null (every programme of
	 * before) or false: off. Never locked by the programme's transactions; absent from an update = unchanged.
	 */
	@Column(name = "levels_enabled")
	private Boolean levelsEnabled;

	/**
	 * 3.8.0: how long a level holds without a purchase, in months; null (every programme of before) or 0: the level
	 * follows the balance at every change. A whole number (LoyaltyLevelNumbers); never locked; absent from an update =
	 * unchanged, an empty text = 0.
	 */
	@Column(name = "level_validity_months")
	@JsonDeserialize(using = LoyaltyLevelNumbers.ValidityMonths.class)
	private Integer levelValidityMonths;

	/**
	 * 3.8.0: the levels (name, starting points), modelled on the earning tiers: loaded eagerly with their own SELECT,
	 * replaced as a whole, read sorted by starting points (LoyaltyLevels.sorted). Checked only with the switch on
	 * (LoyaltyLevels.normalize). Null in a create/update request = not provided (an update leaves them unchanged).
	 */
	@ElementCollection(fetch = FetchType.EAGER)
	@Fetch(FetchMode.SELECT)
	@CollectionTable(name = "loyalty_program_level", joinColumns = @JoinColumn(name = "loyalty_program_id"))
	private List<LoyaltyProgramLevel> levels;

	/**
	 * 3.8.0, B5: a reclassification of every member asked (docs/modules/loyalty.md, "The night run (B5)"): set to the
	 * time of the change by a save that changes the levels (the switch going on, the list, the validity) or makes a new
	 * programme with its levels on; cleared by the run that classified every member with these levels, only when it
	 * still holds the time that run read (a change during the run asks for another). Null: none asked. Never read from or
	 * written to JSON, never copied down.
	 */
	@Column(name = "levels_reclass_requested_at")
	@com.fasterxml.jackson.annotation.JsonIgnore
	private java.time.LocalDateTime levelsReclassRequestedAt;

	/**
	 * Head office plan, step 4: HEAD_OFFICE for the program received from the head office on a store whose loyalty it
	 * owns; null or LOCAL otherwise (set inactive at the first pull there). Never read from JSON.
	 */
	@Enumerated(EnumType.STRING)
	@Column(length = 20)
	@JsonProperty(access = JsonProperty.Access.READ_ONLY)
	private RecordOrigin origin;
}
