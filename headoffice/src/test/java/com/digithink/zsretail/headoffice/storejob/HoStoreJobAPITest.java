package com.digithink.zsretail.headoffice.storejob;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.ResponseEntity;

import com.digithink.zsretail.core.link.dto.CopiesDownAnswerDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.support.JpaContext;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.service.ChangeFilter;
import com.digithink.zsretail.headoffice.service.CopiesDownFeed;
import com.digithink.zsretail.headoffice.storejob.HoStoreJobActions.Form;
import com.digithink.zsretail.headoffice.storejob.repository.HoStoreJobChangeRepository;
import com.digithink.zsretail.headoffice.storejob.repository.HoStoreJobOrderRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * 3.14.0, step 3: the head office's side of the ERP jobs of its stores, on its real tables; the stores are what their heartbeats tell.
 * With real stores: StoreJobsRoundTripTest (network-tests).
 */
class HoStoreJobAPITest {

	private static final ObjectMapper JSON = new ObjectMapper().registerModule(new JavaTimeModule());
	private static final String HOURLY = "0 0 * * * *";
	private static final String NIGHTLY = "0 20 2 * * *";

	private final CurrentUserProvider users = mock(CurrentUserProvider.class);
	private AnnotationConfigApplicationContext office;
	private int marks;

	@BeforeEach
	void setUp() {
		when(users.getCurrentUserName()).thenReturn("zen");
		when(users.currentUserHasPermission(anyString())).thenReturn(true);
		Map<String, Object> file = new HashMap<>();
		file.put("node.type", "HEAD_OFFICE");
		file.put("headoffice.supply.source", "NONE");
		file.put("storejobs.enabled", "true");
		office = JpaContext.start("store_jobs_api", "headoffice", file, users, CopiesDownFeed.class, HoStoreJobs.class,
				HoStoreJobActions.class, HoStoreJobHistory.class, HoStoreJobAPI.class);
	}

	@AfterEach
	void tearDown() {
		office.getBean(org.springframework.jdbc.core.JdbcTemplate.class).execute("SHUTDOWN");
		office.close();
	}

	// ─── The stores ──────────────────────────────────────────────────

	private Store store(String code, String version) {
		Store store = new Store();
		store.setCode(code);
		store.setName("Store " + code);
		store.setApiKeyHash("hash");
		store.setAppVersion(version);
		store.setLastContact(version == null ? null : LocalDateTime.now());
		return office.getBean(StoreRepository.class).save(store);
	}

	/** A store of 3.14.0 with a catalogue import on every hour and the three exports, off. */
	private Store open(String code, long tickets) {
		Store store = store(code, "3.14.0");
		tell(store, values("IMPORT_CATALOGUE", true, "EXPORT_TICKETS", false, "EXPORT_RETURNS", false, "EXPORT_SESSIONS", false), tickets);
		return store;
	}

	/** job, on or off, job... each every hour. */
	private static Map<String, String> values(Object... jobs) {
		Map<String, String> values = new TreeMap<>();
		for (int i = 0; i < jobs.length; i += 2) {
			values.put(jobs[i] + ".enabled", String.valueOf(jobs[i + 1]));
			values.put(jobs[i] + ".schedule", HOURLY);
		}
		return values;
	}

	private HeadOfficeHeartbeatDTO.StoreJobs told(Map<String, String> values) {
		HeadOfficeHeartbeatDTO.StoreJobs told = new HeadOfficeHeartbeatDTO.StoreJobs();
		told.setMark("mark" + ++marks);
		told.setValues(values);
		told.setErp(true);
		told.setSchedulerOn(true);
		told.setReceived(new TreeMap<>());
		told.setRefused(new TreeMap<>());
		told.setRuns(Collections.singletonMap("IMPORT_CATALOGUE", new HeadOfficeHeartbeatDTO.JobRun("2026-12-31T02:20:05", "ERROR: no answer")));
		return told;
	}

	private void tell(Store store, Map<String, String> values, long tickets) {
		HeadOfficeHeartbeatDTO.StoreJobs told = told(values);
		told.setWaiting(Collections.singletonMap("EXPORT_TICKETS", tickets));
		jobs().reported(store.getId(), told, new HeadOfficeHeartbeatDTO.Memory(512, 2048L));
	}

	/** What the store would pull from the beginning: code to value. */
	private Map<String, String> pulled(Store store) {
		CopiesDownAnswerDTO page = office.getBean(CopiesDownFeed.class).pull(store, "STORE_JOBS", null, null);
		return page.getRecords().stream().collect(Collectors.toMap(one -> one.get("code").asText(), one -> one.get("value").asText(),
				(a, b) -> b, TreeMap::new));
	}

	private long revision(Store store, String code) {
		return office.getBean(HoStoreJobOrderRepository.class).findByStoreIdAndCodeIn(store.getId(), Collections.singleton(code)).get(0)
				.getRevision();
	}

	// ─── The head office ─────────────────────────────────────────────

	private HoStoreJobs jobs() {
		return office.getBean(HoStoreJobs.class);
	}

	private HoStoreJobAPI api() {
		return office.getBean(HoStoreJobAPI.class);
	}

	private static Form to(Store store) {
		Form form = new Form();
		form.setStoreId(store.getId());
		return form;
	}

	private static Form toAll() {
		Form form = new Form();
		form.setAllStores(true);
		return form;
	}

	private static Form on(Form form, boolean on) {
		form.setEnabled(on);
		return form;
	}

	private static Form at(Form form, String schedule) {
		form.setSchedule(schedule);
		return form;
	}

	private static Form confirmed(Form form) {
		form.setConfirmed(true);
		return form;
	}

	/** The answer as the page gets it, after a check of its status. */
	private static JsonNode ok(ResponseEntity<?> answer) {
		assertEquals(200, answer.getStatusCodeValue(), String.valueOf(answer.getBody()));
		return JSON.valueToTree(answer.getBody());
	}

	private static String refused(ResponseEntity<?> answer) {
		return answer.getStatusCodeValue() + " " + JSON.valueToTree(answer.getBody()).get("code").asText();
	}

	private JsonNode shown(Store store) {
		for (JsonNode one : ok(api().list())) {
			if (one.get("storeId").asLong() == store.getId()) {
				return one;
			}
		}
		throw new AssertionError(store.getCode());
	}

	private JsonNode job(Store store, String job) {
		for (JsonNode one : shown(store).get("jobs")) {
			if (one.get("job").asText().equals(job)) {
				return one;
			}
		}
		return null;
	}

	/** "S1 0 20 2 * * *, S2 ..." */
	private static String sent(JsonNode answer) {
		StringBuilder text = new StringBuilder();
		for (JsonNode line : answer.get(answer.has("sent") ? "sent" : "stores")) {
			text.append(text.length() == 0 ? "" : ", ").append(line.get("code").asText());
			line.get("values").forEach(value -> text.append(' ').append(value.asText()));
		}
		return text.toString();
	}

	private JsonNode history(String job, String store, ChangeFilter filter) {
		return ok(api().history(0, 50, job, store, filter));
	}

	private long actions() {
		return office.getBean(HoStoreJobChangeRepository.class).count();
	}

	// ─── Tests ───────────────────────────────────────────────────────

	@Test
	@DisplayName("Read: each store's jobs, last run, documents waiting and memory; a heartbeat with the documents alone keeps the jobs; a"
			+ " store that cannot tell says why; nothing is sent by itself")
	void read() {
		Store one = open("S1", 5);
		store("S2", null);
		store("S3", "3.13.1");
		store("S4", "3.14.0");
		Store noErp = store("S5", "3.14.0");
		HeadOfficeHeartbeatDTO.StoreJobs without = told(new TreeMap<>());
		without.setErp(false);
		jobs().reported(noErp.getId(), without, null);

		List<String> states = Arrays.asList("UP_TO_DATE", "NOT_CONNECTED", "TOO_OLD", "NOT_TOLD", "NO_ERP");
		JsonNode list = ok(api().list());
		for (int i = 0; i < states.size(); i++) {
			assertEquals("S" + (i + 1), list.get(i).get("code").asText());
			assertEquals(states.get(i), list.get(i).get("state").asText());
		}
		JsonNode catalogue = job(one, "IMPORT_CATALOGUE");
		assertTrue(catalogue.get("enabled").asBoolean());
		assertEquals(HOURLY, catalogue.get("schedule").asText());
		assertEquals("2026-12-31T02:20:05", catalogue.get("lastRunAt").asText());
		assertEquals("ERROR: no answer", catalogue.get("lastStatus").asText());
		assertFalse(catalogue.get("export").asBoolean());
		assertTrue(catalogue.get("enabledOrder").isNull());
		assertEquals(5, job(one, "EXPORT_TICKETS").get("waiting").asInt());
		assertTrue(job(one, "EXPORT_RETURNS").get("waiting").isNull(), "not counted by the store");
		assertNull(job(one, "IMPORT_CUSTOMERS"), "this store has none");
		assertEquals(512, shown(one).get("memory").get("usedMb").asInt());
		assertTrue(shown(one).get("schedulerOn").asBoolean());
		String mark = jobs().answer(one.getId()).getMark();

		HeadOfficeHeartbeatDTO.StoreJobs waiting = new HeadOfficeHeartbeatDTO.StoreJobs();
		waiting.setWaiting(Collections.singletonMap("EXPORT_TICKETS", 9L));
		jobs().reported(one.getId(), waiting, new HeadOfficeHeartbeatDTO.Memory(700, null));
		assertEquals(9, job(one, "EXPORT_TICKETS").get("waiting").asInt());
		assertEquals(HOURLY, job(one, "IMPORT_CATALOGUE").get("schedule").asText());
		assertEquals(700, shown(one).get("memory").get("usedMb").asInt());
		assertTrue(shown(one).get("memory").get("maxMb").isNull());
		assertEquals(mark, jobs().answer(one.getId()).getMark());

		assertNull(jobs().answer(one.getId()).getVersion());
		assertTrue(pulled(one).isEmpty());
		assertEquals(0, actions());
	}

	@Test
	@DisplayName("A store that told its memory only: no mark, it is asked for its jobs; a store of before: nothing kept")
	void memoryOnly() {
		Store one = store("S1", "3.14.0");
		jobs().reported(one.getId(), null, new HeadOfficeHeartbeatDTO.Memory(512, 2048L));
		assertNull(jobs().answer(one.getId()).getMark());
		assertEquals("NOT_TOLD", shown(one).get("state").asText());
		assertEquals(512, shown(one).get("memory").get("usedMb").asInt());
		Store before = store("S2", "3.13.1");
		jobs().reported(before.getId(), null, null);
		assertTrue(shown(before).get("memory").isNull());
	}

	@Test
	@DisplayName("One store: it alone receives the order; on or off and the schedule are two orders; applied, changed since, refused")
	void oneStore() {
		Store one = open("S1", 0);
		Store two = open("S2", 0);
		JsonNode answer = ok(api().schedule("IMPORT_CATALOGUE", at(to(one), NIGHTLY)));
		assertEquals("S1 " + NIGHTLY, sent(answer));
		assertEquals(0, answer.get("skipped").size());
		assertEquals(Collections.singletonMap("IMPORT_CATALOGUE.schedule", NIGHTLY), pulled(one), "on or off is not in it");
		assertTrue(pulled(two).isEmpty());
		assertEquals("WAITING", shown(one).get("state").asText());
		assertEquals("WAITING", job(one, "IMPORT_CATALOGUE").get("scheduleOrder").get("state").asText());
		assertEquals("zen", job(one, "IMPORT_CATALOGUE").get("scheduleOrder").get("sentBy").asText());
		assertEquals("UP_TO_DATE", shown(two).get("state").asText());

		Map<String, String> values = values("IMPORT_CATALOGUE", true);
		values.put("IMPORT_CATALOGUE.schedule", "0 20 2 * * ?"); // the same hour
		tell(one, values, 0);
		assertEquals("APPLIED", job(one, "IMPORT_CATALOGUE").get("scheduleOrder").get("state").asText());

		HeadOfficeHeartbeatDTO.StoreJobs changed = told(values("IMPORT_CATALOGUE", true));
		changed.getReceived().put("IMPORT_CATALOGUE.schedule", revision(one, "IMPORT_CATALOGUE.schedule"));
		jobs().reported(one.getId(), changed, null);
		assertEquals("DIFFERENT", shown(one).get("state").asText());

		changed = told(values("IMPORT_CATALOGUE", true));
		changed.getReceived().put("IMPORT_CATALOGUE.schedule", revision(one, "IMPORT_CATALOGUE.schedule"));
		changed.getRefused().put("IMPORT_CATALOGUE.schedule", new HeadOfficeHeartbeatDTO.Refusal("NEW_DATABASE", "made before", null));
		jobs().reported(one.getId(), changed, null);
		assertEquals("REFUSED", shown(one).get("state").asText());
		assertEquals("NEW_DATABASE", job(one, "IMPORT_CATALOGUE").get("scheduleOrder").get("reason").asText());

		ok(api().enabled("IMPORT_CATALOGUE", on(to(one), false)));
		assertEquals("false", pulled(one).get("IMPORT_CATALOGUE.enabled"));
		assertEquals(NIGHTLY, pulled(one).get("IMPORT_CATALOGUE.schedule"));
	}

	@Test
	@DisplayName("Every store: the active ones that have the job, an hour of the day with its gap, an hourly one spread over the hour; the"
			+ " others named with their reason, an inactive one not at all; the history has the hour of each")
	void everyStore() {
		Store one = open("S1", 0);
		Store two = open("S2", 0);
		Store three = open("S3", 0);
		store("S4", "3.13.1");
		tell(store("S5", "3.14.0"), values("EXPORT_TICKETS", false), 0);
		Store closed = open("S6", 0);
		closed.setActive(false);
		office.getBean(StoreRepository.class).save(closed);

		JsonNode answer = ok(api().schedule("IMPORT_CATALOGUE", at(toAll(), "0 45 23 * * *")));
		assertEquals("S1 0 45 23 * * *, S2 0 55 23 * * *, S3 0 5 0 * * *", sent(answer));
		assertEquals("S4 TOO_OLD S5 JOB_ABSENT", skipped(answer.get("skipped")));
		assertEquals("0 55 23 * * *", pulled(two).get("IMPORT_CATALOGUE.schedule"));
		assertTrue(pulled(closed).isEmpty());

		Form hour = at(toAll(), NIGHTLY);
		hour.setGapMinutes(30);
		assertEquals("S1 0 20 2 * * *, S2 0 50 2 * * *, S3 0 20 3 * * *", sent(ok(api().schedule("IMPORT_CATALOGUE", hour))));
		assertEquals("S1 0 0 * * * *, S2 0 20 * * * *, S3 0 40 * * * *",
				sent(ok(api().schedule("IMPORT_CATALOGUE", at(toAll(), HOURLY)))));
		assertEquals("0 40 * * * *", pulled(three).get("IMPORT_CATALOGUE.schedule"));
		assertEquals("0 0 * * * *", pulled(one).get("IMPORT_CATALOGUE.schedule"));

		JsonNode rows = history(null, null, new ChangeFilter()).get("rows");
		assertEquals(3, rows.size(), "one line per action");
		assertEquals("S1 0 0 * * * *, S2 0 20 * * * *, S3 0 40 * * * *", sent(rows.get(0)));
		assertTrue(rows.get(0).get("gapMinutes").isNull());
		assertEquals(30, rows.get(1).get("gapMinutes").asInt());
		assertEquals(NIGHTLY, rows.get(1).get("schedule").asText());
		assertEquals("SCHEDULED", rows.get(1).get("action").asText());
		assertEquals("IMPORT_CATALOGUE", rows.get(1).get("job").asText());
		assertEquals("zen", rows.get(1).get("changedBy").asText());
		assertEquals("Store S2", rows.get(1).get("stores").get(1).get("name").asText());
		assertEquals("409 NO_STORE", refused(api().enabled("IMPORT_CUSTOMERS", on(toAll(), true))));
	}

	private static String skipped(JsonNode stores) {
		StringBuilder text = new StringBuilder();
		stores.forEach(store -> text.append(text.length() == 0 ? "" : " ").append(store.get("code").asText()).append(' ')
				.append(store.get("reason").asText()));
		return text.toString();
	}

	@Test
	@DisplayName("An export is turned on only once confirmed: refused before, with the stores and their documents, nothing sent nor"
			+ " written; for one store, for all, and when it is sent again. Off, or its schedule: no question")
	void confirmation() {
		Store one = open("S1", 25);
		Store two = open("S2", 7);
		ok(api().schedule("EXPORT_TICKETS", at(to(two), NIGHTLY)));
		long before = actions();

		ResponseEntity<?> answer = api().enabled("EXPORT_TICKETS", on(toAll(), true));
		assertEquals("409 CONFIRM_EXPORT", refused(answer));
		JsonNode params = JSON.valueToTree(answer.getBody()).get("params");
		assertEquals(32, params.get("documents").asInt());
		assertEquals("EXPORT_TICKETS", params.get("job").asText());
		assertEquals("S1", params.get("stores").get(0).get("code").asText());
		assertEquals(25, params.get("stores").get(0).get("waiting").asInt());
		assertEquals(HOURLY, params.get("stores").get(0).get("schedule").asText());
		assertFalse(params.get("stores").get(0).get("enabled").asBoolean());
		assertFalse(params.get("stores").get(0).get("waitingAt").isNull());
		assertEquals(NIGHTLY, params.get("stores").get(1).get("schedule").asText(), "the one on its way");
		Form no = on(to(one), true);
		no.setConfirmed(false);
		assertEquals("409 CONFIRM_EXPORT", refused(api().enabled("EXPORT_TICKETS", no)));
		assertEquals("409 CONFIRM_EXPORT", refused(api().enabled("EXPORT_RETURNS", on(to(one), true))), "documents not counted");
		assertTrue(pulled(one).isEmpty());
		assertEquals(before, actions());

		ok(api().enabled("EXPORT_TICKETS", confirmed(on(toAll(), true))));
		assertEquals("true", pulled(one).get("EXPORT_TICKETS.enabled"));
		JsonNode row = history(null, null, new ChangeFilter()).get("rows").get(0);
		assertEquals("SWITCHED_ON", row.get("action").asText());
		assertEquals(25, row.get("stores").get(0).get("waiting").asInt());

		assertEquals("409 CONFIRM_EXPORT", refused(api().enabledAgain("EXPORT_TICKETS", to(one))));
		ok(api().enabledAgain("EXPORT_TICKETS", confirmed(to(one))));
		ok(api().scheduleAgain("EXPORT_TICKETS", to(two)));
		ok(api().enabled("EXPORT_TICKETS", on(toAll(), false)));
		ok(api().enabledAgain("EXPORT_TICKETS", toAll()));
	}

	@Test
	@DisplayName("An export turned on with a schedule that does not come in the next 24 hours: the preview and the confirmation say when it"
			+ " does; the schedule sent before it counts; the history does not keep it")
	void notBefore() {
		LocalDateTime now = LocalDateTime.of(2027, 1, 1, 10, 0);
		assertEquals("2028-01-01T00:00", HoStoreJobActions.notBefore("0 0 0 1 1 *", now));
		assertEquals("2027-01-03T02:20", HoStoreJobActions.notBefore("0 20 2 * * 0", now));
		for (String soon : Arrays.asList(HOURLY, NIGHTLY, "0 */15 * * * *", "0 0 */12 * * *", "0 0 10 * * *")) {
			assertNull(HoStoreJobActions.notBefore(soon, now), soon);
		}

		LocalDateTime day = LocalDateTime.now().plusDays(10).toLocalDate().atStartOfDay();
		Store late = store("S1", "3.14.0");
		Map<String, String> values = values("EXPORT_TICKETS", false);
		values.put("EXPORT_TICKETS.schedule", "0 0 0 " + day.getDayOfMonth() + " " + day.getMonthValue() + " *");
		tell(late, values, 7);
		open("S2", 5);
		Form form = on(toAll(), true);
		form.setPreview(true);
		JsonNode sent = ok(api().enabled("EXPORT_TICKETS", form)).get("sent");
		assertEquals(day.toString(), sent.get(0).get("notBefore").asText());
		assertEquals(7, sent.get(0).get("waiting").asInt());
		assertFalse(sent.get(1).has("notBefore"), "every hour");
		JsonNode stores = JSON.valueToTree(api().enabled("EXPORT_TICKETS", on(toAll(), true)).getBody()).get("params").get("stores");
		assertEquals(day.toString(), stores.get(0).get("notBefore").asText());
		assertTrue(stores.get(1).get("notBefore").isNull());

		ok(api().enabled("EXPORT_TICKETS", confirmed(on(toAll(), true))));
		assertFalse(history(null, null, new ChangeFilter()).get("rows").get(0).get("stores").get(0).has("notBefore"));

		ok(api().schedule("EXPORT_TICKETS", at(to(late), HOURLY)));
		form = on(to(late), true);
		form.setPreview(true);
		assertFalse(ok(api().enabled("EXPORT_TICKETS", form)).get("sent").get(0).has("notBefore"), "its new schedule is on its way");
	}

	@Test
	@DisplayName("A preview sends nothing: the hour of each store and who is left out, an export without a confirmation; then refused when"
			+ " the stores are not those shown any more")
	void preview() {
		Store one = open("S1", 25);
		Store two = open("S2", 7);
		store("S3", "3.13.1");
		Form form = at(toAll(), NIGHTLY);
		form.setPreview(true);
		JsonNode answer = ok(api().schedule("IMPORT_CATALOGUE", form));
		assertEquals("S1 0 20 2 * * *, S2 0 30 2 * * *", sent(answer));
		assertEquals("S3 TOO_OLD", skipped(answer.get("skipped")));
		Form export = on(toAll(), true);
		export.setPreview(true);
		answer = ok(api().enabled("EXPORT_TICKETS", export));
		assertEquals(25, answer.get("sent").get(0).get("waiting").asInt());
		form = to(two);
		form.setFromStoreId(one.getId());
		form.setPreview(true);
		assertEquals(1, ok(api().copy(form)).get("sent").size());
		form = at(toAll(), "every day");
		form.setPreview(true);
		assertEquals("400 WRONG_SCHEDULE", refused(api().schedule("IMPORT_CATALOGUE", form)), "refused as it would be");
		assertTrue(pulled(one).isEmpty());
		assertEquals(0, actions());

		Form shown = at(toAll(), NIGHTLY);
		shown.setShownStoreIds(Arrays.asList(two.getId(), one.getId()));
		Store late = open("S4", 3);
		assertEquals("409 STORES_CHANGED", refused(api().schedule("IMPORT_CATALOGUE", shown)));
		export = confirmed(on(toAll(), true));
		export.setShownStoreIds(Arrays.asList(one.getId(), two.getId()));
		assertEquals("409 STORES_CHANGED", refused(api().enabled("EXPORT_TICKETS", export)), "confirmed for two stores, not for a third");
		assertEquals(0, actions());
		shown.setShownStoreIds(Arrays.asList(one.getId(), two.getId(), late.getId()));
		ok(api().schedule("IMPORT_CATALOGUE", shown));
		assertEquals(1, actions());
	}

	@Test
	@DisplayName("Sent again: a new order with the last value of each store, for the stores that had one")
	void sentAgain() {
		Store one = open("S1", 0);
		Store two = open("S2", 0);
		Store three = open("S3", 0);
		assertEquals("409 NEVER_SENT", refused(api().scheduleAgain("IMPORT_CATALOGUE", to(one))));
		assertEquals("409 NO_STORE", refused(api().scheduleAgain("IMPORT_CATALOGUE", toAll())));
		ok(api().schedule("IMPORT_CATALOGUE", at(to(one), NIGHTLY)));
		ok(api().schedule("IMPORT_CATALOGUE", at(to(two), "0 5 4 * * *")));
		long revision = revision(one, "IMPORT_CATALOGUE.schedule");
		long version = office.getBean(CopiesDownFeed.class).lastVersion(DataDomain.STORE_JOBS);

		JsonNode answer = ok(api().scheduleAgain("IMPORT_CATALOGUE", toAll()));
		assertEquals("S1 " + NIGHTLY + ", S2 0 5 4 * * *", sent(answer));
		assertEquals("S3 NEVER_SENT", skipped(answer.get("skipped")));
		assertTrue(revision(one, "IMPORT_CATALOGUE.schedule") > revision);
		assertTrue(jobs().answer(one.getId()).getVersion() > version);
		assertTrue(pulled(three).isEmpty());
		assertEquals("SENT_AGAIN", history(null, null, new ChangeFilter()).get("rows").get(0).get("action").asText());
		assertEquals("409 NEVER_SENT", refused(api().enabledAgain("IMPORT_CATALOGUE", to(one))), "on or off was never sent");
	}

	@Test
	@DisplayName("Copied: on or off and the schedule of the jobs both stores have, never an export, even one that is on")
	void copied() {
		Store one = store("S1", "3.14.0");
		Map<String, String> values = values("IMPORT_CATALOGUE", true, "IMPORT_LOCATIONS", false, "IMPORT_CUSTOMERS", true,
				"IMPORT_SALES_PRICES_AND_DISCOUNTS", true, "SYNC_ERP_DELETIONS", true, "EXPORT_TICKETS", true, "EXPORT_RETURNS", true, "EXPORT_SESSIONS", true);
		values.put("IMPORT_CATALOGUE.schedule", NIGHTLY);
		tell(one, values, 0);
		Store two = store("S2", "3.14.0");
		tell(two, values("IMPORT_CATALOGUE", false, "IMPORT_LOCATIONS", true, "EXPORT_TICKETS", false), 12); // no prices: another connector
		Form form = to(two);
		form.setFromStoreId(one.getId());
		ok(api().copy(form));
		Map<String, String> expected = new TreeMap<>();
		expected.put("IMPORT_CATALOGUE.enabled", "true");
		expected.put("IMPORT_CATALOGUE.schedule", NIGHTLY);
		expected.put("IMPORT_LOCATIONS.enabled", "false");
		expected.put("IMPORT_LOCATIONS.schedule", HOURLY);
		assertEquals(expected, pulled(two));
		assertTrue(pulled(one).isEmpty());
		JsonNode row = history(null, "S2", new ChangeFilter()).get("rows").get(0);
		assertEquals("COPIED", row.get("action").asText());
		assertEquals("S1", row.get("fromStore").asText());
		assertTrue(row.get("job").isNull());
		assertEquals(4, row.get("stores").get(0).get("values").size());

		form.setFromStoreId(two.getId());
		assertEquals("400 SAME_STORE", refused(api().copy(form)));
		assertEquals("400 TARGET_REQUIRED", refused(api().copy(to(two))));
		Store exports = store("S3", "3.14.0");
		tell(exports, values("EXPORT_TICKETS", true), 0);
		form.setFromStoreId(exports.getId());
		assertEquals("409 NOTHING_TO_COPY", refused(api().copy(form)));
		form.setFromStoreId(store("S4", "3.13.1").getId());
		assertEquals("409 TOO_OLD", refused(api().copy(form)));
	}

	@Test
	@DisplayName("Refused, nothing sent: no target or two, an unknown store or job, a wrong value, schedule or gap, a store that cannot"
			+ " take it; the two rights")
	void refusals() {
		Store one = open("S1", 0);
		Form both = on(to(one), true);
		both.setAllStores(true);
		assertEquals("400 TARGET_REQUIRED", refused(api().enabled("IMPORT_CATALOGUE", both)));
		assertEquals("400 TARGET_REQUIRED", refused(api().enabled("IMPORT_CATALOGUE", on(new Form(), true))));
		assertEquals("400 WRONG_VALUE", refused(api().enabled("IMPORT_CATALOGUE", to(one))));
		assertEquals("404 UNKNOWN_JOB", refused(api().enabled("EXPORT_COUPONS", on(to(one), true))));
		for (String wrong : new String[] { null, "", "every day", "0 0 0 30 2 *", "0 0 * * *" }) {
			assertEquals("400 WRONG_SCHEDULE", refused(api().schedule("IMPORT_CATALOGUE", at(to(one), wrong))), wrong);
		}
		Form gap = at(toAll(), NIGHTLY);
		gap.setGapMinutes(-1);
		assertEquals("400 WRONG_GAP", refused(api().schedule("IMPORT_CATALOGUE", gap)));
		assertEquals("409 JOB_ABSENT", refused(api().enabled("IMPORT_CUSTOMERS", on(to(one), true))));
		assertEquals("409 TOO_OLD", refused(api().enabled("IMPORT_CATALOGUE", on(to(store("S2", "3.13.1")), true))));
		assertEquals("409 NOT_TOLD", refused(api().enabled("IMPORT_CATALOGUE", on(to(store("S3", "3.14.0")), true))));
		Store closed = open("S4", 0);
		closed.setActive(false);
		office.getBean(StoreRepository.class).save(closed);
		assertEquals("409 STORE_INACTIVE", refused(api().enabled("IMPORT_CATALOGUE", on(to(closed), true))));
		Form unknown = on(new Form(), true);
		unknown.setStoreId(99L);
		assertEquals("404 UNKNOWN_STORE", refused(api().enabled("IMPORT_CATALOGUE", unknown)));
		assertEquals(0, actions());
		assertEquals(0, office.getBean(HoStoreJobOrderRepository.class).count());

		when(users.currentUserHasPermission(anyString())).thenAnswer(call -> "read:admin-headoffice-store-jobs".equals(call.getArgument(0)));
		assertEquals(200, api().list().getStatusCodeValue());
		assertEquals(200, api().history(0, 50, null, null, new ChangeFilter()).getStatusCodeValue());
		for (ResponseEntity<?> write : Arrays.asList(api().enabled("IMPORT_CATALOGUE", on(to(one), true)),
				api().schedule("IMPORT_CATALOGUE", at(to(one), NIGHTLY)), api().enabledAgain("IMPORT_CATALOGUE", to(one)),
				api().scheduleAgain("IMPORT_CATALOGUE", to(one)), api().copy(to(one)), api().run("IMPORT_CATALOGUE", to(one)))) {
			assertEquals("403 FORBIDDEN", refused(write));
		}
		when(users.currentUserHasPermission(anyString())).thenReturn(false);
		assertEquals("403 FORBIDDEN", refused(api().list()));
		assertEquals("403 FORBIDDEN", refused(api().history(0, 50, null, null, new ChangeFilter())));
	}

	private String cannotRun(Store store, String job) {
		JsonNode reason = job(store, job).get("cannotRun");
		return reason.isNull() ? null : reason.asText();
	}

	@Test
	@DisplayName("Run now: one store, its order alone, no state of the store, one line of history; a second one refused while the first is"
			+ " waiting or running; its result, and a refusal, shown")
	void runNow() {
		Store one = open("S1", 25);
		Store two = open("S2", 7);
		assertNull(cannotRun(one, "IMPORT_CATALOGUE"));
		assertTrue(job(one, "IMPORT_CATALOGUE").get("run").isNull());
		Form preview = to(one);
		preview.setPreview(true);
		assertEquals("S1 now", sent(ok(api().run("IMPORT_CATALOGUE", preview))));
		assertEquals(0, actions());

		assertEquals("S1 now", sent(ok(api().run("IMPORT_CATALOGUE", to(one)))));
		assertEquals(Collections.singletonMap("IMPORT_CATALOGUE.run", "now"), pulled(one));
		assertTrue(pulled(two).isEmpty());
		assertEquals("UP_TO_DATE", shown(one).get("state").asText());
		JsonNode run = job(one, "IMPORT_CATALOGUE").get("run");
		assertEquals("WAITING", run.get("state").asText());
		assertEquals("zen", run.get("sentBy").asText());
		assertEquals("409 RUN_ASKED", refused(api().run("IMPORT_CATALOGUE", to(one))));
		JsonNode row = history(null, null, new ChangeFilter()).get("rows").get(0);
		assertEquals("RUN", row.get("action").asText());
		assertEquals("IMPORT_CATALOGUE", row.get("job").asText());
		assertEquals("S1 now", sent(row));
		assertEquals(1, actions());

		HeadOfficeHeartbeatDTO.OrderedRun ordered = new HeadOfficeHeartbeatDTO.OrderedRun();
		ordered.setRevision(revision(one, "IMPORT_CATALOGUE.run"));
		ordered.setState("RUNNING");
		ordered(one, ordered, null);
		assertEquals("RUNNING", job(one, "IMPORT_CATALOGUE").get("run").get("state").asText());
		assertEquals("409 RUN_ASKED", refused(api().run("IMPORT_CATALOGUE", to(one))));
		ordered.setState("DONE");
		ordered.setAt("2027-01-01T10:00:00");
		ordered.setStatus("ERROR: no answer");
		ordered.setWaiting(3L);
		ordered(one, ordered, null);
		run = job(one, "IMPORT_CATALOGUE").get("run");
		assertEquals("DONE ERROR: no answer 3 2027-01-01T10:00:00", run.get("state").asText() + " " + run.get("status").asText() + " "
				+ run.get("waiting").asInt() + " " + run.get("at").asText());
		ordered.setState("INTERRUPTED");
		ordered(one, ordered, null);
		assertEquals("INTERRUPTED", job(one, "IMPORT_CATALOGUE").get("run").get("state").asText());

		ok(api().run("IMPORT_CATALOGUE", to(one)));
		ordered(one, ordered, new HeadOfficeHeartbeatDTO.Refusal("ALREADY_RUNNING", "already running", null));
		run = job(one, "IMPORT_CATALOGUE").get("run");
		assertEquals("REFUSED ALREADY_RUNNING", run.get("state").asText() + " " + run.get("reason").asText());
		assertEquals("UP_TO_DATE", shown(one).get("state").asText(), "a run refused is no value refused");
		assertNull(cannotRun(one, "IMPORT_CATALOGUE"));
	}

	/** The store received the last order to run its catalogue and tells where it is. */
	private void ordered(Store store, HeadOfficeHeartbeatDTO.OrderedRun run, HeadOfficeHeartbeatDTO.Refusal refusal) {
		HeadOfficeHeartbeatDTO.StoreJobs told = told(values("IMPORT_CATALOGUE", true));
		told.getReceived().put("IMPORT_CATALOGUE.run", revision(store, "IMPORT_CATALOGUE.run"));
		if (refusal != null) {
			told.getRefused().put("IMPORT_CATALOGUE.run", refusal);
		}
		told.setOrdered(Collections.singletonMap("IMPORT_CATALOGUE", run));
		jobs().reported(store.getId(), told, null);
	}

	@Test
	@DisplayName("Run now, an export: only once confirmed with its documents, whatever its schedule")
	void runAnExport() {
		Store one = store("S1", "3.14.0");
		Map<String, String> values = values("EXPORT_TICKETS", true);
		values.put("EXPORT_TICKETS.schedule", "0 0 0 1 1 *");
		tell(one, values, 25);
		ResponseEntity<?> answer = api().run("EXPORT_TICKETS", to(one));
		assertEquals("409 CONFIRM_EXPORT", refused(answer));
		JsonNode params = JSON.valueToTree(answer.getBody()).get("params");
		assertEquals(25, params.get("documents").asInt());
		assertFalse(params.get("stores").get(0).has("notBefore"), "it runs now");
		Form preview = to(one);
		preview.setPreview(true);
		JsonNode line = ok(api().run("EXPORT_TICKETS", preview)).get("sent").get(0);
		assertEquals(25, line.get("waiting").asInt());
		assertFalse(line.has("notBefore"));
		assertTrue(pulled(one).isEmpty());
		assertEquals(0, actions());
		ok(api().run("EXPORT_TICKETS", confirmed(to(one))));
		assertEquals("now", pulled(one).get("EXPORT_TICKETS.run"));
		assertEquals(25, history(null, null, new ChangeFilter()).get("rows").get(0).get("stores").get(0).get("waiting").asInt());
	}

	@Test
	@DisplayName("Run now expires 15 minutes after it was sent, by the head office's clock: not given to the store any more, shown so, and"
			+ " another can be asked; told received since, it is corrected. The other orders never expire")
	void runExpired() {
		Store one = open("S1", 0);
		ok(api().run("IMPORT_CATALOGUE", to(one)));
		ok(api().schedule("IMPORT_CATALOGUE", at(to(one), NIGHTLY)));
		sentMinutesAgo(14);
		assertEquals("now", pulled(one).get("IMPORT_CATALOGUE.run"));
		assertEquals("WAITING", job(one, "IMPORT_CATALOGUE").get("run").get("state").asText());
		sentMinutesAgo(15);
		assertEquals(Collections.singletonMap("IMPORT_CATALOGUE.schedule", NIGHTLY), pulled(one));
		assertEquals("EXPIRED", job(one, "IMPORT_CATALOGUE").get("run").get("state").asText());
		assertNull(cannotRun(one, "IMPORT_CATALOGUE"));
		HeadOfficeHeartbeatDTO.OrderedRun ordered = new HeadOfficeHeartbeatDTO.OrderedRun();
		ordered.setRevision(revision(one, "IMPORT_CATALOGUE.run"));
		ordered.setState("RUNNING");
		ordered(one, ordered, null);
		assertEquals("RUNNING", job(one, "IMPORT_CATALOGUE").get("run").get("state").asText());
		ordered.setState("DONE");
		ordered(one, ordered, null);
		ok(api().run("IMPORT_CATALOGUE", to(one)));
		assertEquals("now", pulled(one).get("IMPORT_CATALOGUE.run"));
		assertEquals("WAITING", job(one, "IMPORT_CATALOGUE").get("run").get("state").asText(), "the run told is of the order before");
	}

	/** And one second: H2 rounds to the microsecond, and Windows may give the same time twice, so "exactly 15 minutes" could be read as less. */
	private void sentMinutesAgo(int minutes) {
		office.getBean(org.springframework.jdbc.core.JdbcTemplate.class).update("UPDATE ho_store_job_order SET sent_at = ?",
				LocalDateTime.now().minusMinutes(minutes).minusSeconds(1));
	}

	@Test
	@DisplayName("Run now refused, and the page told why before: every store, a store offline, inactive, too old or without the job, the job"
			+ " off, or being turned off")
	void runRefused() {
		Store one = open("S1", 0);
		assertEquals("400 TARGET_REQUIRED", refused(api().run("IMPORT_CATALOGUE", toAll())));
		assertEquals("400 TARGET_REQUIRED", refused(api().run("IMPORT_CATALOGUE", new Form())));
		Form both = to(one);
		both.setAllStores(true);
		assertEquals("400 TARGET_REQUIRED", refused(api().run("IMPORT_CATALOGUE", both)));
		assertEquals("409 JOB_ABSENT", refused(api().run("IMPORT_CUSTOMERS", to(one))));
		assertEquals("409 TOO_OLD", refused(api().run("IMPORT_CATALOGUE", to(store("S2", "3.13.1")))));
		assertEquals("JOB_OFF", cannotRun(one, "EXPORT_TICKETS"));
		assertEquals("409 JOB_OFF", refused(api().run("EXPORT_TICKETS", confirmed(to(one)))));
		ok(api().enabled("EXPORT_TICKETS", confirmed(on(to(one), true))));
		assertEquals("JOB_OFF", cannotRun(one, "EXPORT_TICKETS"), "not on there yet");

		Store closed = open("S3", 0);
		closed.setActive(false);
		office.getBean(StoreRepository.class).save(closed);
		assertEquals("STORE_INACTIVE", cannotRun(closed, "IMPORT_CATALOGUE"));
		assertEquals("409 STORE_INACTIVE", refused(api().run("IMPORT_CATALOGUE", to(closed))));
		Store silent = open("S4", 0);
		assertTrue(shown(silent).get("online").asBoolean());
		silent.setLastContact(LocalDateTime.now().minusSeconds(545)); // headoffice.offline-after-seconds: 540
		office.getBean(StoreRepository.class).save(silent);
		assertFalse(shown(silent).get("online").asBoolean());
		assertEquals("OFFLINE", cannotRun(silent, "IMPORT_CATALOGUE"));
		assertEquals("409 OFFLINE", refused(api().run("IMPORT_CATALOGUE", to(silent))));

		ok(api().enabled("IMPORT_CATALOGUE", on(to(one), false)));
		assertEquals("JOB_OFF", cannotRun(one, "IMPORT_CATALOGUE"), "off as soon as the store gets the order");
		assertEquals("409 JOB_OFF", refused(api().run("IMPORT_CATALOGUE", to(one))));
		assertEquals(0, office.getBean(HoStoreJobOrderRepository.class).findAll().stream().filter(order -> order.getCode().endsWith(".run"))
				.count());
	}

	@Test
	@DisplayName("The history filtered: the period, the action, who, the job, the store (S1 is not S10)")
	void historyFilters() {
		Store one = open("S1", 0);
		Store ten = open("S10", 0);
		ok(api().enabled("IMPORT_CATALOGUE", on(to(one), false)));
		when(users.getCurrentUserName()).thenReturn("para");
		ok(api().enabled("EXPORT_TICKETS", on(to(ten), false)));
		ok(api().schedule("IMPORT_CATALOGUE", at(toAll(), NIGHTLY)));

		assertEquals(3, history(null, null, new ChangeFilter()).get("total").asInt());
		assertEquals("[\"para\",\"zen\"]", history(null, null, new ChangeFilter()).get("people").toString());
		assertEquals(2, history(null, "S1", new ChangeFilter()).get("total").asInt());
		assertEquals(2, history(null, "S10", new ChangeFilter()).get("total").asInt());
		assertEquals(0, history(null, "S_", new ChangeFilter()).get("total").asInt());
		assertEquals(1, history("EXPORT_TICKETS", null, new ChangeFilter()).get("total").asInt());
		assertEquals(0, history("EXPORT_COUPONS", null, new ChangeFilter()).get("total").asInt());
		assertEquals(1, history("IMPORT_CATALOGUE", "S10", new ChangeFilter()).get("total").asInt());
		ChangeFilter filter = new ChangeFilter();
		filter.setBy("para");
		filter.setAction("SWITCHED_OFF");
		filter.setFrom(LocalDate.now().toString());
		assertEquals(1, history(null, null, filter).get("total").asInt());
		filter.setTo(LocalDate.now().minusDays(1).toString());
		assertEquals(0, history(null, null, filter).get("total").asInt());
	}
}
