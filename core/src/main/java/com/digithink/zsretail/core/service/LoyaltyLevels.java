package com.digithink.zsretail.core.service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.digithink.zsretail.core.exception.LoyaltyLevelRefusal;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.LoyaltyProgramLevel;

/**
 * 3.8.0, loyalty member levels, step B1 (docs/modules/loyalty.md, "Levels (3.8.0)"): the rules of a programme's levels
 * and their validity, beside the earning tiers' (LoyaltyService.normalizeTiers). Step B2: a member's level after a
 * balance change ({@link #levelFor}, {@link #afterBalanceChange}), pure rules beside LoyaltyLedger's; LoyaltyService
 * calls them at its four balance changes (earn, redeem, return, adjustment) and at the enrolment.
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
					copies.add(new LoyaltyProgramLevel(level.getName(), level.getMinPoints(), level.getLevelKey()));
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
			result.add(new LoyaltyProgramLevel(name, level.getMinPoints(), level.getLevelKey()));
		}
		if (enabled) {
			check(result);
		}
		result.sort(ORDER);
		return result;
	}

	// ─── 3.10.0: the levels' fixed keys ──────────────────────────

	/**
	 * Gives each level of a save its key, in place. {@code known}: the levels the programme holds (none for a new
	 * programme, whose levels are all new). A level keeps the key it was sent with when it is one of the programme's,
	 * once; without one (a page of before), the key of the level of the same name; otherwise a new key.
	 */
	public static void assignKeys(List<LoyaltyProgramLevel> levels, List<LoyaltyProgramLevel> known) {
		Set<String> free = new HashSet<>(keys(known));
		for (LoyaltyProgramLevel level : levels) {
			if (level.getLevelKey() != null && !free.remove(level.getLevelKey())) {
				level.setLevelKey(null);
			}
		}
		keepKeysByName(levels, known);
		for (LoyaltyProgramLevel level : levels) {
			if (level.getLevelKey() == null) {
				level.setLevelKey(UUID.randomUUID().toString());
			}
		}
	}

	/** The levels without a key take the key of the known level of the same name (case ignored) not used already. */
	public static void keepKeysByName(List<LoyaltyProgramLevel> levels, List<LoyaltyProgramLevel> known) {
		Set<String> used = new HashSet<>(keys(levels));
		for (LoyaltyProgramLevel level : levels) {
			if (level.getLevelKey() == null && known != null) {
				for (LoyaltyProgramLevel other : known) {
					if (other.getLevelKey() != null && level.getName() != null
							&& level.getName().equalsIgnoreCase(other.getName()) && used.add(other.getLevelKey())) {
						level.setLevelKey(other.getLevelKey());
						break;
					}
				}
			}
		}
	}

	/** The levels' keys in the list's order (null: a level without one). */
	public static List<String> keys(List<LoyaltyProgramLevel> levels) {
		return levels == null ? new ArrayList<>()
				: levels.stream().map(LoyaltyProgramLevel::getLevelKey).collect(Collectors.toList());
	}

	/** The same levels with the same keys: nothing to write (equals alone leaves the keys out). */
	public static boolean sameWithKeys(List<LoyaltyProgramLevel> a, List<LoyaltyProgramLevel> b) {
		return a.equals(b) && keys(a).equals(keys(b));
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

	// ─── B2: a member's level (pure: values in, a name out; no repository, nothing saved) ─────────

	/**
	 * The level for a balance: the one with the highest starting points at or below it; null when none (no levels, or
	 * none at 0 below a balance, which the rules of the switch on never allow).
	 */
	public static String levelFor(List<LoyaltyProgramLevel> levels, int balance) {
		LoyaltyProgramLevel found = null;
		if (levels != null) {
			for (LoyaltyProgramLevel level : levels) {
				if (level != null && level.getMinPoints() != null && level.getMinPoints() <= balance
						&& (found == null || level.getMinPoints() > found.getMinPoints())) {
					found = level;
				}
			}
		}
		return found == null ? null : found.getName();
	}

	/**
	 * A member's level after a balance change, levels on (the caller checks the switch: off, nothing is computed).
	 * <ul>
	 * <li>A member without a level, or whose level's name is no longer in the list (3.8.0 B3: names compared ignoring
	 * case, as the list keeps them unique): the level for the new balance.</li>
	 * <li>Validity 0: the level for the new balance, up or down.</li>
	 * <li>Validity &gt; 0: the balance went up, the level for the new balance when it starts higher than the current one;
	 * otherwise (the same, lower, or the balance went down or stayed) the current level, spelt as the list spells it:
	 * never lowered here.</li>
	 * <li>{@code heldByHeadOffice} (a store whose loyalty the head office owns): validity 0, the level for the balance the
	 * store shows; validity &gt; 0, the current level untouched, whatever it is (the head office's arrives with the
	 * member's copy).</li>
	 * </ul>
	 */
	public static String afterBalanceChange(List<LoyaltyProgramLevel> levels, int validityMonths,
			boolean heldByHeadOffice, String current, int balanceBefore, int balanceAfter) {
		if (validityMonths <= 0) {
			return levelFor(levels, balanceAfter);
		}
		if (heldByHeadOffice) {
			return current;
		}
		LoyaltyProgramLevel held = named(levels, current);
		if (held == null) {
			return levelFor(levels, balanceAfter);
		}
		if (balanceAfter > balanceBefore) {
			LoyaltyProgramLevel target = named(levels, levelFor(levels, balanceAfter));
			if (target != null && target.getMinPoints() > held.getMinPoints()) {
				return target.getName();
			}
		}
		return held.getName();
	}

	/**
	 * 3.8.0, B3: a member's level recomputed as after an increase of its balance (validity 0: the level for the balance;
	 * more than 0: raised when the balance's level starts higher, never lowered; none or unknown: the balance's level).
	 * The head office applies it to the card that keeps the points when two cards are merged.
	 */
	public static String asIncrease(List<LoyaltyProgramLevel> levels, int validityMonths, String current, int balance) {
		return afterBalanceChange(levels, validityMonths, false, current, Integer.MIN_VALUE, balance);
	}

	/**
	 * 3.10.0: the key of a member's level in a programme, for the promotions for members (docs/modules/promotion.md, "For
	 * loyalty members"); null: no programme, its levels off, or no level. The level the member holds; without one, or with a
	 * name no longer in the list (renamed or removed since), the level of its balance: what the next movement of its points
	 * or the night run gives it.
	 */
	public static String keyHeld(LoyaltyProgram program, String levelName, Integer balance) {
		if (!enabled(program)) {
			return null;
		}
		LoyaltyProgramLevel held = named(program.getLevels(), levelName);
		if (held == null) {
			held = named(program.getLevels(), levelFor(program.getLevels(), balance == null ? 0 : balance));
		}
		return held == null ? null : held.getLevelKey();
	}

	/** The level of this name, compared ignoring case; null: no such level (or no name). */
	private static LoyaltyProgramLevel named(List<LoyaltyProgramLevel> levels, String name) {
		if (name == null || levels == null) {
			return null;
		}
		for (LoyaltyProgramLevel level : levels) {
			if (level != null && level.getName() != null && level.getMinPoints() != null
					&& name.equalsIgnoreCase(level.getName())) {
				return level;
			}
		}
		return null;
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

	/**
	 * 3.8.0, B3: a programme's levels as read once (the switch, the validity, the levels sorted): what the head office
	 * applies to a batch of a store's movements or members, and a store to the members' copies down, without reading the
	 * programme for each member. Immutable; {@link #OFF} for levels off or no active programme.
	 */
	public static final class Settings {

		public static final Settings OFF = new Settings(false, 0, new ArrayList<>());

		private final boolean enabled;
		private final int validityMonths;
		private final List<LoyaltyProgramLevel> levels;

		private Settings(boolean enabled, int validityMonths, List<LoyaltyProgramLevel> levels) {
			this.enabled = enabled;
			this.validityMonths = validityMonths;
			this.levels = Collections.unmodifiableList(levels);
		}

		/** The levels of a programme (null: none active): OFF when its switch is off. */
		public static Settings of(LoyaltyProgram program) {
			return enabled(program) ? new Settings(true, validityMonths(program), sorted(program)) : OFF;
		}

		public boolean isEnabled() {
			return enabled;
		}

		public int getValidityMonths() {
			return validityMonths;
		}

		public List<LoyaltyProgramLevel> getLevels() {
			return levels;
		}

		/** The level for a balance (null: levels off). */
		public String levelFor(int balance) {
			return enabled ? LoyaltyLevels.levelFor(levels, balance) : null;
		}

		/** A new member's level: the one that starts at 0 (null: levels off). */
		public String startingLevel() {
			return levelFor(0);
		}

		/** {@link LoyaltyLevels#afterBalanceChange}; levels off: {@code current}, nothing computed. */
		public String afterBalanceChange(boolean heldByHeadOffice, String current, int balanceBefore, int balanceAfter) {
			return enabled ? LoyaltyLevels.afterBalanceChange(levels, validityMonths, heldByHeadOffice, current,
					balanceBefore, balanceAfter) : current;
		}

		/** {@link LoyaltyLevels#asIncrease}; levels off: {@code current}. */
		public String asIncrease(String current, int balance) {
			return enabled ? LoyaltyLevels.asIncrease(levels, validityMonths, current, balance) : current;
		}

		/**
		 * 3.8.0, B5: a member's level at the night run. Levels off: {@code current}. {@code reclassify} (a change of the
		 * levels): the level of the balance. Otherwise, in both modes, no level or a name not in the list (case ignored):
		 * the level of the balance; validity more than 0 and no purchase since {@code now} minus the validity (none at
		 * all, or older): the level of the balance, up or down; else the level held, as it is written.
		 */
		public String atNightRun(String current, int balance, java.time.LocalDateTime lastPurchaseAt,
				java.time.LocalDateTime now, boolean reclassify) {
			if (!enabled) {
				return current;
			}
			if (reclassify || named(levels, current) == null) {
				return levelFor(balance);
			}
			if (validityMonths > 0 && (lastPurchaseAt == null || lastPurchaseAt.isBefore(now.minusMonths(validityMonths)))) {
				return levelFor(balance);
			}
			return current;
		}
	}
}
