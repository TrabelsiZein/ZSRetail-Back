package com.digithink.zsretail.store.service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * 3.12.0 (ZEN, topic 2, step 6): what a small cart pays, without the engine and nothing of it: integers, in millimes, VAT
 * included. It does not compare promotions one after the other: every line tries everything the rules let it take, with every
 * choice of the other lines, and the lowest total is kept. The rules (docs/modules/promotion.md, "The best price between
 * promotions"):
 * <ul>
 * <li>level by level, the most precise first, and in a level the highest priority first: a line that a promotion reaches there
 * goes no further;</li>
 * <li>a "buy N, get M free" counts the lines that are in it, and is one only when it gives a free piece; they pay full price;</li>
 * <li>a line may leave it for its own discount, an equal promotion, or a "buy A, get B";</li>
 * <li>one "buy A, get B" per item B, of the highest priority; never on a line of a "buy N, get M free"; at a discount, only when
 * it takes more off than the line's other price; then the pieces no line took go, in the same order, to a line that pays less
 * with them. One discount per piece: the line's other pieces keep its other price, beside free ones and discounted ones;</li>
 * <li>a line's other price is its lowest: it never takes a dearer one of equal promotions so that another line pays less;</li>
 * <li>an ERP discount (erp) is the line's own, but it never leaves a "buy N, get M free" for it alone; it may for the members' or the
 * convention's price, which then decides alone (that price is counted), and the line pays the lower of the two;</li>
 * <li>a line with a discount typed by hand takes nothing; it counts as A and for a minimum quantity, never in a "buy N, get M free";</li>
 * <li>the promotions for members, and those of the convention, are each a list of their own (run 1, run 2), on the lines that are in no
 * "buy N, get M free": the line pays the lowest of all, and may leave a "buy N, get M free" for one;</li>
 * <li>free or discounted pieces: the cheapest first, then the lowest percentage of its own, the item, the quantity;</li>
 * <li>topic 3, a progressive promotion (STEPS) counts the lines that are in it, as a "buy N, get M free", from its first piece with
 * a percentage: their pieces, the cheapest first, take its percentages, the highest first, each piece's amount to the millime;
 * they have no other discount. A line may leave it as it leaves a "buy N, get M free", and for an ERP discount too;</li>
 * <li>topic 4c, an amount per piece (perPiece) is taken on each paid piece of the line, not once for the line.</li>
 * </ul>
 */
final class CartCalculator {

	enum Kind {
		FREE, PERCENT, AMOUNT, STEPS
	}

	static final class Line {
		final int item, quantity, own;
		final long price;
		final boolean manual, erp;

		/** price: one piece, in millimes; own: the item's percentage, 0 without one; erp: it is the ERP's. */
		Line(int item, int quantity, long price, int own, boolean manual, boolean erp) {
			this.manual = manual;
			this.erp = erp;
			this.item = item;
			this.quantity = quantity;
			this.price = price;
			this.own = own;
		}
	}

	static final class Offer {
		final int level, priority, n;
		final Kind kind;
		/** The free pieces, the percentage, or the amount in millimes. */
		final long value;
		final Set<Integer> items;
		/** The items B of a "buy A, get B"; null: the promotion is on its own items. */
		final Set<Integer> gives;
		/** 0: for everybody; 1: for members; 2: the convention's (a percentage or an amount on its own items). */
		int run;
		/** STEPS: the percentage of each piece from the 2nd one, and what follows the last: the last one kept, or a new cycle. */
		int[] steps;
		boolean keepLast;
		/** AMOUNT (topic 4c): taken on each piece of the line, not once for the line. */
		boolean perPiece;

		/** STEPS: the first piece with a percentage above 0: with fewer pieces it takes no line. */
		int first() {
			for (int i = 0; i < steps.length; i++) {
				if (steps[i] > 0) {
					return i + 2;
				}
			}
			return Integer.MAX_VALUE;
		}

		/** STEPS: the percentage of the piece counted at this rank, 1 the first. */
		int percentageOf(int piece) {
			int last = steps.length + 1;
			int at = keepLast ? Math.min(piece, last) : (piece - 1) % last + 1;
			return at < 2 ? 0 : steps[at - 2];
		}

		Offer(int level, int priority, Kind kind, int n, long value, Set<Integer> items, Set<Integer> gives) {
			this.level = level;
			this.priority = priority;
			this.kind = kind;
			this.n = n;
			this.value = value;
			this.items = items;
			this.gives = gives;
		}

		boolean on(Line line) {
			return items.contains(line.item);
		}
	}

	/** What a line does besides being in a promotion (its place in the list). */
	private static final int OPEN = -1, LEFT = -2;
	/**
	 * It left the progressive promotions of the level only: an ERP discount is then enough for it; the "buy N, get M free" there
	 * still count it, and must not reach it.
	 */
	private static final int LEFT_STEPS = -3;

	private final List<Line> lines;
	private final List<Offer> offers = new ArrayList<>();
	private final List<Integer> cheapestFirst = new ArrayList<>();
	/** The "buy A, get B" with something to give, and per item B those it may have. */
	private final Map<Offer, Long> given = new HashMap<>();
	private final Map<Integer, List<Offer>> choices = new TreeMap<>();
	private final List<Offer> others = new ArrayList<>();
	private long least = Long.MAX_VALUE;
	/** What the ways that count the least pay: one amount, but for lines whose ERP discount is better than the price that decided. */
	private final TreeSet<Long> paid = new TreeSet<>();
	/** In the way being paid: what its lines pay less than what they are counted for. */
	private long less;
	/** Per line, the percentages and the amounts that reach it at the level and priority where it stopped (the way being tried). */
	private final List<List<Offer>> equal = new ArrayList<>();

	private CartCalculator(List<Line> lines, List<Offer> all) {
		this.lines = lines;
		for (int i = 0; i < lines.size(); i++) {
			cheapestFirst.add(i);
			equal.add(List.of());
		}
		boolean own = lines.stream().anyMatch(line -> line.own > 0 && !line.erp);
		cheapestFirst.sort(Comparator.comparingLong((Integer i) -> lines.get(i).price).thenComparingInt(i -> own ? lines.get(i).own : 0)
				.thenComparingInt(i -> lines.get(i).item).thenComparingInt(i -> lines.get(i).quantity));
		for (Offer offer : all) {
			if (offer.run > 0) {
				others.add(offer);
				continue;
			}
			if (offer.gives == null) {
				offers.add(offer);
				continue;
			}
			int bought = lines.stream().filter(line -> offer.on(line) && !offer.gives.contains(line.item)).mapToInt(l -> l.quantity).sum();
			long pieces = bought / offer.n * (offer.kind == Kind.FREE ? offer.value : 1);
			if (pieces > 0) {
				given.put(offer, pieces);
			}
		}
		for (Line line : lines) {
			int top = given.keySet().stream().filter(o -> o.gives.contains(line.item)).mapToInt(o -> o.priority).max().orElse(-1);
			if (top >= 0 && !line.manual) {
				choices.put(line.item, given.keySet().stream().filter(o -> o.gives.contains(line.item) && o.priority == top)
						.collect(Collectors.toList()));
			}
		}
	}

	/** The lowest total the rules allow, in millimes; several only when ways that count the same pay different amounts (less). */
	static TreeSet<Long> paid(List<Line> lines, List<Offer> offers) {
		CartCalculator cart = new CartCalculator(lines, offers);
		TreeSet<Integer> steps = new TreeSet<>(); // a level then a priority, the first to look at first
		cart.offers.forEach(o -> steps.add(o.level * 100 - o.priority));
		int[] all = new int[lines.size()];
		Arrays.fill(all, OPEN);
		cart.step(new ArrayList<>(steps), 0, all, all);
		return cart.paid;
	}

	/** One level and priority: every line still open tries everything; atLevel: the lines as they were when the level began. */
	private void step(List<Integer> steps, int at, int[] atLevel, int[] now) {
		if (at == steps.size()) {
			pay(now);
			return;
		}
		int[] before = at == 0 || level(steps.get(at)) != level(steps.get(at - 1)) ? now : atLevel;
		List<Integer> here = new ArrayList<>();
		for (int o = 0; o < offers.size(); o++) {
			if (offers.get(o).level * 100 - offers.get(o).priority == steps.get(at)) {
				here.add(o);
			}
		}
		choose(steps, at, before, now, here, 0, now.clone());
	}

	private static int level(int step) {
		return (step + 99) / 100;
	}

	private void choose(List<Integer> steps, int at, int[] before, int[] now, List<Integer> here, int line, int[] next) {
		if (line == now.length) {
			if (allowed(before, now, here, next)) {
				for (int i = 0; i < next.length; i++) {
					if (next[i] != OPEN && now[i] == OPEN) {
						Line stopped = lines.get(i);
						equal.set(i, here.stream().map(offers::get).filter(offer -> (offer.kind == Kind.PERCENT || offer.kind == Kind.AMOUNT)
								&& offer.on(stopped) && targeted(offer, before) >= offer.n).collect(Collectors.toList()));
					}
				}
				step(steps, at + 1, before, next.clone());
			}
			return;
		}
		choose(steps, at, before, now, here, line + 1, next); // as it is: open, or taken before
		if (now[line] == OPEN && !lines.get(line).manual) {
			for (int o : here) {
				if (offers.get(o).on(lines.get(line))) {
					next[line] = o;
					choose(steps, at, before, now, here, line + 1, next);
				}
			}
			next[line] = LEFT;
			choose(steps, at, before, now, here, line + 1, next);
			if (here.stream().map(offers::get).anyMatch(offer -> offer.kind == Kind.STEPS && offer.on(lines.get(line)))) {
				next[line] = LEFT_STEPS;
				choose(steps, at, before, now, here, line + 1, next);
			}
			next[line] = OPEN;
		}
	}

	private int targeted(Offer offer, int[] before) {
		int pieces = 0;
		for (int i = 0; i < before.length; i++) {
			pieces += before[i] == OPEN && offer.on(lines.get(i)) ? lines.get(i).quantity : 0;
		}
		return pieces;
	}

	private boolean allowed(int[] before, int[] now, List<Integer> here, int[] next) {
		for (int o : here) {
			Offer offer = offers.get(o);
			int targeted = 0, there = 0, in = 0, stillOpen = 0, leftSteps = 0;
			for (int i = 0; i < next.length; i++) {
				if (offer.on(lines.get(i))) {
					int pieces = lines.get(i).quantity;
					targeted += before[i] == OPEN ? pieces : 0;
					there += now[i] == OPEN ? pieces : 0;
					in += next[i] == o ? pieces : 0;
					stillOpen += next[i] == OPEN && !lines.get(i).manual ? pieces : 0;
					leftSteps += next[i] == LEFT_STEPS && now[i] == OPEN ? pieces : 0;
				}
			}
			boolean free = offer.kind == Kind.FREE, steps = offer.kind == Kind.STEPS;
			if (in > 0 && (free ? free(offer, in) == 0 : steps ? in < offer.first() : targeted < offer.n)) {
				return false; // it does not apply
			}
			if (stillOpen > 0 && (free ? free(offer, in + stillOpen) > 0 : steps ? in + stillOpen >= offer.first() : targeted >= offer.n)) {
				return false; // it reaches a line that goes on to the next promotions
			}
			if (free && leftSteps > 0 && free(offer, in + stillOpen + leftSteps) > 0) {
				return false; // it reaches a line that left a progressive promotion only (it still counts it): the line is its own
			}
		}
		for (int i = 0; i < next.length; i++) {
			if (next[i] == LEFT && now[i] == OPEN) {
				Line line = lines.get(i);
				if ((line.own == 0 || line.erp) && !choices.containsKey(line.item) && others.stream().noneMatch(o -> o.on(line)) || here.stream().map(offers::get).noneMatch(offer -> offer.on(line)
						&& offer.kind == Kind.FREE && free(offer, pieces(offer, now)) > 0)) {
					return false; // nothing to leave, or nothing to leave it for
				}
			}
			if (next[i] == LEFT_STEPS && now[i] == OPEN) {
				Line line = lines.get(i);
				if (line.own == 0 && !choices.containsKey(line.item) && others.stream().noneMatch(o -> o.on(line)) || here.stream().map(offers::get)
						.noneMatch(offer -> offer.on(line) && offer.kind == Kind.STEPS && pieces(offer, now) >= offer.first())) {
					return false; // the same; its own discount may be the ERP's
				}
			}
		}
		return true;
	}

	private int pieces(Offer offer, int[] now) {
		int pieces = 0;
		for (int i = 0; i < now.length; i++) {
			pieces += now[i] == OPEN && !lines.get(i).manual && offer.on(lines.get(i)) ? lines.get(i).quantity : 0;
		}
		return pieces;
	}

	/** The pieces are laid out in a row: N paid, M free, N paid... */
	private static int free(Offer offer, int pieces) {
		int free = 0;
		for (int i = 0; i < pieces; i++) {
			free += i % (offer.n + offer.value) >= offer.n ? 1 : 0;
		}
		return free;
	}

	/** Every choice of a "buy A, get B" for each item B. */
	private void pay(int[] taken) {
		List<Integer> items = new ArrayList<>(choices.keySet());
		int ways = choices.values().stream().mapToInt(List::size).reduce(1, (a, b) -> a * b);
		for (int way = 0; way < ways; way++) {
			Map<Integer, Offer> choice = new HashMap<>();
			int rest = way;
			for (int item : items) {
				choice.put(item, choices.get(item).get(rest % choices.get(item).size()));
				rest /= choices.get(item).size();
			}
			less = 0;
			long total = pay(taken, choice);
			if (total < 0 || total > least) {
				continue;
			}
			if (total < least) {
				paid.clear();
			}
			least = total;
			paid.add(total - less);
		}
	}

	/** -1: a line left a promotion for a "buy A, get B" that gives it nothing. */
	private long pay(int[] taken, Map<Integer, Offer> choice) {
		Map<Offer, Long> left = new HashMap<>(given);
		for (int o = 0; o < offers.size(); o++) {
			if (offers.get(o).kind == Kind.FREE) {
				int in = 0;
				for (int i = 0; i < taken.length; i++) {
					in += taken[i] == o ? lines.get(i).quantity : 0;
				}
				left.put(offers.get(o), (long) free(offers.get(o), in));
			}
		}
		long total = 0;
		for (int o = 0; o < offers.size(); o++) {
			if (offers.get(o).kind == Kind.STEPS) { // its pieces, the cheapest first, against its percentages, the highest first
				List<Long> prices = new ArrayList<>();
				for (int i = 0; i < taken.length; i++) {
					for (int piece = 0; taken[i] == o && piece < lines.get(i).quantity; piece++) {
						prices.add(lines.get(i).price);
					}
				}
				prices.sort(Comparator.naturalOrder());
				List<Integer> percentages = new ArrayList<>();
				for (int piece = 1; piece <= prices.size(); piece++) {
					percentages.add(offers.get(o).percentageOf(piece));
				}
				percentages.sort(Comparator.reverseOrder());
				for (int piece = 0; piece < prices.size(); piece++) {
					total += prices.get(piece) - (prices.get(piece) * percentages.get(piece) + 50) / 100;
				}
			}
		}
		List<Integer> second = new ArrayList<>();
		for (int i : cheapestFirst) {
			Line line = lines.get(i);
			if (line.manual) { // the till takes its discount off
				total += line.quantity * line.price * (100 - line.own) / 100;
				continue;
			}
			Offer own = taken[i] >= 0 ? offers.get(taken[i]) : null;
			if (own != null && own.kind == Kind.STEPS) {
				continue; // paid above, with the other lines of its promotion
			}
			boolean in = own != null && own.kind == Kind.FREE;
			Offer cross = in ? null : choice.get(line.item);
			Offer giving = in ? own : cross;
			long pieces = giving == null ? 0 : Math.min(left.get(giving), line.quantity);
			long free = giving != null && giving.kind == Kind.FREE ? pieces : 0;
			long full = (line.quantity - free) * line.price;
			if (in) {
				left.merge(giving, -free, Long::sum);
				total += full;
				continue;
			}
			long off = ownOff(taken, i, line.quantity - free);
			if (free > 0) {
				left.merge(giving, -free, Long::sum);
			} else if (pieces > 0 && pieces * off(giving, line.price, 1) > off) {
				off = pieces * off(giving, line.price, 1) + ownOff(taken, i, line.quantity - pieces);
				left.merge(giving, -pieces, Long::sum);
			} else {
				second.add(i);
				continue;
			}
			total += full - off;
		}
		for (int i : second) { // the pieces no line took
			Line line = lines.get(i);
			Offer giving = choice.get(line.item);
			long pieces = giving == null || giving.kind == Kind.FREE ? 0 : Math.min(left.get(giving), line.quantity);
			long off = ownOff(taken, i, line.quantity);
			long with = pieces == 0 ? 0 : pieces * off(giving, line.price, 1) + ownOff(taken, i, line.quantity - pieces);
			if (with > off) {
				off = with;
				left.merge(giving, -pieces, Long::sum);
			} else if (taken[i] == LEFT && (line.own == 0 || line.erp) || taken[i] == LEFT_STEPS && line.own == 0) {
				long other = otherOff(taken, i, line.quantity);
				if (other == 0) {
					return -1;
				}
				less += off - other;
				off = other; // counted at the price it left for
			}
			total += line.quantity * line.price - off;
		}
		return total;
	}

	/** What the line's other price takes off so many of its pieces: its own discount, its promotion, the members' or the convention's. */
	private long ownOff(int[] taken, int at, long pieces) {
		Line line = lines.get(at);
		long price = pieces * line.price;
		long own = taken[at] == OPEN ? 0 : equal.get(at).stream().mapToLong(offer -> off(offer, price, pieces)).max().orElse(0);
		return Math.max(otherOff(taken, at, pieces), Math.max(price * line.own / 100, own));
	}

	/** What the members' promotions, or the convention's, take off these pieces of the line: each run level by level, its highest priority, its best. */
	private long otherOff(int[] taken, int at, long paid) {
		long best = 0;
		for (int run = 1; run <= 2; run++) {
			boolean[] open = new boolean[taken.length];
			for (int i = 0; i < taken.length; i++) {
				open[i] = taken[i] < 0 || offers.get(taken[i]).kind != Kind.FREE && offers.get(taken[i]).kind != Kind.STEPS;
			}
			for (int level = 0; level < 10 && open[at]; level++) {
				boolean[] now = open.clone();
				for (int i = 0; i < taken.length; i++) {
					int top = -1;
					long off = 0;
					for (Offer o : others) {
						int pieces = 0;
						for (int j = 0; j < taken.length; j++) {
							pieces += open[j] && o.on(lines.get(j)) ? lines.get(j).quantity : 0;
						}
						if (o.run == run && o.level == level && open[i] && o.on(lines.get(i)) && pieces >= o.n && o.priority >= top) {
							long one = i == at ? off(o, paid * lines.get(i).price, paid) : 0;
							off = o.priority > top ? one : Math.max(off, one);
							top = o.priority;
						}
					}
					now[i] &= top < 0;
					best = i == at ? Math.max(best, off) : best;
				}
				open = now;
			}
		}
		return best;
	}

	/** price: what the line pays for these pieces. */
	private static long off(Offer offer, long price, long pieces) {
		return offer.kind == Kind.PERCENT ? price * offer.value / 100 : Math.min(offer.perPiece ? offer.value * pieces : offer.value, price);
	}
}
