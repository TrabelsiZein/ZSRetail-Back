package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionRules.bestFirst;
import static com.digithink.zsretail.store.service.PromotionRules.cheapestFirst;
import static com.digithink.zsretail.store.service.PromotionRules.freeAvailable;
import static com.digithink.zsretail.store.service.PromotionRules.freePieces;
import static com.digithink.zsretail.store.service.PromotionRules.lastByRank;
import static com.digithink.zsretail.store.service.PromotionRules.priority;
import static com.digithink.zsretail.store.service.PromotionRules.share;
import static com.digithink.zsretail.store.service.PromotionRules.takenByFree;
import static com.digithink.zsretail.store.service.PromotionRules.valueOf;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.utils.PromotionSteps;
import com.digithink.zsretail.store.service.PromotionCalculationService.Cart;
import com.digithink.zsretail.store.service.PromotionCalculationService.CartLine;
import com.digithink.zsretail.store.service.PromotionLinePrice.ItemPromotions;
import com.digithink.zsretail.store.service.PromotionReads.Level;

/**
 * 3.12.0, topic 3 (the promotion engine in several files): the cascade, level by level, most specific first, over the cart's
 * lines (rule 6a): at each level a promotion counts the whole pieces of the open lines it targets, each line takes its best
 * promotion of the level, and a line taken leaves the next levels. One way of the cascade for the lines that leave a "buy N,
 * get M free" ({@link PromotionFreeOffers} tries the ways).
 */
final class PromotionLevels {

	private final PromotionCalculationService engine;

	PromotionLevels(PromotionCalculationService engine) {
		this.engine = engine;
	}

	/**
	 * The levels one after the other (resolveCart). leaving (3.12.0): per free promotion, the lines that leave it: it does
	 * not count them and is not one of their promotions (ItemPromotions.left).
	 */
	Map<CartLine, ItemPromotions> resolve(Cart cart, Map<Long, Set<CartLine>> leaving) {
		Map<CartLine, ItemPromotions> found = new LinkedHashMap<>();
		cart.lines.forEach(line -> found.put(line, new ItemPromotions(cart.reads.today)));
		Set<CartLine> hintDone = new HashSet<>();
		Map<Long, CartLine> hintLast = new HashMap<>();
		List<CartLine> open = cart.lines;
		for (Level level : LEVELS) {
			if (open.isEmpty()) {
				break;
			}
			LevelPlan plan = plan(level, open, cart);
			if (plan.on.length > 0) {
				LevelWay way = new LevelWay(plan, leaving);
				way.settle();
				if (cart.counts != null) {
					way.count(cart.counts);
				}
				open = take(plan, way, open, found, hintDone, hintLast);
			}
		}
		return found;
	}

	private static final Level[] LEVELS = Level.values();

	/** What the level's lines take, written to found; the lines still open for the next levels. */
	private List<CartLine> take(LevelPlan plan, LevelWay way, List<CartLine> open, Map<CartLine, ItemPromotions> found,
			Set<CartLine> hintDone, Map<Long, CartLine> hintLast) {
		Set<CartLine> closed = new HashSet<>();
		List<List<CartLine>> groups = null; // per free promotion that takes lines, its lines
		for (int i = 0; i < plan.on.length; i++) {
			CartLine line = plan.on[i];
			ItemPromotions promotions = found.get(line);
			if (line.self) { // 3.11.0, point 5: what each promotion counted for the line asked (explainItemPromotions)
				if (promotions.quantities == null) {
					promotions.quantities = new HashMap<>();
				}
				for (int p : plan.all[i]) {
					promotions.quantities.put(plan.promotions[p].getId(), line.pieces() > 0 ? BigDecimal.valueOf(way.pieces[p]) : line.quantity);
				}
			}
			boolean left = way.leftPriority[i] != null;
			if (left) {
				for (int p : plan.all[i]) {
					if (way.left[p] != null && way.left[p][i]) {
						promotions.left.add(plan.promotions[p]);
					}
				}
			}
			int hint = way.withZeroFree[i];
			if (hint >= 0 && hintDone.add(line) && plan.free[hint] && plan.steps[hint] == null
					&& freePieces(plan.promotions[hint], way.pieces[hint]) == 0) {
				Promotion p = plan.promotions[hint];
				promotions.freeHint = p;
				// the pieces still to scan of a free promotion below its threshold: on one line only, the last by rank (3.12.0: not the
				// last of the cart, the hint then changed with the order of the lines)
				CartLine before = hintLast.get(p.getId());
				boolean shown = before == null || lastByRank(before, line) == line;
				if (shown) {
					hintLast.put(p.getId(), line);
					if (before != null) {
						found.get(before).hintAvailable = 0;
					}
				}
				promotions.hintAvailable = shown ? freeAvailable(p, BigDecimal.valueOf(way.pieces[hint])) : 0;
			}
			int applied = way.applied[i];
			if (applied >= 0) {
				promotions.applied = plan.promotions[applied];
				way.equals(i, applied, promotions);
				closed.add(line);
				if (plan.free[applied]) {
					groups = groups == null ? new ArrayList<>(java.util.Collections.nCopies(plan.promotions.length, null)) : groups;
					if (groups.get(applied) == null) {
						groups.set(applied, new ArrayList<>());
					}
					groups.get(applied).add(line);
				}
			} else if (left) { // it left the level's offer: never for a wider promotion
				closed.add(line);
				hintDone.add(line);
			}
		}
		for (int p = 0; groups != null && p < groups.size(); p++) {
			List<CartLine> group = groups.get(p);
			if (group != null && plan.steps[p] != null) {
				// 3.12.0, topic 3: the pieces of the lines taken, the cheapest first, against the percentages, the highest first
				double[] given = plan.steps[p].highestFirst(group.stream().mapToInt(CartLine::pieces).sum());
				int at = 0;
				for (CartLine line : cheapestFirst(group)) {
					ItemPromotions its = found.get(line);
					its.steps = java.util.Arrays.copyOfRange(given, at, at + line.pieces());
					its.free = 0;
					its.available = 0; // no hint "one more piece" for this kind
					at += line.pieces();
				}
			} else if (group != null) {
				Map<CartLine, Integer> shares = share(group, freePieces(plan.promotions[p], way.pieces[p]));
				CartLine last = group.stream().reduce(PromotionRules::lastByRank).get();
				for (CartLine line : group) {
					found.get(line).free = shares.getOrDefault(line, 0);
					found.get(line).available = line == last ? freeAvailable(plan.promotions[p], BigDecimal.valueOf(way.pieces[p])) : 0;
				}
			}
		}
		if (closed.isEmpty()) {
			return open;
		}
		List<CartLine> next = new ArrayList<>(open.size());
		open.stream().filter(line -> !closed.contains(line)).forEach(next::add);
		return next;
	}

	/** What a line may take at a level: every promotion read for it, and those it may have today with this run and these codes. */
	static final class Choices {
		final List<Promotion> all;
		/** The best first (best): the first one whose quantity is reached is the line's. */
		final List<Promotion> may;

		Choices(List<Promotion> all, List<Promotion> may) {
			this.all = all;
			this.may = may;
		}
	}

	private Choices choices(Level level, CartLine line, Cart cart) {
		return cart.reached.computeIfAbsent(level, k -> new java.util.IdentityHashMap<>()).computeIfAbsent(line, k -> {
			// 3.6.0: the reads shared by the request's runs (each level's keys its own): run 2 reads nothing more
			List<Promotion> all = engine.reading.read(level, line.item, cart.pool, cart.reads); // A1: a run's list, or the level's query
			if (all.isEmpty()) {
				return new Choices(all, all);
			}
			List<Promotion> may = engine.reading.eligible(all, null, cart.codes, cart.now, cart.reads.today.getDayOfWeek(), true, cart.pool);
			may.sort(bestFirst(true).reversed());
			return new Choices(all, may);
		});
	}

	private LevelPlan plan(Level level, List<CartLine> open, Cart cart) {
		Map<List<CartLine>, LevelPlan> plans = cart.plans.computeIfAbsent(level, k -> new HashMap<>());
		LevelPlan plan = plans.get(open);
		if (plan == null) {
			plan = new LevelPlan(open.stream().filter(line -> !choices(level, line, cart).all.isEmpty()).toArray(CartLine[]::new),
					line -> choices(level, line, cart));
			plans.put(open, plan);
		}
		return plan;
	}

	/** A level with some lines open: its promotions and the lines each reaches, by number. The same for every way that comes to it. */
	static final class LevelPlan {
		/** The lines a promotion of the level reaches. */
		final CartLine[] on;
		final Promotion[] promotions;
		/**
		 * A promotion that takes pieces, "buy N, get M free" or (3.12.0, topic 3) a progressive one: it counts only the lines it
		 * takes, a piece paid for it has no other discount.
		 */
		final boolean[] free;
		/** A progressive promotion's steps; null for any other. */
		final PromotionSteps[] steps;
		/** A percentage or an amount. */
		final boolean[] discount;
		final int[] minimum;
		final int[] priority;
		/** Per promotion its lines; per line its promotions, and those it may have, the best first. */
		final int[][] lines;
		final int[][] all;
		final int[][] may;

		LevelPlan(CartLine[] on, Function<CartLine, Choices> choices) {
			this.on = on;
			Map<Long, Integer> numbers = new HashMap<>();
			List<Promotion> list = new ArrayList<>();
			List<List<Integer>> reached = new ArrayList<>();
			all = new int[on.length][];
			may = new int[on.length][];
			for (int i = 0; i < on.length; i++) {
				int line = i;
				Choices its = choices.apply(on[i]);
				// 3.10.0: a promotion's lines are those it was read for: a group's items are never loaded (2,000 of them: 0.25 s)
				all[i] = its.all.stream().mapToInt(p -> numbers.computeIfAbsent(p.getId(), id -> {
					list.add(p);
					reached.add(new ArrayList<>());
					return list.size() - 1;
				})).distinct().peek(p -> reached.get(p).add(line)).toArray();
				may[i] = on[i].manual ? new int[0] : its.may.stream().mapToInt(p -> numbers.get(p.getId())).toArray();
			}
			promotions = list.toArray(new Promotion[0]);
			lines = new int[promotions.length][];
			free = new boolean[promotions.length];
			steps = new PromotionSteps[promotions.length];
			discount = new boolean[promotions.length];
			minimum = new int[promotions.length];
			priority = new int[promotions.length];
			for (int p = 0; p < promotions.length; p++) {
				Promotion one = promotions[p];
				steps[p] = PromotionSteps.of(one);
				free[p] = (takenByFree(one) || steps[p] != null) && one.getGetItem() == null && one.getGetNavItemNo() == null;
				boolean notManual = free[p];
				lines[p] = reached.get(p).stream().mapToInt(Integer::intValue).filter(i -> !notManual || !on[i].manual).toArray();
				discount[p] = valueOf(one) > 0;
				minimum[p] = steps[p] != null ? steps[p].first() : one.getMinimumQuantity() == null ? 0 : one.getMinimumQuantity();
				priority[p] = priority(one);
			}
		}

		/** A promotion that takes pieces gives something with so many: a free piece, or a piece with a percentage. */
		boolean gives(int p, int pieces) {
			return steps[p] != null ? pieces >= steps[p].first() : freePieces(promotions[p], pieces) > 0;
		}
	}

	/**
	 * One way of a level: what each of its lines takes, with the lines that leave a free promotion (leaving). A line's best
	 * promotion whose quantity is reached; one that left a free promotion takes a promotion of the same priority, or none: never a
	 * lower priority, nor (resolve) a wider level.
	 */
	private static final class LevelWay {
		final LevelPlan plan;
		/** Per promotion, the lines that left it (null: none), and all those it does not count. */
		final boolean[][] left;
		private final boolean[][] outside;
		private final boolean[][] back;
		/** The pieces each promotion counts, and what it counted first, every line in it: what a line may leave for. */
		int[] pieces;
		private int[] firstPieces;
		/** Per line, its promotion (-1: none), and the one it would have had a free promotion below its N + 1 been allowed (the hint). */
		final int[] applied;
		final int[] withZeroFree;
		/** The priority of the free promotions the line left; null: it left none. */
		final Integer[] leftPriority;

		LevelWay(LevelPlan plan, Map<Long, Set<CartLine>> leaving) {
			this.plan = plan;
			int promotions = plan.promotions.length;
			left = new boolean[promotions][];
			outside = new boolean[promotions][];
			back = new boolean[promotions][];
			applied = new int[plan.on.length];
			withZeroFree = new int[plan.on.length];
			leftPriority = new Integer[plan.on.length];
			for (int p = 0; p < promotions; p++) {
				Set<CartLine> gone = leaving.isEmpty() ? null : leaving.get(plan.promotions[p].getId());
				if (gone != null) {
					left[p] = new boolean[plan.on.length];
					for (int i : plan.lines[p]) {
						if (gone.contains(plan.on[i])) {
							left[p][i] = true;
							leftPriority[i] = plan.priority[p];
						}
					}
					outside[p] = left[p].clone();
				}
			}
		}

		void settle() {
			do {
				pieces = new int[plan.promotions.length];
				for (int p = 0; p < pieces.length; p++) {
					for (int i : plan.lines[p]) {
						pieces[p] += outside[p] != null && outside[p][i] ? 0 : plan.on[i].pieces();
					}
				}
				firstPieces = firstPieces == null ? pieces : firstPieces;
				for (int i = 0; i < plan.on.length; i++) {
					pick(i);
				}
			} while (stopsCounting() || countsAgain());
		}

		/**
		 * A2 (OtherRuns.sameWithout): the promotions "from N pieces" that reached their quantity, each with its lines and the pieces
		 * it has to spare. A free promotion counts in another way (stopsCounting): the run is then never said the same without a line.
		 */
		void count(List<PromotionCalculationService.Counted> counts) {
			for (int p = 0; p < pieces.length; p++) {
				if (plan.free[p]) {
					counts.add(new PromotionCalculationService.Counted(Set.of(), -1));
				} else if (plan.minimum[p] > 1 && pieces[p] >= plan.minimum[p]) {
					Set<CartLine> lines = new HashSet<>();
					for (int i : plan.lines[p]) {
						lines.add(plan.on[i]);
					}
					counts.add(new PromotionCalculationService.Counted(lines, pieces[p] - plan.minimum[p]));
				}
			}
		}

		/** May the line have the promotion, counting so many pieces: its minimum quantity; never one for a quantity not whole. */
		private boolean reaches(int p, int line, int counted) {
			return plan.on[line].pieces() > 0 ? counted >= plan.minimum[p] : !plan.free[p] && plan.minimum[p] <= 0;
		}

		private boolean leftFor(int p, int line) {
			return leftPriority[line] == null || plan.priority[p] == leftPriority[line] && (left[p] == null || !left[p][line]);
		}

		private void pick(int line) {
			int taken = -1, zeroFree = -1;
			for (int p : plan.may[line]) {
				if (!leftFor(p, line) || !reaches(p, line, pieces[p])) {
					continue;
				}
				zeroFree = zeroFree < 0 ? p : zeroFree;
				if (!plan.free[p] || plan.gives(p, pieces[p])) {
					taken = p;
					break;
				}
			}
			applied[line] = taken;
			withZeroFree[line] = zeroFree;
		}

		/** The free promotions no longer count the lines another promotion of the level takes. */
		private boolean stopsCounting() {
			boolean moved = false;
			for (int p = 0; p < pieces.length; p++) {
				if (!plan.free[p] || !plan.gives(p, pieces[p])) {
					continue;
				}
				for (int i : plan.lines[p]) {
					if (applied[i] != p && (applied[i] >= 0 || leftPriority[i] != null) && (outside[p] == null || !outside[p][i])) {
						outside[p] = outside[p] == null ? new boolean[plan.on.length] : outside[p];
						outside[p][i] = true;
						moved = true;
					}
				}
			}
			return moved;
		}

		/**
		 * Once none moves: a line is counted again by a free promotion that comes before what it holds now, the other one it had taken
		 * giving nothing any more. Once per line and promotion: it always ends.
		 */
		private boolean countsAgain() {
			boolean moved = false;
			for (int p = 0; p < pieces.length; p++) {
				for (int i = 0; plan.free[p] && outside[p] != null && i < plan.on.length; i++) {
					if (outside[p][i] && (left[p] == null || !left[p][i]) && (back[p] == null || !back[p][i]) && comesFirst(p, i)) {
						back[p] = back[p] == null ? new boolean[plan.on.length] : back[p];
						back[p][i] = true;
						outside[p][i] = false;
						moved = true;
					}
				}
			}
			return moved;
		}

		/** The line would take p before what it holds: nothing, p itself, or a promotion after it. */
		private boolean comesFirst(int p, int line) {
			int held = applied[line];
			if (leftPriority[line] != null && (held < 0 || !leftFor(p, line))) {
				return false;
			}
			for (int one : plan.may[line]) {
				if (one == p || one == held) {
					return one == p;
				}
			}
			return false;
		}

		/**
		 * The promotions equal to the line's, the same level and priority: the percentages and amounts its price chooses from (tied),
		 * and all it may leave a free promotion for (others).
		 */
		void equals(int line, int taken, ItemPromotions found) {
			List<Promotion> tied = null, others = null;
			for (int p : plan.may[line]) {
				if (plan.priority[p] != plan.priority[taken] || !plan.discount[p] && !plan.free[p] || !leftFor(p, line)
						|| !reaches(p, line, firstPieces[p]) || plan.free[p] && !plan.gives(p, firstPieces[p])) {
					continue;
				}
				if (plan.discount[p] && plan.discount[taken]) {
					tied = tied == null ? new ArrayList<>(2) : tied;
					tied.add(plan.promotions[p]);
				}
				if (p != taken) {
					others = others == null ? new ArrayList<>(2) : others;
					others.add(plan.promotions[p]);
				}
			}
			found.tied = tied == null ? List.of() : tied;
			found.others = others == null ? List.of() : others;
		}
	}
}
