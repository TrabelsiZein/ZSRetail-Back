package com.digithink.zsretail.core.loyaltyimport;

import static com.digithink.zsretail.core.loyaltyimport.ImportFiles.header;
import static com.digithink.zsretail.core.loyaltyimport.ImportFiles.line;
import static com.digithink.zsretail.core.loyaltyimport.ImportFiles.simple;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import javax.persistence.Entity;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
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

import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.loyaltyimport.LoyaltyImportChecks.Issue;
import com.digithink.zsretail.core.loyaltyimport.LoyaltyImportJdbc.Run;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.LoyaltyProgramLevel;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.repository.LoyaltyProgramRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.LoyaltyCardCheck;
import com.digithink.zsretail.core.service.LoyaltyCardPlaces;
import com.digithink.zsretail.core.service.LoyaltyCardRefusal;
import com.digithink.zsretail.core.service.ZZDataInitializer;
import com.digithink.zsretail.core.support.InMemoryLoyalty;

/**
 * 3.7.0, loyalty members step 2b: the members import over an in-memory H2 database holding core's entities (the
 * tables as Hibernate makes them), its SQL run as written: the dry run, the real run (members, opening rows, created_by,
 * the hook per chunk, the event), the file's duplicates, the register's phones and cards, the same file twice, the
 * function, one import at a time, a wrong file, the start's clean-up, the report, the right.
 */
class LoyaltyMemberImportTest {

	private static final String URL = "jdbc:h2:mem:loyaltymemberimport;DB_CLOSE_DELAY=-1;MODE=MSSQLServer";
	private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 8, 10, 0);

	private static SessionFactory sessions;
	private static JdbcTemplate jdbc;
	private static DataSourceTransactionManager transactions;

	@TempDir
	Path dir;
	private Path folder;
	private final Map<LoyaltyCardPlaces.Place, Set<String>> elsewhere = new HashMap<>();
	private final List<List<String>> hookCalls = new ArrayList<>();
	private Runnable afterFirstHook;
	private AdminEvents events;
	private UserAccount admin;
	private List<Runnable> held;
	private LoyaltyMemberImport imports;
	/** 3.8.0: the active programme the import reads (null: none), and how many times it was asked. */
	private LoyaltyProgram activeProgram;
	private int programReads;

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

	@SuppressWarnings("unchecked")
	@BeforeEach
	void service() throws Exception {
		for (String table : new String[] { "loyalty_transaction", "loyalty_member", "loyalty_import_line",
				"loyalty_import_run", "member_function" }) {
			jdbc.update("delete from " + table);
		}
		folder = dir.resolve("uploads");
		LoyaltyCardPlaces places = (place, cards) -> {
			Set<String> held = new HashSet<>();
			if (place == LoyaltyCardPlaces.Place.MEMBER) {
				Set<String> asked = new HashSet<>();
				cards.forEach(c -> asked.add(c.toUpperCase(Locale.ROOT)));
				jdbc.query("select card_number from loyalty_member", rs -> {
					String card = rs.getString(1).toUpperCase(Locale.ROOT);
					if (asked.contains(card)) {
						held.add(card);
					}
				});
			} else {
				for (String c : cards) {
					if (elsewhere.getOrDefault(place, new HashSet<>()).contains(c.toUpperCase(Locale.ROOT))) {
						held.add(c.toUpperCase(Locale.ROOT));
					}
				}
			}
			return held;
		};
		LoyaltyImportHooks hook = cards -> {
			hookCalls.add(new ArrayList<>(cards));
			if (hookCalls.size() == 1 && afterFirstHook != null) {
				afterFirstHook.run();
			}
		};
		events = mock(AdminEvents.class);
		ObjectProvider<LoyaltyImportHooks> hooks = InMemoryLoyalty.proxy(ObjectProvider.class,
				(method, a) -> "getIfAvailable".equals(method) ? hook : InMemoryLoyalty.UNHANDLED);
		ObjectProvider<AdminEvents> eventsProvider = InMemoryLoyalty.proxy(ObjectProvider.class,
				(method, a) -> "getIfAvailable".equals(method) ? events : InMemoryLoyalty.UNHANDLED);
		LoyaltyProgramRepository programs = InMemoryLoyalty.proxy(LoyaltyProgramRepository.class, (method, a) -> {
			if ("findCurrentActivePrograms".equals(method)) {
				programReads++;
				return activeProgram == null ? Collections.emptyList() : Collections.singletonList(activeProgram);
			}
			return InMemoryLoyalty.UNHANDLED;
		});
		imports = new LoyaltyMemberImport(jdbc, new LoyaltyCardCheck(places), transactions, hooks, eventsProvider,
				programs);
		imports.testing(Runnable::run, () -> NOW, folder);
		admin = new UserAccount();
		admin.setUsername("admin");
		admin.setFullName("Admin Siège");
	}

	// ─── Helpers ─────────────────────────────────────────────────────

	@SafeVarargs
	private final InputStream file(List<Object>... lines) throws Exception {
		List<List<Object>> rows = new ArrayList<>();
		rows.add(header());
		rows.addAll(Arrays.asList(lines));
		Path f = ImportFiles.write(dir.resolve("in" + System.nanoTime() + ".xlsx"), rows);
		return new ByteArrayInputStream(Files.readAllBytes(f));
	}

	private Run run(InputStream body, boolean dryRun, Long function) {
		Run started = imports.start(body, "adherents.xlsx", dryRun, function, admin);
		return imports.run(started.id);
	}

	private long function(String code, boolean active) {
		jdbc.update("insert into member_function (active, code, name, display_order) values (?, ?, ?, 0)", active, code,
				"Fonction " + code);
		return jdbc.queryForObject("select id from member_function where code = ?", Long.class, code);
	}

	private void member(String card, String phone, String createdBy) {
		jdbc.update("insert into loyalty_member (active, created_at, created_by, card_number, first_name, last_name, phone,"
				+ " loyalty_points, total_points_earned, total_points_redeemed, message_consent) values (1, ?, ?, ?, 'X',"
				+ " 'Y', ?, 0, 0, 0, 0)", Timestamp.valueOf(NOW.minusDays(3)), createdBy, card, phone);
	}

	private int count(String sql, Object... args) {
		return jdbc.queryForObject(sql, Integer.class, args);
	}

	private List<Issue> lines(long runId) {
		return imports.jdbc().lines(runId, null, 0, 1000);
	}

	private static Issue at(List<Issue> lines, int row, String level) {
		return lines.stream().filter(i -> i.row == row && i.level.equals(level)).findFirst()
				.orElseThrow(() -> new AssertionError("no " + level + " line on row " + row + ": " + lines));
	}

	private boolean folderEmpty() throws Exception {
		if (!Files.isDirectory(folder)) {
			return true;
		}
		try (Stream<Path> files = Files.list(folder)) {
			return !files.findAny().isPresent();
		}
	}

	/** Rows 2 to 6: three good, one refused (phone), one with a warning (email). */
	private InputStream mixed() throws Exception {
		return file(line("ZEN0001", "Ben Salah", "Amira", "22123456", "amira@mail.tn", "05/03/1990", "01/06/2020", "150",
				"Oui"), simple("ZEN0002", "22123457", 0), line("ZEN0003", "Trabelsi", "Sami", "2212", "", "", "", "5", ""),
				line("ZEN0004", "Gharbi", "Lina", "22123459", "lina.mail", "", "", "40", "Non"),
				simple("ZEN0005", "22123460", 7));
	}

	// ─── The dry run ─────────────────────────────────────────────────

	@Test
	@DisplayName("A dry run: the same checks, the same counts and lines, nothing written; the file deleted")
	void dryRun() throws Exception {
		Run run = run(mixed(), true, null);
		assertEquals("DONE", run.status);
		assertTrue(run.dryRun);
		assertEquals(5, run.linesRead);
		assertEquals(4, run.imported, "what would be imported");
		assertEquals(1, run.refused);
		assertEquals(1, run.warnings);
		assertEquals("admin", run.createdBy);
		assertEquals("Admin Siège", run.userName);
		assertEquals("adherents.xlsx", run.fileName);
		assertEquals(0, count("select count(*) from loyalty_member"));
		assertEquals(0, count("select count(*) from loyalty_transaction"));
		assertTrue(hookCalls.isEmpty());
		verify(events, never()).loyaltyMembersImported(any(), anyLong(), any(), anyInt(), anyInt(), anyInt(), anyInt());
		List<Issue> lines = lines(run.id);
		assertEquals(2, lines.size());
		assertEquals(LoyaltyImportTexts.PHONE_INVALID, at(lines, 4, LoyaltyImportTexts.REFUSED).code);
		Issue warning = at(lines, 5, LoyaltyImportTexts.WARNING);
		assertEquals(LoyaltyImportTexts.EMAIL_INVALID, warning.code);
		assertEquals("ZEN0004", warning.card);
		assertEquals(5, warning.column);
		assertTrue(folderEmpty(), "the uploaded file deleted when its run ends");
	}

	// ─── The real run ────────────────────────────────────────────────

	@Test
	@DisplayName("A real run: the members, created_by IMPORT:<run>, the balance as points and earned, an opening row per"
			+ " balance, the conversion date, the enrolment date, the function; the hook and the event")
	void realRun() throws Exception {
		long function = function("CLIENT", true);
		Run run = run(mixed(), false, function);
		assertEquals("DONE", run.status);
		assertFalse(run.dryRun);
		assertEquals(4, run.imported);
		assertEquals(1, run.refused);
		assertEquals(1, run.warnings);
		assertEquals("Fonction CLIENT", run.memberFunctionName);
		String createdBy = "IMPORT:" + run.id;
		assertEquals(4, count("select count(*) from loyalty_member where created_by = ?", createdBy));

		Map<String, Object> amira = jdbc.queryForMap("select * from loyalty_member where card_number = 'ZEN0001'");
		assertEquals("Ben Salah", amira.get("LAST_NAME"));
		assertEquals("22123456", amira.get("PHONE"));
		assertEquals("amira@mail.tn", amira.get("EMAIL"));
		assertEquals(java.sql.Date.valueOf(LocalDate.of(1990, 3, 5)), amira.get("BIRTH_DATE"));
		assertEquals(Timestamp.valueOf(LocalDate.of(2020, 6, 1).atStartOfDay()), amira.get("CREATED_AT"));
		assertEquals(150, amira.get("LOYALTY_POINTS"));
		assertEquals(150, amira.get("TOTAL_POINTS_EARNED"));
		assertEquals(0, amira.get("TOTAL_POINTS_REDEEMED"));
		assertEquals(Timestamp.valueOf(NOW), amira.get("FIRST_CONVERSION_AT"), "Oui: the import's date and time");
		assertEquals(function, ((Number) amira.get("MEMBER_FUNCTION_ID")).longValue());
		assertEquals(Boolean.TRUE, amira.get("ACTIVE"));
		assertEquals(Boolean.FALSE, amira.get("MESSAGE_CONSENT"));

		Map<String, Object> lina = jdbc.queryForMap("select * from loyalty_member where card_number = 'ZEN0004'");
		assertNull(lina.get("EMAIL"), "the warned email left empty");
		assertNull(lina.get("FIRST_CONVERSION_AT"));
		assertEquals(Timestamp.valueOf(NOW), lina.get("CREATED_AT"), "no enrolment date: today");

		assertEquals(3, count("select count(*) from loyalty_transaction"), "a row per balance above zero (ZEN0002 has 0)");
		Map<String, Object> opening = jdbc.queryForMap("select t.* from loyalty_transaction t join loyalty_member m on"
				+ " m.id = t.loyalty_member_id where m.card_number = 'ZEN0001'");
		assertEquals("ADJUSTED", opening.get("TYPE"));
		assertEquals(150, opening.get("POINTS"));
		assertEquals(0, opening.get("BALANCE_BEFORE"));
		assertEquals(150, opening.get("BALANCE_AFTER"));
		assertEquals("Solde d'ouverture", opening.get("DESCRIPTION"));
		assertEquals(createdBy, opening.get("CREATED_BY"));

		assertEquals(Arrays.asList(Arrays.asList("ZEN0001", "ZEN0002", "ZEN0004", "ZEN0005")), hookCalls);
		verify(events).loyaltyMembersImported(eq(admin), eq(run.id), eq("adherents.xlsx"), eq(5), eq(4), eq(1), eq(1));
		assertTrue(folderEmpty());
	}

	@Test
	@DisplayName("No active function in the register and none asked: imported without one")
	void noFunction() throws Exception {
		function("OLD", false);
		Run run = run(file(simple("ZEN0001", "22123456", 1)), false, null);
		assertEquals("DONE", run.status);
		assertNull(jdbc.queryForObject("select member_function_id from loyalty_member", Long.class));
	}

	@Test
	@DisplayName("An active function exists: the run must name one (no hidden default); an unknown or inactive one refused")
	void functionRequired() throws Exception {
		function("CLIENT", true);
		long old = function("OLD", false);
		LoyaltyImportException none = assertThrows(LoyaltyImportException.class,
				() -> imports.start(file(simple("ZEN0001", "22123456", 1)), "a.xlsx", false, null, admin));
		assertEquals(LoyaltyImportException.FUNCTION_REQUIRED, none.getCode());
		assertEquals(400, none.getStatus());
		assertEquals(LoyaltyImportException.FUNCTION_UNKNOWN, assertThrows(LoyaltyImportException.class,
				() -> imports.start(file(simple("ZEN0001", "22123456", 1)), "a.xlsx", false, old, admin)).getCode());
		assertEquals(LoyaltyImportException.FUNCTION_UNKNOWN, assertThrows(LoyaltyImportException.class,
				() -> imports.start(file(simple("ZEN0001", "22123456", 1)), "a.xlsx", false, 999L, admin)).getCode());
		assertEquals(0, count("select count(*) from loyalty_import_run"), "refused before any run");
		assertEquals(0, count("select count(*) from loyalty_member"));
	}

	// ─── The whole file's checks ─────────────────────────────────────

	@Test
	@DisplayName("The shared card check on the whole list: the same card twice (any case), a member's card, a barcode,"
			+ " the LYL- range; the phones: twice in the file, already a member's (refused, not merged)")
	void wholeFile() throws Exception {
		member("ZEN0900", "22000000", "STORE:STORE-B");
		elsewhere.put(LoyaltyCardPlaces.Place.BARCODE, new HashSet<>(Arrays.asList("6190000000017")));
		Run run = run(file(simple("ab01", "22123451", 1), // 2: kept
				simple("AB01", "22123452", 1), // 3: the same card in another case
				simple("ZEN0900", "22123453", 1), // 4: a member's card
				simple("6190000000017", "22123454", 1), // 5: a barcode
				simple("LYL-STORE-B-000001", "22123455", 1), // 6: the application's range
				simple("ZEN0010", "22123451", 1), // 7: the phone of row 2
				simple("ZEN0011", "+216 22 000 000", 1), // 8: a member's phone
				simple("ZEN0012", "22123458", 1)), // 9: kept
				false, null);
		assertEquals(8, run.linesRead);
		assertEquals(2, run.imported);
		assertEquals(6, run.refused);
		List<Issue> lines = lines(run.id);
		assertEquals(LoyaltyCardRefusal.DUPLICATE, at(lines, 3, LoyaltyImportTexts.REFUSED).code);
		Issue taken = at(lines, 4, LoyaltyImportTexts.REFUSED);
		assertEquals(LoyaltyCardRefusal.TAKEN, taken.code, "a member enrolled elsewhere: TAKEN, not ALREADY_IMPORTED");
		assertEquals("ZEN0900", taken.params.get("card"));
		assertEquals(LoyaltyCardRefusal.BARCODE, at(lines, 5, LoyaltyImportTexts.REFUSED).code);
		assertEquals(LoyaltyCardRefusal.LOYALTY_RANGE, at(lines, 6, LoyaltyImportTexts.REFUSED).code);
		Issue twice = at(lines, 7, LoyaltyImportTexts.REFUSED);
		assertEquals(LoyaltyImportTexts.PHONE_DUPLICATE, twice.code);
		assertEquals(2, ((Number) twice.params.get("firstRow")).intValue());
		Issue phone = at(lines, 8, LoyaltyImportTexts.REFUSED);
		assertEquals(LoyaltyImportTexts.PHONE_TAKEN, phone.code);
		assertEquals("ZEN0900", phone.params.get("card"));
		assertEquals(4, phone.column);
		assertEquals(3, count("select count(*) from loyalty_member"), "the member there and the two kept");
		assertEquals(1, count("select count(*) from loyalty_member where phone = '22000000'"), "not merged");
	}

	@Test
	@DisplayName("The same file twice: no duplicate; each line refused ALREADY_IMPORTED naming the first run and its date")
	void sameFileTwice() throws Exception {
		Run first = run(mixed(), false, null);
		Run second = run(mixed(), false, null);
		assertEquals("DONE", second.status);
		assertEquals(0, second.imported);
		assertEquals(5, second.refused);
		assertEquals(4, count("select count(*) from loyalty_member"));
		assertEquals(3, count("select count(*) from loyalty_transaction"));
		Issue again = at(lines(second.id), 2, LoyaltyImportTexts.REFUSED);
		assertEquals(LoyaltyImportTexts.ALREADY_IMPORTED, again.code);
		assertEquals(first.id, ((Number) again.params.get("run")).longValue());
		assertEquals("08/12/2026 10:00", again.params.get("date"));
		assertTrue(LoyaltyImportTexts.text("fr", again.code, again.params).contains("n° " + first.id));
		assertEquals(LoyaltyImportTexts.PHONE_INVALID, at(lines(second.id), 4, LoyaltyImportTexts.REFUSED).code,
				"a line refused for itself keeps its reason");
	}

	@Test
	@DisplayName("Chunks of 2,000: one hook call per chunk; a card or a phone taken meanwhile is refused at its chunk")
	void chunks() throws Exception {
		List<List<Object>> rows = new ArrayList<>();
		for (int i = 0; i < 2500; i++) {
			rows.add(simple(String.format("ZC%06d", i), String.valueOf(30000000 + i), i % 3));
		}
		afterFirstHook = () -> { // as a store's member arriving between two chunks
			member("ZC002100", "29999999", "STORE:STORE-B");
			member("ZX000001", String.valueOf(30000000 + 2200), "STORE:STORE-B");
		};
		@SuppressWarnings("unchecked")
		Run run = run(file(rows.toArray(new List[0])), false, null);
		assertEquals("DONE", run.status);
		assertEquals(2500, run.linesRead);
		assertEquals(2498, run.imported);
		assertEquals(2, run.refused);
		assertEquals(2, hookCalls.size());
		assertEquals(2000, hookCalls.get(0).size());
		assertEquals(498, hookCalls.get(1).size());
		assertEquals(LoyaltyCardRefusal.TAKEN, at(lines(run.id), 2102, LoyaltyImportTexts.REFUSED).code);
		assertEquals(LoyaltyImportTexts.PHONE_TAKEN, at(lines(run.id), 2202, LoyaltyImportTexts.REFUSED).code);
		assertEquals(2498, count("select count(*) from loyalty_member where created_by = ?", "IMPORT:" + run.id));
		int withBalance = 0;
		for (int i = 0; i < 2500; i++) {
			if (i % 3 > 0 && i != 2100 && i != 2200) {
				withBalance++;
			}
		}
		assertEquals(withBalance, count("select count(*) from loyalty_transaction"));
	}

	// ─── Levels (3.8.0, B4) ──────────────────────────────────────────

	private static LoyaltyProgram levelsProgram(boolean on) {
		LoyaltyProgram program = new LoyaltyProgram();
		program.setProgramCode("FID");
		program.setActive(true);
		program.setLevelsEnabled(on);
		program.setLevelValidityMonths(6);
		program.setLevels(new ArrayList<>(Arrays.asList(new LoyaltyProgramLevel("Legend", 401),
				new LoyaltyProgramLevel("Member", 0), new LoyaltyProgramLevel("Ambassador", 201))));
		return program;
	}

	private String level(String card) {
		return jdbc.queryForObject("select level_name from loyalty_member where card_number = ?", String.class, card);
	}

	@SuppressWarnings("unchecked")
	private InputStream balances(int... balances) throws Exception {
		List<List<Object>> rows = new ArrayList<>();
		for (int i = 0; i < balances.length; i++) {
			rows.add(simple(String.format("ZL%06d", i), String.valueOf(31000000 + i), balances[i]));
		}
		return file(rows.toArray(new List[0]));
	}

	@Test
	@DisplayName("Levels on: each member its level for its opening balance (the list's spelling), in its own insert; no"
			+ " last purchase; the programme read once for the run, over two chunks")
	void levelsAtImport() throws Exception {
		activeProgram = levelsProgram(true);
		int[] balances = new int[2005];
		int[] named = { 0, 200, 201, 400, 401 };
		System.arraycopy(named, 0, balances, 0, named.length);
		for (int i = named.length; i < balances.length; i++) {
			balances[i] = i % 3 == 0 ? 450 : 0;
		}
		Run run = run(balances(balances), false, null);
		assertEquals("DONE", run.status);
		assertEquals(2005, run.imported);
		assertEquals(1, programReads, "read once for the run, not per chunk or per member");
		assertEquals("Member", level("ZL000000"));
		assertEquals("Member", level("ZL000001"));
		assertEquals("Ambassador", level("ZL000002"));
		assertEquals("Ambassador", level("ZL000003"));
		assertEquals("Legend", level("ZL000004"));
		assertEquals("Legend", level("ZL002004"), "the second chunk too (2004 % 3 == 0: 450)");
		assertEquals("Member", level("ZL002003"));
		assertEquals(0, count("select count(*) from loyalty_member where level_name is null"));
		assertEquals(0, count("select count(*) from loyalty_member where last_purchase_at is not null"));
		assertEquals(2, hookCalls.size());
	}

	@Test
	@DisplayName("Levels off (a list kept, the switch off) or no active programme: no level, as before 3.8.0")
	void levelsOff() throws Exception {
		activeProgram = levelsProgram(false);
		Run off = run(balances(0, 250, 450), false, null);
		assertEquals(3, off.imported);
		activeProgram = null;
		@SuppressWarnings("unchecked")
		Run none = run(file(simple("ZN000001", "32000001", 450)), false, null);
		assertEquals(1, none.imported);
		assertEquals(4, count("select count(*) from loyalty_member"));
		assertEquals(0, count("select count(*) from loyalty_member where level_name is not null"));
		assertEquals(0, count("select count(*) from loyalty_member where last_purchase_at is not null"));
	}

	@Test
	@DisplayName("A dry run with the levels on writes nothing")
	void dryRunWithLevels() throws Exception {
		activeProgram = levelsProgram(true);
		Run run = run(balances(0, 250, 450), true, null);
		assertEquals("DONE", run.status);
		assertEquals(3, run.imported, "what would be imported");
		assertEquals(0, count("select count(*) from loyalty_member"));
		assertEquals(0, count("select count(*) from loyalty_transaction"));
		assertTrue(hookCalls.isEmpty());
	}

	// ─── One import at a time, wrong files, the start ────────────────

	@Test
	@DisplayName("One import at a time: a second start while one runs is refused (409) naming it; free again after")
	void oneAtATime() throws Exception {
		held = new ArrayList<>();
		imports.testing(held::add, () -> NOW, folder);
		Run first = imports.start(file(simple("ZEN0001", "22123456", 1)), "a.xlsx", false, null, admin);
		assertEquals("RUNNING", first.status);
		assertEquals(first.id, imports.current().id);
		LoyaltyImportException busy = assertThrows(LoyaltyImportException.class,
				() -> imports.start(file(simple("ZEN0002", "22123457", 1)), "b.xlsx", true, null, admin));
		assertEquals(LoyaltyImportException.BUSY, busy.getCode());
		assertEquals(409, busy.getStatus());
		assertEquals(first.id, ((Number) busy.getParams().get("run")).longValue());
		held.get(0).run();
		assertNull(imports.current());
		assertEquals("DONE", imports.run(first.id).status);
		imports.testing(Runnable::run, () -> NOW, folder);
		assertEquals("DONE", run(file(simple("ZEN0002", "22123457", 1)), true, null).status);
	}

	@Test
	@DisplayName("A run left RUNNING by another process blocks a start too")
	void runningInTheDatabase() throws Exception {
		long other = imports.jdbc().createRun("x.xlsx", 1, false, "other", null, null, null, NOW);
		assertEquals(LoyaltyImportException.BUSY, assertThrows(LoyaltyImportException.class,
				() -> imports.start(file(simple("ZEN0001", "22123456", 1)), "a.xlsx", false, null, admin)).getCode());
		assertEquals(Long.valueOf(other), imports.jdbc().runningRun());
	}

	@Test
	@DisplayName("A wrong header: refused at once, the run recorded FAILED with its code, the file deleted")
	void wrongHeader() throws Exception {
		List<List<Object>> rows = new ArrayList<>();
		List<Object> h = header();
		h.set(7, "Points");
		rows.add(h);
		rows.add(simple("ZEN0001", "22123456", 1));
		InputStream body = new ByteArrayInputStream(Files.readAllBytes(ImportFiles.write(dir.resolve("h.xlsx"), rows)));
		LoyaltyImportException e = assertThrows(LoyaltyImportException.class,
				() -> imports.start(body, "h.xlsx", false, null, admin));
		assertEquals(LoyaltyImportException.HEADER, e.getCode());
		Run run = imports.jdbc().runs(1).get(0);
		assertEquals("FAILED", run.status);
		assertEquals(LoyaltyImportException.HEADER, run.errorCode);
		assertEquals(8, ((Number) run.errorParams.get("column")).intValue());
		assertTrue(folderEmpty());
		assertNull(imports.current());
		assertEquals(LoyaltyImportException.EMPTY, assertThrows(LoyaltyImportException.class,
				() -> imports.start(new ByteArrayInputStream(new byte[0]), "e.xlsx", false, null, admin)).getCode());
		assertEquals(0, count("select count(*) from loyalty_member"));
	}

	@Test
	@DisplayName("At the start of the application: a run left RUNNING is INTERRUPTED, the files left are deleted")
	void cleanUpAtStart() throws Exception {
		long left = imports.jdbc().createRun("x.xlsx", 1, false, "admin", null, null, null, NOW.minusHours(1));
		Files.createDirectories(folder);
		Files.write(folder.resolve("run-" + left + ".xlsx"), new byte[] { 1, 2, 3 });
		imports.cleanUpAtStart();
		Run run = imports.run(left);
		assertEquals("INTERRUPTED", run.status);
		assertEquals("LOYALTY_IMPORT_INTERRUPTED", run.errorCode);
		assertEquals(NOW, run.endedAt);
		assertTrue(folderEmpty());
		assertNull(imports.jdbc().runningRun());
	}

	// ─── What the front reads ────────────────────────────────────────

	@Test
	@DisplayName("The lines by level and page; the report file: a summary and every line with its reason in the language")
	void linesAndReport() throws Exception {
		Run run = run(mixed(), true, null);
		assertEquals(1, imports.jdbc().countLines(run.id, LoyaltyImportTexts.WARNING));
		assertEquals(1, imports.jdbc().countLines(run.id, LoyaltyImportTexts.REFUSED));
		assertEquals(2, imports.jdbc().countLines(run.id, null));
		assertEquals(5, imports.jdbc().lines(run.id, LoyaltyImportTexts.WARNING, 0, 10).get(0).row);
		assertEquals(5, imports.jdbc().lines(run.id, null, 1, 1).get(0).row, "the second line, page of one");

		ByteArrayOutputStream out = new ByteArrayOutputStream();
		LoyaltyImportReport.write(run, imports.jdbc(), "en", out);
		try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(out.toByteArray()))) {
			assertEquals(2, book.getNumberOfSheets());
			org.apache.poi.ss.usermodel.Sheet lines = book.getSheetAt(1);
			assertEquals(2, lines.getLastRowNum(), "a heading row and the two lines");
			StringBuilder all = new StringBuilder();
			lines.forEach(r -> r.forEach(c -> all.append(c.toString()).append('|')));
			assertTrue(all.toString().contains("2212"), all.toString());
			assertTrue(all.toString().contains("Refused"), all.toString());
			assertTrue(all.toString().contains("ZEN0004"));
		}
		assertTrue(LoyaltyImportReport.fileName(run).endsWith(".xlsx"));
	}

	@Test
	@DisplayName("The API: every call needs the import right (403 with its code); a run that does not exist is 404")
	void apiRight() {
		CurrentUserProvider users = mock(CurrentUserProvider.class);
		LoyaltyImportAPI api = new LoyaltyImportAPI(imports, users);
		ResponseEntity<Object> refused = api.runs(50, "en");
		assertEquals(403, refused.getStatusCodeValue());
		@SuppressWarnings("unchecked")
		Map<String, Object> body = (Map<String, Object>) refused.getBody();
		assertEquals(LoyaltyImportException.FORBIDDEN, body.get("code"));
		assertEquals(ZZDataInitializer.LOYALTY_IMPORT_PERMISSION, ((Map<?, ?>) body.get("params")).get("permission"));
		assertEquals(403, api.current("fr").getStatusCodeValue());

		org.mockito.Mockito.when(users.currentUserHasPermission(ZZDataInitializer.LOYALTY_IMPORT_PERMISSION))
				.thenReturn(true);
		assertEquals(200, api.runs(50, "fr").getStatusCodeValue());
		assertEquals(204, api.current("fr").getStatusCodeValue());
		assertEquals(404, api.run(12345, "fr").getStatusCodeValue());
		assertNotNull(ZZDataInitializer.LOYALTY_IMPORT_PERMISSION);
	}

	@Test
	void importRunOfCreator() {
		assertEquals(Long.valueOf(12), LoyaltyMemberImport.importRun("IMPORT:12"));
		assertNull(LoyaltyMemberImport.importRun("STORE:STORE-B"));
		assertNull(LoyaltyMemberImport.importRun(null));
		assertNull(LoyaltyMemberImport.importRun("IMPORT:x"));
	}
}
