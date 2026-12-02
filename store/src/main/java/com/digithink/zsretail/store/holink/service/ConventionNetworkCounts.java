package com.digithink.zsretail.store.holink.service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.convention.ConventionNumbers;
import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.link.dto.ConventionUsageAnswerDTO;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.dto.LiveAnswer;
import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;
import com.digithink.zsretail.store.service.ConventionResolver;

import lombok.extern.log4j.Log4j2;

/**
 * 3.6.0, conventions step 6, part N2 (docs/modules/conventions.md, "The network's counts at the store (part N2)"): the
 * limits of a convention count the whole network. When the till's card window sets a card (GET
 * /conventions/till-card, the only caller of {@link #ask}), the store asks the head office for the card's use in the
 * OTHER stores (N1) and keeps the answer; {@code ConventionUsage.of} adds the kept figures to the store's own exact
 * count, for the card window, the price calls, the promo-code check and the save's recount alike. The save never calls
 * the head office.
 * <ul>
 * <li>Only a store whose promotions (and so conventions) are the head office's (this bean's condition); a store owning
 * its own (store B) has no bean and counts its own tickets only, as before.</li>
 * <li>Only a convention with at least one limit, only while the link is ONLINE (the last heartbeat), on the store's
 * day (N1's clock rule).</li>
 * <li>Kept per card for one day: a new day starts empty. No new question for the same card within {@link #REUSE} of
 * the last one, answered or not (a head office down makes a card wait for the timeouts at most once every 30 s).</li>
 * <li>No answer (timeout, error, refusal, the link not ONLINE): the day's last received figures and statuses are kept,
 * marked {@code "not answered now, last answer at HH:mm:ss"}; nothing received that day: the store's own count only.
 * A "not found" answer is an answer: no figure (own count only), its statuses kept.</li>
 * <li>The kept card's and convention's statuses: the stricter wins at the card window ({@link Kept#stricterRefusal()});
 * a new answer replaces them. Nothing here ever writes the store's copy of the card (the pull after the heartbeat
 * does).</li>
 * </ul>
 * Never throws: a failure of the question is a question not answered.
 */
@Component
@ConditionalOnInstallation(Installation.PROMOTIONS_FROM_HEAD_OFFICE)
@Log4j2
public class ConventionNetworkCounts {

	/** No new question for the same card within this time of the last one, answered or not. */
	public static final Duration REUSE = Duration.ofSeconds(30);

	/** The mark of kept figures the last question did not refresh. */
	public static final String NOT_ANSWERED_SINCE = "not answered now, last answer at ";
	public static final String NOT_ANSWERED_TODAY = "not answered now, no answer today";

	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
	private static final int STRIPES = 64;

	private final ObjectProvider<HeadOfficeClient> client;
	private final ObjectProvider<HeadOfficeLinkStatus> link;
	private final Map<Long, Kept> kept = new ConcurrentHashMap<>();
	private final Object[] stripes = new Object[STRIPES];

	/** S1: the saved "online only" switch (the same condition as this bean); absent in the tests by hand: off. */
	@Autowired(required = false)
	private volatile ConventionRequiresOnline requiresOnline;

	public ConventionNetworkCounts(ObjectProvider<HeadOfficeClient> client, ObjectProvider<HeadOfficeLinkStatus> link) {
		this.client = client;
		this.link = link;
		for (int i = 0; i < STRIPES; i++) {
			stripes[i] = new Object();
		}
	}

	/**
	 * The card window: the head office asked for the card's use in the other stores on now's day, unless asked less
	 * than {@link #REUSE} ago (the kept figures then). Null, and no question, for a card without an id or a convention
	 * without a limit. Two tills asking for one card at once: one question, the second waits for it and reuses it.
	 */
	public Kept ask(Long cardId, String conventionCode, String cardNumber, ConventionResolver.Limits limits,
			LocalDateTime now) {
		if (cardId == null || limits == null || now == null) {
			return null;
		}
		LocalDate day = now.toLocalDate();
		synchronized (stripes[Math.floorMod(cardId.hashCode(), STRIPES)]) {
			Kept previous = kept(cardId, day);
			if (previous != null && previous.askedAt != null && !now.isBefore(previous.askedAt)
					&& now.isBefore(previous.askedAt.plus(REUSE))) {
				return previous;
			}
			Kept next;
			HeadOfficeLinkState state = linkState();
			if (state != HeadOfficeLinkState.ONLINE) {
				next = Kept.notAnswered(previous, day, previous == null ? null : previous.askedAt,
						"the link is " + (state == null ? "absent" : state.name()));
			} else {
				next = question(previous, cardId, conventionCode, cardNumber, day, now);
			}
			put(cardId, next);
			return next;
		}
	}

	/**
	 * 3.6.0, part S1, the "online only" switch (decision 11): true when the switch is on and the card has no current
	 * answer of the head office: nothing kept today, or the last question not answered (any mark), or the link not
	 * ONLINE now. A current answer is an answered question, whatever its age in the day (its 30 s reuse included: the
	 * price calls after the card window never ask). Off, or no switch bean: always false (N2's behaviour). Never asks.
	 */
	public boolean unreachable(Long cardId, LocalDate day) {
		ConventionRequiresOnline requires = requiresOnline;
		if (requires == null || !requires.on()) {
			return false;
		}
		Kept k = kept(cardId, day);
		return k == null || !k.answered || linkState() != HeadOfficeLinkState.ONLINE;
	}

	/** The tests: the switch set by hand. */
	void setRequiresOnline(ConventionRequiresOnline requiresOnline) {
		this.requiresOnline = requiresOnline;
	}

	/** The figures kept for the card on this day; null when none (nothing asked that day). Never asks. */
	public Kept kept(Long cardId, LocalDate day) {
		if (cardId == null || day == null) {
			return null;
		}
		Kept k = kept.get(cardId);
		return k != null && day.equals(k.day) ? k : null;
	}

	private Kept question(Kept previous, Long cardId, String conventionCode, String cardNumber, LocalDate day,
			LocalDateTime now) {
		HeadOfficeClient headOffice = client.getIfAvailable();
		if (headOffice == null) {
			return Kept.notAnswered(previous, day, now, "no head office client");
		}
		LiveAnswer<ConventionUsageAnswerDTO> answer;
		try {
			answer = headOffice.conventionUsage(conventionCode, cardNumber, day);
		} catch (RuntimeException e) {
			answer = null;
			log.debug("Conventions: the network's counts not asked ({})", e.toString());
		}
		if (answer == null || !answer.isOk()) {
			String why = answer == null ? "the question failed"
					: answer.isAnswered() ? "refused (" + answer.getStatus() + ")" : answer.getMessage();
			Kept next = Kept.notAnswered(previous, day, now, why);
			log.info("Conventions: the head office did not answer for the card {} ({}); {}",
					ConventionNumbers.masked(cardNumber), why, next.note());
			return next;
		}
		Kept next = Kept.answered(answer.getBody(), day, now);
		log.debug("Conventions: the network's counts of the card {}: {}", ConventionNumbers.masked(cardNumber), next);
		return next;
	}

	private void put(Long cardId, Kept next) {
		kept.put(cardId, next);
		kept.values().removeIf(k -> !k.day.equals(next.day)); // a new day starts empty: yesterday's cards dropped
	}

	private HeadOfficeLinkState linkState() {
		try {
			HeadOfficeLinkStatus status = link.getIfAvailable();
			return status == null ? null : status.get().getState();
		} catch (RuntimeException e) {
			return null;
		}
	}

	/** What the store keeps of the head office's answers for one card on one day. Immutable. */
	public static final class Kept {

		/** The store's day the figures are of. */
		public final LocalDate day;
		/** The store's time of the last question (answered or not); null when none was made that day. */
		public final LocalDateTime askedAt;
		/** The last question was answered (S1, "online only", reads it). */
		public final boolean answered;
		/** The store's time of the last answer received that day; null when none. */
		public final LocalDateTime lastAnswerAt;
		/** The last answer's "not found" (CONVENTION, CARD); null otherwise. */
		public final String notFound;
		/** The other stores' figures of the last answer (0 when none received, or not found). */
		public final long usesToday;
		public final long usesThisMonth;
		public final double amountThisMonth;
		/** The last answer's statuses at the head office; null when none received (or not found). */
		public final String cardStatus;
		public final String conventionStatus;
		/** Why the last question had no answer; null when answered. */
		public final String why;

		Kept(LocalDate day, LocalDateTime askedAt, boolean answered, LocalDateTime lastAnswerAt, String notFound,
				long usesToday, long usesThisMonth, double amountThisMonth, String cardStatus, String conventionStatus,
				String why) {
			this.day = day;
			this.askedAt = askedAt;
			this.answered = answered;
			this.lastAnswerAt = lastAnswerAt;
			this.notFound = notFound;
			this.usesToday = usesToday;
			this.usesThisMonth = usesThisMonth;
			this.amountThisMonth = amountThisMonth;
			this.cardStatus = cardStatus;
			this.conventionStatus = conventionStatus;
			this.why = why;
		}

		static Kept answered(ConventionUsageAnswerDTO a, LocalDate day, LocalDateTime at) {
			boolean found = a.isFound();
			return new Kept(day, at, true, at, found ? null : a.getNotFound() == null ? "?" : a.getNotFound(),
					found ? count(a.getUsesToday()) : 0L, found ? count(a.getUsesThisMonth()) : 0L,
					found ? amount(a.getAmountThisMonth()) : 0.0, a.getCardStatus(), a.getConventionStatus(), null);
		}

		/** No answer: the day's last received figures and statuses kept (none: zero, no status), the mark set. */
		static Kept notAnswered(Kept previous, LocalDate day, LocalDateTime askedAt, String why) {
			if (previous == null || previous.lastAnswerAt == null) {
				return new Kept(day, askedAt, false, null, null, 0L, 0L, 0.0, null, null, why);
			}
			return new Kept(day, askedAt, false, previous.lastAnswerAt, previous.notFound, previous.usesToday,
					previous.usesThisMonth, previous.amountThisMonth, previous.cardStatus, previous.conventionStatus,
					why);
		}

		/** Something was received from the head office that day (an answer, found or not). */
		public boolean received() {
			return lastAnswerAt != null;
		}

		/** Null when the last question was answered; else "not answered now, last answer at HH:mm:ss" (or none today). */
		public String note() {
			if (answered) {
				return null;
			}
			return lastAnswerAt == null ? NOT_ANSWERED_TODAY : NOT_ANSWERED_SINCE + TIME.format(lastAnswerAt);
		}

		/**
		 * The stricter status wins: the card blocked at the head office (CARD_BLOCKED), else its convention suspended
		 * there (CONVENTION_SUSPENDED); null when the kept answer refuses nothing (or none was received).
		 */
		public String stricterRefusal() {
			if (ConventionCardStatus.BLOCKED.name().equals(cardStatus)) {
				return ConventionResolver.CARD_BLOCKED;
			}
			if (ConventionStatus.SUSPENDED.name().equals(conventionStatus)) {
				return ConventionResolver.CONVENTION_SUSPENDED;
			}
			return null;
		}

		private static long count(Long value) {
			return value == null || value < 0 ? 0L : value;
		}

		private static double amount(Double value) {
			return value == null || value.isNaN() || value < 0 ? 0.0 : value;
		}

		@Override
		public String toString() {
			return "day " + day + ", answered " + answered + (lastAnswerAt == null ? "" : ", last answer " + lastAnswerAt)
					+ (notFound == null ? "" : ", not found " + notFound) + ", uses today " + usesToday
					+ ", this month " + usesThisMonth + ", amount this month " + amountThisMonth
					+ (cardStatus == null ? "" : ", card " + cardStatus)
					+ (conventionStatus == null ? "" : ", convention " + conventionStatus)
					+ (why == null ? "" : ", why: " + why);
		}
	}
}
