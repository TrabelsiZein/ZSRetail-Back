package com.digithink.zsretail.store.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 3.12.0: what a cart pays, worked out without the engine: integers only, in millimes, VAT included. It knows the "buy N, get M
 * free" promotions and one percentage promotion per level, the levels most specific first, and the discounts per item. Given
 * the lines that leave each free promotion, it gives the total; and the lowest total of every way the lines may leave.
 * The rules it repeats (docs/modules/promotion.md): a free promotion counts the pieces of its lines still open, takes them all
 * when it gives at least one free piece, the free pieces to the cheapest unit price first, then cart order; a line it takes is
 * at full price; a line that leaves it has its own percentage, never a wider promotion; any other line has the higher of its own
 * percentage and a promotion's, a tie the item's.
 */
final class FreeOfferOracle {

	static final class Line {
		final int item;
		final int quantity;
		/** One piece, VAT included, in millimes. */
		final long price;
		/** The item's percentage (whole), null without one. */
		final Integer percentage;
		/** Its percentage is a discount per item: the line may leave a free promotion. An ERP discount never does. */
		final boolean own;

		Line(int item, int quantity, long price, Integer percentage, boolean own) {
			this.item = item;
			this.quantity = quantity;
			this.price = price;
			this.percentage = percentage;
			this.own = own;
		}
	}

	/** A promotion of one level: free pieces (n, m) or a percentage; items null: every item. */
	static final class Offer {
		final int level;
		final int n;
		final int m;
		final Integer percentage;
		final Set<Integer> items;

		private Offer(int level, int n, int m, Integer percentage, Set<Integer> items) {
			this.level = level;
			this.n = n;
			this.m = m;
			this.percentage = percentage;
			this.items = items;
		}

		static Offer free(int level, int n, int m, Set<Integer> items) {
			return new Offer(level, n, m, null, items);
		}

		static Offer percent(int level, int percentage) {
			return new Offer(level, 0, 0, percentage, null);
		}

		boolean targets(Line line) {
			return items == null || items.contains(line.item);
		}
	}

	private FreeOfferOracle() {
	}

	/** "Buy N, get M": of Q pieces, per group of N + M, M are free; the group in progress gives what is past N. */
	static int free(int n, int m, int pieces) {
		return pieces / (n + m) * m + Math.min(m, Math.max(0, pieces % (n + m) - n));
	}

	/** What the cart pays; left: line (its place in the list) * 100 + offer (its place): the line left that free promotion. */
	static long paid(List<Line> lines, List<Offer> offers, Set<Integer> left) {
		List<Offer> byLevel = new ArrayList<>(offers);
		byLevel.sort(Comparator.comparingInt(o -> o.level));
		long total = 0;
		Set<Integer> open = new HashSet<>();
		for (int i = 0; i < lines.size(); i++) {
			open.add(i);
		}
		for (Offer offer : byLevel) {
			int at = offers.indexOf(offer);
			List<Integer> counted = new ArrayList<>();
			int pieces = 0;
			for (int i = 0; i < lines.size(); i++) {
				if (open.contains(i) && offer.targets(lines.get(i))) {
					counted.add(i);
					pieces += lines.get(i).quantity;
				}
			}
			if (offer.percentage == null && free(offer.n, offer.m, pieces) > 0) {
				for (int i : new ArrayList<>(counted)) {
					if (left.contains(i * 100 + at)) {
						Line line = lines.get(i);
						total += line.quantity * line.price * (100 - line.percentage) / 100;
						pieces -= line.quantity;
						counted.remove((Integer) i);
						open.remove(i);
					}
				}
			}
			if (offer.percentage != null) {
				for (int i : counted) {
					Line line = lines.get(i);
					int own = line.percentage == null ? 0 : line.percentage;
					total += line.quantity * line.price * (100 - Math.max(own, offer.percentage)) / 100;
				}
				open.removeAll(counted);
				continue;
			}
			int free = free(offer.n, offer.m, pieces);
			if (free == 0) {
				continue;
			}
			counted.sort(Comparator.comparingLong((Integer i) -> lines.get(i).price).thenComparingInt(i -> i));
			for (int i : counted) {
				int given = Math.min(free, lines.get(i).quantity);
				free -= given;
				total += (lines.get(i).quantity - given) * lines.get(i).price;
			}
			open.removeAll(counted);
		}
		for (int i : open) {
			Line line = lines.get(i);
			total += line.quantity * line.price * (100 - (line.percentage == null ? 0 : line.percentage)) / 100;
		}
		return total;
	}

	/** Each line with a discount of its own and each free promotion that targets it: line * 100 + offer. */
	static List<Integer> choices(List<Line> lines, List<Offer> offers) {
		List<Integer> choices = new ArrayList<>();
		for (int i = 0; i < lines.size(); i++) {
			for (int o = 0; o < offers.size(); o++) {
				if (lines.get(i).own && lines.get(i).percentage != null && offers.get(o).percentage == null
						&& offers.get(o).targets(lines.get(i))) {
					choices.add(i * 100 + o);
				}
			}
		}
		return choices;
	}

	/** The lowest total of every way the lines with a discount of their own may leave the free promotions. */
	static long best(List<Line> lines, List<Offer> offers) {
		List<Integer> choices = choices(lines, offers);
		if (choices.size() > 20) {
			throw new IllegalArgumentException("too many ways: " + choices.size() + " choices");
		}
		long best = Long.MAX_VALUE;
		for (int mask = 0; mask < 1 << choices.size(); mask++) {
			Set<Integer> left = new HashSet<>();
			for (int c = 0; c < choices.size(); c++) {
				if ((mask & 1 << c) != 0) {
					left.add(choices.get(c));
				}
			}
			best = Math.min(best, paid(lines, offers, left));
		}
		return best;
	}

	/** The free promotions always win (before 3.12.0, and an ERP discount today). */
	static long alwaysTheOffer(List<Line> lines, List<Offer> offers) {
		return paid(lines, offers, new HashSet<>());
	}
}
