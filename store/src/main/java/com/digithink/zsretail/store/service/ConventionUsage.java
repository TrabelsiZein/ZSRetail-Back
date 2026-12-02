package com.digithink.zsretail.store.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.ReturnLineRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.ConventionLimitDTO;
import com.digithink.zsretail.store.dto.ConventionNetworkDTO;
import com.digithink.zsretail.store.holink.service.ConventionNetworkCounts;

/**
 * 3.6.0, conventions limits, part L1 (docs/modules/conventions.md, "The limits: what a ticket counts"): what a ticket
 * with a convention card counts toward its card's limits, written at the completing saves; the card's counts, read
 * only (nothing applies them yet: L2); the use given back by the return that closes a ticket (option B).
 * <ul>
 * <li><b>A convention benefit</b>: a line priced by a promotion reserved to the card's convention
 * (sales_line.convention_id), or a ticket discount whose promotion is reserved (every goods line then benefits).</li>
 * <li><b>The amount</b> of a counted line (sales_line.convention_amount): its TTC times the ticket's factor (what the
 * ticket discount leaves of each goods dinar), rounded to the millime. The loyalty points, vouchers and meal tickets are
 * means of payment: they do not change it. The fiscal stamp and a line of 0 never count.</li>
 * <li><b>The use</b> (sales_header.convention_use): true on a ticket with a benefit; false when another part of its
 * split table already holds it (one use per split table), or when a full return gave it back; null without a
 * benefit.</li>
 * <li><b>The day and the month</b>: the calendar day and month of completedDate (the server's clock). A return gives
 * its share of the amount back to the month of the original sale.</li>
 * </ul>
 * A ticket without a card never reaches this class (SalesHeaderService and ReturnHeaderService test the card first).
 * <p>
 * 3.6.0, step 6, part N2: at a store whose promotions are the head office's, {@link #of} adds to the store's own exact
 * count the other stores' figures the card window kept from the head office (ConventionNetworkCounts; never a call from
 * here): the card window, the price calls, the promo-code check and the save's recount (ConventionSaleLimit) count the
 * whole network alike.
 */
@Service
public class ConventionUsage {

	/** The sold tickets, as the day journal reads them (neither PENDING nor CANCELLED). */
	static final List<TransactionStatus> SOLD = Collections
			.unmodifiableList(Arrays.asList(TransactionStatus.COMPLETED, TransactionStatus.REFUNDED));

	private static final String PROMOTION = "PROMOTION";

	private final SalesHeaderRepository headers;
	private final SalesLineRepository lines;
	private final ReturnHeaderRepository returnHeaders;
	private final ReturnLineRepository returnLines;

	@Autowired
	public ConventionUsage(SalesHeaderRepository headers, SalesLineRepository lines, ReturnHeaderRepository returnHeaders,
			ReturnLineRepository returnLines) {
		this.headers = headers;
		this.lines = lines;
		this.returnHeaders = returnHeaders;
		this.returnLines = returnLines;
	}

	/** A card's counts at a moment. */
	public static final class Usage {

		public final long usesToday;
		public final long usesThisMonth;
		/** TTC, the returns given back to their original month, rounded to the millime. */
		public final double amountThisMonth;

		/** N2: the other stores' figures kept from the head office, included above; null when none is kept. */
		public final ConventionNetworkCounts.Kept network;

		Usage(long usesToday, long usesThisMonth, double amountThisMonth) {
			this(usesToday, usesThisMonth, amountThisMonth, null);
		}

		Usage(long usesToday, long usesThisMonth, double amountThisMonth, ConventionNetworkCounts.Kept network) {
			this.usesToday = usesToday;
			this.usesThisMonth = usesThisMonth;
			this.amountThisMonth = amountThisMonth;
			this.network = network;
		}

		/**
		 * N2: this store's own exact count plus the other stores' kept figures (none: the own count as it is). The
		 * amounts added exactly (Quantities.roundExactSum), as the head office adds its copies.
		 */
		static Usage withNetwork(Usage own, ConventionNetworkCounts.Kept network) {
			if (network == null) {
				return own;
			}
			return new Usage(own.usesToday + network.usesToday, own.usesThisMonth + network.usesThisMonth,
					Quantities.roundExactSum(Arrays.asList(own.amountThisMonth, network.amountThisMonth),
							Collections.emptyList()),
					network);
		}

		@Override
		public String toString() {
			return "uses today " + usesToday + ", this month " + usesThisMonth + ", amount this month " + amountThisMonth
					+ (network == null ? "" : " (with the other stores: " + network + ")");
		}
	}

	/**
	 * 3.6.0, conventions N2: the other stores' figures kept from the head office (a store whose promotions are the
	 * head office's: the bean exists); absent elsewhere and in the tests by hand (the own count alone, as before).
	 */
	@Autowired(required = false)
	private ConventionNetworkCounts network;

	/** The tests: the kept figures to add. */
	void setNetwork(ConventionNetworkCounts network) {
		this.network = network;
	}

	// ─── The counts (read only) ──────────────────────────────────────

	/** The ids per lines query: far under SQL Server's 2,100 parameters (a card's month is a few dozen tickets). */
	static final int IDS_PER_QUERY = 1000;

	/**
	 * The card's uses of now's calendar day and month, and its amount of the month less what the returns took back of
	 * it. One query for the card's tickets of the month with a benefit (the filtered index alone: the uses are counted
	 * from its rows), then, when there is one, one for their counted lines by their ids (with their returned
	 * quantities). Two at most, one for a card without a ticket this month; never a scan of the lines.
	 */
	public Usage of(Long cardId, LocalDateTime now) {
		LocalDate day = now.toLocalDate();
		LocalDateTime from = day.withDayOfMonth(1).atStartOfDay();
		LocalDateTime to = from.plusMonths(1);
		LocalDateTime dayStart = day.atStartOfDay();
		LocalDateTime dayEnd = dayStart.plusDays(1);
		long usesToday = 0;
		long usesThisMonth = 0;
		List<Long> ids = new ArrayList<>();
		for (Object[] ticket : headers.conventionTickets(cardId, SOLD, from, to)) {
			ids.add(((Number) ticket[0]).longValue());
			if (Boolean.TRUE.equals(ticket[1])) {
				usesThisMonth++;
				LocalDateTime completed = (LocalDateTime) ticket[2];
				if (!completed.isBefore(dayStart) && completed.isBefore(dayEnd)) {
					usesToday++;
				}
			}
		}
		double amount = 0.0;
		for (int i = 0; i < ids.size(); i += IDS_PER_QUERY) {
			for (Object[] line : lines.conventionLines(ids.subList(i, Math.min(ids.size(), i + IDS_PER_QUERY)),
					TransactionStatus.COMPLETED)) {
				amount += kept(((Number) line[0]).doubleValue(), decimal(line[1]), decimal(line[2]));
			}
		}
		Usage own = new Usage(usesToday, usesThisMonth, Quantities.roundAmount(amount));
		// N2: plus the other stores' figures kept by the card window's question (never a call from here)
		return network == null ? own : Usage.withNetwork(own, network.kept(cardId, day));
	}

	/**
	 * Limits L2: the card against its convention's configured limits at now (the counts of {@link #of}); null, and no
	 * query, without a limit. Reached, in this order: the uses of the day, of the month, nothing left of the amount
	 * (the code set: the ticket is priced public); otherwise no code, the remaining amount for the cart pass's cap.
	 */
	public ConventionLimitDTO limitOf(Long cardId, ConventionResolver.Limits limits, LocalDateTime now) {
		if (limits == null || cardId == null) {
			return null;
		}
		Usage usage = of(cardId, now);
		ConventionLimitDTO limit = new ConventionLimitDTO();
		limit.setMaxUsesPerDay(limits.maxUsesPerDay);
		limit.setMaxUsesPerMonth(limits.maxUsesPerMonth);
		limit.setMaxAmountPerMonth(limits.maxAmountPerMonth);
		limit.setUsesToday(usage.usesToday);
		limit.setUsesThisMonth(usage.usesThisMonth);
		limit.setAmountThisMonth(usage.amountThisMonth);
		limit.setNetwork(network(usage.network));
		if (limits.maxAmountPerMonth != null) {
			limit.setRemaining(Math.max(0.0, Quantities.roundAmount(limits.maxAmountPerMonth - usage.amountThisMonth)));
		}
		if (limits.maxUsesPerDay != null && usage.usesToday >= limits.maxUsesPerDay) {
			limit.setCode(ConventionLimitDTO.USES_PER_DAY_REACHED);
		} else if (limits.maxUsesPerMonth != null && usage.usesThisMonth >= limits.maxUsesPerMonth) {
			limit.setCode(ConventionLimitDTO.USES_PER_MONTH_REACHED);
		} else if (limit.getRemaining() != null && limit.getRemaining() <= 0.0) {
			limit.setCode(ConventionLimitDTO.AMOUNT_PER_MONTH_REACHED);
		} else if (network != null && network.unreachable(cardId, now.toLocalDate())) {
			// S1: the "online only" switch on and no current answer of the head office: public prices, the sale goes on
			limit.setCode(ConventionLimitDTO.HEAD_OFFICE_UNREACHABLE);
		}
		return limit;
	}

	/** N2: the kept part of the counts, said in the limit; null without one. */
	static ConventionNetworkDTO network(ConventionNetworkCounts.Kept kept) {
		if (kept == null) {
			return null;
		}
		ConventionNetworkDTO dto = new ConventionNetworkDTO();
		dto.setAnswered(kept.answered);
		dto.setNote(kept.note());
		dto.setLastAnswerAt(kept.lastAnswerAt == null ? null
				: kept.lastAnswerAt.truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString());
		dto.setNotFound(kept.notFound);
		dto.setOtherStoresUsesToday(kept.usesToday);
		dto.setOtherStoresUsesThisMonth(kept.usesThisMonth);
		dto.setOtherStoresAmountThisMonth(kept.amountThisMonth);
		dto.setCardStatus(kept.cardStatus);
		dto.setConventionStatus(kept.conventionStatus);
		return dto;
	}

	/** What a line still counts once its returns took their quantity back (all of it: 0). */
	static double kept(double amount, BigDecimal sold, BigDecimal returned) {
		if (returned.signum() <= 0 || sold == null || sold.signum() <= 0) {
			return amount;
		}
		if (returned.compareTo(sold) >= 0) {
			return 0.0;
		}
		return amount * sold.subtract(returned).doubleValue() / sold.doubleValue();
	}

	private static BigDecimal decimal(Object value) {
		return value == null ? BigDecimal.ZERO : new BigDecimal(value.toString());
	}

	// ─── At the save ─────────────────────────────────────────────────

	/**
	 * A completed ticket with a card (convention_card_id): each counted line's amount, then the ticket's use. Returns
	 * the lines whose amount was set (the caller saves them; the header is saved by the save after). The only query: a
	 * table's ticket (a part paid apart, or what is left of the table) with a benefit asks whether another part of the
	 * table holds the use already.
	 */
	public List<SalesLine> stamp(SalesHeader ticket, List<SalesLine> ticketLines) {
		if (ticket.getConventionCardId() == null) {
			return Collections.emptyList();
		}
		boolean reservedTicketDiscount = reservedTicketDiscount(ticket);
		List<SalesLine> counted = new ArrayList<>();
		for (SalesLine line : ticketLines) {
			if (!ReturnHeaderService.isTaxStamp(line.getItem()) && ttc(line) > 0
					&& (reservedTicketDiscount || line.getConventionId() != null)) {
				counted.add(line);
			}
		}
		if (counted.isEmpty()) {
			ticket.setConventionUse(null); // a card, no benefit: not a use
			return Collections.emptyList();
		}
		double factor = ticketFactor(ticket, goods(ticketLines));
		for (SalesLine line : counted) {
			if (line.getConventionAmount() == null) { // L3: an amount the till sent (checked by ConventionSaleLimit) kept
				line.setConventionAmount(Quantities.roundAmount(ttc(line) * factor));
			}
		}
		boolean taken = useTakenBySplit(ticket); // asked before the ticket says it holds the use (a flush could see it)
		ticket.setConventionUse(!taken);
		return counted;
	}

	/** The ticket discount is a promotion reserved to a convention (the sale check has matched it with the card). */
	static boolean reservedTicketDiscount(SalesHeader ticket) {
		return PROMOTION.equals(ticket.getDiscountSource()) && ticket.getPromotion() != null
				&& ticket.getPromotion().getConventionId() != null && (positive(ticket.getDiscountAmount())
						|| positive(ticket.getDiscountPercentage()));
	}

	/**
	 * What the ticket discount leaves of each goods dinar: its percentage when stored (the returns' own rule), else its
	 * amount over the goods; 1 without a ticket discount. The loyalty points are a payment: not in it.
	 */
	static double ticketFactor(SalesHeader ticket, double goods) {
		return ticketFactor(ticket.getDiscountPercentage(), ticket.getDiscountAmount(), goods);
	}

	/** L3: the same from a request's ticket discount (its percentage, its amount) and its goods. */
	static double ticketFactor(Double discountPercentage, Double discountAmount, double goods) {
		if (positive(discountPercentage)) {
			return Math.max(0.0, 1.0 - discountPercentage / 100.0);
		}
		if (positive(discountAmount) && goods > 0) {
			return Math.max(0.0, goods - discountAmount) / goods;
		}
		return 1.0;
	}

	/** The goods TTC of the ticket, the fiscal stamp left out. */
	static double goods(List<SalesLine> ticketLines) {
		double goods = 0.0;
		for (SalesLine line : ticketLines) {
			if (!ReturnHeaderService.isTaxStamp(line.getItem())) {
				goods += ttc(line);
			}
		}
		return goods;
	}

	private static double ttc(SalesLine line) {
		return line.getLineTotalIncludingVat() != null ? line.getLineTotalIncludingVat() : 0.0;
	}

	private static boolean positive(Double value) {
		return value != null && value > 0;
	}

	/**
	 * S1, decision 4: the parts of one split table count as one use. A part paid apart (notes "Split from <the table's
	 * number>") or what is left of a table (a table ticket): another part of the same table already holding the use.
	 * Any other ticket: no query. L3 asks it of the held table ticket before a part or its rest is written.
	 */
	public boolean useTakenBySplit(SalesHeader ticket) {
		String key = splitKey(ticket);
		if (key == null) {
			return false;
		}
		return headers.existsByCashierSessionAndNotesAndConventionUse(ticket.getCashierSession(),
				SalesHeaderService.SPLIT_FROM + key, Boolean.TRUE);
	}

	/** The split table's number of a part or of a table's ticket; null for any other ticket. */
	private static String splitKey(SalesHeader ticket) {
		String notes = ticket.getNotes();
		if (notes != null && notes.startsWith(SalesHeaderService.SPLIT_FROM)) {
			return notes.substring(SalesHeaderService.SPLIT_FROM.length());
		}
		return ticket.getTableNumber() != null ? ticket.getSalesNumber() : null;
	}

	// ─── At a return (option B) ──────────────────────────────────────

	/**
	 * Option B (Zein, 2026-11-29; replaces decision 12's "never"): the return that closes a ticket's last counted line
	 * (every line with a convention amount returned in full) gives its use back: convention_use false, one UPDATE. A
	 * partial return gives nothing back. A split table's use comes back only once every part of it with a benefit is
	 * returned in full (one use per split table). {@code returned}: a line's quantity returned, this return included.
	 * Only called for a ticket with a benefit (convention_use not null).
	 */
	public void returned(SalesHeader ticket, List<SalesLine> ticketLines, Function<Long, BigDecimal> returned) {
		if (ticket.getConventionUse() == null || !allReturned(ticketLines, returned)) {
			return;
		}
		SalesHeader holder = Boolean.TRUE.equals(ticket.getConventionUse()) ? ticket : null;
		for (SalesHeader other : splitFamily(ticket)) {
			if (other.getConventionUse() == null) {
				continue;
			}
			ReturnHeaderService.Returned its = ReturnHeaderService.Returned
					.of(returnHeaders.findAllByOriginalSalesHeader(other), returnLines);
			if (!allReturned(lines.findBySalesHeader(other), its::quantity)) {
				return; // another part of the table still holds a counted line: the table's use stays
			}
			if (Boolean.TRUE.equals(other.getConventionUse())) {
				holder = other;
			}
		}
		if (holder != null) {
			holder.setConventionUse(Boolean.FALSE);
			headers.save(holder);
		}
	}

	/** Every counted line (a convention amount) returned in full. */
	static boolean allReturned(List<SalesLine> ticketLines, Function<Long, BigDecimal> returned) {
		boolean any = false;
		for (SalesLine line : ticketLines) {
			if (line.getConventionAmount() == null) {
				continue;
			}
			any = true;
			BigDecimal back = returned.apply(line.getId());
			if (back == null || line.getQuantity() == null || back.compareTo(line.getQuantity()) < 0) {
				return false;
			}
		}
		return any;
	}

	/** The other completed tickets of the ticket's split table (its parts, and what was left of it); none otherwise. */
	private List<SalesHeader> splitFamily(SalesHeader ticket) {
		String key = splitKey(ticket);
		if (key == null) {
			return Collections.emptyList();
		}
		List<SalesHeader> family = new ArrayList<>(headers.findByCashierSessionAndStatusAndNotes(
				ticket.getCashierSession(), TransactionStatus.COMPLETED, SalesHeaderService.SPLIT_FROM + key));
		if (!key.equals(ticket.getSalesNumber())) { // a part: the table's own ticket, when it was paid
			headers.findBySalesNumber(key).filter(rest -> rest.getStatus() == TransactionStatus.COMPLETED)
					.ifPresent(family::add);
		}
		family.removeIf(other -> Objects.equals(other.getId(), ticket.getId()));
		return family;
	}
}
