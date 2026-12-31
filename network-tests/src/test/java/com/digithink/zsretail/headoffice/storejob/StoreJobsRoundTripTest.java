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
import com.digithink.zsretail.core.erp.service.ErpSyncJobService;
import com.digithink.zsretail.core.eventlog.model.EventLogEntry;
import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.link.dto.CopiesDownAnswerDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatAnswerDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.link.dto.StoreSettingDTO;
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
import com.digithink.zsretail.headoffice.service.CopiesDownFeed;
import com.digithink.zsretail.headoffice.service.DownDomainProvider;
import com.digithink.zsretail.headoffice.service.StoreTargets;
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
import com.digithink.zsretail.store.holink.service.CopiesDownPuller;
import com.digithink.zsretail.store.holink.service.DownRecordLog;
import com.digithink.zsretail.store.holink.service.HeadOfficeLinkStatus;
import com.digithink.zsretail.store.holink.service.LinkExchangeLog;
import com.digithink.zsretail.store.holink.service.StoreJobsDownHandler;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.14.0, step 2: the ERP jobs of a store told to its head office, and the head office's orders applied. The store is real, on its
 * own H2 database: heartbeat, puller, handler, the jobs' service and its events, the exports' counts. Of the head office, the feed is
 * real; the orders and the heartbeat's answer are this test's (its tables are step 3).
 */
class StoreJobsRoundTripTest {

	private static final ObjectMapper JSON = new ObjectMapper();
	private static final String HOURLY = "0 0 * * * *";
	private static final String NIGHTLY = "0 20 2 * * *";

	/** The head office's orders, one row per code. */
	static class Orders implements DownDomainProvider {
		private final Map<String, StoreSettingDTO> rows = new LinkedHashMap<>();

		@Override
		public DataDomain getDomain() {
			return DataDomain.STORE_JOBS;
		}

		@Override
		public Map<String, JsonNode> load(Store store, List<String> codes) {
			return codes.stream().filter(rows::containsKey).collect(Collectors.toMap(code -> code, code -> JSON.valueToTree(rows.get(code))));
		}

		@Override
		public Map<String, StoreTargets> currentTargets() {
			return rows.keySet().stream().collect(Collectors.toMap(code -> code, code -> StoreTargets.all()));
		}
	}

	private static final Orders orders = new Orders();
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
	private boolean broken;
	private String mark;
	private HeadOfficeHeartbeatDTO.StoreJobs known;
	private StoreJobsDownHandler handler;
	private HeartbeatJob heartbeat;

	@BeforeAll
	static void open() {
		Map<String, Object> file = new HashMap<>();
		file.put("node.type", "HEAD_OFFICE");
		file.put("headoffice.supply.source", "NONE");
		office = JpaContext.start("jobs_office" + unique(), "headoffice", file, orders, CopiesDownFeed.class);
		file = new HashMap<>();
		file.put("node.type", "STORE");
		file.put("headoffice.url", "http://ho/api");
		file.put("headoffice.api-key", "k");
		context = JpaContext.start("jobs_store" + unique(), "store", file, mock(CurrentUserProvider.class), new AdminEvents(journal.eventLog()),
				ErpSyncJobService.class, DownRecordLog.class);
	}

	@BeforeEach
	void setUp() {
		orders.rows.clear();
		journal.rows.clear();
		empty(office, "ho_down_change", "ho_down_sequence");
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
		MockEnvironment environment = new MockEnvironment().withProperty("node.type", "STORE")
				.withProperty("headoffice.url", "http://ho/api").withProperty("headoffice.api-key", "k");
		ApplicationModeService mode = TestModes.of(erp ? TestModes.erpOwners(environment) : environment);
		ErpSyncJobService service = mock(ErpSyncJobService.class); // the real one behind it, unless "broken"
		doAnswer(call -> {
			if (broken) {
				throw new IllegalArgumentException("deadlock");
			}
			return service().changeByHeadOffice(call.getArgument(0), call.getArgument(1), call.getArgument(2));
		}).when(service).changeByHeadOffice(any(), any(), any());
		handler = new StoreJobsDownHandler(table(), service, new StaticListableBeanFactory(exports).getBeanProvider(ErpExportJob.class), mode,
				true, context.getBean(DownRecordLog.class), context.getBean(DownRecordRepository.class),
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
							mark = known.getMark();
						}
						answer.setStoreJobs(new HeadOfficeHeartbeatAnswerDTO.StoreSettings(
								office.getBean(CopiesDownFeed.class).lastVersion(DataDomain.STORE_JOBS), mark));
					}
					return withSuccess(JSON.writeValueAsString(answer), MediaType.APPLICATION_JSON).createResponse(request);
				});
		GeneralSetupService setup = mock(GeneralSetupService.class);
		when(setup.findValueByCode("DEFAULT_LOCATION")).thenReturn("S1");
		HeadOfficeClient real = spy(new HeadOfficeClient(rest, setup, "http://ho/api", "k", "3.14.0", mode));
		ReflectionTestUtils.setField(real, "storeJobs", provider(handler, StoreJobsDownHandler.class));
		Store store = new Store();
		store.setId(1L);
		store.setCode("S1");
		doAnswer(call -> {
			if (offline) {
				return PullAnswer.failed(HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "connection refused"));
			}
			pulls++;
			CopiesDownAnswerDTO page = office.getBean(CopiesDownFeed.class).pull(store, "store_jobs", call.getArgument(1), call.getArgument(2));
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

	/** An order at the head office: code, value, code, value... together. */
	private void order(String... pairs) {
		new TransactionTemplate(office.getBean(PlatformTransactionManager.class)).executeWithoutResult(status -> {
			for (int i = 0; i < pairs.length; i += 2) {
				StoreSettingDTO before = orders.rows.get(pairs[i]);
				orders.rows.put(pairs[i], new StoreSettingDTO(pairs[i], pairs[i + 1],
						Math.max(before == null ? 0 : before.getRevision() + 1, System.currentTimeMillis())));
				office.getBean(CopiesDownFeed.class).recordChange(DataDomain.STORE_JOBS, pairs[i], StoreTargets.all());
			}
		});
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
		assertEquals(orders.rows.get("EXPORT_TICKETS.enabled").getRevision(), known.getReceived().get("EXPORT_TICKETS.enabled"));
		assertTrue(known.getRefused() == null || known.getRefused().isEmpty());

		// The store turns it off again; the head office's order comes back: its page twice, a start, its database restored
		service().change(tickets.getId(), null, null, false);
		handler.apply(orders.rows.values().stream().<JsonNode>map(JSON::valueToTree).collect(Collectors.toList()), Collections.emptyList());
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
