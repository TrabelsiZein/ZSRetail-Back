package com.digithink.zsretail.core.dto;

import java.util.ArrayList;
import java.util.List;

import com.digithink.zsretail.core.model.LoyaltyEarningTier;
import com.digithink.zsretail.core.model.LoyaltyProgramLevel;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Admin view of a loyalty program. Includes computed flags indicating which
 * actions are permitted on this record (edit, delete, deactivate).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class LoyaltyProgramDTO {

	private Long id;
	private String programCode;
	private String name;
	private String description;
	private String startDate;
	private String endDate;
	private Double pointsPerDinar;
	private Integer pointValueMillimes;
	private Integer minimumRedemptionPoints;
	/** 3.6.0, loyalty rule D: the balance to reach before a member's first conversion; null or 0: off. */
	private Integer firstConversionMinBalance;
	/** 3.10.0: the days when points cannot be used (yyyy-MM-dd), both included; both null: no suspension. */
	private String redemptionSuspendedFrom;
	private String redemptionSuspendedTo;
	/** 3.11.0: card numbers made by the application only; null or false: free entry. */
	private Boolean cardNumberAutomatic;
	/** 3.6.0, loyalty rule A: whether lines with a promotion or a discount earn points; null: yes. */
	private Boolean promotionLinesEarnPoints;
	/** 3.6.0, loyalty rule B: whether items at clearance price earn points; null: yes. */
	private Boolean clearanceLinesEarnPoints;
	private Double maximumRedemptionPercentage;
	private Integer pointsExpiryDays;
	/** Earning tiers sorted by threshold. Empty = flat program (pointsPerDinar for every ticket). */
	private List<LoyaltyEarningTier> earningTiers = new ArrayList<>();
	/** 3.8.0, loyalty member levels: the switch (false for a programme of before). */
	private Boolean levelsEnabled;
	/** 3.8.0: the levels' validity in months (0: the level follows the balance; 0 for a programme of before). */
	private Integer levelValidityMonths;
	/** 3.8.0: the levels sorted by starting points; empty when none. */
	private List<LoyaltyProgramLevel> levels = new ArrayList<>();
	private Boolean active;

	/** Number of loyalty transactions that reference this program. 0 = never used. */
	private long transactionCount;

	/** True when the program is currently applicable (active + within start/end window). */
	private boolean current;

	/** All fields may be edited (only true when transactionCount == 0). */
	private boolean canEditAll;

	/** Safe fields (name, description, endDate) may be edited. Always true unless program has ended. */
	private boolean canEditSafe;

	/** Program may be hard-deleted (only true when transactionCount == 0). */
	private boolean canDelete;

	/** Program may be deactivated (only true when it is currently active). */
	private boolean canDeactivate;
}
