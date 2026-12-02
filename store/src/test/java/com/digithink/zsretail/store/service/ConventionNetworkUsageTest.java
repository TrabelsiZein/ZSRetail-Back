package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.link.dto.ConventionUsageAnswerDTO;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.ReturnLineRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.store.controller.ConventionTillAPI;
import com.digithink.zsretail.store.dto.ConventionLimitDTO;
import com.digithink.zsretail.store.exception.ConventionSaleRefusal;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.dto.HeadOfficeCallResult;
import com.digithink.zsretail.store.holink.dto.LiveAnswer;
import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;
import com.digithink.zsretail.store.holink.service.ConventionNetworkCounts;
import com.digithink.zsretail.store.holink.service.HeadOfficeLinkStatus;

/**
 * 3.6.0, conventions step 6, part N2: the limits count the whole network. The store's own exact count (ConventionUsage
 * over its repositories, mocked) plus the other stores' figures kept from the head office (ConventionNetworkCounts, the
 * head office client mocked): the sum, each limit reached by the network, the decimal addition, no answer; the card
 * window (GET /conventions/till-card) as the only caller of the head office, the stricter status, a convention without
 * a limit, a store asking nobody; the save's recount (ConventionSaleLimit) on the kept figures, never a call.
 */
class ConventionNetworkUsageTest {

	private static final long CARD_ID = 11L;
	private static final String CODE = "D2-SANTE";
	private static final String NUMBER = "D2-SANTE-00011";

	private final SalesHeaderRepository headers = mock(SalesHeaderRepository.class);
	private final SalesLineRepository lines = mock(SalesLineRepository.class);
	private final HeadOfficeClient client = mock(HeadOfficeClient.class);
	private final HeadOfficeLinkStatus link = new HeadOfficeLinkStatus();
	private final ConventionCardRepository cards = mock(ConventionCardRepository.class);
	private ConventionNetworkCounts counts;
	private ConventionUsage usage;
	private Convention convention;
	private ConventionCard card;
	private LocalDateTime now;

	private static <T> ObjectProvider<T> provider(Class<T> type, T bean) {
		return new StaticListableBeanFactory(Collections.singletonMap("bean", bean)).getBeanProvider(type);
	}

	@BeforeEach
	void setUp() {
		now = LocalDateTime.now();
		link.record(HeadOfficeCallResult.online("2026-12-02T10:00:00+01:00"), now);
		counts = new ConventionNetworkCounts(provider(HeadOfficeClient.class, client),
				provider(HeadOfficeLinkStatus.class, link));
		usage = new ConventionUsage(headers, lines, mock(ReturnHeaderRepository.class), mock(ReturnLineRepository.class));
		usage.setNetwork(counts);
		ownTickets(1, 40.123); // the store's own: one use today, 40.123 this month
		convention = new Convention();
		convention.setId(5L);
		convention.setCode(CODE);
		convention.setName("Santé");
		convention.setStatus(ConventionStatus.ACTIVE);
		card = new ConventionCard();
		card.setId(CARD_ID);
		card.setCardNumber(NUMBER);
		card.setStatus(ConventionCardStatus.ACTIVE);
		card.setConvention(convention);
		when(cards.findWithConventionByCardNumber(NUMBER)).thenReturn(Optional.of(card));
		when(cards.lockById(CARD_ID)).thenReturn(Optional.of(card));
	}

	/** The store's own tickets of today: {@code uses} uses, their counted lines summing to {@code amount}. */
	private void ownTickets(int uses, double amount) {
		List<Object[]> tickets = new ArrayList<>();
		for (int i = 0; i < uses; i++) {
			tickets.add(new Object[] { (long) (100 + i), Boolean.TRUE, LocalDateTime.now() });
		}
		when(headers.conventionTickets(eq(CARD_ID), any(), any(), any())).thenReturn(tickets);
		when(lines.conventionLines(any(), any())).thenReturn(uses == 0 ? Collections.emptyList()
				: Collections.singletonList(new Object[] { amount, BigDecimal.ONE, BigDecimal.ZERO }));
	}

	private static ConventionUsageAnswerDTO answer(long today, long month, double amount, String cardStatus,
			String conventionStatus) {
		ConventionUsageAnswerDTO a = new ConventionUsageAnswerDTO();
		a.setFound(true);
		a.setUsesToday(today);
		a.setUsesThisMonth(month);
		a.setAmountThisMonth(amount);
		a.setCardStatus(cardStatus);
		a.setConventionStatus(conventionStatus);
		return a;
	}

	private void headOfficeAnswers(ConventionUsageAnswerDTO a) {
		when(client.conventionUsage(anyString(), anyString(), any())).thenReturn(LiveAnswer.ok(a));
	}

	private void headOfficeStopped() {
		when(client.conventionUsage(anyString(), anyString(), any())).thenReturn(LiveAnswer.notAnswered(
				HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "head office unreachable (Connection refused)")));
	}

	private void limits(Integer perDay, Integer perMonth, Double amount) {
		convention.setMaxUsesPerDay(perDay);
		convention.setMaxUsesPerMonth(perMonth);
		convention.setMaxAmountPerMonth(amount);
	}

	private ConventionResolver.Limits currentLimits() {
		return new ConventionResolver.Limits(convention.getMaxUsesPerDay(), convention.getMaxUsesPerMonth(),
				convention.getMaxAmountPerMonth());
	}

	private ConventionTillAPI till(ConventionNetworkCounts network) throws Exception {
		ConventionResolver resolver = new ConventionResolver(cards, mock(ConventionRepository.class), () -> true,
				() -> now.toLocalDate());
		ConventionTillAPI api = new ConventionTillAPI(resolver);
		for (String name : new String[] { "usage", "network" }) {
			Field field = ConventionTillAPI.class.getDeclaredField(name);
			field.setAccessible(true);
			field.set(api, "usage".equals(name) ? usage : network);
		}
		return api;
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> body(ConventionTillAPI api) {
		return (Map<String, Object>) api.tillCard(NUMBER).getBody();
	}

	// ─── The sum ─────────────────────────────────────────────────────

	@Test
	@DisplayName("The sum: the store's own exact count plus the other stores' kept figures; nothing kept: own only")
	void sumWithTheOtherStores() {
		ConventionUsage.Usage own = usage.of(CARD_ID, now);
		assertEquals(1, own.usesToday);
		assertEquals(40.123, own.amountThisMonth);
		assertNull(own.network);
		headOfficeAnswers(answer(1, 3, 95.2, "ACTIVE", "ACTIVE"));
		counts.ask(CARD_ID, CODE, NUMBER, new ConventionResolver.Limits(5, null, null), now);
		ConventionUsage.Usage total = usage.of(CARD_ID, now);
		assertEquals(2, total.usesToday);
		assertEquals(4, total.usesThisMonth);
		assertEquals(135.323, total.amountThisMonth);
		assertTrue(total.network.answered);
	}

	@Test
	@DisplayName("The amounts added exactly (Quantities.roundExactSum): own 0.1 + others 0.2 is 0.3 (doubles: not)")
	void decimalSum() {
		ownTickets(1, 0.1);
		headOfficeAnswers(answer(0, 0, 0.2, "ACTIVE", "ACTIVE"));
		counts.ask(CARD_ID, CODE, NUMBER, new ConventionResolver.Limits(5, null, null), now);
		assertFalse(0.1 + 0.2 == 0.3);
		assertEquals(0.3, usage.of(CARD_ID, now).amountThisMonth);
	}

	@Test
	@DisplayName("Uses per day reached by the network: one own + one in another store, max 2")
	void usesPerDayByTheNetwork() {
		limits(2, null, null);
		headOfficeAnswers(answer(1, 1, 30.0, "ACTIVE", "ACTIVE"));
		counts.ask(CARD_ID, CODE, NUMBER, currentLimits(), now);
		ConventionLimitDTO limit = usage.limitOf(CARD_ID, currentLimits(), now);
		assertEquals(ConventionLimitDTO.USES_PER_DAY_REACHED, limit.getCode());
		assertEquals(2L, limit.getUsesToday());
		assertEquals(1L, limit.getNetwork().getOtherStoresUsesToday());
	}

	@Test
	@DisplayName("Uses per month reached by the network: one own + three elsewhere, max 4")
	void usesPerMonthByTheNetwork() {
		limits(null, 4, null);
		headOfficeAnswers(answer(0, 3, 30.0, "ACTIVE", "ACTIVE"));
		counts.ask(CARD_ID, CODE, NUMBER, currentLimits(), now);
		assertEquals(ConventionLimitDTO.USES_PER_MONTH_REACHED, usage.limitOf(CARD_ID, currentLimits(), now).getCode());
	}

	@Test
	@DisplayName("Amount per month by the network: only what is left of the network's month; all used: reached")
	void amountByTheNetwork() {
		limits(null, null, 150.0);
		headOfficeAnswers(answer(0, 1, 95.2, "ACTIVE", "ACTIVE"));
		counts.ask(CARD_ID, CODE, NUMBER, currentLimits(), now);
		ConventionLimitDTO left = usage.limitOf(CARD_ID, currentLimits(), now);
		assertNull(left.getCode());
		assertEquals(14.677, left.getRemaining());
		headOfficeAnswers(answer(0, 1, 109.877, "ACTIVE", "ACTIVE"));
		counts.ask(CARD_ID, CODE, NUMBER, currentLimits(), now.plusSeconds(31));
		ConventionLimitDTO none = usage.limitOf(CARD_ID, currentLimits(), now.plusSeconds(31));
		assertEquals(ConventionLimitDTO.AMOUNT_PER_MONTH_REACHED, none.getCode());
		assertEquals(0.0, none.getRemaining());
	}

	@Test
	@DisplayName("No answer, nothing received today: own count only, said in the limit's network part")
	void noAnswer() {
		limits(2, null, null);
		headOfficeStopped();
		counts.ask(CARD_ID, CODE, NUMBER, currentLimits(), now);
		ConventionLimitDTO limit = usage.limitOf(CARD_ID, currentLimits(), now);
		assertNull(limit.getCode());
		assertEquals(1L, limit.getUsesToday());
		assertEquals(false, limit.getNetwork().getAnswered());
		assertEquals(ConventionNetworkCounts.NOT_ANSWERED_TODAY, limit.getNetwork().getNote());
	}

	// ─── The card window ─────────────────────────────────────────────

	@Test
	@DisplayName("The card window asks, the limit reached by the network: accepted, priced public, the reason said")
	void tillCardLimitByTheNetwork() throws Exception {
		limits(2, null, null);
		headOfficeAnswers(answer(1, 1, 30.0, "ACTIVE", "ACTIVE"));
		Map<String, Object> body = body(till(counts));
		assertEquals(true, body.get("accepted"));
		ConventionLimitDTO limit = (ConventionLimitDTO) body.get("limit");
		assertEquals(ConventionLimitDTO.USES_PER_DAY_REACHED, limit.getCode());
		verify(client, times(1)).conventionUsage(CODE, NUMBER, now.toLocalDate());
	}

	@Test
	@DisplayName("Card at its limit in the network, then the head office stopped: still refused with the limit's reason"
			+ " (the day's last figures kept, marked)")
	void limitKeptWhenTheHeadOfficeStops() throws Exception {
		limits(2, null, null);
		headOfficeAnswers(answer(1, 1, 30.0, "ACTIVE", "ACTIVE"));
		ConventionTillAPI api = till(counts);
		body(api);
		headOfficeStopped();
		counts.ask(CARD_ID, CODE, NUMBER, currentLimits(), LocalDateTime.now().plusSeconds(31)); // past the reuse
		ConventionLimitDTO limit = (ConventionLimitDTO) body(api).get("limit");
		assertEquals(ConventionLimitDTO.USES_PER_DAY_REACHED, limit.getCode());
		assertEquals(false, limit.getNetwork().getAnswered());
		assertTrue(limit.getNetwork().getNote().startsWith(ConventionNetworkCounts.NOT_ANSWERED_SINCE));
	}

	@Test
	@DisplayName("Two windows for one card within 30 s: one question")
	void tillCardReuse() throws Exception {
		limits(2, null, null);
		headOfficeAnswers(answer(0, 0, 0.0, "ACTIVE", "ACTIVE"));
		ConventionTillAPI api = till(counts);
		body(api);
		body(api);
		verify(client, times(1)).conventionUsage(anyString(), anyString(), any());
	}

	@Test
	@DisplayName("The stricter status: blocked at the head office, refused at the till; the store's copy unchanged")
	void stricterCard() throws Exception {
		limits(2, null, null);
		headOfficeAnswers(answer(0, 0, 0.0, "BLOCKED", "ACTIVE"));
		Map<String, Object> body = body(till(counts));
		assertEquals(false, body.get("accepted"));
		assertEquals(ConventionResolver.CARD_BLOCKED, body.get("code"));
		assertEquals(ConventionCardStatus.ACTIVE, card.getStatus());
		verify(cards, never()).save(any());
	}

	@Test
	@DisplayName("The stricter status from the kept answer: suspended there, then the head office stopped: still refused")
	void stricterKept() throws Exception {
		limits(2, null, null);
		headOfficeAnswers(answer(0, 0, 0.0, "ACTIVE", "SUSPENDED"));
		ConventionTillAPI api = till(counts);
		assertEquals(ConventionResolver.CONVENTION_SUSPENDED, body(api).get("code"));
		assertEquals(ConventionResolver.CONVENTION_SUSPENDED, body(api).get("code")); // reused
		headOfficeStopped();
		counts.ask(CARD_ID, CODE, NUMBER, currentLimits(), LocalDateTime.now().plusSeconds(31));
		assertEquals(ConventionResolver.CONVENTION_SUSPENDED, body(api).get("code")); // not answered: kept
		assertEquals(ConventionStatus.ACTIVE, convention.getStatus());
	}

	@Test
	@DisplayName("A convention without a limit: no question, accepted as before (no limit field)")
	void withoutLimit() throws Exception {
		headOfficeAnswers(answer(9, 9, 999.0, "BLOCKED", "SUSPENDED"));
		Map<String, Object> body = body(till(counts));
		assertEquals(true, body.get("accepted"));
		assertFalse(body.containsKey("limit"));
		verify(client, never()).conventionUsage(anyString(), anyString(), any());
	}

	@Test
	@DisplayName("A store that owns its conventions (no ConventionNetworkCounts bean): own count only, no network part")
	void storeOwningItsConventions() throws Exception {
		limits(2, null, null);
		usage.setNetwork(null);
		Map<String, Object> body = body(till(null));
		ConventionLimitDTO limit = (ConventionLimitDTO) body.get("limit");
		assertEquals(1L, limit.getUsesToday());
		assertNull(limit.getNetwork());
		verify(client, never()).conventionUsage(anyString(), anyString(), any());
	}

	@Test
	@DisplayName("The link not ONLINE: no question, own count only")
	void notOnline() throws Exception {
		limits(2, null, null);
		link.record(HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "down"), now);
		ConventionLimitDTO limit = (ConventionLimitDTO) body(till(counts)).get("limit");
		assertEquals(1L, limit.getUsesToday());
		verify(client, never()).conventionUsage(anyString(), anyString(), any());
	}

	// ─── The save ────────────────────────────────────────────────────

	@Test
	@DisplayName("The save's recount uses the kept figures (a uses limit reached by the network refuses), never a call")
	void saveUsesKeptFigures() {
		limits(2, null, null);
		headOfficeAnswers(answer(1, 1, 30.0, "ACTIVE", "ACTIVE"));
		counts.ask(CARD_ID, CODE, NUMBER, currentLimits(), now);
		verify(client, times(1)).conventionUsage(anyString(), anyString(), any());
		ConventionSaleLimit saleLimit = new ConventionSaleLimit(cards, usage, () -> now);
		ConventionSaleCheck.Result result = new ConventionSaleCheck.Result(convention.getId(), CARD_ID, currentLimits(),
				Collections.emptySet(), false);
		List<ConventionSaleLimit.Line> ticket = Arrays.asList(new ConventionSaleLimit.Line(20.0, true, null));
		ConventionSaleRefusal refusal = assertThrows(ConventionSaleRefusal.class,
				() -> saleLimit.check(result, ticket, 1.0, () -> true, null));
		assertEquals(ConventionSaleLimit.USES_PER_DAY, refusal.getCode());
		verify(client, times(1)).conventionUsage(anyString(), anyString(), any()); // the save asked nothing

		// nothing kept (no card window today): the save counts its own tickets only, as before N2
		ConventionUsage alone = new ConventionUsage(headers, lines, mock(ReturnHeaderRepository.class),
				mock(ReturnLineRepository.class));
		assertFalse(new ConventionSaleLimit(cards, alone, () -> now).check(result, ticket, 1.0, () -> true, null));
	}
}
