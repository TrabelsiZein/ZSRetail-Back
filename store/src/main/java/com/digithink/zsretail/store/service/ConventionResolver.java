package com.digithink.zsretail.store.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.convention.ConventionNumbers;
import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.enumeration.ConventionState;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.store.dto.ConventionPriceInfoDTO;
import com.digithink.zsretail.store.dto.ConventionRefusalDTO;

/**
 * 3.6.0, conventions step 2, part B2: what a price call carries (today the card number; step 3 a convention picked and
 * a member's number, for the NO_CARD conventions) turned into a resolved convention, or a refusal. The engine
 * (PromotionCalculationService) depends only on what this gives, never on the card itself.
 * <ul>
 * <li>The module off ({@code convention.enabled}): nothing, no query: the ticket is priced as before.</li>
 * <li>A card: one query (the card and its convention, on uk_convention_card_number), no cache. Unknown: CARD_UNKNOWN;
 * blocked: CARD_BLOCKED; its convention not in force today (Convention.stateOn, the server's date, the rule of the
 * Conventions list): CONVENTION_SUSPENDED, CONVENTION_NOT_STARTED, CONVENTION_EXPIRED. A refusal is never an error:
 * the ticket is priced without it, the refusal said in the answer.</li>
 * </ul>
 */
@Service
public class ConventionResolver {

	public static final String CARD_UNKNOWN = "CARD_UNKNOWN";
	public static final String CARD_BLOCKED = "CARD_BLOCKED";
	public static final String CONVENTION_SUSPENDED = "CONVENTION_SUSPENDED";
	public static final String CONVENTION_NOT_STARTED = "CONVENTION_NOT_STARTED";
	public static final String CONVENTION_EXPIRED = "CONVENTION_EXPIRED";

	private final ConventionCardRepository cards;
	private final ConventionRepository conventions;
	private final BooleanSupplier enabled;
	private final Supplier<LocalDate> today;

	@Autowired
	public ConventionResolver(ConventionCardRepository cards, ConventionRepository conventions,
			ApplicationModeService mode) {
		this(cards, conventions, mode::isConventionEnabled, LocalDate::now);
	}

	/** With given collaborators: the tests. */
	public ConventionResolver(ConventionCardRepository cards, ConventionRepository conventions, BooleanSupplier enabled,
			Supplier<LocalDate> today) {
		this.cards = cards;
		this.conventions = conventions;
		this.enabled = enabled;
		this.today = today;
	}

	/** The module's switch, read at each call. */
	public boolean enabled() {
		return enabled.getAsBoolean();
	}

	/** A price call's card: nothing (no card, the module off), the convention, or a refusal. */
	public Resolution resolveCard(String cardNumber) {
		if (!enabled()) {
			return Resolution.NONE;
		}
		return lookupCard(cardNumber);
	}

	/**
	 * B3: the card itself, whatever the module's switch (the caller decides when it applies): trimmed and upper-cased,
	 * nothing for a blank number, else one query (the card and its convention) and the same answer as resolveCard. The
	 * price calls and the sale check (ConventionSaleCheck) read a card through here only, so they never disagree.
	 */
	public Resolution lookupCard(String cardNumber) {
		String number = ConventionNumbers.normalise(cardNumber);
		if (number == null) {
			return Resolution.NONE;
		}
		Optional<ConventionCard> found = cards.findWithConventionByCardNumber(number);
		if (!found.isPresent()) {
			return Resolution.refused(new ConventionRefusalDTO(CARD_UNKNOWN, number, null, null, null, null));
		}
		return judge(found.get(), number);
	}

	/** B3, a held ticket's stored card (split payment): the card by its id, judged as lookupCard does. */
	public Resolution lookupCardById(Long cardId) {
		if (cardId == null) {
			return Resolution.NONE;
		}
		Optional<ConventionCard> found = cards.findById(cardId);
		if (!found.isPresent()) {
			return Resolution.refused(new ConventionRefusalDTO(CARD_UNKNOWN, null, null, null, null, null));
		}
		return judge(found.get(), found.get().getCardNumber());
	}

	/**
	 * Step 3, part C1: the cards stored on held tickets (sales_header.convention_card_id), for the till to put back on
	 * recall: card id to {cardNumber, convention id, code, name}, not judged (the till asks /conventions/till-card again).
	 * Nothing, and no query, with the module off (the card is ignored, as by the price calls) or without a card id; else
	 * one query for all of them.
	 */
	public Map<Long, ConventionPriceInfoDTO> heldCards(Collection<Long> cardIds) {
		if (!enabled() || cardIds == null) {
			return Collections.emptyMap();
		}
		Set<Long> ids = cardIds.stream().filter(Objects::nonNull).collect(Collectors.toSet());
		if (ids.isEmpty()) {
			return Collections.emptyMap();
		}
		Map<Long, ConventionPriceInfoDTO> held = new HashMap<>();
		for (ConventionCard card : cards.findWithConventionByIdIn(ids)) {
			Convention c = card.getConvention();
			held.put(card.getId(), new ConventionPriceInfoDTO(card.getCardNumber(), c.getId(), c.getCode(), c.getName()));
		}
		return held;
	}

	/**
	 * C5: the card of a sold ticket (sales_header.convention_card_id) and its convention, for its receipt and the
	 * history: not judged, whatever the switch (the ticket was sold with it); one query; null when it is gone.
	 */
	public ConventionPriceInfoDTO ticketCard(Long cardId) {
		if (cardId == null) {
			return null;
		}
		for (ConventionCard card : cards.findWithConventionByIdIn(Collections.singleton(cardId))) {
			Convention c = card.getConvention();
			return new ConventionPriceInfoDTO(card.getCardNumber(), c.getId(), c.getCode(), c.getName());
		}
		return null;
	}

	/**
	 * Step 5, B5: a sold document's convention on a detail (the tickets history's, C5; a return's, its original ticket's
	 * card): conventionName and conventionCardMasked (never the whole number). Nothing, and no query, without a card;
	 * read whatever the switch, as {@link #ticketCard} (the page hides the line with the module off).
	 */
	public void putTicketConvention(Map<String, Object> answer, Long cardId) {
		ConventionPriceInfoDTO card = ticketCard(cardId);
		if (card != null) {
			answer.put("conventionName", card.getName());
			answer.put("conventionCardMasked", ConventionNumbers.masked(card.getCardNumber()));
		}
	}

	/**
	 * Step 5, B5: the tickets history's "Convention" filter, [{id, code, name}] of the store's conventions (its own or
	 * the head office's copies, any state), by code; none with the module off (the page hides the filter).
	 */
	public List<Map<String, Object>> historyOptions() {
		List<Map<String, Object>> options = new ArrayList<>();
		if (!enabled()) {
			return options;
		}
		for (Convention c : conventions.findAll(Sort.by("code"))) {
			Map<String, Object> option = new LinkedHashMap<>();
			option.put("id", c.getId());
			option.put("code", c.getCode());
			option.put("name", c.getName());
			options.add(option);
		}
		return options;
	}

	/** The card's status, then its convention's state today (the server's date). */
	private Resolution judge(ConventionCard card, String number) {
		Convention convention = card.getConvention();
		if (card.getStatus() == ConventionCardStatus.BLOCKED) {
			return Resolution.refused(refusal(CARD_BLOCKED, number, convention));
		}
		ConventionState state = convention.stateOn(today.get());
		switch (state) {
			case SUSPENDED:
				return Resolution.refused(refusal(CONVENTION_SUSPENDED, number, convention));
			case UPCOMING: {
				ConventionRefusalDTO refusal = refusal(CONVENTION_NOT_STARTED, number, convention);
				refusal.setStartDate(convention.getStartDate());
				return Resolution.refused(refusal);
			}
			case EXPIRED: {
				ConventionRefusalDTO refusal = refusal(CONVENTION_EXPIRED, number, convention);
				refusal.setEndDate(convention.getEndDate());
				return Resolution.refused(refusal);
			}
			default:
				return Resolution.resolved(
						new ConventionPriceInfoDTO(number, convention.getId(), convention.getCode(), convention.getName()),
						card.getId(), Limits.of(convention));
		}
	}

	/**
	 * Limits L2: a convention's configured limits, read from the convention the card's query has loaded (no query
	 * more); null when none is configured (the card then answers exactly as before L2: nothing counted).
	 */
	public static final class Limits {

		public final Integer maxUsesPerDay;
		public final Integer maxUsesPerMonth;
		public final Double maxAmountPerMonth;

		public Limits(Integer maxUsesPerDay, Integer maxUsesPerMonth, Double maxAmountPerMonth) {
			this.maxUsesPerDay = maxUsesPerDay;
			this.maxUsesPerMonth = maxUsesPerMonth;
			this.maxAmountPerMonth = maxAmountPerMonth;
		}

		static Limits of(Convention c) {
			if (c.getMaxUsesPerDay() == null && c.getMaxUsesPerMonth() == null && c.getMaxAmountPerMonth() == null) {
				return null;
			}
			return new Limits(c.getMaxUsesPerDay(), c.getMaxUsesPerMonth(), c.getMaxAmountPerMonth());
		}
	}

	/** A convention's code (a reserved promotion refused without its card: the answer names it); null when unknown. */
	public String codeOf(Long conventionId) {
		return conventionId == null ? null : conventions.findById(conventionId).map(Convention::getCode).orElse(null);
	}

	private static ConventionRefusalDTO refusal(String code, String number, Convention convention) {
		return new ConventionRefusalDTO(code, number, convention.getCode(), convention.getName(), null, null);
	}

	/** Nothing (no card, the module off), a resolved convention, or a refusal: one of the two set at most. */
	public static final class Resolution {

		public static final Resolution NONE = new Resolution(null, null, null, null);

		public final ConventionPriceInfoDTO convention;
		public final ConventionRefusalDTO refusal;
		/** B3: the card's id when resolved (stored on the ticket), null otherwise. */
		public final Long cardId;
		/** Limits L2: its convention's configured limits when resolved; null without any. */
		public final Limits limits;

		private Resolution(ConventionPriceInfoDTO convention, ConventionRefusalDTO refusal, Long cardId, Limits limits) {
			this.convention = convention;
			this.refusal = refusal;
			this.cardId = cardId;
			this.limits = limits;
		}

		static Resolution resolved(ConventionPriceInfoDTO convention, Long cardId, Limits limits) {
			return new Resolution(convention, null, cardId, limits);
		}

		static Resolution refused(ConventionRefusalDTO refusal) {
			return new Resolution(null, refusal, null, null);
		}
	}
}
