package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import javax.persistence.Entity;

import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.env.MockEnvironment;

import com.digithink.zsretail.core.controller.LoyaltyLevelsAPI;
import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.LoyaltyProgramLevel;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.repository.LoyaltyProgramRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.support.InMemoryLoyalty;

/**
 * 3.8.0, loyalty levels B5: the run of the levels (LoyaltyLevelsRun) over an in-memory H2 database holding core's
 * entities, its SQL run as written, with Member 0 / Ambassador 201 / Legend 401 and a validity of 6 months: the rules
 * of the night, the reclassification after a change, where it never runs, the writes (only the level, only what
 * changes, a hook per chunk), the event, an interrupted run, the night's hour, "run now" (LoyaltyLevelsAPI).
 */
class LoyaltyLevelsRunTest {

	private static final String URL = "jdbc:h2:mem:loyaltylevelsrun;DB_CLOSE_DELAY=-1;MODE=MSSQLServer";
	private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 15, 2, 0);
	private static final String MEMBER = "Member";
	private static final String AMBASSADOR = "Ambassador";
	private static final String LEGEND = "Legend";

	private static SessionFactory sessions;
	private static JdbcTemplate jdbc;
	private static DataSourceTransactionManager transactions;

	private LoyaltyProgram program;
	private LoyaltyNetworkHooks network;
	private final List<List<String>> hookCalls = new ArrayList<>();
	private int failOnHookCall;
	private Runnable onHook;
	private AdminEvents events;
	private MockEnvironment environment;
	private List<Runnable> deferred;
	private LoyaltyLevelsRun runs;

	@BeforeAll
	static void database() throws Exception {
		Configuration configuration = new Configuration();
		ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
		scanner.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
		for (BeanDefinition entity : scanner.findCandidateComponents("com.digithink.zsretail.core")) {
			configuration.addAnnotatedClass(Class.forName(entity.getBeanClassName()));
		}
		configuration.setPhysicalNamingStrategy(new SpringPhysicalNamingStrategy());
		configuration.setImplicitNamingStrategy(new SpringImplicitNamingStrategy());
		sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
				.setProperty("hibernate.connection.url", URL)
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
		DriverManagerDataSource source = new DriverManagerDataSource(URL);
		jdbc = new JdbcTemplate(source);
		transactions = new DataSourceTransactionManager(source);
	}

	@AfterAll
	static void close() {
		sessions.close();
	}

	@BeforeEach
	void service() {
		for (String table : new String[] { "loyalty_transaction", "loyalty_member", "loyalty_program_level",
				"loyalty_program" }) {
			jdbc.update("delete from " + table);
		}
		program = program(true, 6, null);
		network = null;
		hookCalls.clear();
		failOnHookCall = 0;
		onHook = null;
		events = mock(AdminEvents.class);
		environment = new MockEnvironment();
		deferred = null;
		runs = build();
	}

	@SuppressWarnings("unchecked")
	private LoyaltyLevelsRun build() {
		LoyaltyProgramRepository programs = InMemoryLoyalty.proxy(LoyaltyProgramRepository.class,
				(method, a) -> "findCurrentActivePrograms".equals(method)
						? (program == null ? Collections.emptyList() : Collections.singletonList(program))
						: InMemoryLoyalty.UNHANDLED);
		ObjectProvider<LoyaltyNetworkHooks> networkProvider = InMemoryLoyalty.proxy(ObjectProvider.class,
				(method, a) -> "getIfAvailable".equals(method) ? network : InMemoryLoyalty.UNHANDLED);
		LoyaltyLevelsHooks hook = cards -> {
			hookCalls.add(new ArrayList<>(cards));
			if (onHook != null) {
				onHook.run();
			}
			if (hookCalls.size() == failOnHookCall) {
				throw new IllegalStateException("the server stopped");
			}
		};
		ObjectProvider<LoyaltyLevelsHooks> hooks = InMemoryLoyalty.proxy(ObjectProvider.class,
				(method, a) -> "getIfAvailable".equals(method) ? hook : InMemoryLoyalty.UNHANDLED);
		ObjectProvider<AdminEvents> eventsProvider = InMemoryLoyalty.proxy(ObjectProvider.class,
				(method, a) -> "getIfAvailable".equals(method) ? events : InMemoryLoyalty.UNHANDLED);
		LoyaltyLevelsRun built = new LoyaltyLevelsRun(jdbc, transactions, programs, networkProvider, hooks,
				eventsProvider, environment);
		built.testing(r -> {
			if (deferred != null) {
				deferred.add(r);
			} else {
				r.run();
			}
		}, () -> NOW);
		return built;
	}

	@org.junit.jupiter.api.Test
	@org.junit.jupiter.api.DisplayName("3.10.0: a level's key alone is written by Hibernate (two levels are equal without it)")
	void levelKeyAloneIsWritten() {
		try (org.hibernate.Session session = sessions.openSession()) {
			session.beginTransaction();
			LoyaltyProgram stored = session.get(LoyaltyProgram.class, program.getId());
			stored.setLevels(new ArrayList<>(Arrays.asList(new LoyaltyProgramLevel(MEMBER, 0))));
			session.getTransaction().commit();
		}
		try (org.hibernate.Session session = sessions.openSession()) {
			session.beginTransaction();
			LoyaltyProgram stored = session.get(LoyaltyProgram.class, program.getId());
			stored.getLevels().clear();
			stored.getLevels().add(new LoyaltyProgramLevel(MEMBER, 0, "the-key"));
			session.getTransaction().commit();
		}
		org.junit.jupiter.api.Assertions.assertEquals(Collections.singletonList("the-key"),
				jdbc.queryForList("select level_key from loyalty_program_level", String.class));
	}

	// ─── Helpers ─────────────────────────────────────────────────────

	/** The programme FID, its row in the table (the marker is read there) and the object the repository gives. */
	private LoyaltyProgram program(boolean levelsOn, int validity, LocalDateTime reclassAsked) {
		jdbc.update("delete from loyalty_program_level");
		jdbc.update("delete from loyalty_program");
		jdbc.update("insert into loyalty_program (program_code, name, start_date, points_per_dinar, point_value_millimes,"
				+ " minimum_redemption_points, maximum_redemption_percentage, active, levels_enabled,"
				+ " level_validity_months, levels_reclass_requested_at) values ('FID', 'Fidélité', ?, 1, 10, 100, 100, 1, ?,"
				+ " ?, ?)", java.sql.Date.valueOf(LocalDate.of(2026, 1, 1)), levelsOn, validity,
				reclassAsked == null ? null : Timestamp.valueOf(reclassAsked));
		LoyaltyProgram p = new LoyaltyProgram();
		p.setId(jdbc.queryForObject("select id from loyalty_program where program_code = 'FID'", Long.class));
		p.setProgramCode("FID");
		p.setActive(true);
		p.setLevelsEnabled(levelsOn);
		p.setLevelValidityMonths(validity);
		p.setLevels(new ArrayList<>(Arrays.asList(new LoyaltyProgramLevel(MEMBER, 0),
				new LoyaltyProgramLevel(AMBASSADOR, 201), new LoyaltyProgramLevel(LEGEND, 401))));
		return p;
	}

	private void member(String card, int points, String level, LocalDateTime lastPurchase) {
		jdbc.update("insert into loyalty_member (active, created_at, created_by, card_number, first_name, last_name,"
				+ " loyalty_points, total_points_earned, total_points_redeemed, message_consent, level_name,"
				+ " last_purchase_at, first_conversion_at) values (1, ?, 'test', ?, 'X', 'Y', ?, ?, 0, 0, ?, ?, ?)",
				Timestamp.valueOf(NOW.minusYears(1)), card, points, points, level,
				lastPurchase == null ? null : Timestamp.valueOf(lastPurchase), Timestamp.valueOf(NOW.minusMonths(9)));
	}

	private String level(String card) {
		return jdbc.queryForObject("select level_name from loyalty_member where card_number = ?", String.class, card);
	}

	private Timestamp marker() {
		return jdbc.queryForObject("select levels_reclass_requested_at from loyalty_program where id = ?",
				Timestamp.class, program.getId());
	}

	private int count(String sql, Object... args) {
		return jdbc.queryForObject(sql, Integer.class, args);
	}

	// ─── The rules of the night (validity 6) ─────────────────────────

	@Test
	@DisplayName("Validity 6: no purchase for 7 months (or none at all) gives the level of the balance, up or down; a"
			+ " purchase 5 months ago keeps the level; only the level written, only what changes")
	void validitySix() {
		member("A7", 50, AMBASSADOR, NOW.minusMonths(7));
		member("A5", 50, AMBASSADOR, NOW.minusMonths(5));
		member("LN", 450, LEGEND, null);
		member("AN", 50, AMBASSADOR, null);
		member("MUP", 450, MEMBER, NOW.minusMonths(8)); // a list changed long ago: up as well

		LoyaltyLevelsRun.Result result = runs.run(null);
		assertTrue(result.isCompleted());
		assertFalse(result.isReclassification());
		assertEquals(5, result.getChecked());
		assertEquals(3, result.getChanged());
		assertEquals(MEMBER, level("A7"));
		assertEquals(AMBASSADOR, level("A5"), "a purchase inside the 6 months keeps the level");
		assertEquals(LEGEND, level("LN"), "no purchase: the level of the balance, Legend for 450");
		assertEquals(MEMBER, level("AN"));
		assertEquals(LEGEND, level("MUP"));
		assertEquals(Collections.singletonList(Arrays.asList("A7", "AN", "MUP")), hookCalls, "the changed cards only");

		Map<String, Object> a7 = jdbc.queryForMap("select * from loyalty_member where card_number = 'A7'");
		assertEquals(50, a7.get("LOYALTY_POINTS"));
		assertEquals(Timestamp.valueOf(NOW.minusMonths(7)), a7.get("LAST_PURCHASE_AT"));
		assertEquals(Timestamp.valueOf(NOW.minusMonths(9)), a7.get("FIRST_CONVERSION_AT"));
		assertEquals(0, count("select count(*) from loyalty_transaction"), "the ledger untouched");
		verify(events).loyaltyLevelsUpdated(null, 5, 3, false);
	}

	@Test
	@DisplayName("No level or a name not in the list: the level of the balance, in both modes; a name in another case is"
			+ " a name of the list")
	void unknownOrEmptyLevel() {
		for (int validity : new int[] { 6, 0 }) {
			jdbc.update("delete from loyalty_member");
			program = program(true, validity, null);
			member("NONE", 250, null, NOW.minusMonths(1));
			member("GOLD", 450, "Gold", NOW.minusMonths(1));
			member("CASE", 50, "legend", NOW.minusMonths(1));
			LoyaltyLevelsRun.Result result = runs.run(null);
			assertEquals(2, result.getChanged(), "validity " + validity);
			assertEquals(AMBASSADOR, level("NONE"), "validity " + validity);
			assertEquals(LEGEND, level("GOLD"), "validity " + validity);
			assertEquals("legend", level("CASE"), "validity " + validity + ": held, written as it is");
		}
	}

	@Test
	@DisplayName("Validity 0: nothing else changes at night (the sales keep the level on the balance)")
	void validityZero() {
		program = program(true, 0, null);
		member("A7", 50, AMBASSADOR, NOW.minusMonths(7));
		member("AN", 50, AMBASSADOR, null);
		member("M", 450, MEMBER, NOW.minusMonths(1));
		LoyaltyLevelsRun.Result result = runs.run(null);
		assertTrue(result.isCompleted());
		assertEquals(3, result.getChecked());
		assertEquals(0, result.getChanged());
		assertEquals(AMBASSADOR, level("A7"));
		assertEquals(AMBASSADOR, level("AN"));
		assertEquals(MEMBER, level("M"));
	}

	// ─── Reclassification ────────────────────────────────────────────

	@Test
	@DisplayName("A reclassification asked: every member from its balance, a purchase inside the 6 months included; the"
			+ " marker cleared")
	void reclassification() {
		program = program(true, 6, NOW.minusHours(5));
		member("L1", 50, LEGEND, NOW.minusMonths(1));
		member("A", 250, AMBASSADOR, NOW.minusDays(3));
		member("M", 450, MEMBER, NOW.minusMonths(1));
		LoyaltyLevelsRun.Result result = runs.run(null);
		assertTrue(result.isReclassification());
		assertTrue(result.isCompleted());
		assertEquals(2, result.getChanged());
		assertEquals(MEMBER, level("L1"), "inside the 6 months, still from its balance");
		assertEquals(AMBASSADOR, level("A"));
		assertEquals(LEGEND, level("M"));
		assertNull(marker(), "cleared");
		verify(events).loyaltyLevelsUpdated(null, 3, 2, true);

		member("L2", 50, LEGEND, NOW.minusMonths(1));
		runs.run(null);
		assertEquals(LEGEND, level("L2"), "the next run: the normal rules again");
	}

	@Test
	@DisplayName("A change of the levels during a run: the marker it did not read stays, the next run reclassifies again")
	void markerChangedDuringTheRun() {
		program = program(true, 6, NOW.minusHours(5));
		member("L1", 50, LEGEND, NOW.minusMonths(1));
		onHook = () -> jdbc.update("update loyalty_program set levels_reclass_requested_at = ?",
				Timestamp.valueOf(NOW.plusMinutes(1)));
		runs.run(null);
		assertEquals(MEMBER, level("L1"));
		assertEquals(Timestamp.valueOf(NOW.plusMinutes(1)), marker(), "the later change kept");
	}

	// ─── Where it never runs ─────────────────────────────────────────

	@Test
	@DisplayName("Levels off, no active programme, a store whose loyalty the head office holds: nothing read, nothing"
			+ " written, no event")
	void nothingRuns() {
		member("A7", 50, AMBASSADOR, NOW.minusMonths(7));

		program = program(false, 6, NOW);
		assertEquals(LoyaltyLevelsRun.LEVELS_OFF, runs.run(null).getSkipped());
		program = null;
		assertEquals(LoyaltyLevelsRun.LEVELS_OFF, runs.run(null).getSkipped());
		program = program(true, 6, NOW);
		network = InMemoryLoyalty.proxy(LoyaltyNetworkHooks.class,
				(method, a) -> "levelsHeldByHeadOffice".equals(method) ? true : InMemoryLoyalty.UNHANDLED);
		LoyaltyLevelsRun.Result held = runs.run(null);
		assertEquals(LoyaltyLevelsRun.HELD_BY_HEAD_OFFICE, held.getSkipped());
		assertEquals(0, held.getChecked());

		assertEquals(AMBASSADOR, level("A7"));
		assertNotNull(marker(), "never cleared there");
		assertTrue(hookCalls.isEmpty());
		verify(events, never()).loyaltyLevelsUpdated(any(), anyInt(), anyInt(), anyBoolean());
	}

	@Test
	@DisplayName("A run that changes nobody writes nothing and no event")
	void nothingChanges() {
		member("A5", 50, AMBASSADOR, NOW.minusMonths(5));
		member("L", 450, LEGEND, null);
		LoyaltyLevelsRun.Result result = runs.run(null);
		assertTrue(result.isCompleted());
		assertEquals(2, result.getChecked());
		assertEquals(0, result.getChanged());
		assertTrue(hookCalls.isEmpty());
		verify(events, never()).loyaltyLevelsUpdated(any(), anyInt(), anyInt(), anyBoolean());
	}

	// ─── Chunks, an interrupted run ──────────────────────────────────

	private void manyMembers(int n) {
		List<Object[]> rows = new ArrayList<>();
		for (int i = 0; i < n; i++) {
			rows.add(new Object[] { Timestamp.valueOf(NOW.minusYears(1)), String.format("C%05d", i), i % 2 == 0 ? 50 : 450,
					i % 2 == 0 ? 50 : 450, LEGEND });
		}
		jdbc.batchUpdate("insert into loyalty_member (active, created_at, created_by, card_number, first_name, last_name,"
				+ " loyalty_points, total_points_earned, total_points_redeemed, message_consent, level_name) values (1, ?,"
				+ " 'test', ?, 'X', 'Y', ?, ?, 0, 0, ?)", rows);
	}

	@Test
	@DisplayName("Chunks of 2,000, a hook per chunk with its changes; a run cut short keeps its committed chunks and the"
			+ " marker, the next run does the rest and clears it")
	void interruptedRunContinues() {
		program = program(true, 6, NOW.minusHours(5));
		manyMembers(4500); // the even ones 50 points: Legend → Member
		failOnHookCall = 2;
		LoyaltyLevelsRun.Result cut = runs.run(null);
		assertFalse(cut.isCompleted());
		assertNotNull(cut.getError());
		assertEquals(1000, cut.getChanged(), "the first chunk committed, the second rolled back");
		assertEquals(1000, count("select count(*) from loyalty_member where level_name = ?", MEMBER));
		assertNotNull(marker(), "kept: the run did not end");
		verify(events).loyaltyLevelsUpdated(null, 4000, 1000, true);

		failOnHookCall = 0;
		hookCalls.clear();
		LoyaltyLevelsRun.Result next = runs.run(null);
		assertTrue(next.isCompleted());
		assertEquals(4500, next.getChecked());
		assertEquals(1250, next.getChanged(), "the rest only: the first chunk no longer changes");
		assertEquals(2250, count("select count(*) from loyalty_member where level_name = ?", MEMBER));
		assertEquals(2, hookCalls.size(), "chunks 2 and 3");
		assertEquals(1000, hookCalls.get(0).size());
		assertEquals(250, hookCalls.get(1).size());
		assertNull(marker());
	}

	// ─── The night's hour ────────────────────────────────────────────

	@Test
	@DisplayName("loyalty.levels.night-hour: absent or blank 2, 0 to 23, anything else stops the start; the hourly tick runs"
			+ " at that hour only")
	void nightHour() {
		assertEquals(2, LoyaltyLevelsRun.nightHour(null));
		assertEquals(2, LoyaltyLevelsRun.nightHour("  "));
		assertEquals(0, LoyaltyLevelsRun.nightHour("0"));
		assertEquals(23, LoyaltyLevelsRun.nightHour(" 23 "));
		for (String wrong : new String[] { "24", "-1", "2h", "02:00" }) {
			IllegalStateException e = assertThrows(IllegalStateException.class, () -> LoyaltyLevelsRun.nightHour(wrong));
			assertTrue(e.getMessage().startsWith("loyalty.levels.night-hour="), e.getMessage());
		}
		environment.setProperty(LoyaltyLevelsRun.HOUR_KEY, "3");
		runs = build();
		assertEquals(3, runs.getNightHour());
		member("A7", 50, AMBASSADOR, NOW.minusMonths(7));
		runs.nightly(); // NOW is 02:00
		assertEquals(AMBASSADOR, level("A7"), "not its hour");
		environment.setProperty(LoyaltyLevelsRun.HOUR_KEY, "");
		runs = build();
		runs.nightly();
		assertEquals(MEMBER, level("A7"), "02:00, the default");
	}

	// ─── Run now ─────────────────────────────────────────────────────

	@Test
	@DisplayName("Run now: the right, the levels off, a second run refused while one goes on, the result and the marker read")
	void runNow() {
		UserAccount admin = new UserAccount();
		admin.setUsername("admin");
		CurrentUserProvider users = mock(CurrentUserProvider.class);
		when(users.getCurrentUser()).thenReturn(admin);
		LoyaltyProgramRepository programs = InMemoryLoyalty.proxy(LoyaltyProgramRepository.class,
				(method, a) -> "findCurrentActivePrograms".equals(method)
						? (program == null ? Collections.emptyList() : Collections.singletonList(program))
						: InMemoryLoyalty.UNHANDLED);
		LoyaltyLevelsAPI api = new LoyaltyLevelsAPI(runs, programs, users);
		program = program(true, 6, NOW.minusHours(1));
		member("A7", 50, AMBASSADOR, NOW.minusMonths(1));

		ResponseEntity<Object> refused = api.runNow();
		assertEquals(403, refused.getStatusCodeValue());
		assertEquals(LoyaltyLevelsAPI.FORBIDDEN, code(refused));
		when(users.currentUserHasPermission(ZZDataInitializer.LOYALTY_LEVELS_RUN_PERMISSION)).thenReturn(true);

		LoyaltyLevelsRun.Status before = (LoyaltyLevelsRun.Status) api.status().getBody();
		assertTrue(before.isReclassificationPending());
		assertTrue(before.isLevelsEnabled());
		assertEquals(2, before.getNightHour());

		deferred = new ArrayList<>(); // the run waits in its thread
		assertEquals(202, api.runNow().getStatusCodeValue());
		ResponseEntity<Object> busy = api.runNow();
		assertEquals(409, busy.getStatusCodeValue());
		assertEquals(LoyaltyLevelsAPI.BUSY, code(busy));
		assertTrue(((LoyaltyLevelsRun.Status) api.status().getBody()).isRunning());
		assertEquals(1, deferred.size(), "one run only");
		deferred.get(0).run();

		LoyaltyLevelsRun.Status after = (LoyaltyLevelsRun.Status) api.status().getBody();
		assertFalse(after.isRunning());
		assertFalse(after.isReclassificationPending());
		assertEquals("admin", after.getLast().getBy());
		assertEquals(1, after.getLast().getChecked());
		assertEquals(1, after.getLast().getChanged());
		assertTrue(after.getLast().isReclassification());
		assertEquals(MEMBER, level("A7"));
		verify(events).loyaltyLevelsUpdated(eq(admin), eq(1), eq(1), eq(true));

		program = program(false, 6, null);
		ResponseEntity<Object> off = api.runNow();
		assertEquals(409, off.getStatusCodeValue());
		assertEquals(LoyaltyLevelsAPI.OFF, code(off));
		network = InMemoryLoyalty.proxy(LoyaltyNetworkHooks.class,
				(method, a) -> "levelsHeldByHeadOffice".equals(method) ? true : InMemoryLoyalty.UNHANDLED);
		ResponseEntity<Object> held = api.runNow();
		assertEquals(409, held.getStatusCodeValue());
		assertEquals(LoyaltyLevelsAPI.HELD, code(held));
	}

	@SuppressWarnings("unchecked")
	private static String code(ResponseEntity<Object> response) {
		return (String) ((Map<String, Object>) response.getBody()).get("code");
	}
}
