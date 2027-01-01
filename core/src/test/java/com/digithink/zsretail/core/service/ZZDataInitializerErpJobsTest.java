package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.digithink.zsretail.core.erp.enumeration.ErpSyncJobType;
import com.digithink.zsretail.core.erp.model.ErpSyncJob;
import com.digithink.zsretail.core.erp.repository.ErpSyncJobRepository;
import com.digithink.zsretail.core.support.TestModes;

/** 3.14.0: the ERP jobs a new store database starts with are all off: no export sends anything until an administrator says so. */
class ZZDataInitializerErpJobsTest {

	@Test
	@DisplayName("A new store with an ERP: every job there, every job off (the returns and the sessions were on)")
	void everyJobOff() {
		Map<ErpSyncJobType, ErpSyncJob> saved = new LinkedHashMap<>();
		ErpSyncJobRepository table = mock(ErpSyncJobRepository.class);
		when(table.findByJobType(any())).thenReturn(Optional.empty());
		when(table.save(any())).thenAnswer(call -> {
			ErpSyncJob job = call.getArgument(0);
			saved.put(job.getJobType(), job);
			return job;
		});
		ZZDataInitializer initializer = new ZZDataInitializer();
		ReflectionTestUtils.setField(initializer, "applicationModeService", TestModes.erp());
		ReflectionTestUtils.setField(initializer, "erpSyncJobRepository", table);
		ReflectionTestUtils.invokeMethod(initializer, "initErpSyncJobs");
		assertEquals(8, saved.size());
		assertTrue(saved.containsKey(ErpSyncJobType.EXPORT_TICKETS) && saved.containsKey(ErpSyncJobType.EXPORT_RETURNS)
				&& saved.containsKey(ErpSyncJobType.EXPORT_SESSIONS));
		saved.values().forEach(job -> assertFalse(job.getEnabled(), job.getJobType().name()));
		for (ErpSyncJobType export : new ErpSyncJobType[] { ErpSyncJobType.EXPORT_TICKETS, ErpSyncJobType.EXPORT_RETURNS,
				ErpSyncJobType.EXPORT_SESSIONS }) {
			assertEquals("0 0 * * * *", saved.get(export).getCronExpression(), export + ": every hour once turned on");
		}
	}

	@Test
	@DisplayName("A database that has its jobs keeps them as they are, the tickets planned once a year included")
	void existingJobsKept() {
		ErpSyncJobRepository table = mock(ErpSyncJobRepository.class);
		ErpSyncJob yearly = new ErpSyncJob();
		yearly.setCronExpression("0 0 0 1 1 *");
		when(table.findByJobType(any())).thenReturn(Optional.of(yearly));
		ZZDataInitializer initializer = new ZZDataInitializer();
		ReflectionTestUtils.setField(initializer, "applicationModeService", TestModes.erp());
		ReflectionTestUtils.setField(initializer, "erpSyncJobRepository", table);
		ReflectionTestUtils.invokeMethod(initializer, "initErpSyncJobs");
		verify(table, never()).save(any());
		assertEquals("0 0 0 1 1 *", yearly.getCronExpression());
	}
}
