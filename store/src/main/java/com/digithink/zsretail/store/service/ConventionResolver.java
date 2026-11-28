package com.digithink.zsretail.store.service;

import java.time.LocalDate;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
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
		String number = ConventionNumbers.normalise(cardNumber);
		if (number == null) {
			return Resolution.NONE;
		}
		Optional<ConventionCard> found = cards.findWithConventionByCardNumber(number);
		if (!found.isPresent()) {
			return Resolution.refused(new ConventionRefusalDTO(CARD_UNKNOWN, number, null, null, null, null));
		}
		ConventionCard card = found.get();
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
						new ConventionPriceInfoDTO(number, convention.getId(), convention.getCode(), convention.getName()));
		}
	}

	/** A convention's code (a reserved promo code typed without its card: the answer names it); null when unknown. */
	public String codeOf(Long conventionId) {
		return conventionId == null ? null : conventions.findById(conventionId).map(Convention::getCode).orElse(null);
	}

	private static ConventionRefusalDTO refusal(String code, String number, Convention convention) {
		return new ConventionRefusalDTO(code, number, convention.getCode(), convention.getName(), null, null);
	}

	/** Nothing (no card, the module off), a resolved convention, or a refusal: one of the two set at most. */
	public static final class Resolution {

		public static final Resolution NONE = new Resolution(null, null);

		public final ConventionPriceInfoDTO convention;
		public final ConventionRefusalDTO refusal;

		private Resolution(ConventionPriceInfoDTO convention, ConventionRefusalDTO refusal) {
			this.convention = convention;
			this.refusal = refusal;
		}

		static Resolution resolved(ConventionPriceInfoDTO convention) {
			return new Resolution(convention, null);
		}

		static Resolution refused(ConventionRefusalDTO refusal) {
			return new Resolution(null, refusal);
		}
	}
}
