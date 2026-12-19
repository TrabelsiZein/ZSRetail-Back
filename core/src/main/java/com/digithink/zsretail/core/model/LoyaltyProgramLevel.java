package com.digithink.zsretail.core.model;

import javax.persistence.Column;
import javax.persistence.Embeddable;

import org.hibernate.annotations.Nationalized;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/**
 * 3.8.0, loyalty member levels (docs/modules/loyalty.md, "Levels (3.8.0)"): one level of a loyalty programme, a label a
 * member holds from minPoints points. A label only: it never changes the points earned, spent or given back. Stored in
 * loyalty_program_level, as the earning tiers in loyalty_program_tier; the programme's list is sorted by minPoints when
 * it is read (LoyaltyLevels.sorted).
 */
@Embeddable
@Data
@NoArgsConstructor
@AllArgsConstructor
public class LoyaltyProgramLevel {

	public static final int NAME_MAX = 50;

	/** The level's name as members and cashiers read it ("Argent", "Or", an Arabic name): nvarchar. */
	@Nationalized
	@Column(name = "name", nullable = false, length = NAME_MAX)
	private String name;

	/** The balance from which a member is at this level; whole points (a decimal in a request is refused). */
	@Column(name = "min_points", nullable = false)
	@JsonDeserialize(using = LoyaltyLevelNumbers.MinPoints.class)
	private Integer minPoints;

	/**
	 * 3.10.0: the level's fixed key, created once (LoyaltyLevels.assignKeys; db/3.10.0/update.sql for the levels of
	 * before) and kept when the level is renamed or starts at other points; never shown. Not a part of what a level is:
	 * two levels are equal by name and starting points, so a key alone never counts as a change of the levels (no
	 * reclassification of the members). Null: a level saved by an older version since the script.
	 */
	@EqualsAndHashCode.Exclude
	@Column(name = "level_key", length = 36)
	private String levelKey;

	/** A level without its key. */
	public LoyaltyProgramLevel(String name, Integer minPoints) {
		this(name, minPoints, null);
	}
}
