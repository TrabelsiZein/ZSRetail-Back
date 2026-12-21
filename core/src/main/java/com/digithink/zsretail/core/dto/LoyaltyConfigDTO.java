package com.digithink.zsretail.core.dto;

import java.util.List;

import com.digithink.zsretail.core.model.LoyaltyEarningTier;
import com.digithink.zsretail.core.model.LoyaltyProgramLevel;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Public loyalty configuration sent to the frontend on page load.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class LoyaltyConfigDTO {

	private boolean loyaltyEnabled;
	private LoyaltyProgramDTO activeProgram;

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class LoyaltyProgramDTO {
		private Long id;
		private String programCode;
		private String name;
		private String description;
		private String startDate;
		private String endDate;
		private Double pointsPerDinar;
		private Integer pointValueMillimes;
		private Integer minimumRedemptionPoints;
		private Double maximumRedemptionPercentage;
		private Integer pointsExpiryDays;
		/**
		 * 3.1.1: the earning tiers, ascending thresholds (empty: a flat program), so the till can show the points a
		 * ticket will earn with the sale's rule (LoyaltyService.earnPoints).
		 */
		private List<LoyaltyEarningTier> earningTiers;
		/** 3.6.0, loyalty rule D: the balance to reach before a member's first conversion; null or 0: off. */
		private Integer firstConversionMinBalance;
		/** 3.6.0, loyalty rules A and B: whether promoted / discounted lines and clearance lines earn; null: yes. */
		private Boolean promotionLinesEarnPoints;
		private Boolean clearanceLinesEarnPoints;
		/** 3.8.0, loyalty member levels: the switch (false for a programme of before), the validity in months (0), the
		 * levels sorted by starting points (empty). Settings only in step B1: no member's level is shown yet. */
		private Boolean levelsEnabled;
		private Integer levelValidityMonths;
		private List<LoyaltyProgramLevel> levels;
		/** 3.10.0: the days when points cannot be used (yyyy-MM-dd), both included; both null: no suspension. */
		private String redemptionSuspendedFrom;
		private String redemptionSuspendedTo;
		/** 3.10.0: today is one of them, by the server's date (the till never compares the dates itself). */
		private boolean redemptionSuspended;
		/** 3.11.0: true: a new member's card number is made by the application, none may be typed; false: free entry. */
		private boolean cardNumberAutomatic;
	}
}
