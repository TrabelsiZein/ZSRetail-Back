package com.digithink.zsretail.headoffice.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.link.dto.ConventionUsageAnswerDTO;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.HoReturnRepository;
import com.digithink.zsretail.headoffice.repository.HoTicketRepository;
import com.digithink.zsretail.headoffice.repository.StoreRepository;

/**
 * 3.6.0, conventions step 6, part N1 (decision 10; docs/modules/conventions.md, "The network's usage question"): a
 * card's use in the OTHER stores of the network, as the store counts its own (ConventionUsage, limits L1):
 * <ul>
 * <li>read from the ticket and return copies only (U1's columns), nothing stored;</li>
 * <li>only the stores whose reported owner_promotions is HEAD_OFFICE, never the asking store (the store adds its own);</li>
 * <li>the asking store's day: "today" is that calendar day, "this month" its calendar month, of each ticket's completed
 * date (each store's own clock, as the store counts its own);</li>
 * <li>a use: a sold ticket (COMPLETED, REFUNDED) whose convention_use is 1 (a full return set it to 0);</li>
 * <li>the amount: the month's sold tickets' amounts minus their COMPLETED returns' amounts (a return given back to the
 * month of its original sale), added in decimal and rounded once to the millime
 * ({@link Quantities#roundExactSum}), never below 0;</li>
 * <li>the card's and the convention's status at the head office; an unknown convention or card: not found, no
 * figure.</li>
 * </ul>
 * Three queries at most: the convention's card (by its number, the convention fetched), the stores' ids, the tickets on
 * ix_ho_ticket_convention_card, the returns on ix_ho_return_convention_card (none when no other store counts). Read
 * only: it writes nothing, whatever it is asked.
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
public class HoConventionUsageService {

	private final ConventionRepository conventions;
	private final ConventionCardRepository cards;
	private final StoreRepository stores;
	private final HoTicketRepository tickets;
	private final HoReturnRepository returns;

	public HoConventionUsageService(ConventionRepository conventions, ConventionCardRepository cards,
			StoreRepository stores, HoTicketRepository tickets, HoReturnRepository returns) {
		this.conventions = conventions;
		this.cards = cards;
		this.stores = stores;
		this.tickets = tickets;
		this.returns = returns;
	}

	/**
	 * The card's use in the other stores on the asking store's {@code day}. {@code conventionCode} and {@code cardNumber}
	 * required (IllegalArgumentException), trimmed and upper-cased as the head office stores them.
	 */
	@Transactional(readOnly = true)
	public ConventionUsageAnswerDTO usage(Store asking, String conventionCode, String cardNumber, LocalDate day) {
		String code = normalised(conventionCode, "convention");
		String number = normalised(cardNumber, "card");
		if (day == null) {
			throw new IllegalArgumentException("day is required (yyyy-MM-dd, the store's day)");
		}
		ConventionUsageAnswerDTO answer = new ConventionUsageAnswerDTO();
		answer.setConventionCode(code);
		answer.setCardNumber(number);
		answer.setDay(day);

		Optional<ConventionCard> card = cards.findWithConventionByCardNumber(number)
				.filter(found -> code.equals(found.getConvention().getCode()));
		if (!card.isPresent()) {
			Optional<Convention> convention = conventions.findByCode(code);
			answer.setNotFound(convention.isPresent() ? ConventionUsageAnswerDTO.NO_CARD
					: ConventionUsageAnswerDTO.NO_CONVENTION);
			convention.ifPresent(c -> answer.setConventionStatus(c.getStatus().name()));
			return answer;
		}
		answer.setFound(true);
		answer.setCardStatus(card.get().getStatus().name());
		answer.setConventionStatus(card.get().getConvention().getStatus().name());

		List<Long> others = new ArrayList<>(stores.promotionsFromHeadOfficeIds());
		if (asking != null) {
			others.remove(asking.getId());
		}
		long usesToday = 0;
		long usesThisMonth = 0;
		List<Double> sold = new ArrayList<>();
		List<Double> givenBack = new ArrayList<>();
		if (!others.isEmpty()) {
			LocalDateTime from = day.withDayOfMonth(1).atStartOfDay();
			LocalDateTime to = from.plusMonths(1);
			LocalDateTime dayStart = day.atStartOfDay();
			LocalDateTime dayEnd = dayStart.plusDays(1);
			for (Object[] ticket : tickets.conventionTickets(number, code, from, to, others)) {
				if (isUse(ticket[0])) {
					usesThisMonth++;
					LocalDateTime completed = dateTime(ticket[1]);
					if (!completed.isBefore(dayStart) && completed.isBefore(dayEnd)) {
						usesToday++;
					}
				}
				sold.add(amount(ticket[2]));
			}
			for (Number back : returns.conventionReturns(number, code, from, to, others)) {
				givenBack.add(back == null ? null : back.doubleValue());
			}
		}
		answer.setUsesToday(usesToday);
		answer.setUsesThisMonth(usesThisMonth);
		answer.setAmountThisMonth(Math.max(0.0, Quantities.roundExactSum(sold, givenBack)));
		return answer;
	}

	private static String normalised(String value, String name) {
		if (value == null || value.trim().isEmpty()) {
			throw new IllegalArgumentException(name + " is required");
		}
		return value.trim().toUpperCase(Locale.ROOT);
	}

	/** A bit read by the driver: Boolean, or a number. */
	static boolean isUse(Object value) {
		return Boolean.TRUE.equals(value) || value instanceof Number && ((Number) value).intValue() == 1;
	}

	private static Double amount(Object value) {
		return value == null ? null : ((Number) value).doubleValue();
	}

	/** A datetime2 read by a native query: a Timestamp, or already a LocalDateTime. */
	private static LocalDateTime dateTime(Object value) {
		if (value instanceof LocalDateTime) {
			return (LocalDateTime) value;
		}
		return ((java.sql.Timestamp) value).toLocalDateTime();
	}
}
