package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionCrossOffers.EVERY_CHOICE;
import static com.digithink.zsretail.store.service.PromotionCalculationService.OTHERS_SHARE;
import static com.digithink.zsretail.store.service.PromotionCalculationService.WITH_OTHERS;
import static com.digithink.zsretail.store.service.PromotionCrossOffers.FEW_CHOICES;
import static com.digithink.zsretail.store.service.PromotionRules.best;
import static com.digithink.zsretail.store.service.PromotionRules.cheapestFirst;
import static com.digithink.zsretail.store.service.PromotionRules.freePieces;
import static com.digithink.zsretail.store.service.PromotionRules.lastByRank;
import static com.digithink.zsretail.store.service.PromotionRules.paidGross;
import static com.digithink.zsretail.store.service.PromotionRules.paidTtc;
import static com.digithink.zsretail.store.service.PromotionRules.priority;
import static com.digithink.zsretail.store.service.PromotionRules.progressive;
import static com.digithink.zsretail.store.service.PromotionRules.takenByFree;
import static com.digithink.zsretail.store.service.PromotionRules.takenByPieces;
import static com.digithink.zsretail.store.service.PromotionRules.takesOff;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import com.digithink.zsretail.core.dto.PricingResult;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.utils.PromotionSteps;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;
import com.digithink.zsretail.store.service.PromotionCalculationService.Cart;
import com.digithink.zsretail.store.service.PromotionCalculationService.CartLine;
import com.digithink.zsretail.store.service.PromotionCalculationService.OtherRuns;
import com.digithink.zsretail.store.service.PromotionCalculationService.Priced;
import com.digithink.zsretail.store.service.PromotionLinePrice.ItemPromotions;
import com.digithink.zsretail.store.service.PromotionReads.Reads;

/**
 * 3.12.0, topic 3 (the promotion engine in several files): "buy N, get M free" settled on the cart's money: against the
 * discounts of its lines' items, the promotions equal to it and the "buy A, get B" on its lines, the cart that pays the least
 * (settle, {@link Search}); and the hints kept true once it is settled (keepTrueHints).
 */
final class PromotionFreeOffers {

	private final PromotionCalculationService engine;

	PromotionFreeOffers(PromotionCalculationService engine) {
		this.engine = engine;
	}

	// ─── 3.12.0 (ZEN): a free promotion against a discount per item, or against a promotion equal to it ─────────────

	/**
	 * A line in a free promotion that may leave it: for its item's own discount, a promotion of the same level and priority, a
	 * "buy A, get B" on it (step 5), or, topic 3 (A2), the member's or the convention's price. Never for an ERP discount alone: a
	 * free promotion wins over it. Topic 3, a progressive promotion: the same, and for an ERP discount too (Zein's answer 2:
	 * its own or the ERP discount, when the cart then pays less).
	 */
	private boolean mayLeave(CartLine line, ItemPromotions found, Cart cart) {
		return takenByPieces(found) && (!found.others.isEmpty() || engine.reading.ownDiscount(line, cart.reads) || mayHaveCross(line, cart)
				|| mayHaveOther(line, cart) || progressive(found.applied) && engine.reading.percentage(line, cart.reads) > 0);
	}

	/** A2: the member's or the convention's promotions price the line, every line of the cart in their runs. */
	private boolean mayHaveOther(CartLine line, Cart cart) {
		return cart.others != null && othersPaid(cart, Set.of()).containsKey(line);
	}

	/**
	 * A2: what each line pays at its best promotion of the member's and the convention's runs, in millimes; a line they do not
	 * price is not in it. A line whose ERP discount is as good as that promotion, or better, is in it at the promotion's price: the line
	 * may leave for it, as without the ERP discount, and then pays its best price. kept: the lines a free promotion takes: these runs do not count their pieces. Worked out once per set of
	 * lines kept; no run again when leaving them out changes no quantity a promotion "from N pieces" reached (engine.otherRuns):
	 * the other lines then pay what they pay with every line in.
	 */
	private Map<CartLine, Long> othersPaid(Cart cart, Set<CartLine> kept) {
		Map<CartLine, Long> known = cart.othersPaid.get(kept);
		if (known == null) {
			OtherRuns runs = engine.otherRuns(cart, kept, cart.others.member, cart.others.convention, cart.othersRuns, false);
			if (runs.same) { // the lines not kept pay there what they pay with every line in
				known = othersPaid(cart, Set.of());
				cart.othersPaid.put(kept, known);
				return known;
			}
			known = new HashMap<>();
			for (Map<CartLine, ItemPromotions> run : List.of(runs.member, runs.convention)) {
				for (Map.Entry<CartLine, ItemPromotions> e : run.entrySet()) {
					PriceCalculateResponseDTO answer = answerOf(e.getKey(), e.getValue(), cart.reads);
					if (e.getValue().applied != null && answer.getPromotionId() == null) {
						answer = withoutErpDiscount(e.getKey(), e.getValue(), cart.reads);
					}
					if (answer.getPromotionId() != null && "PROMOTION".equals(answer.getSource())) {
						known.merge(e.getKey(), paid(e.getKey(), answer), Math::min);
					}
				}
			}
			cart.othersPaid.put(kept, known);
		}
		return known;
	}

	/** The line at its promotion's price, its ERP discount left out. */
	private PriceCalculateResponseDTO withoutErpDiscount(CartLine line, ItemPromotions found, Reads reads) {
		PricingResult erp = engine.reading.pricing(line.item, line.quantity, reads);
		return engine.linePrice.price(line.item, line.quantity,
				new PricingResult(erp.getUnitPrice(), erp.getPriceIncludesVat(), null, erp.getSource()), found);
	}

	/**
	 * A line out of its free promotion for the member's or the convention's price, its ERP discount as good or better: that price
	 * decides (other, counted for it), never the ERP discount; the line then pays the lower of the two. False: another line.
	 */
	private boolean leftForOther(CartLine line, ItemPromotions found, Long other, Reads reads) {
		return !found.other && other != null && !allowed(line, found, reads);
	}

	/** A "buy A, get B" may be the line's. */
	private boolean mayHaveCross(CartLine line, Cart cart) {
		return !cart.on(line).isEmpty() && line.pieces() > 0;
	}

	/** Every line that left a free promotion has what it left it for (paid asked before); else this way of pricing the cart is none. */
	private boolean allowed(Map<CartLine, ItemPromotions> found, Reads reads) {
		return found.entrySet().stream().allMatch(e -> allowed(e.getKey(), e.getValue(), reads));
	}

	private boolean allowed(CartLine line, ItemPromotions found, Reads reads) {
		return found.left.isEmpty() || found.applied != null || found.cross != null || found.other || engine.reading.ownDiscount(line, reads)
				|| engine.reading.percentage(line, reads) > 0 && found.left.stream().allMatch(PromotionRules::progressive);
	}

	/** The cart's lines settled one way: per free promotion the lines that leave it, what each line takes, what the cart pays. */
	static final class Settled {
		Map<CartLine, ItemPromotions> found = new LinkedHashMap<>();
		final Map<Long, Set<CartLine>> leaving = new HashMap<>();
		/** What the lines pay this way, in millimes; and of them, those at their item's own discount (-1: not counted yet). */
		long paid;
		int own = -1;
		/** For the promotions all of whose lines left: who would show their hint, and how many pieces. */
		final Map<Long, CartLine> hintLine = new HashMap<>();
		final Map<Long, Integer> hintPieces = new HashMap<>();
		/** Its place among the ways tried, and which line left which promotion (Search): the same way is not tried twice. */
		int place;
		final java.util.BitSet gone = new java.util.BitSet();
		/** What it cost (WORK), and was every way tried: the lowest total there is. */
		int work;
		boolean complete = true;
	}

	/**
	 * What one cart may cost, in lines priced: a way of pricing 5 lines costs 5. So a group of 5 lines tries up to 12,000 ways and one
	 * of 60 lines 1,000: the time is the same, whatever the size of the cart.
	 */
	static final int WORK = 60_000;

	/**
	 * "Buy N, get M free" on lines whose item has a discount of its own, or that an equal promotion (same level and priority) or a
	 * "buy A, get B" reaches, in money, VAT included: the promotion on every line it counts, as always, against each way some
	 * of those lines leave it. A line leaves for one of those only, never for a wider level nor a lower priority; the promotion
	 * counts the lines that stay, which go on to the next levels when it gives them nothing more. The cart that pays the least
	 * wins; a tie keeps the most lines on their percentage, then the smallest promotion ids. Never by the place in the cart
	 * (rank): the order of the lines does not change the total. A line at an ERP price or discount as any other: it leaves for an
	 * equal promotion, compared with its ERP discount once chosen (ownPrice), never for that discount alone. No query more: what
	 * the levels hold is read already.
	 * <p>
	 * The lines that share nothing are settled apart (Cart.groups), each group trying every way it has (search). WORK is the one
	 * limit, shared between the groups by their lines.
	 */
	Settled settle(Cart cart, Map<Set<CartLine>, Settled> known, int work) {
		Settled whole = new Settled();
		whole.found = engine.levels.resolve(cart, whole.leaving);
		if (cart.lines.stream().noneMatch(line -> mayLeave(line, whole.found.get(line), cart))) {
			return whole;
		}
		if (cart.others != null) {
			othersPaid(cart, Set.of()); // A2: the lines a member's or a convention's promotion counts together are one group
		}
		while (true) {
			List<Cart> groups = cart.groups();
			List<Cart> open = groups.stream().filter(group -> group.lines.stream()
					.anyMatch(line -> mayLeave(line, whole.found.get(line), group))).collect(Collectors.toList());
			int lines = open.stream().mapToInt(group -> group.lines.size()).sum();
			Settled all = new Settled();
			cart.lines.forEach(line -> all.found.put(line, whole.found.get(line)));
			for (Cart group : open) {
				Set<CartLine> its = new HashSet<>(group.lines);
				Settled one = known.get(its);
				if (one == null) {
					// A2: a quarter of the work with a member's or a convention's prices: when it is not enough for every way, the cart
					// is settled as before too (PromotionCalculationService, "never more than before"), with all of its work
					int share = (int) ((long) work * group.lines.size() / lines);
					one = new Search(group, whole, group.others == null || othersPaid(group, Set.of()).isEmpty() ? share : share / OTHERS_SHARE)
							.best();
					all.work += one.work;
					if (one.complete) {
						known.put(its, one);
					}
				}
				all.found.putAll(one.found);
				one.leaving.forEach((id, gone) -> all.leaving.computeIfAbsent(id, k -> new HashSet<>()).addAll(gone));
				all.hintLine.putAll(one.hintLine);
				all.hintPieces.putAll(one.hintPieces);
				all.complete &= one.complete;
			}
			if (cart.groups().size() == groups.size()) {
				return all;
			} // a way read a level that joins two groups: once more, together
		}
	}

	/**
	 * One group: its ways, the cheapest one looked at first: from it, each line that may leave its free promotion leaves it (one in an
	 * equal one leaves that one in its turn), and in a large promotion the lines that gain the most leave together. Until there is
	 * none left: the lowest total there is. A group with too many ways for its work: the cheapest seen, then made cheaper line by
	 * line (improve), from several starts; not proven the lowest, the same whatever the order of the lines.
	 */
	private final class Search {
		final Cart group;
		final List<CartLine> ranked;
		/** The ways it may try, those tried, and what they cost: one each, more with choices between "buy A, get B" (Cart.choices). */
		final int most;
		int tried = 1, spent = 1;
		Settled best;
		/** Which line left which promotion, one bit each: a promotion's number times size, plus the line's rank. */
		private final Map<Long, Integer> numbers = new HashMap<>();
		private final int size;

		Search(Cart group, Settled whole, int work) {
			this.group = group;
			this.ranked = ranked(group.lines);
			this.size = ranked.get(ranked.size() - 1).index + 1;
			this.most = Math.max(1, work / ranked.size());
			best = new Settled();
			group.lines.forEach(line -> best.found.put(line, whole.found.get(line)));
			best.paid = paid(best.found, group);
		}

		Settled best() {
			Settled start = best;
			Map<Long, CartLine> hintLine = new HashMap<>();
			Map<Long, Integer> hintPieces = new HashMap<>();
			Set<java.util.BitSet> seen = new HashSet<>(Set.of(start.gone));
			java.util.PriorityQueue<Settled> next = new java.util.PriorityQueue<>(
					Comparator.comparingLong((Settled way) -> way.paid).thenComparingInt(way -> way.place));
			next.add(start);
			int first = ranked.size() <= FEW_LINES ? most * 3 / 4 : most / 4;
			boolean complete = true;
			while (complete && !next.isEmpty()) {
				Settled way = next.poll();
				for (Map.Entry<Promotion, List<CartLine>> e : leavers(way).entrySet()) {
					Promotion offer = e.getKey();
					if (!hintLine.containsKey(offer.getId())) {
						CartLine last = group.lines.stream().filter(line -> applies(offer, way.found.get(line)))
								.reduce(PromotionRules::lastByRank).get();
						hintLine.put(offer.getId(), last);
						hintPieces.put(offer.getId(), way.found.get(last).available);
					}
					for (Set<CartLine> out : ways(e.getValue(), way.found, group)) {
						Settled one = from(way);
						leave(one, offer.getId(), out);
						if (!seen.add(one.gone)) {
							continue;
						}
						if (spent >= first) {
							complete = false;
							break;
						}
						price(one);
						next.add(one);
						keep(one);
					}
				}
			}
			if (!complete) {
				Map<CartLine, Set<Long>> offers = offers(start);
				for (Settled from : starts(start)) {
					improve(from, offers);
				}
				while (spent < most && improveTwo(best, offers)) {
					improve(best, offers);
				}
			}
			best.hintLine.putAll(hintLine);
			best.hintPieces.putAll(hintPieces);
			best.work = spent * ranked.size();
			best.complete = complete;
			return best;
		}

		/** Per free promotion of this way, its lines that may leave it. */
		private Map<Promotion, List<CartLine>> leavers(Settled way) {
			Map<Promotion, List<CartLine>> leavers = new LinkedHashMap<>();
			for (CartLine line : ranked) {
				if (mayLeave(line, way.found.get(line), group)) {
					leavers.computeIfAbsent(way.found.get(line).applied, k -> new ArrayList<>()).add(line);
				}
			}
			return leavers;
		}

		private Settled from(Settled way) {
			Settled one = new Settled();
			one.leaving.putAll(way.leaving);
			one.gone.or(way.gone);
			return one;
		}

		private void leave(Settled way, Long offer, java.util.Collection<CartLine> lines) {
			Set<CartLine> gone = new HashSet<>(way.leaving.getOrDefault(offer, Set.of()));
			gone.addAll(lines);
			way.leaving.put(offer, gone);
			int number = size * numbers.computeIfAbsent(offer, k -> numbers.size());
			lines.forEach(line -> way.gone.set(number + line.index));
		}

		/** The line leaves nothing any more. */
		private void comeBack(Settled way, CartLine line) {
			new ArrayList<>(way.leaving.keySet()).forEach(offer -> comeBack(way, line, offer));
		}

		private void comeBack(Settled way, CartLine line, Long offer) {
			if (way.leaving.get(offer).contains(line)) {
				Set<CartLine> gone = new HashSet<>(way.leaving.get(offer));
				gone.remove(line);
				way.leaving.put(offer, gone);
				way.gone.clear(size * numbers.get(offer) + line.index);
			}
		}

		private void price(Settled way) {
			group.priced = 0;
			way.found = engine.levels.resolve(group, way.leaving);
			way.paid = paid(way.found, group);
			way.place = tried++;
			spent += 1 + group.priced / (2 * ranked.size()); // a choice prices its lines, without their promotions again: half as long
		}

		private void keep(Settled way) {
			if (allowed(way.found, group.reads) && better(way, best, group)) {
				best = way;
			}
		}

		/** The ways to improve: the best seen; the promotions on every line; every line out; every line in one promotion that may be. */
		private List<Settled> starts(Settled start) {
			List<Settled> starts = new ArrayList<>(List.of(best, start, onlyIn(start, null)));
			Set<Promotion> offers = new LinkedHashSet<>(leavers(start).keySet());
			leavers(start).forEach((p, lines) -> lines.forEach(line -> start.found.get(line).others.stream()
					.filter(PromotionRules::takenByPieces).forEach(offers::add)));
			offers.stream().sorted(Comparator.comparing(Promotion::getId)).limit(STARTS).forEach(p -> starts.add(onlyIn(start, p)));
			return starts;
		}

		/** The lines leave every free promotion but this one, as many times as they are in another; those that may not come back. */
		private Settled onlyIn(Settled start, Promotion only) {
			Settled way = start;
			for (int i = 0; i < STARTS && spent < most; i++) {
				Settled one = from(way);
				leavers(way).forEach((offer, lines) -> {
					if (only == null || !offer.getId().equals(only.getId())) {
						leave(one, offer.getId(), lines);
					}
				});
				if (one.gone.equals(way.gone)) {
					break;
				}
				price(one);
				way = one;
			}
			Settled back = from(way);
			for (CartLine line : ranked) {
				if (!allowed(line, way.found.get(line), group.reads)) {
					comeBack(back, line);
				}
			}
			if (!back.gone.equals(way.gone)) {
				price(back);
				way = back;
			}
			keep(way);
			return way;
		}

		/** The free promotions of the group each line may be in. */
		private Map<CartLine, Set<Long>> offers(Settled start) {
			Map<CartLine, Set<Long>> offers = new HashMap<>();
			for (CartLine line : ranked) {
				Set<Long> its = new java.util.TreeSet<>();
				ItemPromotions found = start.found.get(line);
				if (mayLeave(line, found, group)) {
					its.add(found.applied.getId());
					found.others.stream().filter(PromotionRules::takenByPieces).forEach(p -> its.add(p.getId()));
				}
				offers.put(line, its);
			}
			return offers;
		}

		/** What the line may do: be where the promotions put it, leave the one it has, be in none, be in one of them only. */
		private List<java.util.function.Consumer<Settled>> moves(CartLine line, Settled way, Set<Long> offers) {
			List<java.util.function.Consumer<Settled>> moves = new ArrayList<>();
			moves.add(one -> comeBack(one, line));
			if (mayLeave(line, way.found.get(line), group)) {
				moves.add(one -> leave(one, way.found.get(line).applied.getId(), Set.of(line)));
			}
			if (offers.size() > 1) {
				moves.add(one -> offers.forEach(id -> leave(one, id, Set.of(line))));
				offers.forEach(only -> moves.add(one -> {
					comeBack(one, line);
					offers.stream().filter(id -> !id.equals(only)).forEach(id -> leave(one, id, Set.of(line)));
				}));
			}
			return moves;
		}

		/** This way with one more change, if the group pays less; else null. */
		private Settled lower(Settled way, java.util.function.Consumer<Settled> change) {
			Settled one = from(way);
			change.accept(one);
			if (one.gone.equals(way.gone) || spent >= most) {
				return null;
			}
			price(one);
			return allowed(one.found, group.reads) && better(one, way, group) ? one : null;
		}

		/**
		 * Free promotion after free promotion, by their id: the ones that gain the most leave it, one, two, three... all: what makes the
		 * group pay the least; until none does. A round tries each line once.
		 */
		private Settled improveOffers(Settled from) {
			Settled way = from;
			boolean better = true;
			while (better && spent < most) {
				better = false;
				Set<Long> offers = new java.util.TreeSet<>();
				leavers(way).keySet().forEach(offer -> offers.add(offer.getId()));
				for (Long offer : offers) {
					Settled now = way;
					List<CartLine> its = leavers(way).entrySet().stream().filter(e -> e.getKey().getId().equals(offer))
							.flatMap(e -> e.getValue().stream()).collect(Collectors.toList());
					for (Set<CartLine> out : together(its, now.found, group)) {
						if (spent >= most) {
							break;
						}
						Settled one = from(now);
						leave(one, offer, out);
						price(one);
						if (allowed(one.found, group.reads) && better(one, way, group)) {
							way = one;
							better = true;
						}
					}
					Settled one = spent < most ? wholeGroups(way, offer) : null;
					if (one != null && allowed(one.found, group.reads) && better(one, way, group)) {
						way = one;
						better = true;
					}
				}
			}
			return way;
		}

		/**
		 * The lines of one free promotion that should stay in it, worked out together: a "3+1" gives one more piece only once four more
		 * pieces are in it, which no line alone reaches. For each number of pieces in the promotion, so of free ones, the lines from the
		 * cheapest (its free pieces go there first), each in it or out, at the lowest amount: the way found is then priced as any other,
		 * its amounts out of the promotion being the line's own (percentageOut). Null when it is the way itself.
		 */
		private Settled wholeGroups(Settled way, Long id) {
			Set<CartLine> gone = way.leaving.getOrDefault(id, Set.of());
			List<CartLine> lines = cheapestFirst(group.lines.stream()
					.filter(line -> gone.contains(line) || takenByFree(way.found.get(line)) && id.equals(way.found.get(line).applied.getId()))
					.collect(Collectors.toList()));
			Promotion offer = lines.stream().filter(line -> !gone.contains(line)).findFirst().map(line -> way.found.get(line).applied).orElse(null);
			int count = lines.size(), pieces = lines.stream().mapToInt(CartLine::pieces).sum();
			if (offer == null || progressive(offer) || (long) count * pieces * pieces > MOST_STEPS) {
				return null; // a progressive promotion has no whole groups: its lines move one by one, or together (improveOffers)
			}
			spent += (long) count * pieces * pieces / (STEPS_A_LINE * ranked.size());
			long[] out = new long[count], price = new long[count];
			for (int i = 0; i < count; i++) {
				CartLine line = lines.get(i);
				ItemPromotions found = way.found.get(line);
				price[i] = Math.round(line.priceTtc * 1000);
				out[i] = gone.contains(line) ? paysOut(line, found, group) : !mayLeave(line, found, group) ? NEVER
						: Math.round(price[i] * line.pieces() * (1 - percentageOut(line, found, group) / 100));
			}
			long lowest = NEVER;
			int in = 0;
			for (int q = 1; q <= pieces; q++) {
				int free = freePieces(offer, q);
				long paid = free <= 0 ? NEVER : lowest(lines, price, out, q, free, null);
				if (paid < lowest) {
					lowest = paid;
					in = q;
				}
			}
			if (lowest >= NEVER) {
				return null;
			}
			boolean[][] stays = new boolean[count][in + 1];
			lowest(lines, price, out, in, freePieces(offer, in), stays);
			Settled one = from(way);
			Set<CartLine> leaves = new HashSet<>();
			for (int i = count - 1, q = in; i >= 0; i--) {
				if (stays[i][q]) {
					q -= lines.get(i).pieces();
					if (gone.contains(lines.get(i))) {
						comeBack(one, lines.get(i), id);
					}
				} else {
					leaves.add(lines.get(i));
				}
			}
			leave(one, id, leaves);
			if (one.gone.equals(way.gone)) {
				return null;
			}
			price(one);
			return one;
		}

		/** The lowest amount with these pieces in the promotion, so many of them free, the cheapest first; stays: which lines are in it. */
		private long lowest(List<CartLine> lines, long[] price, long[] out, int pieces, int free, boolean[][] stays) {
			long[] paid = new long[pieces + 1];
			java.util.Arrays.fill(paid, 1, pieces + 1, NEVER);
			for (int i = 0; i < price.length; i++) {
				int its = lines.get(i).pieces();
				for (int q = pieces; q >= 0; q--) {
					long outside = paid[q] + out[i];
					long inside = q < its ? NEVER : paid[q - its] + Math.max(0, its - Math.max(0, free - (q - its))) * price[i];
					paid[q] = Math.min(NEVER, Math.min(inside, outside));
					if (stays != null) {
						stays[i][q] = inside <= outside;
					}
				}
			}
			return paid[pieces];
		}

		/** Line after line, by their rank, each of its moves that makes the group pay less; until none does. */
		private void improve(Settled from, Map<CartLine, Set<Long>> offers) {
			if (!allowed(from.found, group.reads)) {
				return;
			}
			Settled way = improveOffers(from);
			boolean better = true;
			while (better) {
				better = false;
				for (CartLine line : ranked) {
					for (java.util.function.Consumer<Settled> move : moves(line, way, offers.get(line))) {
						Settled one = lower(way, move);
						if (one != null) {
							way = one;
							better = true;
						}
					}
				}
			}
			keep(way);
		}

		/** Two lines that move together, when no line alone makes the group pay less: true at the first pair that does. */
		private boolean improveTwo(Settled way, Map<CartLine, Set<Long>> offers) {
			for (int j = 1; j < ranked.size(); j++) {
				List<java.util.function.Consumer<Settled>> second = moves(ranked.get(j), way, offers.get(ranked.get(j)));
				for (int i = 0; i < j; i++) {
					for (java.util.function.Consumer<Settled> a : moves(ranked.get(i), way, offers.get(ranked.get(i)))) {
						for (java.util.function.Consumer<Settled> b : second) {
							Settled one = lower(way, a.andThen(b));
							if (one != null) {
								best = one;
								return true;
							}
							if (spent >= most) {
								return false;
							}
						}
					}
				}
			}
			return false;
		}
	}

	/** Up to so many lines a group has a chance to try all its ways: most of its work goes there; above, to improve. */
	private static final int FEW_LINES = 10;

	/** wholeGroups: its steps at most, how many take the time of one line priced, and an amount no line pays. */
	private static final long MOST_STEPS = 2_000_000, STEPS_A_LINE = 250, NEVER = Long.MAX_VALUE / 4;

	/** The free promotions a group too large for all its ways starts from, at most. */
	private static final int STARTS = 6;

	private static List<CartLine> ranked(List<CartLine> lines) {
		List<CartLine> ranked = new ArrayList<>(lines);
		ranked.sort(Comparator.comparingInt(line -> line.index));
		return ranked;
	}

	/**
	 * The way that pays the least; equal, (A2) the fewest lines at the member's or the convention's price, the most lines at their
	 * item's own discount, the fewest in a "buy A, get B", then the smallest promotion ids, line after line by their rank: never
	 * the cart's order.
	 */
	private boolean better(Settled way, Settled held, Cart cart) {
		if (way.paid != held.paid) {
			return way.paid < held.paid;
		}
		if (cart.others != null) {
			long others = held.found.values().stream().filter(found -> found.other).count()
					- way.found.values().stream().filter(found -> found.other).count();
			if (others != 0) {
				return others > 0;
			}
		}
		int own = ownPrices(way, cart.reads) - ownPrices(held, cart.reads);
		if (own != 0) {
			return own > 0;
		}
		long given = held.found.values().stream().filter(found -> found.cross != null).count()
				- way.found.values().stream().filter(found -> found.cross != null).count();
		if (given != 0) {
			return given > 0;
		}
		for (CartLine line : ranked(cart.lines)) {
			int compared = Long.compare(appliedId(way.found.get(line)), appliedId(held.found.get(line)));
			if (compared != 0) {
				return compared < 0;
			}
		}
		return false;
	}

	private int ownPrices(Settled way, Reads reads) {
		if (way.own < 0) {
			way.own = (int) way.found.entrySet().stream().filter(e -> engine.reading.ownDiscount(e.getKey(), reads) && !e.getValue().other
					&& !"PROMOTION".equals(answerOf(e.getKey(), e.getValue(), reads).getSource())).count();
		}
		return way.own;
	}

	private static long appliedId(ItemPromotions found) {
		return found.applied == null || found.applied.getId() == null ? Long.MAX_VALUE : found.applied.getId();
	}

	/**
	 * The next ways from one: each of a free promotion's lines leaves it; past EVERY_WAY_LINES lines, also the ones that gain the most
	 * together (two, three... all), so that a large cart does not go there one line at a time.
	 */
	private List<Set<CartLine>> ways(List<CartLine> own, Map<CartLine, ItemPromotions> found, Cart cart) {
		List<Set<CartLine>> ways = own.stream().map(java.util.Collections::singleton).collect(Collectors.toList());
		if (own.size() > EVERY_WAY_LINES) {
			List<Set<CartLine>> together = together(own, found, cart);
			ways.addAll(together.subList(1, together.size()));
		}
		return ways;
	}

	/** The line that gains the most out of its free promotion, the two that do, the three... all. */
	private List<Set<CartLine>> together(List<CartLine> own, Map<CartLine, ItemPromotions> found, Cart cart) {
		Map<CartLine, Double> gain = new HashMap<>();
		own.forEach(line -> gain.put(line, percentageOut(line, found.get(line), cart)));
		List<CartLine> sorted = new ArrayList<>(own);
		sorted.sort(Comparator.comparingDouble((CartLine line) -> -gain.get(line)).thenComparingDouble(line -> line.priceTtc)
				.thenComparingInt(line -> line.index));
		List<Set<CartLine>> together = new ArrayList<>();
		for (int i = 1; i <= sorted.size(); i++) {
			together.add(new HashSet<>(sorted.subList(0, i)));
		}
		return together;
	}

	private static final int EVERY_WAY_LINES = 6;

	/**
	 * What the line saves out of its free promotion, in percent of its price: its own discount, the best equal promotion or, A2,
	 * the member's or the convention's price.
	 */
	private double percentageOut(CartLine line, ItemPromotions found, Cart cart) {
		Reads reads = cart.reads;
		double best = engine.reading.ownDiscount(line, reads) || progressive(found.applied) ? engine.reading.percentage(line, reads) : 0.0;
		double gross = paidGross(line.item, engine.reading.pricing(line.item, line.quantity, reads).getUnitPrice(), line.quantity, 0);
		for (Promotion p : found.others) {
			best = Math.max(best, p.getBenefitType() == PromotionBenefitType.FREE_QUANTITY
					? 100.0 * p.getFreeQuantity() / (p.getMinimumQuantity() + p.getFreeQuantity())
					: progressive(p) ? usualPercentage(p) : gross > 0 ? 100.0 * takesOff(p, found.today, gross, line.quantity) / gross : 0.0);
		}
		if (gross > 0 && mayHaveOther(line, cart)) {
			best = Math.max(best, 100.0 - othersPaid(cart, Set.of()).get(line) / gross / 10.0);
		}
		return best;
	}

	/** What a progressive promotion gives a piece on the whole: the mean of a cycle, or its last percentage when it is kept. */
	private static double usualPercentage(Promotion p) {
		PromotionSteps steps = PromotionSteps.of(p);
		if (steps == null) {
			return 0.0;
		}
		return steps.keepsLast() ? steps.percentageOf(steps.last())
				: java.util.Arrays.stream(steps.percentages()).sum() / steps.last();
	}

	/** What a line out of its free promotion pays: its own price, or the member's or the convention's when less. */
	private long paysOut(CartLine line, ItemPromotions found, Cart cart) {
		long pays = paid(line, answerOf(line, found, cart.reads));
		return cart.others == null ? pays : Math.min(pays, othersPaid(cart, Set.of()).getOrDefault(line, pays));
	}

	private static boolean applies(Promotion p, ItemPromotions found) {
		return found.applied != null && found.applied.getId().equals(p.getId());
	}

	/**
	 * What the lines pay, VAT included, in millimes, their "buy A, get B" given on the way. A2: each at the member's or the
	 * convention's price when it is less (ItemPromotions.other), as linePrices gives it in the end: a line a free promotion takes
	 * never, and these runs do not count its pieces.
	 */
	long paid(Map<CartLine, ItemPromotions> found, Cart cart) {
		int most = cart.lines.size() > FEW_LINES ? FEW_CHOICES : EVERY_CHOICE;
		if (cart.others == null || othersPaid(cart, Set.of()).isEmpty()) { // or a member, a card whose promotions price no line: as without
			engine.cross.giveCross(cart, found, most);
			return paid(cart.lines, found, cart.reads);
		}
		long total = 0;
		if (cart.linked.isEmpty()) { // no "buy A, get B" on these lines
			Map<CartLine, Long> others = othersPaid(cart, cart.lines.stream().filter(line -> takenByPieces(found.get(line)))
					.collect(Collectors.toSet()));
			for (CartLine line : cart.lines) {
				ItemPromotions one = found.get(line);
				long pays = paid(line, answerOf(line, one, cart.reads));
				long other = takenByPieces(one) ? pays : others.getOrDefault(line, pays);
				one.other = other < pays;
				if (leftForOther(line, one, others.get(line), cart.reads)) {
					one.other = true;
					pays = other;
				}
				total += Math.min(pays, other);
			}
			return total;
		}
		cart.chosen = new HashMap<>();
		cart.on.forEach((id, offers) -> cart.chosen.put(id, offers.get(0)));
		for (Map.Entry<CartLine, Priced> e : engine.linePrices(cart, found, cart.others.member, cart.others.convention, null, most,
				cart.othersRuns).entrySet()) {
			PriceCalculateResponseDTO answer = e.getValue().answer;
			ItemPromotions one = found.get(e.getKey());
			one.other = Boolean.TRUE.equals(answer.getMemberPrice()) || answer.getConventionId() != null;
			Long other = one.left.isEmpty() || one.other ? null : othersPaid(cart, cart.lines.stream()
					.filter(line -> takenByPieces(found.get(line))).collect(Collectors.toSet())).get(e.getKey());
			boolean decides = leftForOther(e.getKey(), one, other, cart.reads);
			one.other |= decides;
			total += decides ? other : paid(e.getKey(), answer);
		}
		cart.priced += WITH_OTHERS * cart.lines.size();
		return total;
	}

	long paid(List<CartLine> lines, Map<CartLine, ItemPromotions> found, Reads reads) {
		long paid = 0;
		for (CartLine line : lines) {
			paid += paid(line, answerOf(line, found.get(line), reads));
		}
		return paid;
	}

	static long paid(CartLine line, PriceCalculateResponseDTO answer) {
		return Math.round(Quantities.roundAmount(paidTtc(answer, line.item, line.quantity)) * 1000);
	}

	PriceCalculateResponseDTO answerOf(CartLine line, ItemPromotions found, Reads reads) {
		return engine.linePrice.price(line.item, line.quantity, engine.reading.pricing(line.item, line.quantity, reads), found);
	}

	/**
	 * The hint "one more piece is free" of a free promotion with a line of a discounted item: sent only when the piece would
	 * really be free: the cart settled again with the missing pieces on the line that shows it gives more free pieces.
	 * The groups of lines the piece does not change are taken as they are (known). All the hints together have half of WORK, none when the
	 * cart spent its own: the hint is then not sent, never sent unverified.
	 */
	void keepTrueHints(Settled settled, Cart cart, Map<Set<CartLine>, Settled> known) {
		List<CartLine> lines = cart.lines;
		Map<Long, Promotion> offers = new java.util.TreeMap<>(); // by id: they share the work, never by the place in the cart
		for (CartLine line : lines) {
			ItemPromotions found = settled.found.get(line);
			if (!found.left.isEmpty() || mayLeave(line, found, cart) || found.freeHint != null
					&& (!found.tied.isEmpty() && priority(found.applied) == priority(found.freeHint)
							|| engine.reading.ownDiscount(line, cart.reads) || mayHaveCross(line, cart) || mayHaveOther(line, cart))) {
				List<Promotion> free = new ArrayList<>(found.left);
				free.add(found.freeHint);
				free.add(takenByFree(found) ? found.applied : null);
				// only "buy N, get M free" has this hint (topic 3: a progressive promotion has none)
				free.stream().filter(PromotionRules::takenByFree).forEach(p -> offers.putIfAbsent(p.getId(), p));
			}
		}
		int work = settled.complete ? WORK / 2 : 0; // what is left
		for (Promotion offer : offers.values()) {
			CartLine at = null;
			int pieces = 0;
			for (CartLine line : lines) {
				ItemPromotions found = settled.found.get(line);
				Integer missing = applies(offer, found) ? found.available
						: found.freeHint != null && found.freeHint.getId().equals(offer.getId()) ? found.hintAvailable : null;
				if (missing != null && missing > 0 && (at == null || lastByRank(at, line) == line)) {
					at = line;
					pieces = missing;
				}
			}
			if (at == null) { // every line that would show it left the promotion
				at = settled.hintLine.get(offer.getId());
				pieces = settled.hintPieces.getOrDefault(offer.getId(), 0);
			}
			if (at == null || pieces <= 0) {
				continue;
			}
			CartLine shown = at;
			BigDecimal scanned = at.quantity.add(BigDecimal.valueOf(pieces));
			List<CartLine> after = lines.stream().map(line -> line != shown ? line
					: new CartLine(line.item, scanned, line.price, line.index, line.self)).collect(Collectors.toList());
			boolean free = false;
			if (work > 0) { // past it, or not every way tried, the hint is not sent: no hint is better than a false one
				Settled next = settle(cart.with(after), new HashMap<>(known), work);
				work -= next.work;
				free = next.complete && freeOf(offer, next.found) > freeOf(offer, settled.found);
			}
			for (CartLine line : lines) {
				ItemPromotions found = settled.found.get(line);
				if (applies(offer, found)) {
					found.available = free && line == shown ? pieces : 0;
				} else if (free && line == shown) {
					found.freeHint = offer;
					found.hintAvailable = pieces;
				} else if (!free && found.freeHint != null && found.freeHint.getId().equals(offer.getId())) {
					found.freeHint = null;
				}
			}
		}
	}

	private static int freeOf(Promotion offer, Map<CartLine, ItemPromotions> found) {
		return found.values().stream().filter(f -> applies(offer, f)).mapToInt(f -> f.free).sum();
	}
}
