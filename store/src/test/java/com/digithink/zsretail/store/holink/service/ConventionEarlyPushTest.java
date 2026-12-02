package com.digithink.zsretail.store.holink.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.store.holink.dto.HeadOfficeCallResult;
import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;
import com.digithink.zsretail.store.holink.scheduler.LinkJobScheduler;
import com.digithink.zsretail.store.holink.scheduler.SalesPushJob;

/**
 * 3.6.0, conventions step 6, U2: ConventionEarlyPush asks one early sales push after the commit of a sale counting
 * toward a convention with a limit, and for nothing else; it never throws. The transaction is Spring's synchronization
 * driven by hand (afterCommit, or a rollback's afterCompletion).
 */
class ConventionEarlyPushTest {

	private final ConventionRepository conventions = mock(ConventionRepository.class);
	private final LinkJobScheduler scheduler = mock(LinkJobScheduler.class);
	private final SalesPushJob job = mock(SalesPushJob.class);
	private final HeadOfficeLinkStatus link = new HeadOfficeLinkStatus();
	private ConventionEarlyPush early;

	private static <T> ObjectProvider<T> provider(Class<T> type, T bean) {
		StaticListableBeanFactory beans = new StaticListableBeanFactory(
				bean == null ? Collections.emptyMap() : Collections.singletonMap("bean", bean));
		return beans.getBeanProvider(type);
	}

	@BeforeEach
	void setUp() {
		link.record(HeadOfficeCallResult.online("2026-12-02T10:00:00+01:00"), LocalDateTime.now());
		early = new ConventionEarlyPush(conventions, provider(LinkJobScheduler.class, scheduler),
				provider(SalesPushJob.class, job), provider(HeadOfficeLinkStatus.class, link));
		when(conventions.findById(1L)).thenReturn(Optional.of(convention(2, null, null)));
		when(conventions.findById(2L)).thenReturn(Optional.of(convention(null, null, null)));
		when(conventions.findById(3L)).thenReturn(Optional.of(convention(null, null, 300.0)));
		TransactionSynchronizationManager.initSynchronization();
	}

	@AfterEach
	void tearDown() {
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.clearSynchronization();
		}
	}

	private static Convention convention(Integer perDay, Integer perMonth, Double amount) {
		Convention convention = new Convention();
		convention.setMaxUsesPerDay(perDay);
		convention.setMaxUsesPerMonth(perMonth);
		convention.setMaxAmountPerMonth(amount);
		return convention;
	}

	private static SalesHeader ticket(Long conventionId, Boolean use) {
		SalesHeader ticket = new SalesHeader();
		ticket.setConventionId(conventionId);
		ticket.setConventionCardId(conventionId == null ? null : 10L);
		ticket.setConventionUse(use);
		return ticket;
	}

	/** The transaction commits: Spring calls afterCommit on what was registered. */
	private static void commit() {
		List<TransactionSynchronization> registered = TransactionSynchronizationManager.getSynchronizations();
		TransactionSynchronizationManager.clearSynchronization();
		registered.forEach(TransactionSynchronization::afterCommit);
	}

	private static void rollback() {
		List<TransactionSynchronization> registered = TransactionSynchronizationManager.getSynchronizations();
		TransactionSynchronizationManager.clearSynchronization();
		registered.forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
	}

	@Test
	@DisplayName("A limit (uses per day, or amount per month): nothing inside the transaction, one runSoon after the"
			+ " commit, with the settle delay and its margin")
	void limitedConvention() {
		early.saleCounted(ticket(1L, Boolean.TRUE));
		verify(scheduler, never()).runSoon(any(), any());
		verify(conventions, never()).findById(any());

		commit();
		verify(scheduler, times(1)).runSoon(job, ConventionEarlyPush.DELAY);
		assertEquals(SalesCopyFinder.SETTLE_DELAY.plusSeconds(5), ConventionEarlyPush.DELAY);

		TransactionSynchronizationManager.initSynchronization();
		early.saleCounted(ticket(3L, Boolean.FALSE)); // a benefit that is not a use (a split part) counts its amount
		commit();
		verify(scheduler, times(2)).runSoon(job, ConventionEarlyPush.DELAY);
	}

	@Test
	@DisplayName("A convention without a limit: no early run (the read after the commit only)")
	void noLimit() {
		early.saleCounted(ticket(2L, Boolean.TRUE));
		commit();
		verify(scheduler, never()).runSoon(any(), any());
	}

	@Test
	@DisplayName("No card, or a card without a benefit (convention_use null): nothing registered, no query")
	void noCardNoBenefit() {
		early.saleCounted(ticket(null, null));
		early.saleCounted(ticket(1L, null));
		early.saleCounted(null);
		assertTrue(TransactionSynchronizationManager.getSynchronizations().isEmpty());
		commit();
		verify(conventions, never()).findById(any());
		verify(scheduler, never()).runSoon(any(), any());
	}

	@Test
	@DisplayName("The sale rolled back: nothing asked")
	void rolledBack() {
		early.saleCounted(ticket(1L, Boolean.TRUE));
		rollback();
		verify(scheduler, never()).runSoon(any(), any());
	}

	@Test
	@DisplayName("The link not ONLINE (head office down at the last heartbeat, or no heartbeat yet): nothing asked")
	void linkNotOnline() {
		link.record(HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "connection refused"), LocalDateTime.now());
		early.saleCounted(ticket(1L, Boolean.TRUE));
		commit();
		verify(scheduler, never()).runSoon(any(), any());

		HeadOfficeLinkStatus fresh = new HeadOfficeLinkStatus(); // PENDING: no heartbeat yet
		ConventionEarlyPush beforeHeartbeat = new ConventionEarlyPush(conventions,
				provider(LinkJobScheduler.class, scheduler), provider(SalesPushJob.class, job),
				provider(HeadOfficeLinkStatus.class, fresh));
		beforeHeartbeat.ask(1L);
		verify(scheduler, never()).runSoon(any(), any());
	}

	@Test
	@DisplayName("Not linked or no sales push (no scheduler, no job, no link bean): nothing, nothing thrown")
	void notLinked() {
		ConventionEarlyPush alone = new ConventionEarlyPush(conventions, provider(LinkJobScheduler.class, null),
				provider(SalesPushJob.class, null), provider(HeadOfficeLinkStatus.class, null));
		alone.saleCounted(ticket(1L, Boolean.TRUE));
		commit();
		verify(conventions, never()).findById(any());
	}

	@Test
	@DisplayName("A failure never reaches the sale: the read, the plan or the registration throwing is swallowed")
	void failuresSwallowed() {
		when(conventions.findById(1L)).thenThrow(new IllegalStateException("database gone"));
		early.saleCounted(ticket(1L, Boolean.TRUE));
		commit(); // nothing thrown

		when(conventions.findById(3L)).thenReturn(Optional.of(convention(null, 4, null)));
		doThrow(new IllegalStateException("scheduler stopped")).when(scheduler).runSoon(any(), any());
		TransactionSynchronizationManager.initSynchronization();
		early.saleCounted(ticket(3L, Boolean.TRUE));
		commit(); // nothing thrown
		verify(scheduler, times(1)).runSoon(job, ConventionEarlyPush.DELAY);
	}

	@Test
	@DisplayName("Without a transaction (a test by hand): asked at once")
	void withoutTransaction() {
		TransactionSynchronizationManager.clearSynchronization();
		early.saleCounted(ticket(1L, Boolean.TRUE));
		verify(scheduler, times(1)).runSoon(job, ConventionEarlyPush.DELAY);
	}
}
