package com.digithink.zsretail.core.link.dto;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.digithink.zsretail.core.model.LoyaltyEarningTier;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.LoyaltyProgramLevel;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Head office plan, step 4: the active loyalty program of the head office with its tiers, copies down of the LOYALTY
 * domain (record code PROGRAM:&lt;program code&gt;). Only the active program travels; a program closed or deleted at the
 * head office is answered as removed.
 */
@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class LoyaltyProgramCopyDTO {

	public static final String KIND = "PROGRAM";
	public static final String CODE_PREFIX = KIND + ":";

	/** Always PROGRAM. */
	private String kind = KIND;

	private String programCode;
	private String name;
	private String description;
	private LocalDate startDate;
	private LocalDate endDate;
	private Double pointsPerDinar;
	private Integer pointValueMillimes;
	private Integer minimumRedemptionPoints;
	/** 3.6.0, loyalty rule D: the balance to reach before a member's first conversion; null (an older head office) or 0: off. */
	private Integer firstConversionMinBalance;
	/** 3.10.0: the days when points cannot be used, both included; null (an older head office): none. Ignored by an older store. */
	private LocalDate redemptionSuspendedFrom;
	private LocalDate redemptionSuspendedTo;
	/** 3.11.0: card numbers made by the application only; null (an older head office) or false: free entry. Ignored by an older store. */
	private Boolean cardNumberAutomatic;
	/** 3.6.0, loyalty rules A and B: null (an older head office) or true: yes. */
	private Boolean promotionLinesEarnPoints;
	private Boolean clearanceLinesEarnPoints;
	private Double maximumRedemptionPercentage;
	private Integer pointsExpiryDays;

	/** Sorted by threshold; empty for a flat program. */
	private List<Tier> earningTiers = new ArrayList<>();

	/**
	 * 3.8.0, loyalty member levels: the switch and the validity in months as the head office holds them (null: off / 0,
	 * an older head office sends neither), and the levels sorted by starting points (empty for none). An older store
	 * ignores the three (ignoreUnknown).
	 */
	private Boolean levelsEnabled;
	private Integer levelValidityMonths;
	private List<Level> levels = new ArrayList<>();

	private Boolean active;

	public static String recordCode(String programCode) {
		return CODE_PREFIX + programCode;
	}

	public static LoyaltyProgramCopyDTO of(LoyaltyProgram program) {
		LoyaltyProgramCopyDTO copy = new LoyaltyProgramCopyDTO();
		copy.setProgramCode(program.getProgramCode());
		copy.setName(program.getName());
		copy.setDescription(program.getDescription());
		copy.setStartDate(program.getStartDate());
		copy.setEndDate(program.getEndDate());
		copy.setPointsPerDinar(program.getPointsPerDinar());
		copy.setPointValueMillimes(program.getPointValueMillimes());
		copy.setMinimumRedemptionPoints(program.getMinimumRedemptionPoints());
		copy.setFirstConversionMinBalance(program.getFirstConversionMinBalance());
		copy.setRedemptionSuspendedFrom(program.getRedemptionSuspendedFrom()); // 3.10.0
		copy.setRedemptionSuspendedTo(program.getRedemptionSuspendedTo());
		copy.setCardNumberAutomatic(program.getCardNumberAutomatic()); // 3.11.0
		copy.setPromotionLinesEarnPoints(program.getPromotionLinesEarnPoints());
		copy.setClearanceLinesEarnPoints(program.getClearanceLinesEarnPoints());
		copy.setMaximumRedemptionPercentage(program.getMaximumRedemptionPercentage());
		copy.setPointsExpiryDays(program.getPointsExpiryDays());
		List<Tier> tiers = new ArrayList<>();
		if (program.getEarningTiers() != null) {
			for (LoyaltyEarningTier tier : program.getEarningTiers()) {
				if (tier != null) {
					tiers.add(new Tier(tier.getThresholdAmount(), tier.getPointsPerDinar()));
				}
			}
		}
		tiers.sort(Comparator.comparing(Tier::getThresholdAmount, Comparator.nullsFirst(Comparator.naturalOrder())));
		copy.setEarningTiers(tiers);
		copy.setLevelsEnabled(program.getLevelsEnabled()); // 3.8.0, levels
		copy.setLevelValidityMonths(program.getLevelValidityMonths());
		List<Level> levels = new ArrayList<>();
		if (program.getLevels() != null) {
			for (LoyaltyProgramLevel level : program.getLevels()) {
				if (level != null) {
					levels.add(new Level(level.getName(), level.getMinPoints(), level.getLevelKey()));
				}
			}
		}
		levels.sort(Comparator.comparing(Level::getMinPoints, Comparator.nullsFirst(Comparator.naturalOrder()))
				.thenComparing(Level::getName, Comparator.nullsFirst(Comparator.naturalOrder())));
		copy.setLevels(levels);
		copy.setActive(program.getActive());
		return copy;
	}

	/** 3.8.0: one level, a label held from minPoints points. */
	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class Level {
		private String name;
		private Integer minPoints;
		/** 3.10.0: the level's fixed key; null from an older head office, ignored by an older store. */
		private String levelKey;
	}

	/** One earning tier: above thresholdAmount TND, pointsPerDinar on the whole ticket. */
	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class Tier {
		private Double thresholdAmount;
		private Double pointsPerDinar;
	}
}
