package com.digithink.zsretail.core.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.digithink.zsretail.core.exception.LoyaltyLevelRefusal;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.LoyaltyProgramLevel;

/**
 * 3.8.0, loyalty member levels, step B1 (docs/modules/loyalty.md, "Levels (3.8.0)"): the rules of a programme's levels
 * and their validity, beside the earning tiers' (LoyaltyService.normalizeTiers). Settings only: no member's level is
 * computed here yet.
 * <ul>
 * <li><b>Always</b> (what a level is): each level has a name of at most {@value LoyaltyProgramLevel#NAME_MAX} characters
 * and starting points (a whole number: LoyaltyLevelNumbers at the JSON reading).</li>
 * <li><b>Levels on</b>: 1 to {@value #MAX_LEVELS} levels; each name trimmed, not empty, unique case ignored; starting
 * points 0 or more, unique; exactly one level at 0 (every member always has one); the validity 0 or more months.</li>
 * <li><b>Levels off</b>: the list and the validity are kept as given (only sorted), never checked further.</li>
 * </ul>
 * The first problem in the list's order is refused (LoyaltyLevelRefusal, its code and values).
 */
public final class LoyaltyLevels {

	public static final int MIN_LEVELS = 1;
	public static final int MAX_LEVELS = 10;

	private static final Comparator<LoyaltyProgramLevel> ORDER = Comparator
			.comparing(LoyaltyProgramLevel::getMinPoints, Comparator.nullsFirst(Comparator.naturalOrder()))
			.thenComparing(LoyaltyProgramLevel::getName, Comparator.nullsFirst(Comparator.naturalOrder()));

	private LoyaltyLevels() {
	}

	/** Whether a programme's levels are on (null: off, every programme of before). */
	public static boolean enabled(LoyaltyProgram program) {
		return program != null && Boolean.TRUE.equals(program.getLevelsEnabled());
	}

	/** A programme's validity in months; null (every programme of before) is 0. */
	public static int validityMonths(LoyaltyProgram program) {
		return program == null || program.getLevelValidityMonths() == null ? 0 : program.getLevelValidityMonths();
	}

	/** The programme's levels as sorted copies (ascending starting points); never null. */
	public static List<LoyaltyProgramLevel> sorted(LoyaltyProgram program) {
		return sortedCopies(program == null ? null : program.getLevels());
	}

	/** Sorted copies of levels (ascending starting points, then name); null gives an empty list. */
	public static List<LoyaltyProgramLevel> sortedCopies(List<LoyaltyProgramLevel> levels) {
		List<LoyaltyProgramLevel> copies = new ArrayList<>();
		if (levels != null) {
			for (LoyaltyProgramLevel level : levels) {
				if (level != null) {
					copies.add(new LoyaltyProgramLevel(level.getName(), level.getMinPoints()));
				}
			}
		}
		copies.sort(ORDER);
		return copies;
	}

	/**
	 * Checks the levels of a create or update request for the state the programme will have (levels on or off) and
	 * gives them sorted; null stays null ("not provided"). Levels on: names trimmed.
	 */
	public static List<LoyaltyProgramLevel> normalize(List<LoyaltyProgramLevel> levels, boolean enabled) {
		if (levels == null) {
			return null;
		}
		List<LoyaltyProgramLevel> result = new ArrayList<>();
		for (int i = 0; i < levels.size(); i++) {
			LoyaltyProgramLevel level = levels.get(i);
			int place = i + 1;
			if (level == null || level.getName() == null) {
				throw nameEmpty(place);
			}
			if (level.getMinPoints() == null) {
				throw minPointsInvalid(place, null);
			}
			String name = enabled ? level.getName().trim() : level.getName();
			if (name.length() > LoyaltyProgramLevel.NAME_MAX) {
				throw new LoyaltyLevelRefusal(LoyaltyLevelRefusal.NAME_TOO_LONG, "Level " + place + ": a name has at most "
						+ LoyaltyProgramLevel.NAME_MAX + " characters", "level", place, "max", LoyaltyProgramLevel.NAME_MAX);
			}
			result.add(new LoyaltyProgramLevel(name, level.getMinPoints()));
		}
		if (enabled) {
			check(result);
		}
		result.sort(ORDER);
		return result;
	}

	/** Levels on: the count, each name and starting points in the list's order, then the level at 0. */
	private static void check(List<LoyaltyProgramLevel> levels) {
		if (levels.size() < MIN_LEVELS || levels.size() > MAX_LEVELS) {
			throw new LoyaltyLevelRefusal(LoyaltyLevelRefusal.COUNT, "Levels on: between " + MIN_LEVELS + " and "
					+ MAX_LEVELS + " levels (" + levels.size() + " given)", "count", levels.size(), "min", MIN_LEVELS,
					"max", MAX_LEVELS);
		}
		Map<String, Integer> names = new HashMap<>();
		Map<Integer, Integer> starts = new HashMap<>();
		for (int i = 0; i < levels.size(); i++) {
			LoyaltyProgramLevel level = levels.get(i);
			int place = i + 1;
			if (level.getName().isEmpty()) {
				throw nameEmpty(place);
			}
			if (names.putIfAbsent(level.getName().toLowerCase(Locale.ROOT), place) != null) {
				throw new LoyaltyLevelRefusal(LoyaltyLevelRefusal.NAME_DUPLICATE, "Level " + place
						+ ": two levels cannot have the same name: " + level.getName(), "level", place, "name",
						level.getName());
			}
			if (level.getMinPoints() < 0) {
				throw minPointsInvalid(place, level.getMinPoints());
			}
			if (starts.putIfAbsent(level.getMinPoints(), place) != null) {
				throw new LoyaltyLevelRefusal(LoyaltyLevelRefusal.MIN_POINTS_DUPLICATE, "Level " + place
						+ ": two levels cannot start at the same points: " + level.getMinPoints(), "level", place,
						"minPoints", level.getMinPoints());
			}
		}
		if (!starts.containsKey(0)) {
			throw new LoyaltyLevelRefusal(LoyaltyLevelRefusal.NONE_AT_ZERO,
					"Levels on: one level must start at 0 points, so every member has a level");
		}
	}

	/** The validity of a request for the state the programme will have: levels on, 0 or more (null is 0). */
	public static void checkValidity(Integer months, boolean enabled) {
		if (enabled && months != null && months < 0) {
			throw new LoyaltyLevelRefusal(LoyaltyLevelRefusal.VALIDITY_INVALID,
					"The levels' validity must be a whole number of months, 0 or more: " + months, "value", months);
		}
	}

	private static LoyaltyLevelRefusal nameEmpty(int place) {
		return new LoyaltyLevelRefusal(LoyaltyLevelRefusal.NAME_EMPTY, "Level " + place + " has no name", "level", place);
	}

	private static LoyaltyLevelRefusal minPointsInvalid(int place, Integer value) {
		return new LoyaltyLevelRefusal(LoyaltyLevelRefusal.MIN_POINTS_INVALID, "Level " + place
				+ ": the starting points must be a whole number of 0 or more", "level", place, "value", value);
	}
}
