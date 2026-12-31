package com.digithink.zsretail.core.erp.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Optional;

import javax.persistence.EntityManager;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.erp.model.ErpSyncJob;
import com.digithink.zsretail.core.erp.repository.ErpSyncJobRepository;

/** The status of a run is cut to erp_sync_job.last_status (100), so a long error message is saved, not lost. */
class ErpSyncJobServiceTest {

	private final ErpSyncJobRepository repository = mock(ErpSyncJobRepository.class);
	private final ErpSyncJobService service = new ErpSyncJobService(repository, mock(EntityManager.class), null);

	private String finished(String status) {
		ErpSyncJob job = new ErpSyncJob();
		job.setCronExpression("0 0 * * * *");
		when(repository.findByIdForUpdate(1L)).thenReturn(Optional.of(job));
		LocalDateTime at = LocalDateTime.of(2026, 10, 8, 10, 0);
		service.finished(1L, status, at);
		verify(repository).save(job);
		assertEquals(at, job.getLastRunAt());
		assertEquals(at.plusHours(1), job.getNextRunAt());
		return job.getLastStatus();
	}

	@Test
	@DisplayName("A long status is cut to 100 characters; a short one, exactly 100, or null is kept as it is")
	void statusCut() {
		StringBuilder message = new StringBuilder("ERROR: navpospages: reading the page ItemBarCodePOS failed: ");
		while (message.length() < 400) {
			message.append("a long message from the ERP ");
		}
		String cut = finished(message.toString());
		assertEquals(100, cut.length());
		assertEquals(message.substring(0, 100), cut);
		assertEquals("SUCCESS", new ErpSyncJobServiceTest().finished("SUCCESS"));
		String exactly = message.substring(0, 100);
		assertEquals(exactly, new ErpSyncJobServiceTest().finished(exactly));
		assertNull(new ErpSyncJobServiceTest().finished(null));
		assertEquals(100, ErpSyncJobService.LAST_STATUS_LENGTH);
	}
}
