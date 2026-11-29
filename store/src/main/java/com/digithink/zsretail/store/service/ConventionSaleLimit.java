package com.digithink.zsretail.store.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.exception.ConventionSaleRefusal;

/**
 * 3.6.0, conventions limits L3 (docs/modules/conventions.md, "The limits: the save's recount (L3)"; decision B = 1,
 * "trust and bound"): at a completing save (the sale, a held ticket paid, a split part), for a card whose convention
 * has a configured limit and a ticket with a convention benefit only, the card's row locked until the transaction ends,
 * the card counted again (ConventionUsage.of), and the ticket refused (409, nothing written) when its price no longer
 * holds:
 * <ul>
 * <li>the ticket would be a use and a uses limit is now reached: CONVENTION_SALE_LIMIT_USES_PER_DAY / _PER_MONTH;</li>
 * <li>what its lines count (the till's amounts, else the save's own as L1) is above what is left now (R'), one millime
 * of tolerance: CONVENTION_SALE_LIMIT_AMOUNT. A return since the price raised R': never a refusal.</li>
 * </ul>
 * An amount the till sent outside 0..its line's TTC, or on a line that does not count: 400
 * CONVENTION_SALE_AMOUNT_INVALID. Called before the save writes anything, right after ConventionSaleCheck: the lock is
 * taken before the ticket's header is inserted (inserted first, two saves of one card could deadlock on the filtered
 * index under SQL Server's locking read committed). No card, a card without a limit, no benefit: nothing runs, no lock,
 * no query.
 */
@Service
public class ConventionSaleLimit {

	public static final String USES_PER_DAY = "CONVENTION_SALE_LIMIT_USES_PER_DAY";
	public static final String USES_PER_MONTH = "CONVENTION_SALE_LIMIT_USES_PER_MONTH";
	public static final String AMOUNT = "CONVENTION_SALE_LIMIT_AMOUNT";
	public static final String AMOUNT_INVALID = "CONVENTION_SALE_AMOUNT_INVALID";

	/** The sum's tolerance: one millime. */
	static final double MILLIME = 0.001;
	private static final double EPSILON = 1e-9;

	private final ConventionCardRepository cards;
	private final ConventionUsage usage;
	private final Supplier<LocalDateTime> now;

	@Autowired
	public ConventionSaleLimit(ConventionCardRepository cards, ConventionUsage usage) {
		this(cards, usage, LocalDateTime::now);
	}

	/** With a clock: the tests. */
	public ConventionSaleLimit(ConventionCardRepository cards, ConventionUsage usage, Supplier<LocalDateTime> now) {
		this.cards = cards;
		this.usage = usage;
		this.now = now;
	}

	/** A line of the ticket as the save will store it: its TTC, whether it counts, the till's amount (null: none). */
	public static final class Line {

		final double ttc;
		final boolean counted;
		final Double sent;

		public Line(double ttc, boolean counted, Double sent) {
			this.ttc = ttc;
			this.counted = counted;
			this.sent = sent;
		}
	}

	/**
	 * The recount of a ticket with a card (convention: the sale check's result) and its lines. {@code factor}: what the
	 * ticket discount leaves of each goods dinar (ConventionUsage.ticketFactor); {@code wouldBeUse}: asked under the
	 * lock (false for a later part of a split table); {@code remainingWhenPriced}: the till's R, told back only.
	 * Returns true when the save stores the till's amounts (every counted line's sent one, the others counted as L1),
	 * false when it counts every line itself (L1): no amount sent, or nothing checked (no limit, no benefit).
	 */
	public boolean check(ConventionSaleCheck.Result convention, List<Line> lines, double factor, BooleanSupplier wouldBeUse,
			Double remainingWhenPriced) {
		if (convention == null || convention.cardId == null || convention.limits == null) {
			return false; // no card, or no limit configured: as L1, no lock
		}
		boolean benefit = false;
		boolean sent = false;
		for (Line line : lines) {
			benefit |= line.counted;
			sent |= line.sent != null;
		}
		if (!benefit) {
			return false; // not a use, nothing counted: no lock
		}
		double amount = 0.0;
		for (Line line : lines) {
			if (line.sent != null) {
				checkSent(line);
				amount += line.sent;
			} else if (line.counted) {
				amount += Quantities.roundAmount(line.ttc * factor); // as L1 counts it
			}
		}
		amount = Quantities.roundAmount(amount);

		cards.lockById(convention.cardId); // held until the transaction ends
		ConventionUsage.Usage counts = usage.of(convention.cardId, now.get());
		ConventionResolver.Limits limits = convention.limits;
		Double remaining = limits.maxAmountPerMonth == null ? null
				: Math.max(0.0, Quantities.roundAmount(limits.maxAmountPerMonth - counts.amountThisMonth));
		if (wouldBeUse.getAsBoolean()) {
			if (limits.maxUsesPerDay != null && counts.usesToday >= limits.maxUsesPerDay) {
				throw new ConventionSaleRefusal(USES_PER_DAY, "The card's uses of the day are reached ("
						+ counts.usesToday + " of " + limits.maxUsesPerDay + "): price the ticket again.", "max",
						limits.maxUsesPerDay, "used", counts.usesToday, "remaining", remaining, "remainingWhenPriced",
						remainingWhenPriced);
			}
			if (limits.maxUsesPerMonth != null && counts.usesThisMonth >= limits.maxUsesPerMonth) {
				throw new ConventionSaleRefusal(USES_PER_MONTH, "The card's uses of the month are reached ("
						+ counts.usesThisMonth + " of " + limits.maxUsesPerMonth + "): price the ticket again.", "max",
						limits.maxUsesPerMonth, "used", counts.usesThisMonth, "remaining", remaining,
						"remainingWhenPriced", remainingWhenPriced);
			}
		}
		if (remaining != null && amount > remaining + MILLIME + EPSILON) {
			throw new ConventionSaleRefusal(AMOUNT, "The ticket counts " + money(amount) + " and the card has "
					+ money(remaining) + " left this month: price the ticket again.", "max", limits.maxAmountPerMonth,
					"used", counts.amountThisMonth, "remaining", remaining, "remainingWhenPriced", remainingWhenPriced,
					"amount", amount);
		}
		return sent;
	}

	/** An amount the till sent: on a line that counts, between 0 and the line's TTC; else the request is refused. */
	private static void checkSent(Line line) {
		double sent = line.sent;
		double ttc = Quantities.roundAmount(line.ttc);
		if (!line.counted) {
			throw ConventionSaleRefusal.badRequest(AMOUNT_INVALID, "A counted amount was sent on a line that does not"
					+ " count for the convention.", "amount", sent, "lineTotal", ttc, "reason", "NOT_COUNTED");
		}
		if (Double.isNaN(sent) || sent < 0 || sent > ttc + EPSILON) {
			throw ConventionSaleRefusal.badRequest(AMOUNT_INVALID, "A line's counted amount (" + money(sent)
					+ ") is not between 0 and its total (" + money(ttc) + ").", "amount", sent, "lineTotal", ttc,
					"reason", "OUT_OF_RANGE");
		}
	}

	private static String money(double amount) {
		return String.format(java.util.Locale.ROOT, "%.3f", amount);
	}
}
