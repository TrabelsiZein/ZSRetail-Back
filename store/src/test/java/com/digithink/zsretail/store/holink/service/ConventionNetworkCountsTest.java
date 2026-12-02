package com.digithink.zsretail.store.holink.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collections;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.ConventionUsageAnswerDTO;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.dto.HeadOfficeCallResult;
import com.digithink.zsretail.store.holink.dto.LiveAnswer;
import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;
import com.digithink.zsretail.store.service.ConventionResolver;

/**
 * 3.6.0, conventions step 6, part N2: what the store keeps of the head office's answers on a card's use in the other
 * stores (ConventionNetworkCounts): the question on the store's day, only for a convention with a limit and while the
 * link is ONLINE; the 30 s reuse (an answer or a failure); a day's last received figures and statuses kept, marked,
 * when a question gets no answer; nothing received that day: own count only; a new day starts empty; "not found" an
 * answer without figures; the stricter status. The head office client is a mock: no call leaves the test.
 */
class ConventionNetworkCountsTest {

	private static final long CARD = 7L;
	private static final String CODE = "D2-SANTE";
	private static final String NUMBER = "D2-SANTE-00011";
	private static final LocalDateTime T0 = LocalDateTime.of(2026, 12, 2, 10, 0, 0);
	private static final ConventionResolver.Limits LIMITS = new ConventionResolver.Limits(2, null, 300.0);

	private final HeadOfficeClient client = mock(HeadOfficeClient.class);
	private final HeadOfficeLinkStatus link = new HeadOfficeLinkStatus();
	private ConventionNetworkCounts counts;

	private static <T> ObjectProvider<T> provider(Class<T> type, T bean) {
		StaticListableBeanFactory beans = new StaticListableBeanFactory(
				bean == null ? Collections.emptyMap() : Collections.singletonMap("bean", bean));
		return beans.getBeanProvider(type);
	}

	@BeforeEach
	void setUp() {
		online();
		counts = new ConventionNetworkCounts(provider(HeadOfficeClient.class, client),
				provider(HeadOfficeLinkStatus.class, link));
	}

	private void online() {
		link.record(HeadOfficeCallResult.online("2026-12-02T10:00:00+01:00"), T0);
	}

	private void offline() {
		link.record(HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "head office unreachable"), T0);
	}

	static ConventionUsageAnswerDTO found(long today, long month, double amount, String cardStatus,
			String conventionStatus) {
		ConventionUsageAnswerDTO a = new ConventionUsageAnswerDTO();
		a.setFound(true);
		a.setConventionCode(CODE);
		a.setCardNumber(NUMBER);
		a.setUsesToday(today);
		a.setUsesThisMonth(month);
		a.setAmountThisMonth(amount);
		a.setCardStatus(cardStatus);
		a.setConventionStatus(conventionStatus);
		return a;
	}

	private void answers(ConventionUsageAnswerDTO answer) {
		when(client.conventionUsage(anyString(), anyString(), any())).thenReturn(LiveAnswer.ok(answer));
	}

	private void timesOut() {
		when(client.conventionUsage(anyString(), anyString(), any())).thenReturn(LiveAnswer.notAnswered(
				HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "head office unreachable (Read timed out)")));
	}

	private ConventionNetworkCounts.Kept ask(LocalDateTime at) {
		return counts.ask(CARD, CODE, NUMBER, LIMITS, at);
	}

	@Test
	@DisplayName("An answer: asked once on the store's day, the other stores' figures and statuses kept, answered")
	void answerKept() {
		answers(found(1, 3, 95.2, "ACTIVE", "ACTIVE"));
		ConventionNetworkCounts.Kept k = ask(T0);
		verify(client).conventionUsage(CODE, NUMBER, LocalDate.of(2026, 12, 2));
		assertTrue(k.answered);
		assertNull(k.note());
		assertEquals(1, k.usesToday);
		assertEquals(3, k.usesThisMonth);
		assertEquals(95.2, k.amountThisMonth);
		assertEquals(T0, k.lastAnswerAt);
		assertNull(k.stricterRefusal());
		assertSame(k, counts.kept(CARD, T0.toLocalDate()));
	}

	@Test
	@DisplayName("30 s reuse: a second window within 30 s asks nothing (the kept figures); at 30 s it asks again")
	void reuse() {
		answers(found(1, 1, 10.0, "ACTIVE", "ACTIVE"));
		ConventionNetworkCounts.Kept first = ask(T0);
		assertSame(first, ask(T0.plusSeconds(29)));
		verify(client, times(1)).conventionUsage(anyString(), anyString(), any());
		answers(found(2, 2, 20.0, "ACTIVE", "ACTIVE"));
		ConventionNetworkCounts.Kept later = ask(T0.plusSeconds(30));
		verify(client, times(2)).conventionUsage(anyString(), anyString(), any());
		assertEquals(2, later.usesToday);
	}

	@Test
	@DisplayName("No answer, nothing received that day: own count only (zero figures, no status), the mark says so")
	void failureNothingReceived() {
		timesOut();
		ConventionNetworkCounts.Kept k = ask(T0);
		assertFalse(k.answered);
		assertFalse(k.received());
		assertEquals(0, k.usesToday);
		assertEquals(0, k.usesThisMonth);
		assertEquals(0.0, k.amountThisMonth);
		assertNull(k.cardStatus);
		assertEquals(ConventionNetworkCounts.NOT_ANSWERED_TODAY, k.note());
	}

	@Test
	@DisplayName("No answer after an answer the same day: the day's last figures and statuses kept, the mark set with"
			+ " the last answer's time")
	void failureAfterAnswer() {
		answers(found(2, 4, 250.5, "ACTIVE", "ACTIVE"));
		ask(T0);
		timesOut();
		ConventionNetworkCounts.Kept k = ask(T0.plusMinutes(5));
		assertFalse(k.answered);
		assertEquals(2, k.usesToday);
		assertEquals(4, k.usesThisMonth);
		assertEquals(250.5, k.amountThisMonth);
		assertEquals("ACTIVE", k.cardStatus);
		assertEquals("not answered now, last answer at 10:00:00", k.note());
		assertEquals(T0.plusMinutes(5), k.askedAt);
	}

	@Test
	@DisplayName("A failure is kept 30 s too: a card waits for the timeouts at most once every 30 s")
	void failureReused() {
		timesOut();
		ask(T0);
		ask(T0.plusSeconds(10));
		ask(T0.plusSeconds(29));
		verify(client, times(1)).conventionUsage(anyString(), anyString(), any());
		ask(T0.plusSeconds(31));
		verify(client, times(2)).conventionUsage(anyString(), anyString(), any());
	}

	@Test
	@DisplayName("The link not ONLINE: no question; the day's last figures kept and marked (none: own count only)")
	void notOnline() {
		answers(found(1, 1, 50.0, "ACTIVE", "ACTIVE"));
		ask(T0);
		offline();
		ConventionNetworkCounts.Kept k = ask(T0.plusMinutes(1));
		verify(client, times(1)).conventionUsage(anyString(), anyString(), any());
		assertFalse(k.answered);
		assertEquals(1, k.usesToday);
		assertEquals("not answered now, last answer at 10:00:00", k.note());

		ConventionNetworkCounts.Kept other = counts.ask(8L, CODE, "D2-SANTE-00012", LIMITS, T0.plusMinutes(1));
		assertEquals(0, other.usesToday);
		assertEquals(ConventionNetworkCounts.NOT_ANSWERED_TODAY, other.note());
		verify(client, never()).conventionUsage(CODE, "D2-SANTE-00012", T0.toLocalDate());
	}

	@Test
	@DisplayName("Back ONLINE after a not-ONLINE window: the next window asks (no question was made meanwhile)")
	void backOnline() {
		offline();
		ask(T0);
		online();
		answers(found(1, 1, 5.0, "ACTIVE", "ACTIVE"));
		ConventionNetworkCounts.Kept k = ask(T0.plusSeconds(5));
		verify(client, times(1)).conventionUsage(anyString(), anyString(), any());
		assertTrue(k.answered);
	}

	@Test
	@DisplayName("A new day starts empty: yesterday's figures are not today's, and the next window asks again")
	void newDay() {
		answers(found(2, 9, 280.0, "ACTIVE", "ACTIVE"));
		ask(T0.withHour(23).withMinute(59).withSecond(50));
		LocalDate tomorrow = T0.toLocalDate().plusDays(1);
		assertNull(counts.kept(CARD, tomorrow));
		timesOut();
		ConventionNetworkCounts.Kept k = ask(tomorrow.atStartOfDay().plusSeconds(5)); // within 30 s of the last, a new day
		verify(client, times(2)).conventionUsage(anyString(), anyString(), any());
		verify(client).conventionUsage(CODE, NUMBER, tomorrow);
		assertEquals(0, k.usesThisMonth);
		assertEquals(ConventionNetworkCounts.NOT_ANSWERED_TODAY, k.note());
		assertNull(counts.kept(CARD, T0.toLocalDate())); // yesterday's entry dropped
	}

	@Test
	@DisplayName("Not found at the head office: an answer without figures (own count only), its statuses kept")
	void notFound() {
		answers(found(3, 3, 90.0, "ACTIVE", "ACTIVE"));
		ask(T0);
		ConventionUsageAnswerDTO none = new ConventionUsageAnswerDTO();
		none.setFound(false);
		none.setNotFound(ConventionUsageAnswerDTO.NO_CARD);
		none.setConventionStatus("ACTIVE");
		answers(none);
		ConventionNetworkCounts.Kept k = ask(T0.plusMinutes(1));
		assertTrue(k.answered);
		assertEquals("CARD", k.notFound);
		assertEquals(0, k.usesToday);
		assertEquals(0.0, k.amountThisMonth);
		assertNull(k.stricterRefusal());
	}

	@Test
	@DisplayName("A refusal of the question (400) or a client that throws: not answered, never thrown")
	void refusedOrThrown() {
		when(client.conventionUsage(anyString(), anyString(), any())).thenReturn(LiveAnswer.refused(400, "bad day"));
		ConventionNetworkCounts.Kept k = ask(T0);
		assertFalse(k.answered);
		assertTrue(k.why.contains("400"));
		when(client.conventionUsage(anyString(), anyString(), any())).thenThrow(new IllegalStateException("boom"));
		ConventionNetworkCounts.Kept t = ask(T0.plusMinutes(1));
		assertFalse(t.answered);
	}

	@Test
	@DisplayName("A convention without a limit, or no card id: no question, nothing kept")
	void noLimit() {
		answers(found(1, 1, 1.0, "ACTIVE", "ACTIVE"));
		assertNull(counts.ask(CARD, CODE, NUMBER, null, T0));
		assertNull(counts.ask(null, CODE, NUMBER, LIMITS, T0));
		verify(client, never()).conventionUsage(anyString(), anyString(), any());
		assertNull(counts.kept(CARD, T0.toLocalDate()));
	}

	@Test
	@DisplayName("The stricter status: blocked card, suspended convention; kept through a reuse and a failure; a new"
			+ " answer replaces it")
	void stricterStatus() {
		answers(found(0, 0, 0.0, "BLOCKED", "ACTIVE"));
		assertEquals(ConventionResolver.CARD_BLOCKED, ask(T0).stricterRefusal());
		assertEquals(ConventionResolver.CARD_BLOCKED, ask(T0.plusSeconds(10)).stricterRefusal()); // reused
		timesOut();
		ConventionNetworkCounts.Kept failed = ask(T0.plusMinutes(1));
		assertFalse(failed.answered);
		assertEquals(ConventionResolver.CARD_BLOCKED, failed.stricterRefusal()); // not answered: the last answer's
		answers(found(0, 0, 0.0, "ACTIVE", "SUSPENDED"));
		assertEquals(ConventionResolver.CONVENTION_SUSPENDED, ask(T0.plusMinutes(2)).stricterRefusal());
		answers(found(0, 0, 0.0, "ACTIVE", "ACTIVE"));
		assertNull(ask(T0.plusMinutes(3)).stricterRefusal()); // a new answer replaces it
	}

	@Test
	@DisplayName("Only a store whose promotions are the head office's has the bean (store B: none, asks nothing)")
	void onlyHeadOfficePromotions() {
		ConditionalOnInstallation condition = ConventionNetworkCounts.class.getAnnotation(ConditionalOnInstallation.class);
		assertNotNull(condition);
		assertEquals(Installation.PROMOTIONS_FROM_HEAD_OFFICE, condition.value());
	}
}
