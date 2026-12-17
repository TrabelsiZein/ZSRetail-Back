package com.digithink.zsretail.store.cashierchange;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import javax.persistence.Entity;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.controller.AppConfigAPI;
import com.digithink.zsretail.core.eventlog.model.EventLogEntry;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service._BaseService;
import com.digithink.zsretail.core.support.InMemoryEventLog;
import com.digithink.zsretail.store.cashdifference.CashDifferencesDTO;
import com.digithink.zsretail.store.cashdifference.CashDifferencesDTO.CashierRow;
import com.digithink.zsretail.store.cashdifference.CashDifferencesService;
import com.digithink.zsretail.store.cashdifference.CashWatchRepository;
import com.digithink.zsretail.store.cashierchange.controller.MachineSessionAPI;
import com.digithink.zsretail.store.cashierchange.model.CashierChange;
import com.digithink.zsretail.store.cashierchange.model.CashierChangeType;
import com.digithink.zsretail.store.cashierchange.repository.CashierChangeRepository;
import com.digithink.zsretail.store.cashierchange.service.CashierChangeSetting;
import com.digithink.zsretail.store.cashierchange.service.FixedOpeningAmount;
import com.digithink.zsretail.store.cashierchange.service.SessionOpeners;
import com.digithink.zsretail.store.cashmovement.dto.OpeningFloatDTO;
import com.digithink.zsretail.store.cashmovement.model.ClosingChoice;
import com.digithink.zsretail.store.cashmovement.model.ClosingWithdrawal;
import com.digithink.zsretail.store.cashmovement.repository.ClosingWithdrawalRepository;
import com.digithink.zsretail.store.cashmovement.repository.OpeningFloatRepository;
import com.digithink.zsretail.store.cashmovement.repository.OpeningUnverifiedRepository;
import com.digithink.zsretail.store.cashmovement.service.DrawerHandoverService;
import com.digithink.zsretail.store.controller.CashierSessionAPI;
import com.digithink.zsretail.store.eventlog.TillEvents;
import com.digithink.zsretail.store.posmachine.DrawerRuleException;
import com.digithink.zsretail.store.posmachine.dto.TillPosMachine;
import com.digithink.zsretail.store.posmachine.model.PosMachine;
import com.digithink.zsretail.store.posmachine.model.SessionPosMachine;
import com.digithink.zsretail.store.posmachine.repository.PosMachineRepository;
import com.digithink.zsretail.store.posmachine.repository.SessionPosMachineRepository;
import com.digithink.zsretail.store.posmachine.service.CashDrawerSetting;
import com.digithink.zsretail.store.posmachine.service.SessionPosMachineService;
import com.digithink.zsretail.store.repository.SessionFiguresRepository;
import com.digithink.zsretail.store.service.CashierSessionService;
import com.digithink.zsretail.store.service.SessionFiguresService;

/**
 * 3.9.0, "passation de caisse" step 3: a responsible (karim) opens the session of a POS machine, nobody holding its
 * drawer; the amount proposed; the opening from the till; the écart d'ouverture on the opener. The real services and
 * repositories over H2, each test in a transaction rolled back. "Caisse 1" is for amira only, "Caisse 2" for everybody.
 */
class MachineSessionOpeningTest {

	private static final String RIGHT = "write:open-machine-session";
	private static SessionFactory factory;

	private Session db;
	private UserAccount karim;
	private UserAccount amira;
	private PosMachine caisse1;
	private PosMachine caisse2;
	private InMemoryEventLog log;
	private CashierSessionService service;
	private DrawerHandoverService handover;
	private SessionPosMachineService machines;
	private FixedOpeningAmount fixed;
	private SessionOpeners openers;
	private CashierChangeRepository changes;
	private UserAccount logged;
	private boolean hasRight = true;

	@BeforeAll
	static void database() throws Exception {
		Configuration configuration = new Configuration();
		ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
		scan.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
		for (String root : new String[] { "com.digithink.zsretail.core", "com.digithink.zsretail.store" }) {
			for (BeanDefinition entity : scan.findCandidateComponents(root)) {
				configuration.addAnnotatedClass(Class.forName(entity.getBeanClassName()));
			}
		}
		configuration.setPhysicalNamingStrategy(new SpringPhysicalNamingStrategy());
		configuration.setImplicitNamingStrategy(new SpringImplicitNamingStrategy());
		factory = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:machinesession;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
	}

	@AfterAll
	static void closeFactory() {
		factory.close();
	}

	@BeforeEach
	void store() throws Exception {
		db = factory.openSession();
		db.beginTransaction();
		karim = user("karim");
		amira = user("amira");
		caisse1 = machine("Caisse 1", "10.0.0.1");
		caisse1.setUsersRestricted(true);
		caisse1.setAllowedUserIds(new HashSet<>(Collections.singletonList(amira.getId())));
		caisse2 = machine("Caisse 2", "10.0.0.2");
		setting(AppConfigAPI.CASH_DRAWER_OWNER, "POS_MACHINE");
		setting(AppConfigAPI.CASHIER_CHANGE, "WITHOUT_COUNT");
		setting(AppConfigAPI.FIXED_OPENING_AMOUNT, "200");
		logged = karim;

		JpaRepositoryFactory jpa = new JpaRepositoryFactory(db);
		GeneralSetupRepository setups = jpa.getRepository(GeneralSetupRepository.class);
		CashierSessionRepository sessions = jpa.getRepository(CashierSessionRepository.class);
		CashDrawerSetting drawer = new CashDrawerSetting(setups);
		CashierChangeSetting cashierChange = new CashierChangeSetting(setups, drawer);
		changes = jpa.getRepository(CashierChangeRepository.class);
		openers = new SessionOpeners(changes);
		fixed = new FixedOpeningAmount(setups, cashierChange);
		machines = new SessionPosMachineService(jpa.getRepository(PosMachineRepository.class),
				jpa.getRepository(SessionPosMachineRepository.class), sessions, drawer);
		handover = new DrawerHandoverService(jpa.getRepository(ClosingWithdrawalRepository.class),
				jpa.getRepository(OpeningFloatRepository.class), machines,
				jpa.getRepository(OpeningUnverifiedRepository.class));
		set(handover, DrawerHandoverService.class, "fixedOpeningAmount", fixed);
		set(handover, DrawerHandoverService.class, "sessionOpeners", openers);
		log = new InMemoryEventLog().logged(karim);

		ApplicationModeService mode = new ApplicationModeService();
		set(mode, ApplicationModeService.class, "environment", new MockEnvironment());
		Method initOwnership = ApplicationModeService.class.getDeclaredMethod("initOwnership");
		initOwnership.setAccessible(true);
		initOwnership.invoke(mode);
		service = new CashierSessionService();
		set(service, CashierSessionService.class, "cashierSessionRepository", sessions);
		set(service, CashierSessionService.class, "applicationModeService", mode);
		set(service, CashierSessionService.class, "sessionPosMachineService", machines);
		set(service, CashierSessionService.class, "drawerHandoverService", handover);
		set(service, CashierSessionService.class, "generalSetupRepository", setups);
		set(service, CashierSessionService.class, "cashierChangeSetting", cashierChange);
		set(service, CashierSessionService.class, "cashierChangeRepository", changes);
		set(service, CashierSessionService.class, "sessionOpeners", openers);
		set(service, CashierSessionService.class, "tillEvents", new TillEvents(log.eventLog()));
		set(service, _BaseService.class, "currentUserProvider", currentUser);
	}

	@AfterEach
	void rollback() {
		db.getTransaction().rollback();
		db.close();
	}

	private final CurrentUserProvider currentUser = new CurrentUserProvider() {
		@Override
		public String getCurrentUserName() {
			return logged.getUsername();
		}

		@Override
		public UserAccount getCurrentUser() {
			return logged;
		}

		@Override
		public boolean currentUserHasPermission(String key) {
			return hasRight && RIGHT.equals(key);
		}
	};

	private UserAccount user(String name) {
		UserAccount user = new UserAccount();
		user.setUsername(name);
		user.setPassword("-");
		user.setFullName(name);
		user.setActive(true);
		db.persist(user);
		return user;
	}

	private PosMachine machine(String name, String address) {
		PosMachine machine = new PosMachine();
		machine.setName(name);
		machine.setIpAddress(address);
		machine.setActive(true);
		db.persist(machine);
		return machine;
	}

	private final Map<String, GeneralSetup> rows = new HashMap<>();

	private void setting(String code, String value) {
		GeneralSetup row = rows.computeIfAbsent(code, c -> new GeneralSetup());
		row.setCode(code);
		row.setValeur(value);
		row.setReadOnly(false);
		db.saveOrUpdate(row);
		db.flush();
	}

	private static void set(Object target, Class<?> owner, String name, Object value) throws Exception {
		Field field = owner.getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}

	/** Yesterday's session of amira on this machine, fermée; clôturée with this amount left unless {@code left} is null. */
	private CashierSession yesterday(PosMachine machine, Double left) {
		LocalDateTime at = LocalDateTime.now().minusDays(1);
		CashierSession session = new CashierSession();
		session.setSessionNumber("YESTERDAY-" + machine.getName());
		session.setCashier(amira);
		session.setOpeningCash(100.0);
		session.setOpenedAt(at.minusHours(8));
		session.setClosedAt(at);
		session.setStatus(left == null ? SessionStatus.CLOSED : SessionStatus.TERMINATED);
		db.persist(session);
		db.persist(new SessionPosMachine(session, machine));
		if (left != null) {
			ClosingWithdrawal closing = new ClosingWithdrawal();
			closing.setSession(session);
			closing.setChoice(left > 0 ? ClosingChoice.AMOUNT : ClosingChoice.ALL);
			closing.setCashCounted(500.0);
			closing.setAmountTaken(500.0 - left);
			closing.setAmountLeft(left);
			closing.setDoneBy(karim);
			closing.setDoneAt(at.plusHours(1));
			db.persist(closing);
		}
		db.flush();
		return session;
	}

	private DrawerRuleException refused(org.junit.jupiter.api.function.Executable opening) {
		return assertThrows(DrawerRuleException.class, opening);
	}

	private List<CashierChange> linesOf(CashierSession session) {
		db.flush();
		return changes.findBySessionIdOrderByChangedAtAscIdAsc(session.getId());
	}

	// ─── A. The opening ──────────────────────────────────────────────

	@Test
	@DisplayName("Opened for a machine: no cashier, the machine chosen (its allowed users not looked at), one OPEN line by"
			+ " the opener, nobody's open session; the event has the opener, the machine, the amount and the gap")
	void opened() throws Exception {
		CashierSession session = service.openMachineSession(karim, caisse1.getId(), 195.0);
		assertNull(session.getCashier());
		assertEquals(SessionStatus.OPENED, session.getStatus());
		assertEquals("Caisse 1", machines.nameOf(session.getId()));
		List<CashierChange> lines = linesOf(session);
		assertEquals(1, lines.size());
		assertEquals(CashierChangeType.OPEN, lines.get(0).getType());
		assertEquals("karim", lines.get(0).getRecordedBy().getUsername());
		assertNull(lines.get(0).getOldCashier());
		assertNull(lines.get(0).getNewCashier());
		assertFalse(service.getCurrentOpenSession(karim).isPresent(), "the opener does not hold the drawer");

		OpeningFloatDTO opening = handover.openingOf(session);
		assertEquals(200.0, opening.getProposedFloat(), 1e-9);
		assertEquals(-5.0, opening.getOpeningGap(), 1e-9);
		assertEquals(Boolean.TRUE, opening.getFixedAmount());
		assertEquals("karim", opening.getCashierName(), "the écart is the opener's");

		assertEquals(Arrays.asList("SESSION_OPENED_FOR_MACHINE", "SESSION_OPENING_GAP"), log.codes());
		EventLogEntry event = log.rows.get(0);
		assertEquals("karim", event.getUserLogin());
		assertEquals(caisse1.getId(), event.getPosMachineId());
		assertEquals("Caisse 1", event.getPosMachineName());
		assertEquals(195.0, event.getAmount(), 1e-9);
		assertEquals("Session ouverte pour le poste « Caisse 1 », en attente d'un caissier, avec un fond de caisse de 195,000"
				+ " ; montant fixe proposé 200,000, écart -5,000.", event.getDetails());
		assertEquals("Écart à l'ouverture : montant fixe d'ouverture 200,000, fond saisi 195,000, écart -5,000.",
				log.rows.get(1).getDetails());
		assertEquals("Caisse 1", log.rows.get(1).getPosMachineName());
	}

	@Test
	@DisplayName("Refused: the setting off, no such machine, an inactive one, one with an open session (held, or waiting for"
			+ " a cashier)")
	void refusals() throws Exception {
		assertEquals("POS_MACHINE_NOT_FOUND",
				refused(() -> service.openMachineSession(karim, 999999L, 200.0)).getCode());
		caisse2.setActive(false);
		db.flush();
		assertEquals("POS_MACHINE_INACTIVE",
				refused(() -> service.openMachineSession(karim, caisse2.getId(), 200.0)).getCode());
		CashierSession waiting = service.openMachineSession(karim, caisse1.getId(), 200.0);
		db.flush();
		DrawerRuleException inUse = refused(() -> service.openMachineSession(karim, caisse1.getId(), 200.0));
		assertEquals("POS_MACHINE_IN_USE_WAITING", inUse.getCode());
		assertEquals(waiting.getSessionNumber(), inUse.getParams().get("session"));
		assertEquals("POS_MACHINE_IN_USE_WAITING", refused(() -> service.openSession(amira, 200.0, "10.0.0.1")).getCode(),
				"the same from the till");
		waiting.setCashier(amira);
		db.flush();
		DrawerRuleException held = refused(() -> service.openMachineSession(karim, caisse1.getId(), 200.0));
		assertEquals("POS_MACHINE_IN_USE", held.getCode());
		assertEquals("amira", held.getParams().get("cashier"));
		setting(AppConfigAPI.CASHIER_CHANGE, "OFF");
		assertEquals("CASHIER_CHANGE_OFF",
				refused(() -> service.openMachineSession(karim, caisse1.getId(), 200.0)).getCode());
		assertEquals("CASHIER_CHANGE_OFF", refused(() -> service.machineOpeningProposal(caisse1.getId())).getCode());
	}

	@Test
	@DisplayName("The API: 403 without the right on both calls, the code of a refusal in a 409, the session's number when"
			+ " opened; a missing or negative amount 400")
	void api() {
		MachineSessionAPI api = new MachineSessionAPI(service, currentUser);
		Map<String, Object> body = new HashMap<>();
		body.put("posMachineId", caisse1.getId().intValue());
		assertEquals(400, api.open(body).getStatusCodeValue());
		body.put("openingCash", -1);
		assertEquals(400, api.open(body).getStatusCodeValue());
		body.put("openingCash", 200);
		hasRight = false;
		assertEquals(403, api.open(body).getStatusCodeValue());
		assertEquals(403, api.proposal(caisse1.getId()).getStatusCodeValue());
		hasRight = true;
		ResponseEntity<?> opened = api.open(body);
		assertEquals(200, opened.getStatusCodeValue());
		assertTrue(((Map<?, ?>) opened.getBody()).get("sessionNumber").toString().startsWith("SESSION"));
		ResponseEntity<?> again = api.open(body);
		assertEquals(409, again.getStatusCodeValue());
		assertEquals("POS_MACHINE_IN_USE_WAITING", ((Map<?, ?>) again.getBody()).get("code"));
	}

	// ─── The till ────────────────────────────────────────────────────

	@Test
	@DisplayName("From the till, on: without the right refused 409 SESSION_OPENED_BY_RESPONSIBLE; with it the opener holds"
			+ " the drawer (OPEN then TAKE) and the event is SESSION_OPENED; the page reads the machine and its session")
	void fromTheTill() throws Exception {
		CashierSessionAPI api = new CashierSessionAPI();
		set(api, CashierSessionAPI.class, "currentUserProvider", currentUser);
		set(api, CashierSessionAPI.class, "sessionPosMachineService", machines);
		setService(api);
		MockHttpServletRequest pc = new MockHttpServletRequest();
		pc.setRemoteAddr("10.0.0.1");
		logged = amira;
		hasRight = false;
		Map<String, Object> body = Collections.singletonMap("openingCash", 200);
		ResponseEntity<?> refused = api.openSession(body, pc);
		assertEquals(409, refused.getStatusCodeValue());
		assertEquals("SESSION_OPENED_BY_RESPONSIBLE", ((Map<?, ?>) refused.getBody()).get("code"));
		TillPosMachine.Opening page = ((TillPosMachine) api.getCurrentPosMachine(pc).getBody()).getOpening();
		assertEquals(new TillPosMachine.Opening(false, "Caisse 1", null, null, null, null, false, "NEVER"),
				page);

		hasRight = true;
		CashierSession session = (CashierSession) api.openSession(body, pc).getBody();
		assertEquals("amira", session.getCashier().getUsername());
		assertEquals(Arrays.asList(CashierChangeType.OPEN, CashierChangeType.TAKE),
				linesOf(session).stream().map(CashierChange::getType).collect(Collectors.toList()));
		assertEquals(Collections.singletonList("SESSION_OPENED"), log.codes());

		CashierSession waiting = service.openMachineSession(karim, caisse2.getId(), 200.0);
		db.flush();
		pc.setRemoteAddr("10.0.0.2");
		assertEquals(new TillPosMachine.Opening(true, "Caisse 2", waiting.getId(), waiting.getSessionNumber(), null, null,
				false, "NEVER"),
				((TillPosMachine) api.getCurrentPosMachine(pc).getBody()).getOpening());
	}

	@Test
	@DisplayName("Off, as 3.8.0: a cashier without the right opens, no line in cashier_change, no fixed amount, no opening"
			+ " block sent to the till")
	void off() throws Exception {
		setting(AppConfigAPI.CASHIER_CHANGE, "OFF");
		hasRight = false;
		logged = amira;
		CashierSessionAPI api = new CashierSessionAPI();
		set(api, CashierSessionAPI.class, "currentUserProvider", currentUser);
		set(api, CashierSessionAPI.class, "sessionPosMachineService", machines);
		setService(api);
		MockHttpServletRequest pc = new MockHttpServletRequest();
		pc.setRemoteAddr("10.0.0.1");
		assertNull(((TillPosMachine) api.getCurrentPosMachine(pc).getBody()).getOpening());
		assertFalse(service.openingProposal(amira, "10.0.0.1").isPresent());
		CashierSession session = (CashierSession) api.openSession(Collections.singletonMap("openingCash", 50), pc).getBody();
		assertEquals("amira", session.getCashier().getUsername());
		assertTrue(linesOf(session).isEmpty());
		assertNull(handover.openingOf(session));
	}

	private void setService(CashierSessionAPI api) throws Exception {
		for (Class<?> type = CashierSessionAPI.class; type != null; type = type.getSuperclass()) {
			for (Field field : type.getDeclaredFields()) {
				if ("service".equals(field.getName())) {
					field.setAccessible(true);
					field.set(api, service);
					return;
				}
			}
		}
		throw new AssertionError("no field service");
	}

	// ─── B. The amount proposed ──────────────────────────────────────

	@Test
	@DisplayName("Proposed: what the last clôture left above 0; left 0, no clôture yet or not clôturée: the fixed amount;"
			+ " no fixed amount: nothing, as before")
	void proposed() {
		yesterday(caisse1, 80.0);
		OpeningFloatDTO left = service.machineOpeningProposal(caisse1.getId()).get();
		assertEquals(80.0, left.getProposedFloat(), 1e-9);
		assertEquals("YESTERDAY-Caisse 1", left.getSourceSessionNumber());
		assertNull(left.getFixedAmount());

		OpeningFloatDTO first = service.machineOpeningProposal(caisse2.getId()).get();
		assertEquals(200.0, first.getProposedFloat(), 1e-9);
		assertEquals(Boolean.TRUE, first.getFixedAmount());
		assertNull(first.getSourceSessionNumber());

		yesterday(caisse2, 0.0);
		assertEquals(200.0, service.machineOpeningProposal(caisse2.getId()).get().getProposedFloat(), 1e-9);
		setting(AppConfigAPI.FIXED_OPENING_AMOUNT, "");
		assertFalse(service.machineOpeningProposal(caisse2.getId()).isPresent());

		PosMachine caisse3 = machine("Caisse 3", "10.0.0.3");
		yesterday(caisse3, null);
		OpeningFloatDTO unverified = service.machineOpeningProposal(caisse3.getId()).get();
		assertNull(unverified.getProposedFloat());
		assertEquals("YESTERDAY-Caisse 3", unverified.getUnverifiedPrevious().getPreviousSessionNumber());
		setting(AppConfigAPI.FIXED_OPENING_AMOUNT, "200");
		unverified = service.machineOpeningProposal(caisse3.getId()).get();
		assertEquals(200.0, unverified.getProposedFloat(), 1e-9);
		assertEquals("YESTERDAY-Caisse 3", unverified.getUnverifiedPrevious().getPreviousSessionNumber(), "still said");
	}

	@Test
	@DisplayName("VERIFY_PREVIOUS_SESSION_BEFORE_OPENING refuses the responsible too while the previous is not clôturée")
	void previousNotVerified() {
		yesterday(caisse2, null);
		setting(AppConfigAPI.VERIFY_PREVIOUS_SESSION_BEFORE_OPENING, "true");
		assertEquals("PREVIOUS_SESSION_NOT_VERIFIED",
				refused(() -> service.openMachineSession(karim, caisse2.getId(), 200.0)).getCode());
	}

	@Test
	@DisplayName("The fixed amount: empty, or above 0 with 3 decimals at most")
	void fixedAmountChecked() {
		for (String good : new String[] { "", " ", null, "200", "0.5", "150.250", "150.2500" }) {
			fixed.check(AppConfigAPI.FIXED_OPENING_AMOUNT, good);
		}
		for (String bad : new String[] { "0", "-5", "abc", "1.2345", "1e30" }) {
			assertEquals("FIXED_OPENING_AMOUNT_INVALID",
					refused(() -> fixed.check(AppConfigAPI.FIXED_OPENING_AMOUNT, bad)).getCode(), bad);
		}
		fixed.check("OTHER", "abc");
	}

	// ─── The écart d'ouverture, on the opener ────────────────────────

	@Test
	@DisplayName("Écarts de caisse: the écart d'ouverture counts for the opener, the closing for the holder; the filter on"
			+ " the opener shows the opening alone, the filter on the holder the closing alone")
	void gapOnTheOpener() throws Exception {
		CashierSession session = service.openMachineSession(karim, caisse2.getId(), 195.0);
		session.setCashier(amira);
		session.setStatus(SessionStatus.CLOSED);
		session.setClosedAt(LocalDateTime.now());
		session.setRealCash(195.0);
		session.setPosUserClosureCash(185.0);
		CashierSession waiting = service.openMachineSession(karim, caisse1.getId(), 203.0);
		db.flush();

		JpaRepositoryFactory jpa = new JpaRepositoryFactory(db);
		SessionFiguresRepository figures = jpa.getRepository(SessionFiguresRepository.class);
		SessionFiguresService sessionFigures = new SessionFiguresService();
		set(sessionFigures, SessionFiguresService.class, "figures", figures);
		set(sessionFigures, SessionFiguresService.class, "sessionPosMachineService", machines);
		set(sessionFigures, SessionFiguresService.class, "drawerHandoverService", handover);
		CashDifferencesService differences = new CashDifferencesService();
		set(differences, CashDifferencesService.class, "figures", figures);
		set(differences, CashDifferencesService.class, "sessionFigures", sessionFigures);
		set(differences, CashDifferencesService.class, "drawerHandoverService", handover);
		set(differences, CashDifferencesService.class, "watchRepository", jpa.getRepository(CashWatchRepository.class));
		set(differences, CashDifferencesService.class, "sessionOpeners", openers);

		CashDifferencesDTO all = read(differences, null);
		assertEquals(2, all.getPeriodSessions());
		assertEquals(Arrays.asList("karim", "karim"),
				all.getContent().stream().map(CashDifferencesDTO.Line::getOpenedByName).collect(Collectors.toList()));
		assertEquals(-2.0, all.getTotal().getOpeningGapTotal(), 1e-9, "-5 and +3");
		assertEquals(-10.0, all.getTotal().getClosingTotal(), 1e-9);
		assertEquals(Arrays.asList("amira", "karim"),
				all.getCashiers().stream().map(CashierRow::getCashierName).collect(Collectors.toList()));
		assertEquals(0.0, all.getCashiers().get(0).getOpeningGapTotal(), 1e-9);
		assertEquals(-10.0, all.getCashiers().get(0).getClosingTotal(), 1e-9);
		assertEquals(-2.0, all.getCashiers().get(1).getOpeningGapTotal(), 1e-9);
		assertEquals(0.0, all.getCashiers().get(1).getClosingTotal(), 1e-9);

		CashDifferencesDTO opener = read(differences, karim.getId());
		assertEquals(2, opener.getListedSessions());
		assertEquals(-2.0, opener.getTotal().getOpeningGapTotal(), 1e-9);
		assertEquals(0.0, opener.getTotal().getClosingTotal(), 1e-9);
		assertTrue(opener.getContent().stream().noneMatch(CashDifferencesDTO.Line::isPendingFinalClosing));

		CashDifferencesDTO holder = read(differences, amira.getId());
		assertEquals(Collections.singletonList(session.getId()),
				holder.getContent().stream().map(CashDifferencesDTO.Line::getSessionId).collect(Collectors.toList()));
		assertEquals(0.0, holder.getTotal().getOpeningGapTotal(), 1e-9);
		assertEquals(-10.0, holder.getTotal().getClosingTotal(), 1e-9);

		assertEquals("karim", handover.openingsOfDay(LocalDate.now()).get(0).getCashierName(), "the Journal's day");
		assertNull(waiting.getCashier());
	}

	private static CashDifferencesDTO read(CashDifferencesService service, Long cashierId) {
		return service.all(new CashDifferencesService.Filter(LocalDate.now(), LocalDate.now(), null, cashierId, true), true);
	}

	// ─── The script ──────────────────────────────────────────────────

	@Test
	@DisplayName("db/3.9.0/update.sql: the source of a float accepts NULL; the right to ADMIN and RESPONSIBLE, once, a store only")
	void script() throws Exception {
		String whole;
		try (InputStream in = getClass().getResourceAsStream("/db/3.9.0/update.sql")) {
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		assertTrue(section(whole, "opening-float-source")
				.contains("ALTER TABLE cashier_session_opening_float ALTER COLUMN source_session_id bigint NULL;"));
		String right = section(whole, "open-machine-session-right");
		assertTrue(right.contains("IF OBJECT_ID(N'cashier_change', N'U') IS NULL PRINT"));
		assertTrue(right.contains("ELSE IF EXISTS (SELECT 1 FROM app_role_permission WHERE permission_key = N'" + RIGHT + "')"));
		assertTrue(right.contains("SELECT r.id, N'" + RIGHT + "' FROM app_role r WHERE r.name IN (N'ADMIN', N'RESPONSIBLE');"));
	}

	private static String section(String whole, String name) {
		return whole.substring(whole.indexOf("-- >>> section " + name), whole.indexOf("-- <<< section " + name))
				.replaceAll("(?m)--.*$", "").replaceAll("\\s+", " ");
	}
}
