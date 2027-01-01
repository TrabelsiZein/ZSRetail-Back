package com.digithink.zsretail.core.erp.scheduler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

import javax.persistence.EntityManager;
import javax.persistence.EntityManagerFactory;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.erp.controller.ErpSyncJobAdminController;
import com.digithink.zsretail.core.erp.dto.ErpSyncJobViewDTO;
import com.digithink.zsretail.core.erp.enumeration.ErpSyncJobType;
import com.digithink.zsretail.core.erp.model.ErpSyncJob;
import com.digithink.zsretail.core.erp.repository.ErpSyncJobRepository;
import com.digithink.zsretail.core.erp.service.ErpJobRuns;
import com.digithink.zsretail.core.erp.service.ErpSyncCheckpointService;
import com.digithink.zsretail.core.erp.service.ErpSyncJobRunner;
import com.digithink.zsretail.core.erp.service.ErpSyncJobService;
import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.support.InMemoryEventLog;
import com.digithink.zsretail.core.support.JpaContext;
import com.digithink.zsretail.erp.api.ErpSyncWarningException;
import com.digithink.zsretail.erp.api.dto.ErpSyncJobEnabledDTO;
import com.digithink.zsretail.erp.api.dto.ErpSyncJobUpdateDTO;

/**
 * 3.14.0: a job changed while jobs run (an import takes minutes) keeps its change, and one turned off before its turn does not
 * run. The real scheduler, API and service on a real table.
 */
class ErpJobChangedDuringRunTest {

	private static final String HOURLY = "0 0 * * * *";

	private static final InMemoryEventLog log = new InMemoryEventLog();
	private static final CurrentUserProvider users = mock(CurrentUserProvider.class);
	private static final ErpSyncJobRunner runner = mock(ErpSyncJobRunner.class);
	private static final AnnotationConfigApplicationContext context = JpaContext.start("jobs" + UUID.randomUUID().toString().replace("-", ""),
			"store", Collections.emptyMap(), users, new AdminEvents(log.eventLog()), ErpSyncJobService.class);
	private static final ErpSyncJobRepository table = context.getBean(ErpSyncJobRepository.class);
	private static final ErpSyncJobService service = context.getBean(ErpSyncJobService.class);

	private final ErpJobRuns runs = new ErpJobRuns(runner, service);
	private final ErpSyncScheduler scheduler = new ErpSyncScheduler(service, runs);
	private final ErpSyncJobAdminController api = new ErpSyncJobAdminController(service, mock(ErpSyncCheckpointService.class),
			mock(GeneralSetupService.class), users, runner, null, runs);
	private final List<ErpSyncJobType> ran = new ArrayList<>();

	@AfterAll
	static void close() {
		context.close();
	}

	@BeforeEach
	void empty() {
		table.deleteAll();
		log.rows.clear();
		reset(runner, users);
		UserAccount admin = new UserAccount();
		admin.setUsername("amal");
		admin.setAppRole(new AppRole("ADMIN", "Administrateur", true));
		when(users.getCurrentUser()).thenReturn(admin);
		when(users.getCurrentUserName()).thenReturn("amal");
		duringARun(job -> {
		});
	}

	private interface Gesture {
		void during(ErpSyncJob job) throws Exception;
	}

	private void duringARun(Gesture gesture) {
		doAnswer(call -> {
			ErpSyncJob job = call.getArgument(0);
			ran.add(job.getJobType());
			gesture.during(job);
			return null;
		}).when(runner).run(any());
	}

	private static Long job(ErpSyncJobType type, String cron, boolean on, LocalDateTime next) {
		ErpSyncJob job = new ErpSyncJob();
		job.setJobType(type);
		job.setCronExpression(cron);
		job.setDescription("before");
		job.setEnabled(on);
		job.setNextRunAt(next);
		return table.save(job).getId();
	}

	private static Long due(ErpSyncJobType type) {
		return job(type, HOURLY, true, LocalDateTime.now().minusMinutes(1));
	}

	private static ErpSyncJob now(Long id) {
		return table.findById(id).get();
	}

	private static ErpSyncJobEnabledDTO enabled(boolean on) {
		ErpSyncJobEnabledDTO dto = new ErpSyncJobEnabledDTO();
		dto.setEnabled(on);
		return dto;
	}

	private static ErpSyncJobUpdateDTO update(String description, String cron, Boolean on) {
		ErpSyncJobUpdateDTO dto = new ErpSyncJobUpdateDTO();
		dto.setDescription(description);
		dto.setCronExpression(cron);
		dto.setEnabled(on);
		return dto;
	}

	/** Another request, while this one goes on. */
	private static void elsewhere(Runnable gesture) {
		CompletableFuture.runAsync(gesture).join();
	}

	@Test
	@DisplayName("The scheduler: due and on runs, its end and next run written; off, not due or without a plan does not run; no event")
	void aPass() {
		Long due = due(ErpSyncJobType.IMPORT_CATALOGUE);
		Long off = job(ErpSyncJobType.IMPORT_CUSTOMERS, HOURLY, false, LocalDateTime.now().minusMinutes(1));
		Long later = job(ErpSyncJobType.IMPORT_LOCATIONS, HOURLY, true, LocalDateTime.now().plusMinutes(5));
		Long unplanned = job(ErpSyncJobType.EXPORT_TICKETS, "0 */15 * * * *", true, null);
		scheduler.pollJobs();
		assertEquals(Collections.singletonList(ErpSyncJobType.IMPORT_CATALOGUE), ran);
		assertEquals("SUCCESS", now(due).getLastStatus());
		assertNotNull(now(due).getLastRunAt());
		assertEquals(0, now(due).getNextRunAt().getMinute());
		assertTrue(now(due).getNextRunAt().isAfter(now(due).getLastRunAt()));
		assertNull(now(off).getLastRunAt());
		assertNull(now(later).getLastRunAt());
		assertTrue(now(unplanned).getNextRunAt().isAfter(LocalDateTime.now().plusMinutes(14)), "planned, not run");
		assertTrue(log.rows.isEmpty(), "a run is not a change");
	}

	@Test
	@DisplayName("Turned off during its own run: it stays off, without a next run, its result written")
	void turnedOffDuringItsRun() {
		Long id = due(ErpSyncJobType.EXPORT_TICKETS);
		duringARun(job -> api.updateEnabled(id, enabled(false)));
		scheduler.pollJobs();
		assertFalse(now(id).getEnabled());
		assertNull(now(id).getNextRunAt());
		assertEquals("SUCCESS", now(id).getLastStatus());
		scheduler.pollJobs();
		assertEquals(1, ran.size());
	}

	@Test
	@DisplayName("Turned off, planned later or deleted while a job before it runs: it does not run in the same pass")
	void turnedOffBeforeItsTurn() {
		// The pass goes by the name of the types
		Long tickets = due(ErpSyncJobType.EXPORT_TICKETS);
		Long catalogue = due(ErpSyncJobType.IMPORT_CATALOGUE);
		Long customers = due(ErpSyncJobType.IMPORT_CUSTOMERS);
		Long locations = due(ErpSyncJobType.IMPORT_LOCATIONS);
		duringARun(job -> {
			if (job.getId().equals(tickets)) {
				api.updateEnabled(catalogue, enabled(false));
				api.updateJob(customers, update(null, "0 */30 * * * *", null));
				table.deleteById(locations);
			}
		});
		scheduler.pollJobs();
		assertEquals(Collections.singletonList(ErpSyncJobType.EXPORT_TICKETS), ran);
		assertFalse(now(catalogue).getEnabled());
		assertNull(now(catalogue).getLastRunAt());
		assertEquals("0 */30 * * * *", now(customers).getCronExpression());
		assertNull(now(customers).getLastRunAt());
	}

	@Test
	@DisplayName("Planned again during its run: the new schedule stays and gives the next run; a failure or a warning too")
	void plannedAgainDuringItsRun() {
		for (RuntimeException end : Arrays.asList(null, new ErpSyncWarningException("no location"), new IllegalStateException("no answer"))) {
			table.deleteAll();
			Long id = due(ErpSyncJobType.IMPORT_CATALOGUE);
			duringARun(job -> {
				api.updateJob(id, update("after", "0 20 2 * * *", null));
				if (end != null) {
					throw end;
				}
			});
			scheduler.pollJobs();
			ErpSyncJob job = now(id);
			assertEquals("0 20 2 * * *", job.getCronExpression());
			assertEquals("after", job.getDescription());
			assertEquals(2, job.getNextRunAt().getHour());
			assertEquals(20, job.getNextRunAt().getMinute());
			assertEquals(end == null ? "SUCCESS" : end instanceof ErpSyncWarningException ? "WARNING: no location" : "ERROR: no answer",
					job.getLastStatus());
		}
	}

	@Test
	@DisplayName("\"Run now\": a change made in another request during the run stays, though this request still holds the old row;"
			+ " its answer shows the job as it is now")
	void runNow() {
		EntityManagerFactory factory = context.getBean(EntityManagerFactory.class);
		for (RuntimeException end : Arrays.asList(null, new ErpSyncWarningException("no location"), new IllegalStateException("no answer"))) {
			table.deleteAll();
			Long id = due(ErpSyncJobType.EXPORT_TICKETS);
			duringARun(job -> {
				elsewhere(() -> api.updateJob(id, update(null, "0 20 2 * * *", false)));
				if (end != null) {
					throw end;
				}
			});
			// The request's own persistence context, as spring.jpa.open-in-view keeps it
			EntityManager request = factory.createEntityManager();
			TransactionSynchronizationManager.bindResource(factory, new EntityManagerHolder(request));
			try {
				if (end == null) {
					ErpSyncJobViewDTO answer = (ErpSyncJobViewDTO) api.runJobNow(id).getBody();
					assertFalse(answer.getEnabled());
					assertEquals("0 20 2 * * *", answer.getCronExpression());
				} else if (end instanceof ErpSyncWarningException) {
					assertEquals(400, api.runJobNow(id).getStatusCodeValue());
				} else {
					assertThrows(ResponseStatusException.class, () -> api.runJobNow(id));
				}
			} finally {
				TransactionSynchronizationManager.unbindResource(factory);
				request.close();
			}
			ErpSyncJob job = now(id);
			assertFalse(job.getEnabled());
			assertEquals("0 20 2 * * *", job.getCronExpression());
			assertNull(job.getNextRunAt());
			assertEquals(end == null ? "SUCCESS" : end instanceof ErpSyncWarningException ? "WARNING" : "ERROR", job.getLastStatus());
		}
	}

	@Test
	@DisplayName("\"Run now\" of a job that is off: it runs, and stays off without a next run")
	void runNowOff() {
		Long id = job(ErpSyncJobType.IMPORT_CATALOGUE, HOURLY, false, null);
		api.runJobNow(id);
		assertEquals(1, ran.size());
		assertFalse(now(id).getEnabled());
		assertNull(now(id).getNextRunAt());
		assertNotNull(now(id).getLastRunAt());
		assertTrue(log.rows.isEmpty());
	}

	@Test
	@DisplayName("A job the connector does nothing for: not in the list, and not run though it is on; the others are")
	void ignoredByTheConnector() {
		ApplicationModeService mode = mock(ApplicationModeService.class);
		when(mode.ignoresErpJob(ErpSyncJobType.SYNC_ERP_DELETIONS)).thenReturn(true);
		ErpSyncJobService target = AopTestUtils.getTargetObject(service);
		Object before = ReflectionTestUtils.getField(target, "mode");
		ReflectionTestUtils.setField(target, "mode", mode);
		try {
			Long deletions = due(ErpSyncJobType.SYNC_ERP_DELETIONS);
			due(ErpSyncJobType.IMPORT_CATALOGUE);
			assertEquals(Collections.singletonList(ErpSyncJobType.IMPORT_CATALOGUE),
					api.getJobs().getBody().stream().map(ErpSyncJobViewDTO::getJobType).collect(Collectors.toList()));
			scheduler.pollJobs();
			assertEquals(Collections.singletonList(ErpSyncJobType.IMPORT_CATALOGUE), ran);
			assertNull(now(deletions).getLastRunAt());
		} finally {
			ReflectionTestUtils.setField(target, "mode", before);
		}
		scheduler.pollJobs();
		assertEquals(2, ran.size(), "a connector that does it: run");
		assertEquals(2, api.getJobs().getBody().size());
	}

	@Test
	@DisplayName("One run at a time: while the button's run goes on, the schedule changes nothing on the job and the button answers 409"
			+ " JOB_RUNNING; the same while the schedule's run goes on; then both can")
	void oneRunAtATime() {
		Long id = due(ErpSyncJobType.EXPORT_TICKETS);
		duringARun(job -> elsewhere(() -> {
			ErpSyncJob before = now(id);
			scheduler.pollJobs();
			assertEquals(before.getNextRunAt(), now(id).getNextRunAt());
			assertEquals(before.getLastRunAt(), now(id).getLastRunAt());
			assertEquals(before.getLastStatus(), now(id).getLastStatus());
			ResponseEntity<?> answer = api.runJobNow(id);
			assertEquals(409, answer.getStatusCodeValue());
			assertEquals("JOB_RUNNING", ((Map<?, ?>) answer.getBody()).get("code"));
		}));
		assertEquals(200, api.runJobNow(id).getStatusCodeValue());
		assertEquals(1, ran.size());
		assertEquals("SUCCESS", now(id).getLastStatus());
		scheduler.pollJobs();
		assertEquals(1, ran.size(), "planned again at the end of that run");

		table.deleteAll();
		Long again = due(ErpSyncJobType.EXPORT_TICKETS);
		duringARun(job -> elsewhere(() -> assertEquals(409, api.runJobNow(again).getStatusCodeValue())));
		scheduler.pollJobs();
		assertEquals(2, ran.size());
		assertEquals("SUCCESS", now(again).getLastStatus());
		duringARun(job -> {
		});
		assertEquals(200, api.runJobNow(again).getStatusCodeValue());
		assertEquals(3, ran.size());
	}

	@Test
	@DisplayName("Run by the button after the schedule listed it and before its turn: the schedule reads it again and does not run it twice")
	void runMeanwhile() {
		Long tickets = due(ErpSyncJobType.EXPORT_TICKETS);
		Long catalogue = due(ErpSyncJobType.IMPORT_CATALOGUE);
		duringARun(job -> {
			if (job.getId().equals(tickets)) {
				elsewhere(() -> api.runJobNow(catalogue));
			}
		});
		scheduler.pollJobs();
		assertEquals(Arrays.asList(ErpSyncJobType.EXPORT_TICKETS, ErpSyncJobType.IMPORT_CATALOGUE), ran);
	}

	@Test
	@DisplayName("The turn is let go only once the end of the run is saved, also when it cannot be saved; closed twice, it never lets go the"
			+ " next one")
	void theTurn() {
		ErpSyncJobService saved = mock(ErpSyncJobService.class);
		ErpJobRuns turns = new ErpJobRuns(runner, saved);
		ErpSyncJob job = now(due(ErpSyncJobType.EXPORT_TICKETS));
		when(saved.findById(job.getId())).thenReturn(Optional.of(job));
		List<String> ends = new ArrayList<>();
		doAnswer(call -> {
			assertNull(turns.take(job.getId()), "still held while the end is written");
			ends.add(call.getArgument(1));
			throw new IllegalStateException("database down");
		}).when(saved).finished(any(), any(), any());
		ErpJobRuns.Turn turn = turns.take(job.getId());
		assertNotNull(turns.take(-1L), "another job is free");
		assertThrows(IllegalStateException.class, () -> {
			try (ErpJobRuns.Turn held = turn) {
				held.job().map(held::run);
			}
		});
		assertEquals(Collections.singletonList("SUCCESS"), ends);
		assertNotNull(turns.take(job.getId()), "let go");
		turn.close();
		assertNull(turns.take(job.getId()), "the next one still holds it");
	}

	@Test
	@DisplayName("A change: one event for each value that really changed, before and after; the same values or the description: none")
	void events() {
		Long id = job(ErpSyncJobType.EXPORT_TICKETS, "0 0 0 1 1 *", false, null);
		api.updateJob(id, update("before", "0 0 0 1 1 ?", false));
		api.updateJob(id, update("tickets of the shop", null, null));
		assertTrue(log.rows.isEmpty(), "nothing changed: " + log.codes());
		assertEquals("tickets of the shop", now(id).getDescription());

		api.updateJob(id, update(null, "0 */15 * * * *", true));
		assertEquals(Arrays.asList("ERP_JOB_CHANGED", "ERP_JOB_CHANGED"), log.codes());
		assertEquals("Tâche ERP « Envoi des tickets » changée : désactivée → activée.", log.rows.get(0).getDetails());
		assertEquals("Tâche ERP « Envoi des tickets » changée : planification personnalisée (0 0 0 1 1 ?) → toutes les 15 minutes.",
				log.rows.get(1).getDetails());
		assertEquals("amal", now(id).getUpdatedBy());
		assertTrue(now(id).getNextRunAt().isAfter(LocalDateTime.now().plusMinutes(14)));

		api.updateEnabled(id, enabled(true));
		assertEquals(2, log.rows.size(), "already on");
		api.updateEnabled(id, enabled(false));
		assertEquals("Tâche ERP « Envoi des tickets » changée : activée → désactivée.", log.rows.get(2).getDetails());
		assertThrows(ResponseStatusException.class, () -> api.updateEnabled(-1L, enabled(true)));
		assertThrows(ResponseStatusException.class, () -> api.updateJob(id, update(null, "every day", null)));
		assertEquals(3, log.rows.size());
	}
}
