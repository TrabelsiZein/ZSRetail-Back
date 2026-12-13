package com.digithink.zsretail.store.holink.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.digithink.zsretail.store.holink.dto.HeadOfficeCallResult;
import com.digithink.zsretail.store.holink.scheduler.LinkJobScheduler;
import com.digithink.zsretail.store.holink.scheduler.SalesPushJob;

/**
 * 3.7.0, exchange step 3, part 3c: a new voucher, or a use of one, while the store takes part asks for an early sales push
 * after the commit (the push's settle delay and a margin), only while the head office link is ONLINE; never before the
 * commit, never on a rollback, never with the switch off, never an exception into the return or the sale.
 */
class VoucherEarlyPushTest {

	private final AtomicBoolean takesPart = new AtomicBoolean(true);
	private final AtomicBoolean online = new AtomicBoolean(true);
	private final AtomicInteger planned = new AtomicInteger();
	private VoucherEarlyPush early;

	@BeforeEach
	void setUp() {
		early = new VoucherEarlyPush(takesPart::get, online::get, planned::incrementAndGet);
		TransactionSynchronizationManager.initSynchronization();
	}

	@AfterEach
	void tearDown() {
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.clearSynchronization();
		}
	}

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
	@DisplayName("Taking part and online: planned after the commit, not before")
	void afterCommit() {
		early.voucherChanged();
		assertEquals(0, planned.get());
		commit();
		assertEquals(1, planned.get());
	}

	@Test
	@DisplayName("Rolled back, offline at the commit, or the switch off: nothing planned")
	void notPlanned() {
		early.voucherChanged();
		rollback();
		assertEquals(0, planned.get());

		TransactionSynchronizationManager.initSynchronization();
		early.voucherChanged();
		online.set(false);
		commit();
		assertEquals(0, planned.get());

		TransactionSynchronizationManager.initSynchronization();
		online.set(true);
		takesPart.set(false);
		early.voucherChanged();
		assertTrue(TransactionSynchronizationManager.getSynchronizations().isEmpty(), "nothing registered");
		commit();
		assertEquals(0, planned.get());
	}

	@Test
	@DisplayName("Without a transaction: asked at once; a failing plan or switch never reaches the caller")
	void noTransactionAndFailures() {
		TransactionSynchronizationManager.clearSynchronization();
		early.voucherChanged();
		assertEquals(1, planned.get());

		new VoucherEarlyPush(() -> true, () -> true, () -> {
			throw new IllegalStateException("scheduler down");
		}).voucherChanged();
		new VoucherEarlyPush(() -> {
			throw new IllegalStateException("switch unreadable");
		}, () -> true, planned::incrementAndGet).voucherChanged();
		assertEquals(1, planned.get());
	}

	private static <T> ObjectProvider<T> provider(Class<T> type, T bean) {
		StaticListableBeanFactory beans = new StaticListableBeanFactory(
				bean == null ? Collections.emptyMap() : Collections.singletonMap("bean", bean));
		return beans.getBeanProvider(type);
	}

	@Test
	@DisplayName("Spring's constructor: the sales push job planned on the scheduler with the delay; without the switch bean,"
			+ " nothing")
	void springConstructor() {
		LinkJobScheduler scheduler = mock(LinkJobScheduler.class);
		SalesPushJob job = mock(SalesPushJob.class);
		ForeignVouchers vouchers = mock(ForeignVouchers.class);
		org.mockito.Mockito.when(vouchers.on()).thenReturn(true);
		HeadOfficeLinkStatus link = new HeadOfficeLinkStatus();
		link.record(HeadOfficeCallResult.online("2026-12-13T10:00:00+01:00"), LocalDateTime.now());

		new VoucherEarlyPush(provider(ForeignVouchers.class, vouchers), provider(LinkJobScheduler.class, scheduler),
				provider(SalesPushJob.class, job), provider(HeadOfficeLinkStatus.class, link)).voucherChanged();
		commit();
		verify(scheduler).runSoon(eq(job), eq(VoucherEarlyPush.DELAY));

		LinkJobScheduler other = mock(LinkJobScheduler.class);
		TransactionSynchronizationManager.initSynchronization();
		new VoucherEarlyPush(provider(ForeignVouchers.class, null), provider(LinkJobScheduler.class, other),
				provider(SalesPushJob.class, job), provider(HeadOfficeLinkStatus.class, link)).voucherChanged();
		commit();
		verify(other, never()).runSoon(any(), any());
	}
}
