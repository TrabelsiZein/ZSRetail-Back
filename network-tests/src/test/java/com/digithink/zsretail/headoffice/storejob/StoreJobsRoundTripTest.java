package com.digithink.zsretail.headoffice.storejob;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestTemplate;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.erp.enumeration.ErpSyncJobType;
import com.digithink.zsretail.core.erp.model.ErpSyncJob;
import com.digithink.zsretail.core.erp.repository.ErpSyncJobRepository;
import com.digithink.zsretail.core.erp.service.ErpExportJob;
import com.digithink.zsretail.core.erp.service.ErpJobRuns;
import com.digithink.zsretail.core.erp.service.ErpSyncJobRunner;
import com.digithink.zsretail.core.erp.service.ErpSyncJobService;
import com.digithink.zsretail.core.eventlog.model.EventLogEntry;
import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.link.dto.CopiesDownAnswerDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatAnswerDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.model.enumeration.SynchronizationStatus;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.support.InMemoryEventLog;
import com.digithink.zsretail.core.support.JpaContext;
import com.digithink.zsretail.core.support.TestModes;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.service.CopiesDownFeed;
import com.digithink.zsretail.headoffice.storejob.HoStoreJobActions.Form;
import com.digithink.zsretail.store.erp.service.ReturnExportService;
import com.digithink.zsretail.store.erp.service.SessionExportService;
import com.digithink.zsretail.store.erp.service.TicketExportService;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.dto.HeadOfficeCallResult;
import com.digithink.zsretail.store.holink.dto.PullAnswer;
import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;
import com.digithink.zsretail.store.holink.repository.DownCursorRepository;
import com.digithink.zsretail.store.holink.repository.DownRecordRepository;
import com.digithink.zsretail.store.holink.repository.LinkExchangeRepository;
import com.digithink.zsretail.store.holink.scheduler.HeartbeatJob;
import com.digithink.zsretail.store.holink.scheduler.LinkJobScheduler;
import com.digithink.zsretail.store.holink.service.CopiesDownPuller;
import com.digithink.zsretail.store.holink.service.DownRecordLog;
import com.digithink.zsretail.store.holink.service.HeadOfficeLinkStatus;
import com.digithink.zsretail.store.holink.service.LinkExchangeLog;
import com.digithink.zsretail.store.holink.service.StoreJobsDownHandler;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * 3.14.0: the ERP jobs of a store told to its head office, and the head office's orders applied. Both are real, each on its own H2
 * database. The store: heartbeat, puller, handler, the jobs' service and its events, the exports' counts. The head office: the feed,
 * its tables, what it keeps of a heartbeat and answers, its API (step 3).
 */
class StoreJobsRoundTripTest {

	private static final ObjectMapper JSON = new ObjectMapper().registerModule(new JavaTimeModule());
	private static final String HOURLY = "0 0 * * * *";
	private static final String NIGHTLY = "0 20 2 * * *";

	private static final CurrentUserProvider users = mock(CurrentUserProvider.class);
	/** The store, as its head office knows it. */
	private static Store registered;
	private static final InMemoryEventLog journal = new InMemoryEventLog();
	/** The two databases: made once (a schema takes seconds), emptied before each test. */
	private static AnnotationConfigApplicationContext office;
	private static AnnotationConfigApplicationContext context;

	private final List<HeadOfficeHeartbeatDTO> sent = new ArrayList<>();
	private final List<String> bodies = new ArrayList<>();
	private int pulls;
	private int counts;
	private boolean offline;
	/** The head office is older, or its switch is off: no part for the jobs in its answer. */
	private boolean older;
	private boolean erp = true;
	private String connector = "none";
	private boolean broken;
	private HeadOfficeHeartbeatDTO.StoreJobs known;
	private StoreJobsDownHandler handler;
	private HeartbeatJob heartbeat;
	private ErpJobRuns runs;
	/** What the ERP jobs of the store do, and each run of them. */
	private Runnable work = () -> {
	};
	private final List<String> ran = Collections.synchronizedList(new ArrayList<>());
	/** One permit for each heartbeat asked for at the end of an ordered run. */
	private final Semaphore ended = new Semaphore(0);

	@BeforeAll
	static void open() {
		Map<String, Object> file = new HashMap<>();
		file.put("node.type", "HEAD_OFFICE");
		file.put("headoffice.supply.source", "NONE");
		file.put("storejobs.enabled", "true");
		office = JpaContext.start("jobs_office" + unique(), "headoffice", file, users, CopiesDownFeed.class, HoStoreJobs.class,
				HoStoreJobActions.class, HoStoreJobHistory.class, HoStoreJobAPI.class);
		when(users.getCurrentUserName()).thenReturn("zen");
		when(users.currentUserHasPermission(any())).thenReturn(true);
		registered = new Store();
		registered.setCode("S1");
		registered.setName("Store 1");
		registered.setApiKeyHash("hash");
		registered.setAppVersion("3.14.0");
		registered.setLastContact(LocalDateTime.now());
		registered = office.getBean(StoreRepository.class).save(registered);
		file = new HashMap<>();
		file.put("node.type", "STORE");
		file.put("headoffice.url", "http://ho/api");
		file.put("headoffice.api-key", "k");
		context = JpaContext.start("jobs_store" + unique(), "store", file, mock(CurrentUserProvider.class), new AdminEvents(journal.eventLog()),
				ErpSyncJobService.class, DownRecordLog.class);
	}

	@BeforeEach
	void setUp() {
		journal.rows.clear();
		empty(office, "ho_down_change", "ho_down_sequence", "ho_store_job_order", "ho_store_job_report", "ho_store_job_change");
		empty(context, "sales_header", "return_header", "cashier_session");
		newDatabase();
		context.getBean(JdbcTemplate.class).update("UPDATE erp_sync_job SET created_at = ?", LocalDateTime.now().minusYears(1));
	}

	private static void empty(AnnotationConfigApplicationContext database, String... tables) {
		for (String table : tables) {
			database.getBean(JdbcTemplate.class).update("DELETE FROM " + table);
		}
	}

	@AfterAll
	static void close() {
		context.close();
		office.close();
	}

	private static String unique() {
		return UUID.randomUUID().toString().replace("-", "");
	}

	/** A store's database with its jobs as a first start makes them: all off. */
	private void newDatabase() {
		empty(context, "erp_sync_job", "hol_down_record", "hol_down_cursor");
		for (ErpSyncJobType type : Arrays.asList(ErpSyncJobType.IMPORT_CATALOGUE, ErpSyncJobType.EXPORT_TICKETS, ErpSyncJobType.EXPORT_RETURNS,
				ErpSyncJobType.EXPORT_SESSIONS)) {
			ErpSyncJob job = new ErpSyncJob();
			job.setJobType(type);
			job.setCronExpression(HOURLY);
			job.setEnabled(false);
			table().save(job);
		}
		start();
	}

	private ErpSyncJobRepository table() {
		return context.getBean(ErpSyncJobRepository.class);
	}

	private ErpSyncJobService service() {
		return context.getBean(ErpSyncJobService.class);
	}

	private ErpSyncJob job(ErpSyncJobType type) {
		return table().findByJobType(type).get();
	}

	/** The link after a start: nothing remembered but the database. */
	private void start() {
		TicketExportService tickets = export(TicketExportService.class, "salesHeaderRepository", SalesHeaderRepository.class);
		ReturnExportService returns = export(ReturnExportService.class, "returnHeaderRepository", ReturnHeaderRepository.class);
		SessionExportService sessions = export(SessionExportService.class, "cashierSessionRepository", CashierSessionRepository.class);
		Map<String, Object> exports = new LinkedHashMap<>();
		exports.put("tickets", tickets);
		exports.put("returns", returns);
		exports.put("sessions", sessions);
		MockEnvironment environment = new MockEnvironment().withProperty("node.type", "STORE").withProperty("erp.connector", connector)
				.withProperty("headoffice.url", "http://ho/api").withProperty("headoffice.api-key", "k");
		ApplicationModeService mode = TestModes.of(erp ? TestModes.erpOwners(environment) : environment);
		ErpSyncJobService service = mock(ErpSyncJobService.class); // the real one behind it, unless "broken"
		doAnswer(call -> {
			if (broken) {
				throw new IllegalArgumentException("deadlock");
			}
			return service().changeByHeadOffice(call.getArgument(0), call.getArgument(1), call.getArgument(2));
		}).when(service).changeByHeadOffice(any(), any(), any());
		ErpSyncJobRunner runner = mock(ErpSyncJobRunner.class);
		doAnswer(call -> {
			ran.add(((ErpSyncJob) call.getArgument(0)).getJobType() + " " + Thread.currentThread().getName());
			work.run();
			return null;
		}).when(runner).run(any());
		runs = new ErpJobRuns(runner, service());
		LinkJobScheduler link = mock(LinkJobScheduler.class);
		when(link.runSoon(any(), any())).thenAnswer(call -> {
			ended.release();
			return true;
		});
		handler = new StoreJobsDownHandler(table(), service, new StaticListableBeanFactory(exports).getBeanProvider(ErpExportJob.class), mode,
				true, runs, provider(link, LinkJobScheduler.class), provider(mock(HeartbeatJob.class), HeartbeatJob.class),
				context.getBean(DownRecordLog.class), context.getBean(DownRecordRepository.class),
				context.getBean(DownCursorRepository.class), context.getBean(PlatformTransactionManager.class));
		HeadOfficeClient client = client(mode);
		LinkExchangeLog exchanges = new LinkExchangeLog(mock(LinkExchangeRepository.class), TransactionOperations.withoutTransaction(), 30);
		CopiesDownPuller puller = new CopiesDownPuller(client, Collections.singletonList(handler), context.getBean(DownCursorRepository.class),
				exchanges, new TransactionTemplate(context.getBean(PlatformTransactionManager.class)));
		heartbeat = new HeartbeatJob(client, new HeadOfficeLinkStatus(), exchanges, 180);
		ReflectionTestUtils.setField(heartbeat, "storeJobs", provider(handler, StoreJobsDownHandler.class));
		ReflectionTestUtils.setField(heartbeat, "copiesDown", provider(puller, CopiesDownPuller.class));
	}

	/** The real count of the export, over the real table. */
	private <T extends ErpExportJob> T export(Class<T> type, String field, Class<?> repository) {
		T export = mock(type);
		ReflectionTestUtils.setField(export, field, context.getBean(repository));
		when(export.jobType()).thenCallRealMethod();
		doAnswer(call -> {
			counts++;
			return call.callRealMethod();
		}).when(export).waiting();
		return export;
	}

	private static <T> ObjectProvider<T> provider(T bean, Class<T> type) {
		return new StaticListableBeanFactory(Collections.singletonMap("one", bean)).getBeanProvider(type);
	}

	private HeadOfficeClient client(ApplicationModeService mode) {
		RestTemplate rest = new RestTemplate();
		MockRestServiceServer.bindTo(rest).build().expect(ExpectedCount.manyTimes(), requestTo("http://ho/api/ho/heartbeat"))
				.andRespond(request -> {
					if (offline) {
						throw new java.net.ConnectException("connection refused");
					}
					String body = ((MockClientHttpRequest) request).getBodyAsString();
					bodies.add(body);
					HeadOfficeHeartbeatDTO told = JSON.readValue(body, HeadOfficeHeartbeatDTO.class);
					sent.add(told);
					HeadOfficeHeartbeatAnswerDTO answer = new HeadOfficeHeartbeatAnswerDTO();
					if (!older) {
						if (told.getStoreJobs() != null && told.getStoreJobs().getMark() != null) {
							known = told.getStoreJobs();
						}
						office.getBean(HoStoreJobs.class).reported(registered.getId(), told.getStoreJobs(), told.getMemory());
						answer.setStoreJobs(office.getBean(HoStoreJobs.class).answer(registered.getId()));
					}
					return withSuccess(JSON.writeValueAsString(answer), MediaType.APPLICATION_JSON).createResponse(request);
				});
		GeneralSetupService setup = mock(GeneralSetupService.class);
		when(setup.findValueByCode("DEFAULT_LOCATION")).thenReturn("S1");
		HeadOfficeClient real = spy(new HeadOfficeClient(rest, setup, "http://ho/api", "k", "3.14.0", mode));
		ReflectionTestUtils.setField(real, "storeJobs", provider(handler, StoreJobsDownHandler.class));
		doAnswer(call -> {
			if (offline) {
				return PullAnswer.failed(HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "connection refused"));
			}
			pulls++;
			CopiesDownAnswerDTO page = office.getBean(CopiesDownFeed.class).pull(registered, "store_jobs", call.getArgument(1), call.getArgument(2));
			return PullAnswer.delivered(page);
		}).when(real).pull(eq(DataDomain.STORE_JOBS), any(), anyInt());
		return real;
	}

	/** Heartbeats until the store does not ask for another at once; how many. */
	private int beat() {
		int count = 1;
		while (heartbeat.run().isRunAgainSoon()) {
			assertTrue(++count < 6, "endless");
		}
		return count;
	}

	/** An order at the head office: code, value, code, value... together, sent as it is, also what its API refuses. */
	private void order(String... pairs) {
		new TransactionTemplate(office.getBean(PlatformTransactionManager.class)).executeWithoutResult(status -> {
			Map<String, String> values = new LinkedHashMap<>();
			for (int i = 0; i < pairs.length; i += 2) {
				values.put(pairs[i], pairs[i + 1]);
			}
			office.getBean(HoStoreJobs.class).lock();
			office.getBean(HoStoreJobs.class).send(Collections.singletonMap(registered.getId(), values), "zen");
		});
	}

	/** Every order of the store, as it receives them. */
	private List<JsonNode> everyOrder() {
		return new ArrayList<>(office.getBean(HoStoreJobs.class).load(registered,
				new ArrayList<>(office.getBean(HoStoreJobs.class).currentTargets().keySet())).values());
	}

	private long revision(String code) {
		return office.getBean(HoStoreJobs.class).load(registered, Collections.singletonList(code)).get(code).get("revision").asLong();
	}

	private JsonNode shown() {
		return JSON.valueToTree(office.getBean(HoStoreJobAPI.class).list().getBody()).get(0);
	}

	/** The state of the last order of a job as the head office's page shows it; null without one. */
	private String shown(String job, String order) {
		for (JsonNode one : shown().get("jobs")) {
			if (one.get("job").asText().equals(job)) {
				return one.get(order).isNull() ? null : one.get(order).get("state").asText();
			}
		}
		throw new AssertionError(job);
	}

	// ─── One run now (step 6) ────────────────────────────────────────

	/** The jobs of the store on, told to the head office. */
	private void on(ErpSyncJobType... types) {
		for (ErpSyncJobType type : types) {
			service().change(job(type).getId(), null, null, true);
		}
		beat();
		beat();
	}

	/** From the head office's page. */
	private void run(ErpSyncJobType type) {
		Form form = form(null, null, true);
		form.setAllStores(null);
		form.setStoreId(registered.getId());
		assertEquals(200, office.getBean(HoStoreJobAPI.class).run(type.name(), form).getStatusCodeValue());
	}

	/** The last run asked for, as the head office's page shows it. */
	private JsonNode shownRun(ErpSyncJobType type) {
		for (JsonNode one : shown().get("jobs")) {
			if (one.get("job").asText().equals(type.name())) {
				return one.get("run");
			}
		}
		throw new AssertionError(type);
	}

	private String runState(ErpSyncJobType type) {
		return shownRun(type).get("state").asText();
	}

	/** The end of an ordered run: the store asks for a heartbeat at once. */
	private void end() throws InterruptedException {
		assertTrue(ended.tryAcquire(20, TimeUnit.SECONDS), "the run did not end");
	}

	private static void await(CountDownLatch latch) {
		try {
			assertTrue(latch.await(20, TimeUnit.SECONDS));
		} catch (InterruptedException e) {
			throw new IllegalStateException(e);
		}
	}

	@Test
	@DisplayName("One run asked for: in a thread of its own, told \"running\" at once, the link goes on and the same order again does nothing"
			+ " meanwhile, its schedule and the button wait; then its result and the documents still waiting; the schedule is unchanged")
	void oneRun() throws Exception {
		SalesHeader ticket = new SalesHeader();
		ticket.setSalesNumber("RUN1");
		ticket.setStatus(TransactionStatus.COMPLETED);
		ticket.setSynchronizationStatus(SynchronizationStatus.NOT_SYNCHED);
		context.getBean(SalesHeaderRepository.class).save(ticket);
		on(ErpSyncJobType.EXPORT_TICKETS);
		CountDownLatch running = new CountDownLatch(1);
		CountDownLatch goOn = new CountDownLatch(1);
		work = () -> {
			running.countDown();
			await(goOn);
		};
		run(ErpSyncJobType.EXPORT_TICKETS);
		assertEquals("WAITING", runState(ErpSyncJobType.EXPORT_TICKETS));
		assertEquals(2, beat(), "running is told at once, by the link's thread, which did not wait for the end");
		await(running);
		assertEquals("RUNNING", runState(ErpSyncJobType.EXPORT_TICKETS));
		assertNull(job(ErpSyncJobType.EXPORT_TICKETS).getLastRunAt());

		handler.apply(everyOrder(), Collections.emptyList());
		handler.apply(everyOrder(), Collections.emptyList());
		service().change(job(ErpSyncJobType.IMPORT_CATALOGUE).getId(), null, NIGHTLY, null);
		beat();
		assertEquals(NIGHTLY, known.getValues().get("IMPORT_CATALOGUE.schedule"), "the link goes on");
		assertEquals("RUNNING", runState(ErpSyncJobType.EXPORT_TICKETS));
		assertNull(runs.take(job(ErpSyncJobType.EXPORT_TICKETS).getId()), "held: neither its schedule nor its button");

		goOn.countDown();
		end();
		beat();
		JsonNode run = shownRun(ErpSyncJobType.EXPORT_TICKETS);
		assertEquals("DONE SUCCESS 1", run.get("state").asText() + " " + run.get("status").asText() + " " + run.get("waiting").asInt());
		assertEquals("zen", run.get("sentBy").asText());
		assertEquals(Collections.singletonList("EXPORT_TICKETS erp-ordered-run"), ran);
		ErpSyncJob tickets = job(ErpSyncJobType.EXPORT_TICKETS);
		assertEquals("SUCCESS", tickets.getLastStatus());
		assertEquals(HOURLY, tickets.getCronExpression());
		assertTrue(tickets.getEnabled());
		assertTrue(tickets.getNextRunAt().isAfter(tickets.getLastRunAt()));

		// The order comes back: its page again, a start, the store's place in the copies lost
		handler.apply(everyOrder(), Collections.emptyList());
		start();
		context.getBean(DownCursorRepository.class).deleteAll();
		beat();
		beat();
		assertEquals(1, ran.size());
		assertEquals("DONE", runState(ErpSyncJobType.EXPORT_TICKETS));

		// Another one
		run(ErpSyncJobType.EXPORT_TICKETS);
		beat();
		end();
		assertEquals(2, ran.size());
	}

	@Test
	@DisplayName("A run that fails: done, with its error; not an export: no documents")
	void failedRun() throws Exception {
		on(ErpSyncJobType.IMPORT_CATALOGUE);
		work = () -> {
			throw new IllegalStateException("no answer");
		};
		run(ErpSyncJobType.IMPORT_CATALOGUE);
		beat();
		end();
		beat();
		JsonNode run = shownRun(ErpSyncJobType.IMPORT_CATALOGUE);
		assertEquals("DONE", run.get("state").asText());
		assertEquals("ERROR: no answer", run.get("status").asText());
		assertFalse(run.has("waiting"));
		assertEquals("ERROR: no answer", job(ErpSyncJobType.IMPORT_CATALOGUE).getLastStatus());
		ErpJobRuns.Turn free = runs.take(job(ErpSyncJobType.IMPORT_CATALOGUE).getId());
		assertNotNull(free, "let go");
	}

	@Test
	@DisplayName("The store's own button or schedule is running the job when the order arrives: refused, not run after it")
	void alreadyRunning() {
		on(ErpSyncJobType.EXPORT_TICKETS);
		run(ErpSyncJobType.EXPORT_TICKETS);
		ErpJobRuns.Turn button = runs.take(job(ErpSyncJobType.EXPORT_TICKETS).getId());
		beat();
		button.close();
		beat();
		assertEquals("REFUSED", runState(ErpSyncJobType.EXPORT_TICKETS));
		assertEquals("ALREADY_RUNNING", shownRun(ErpSyncJobType.EXPORT_TICKETS).get("reason").asText());
		handler.apply(everyOrder(), Collections.emptyList());
		assertTrue(ran.isEmpty());
	}

	@Test
	@DisplayName("Turned off in the store before the order arrives: refused; on again, that order is not run")
	void offBeforeTheOrder() {
		on(ErpSyncJobType.EXPORT_TICKETS);
		run(ErpSyncJobType.EXPORT_TICKETS);
		service().change(job(ErpSyncJobType.EXPORT_TICKETS).getId(), null, null, false);
		beat();
		beat();
		assertEquals("REFUSED", runState(ErpSyncJobType.EXPORT_TICKETS));
		assertEquals("JOB_OFF", shownRun(ErpSyncJobType.EXPORT_TICKETS).get("reason").asText());
		service().change(job(ErpSyncJobType.EXPORT_TICKETS).getId(), null, null, true);
		handler.apply(everyOrder(), Collections.emptyList());
		assertTrue(ran.isEmpty());
		assertNotNull(runs.take(job(ErpSyncJobType.EXPORT_TICKETS).getId()), "let go");
	}

	@Test
	@DisplayName("The store stopped during the run: interrupted, the order never run again; another one is")
	void stoppedDuringTheRun() throws Exception {
		on(ErpSyncJobType.EXPORT_TICKETS);
		CountDownLatch running = new CountDownLatch(1);
		CountDownLatch never = new CountDownLatch(1);
		work = () -> {
			running.countDown();
			try {
				never.await();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException("stopped");
			}
		};
		run(ErpSyncJobType.EXPORT_TICKETS);
		beat();
		await(running);
		// A stop kills the thread: its end is never written. Here it goes on, in the handler of before
		start();
		work = () -> {
		};
		beat();
		beat();
		assertEquals("INTERRUPTED", runState(ErpSyncJobType.EXPORT_TICKETS));
		handler.apply(everyOrder(), Collections.emptyList());
		assertEquals(1, ran.size());
		run(ErpSyncJobType.EXPORT_TICKETS);
		beat();
		end();
		beat();
		assertEquals(2, ran.size());
		assertEquals("DONE", runState(ErpSyncJobType.EXPORT_TICKETS));
		never.countDown();
		end(); // the run of before ends at last: it says nothing of the order after it
		beat();
		assertEquals(2, ran.size());
		assertEquals("DONE", runState(ErpSyncJobType.EXPORT_TICKETS));
	}

	@Test
	@DisplayName("Offline more than 15 minutes: the order expired, the store is not given it and runs nothing; its other orders arrive")
	void expiredRun() {
		on(ErpSyncJobType.EXPORT_TICKETS);
		offline = true;
		run(ErpSyncJobType.EXPORT_TICKETS);
		order("EXPORT_TICKETS.schedule", NIGHTLY);
		office.getBean(JdbcTemplate.class).update("UPDATE ho_store_job_order SET sent_at = ?", LocalDateTime.now().minusMinutes(16));
		beat();
		offline = false;
		beat();
		beat();
		assertEquals("EXPIRED", runState(ErpSyncJobType.EXPORT_TICKETS));
		assertEquals(NIGHTLY, job(ErpSyncJobType.EXPORT_TICKETS).getCronExpression());
		assertTrue(ran.isEmpty());
		assertNull(known.getReceived().get("EXPORT_TICKETS.run"));
	}

	private static Form form(Boolean enabled, String schedule, boolean confirmed) {
		Form form = new Form();
		form.setAllStores(true);
		form.setEnabled(enabled);
		form.setSchedule(schedule);
		form.setConfirmed(confirmed);
		return form;
	}

	private List<String> events() {
		return journal.rows.stream().map(EventLogEntry::getDetails).collect(Collectors.toList());
	}

	private String refusal(String code) {
		HeadOfficeHeartbeatDTO.Refusal refusal = known.getRefused() == null ? null : known.getRefused().get(code);
		return refusal == null ? null : refusal.getReason();
	}

	@Test
	@DisplayName("The store tells its jobs once, then only the documents waiting; again after a change of its page or a run")
	void whatTheStoreTells() {
		assertEquals(1, beat());
		assertNull(sent.get(0).getStoreJobs(), "not asked for yet");
		assertEquals(0, counts);
		assertNotNull(sent.get(0).getMemory());
		assertTrue(sent.get(0).getMemory().getUsedMb() > 0 && sent.get(0).getMemory().getMaxMb() >= sent.get(0).getMemory().getUsedMb());

		assertEquals(1, beat());
		HeadOfficeHeartbeatDTO.StoreJobs told = sent.get(1).getStoreJobs();
		assertEquals("false", told.getValues().get("EXPORT_TICKETS.enabled"));
		assertEquals(HOURLY, told.getValues().get("EXPORT_TICKETS.schedule"));
		assertEquals(8, told.getValues().size(), "the jobs this store has: " + told.getValues());
		assertEquals(Boolean.TRUE, told.getErp());
		assertEquals(Boolean.TRUE, told.getSchedulerOn());
		assertTrue(told.getRuns().isEmpty());
		assertTrue(bodies.get(1).length() < 1500, bodies.get(1));

		beat();
		told = sent.get(2).getStoreJobs();
		assertNull(told.getMark());
		assertNull(told.getValues(), "nothing changed");
		assertEquals(3, told.getWaiting().size());
		assertTrue(bodies.get(2).length() < 600, bodies.get(2));

		service().change(job(ErpSyncJobType.IMPORT_CATALOGUE).getId(), null, NIGHTLY, true);
		beat();
		assertEquals("true", known.getValues().get("IMPORT_CATALOGUE.enabled"));
		assertEquals(NIGHTLY, known.getValues().get("IMPORT_CATALOGUE.schedule"));

		int before = sent.size();
		context.getBean(JdbcTemplate.class).update("UPDATE erp_sync_job SET last_run_at = ?, last_status = 'ERROR: no answer'"
				+ " WHERE job_type = 'IMPORT_CATALOGUE'", LocalDateTime.of(2026, 12, 31, 2, 20, 5));
		assertEquals(1, beat(), "a run waits for the next heartbeat");
		assertEquals(before + 1, sent.size());
		assertEquals("2026-12-31T02:20:05", known.getRuns().get("IMPORT_CATALOGUE").getAt());
		assertEquals("ERROR: no answer", known.getRuns().get("IMPORT_CATALOGUE").getStatus());
		assertEquals(0, pulls, "no order was made");
	}

	@Test
	@DisplayName("The documents waiting: completed and not in the ERP, one count per export; one that fails is left out")
	void waiting() {
		int number = 0;
		for (SynchronizationStatus erpStatus : SynchronizationStatus.values()) {
			for (TransactionStatus status : Arrays.asList(TransactionStatus.COMPLETED, TransactionStatus.PENDING)) {
				SalesHeader ticket = new SalesHeader();
				ticket.setSalesNumber("T" + ++number);
				ticket.setStatus(status);
				ticket.setSynchronizationStatus(erpStatus);
				context.getBean(SalesHeaderRepository.class).save(ticket);
				ReturnHeader back = new ReturnHeader();
				back.setReturnNumber("R" + number);
				back.setStatus(status);
				back.setSynchronizationStatus(erpStatus);
				context.getBean(ReturnHeaderRepository.class).save(back);
			}
			for (SessionStatus status : Arrays.asList(SessionStatus.TERMINATED, SessionStatus.OPENED)) {
				CashierSession session = new CashierSession();
				session.setSessionNumber("S" + ++number);
				session.setOpenedAt(LocalDateTime.now());
				session.setOpeningCash(0d);
				session.setStatus(status);
				session.setSynchronizationStatus(erpStatus);
				context.getBean(CashierSessionRepository.class).save(session);
			}
		}
		long expected = SynchronizationStatus.values().length - 1;
		assertEquals(expected, context.getBean(SalesHeaderRepository.class)
				.findByStatusAndSynchronizationStatusNot(TransactionStatus.COMPLETED, SynchronizationStatus.TOTALLY_SYNCHED).size());
		beat();
		beat();
		Map<String, Long> waiting = sent.get(1).getStoreJobs().getWaiting();
		assertEquals(expected, waiting.get("EXPORT_TICKETS"));
		assertEquals(expected, waiting.get("EXPORT_RETURNS"));
		assertEquals(expected, waiting.get("EXPORT_SESSIONS"));

		context.getBean(JdbcTemplate.class).execute("ALTER TABLE cashier_session RENAME TO elsewhere");
		beat();
		context.getBean(JdbcTemplate.class).execute("ALTER TABLE elsewhere RENAME TO cashier_session");
		assertEquals(Arrays.asList("EXPORT_RETURNS", "EXPORT_TICKETS"),
				new ArrayList<>(sent.get(2).getStoreJobs().getWaiting().keySet()));
	}

	@Test
	@DisplayName("An order: applied, one event per value, by the head office, told at once; the same one again changes nothing, and the"
			+ " store's own change after it stays")
	void anOrder() {
		beat();
		order("EXPORT_TICKETS.enabled", "true", "EXPORT_TICKETS.schedule", NIGHTLY);
		assertEquals(2, beat(), "the second tells the head office");
		ErpSyncJob tickets = job(ErpSyncJobType.EXPORT_TICKETS);
		assertTrue(tickets.getEnabled());
		assertEquals(NIGHTLY, tickets.getCronExpression());
		assertEquals(2, tickets.getNextRunAt().getHour());
		assertEquals("HEAD_OFFICE", tickets.getUpdatedBy());
		assertEquals(2, events().size(), events().toString());
		assertEquals("Tâche ERP « Envoi des tickets » changée par le headoffice : chaque heure, à la minute 0 → chaque jour à 02:20.",
				events().get(0));
		assertEquals("Tâche ERP « Envoi des tickets » changée par le headoffice : désactivée → activée.", events().get(1));
		assertEquals("true", known.getValues().get("EXPORT_TICKETS.enabled"));
		assertEquals(revision("EXPORT_TICKETS.enabled"), known.getReceived().get("EXPORT_TICKETS.enabled"));
		assertTrue(known.getRefused() == null || known.getRefused().isEmpty());

		// The store turns it off again; the head office's order comes back: its page twice, a start, its database restored
		service().change(tickets.getId(), null, null, false);
		handler.apply(everyOrder(), Collections.emptyList());
		start();
		context.getBean(DownCursorRepository.class).deleteAll();
		int before = pulls;
		beat();
		assertTrue(pulls > before);
		assertFalse(job(ErpSyncJobType.EXPORT_TICKETS).getEnabled());
		assertEquals(3, events().size(), events().toString());
		beat(); // after a start, the first answer says that the jobs are wanted
		assertEquals("false", known.getValues().get("EXPORT_TICKETS.enabled"));

		// The next order wins again
		order("EXPORT_TICKETS.enabled", "true");
		beat();
		assertTrue(job(ErpSyncJobType.EXPORT_TICKETS).getEnabled());
		assertEquals(4, events().size());
	}

	@Test
	@DisplayName("An order for what the job already is: no event, its next run stays, handled")
	void alreadySo() {
		beat();
		service().change(job(ErpSyncJobType.EXPORT_TICKETS).getId(), null, "0 */15 * * * *", true);
		LocalDateTime next = job(ErpSyncJobType.EXPORT_TICKETS).getNextRunAt();
		journal.rows.clear();
		order("EXPORT_TICKETS.enabled", "true", "EXPORT_TICKETS.schedule", "0 */15 * * * ?");
		beat();
		assertEquals(next, job(ErpSyncJobType.EXPORT_TICKETS).getNextRunAt());
		assertTrue(events().isEmpty());
		assertNotNull(known.getReceived().get("EXPORT_TICKETS.schedule"));
	}

	@Test
	@DisplayName("What cannot be applied is refused with its reason, nothing written, the others applied; not tried again")
	void refused() {
		beat();
		order("EXPORT_COUPONS.enabled", "true", "IMPORT_CUSTOMERS.enabled", "true", "EXPORT_TICKETS.schedule", "every day",
				"EXPORT_RETURNS.schedule", "0 0 0 30 2 *", "EXPORT_RETURNS.enabled", "yes", "IMPORT_CATALOGUE.enabled", "true");
		beat();
		assertEquals("UNKNOWN_JOB", refusal("EXPORT_COUPONS.enabled"));
		assertEquals("JOB_ABSENT", refusal("IMPORT_CUSTOMERS.enabled"));
		assertEquals("WRONG_SCHEDULE", refusal("EXPORT_TICKETS.schedule"));
		assertEquals("WRONG_SCHEDULE", refusal("EXPORT_RETURNS.schedule"));
		assertEquals("WRONG_VALUE", refusal("EXPORT_RETURNS.enabled"));
		assertNull(refusal("IMPORT_CATALOGUE.enabled"));
		assertTrue(job(ErpSyncJobType.IMPORT_CATALOGUE).getEnabled());
		assertEquals(HOURLY, job(ErpSyncJobType.EXPORT_TICKETS).getCronExpression());
		assertFalse(job(ErpSyncJobType.EXPORT_RETURNS).getEnabled());
		assertEquals(1, events().size());
		int before = pulls;
		assertEquals(1, beat());
		assertEquals(before, pulls);
	}

	@Test
	@DisplayName("The jobs its connector does nothing for are not told, and an order for one is refused; EMTOP's store tells them")
	void ignoredByTheConnector() {
		ErpSyncJob prices = new ErpSyncJob();
		prices.setJobType(ErpSyncJobType.IMPORT_SALES_PRICES_AND_DISCOUNTS);
		prices.setCronExpression(HOURLY);
		prices.setEnabled(false);
		prices.setCreatedAt(LocalDateTime.now().minusYears(1));
		table().save(prices);
		context.getBean(JdbcTemplate.class).update("UPDATE erp_sync_job SET created_at = ?", LocalDateTime.now().minusYears(1));
		connector = "zen";
		start();
		beat();
		order("IMPORT_SALES_PRICES_AND_DISCOUNTS.enabled", "true");
		beat();
		assertEquals(8, known.getValues().size(), known.getValues().toString());
		assertFalse(known.getValues().containsKey("IMPORT_SALES_PRICES_AND_DISCOUNTS.enabled"));
		assertEquals("JOB_ABSENT", refusal("IMPORT_SALES_PRICES_AND_DISCOUNTS.enabled"));
		assertFalse(job(ErpSyncJobType.IMPORT_SALES_PRICES_AND_DISCOUNTS).getEnabled());

		connector = "emtop";
		start();
		beat();
		order("IMPORT_SALES_PRICES_AND_DISCOUNTS.enabled", "true");
		beat();
		assertEquals("true", known.getValues().get("IMPORT_SALES_PRICES_AND_DISCOUNTS.enabled"));
		assertTrue(job(ErpSyncJobType.IMPORT_SALES_PRICES_AND_DISCOUNTS).getEnabled());
	}

	@Test
	@DisplayName("A store without an ERP says so, counts nothing, refuses an order")
	void withoutAnErp() {
		erp = false;
		start();
		beat();
		order("EXPORT_TICKETS.enabled", "true");
		beat();
		assertEquals(Boolean.FALSE, known.getErp());
		assertTrue(known.getValues().isEmpty());
		assertEquals("NO_ERP", refusal("EXPORT_TICKETS.enabled"));
		assertFalse(job(ErpSyncJobType.EXPORT_TICKETS).getEnabled());
		assertEquals(0, counts);
	}

	@Test
	@DisplayName("Not written for a technical cause: told, the page asked for again at each heartbeat, applied once it works")
	void technicalFailure() {
		beat();
		broken = true;
		order("EXPORT_TICKETS.enabled", "true");
		beat();
		assertFalse(job(ErpSyncJobType.EXPORT_TICKETS).getEnabled());
		beat();
		assertEquals("TECHNICAL_ERROR", refusal("EXPORT_TICKETS.enabled"));
		assertEquals(1, beat(), "told once while it stays");
		broken = false;
		beat();
		assertTrue(job(ErpSyncJobType.EXPORT_TICKETS).getEnabled());
		assertNull(refusal("EXPORT_TICKETS.enabled"));
		assertEquals(1, events().size());
	}

	@Test
	@DisplayName("Head office not reachable: the store's page works; back, its last order arrives once")
	void offline() {
		beat();
		offline = true;
		order("EXPORT_TICKETS.schedule", "0 5 * * * *");
		order("EXPORT_TICKETS.schedule", NIGHTLY);
		assertEquals(1, beat());
		service().change(job(ErpSyncJobType.EXPORT_TICKETS).getId(), null, null, true);
		assertTrue(job(ErpSyncJobType.EXPORT_TICKETS).getEnabled());
		assertEquals(HOURLY, job(ErpSyncJobType.EXPORT_TICKETS).getCronExpression());
		offline = false;
		beat();
		assertEquals(NIGHTLY, job(ErpSyncJobType.EXPORT_TICKETS).getCronExpression());
		assertTrue(job(ErpSyncJobType.EXPORT_TICKETS).getEnabled(), "the store's own change stays");
		assertEquals(2, events().size(), events().toString());
	}

	@Test
	@DisplayName("A head office of before, or its switch off: nothing asked, told, counted or pulled; the jobs stay, also when it stops")
	void olderHeadOffice() {
		older = true;
		order("EXPORT_TICKETS.enabled", "true");
		beat();
		beat();
		assertNull(sent.get(1).getStoreJobs());
		assertFalse(bodies.get(1).contains("storeJobs"));
		older = false;
		beat();
		assertTrue(job(ErpSyncJobType.EXPORT_TICKETS).getEnabled(), "nothing is lost");
		older = true;
		beat();
		int before = counts;
		beat();
		assertNull(sent.get(sent.size() - 1).getStoreJobs());
		assertEquals(before, counts);
		assertTrue(job(ErpSyncJobType.EXPORT_TICKETS).getEnabled());
	}

	@Test
	@DisplayName("A store of before: its heartbeat has no jobs and it ignores the answer's part; upgraded, it gets the orders made"
			+ " meanwhile")
	void olderStore() {
		ReflectionTestUtils.setField(heartbeat, "storeJobs", null);
		ReflectionTestUtils.setField(ReflectionTestUtils.getField(heartbeat, "client"), "storeJobs", null);
		order("EXPORT_TICKETS.enabled", "true");
		beat();
		beat();
		assertNull(known);
		assertEquals(0, pulls);
		start();
		beat();
		assertTrue(job(ErpSyncJobType.EXPORT_TICKETS).getEnabled());
		assertNotNull(known);
	}

	@Test
	@DisplayName("From the head office's API: a schedule, then an export refused until it is confirmed with its real number of tickets;"
			+ " applied, shown so; changed by the store since: shown different; sent again: applied again")
	void fromTheApi() {
		SalesHeader ticket = new SalesHeader();
		ticket.setSalesNumber("API1");
		ticket.setStatus(TransactionStatus.COMPLETED);
		ticket.setSynchronizationStatus(SynchronizationStatus.NOT_SYNCHED);
		context.getBean(SalesHeaderRepository.class).save(ticket);
		HoStoreJobAPI api = office.getBean(HoStoreJobAPI.class);
		beat();
		beat();
		assertEquals("UP_TO_DATE", shown().get("state").asText());
		assertTrue(shown().get("memory").get("usedMb").asLong() > 0);

		assertEquals(200, api.schedule("EXPORT_TICKETS", form(null, NIGHTLY, false)).getStatusCodeValue());
		assertEquals("WAITING", shown("EXPORT_TICKETS", "scheduleOrder"));
		beat();
		assertEquals("APPLIED", shown("EXPORT_TICKETS", "scheduleOrder"));
		assertNull(shown("EXPORT_TICKETS", "enabledOrder"));
		assertEquals(NIGHTLY, job(ErpSyncJobType.EXPORT_TICKETS).getCronExpression());
		assertFalse(job(ErpSyncJobType.EXPORT_TICKETS).getEnabled(), "its schedule alone");

		JsonNode refused = JSON.valueToTree(api.enabled("EXPORT_TICKETS", form(true, null, false)).getBody());
		assertEquals("CONFIRM_EXPORT", refused.get("code").asText());
		assertEquals(1, refused.get("params").get("documents").asInt());
		beat();
		assertFalse(job(ErpSyncJobType.EXPORT_TICKETS).getEnabled());
		assertEquals(200, api.enabled("EXPORT_TICKETS", form(true, null, true)).getStatusCodeValue());
		beat();
		assertTrue(job(ErpSyncJobType.EXPORT_TICKETS).getEnabled());
		assertEquals("UP_TO_DATE", shown().get("state").asText());

		service().change(job(ErpSyncJobType.EXPORT_TICKETS).getId(), null, HOURLY, false);
		beat();
		assertEquals("DIFFERENT", shown("EXPORT_TICKETS", "scheduleOrder"));
		assertEquals("DIFFERENT", shown().get("state").asText());
		assertEquals(200, api.scheduleAgain("EXPORT_TICKETS", form(null, null, false)).getStatusCodeValue());
		beat();
		assertEquals(NIGHTLY, job(ErpSyncJobType.EXPORT_TICKETS).getCronExpression());
		assertFalse(job(ErpSyncJobType.EXPORT_TICKETS).getEnabled(), "on or off was not sent again");
		assertEquals("APPLIED", shown("EXPORT_TICKETS", "scheduleOrder"));
	}

	@Test
	@DisplayName("A database made again gets every order of before and applies none: no export starts by itself; one sent after does")
	void emptyDatabase() throws Exception {
		order("EXPORT_TICKETS.enabled", "true", "EXPORT_TICKETS.schedule", "0 */5 * * * *");
		beat();
		assertTrue(job(ErpSyncJobType.EXPORT_TICKETS).getEnabled());
		journal.rows.clear();
		Thread.sleep(5);

		newDatabase();
		beat();
		for (ErpSyncJob job : table().findAll()) {
			assertFalse(job.getEnabled(), job.getJobType().name());
			assertEquals(HOURLY, job.getCronExpression());
			assertNull(job.getNextRunAt());
		}
		assertTrue(events().isEmpty());
		beat();
		assertEquals("NEW_DATABASE", refusal("EXPORT_TICKETS.enabled"));
		assertEquals("NEW_DATABASE", refusal("EXPORT_TICKETS.schedule"));

		Thread.sleep(5);
		order("EXPORT_TICKETS.enabled", "true");
		beat();
		assertTrue(job(ErpSyncJobType.EXPORT_TICKETS).getEnabled());
		assertNull(refusal("EXPORT_TICKETS.enabled"));
	}
}
