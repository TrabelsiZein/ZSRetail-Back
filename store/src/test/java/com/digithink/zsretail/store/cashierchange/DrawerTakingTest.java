package com.digithink.zsretail.store.cashierchange;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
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
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.method.HandlerMethod;

import com.auth0.jwt.JWT;
import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.controller.AppConfigAPI;
import com.digithink.zsretail.core.eventlog.EventCode;
import com.digithink.zsretail.core.eventlog.model.EventLogEntry;
import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.UserAccountRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.security.JwtTokens;
import com.digithink.zsretail.core.service.OpenSessionOfUser;
import com.digithink.zsretail.core.service._BaseService;
import com.digithink.zsretail.core.support.InMemoryEventLog;
import com.digithink.zsretail.store.cashierchange.controller.BadgeSignInAPI;
import com.digithink.zsretail.store.cashierchange.controller.DrawerAPI;
import com.digithink.zsretail.store.cashierchange.dto.BadgeSignedIn;
import com.digithink.zsretail.store.cashierchange.dto.DrawerTakeRequest;
import com.digithink.zsretail.store.cashierchange.dto.DrawerTaken;
import com.digithink.zsretail.store.cashierchange.model.CashierChange;
import com.digithink.zsretail.store.cashierchange.model.CashierChangeType;
import com.digithink.zsretail.store.cashierchange.model.CountState;
import com.digithink.zsretail.store.cashierchange.repository.CashierChangeRepository;
import com.digithink.zsretail.store.cashierchange.service.BadgeSignIn;
import com.digithink.zsretail.store.cashierchange.service.BadgeSignInEvents;
import com.digithink.zsretail.store.cashierchange.service.CashierChangeSetting;
import com.digithink.zsretail.store.cashierchange.service.DrawerCounts;
import com.digithink.zsretail.store.cashierchange.service.DrawerEvents;
import com.digithink.zsretail.store.cashierchange.service.DrawerHolders;
import com.digithink.zsretail.store.cashierchange.service.DrawerLock;
import com.digithink.zsretail.store.cashierchange.service.DrawerTaking;
import com.digithink.zsretail.store.cashierchange.service.GivenCount;
import com.digithink.zsretail.store.cashierchange.service.HeldSessionOfUser;
import com.digithink.zsretail.store.cashierchange.service.HolderDifferences;
import com.digithink.zsretail.store.cashierchange.service.SessionOpeners;
import com.digithink.zsretail.store.cashmovement.controller.CashMovementAPI;
import com.digithink.zsretail.store.controller.CashierSessionAPI;
import com.digithink.zsretail.store.controller.ExchangeAPI;
import com.digithink.zsretail.store.controller.ReturnHeaderAPI;
import com.digithink.zsretail.store.controller.SalesHeaderAPI;
import com.digithink.zsretail.store.eventlog.TillEvents;
import com.digithink.zsretail.store.posaccess.PosAccessAnswer;
import com.digithink.zsretail.store.posaccess.PosAccessTries;
import com.digithink.zsretail.store.posmachine.DrawerRuleException;
import com.digithink.zsretail.store.posmachine.controller.PosMachineSellingGuard;
import com.digithink.zsretail.store.posmachine.dto.TillPosMachine;
import com.digithink.zsretail.store.posmachine.model.PosMachine;
import com.digithink.zsretail.store.posmachine.repository.PosMachineRepository;
import com.digithink.zsretail.store.posmachine.repository.SessionPosMachineRepository;
import com.digithink.zsretail.store.posmachine.service.CashDrawerSetting;
import com.digithink.zsretail.store.posmachine.service.SessionPosMachineService;
import com.digithink.zsretail.store.service.CashierSessionService;

/**
 * 3.9.0, "passation de caisse" step 4a: a drawer taken, changed, left and released; who does not hold it refused; two
 * cashiers at once; the number of two sessions opened at once. The real services over H2, committed: each {@link Request}
 * has its own database session, as a request of the application, so two of them can run at the same time. "Caisse 1"
 * (10.0.0.1) is for everybody, "Caisse 2" (10.0.0.2) for amira and sami only.
 */
class DrawerTakingTest {

	private static final String CAISSE_1 = "10.0.0.1";
	private static final String CAISSE_2 = "10.0.0.2";
	private static final BCryptPasswordEncoder ENCODER = new BCryptPasswordEncoder(4);
	private static SessionFactory factory;

	private final InMemoryEventLog log = new InMemoryEventLog();
	private Instant now = Instant.parse("2026-12-16T08:00:00Z");
	private final PosAccessTries tries = new PosAccessTries(() -> now);
	private final JwtTokens tokens = com.digithink.zsretail.core.support.Tokens.of();
	private final PosAccessTries loginTries = new PosAccessTries(() -> now);
	private final List<Request> open = new ArrayList<>();
	/** The cash sold in every session so far: the expected cash is 200 + this. */
	private double cashSold;
	private Long karim;
	private Long amira;
	private Long sami;
	private Long caisse1;
	private Long caisse2;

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
				.setProperty("hibernate.connection.url",
						"jdbc:h2:mem:drawertaking;DB_CLOSE_DELAY=-1;MODE=MSSQLServer;LOCK_TIMEOUT=20000")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
	}

	@AfterAll
	static void closeFactory() {
		factory.close();
	}

	@BeforeEach
	void store() {
		try (Session db = factory.openSession()) {
			db.beginTransaction();
			db.createNativeQuery("SET REFERENTIAL_INTEGRITY FALSE").executeUpdate();
			for (String table : new String[] { "cashier_change", "cashier_session_pos_machine", "cashier_session",
					"pos_machine_user", "pos_machine", "app_role_permission", "user_account", "app_role", "general_setup" }) {
				db.createNativeQuery("DELETE FROM " + table).executeUpdate();
			}
			db.createNativeQuery("SET REFERENTIAL_INTEGRITY TRUE").executeUpdate();
			AppRole cashier = role(db, "POS_USER", "Caissier", "read:cashier-interface");
			AppRole responsible = role(db, "RESPONSIBLE", "Responsable", "read:cashier-interface", "read:home");
			AppRole office = role(db, "OFFICE", "Bureau", "read:home");
			karim = user(db, "karim", responsible, true);
			amira = user(db, "amira", cashier, true);
			sami = user(db, "sami", cashier, true);
			user(db, "nadia", office, true);
			user(db, "parti", cashier, false);
			caisse1 = machine(db, "Caisse 1", CAISSE_1);
			caisse2 = machine(db, "Caisse 2", CAISSE_2, amira, sami);
			setting(db, AppConfigAPI.CASH_DRAWER_OWNER, "POS_MACHINE");
			setting(db, AppConfigAPI.CASHIER_CHANGE, "WITHOUT_COUNT");
			db.getTransaction().commit();
		}
	}

	@AfterEach
	void end() {
		open.forEach(Request::end);
	}

	private static AppRole role(Session db, String name, String label, String... permissions) {
		AppRole role = new AppRole();
		role.setName(name);
		role.setLabel(label);
		role.setPermissions(new HashSet<>(Arrays.asList(permissions)));
		db.persist(role);
		return role;
	}

	/** Their login is their name, their password name-pw, their badge B-name. */
	private static Long user(Session db, String name, AppRole role, boolean active) {
		UserAccount user = new UserAccount();
		user.setUsername(name);
		user.setPassword(ENCODER.encode(name + "-pw"));
		user.setFullName(name.substring(0, 1).toUpperCase() + name.substring(1));
		user.setActive(active);
		user.setBadgeCode("B-" + name);
		user.setAppRole(role);
		db.persist(user);
		return user.getId();
	}

	private static Long machine(Session db, String name, String address, Long... allowed) {
		PosMachine machine = new PosMachine();
		machine.setName(name);
		machine.setIpAddress(address);
		machine.setActive(true);
		machine.setUsersRestricted(allowed.length > 0);
		machine.setAllowedUserIds(new HashSet<>(Arrays.asList(allowed)));
		db.persist(machine);
		return machine.getId();
	}

	private static void setting(Session db, String code, String value) {
		GeneralSetup row = db.createQuery("FROM GeneralSetup WHERE code = :code", GeneralSetup.class)
				.setParameter("code", code).uniqueResultOptional().orElseGet(GeneralSetup::new);
		row.setCode(code);
		row.setValeur(value);
		row.setReadOnly(false);
		db.saveOrUpdate(row);
	}

	private void off() {
		run(null, r -> {
			setting(r.db, AppConfigAPI.CASHIER_CHANGE, "OFF");
			return null;
		});
	}

	/** One request of the application: its database session, its transaction, its user, the real services. */
	private final class Request {

		final Session db = factory.openSession();
		final CashierSessionRepository sessions;
		final CashierChangeRepository changes;
		final SessionPosMachineService machines;
		final DrawerHolders holders;
		final DrawerTaking taking;
		final HolderDifferences differences;
		final BadgeSignInAPI login;
		final com.digithink.zsretail.store.cashierchange.controller.DrawerCountOpeningAPI countOpening;
		final CashierSessionService service;
		final CashierSessionAPI api = new CashierSessionAPI();
		final PosMachineSellingGuard guard;
		final CurrentUserProvider current;

		Request(Long userId) {
			try {
				db.beginTransaction();
				JpaRepositoryFactory jpa = new JpaRepositoryFactory(db);
				current = new CurrentUserProvider() {
					@Override
					public UserAccount getCurrentUser() {
						return db.get(UserAccount.class, userId);
					}

					@Override
					public String getCurrentUserName() {
						return getCurrentUser().getUsername();
					}

					@Override
					public boolean currentUserHasPermission(String key) {
						return karim.equals(userId);
					}
				};
				GeneralSetupRepository setups = jpa.getRepository(GeneralSetupRepository.class);
				sessions = jpa.getRepository(CashierSessionRepository.class);
				changes = jpa.getRepository(CashierChangeRepository.class);
				CashDrawerSetting drawer = new CashDrawerSetting(setups);
				CashierChangeSetting setting = new CashierChangeSetting(setups, drawer);
				machines = new SessionPosMachineService(jpa.getRepository(PosMachineRepository.class),
						jpa.getRepository(SessionPosMachineRepository.class), sessions, drawer);
				DrawerLock lock = new DrawerLock(setups);
				DrawerEvents events = new DrawerEvents(log.eventLog());
				service = new CashierSessionService();
				differences = new HolderDifferences(changes,
						jpa.getRepository(com.digithink.zsretail.store.repository.PaymentChangeLogRepository.class),
						jpa.getRepository(com.digithink.zsretail.store.repository.SessionCashCountRepository.class));
				DrawerCounts counts = new DrawerCounts(setting, changes, service, differences);
				holders = new DrawerHolders(sessions, changes, machines, setting, lock, events, counts);
				set(holders, DrawerHolders.class, "em", db);
				java.lang.reflect.Constructor<DrawerTaking> taker = DrawerTaking.class.getDeclaredConstructor(
						SessionPosMachineService.class, DrawerHolders.class, DrawerEvents.class, UserAccountRepository.class,
						org.springframework.security.crypto.password.PasswordEncoder.class, JwtTokens.class, PosAccessTries.class);
				taker.setAccessible(true);
				taking = taker.newInstance(machines, holders, events, jpa.getRepository(UserAccountRepository.class), ENCODER,
						tokens, tries);
				java.lang.reflect.Constructor<BadgeSignIn> signIn = BadgeSignIn.class.getDeclaredConstructor(
						CashierChangeSetting.class, SessionPosMachineService.class, DrawerHolders.class,
						BadgeSignInEvents.class, UserAccountRepository.class, org.springframework.security.crypto.password.PasswordEncoder.class,
						JwtTokens.class, PosAccessTries.class);
				signIn.setAccessible(true);
				login = new BadgeSignInAPI(signIn.newInstance(setting, machines, holders, new BadgeSignInEvents(log.eventLog()),
						jpa.getRepository(UserAccountRepository.class), ENCODER, tokens, loginTries));
				ApplicationModeService mode = new ApplicationModeService();
				set(mode, ApplicationModeService.class, "environment", new MockEnvironment().withProperty("eventlog.enabled", "true"));
				Method initOwnership = ApplicationModeService.class.getDeclaredMethod("initOwnership");
				initOwnership.setAccessible(true);
				initOwnership.invoke(mode);
				countOpening = new com.digithink.zsretail.store.cashierchange.controller.DrawerCountOpeningAPI(
						new com.digithink.zsretail.store.cashierchange.service.DrawerCountOpening(taking, holders,
								new com.digithink.zsretail.store.draweropening.DrawerOpening(
										new com.digithink.zsretail.store.draweropening.DrawerOpenButton(setups, mode), sessions, machines,
										log.eventLog())),
						current);
				set(service, CashierSessionService.class, "cashierSessionRepository", sessions);
				set(service, CashierSessionService.class, "expectedCashSums", (com.digithink.zsretail.store.service.ExpectedCashSums) all -> {
					Map<Long, com.digithink.zsretail.store.service.ExpectedCashSums.Sums> sums = new HashMap<>();
					all.forEach(one -> {
						com.digithink.zsretail.store.service.ExpectedCashSums.Sums of = new com.digithink.zsretail.store.service.ExpectedCashSums.Sums();
						of.cashPaid = cashSold;
						sums.put(one.getId(), of);
					});
					return sums;
				});
				set(service, CashierSessionService.class, "applicationModeService", mode);
				set(service, CashierSessionService.class, "sessionPosMachineService", machines);
				set(service, CashierSessionService.class, "generalSetupRepository", setups);
				set(service, CashierSessionService.class, "cashierChangeSetting", setting);
				set(service, CashierSessionService.class, "cashierChangeRepository", changes);
				set(service, CashierSessionService.class, "drawerLock", lock);
				set(service, CashierSessionService.class, "drawerHolders", holders);
				set(service, CashierSessionService.class, "holderDifferences", differences);
				set(service, CashierSessionService.class, "tillEvents", new TillEvents(log.eventLog()));
				set(service, _BaseService.class, "currentUserProvider", current);
				set(api, CashierSessionAPI.class, "currentUserProvider", current);
				set(api, CashierSessionAPI.class, "sessionPosMachineService", machines);
				for (Class<?> type = CashierSessionAPI.class; type != null; type = type.getSuperclass()) {
					for (Field field : type.getDeclaredFields()) {
						if ("service".equals(field.getName())) {
							field.setAccessible(true);
							field.set(api, service);
						}
					}
				}
				guard = new PosMachineSellingGuard(machines, current, holders);
			} catch (ReflectiveOperationException e) {
				throw new IllegalStateException(e);
			}
			synchronized (open) {
				open.add(this);
			}
		}

		void commit() {
			db.getTransaction().commit();
			db.close();
		}

		void end() {
			if (db.isOpen()) {
				db.getTransaction().rollback();
				db.close();
			}
		}

		PosMachine machine(Long id) {
			return db.get(PosMachine.class, id);
		}

		UserAccount user(Long id) {
			return db.get(UserAccount.class, id);
		}

		/** The POST /sales-header/... (or another) through the guard: null when it lets it go, else the code it answers. */
		String guarded(Class<?> controller, String method, String address) {
			try {
				MockHttpServletRequest request = new MockHttpServletRequest("POST", "/" + method);
				request.setRemoteAddr(address);
				MockHttpServletResponse response = new MockHttpServletResponse();
				Method handler = Arrays.stream(controller.getMethods())
						.filter(m -> m.getName().equals(method) && !m.isBridge()).findFirst().get();
				if (guard.preHandle(request, response,
						new HandlerMethod(controller.getDeclaredConstructor().newInstance(), handler))) {
					return null;
				}
				assertEquals(409, response.getStatus());
				return new com.fasterxml.jackson.databind.ObjectMapper().readTree(response.getContentAsString()).get("code")
						.asText();
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		}
	}

	private static void set(Object target, Class<?> owner, String name, Object value) throws ReflectiveOperationException {
		Field field = owner.getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}

	/** A request of this user, committed (rolled back when it is refused). */
	private <T> T run(Long userId, Function<Request, T> what) {
		Request request = new Request(userId);
		T result = what.apply(request);
		request.commit();
		return result;
	}

	/** The session of a POS machine opened by karim, its drawer held by nobody: its id. */
	private Long opened(Long machineId) {
		return run(karim, r -> {
			try {
				return r.service.openMachineSession(r.user(karim), machineId, 200.0).getId();
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		});
	}

	private Long held(Long sessionId) {
		return run(null, r -> r.sessions.findHolder(sessionId).map(UserAccount::getId).orElse(null));
	}

	private List<String> lines(Long sessionId) {
		return run(null, r -> r.changes.findBySessionIdOrderByChangedAtAscIdAsc(sessionId).stream()
				.map(c -> c.getType() + " " + SessionOpeners.name(c.getOldCashier()) + ">" + SessionOpeners.name(c.getNewCashier())
						+ " by " + SessionOpeners.name(c.getRecordedBy()))
				.collect(Collectors.toList()));
	}

	private static DrawerTakeRequest password(String login, String password, Long sessionId, Long holderId) {
		DrawerTakeRequest request = new DrawerTakeRequest();
		request.setMode("PASSWORD");
		request.setUsername(login);
		request.setPassword(password);
		request.setSessionId(sessionId);
		request.setHolderId(holderId);
		return request;
	}

	private static DrawerTakeRequest badge(String code, Long sessionId, Long holderId) {
		DrawerTakeRequest request = new DrawerTakeRequest();
		request.setMode("BADGE");
		request.setBadgeCode(code);
		request.setSessionId(sessionId);
		request.setHolderId(holderId);
		return request;
	}

	/** POST /cashier-session/drawer/take from this address, with the token of this user. */
	private ResponseEntity<?> take(Long screenUser, DrawerTakeRequest body, String address) {
		return run(screenUser, r -> {
			MockHttpServletRequest http = new MockHttpServletRequest("POST", "/cashier-session/drawer/take");
			http.setRemoteAddr(address);
			return new DrawerAPI(r.taking, r.holders, r.current).take(body, http);
		});
	}

	private ResponseEntity<?> leave(Long user, Long sessionId, int cartLines) {
		Map<String, Object> body = new HashMap<>();
		body.put("sessionId", sessionId);
		body.put("cartLines", cartLines);
		return run(user, r -> new DrawerAPI(r.taking, r.holders, r.current).leave(body));
	}

	private static DrawerTaken taken(ResponseEntity<?> answer) {
		assertEquals(200, answer.getStatusCodeValue(), String.valueOf(answer.getBody()));
		return (DrawerTaken) answer.getBody();
	}

	private static void refused(int status, String code, ResponseEntity<?> answer) {
		assertEquals(status, answer.getStatusCodeValue());
		assertEquals(code, ((Map<?, ?>) answer.getBody()).get("code"));
	}

	private static Object param(ResponseEntity<?> answer, String name) {
		return ((Map<?, ?>) ((Map<?, ?>) answer.getBody()).get("params")).get(name);
	}

	/**
	 * The guard as it runs before a request: no database session open around it, each repository call has its own (the
	 * application's shared EntityManager). Its 409 as "code: message"; null when the request goes on.
	 */
	private String beforeRequest(Long userId, String address) throws Exception {
		JpaRepositoryFactory jpa = new JpaRepositoryFactory(
				org.springframework.orm.jpa.SharedEntityManagerCreator.createSharedEntityManager(factory));
		UserAccount user = jpa.getRepository(UserAccountRepository.class).findById(userId).get();
		GeneralSetupRepository setups = jpa.getRepository(GeneralSetupRepository.class);
		CashierSessionRepository sessions = jpa.getRepository(CashierSessionRepository.class);
		CashDrawerSetting drawer = new CashDrawerSetting(setups);
		SessionPosMachineService machines = new SessionPosMachineService(jpa.getRepository(PosMachineRepository.class),
				jpa.getRepository(SessionPosMachineRepository.class), sessions, drawer);
		PosMachineSellingGuard guard = new PosMachineSellingGuard(machines, new CurrentUserProvider() {
			@Override
			public UserAccount getCurrentUser() {
				return user;
			}
		}, new DrawerHolders(sessions, null, machines, new CashierChangeSetting(setups, drawer), null, null, null));
		MockHttpServletRequest request = new MockHttpServletRequest("POST", "/sales-header/process-sale");
		request.setRemoteAddr(address);
		MockHttpServletResponse response = new MockHttpServletResponse();
		Method sale = Arrays.stream(SalesHeaderAPI.class.getMethods())
				.filter(m -> m.getName().equals("processSale") && !m.isBridge()).findFirst().get();
		if (guard.preHandle(request, response, new HandlerMethod(new SalesHeaderAPI(), sale))) {
			return null;
		}
		assertEquals(409, response.getStatus());
		com.fasterxml.jackson.databind.JsonNode body = new com.fasterxml.jackson.databind.ObjectMapper()
				.readTree(response.getContentAsString());
		return body.get("code").asText() + ": " + body.get("error").asText();
	}

	@Test
	@DisplayName("Who does not hold the drawer is told why before the request has its database session (3.10.0: the session's"
			+ " number was read too late, a 500): held by another, waiting, no session, the holder on another POS machine")
	void refusedBeforeTheRequestHasItsDatabaseSession() throws Exception {
		assertEquals("DRAWER_NO_SESSION: No session is open on the POS machine 'Caisse 1': a responsible must open one.",
				beforeRequest(sami, CAISSE_1));
		Long session = opened(caisse1);
		String number = run(null, r -> r.sessions.findById(session).get().getSessionNumber());
		assertEquals("DRAWER_WAITING: Nobody holds the drawer of the POS machine 'Caisse 1' (session " + number
				+ "): it must be taken first.", beforeRequest(sami, CAISSE_1));
		taken(take(karim, badge("B-amira", session, null), CAISSE_1));
		assertEquals("DRAWER_TAKEN_OVER: The drawer of the POS machine 'Caisse 1' (session " + number + ") is held by Amira.",
				beforeRequest(sami, CAISSE_1));
		assertNull(beforeRequest(amira, CAISSE_1));
		assertTrue(beforeRequest(amira, CAISSE_2).startsWith("OTHER_POS_MACHINE: "));
	}

	// ─── A. Taking, changing ─────────────────────────────────────────

	@Test
	@DisplayName("First take by badge, then another cashier by password: the holder, one line each (OPEN, TAKE, CHANGE), the"
			+ " new cashier's own token, a sign-in's, the events; the same cashier again: a token, nothing written")
	void takeAndChange() {
		Long session = opened(caisse1);
		long before = System.currentTimeMillis();
		DrawerTaken first = taken(take(karim, badge(" B-amira ", session, null), CAISSE_1));
		assertEquals(amira, held(session));
		assertEquals("amira", first.getLogin().getUsername());
		assertEquals("amira", JWT.decode(first.getLogin().getToken()).getSubject(), "the tickets carry the new cashier's name");
		assertTrue(Math.abs(first.getExpiresAt() - before - JwtTokens.DEFAULT_HOURS * 3600_000L) < 60_000, "the life of a sign-in");
		assertEquals(first.getExpiresAt() / 1000, JWT.decode(first.getLogin().getToken()).getExpiresAt().getTime() / 1000);
		assertNull(first.getPreviousCashierName());
		assertTrue(first.getLogin().getPermissions().contains("read:cashier-interface"));

		DrawerTaken second = taken(take(amira, password("sami", "sami-pw", session, amira), CAISSE_1));
		assertEquals("Amira", second.getPreviousCashierName());
		assertFalse(second.getLogin().isSameUser());
		assertEquals(sami, held(session));
		DrawerTaken again = taken(take(amira, password("sami", "sami-pw", session, amira), CAISSE_1));
		assertTrue(again.getLogin().isSameUser(), "an answer lost on the way, asked again with the old holder");

		assertEquals(Arrays.asList("OPEN null>null by Karim", "TAKE null>Amira by Amira", "CHANGE Amira>Sami by Sami"),
				lines(session));
		assertEquals(Arrays.asList("SESSION_OPENED_FOR_MACHINE", "DRAWER_TAKEN", "CASHIER_CHANGED"), log.codes());
		EventLogEntry change = log.only("CASHIER_CHANGED");
		assertEquals("sami", change.getUserLogin(), "who took it, not the screen's user");
		assertEquals(session, change.getSessionId());
		assertEquals("Caisse 1", change.getPosMachineName());
		assertEquals("Amira", change.getOldValue());
		assertEquals("Sami", change.getNewValue());
		assertTrue(change.getDetails().startsWith("Changement de caissier du poste « Caisse 1 »"), change.getDetails());
	}

	@Test
	@DisplayName("The holder expected is not the holder: 409 DRAWER_CHANGED naming who holds it, nothing written; the same"
			+ " when another session was expected")
	void changedMeanwhile() {
		Long session = opened(caisse1);
		taken(take(karim, badge("B-amira", session, null), CAISSE_1));
		ResponseEntity<?> late = take(karim, badge("B-sami", session, null), CAISSE_1);
		refused(409, "DRAWER_CHANGED", late);
		assertEquals("Amira", param(late, "cashier"));
		refused(409, "DRAWER_CHANGED", take(karim, badge("B-sami", session + 1000, amira), CAISSE_1));
		assertEquals(amira, held(session));
		assertEquals(2, lines(session).size());
		assertEquals("DRAWER_CHANGED", log.all("DRAWER_TAKE_REFUSED").get(0).getNewValue());
	}

	@Test
	@DisplayName("One drawer per cashier: who holds Caisse 1 and takes Caisse 2 releases Caisse 1, which waits (LEAVE), with"
			+ " its event on its own session and machine")
	void released() {
		Long first = opened(caisse1);
		Long second = opened(caisse2);
		taken(take(karim, badge("B-amira", first, null), CAISSE_1));
		DrawerTaken moved = taken(take(karim, badge("B-amira", second, null), CAISSE_2));
		assertEquals("Caisse 1", moved.getReleasedPosMachineName());
		assertNull(held(first));
		assertEquals(amira, held(second));
		assertEquals(Arrays.asList("OPEN null>null by Karim", "TAKE null>Amira by Amira", "LEAVE Amira>null by Amira"),
				lines(first));
		EventLogEntry event = log.only("DRAWER_RELEASED");
		assertEquals(first, event.getSessionId());
		assertEquals("Caisse 1", event.getPosMachineName());
		assertTrue(event.getDetails().contains("a pris la caisse du poste « Caisse 2 »"), event.getDetails());
	}

	@Test
	@DisplayName("Refused, coded: no login, a role without the cashier interface, a user not among the machine's, an account"
			+ " deactivated, a PC that is no POS machine, no open session, the setting off; nothing changes hands")
	void refusals() {
		refused(409, "DRAWER_NO_SESSION", take(karim, badge("B-amira", 1L, null), CAISSE_1));
		Long session = opened(caisse2);
		refused(409, "DRAWER_NO_POS_MACHINE", take(karim, badge("B-amira", session, null), "10.0.0.99"));
		refused(400, "DRAWER_LOGIN_REQUIRED", take(karim, password(" ", "x", session, null), CAISSE_2));
		refused(400, "POS_ACCESS_PASSWORD_REQUIRED", take(karim, password("amira", "", session, null), CAISSE_2));
		refused(400, "POS_ACCESS_BADGE_REQUIRED", take(karim, badge("", session, null), CAISSE_2));
		refused(400, "POS_ACCESS_MODE_INVALID", take(karim, new DrawerTakeRequest(), CAISSE_2));
		assertTrue(log.all("DRAWER_TAKE_REFUSED").isEmpty(), "a body not well made writes no event");

		ResponseEntity<?> role = take(karim, badge("B-nadia", session, null), CAISSE_2);
		refused(403, "DRAWER_ROLE_NOT_CASHIER", role);
		assertEquals("Bureau", param(role, "role"));
		ResponseEntity<?> notListed = take(karim, badge("B-karim", session, null), CAISSE_2);
		refused(403, "DRAWER_USER_NOT_ALLOWED", notListed);
		assertEquals("Caisse 2", param(notListed, "posMachine"));
		refused(403, "POS_ACCESS_ACCOUNT_INACTIVE", take(karim, password("parti", "parti-pw", session, null), CAISSE_2));
		assertNull(held(session));
		assertEquals(Arrays.asList("DRAWER_ROLE_NOT_CASHIER", "DRAWER_USER_NOT_ALLOWED", "POS_ACCESS_ACCOUNT_INACTIVE"),
				log.all("DRAWER_TAKE_REFUSED").stream().map(EventLogEntry::getNewValue).collect(Collectors.toList()));
		assertEquals("Prise de la caisse du poste « Caisse 2 » refusée (par badge) : Karim n'est pas parmi les utilisateurs de"
				+ " ce poste.", log.all("DRAWER_TAKE_REFUSED").get(1).getDetails());

		off();
		refused(409, "CASHIER_CHANGE_OFF", take(karim, badge("B-amira", session, null), CAISSE_2));
		refused(409, "CASHIER_CHANGE_OFF", leave(amira, session, 0));
	}

	@Test
	@DisplayName("Five identifications refused in a row block the POS machine five minutes, the right badge included; the"
			+ " role's and the list's refusals are not counted; the others POS machines are not blocked")
	void blocked() {
		Long session = opened(caisse1);
		Long other = opened(caisse2);
		refused(403, "DRAWER_ROLE_NOT_CASHIER", take(karim, badge("B-nadia", session, null), CAISSE_1));
		refused(403, "POS_ACCESS_BADGE_UNKNOWN", take(karim, badge("B-nobody", session, null), CAISSE_1));
		refused(403, "POS_ACCESS_WRONG_CREDENTIALS", take(karim, password("amira", "no", session, null), CAISSE_1));
		refused(403, "POS_ACCESS_WRONG_CREDENTIALS", take(karim, password("nobody", "no", session, null), CAISSE_1));
		ResponseEntity<?> fourth = take(karim, badge("B-nobody", session, null), CAISSE_1);
		assertNull(param(fourth, "blocked"));
		ResponseEntity<?> fifth = take(karim, badge("B-nobody", session, null), CAISSE_1);
		refused(403, "POS_ACCESS_BADGE_UNKNOWN", fifth);
		assertEquals(Boolean.TRUE, param(fifth, "blocked"));
		assertEquals(300L, param(fifth, "seconds"));

		refused(429, "POS_ACCESS_BLOCKED", take(karim, badge("B-amira", session, null), CAISSE_1));
		assertNull(held(session));
		taken(take(karim, badge("B-amira", other, null), CAISSE_2));
		assertEquals(Arrays.asList("POS_ACCESS_BADGE_UNKNOWN", "POS_ACCESS_BLOCKED"),
				log.all("DRAWER_TAKE_BLOCKED").stream().map(EventLogEntry::getNewValue).collect(Collectors.toList()));
		assertEquals(5.0, log.all("DRAWER_TAKE_BLOCKED").get(0).getAmount(), 0);
		assertTrue(EventCode.amountIsCount("DRAWER_TAKE_BLOCKED"));
		assertEquals(5, log.all("DRAWER_TAKE_REFUSED").size());
		assertTrue(log.rows.stream().noneMatch(row -> String.valueOf(row.getDetails()).contains("B-nobody")),
				"a badge's code is never written");

		now = now.plusSeconds(301);
		assertEquals("Amira", SessionOpeners.name(run(null, r -> r.user(amira))));
		taken(take(karim, badge("B-sami", session, null), CAISSE_1));
	}

	// ─── Two cashiers at once ────────────────────────────────────────

	/**
	 * Starts this request while another one is not committed: it must wait, until {@code release} commits the other. The
	 * other is committed only once the database says that the second waits for its lock, however slow the machine is: what
	 * the second does before the lock is always done before that commit.
	 */
	private static <T> T waits(java.util.function.Supplier<T> second, Runnable release) throws Exception {
		CompletableFuture<T> running = CompletableFuture.supplyAsync(second);
		long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
		while (!oneWaitsForALock()) {
			if (running.isDone()) {
				fail("the second one did not wait, it ended with " + running.get());
			}
			assertTrue(System.nanoTime() < limit, "the second one neither waits for the lock nor ends");
			Thread.sleep(10);
		}
		release.run();
		return running.get(20, TimeUnit.SECONDS);
	}

	/** H2's own list of its sessions: one of them is blocked by another (this class's database: the two requests only). */
	private static boolean oneWaitsForALock() {
		try (Session db = factory.openSession()) {
			return ((Number) db
					.createNativeQuery("SELECT COUNT(*) FROM INFORMATION_SCHEMA.SESSIONS WHERE BLOCKER_ID IS NOT NULL")
					.getSingleResult()).intValue() > 0;
		}
	}

	@Test
	@DisplayName("Two cashiers take the same drawer at once, both seeing amira: the second waits for the first, then is"
			+ " refused DRAWER_CHANGED naming the first, even with the session read before; one CHANGE line")
	void twoAtOnce() throws Exception {
		Long session = opened(caisse1);
		taken(take(karim, badge("B-amira", session, null), CAISSE_1));
		Request first = new Request(amira);
		first.holders.take(first.user(sami), first.machine(caisse1), session, amira, GivenCount.NONE);
		first.db.flush();
		DrawerRuleException refusal = waits(() -> {
			Request second = new Request(amira);
			assertEquals(amira, second.db.get(CashierSession.class, session).getCashier().getId());
			return assertThrows(DrawerRuleException.class,
					() -> second.holders.take(second.user(karim), second.machine(caisse1), session, amira, GivenCount.NONE));
		}, first::commit);
		assertEquals("DRAWER_CHANGED", refusal.getCode());
		assertEquals("Sami", refusal.getParams().get("cashier"));
		open.forEach(Request::end);
		assertEquals(sami, held(session));
		assertEquals(1, lines(session).stream().filter(line -> line.startsWith("CHANGE")).count());
	}

	@Test
	@DisplayName("One cashier on two POS machines at once: one after the other, the second take releases the first drawer;"
			+ " never two drawers")
	void sameCashierTwoMachines() throws Exception {
		Long first = opened(caisse1);
		Long second = opened(caisse2);
		Request one = new Request(karim);
		one.holders.take(one.user(sami), one.machine(caisse1), first, null, GivenCount.NONE);
		one.db.flush();
		String released = waits(() -> run(karim,
				r -> r.holders.take(r.user(sami), r.machine(caisse2), second, null, GivenCount.NONE).getReleasedMachine()), one::commit);
		assertEquals("Caisse 1", released);
		assertNull(held(first));
		assertEquals(sami, held(second));
	}

	@Test
	@DisplayName("Left while another takes it: who reads the session before the leaving and takes it back from amira is"
			+ " refused; amira herself takes it again, the table written although the session read says it is hers")
	void leftMeanwhile() throws Exception {
		Long session = opened(caisse1);
		taken(take(karim, badge("B-amira", session, null), CAISSE_1));
		Request stale = new Request(amira);
		stale.db.get(CashierSession.class, session);
		assertEquals(204, leave(amira, session, 0).getStatusCodeValue());
		stale.holders.take(stale.user(amira), stale.machine(caisse1), session, null, GivenCount.NONE);
		stale.commit();
		assertEquals(amira, held(session));
		assertEquals(CashierChangeType.TAKE, run(null, r -> r.changes.findBySessionIdOrderByChangedAtAscIdAsc(session))
				.stream().reduce((a, b) -> b).map(CashierChange::getType).get());
	}

	// ─── B. Leaving ──────────────────────────────────────────────────

	@Test
	@DisplayName("Quitter la caisse: the session open with nobody, a LEAVE line and its event; refused with cart lines, to"
			+ " who does not hold it, twice")
	void leaving() {
		Long session = opened(caisse1);
		taken(take(karim, badge("B-amira", session, null), CAISSE_1));
		ResponseEntity<?> cart = leave(amira, session, 3);
		refused(409, "DRAWER_LEAVE_CART_NOT_EMPTY", cart);
		assertEquals(3, param(cart, "count"));
		refused(409, "DRAWER_TAKEN_OVER", leave(sami, session, 0));
		assertEquals(amira, held(session));
		assertEquals(204, leave(amira, session, 0).getStatusCodeValue());
		assertNull(held(session));
		refused(409, "DRAWER_WAITING", leave(amira, session, 0));
		assertEquals(Arrays.asList("OPEN null>null by Karim", "TAKE null>Amira by Amira", "LEAVE Amira>null by Amira"),
				lines(session));
		assertEquals(SessionStatus.OPENED, run(null, r -> r.sessions.findById(session).get().getStatus()));
		assertEquals("Amira", log.only("DRAWER_LEFT").getOldValue());

		SessionOpeners.LastChange last = run(null,
				r -> new SessionOpeners(r.changes).lastChanges(Collections.singletonList(session)).get(session));
		assertEquals("Amira", last.getBefore(), "Caisse en direct: who held it last, and since when nobody does");
		assertTrue(last.getAt().isAfter(LocalDateTime.now().minusMinutes(1)));
	}

	// ─── Step 6: the count of who gives up the drawer ────────────────

	private void count(String choice) {
		run(null, r -> {
			setting(r.db, AppConfigAPI.CASHIER_CHANGE_COUNT, choice);
			return null;
		});
	}

	private static DrawerTakeRequest counted(DrawerTakeRequest request, Double amount) {
		request.setCountedCash(amount);
		return request;
	}

	private ResponseEntity<?> leaveCounted(Long user, Long sessionId, Object counted) {
		Map<String, Object> body = new HashMap<>();
		body.put("sessionId", sessionId);
		body.put("cartLines", 0);
		body.put("countedCash", counted);
		return run(user, r -> new DrawerAPI(r.taking, r.holders, r.current).leave(body));
	}

	/** Each line: type, state, counted/expected, counted by > for. */
	private List<String> counts(Long sessionId) {
		return run(null, r -> r.changes.findBySessionIdOrderByChangedAtAscIdAsc(sessionId).stream()
				.map(c -> c.getType() + " " + c.getCountState() + (c.getCountState() != CountState.COUNTED
						? c.getCountedCash() == null && c.getExpectedCash() == null && c.getCountedBy() == null
								&& c.getCountedFor() == null ? "" : " with a count"
						: " " + c.getCountedCash() + "/" + c.getExpectedCash() + " " + c.getCountedBy().getUsername() + ">"
								+ c.getCountedFor().getUsername()))
				.collect(Collectors.toList()));
	}

	private List<String> countEvents() {
		return log.codes().stream().filter(code -> code.startsWith("DRAWER_COUNT")).collect(Collectors.toList());
	}

	@Test
	@DisplayName("Count MANDATORY: none at the opening nor at the first take; the leaver's count goes with the change and with"
			+ " \"Quitter la caisse\", the session's expected cash frozen; each difference said once, since the count before")
	void countDone() {
		count("MANDATORY");
		Long session = opened(caisse1);
		taken(take(karim, badge("B-amira", session, null), CAISSE_1));
		cashSold = 100;
		taken(take(amira, counted(badge("B-sami", session, amira), 298.0), CAISSE_1));
		cashSold = 150;
		assertEquals(204, leaveCounted(sami, session, 348).getStatusCodeValue());
		cashSold = 500;
		assertEquals(Arrays.asList("OPEN null", "TAKE null", "CHANGE COUNTED 298.0/300.0 amira>amira",
				"LEAVE COUNTED 348.0/350.0 sami>sami"), counts(session));

		assertEquals(Arrays.asList("DRAWER_COUNTED_WITH_DIFFERENCE", "DRAWER_COUNTED"), countEvents());
		EventLogEntry short2 = log.only("DRAWER_COUNTED_WITH_DIFFERENCE");
		assertEquals("amira", short2.getUserLogin());
		assertEquals(-2.0, short2.getAmount(), 1e-9);
		assertEquals("300,000", short2.getOldValue());
		assertEquals("298,000", short2.getNewValue());
		assertEquals(session, short2.getSessionId());
		assertTrue(short2.getDetails().contains("avant de passer la caisse à"), short2.getDetails());
		assertTrue(short2.getDetails().contains("écart -2,000 (manquant)"), short2.getDetails());
		EventLogEntry exact = log.only("DRAWER_COUNTED");
		assertEquals("348,000", exact.getOldValue(), "sami received 298: amira's 2 are not said again");
		assertTrue(exact.getDetails().endsWith("sans écart."), exact.getDetails());
	}

	@Test
	@DisplayName("Count MANDATORY and none sent: 409 DRAWER_COUNT_REQUIRED naming who must count, no amount, nothing written,"
			+ " no event of a try refused; a count that is no amount: DRAWER_COUNT_INVALID")
	void countRequired() {
		count("MANDATORY");
		Long session = opened(caisse1);
		taken(take(karim, badge("B-amira", session, null), CAISSE_1));
		ResponseEntity<?> change = take(amira, badge("B-sami", session, amira), CAISSE_1);
		refused(409, "DRAWER_COUNT_REQUIRED", change);
		assertEquals(Collections.singletonMap("cashier", "Amira"), ((Map<?, ?>) change.getBody()).get("params"));
		refused(409, "DRAWER_COUNT_REQUIRED", leave(amira, session, 0));
		for (Double wrong : new Double[] { -1.0, 298.0005, Double.NaN, Double.POSITIVE_INFINITY, 1e12 }) {
			refused(409, "DRAWER_COUNT_INVALID", take(amira, counted(badge("B-sami", session, amira), wrong), CAISSE_1));
		}
		refused(409, "DRAWER_COUNT_INVALID", leaveCounted(amira, session, "298"));
		assertEquals(amira, held(session));
		assertEquals(2, counts(session).size());
		assertTrue(log.all("DRAWER_TAKE_REFUSED").isEmpty());
		assertTrue(countEvents().isEmpty());
		assertEquals(204, leaveCounted(amira, session, 0).getStatusCodeValue(), "an empty drawer is a count");
	}

	@Test
	@DisplayName("The count and the new holder go together: a badge or a password refused saves nothing of the count")
	void countWithARefusedBadge() {
		count("MANDATORY");
		Long session = opened(caisse1);
		taken(take(karim, badge("B-amira", session, null), CAISSE_1));
		refused(403, "POS_ACCESS_BADGE_UNKNOWN", take(amira, counted(badge("B-nobody", session, amira), 200.0), CAISSE_1));
		refused(403, "POS_ACCESS_WRONG_CREDENTIALS",
				take(amira, counted(password("sami", "no", session, amira), 200.0), CAISSE_1));
		refused(409, "DRAWER_CHANGED", take(amira, counted(badge("B-sami", session, karim), 200.0), CAISSE_1));
		assertEquals(Arrays.asList("OPEN null", "TAKE null"), counts(session));
		assertEquals(amira, held(session));
		assertTrue(countEvents().isEmpty());
	}

	@Test
	@DisplayName("Count OPTIONAL: skipped is kept as SKIPPED with its event, at the change and at the leaving; done, as in"
			+ " MANDATORY")
	void countSkipped() {
		count("OPTIONAL");
		Long session = opened(caisse1);
		taken(take(karim, badge("B-amira", session, null), CAISSE_1));
		taken(take(amira, badge("B-sami", session, amira), CAISSE_1));
		assertEquals(204, leave(sami, session, 0).getStatusCodeValue());
		taken(take(karim, badge("B-amira", session, null), CAISSE_1));
		assertEquals(204, leaveCounted(amira, session, 200.5).getStatusCodeValue());
		assertEquals(Arrays.asList("OPEN null", "TAKE null", "CHANGE SKIPPED", "LEAVE SKIPPED", "TAKE null",
				"LEAVE COUNTED 200.5/200.0 amira>amira"), counts(session));
		assertEquals(Arrays.asList("DRAWER_COUNT_SKIPPED", "DRAWER_COUNT_SKIPPED", "DRAWER_COUNTED_WITH_DIFFERENCE"),
				countEvents());
		assertEquals("amira", log.all("DRAWER_COUNT_SKIPPED").get(0).getUserLogin());
		assertTrue(log.all("DRAWER_COUNT_SKIPPED").get(1).getDetails().endsWith("de ne pas compter avant de quitter la caisse."));
		assertTrue(log.only("DRAWER_COUNTED_WITH_DIFFERENCE").getDetails().contains("+0,500 (excédent)"));
	}

	@Test
	@DisplayName("A drawer released is MISSING, said by DRAWER_RELEASED; MANDATORY: the next cashier, identified, is refused"
			+ " DRAWER_COUNT_DUE naming the one before, no amount, nothing written; their count gives them the drawer and puts"
			+ " the difference on the one before; a count due is asked once")
	void countDueMandatory() {
		count("MANDATORY");
		Long first = releasedBy("B-amira");
		assertEquals(Arrays.asList("OPEN null", "TAKE null", "LEAVE MISSING"), counts(first));
		assertTrue(log.only("DRAWER_RELEASED").getDetails().endsWith("en attente d'un caissier. Tiroir non compté."));

		refused(403, "POS_ACCESS_BADGE_UNKNOWN", take(karim, counted(badge("B-nobody", first, null), 198.0), CAISSE_1));
		for (DrawerTakeRequest without : new DrawerTakeRequest[] { badge("B-sami", first, null),
				skipped(badge("B-sami", first, null)) }) {
			ResponseEntity<?> due = take(karim, without, CAISSE_1);
			refused(409, "DRAWER_COUNT_DUE", due);
			Map<String, Object> params = new HashMap<>();
			params.put("cashier", "Amira");
			params.put("skippable", false);
			assertEquals(params, ((Map<?, ?>) due.getBody()).get("params"));
		}
		refused(409, "DRAWER_COUNT_INVALID", take(karim, counted(badge("B-sami", first, null), -1.0), CAISSE_1));
		assertNull(held(first));
		assertEquals(3, counts(first).size());
		assertEquals(1, log.all("DRAWER_TAKE_REFUSED").size(), "the unknown badge only: a count due is no try refused");
		assertTrue(countEvents().isEmpty());

		taken(take(karim, counted(badge("B-sami", first, null), 198.0), CAISSE_1));
		assertEquals(sami, held(first));
		assertEquals("TAKE COUNTED 198.0/200.0 sami>amira", counts(first).get(3));
		EventLogEntry alert = log.only("DRAWER_COUNTED_WITH_DIFFERENCE");
		assertEquals("sami", alert.getUserLogin());
		assertEquals(-2.0, alert.getAmount(), 1e-9);
		assertTrue(alert.getDetails().contains("à la place de "), alert.getDetails());
		assertTrue(alert.getDetails().contains(", pour "), alert.getDetails());

		assertEquals(204, leaveCounted(sami, first, 198).getStatusCodeValue());
		log.only("DRAWER_COUNTED"); // exact since the count before: amira's 2 are not sami's
		taken(take(karim, badge("B-karim", first, null), CAISSE_1));
		assertEquals("TAKE null", counts(first).get(5), "counted by who left: nothing due");
	}

	private ResponseEntity<?> openToCount(Long screen, DrawerTakeRequest body, String address) {
		return run(screen, r -> {
			MockHttpServletRequest http = new MockHttpServletRequest("POST", "/cashier-session/drawer/opening");
			http.setRemoteAddr(address);
			return r.countOpening.open(body, http);
		});
	}

	private void openButton(String value) {
		run(null, r -> {
			setting(r.db, AppConfigAPI.DRAWER_OPEN_BUTTON, value);
			return null;
		});
	}

	@Test
	@DisplayName("\"Ouvrir le tiroir\" in a count due: the event in the name of who counts, for the cashier before; the drawer"
			+ " does not change hands; absent, the event is never the absent cashier's")
	void openToCountDue() {
		count("MANDATORY");
		openButton("true");
		Long first = releasedBy("B-amira");
		ResponseEntity<?> answer = openToCount(karim, badge("B-sami", first, null), CAISSE_1);
		assertEquals(200, answer.getStatusCodeValue(), String.valueOf(answer.getBody()));
		com.digithink.zsretail.store.draweropening.DrawerOpeningSlip slip = (com.digithink.zsretail.store.draweropening.DrawerOpeningSlip) answer
				.getBody();
		assertEquals("Sami", slip.getUserName());
		assertEquals("Caisse 1", slip.getPosMachineName());
		EventLogEntry event = log.only("CASH_DRAWER_OPENED");
		assertEquals("sami", event.getUserLogin());
		assertEquals(first, event.getSessionId());
		assertEquals("passation de caisse, pour compter à la place de Amira", event.getNewValue());
		assertTrue(event.getDetails().contains("pour compter à la place de Amira) sur le poste « Caisse 1 »"), event.getDetails());
		assertNull(held(first));
		assertEquals(3, counts(first).size(), "nothing written but the event");

		taken(take(karim, counted(badge("B-sami", first, null), 200.0), CAISSE_1));
		assertEquals(200, openToCount(sami, absent(badge("B-karim", first, sami)), CAISSE_1).getStatusCodeValue());
		assertEquals("karim", log.all("CASH_DRAWER_OPENED").get(1).getUserLogin());
		assertEquals(200, openToCount(amira, badge("B-karim", first, sami), CAISSE_1).getStatusCodeValue(),
				"a screen that is not the holder's");
		assertEquals(sami, held(first));
	}

	@Test
	@DisplayName("\"Ouvrir le tiroir\" refused, nothing recorded: no count due from them, the button or the count off, the drawer"
			+ " changed hands, a role without the till; five unknown badges block it as the take, with one count for both")
	void openToCountRefused() {
		count("OPTIONAL");
		openButton("true");
		Long first = releasedBy("B-amira");
		refused(409, "DRAWER_COUNT_NOT_DUE", openToCount(karim, badge("B-amira", first, null), CAISSE_1));
		refused(409, "DRAWER_CHANGED", openToCount(karim, badge("B-sami", first, sami), CAISSE_1));
		refused(403, "DRAWER_ROLE_NOT_CASHIER", openToCount(karim, badge("B-nadia", first, null), CAISSE_1));
		openButton("false");
		refused(409, "DRAWER_BUTTON_OFF", openToCount(karim, badge("B-sami", first, null), CAISSE_1));
		openButton("true");
		count("NEVER");
		refused(409, "DRAWER_COUNT_NOT_DUE", openToCount(karim, badge("B-sami", first, null), CAISSE_1));
		count("OPTIONAL");
		taken(take(karim, skipped(badge("B-sami", first, null)), CAISSE_1));
		refused(409, "DRAWER_COUNT_NOT_DUE", openToCount(sami, badge("B-karim", first, sami), CAISSE_1));
		refused(409, "DRAWER_COUNT_NOT_DUE", openToCount(sami, absent(badge("B-sami", first, sami)), CAISSE_1));
		for (int i = 0; i < 4; i++) {
			refused(403, "POS_ACCESS_BADGE_UNKNOWN", openToCount(karim, badge("B-nobody", first, sami), CAISSE_1));
		}
		refused(403, "POS_ACCESS_BADGE_UNKNOWN", take(karim, badge("B-nobody", first, sami), CAISSE_1));
		refused(429, "POS_ACCESS_BLOCKED", openToCount(karim, badge("B-karim", first, sami), CAISSE_1));
		assertTrue(log.all("CASH_DRAWER_OPENED").isEmpty());
		off();
		refused(409, "CASHIER_CHANGE_OFF", openToCount(karim, badge("B-sami", first, null), CAISSE_1));
	}

	private static DrawerTakeRequest skipped(DrawerTakeRequest request) {
		request.setCountSkipped(true);
		return request;
	}

	private static DrawerTakeRequest absent(DrawerTakeRequest request) {
		request.setHolderAbsent(true);
		return request;
	}

	/** The session of Caisse 1, its drawer released uncounted by the cashier of this badge, who took Caisse 2's. */
	private Long releasedBy(String badge) {
		Long first = opened(caisse1);
		Long second = opened(caisse2);
		taken(take(karim, badge(badge, first, null), CAISSE_1));
		taken(take(karim, badge(badge, second, null), CAISSE_2));
		return first;
	}

	@Test
	@DisplayName("Count due, OPTIONAL: offered (skippable); skipped is kept as SKIPPED with its event, done without a"
			+ " difference DRAWER_COUNTED_BY_NEXT; the leaver skipped themselves: nothing is asked of the next")
	void countDueOptional() {
		count("OPTIONAL");
		Long first = releasedBy("B-amira");
		ResponseEntity<?> due = take(karim, badge("B-sami", first, null), CAISSE_1);
		refused(409, "DRAWER_COUNT_DUE", due);
		assertEquals(Boolean.TRUE, param(due, "skippable"));
		taken(take(karim, skipped(badge("B-sami", first, null)), CAISSE_1));
		assertEquals("TAKE SKIPPED", counts(first).get(3));
		EventLogEntry skip = log.only("DRAWER_COUNT_SKIPPED");
		assertEquals("sami", skip.getUserLogin());
		assertTrue(skip.getDetails().contains("à la place de "), skip.getDetails());

		assertEquals(204, leave(sami, first, 0).getStatusCodeValue());
		taken(take(karim, badge("B-karim", first, null), CAISSE_1));
		assertEquals(Arrays.asList("LEAVE SKIPPED", "TAKE null"), counts(first).subList(4, 6));

		taken(take(amira, counted(absent(badge("B-sami", first, karim)), 200.0), CAISSE_1));
		assertEquals("CHANGE COUNTED 200.0/200.0 sami>karim", counts(first).get(6));
		assertEquals("sami", log.only("DRAWER_COUNTED_BY_NEXT").getUserLogin());
	}

	@Test
	@DisplayName("The same cashier back on the drawer they left uncounted: no count, at the till and at the login page")
	void countNotDueToTheSame() {
		count("MANDATORY");
		Long first = releasedBy("B-amira");
		taken(take(karim, badge("B-amira", first, null), CAISSE_1));
		assertEquals("TAKE null", counts(first).get(3));
		Long second = run(null, r -> r.machines.openSessionOn(caisse2).get().getId());
		assertEquals("LEAVE MISSING", counts(second).get(2));
		BadgeSignedIn back = signedIn(signIn("B-amira", CAISSE_2));
		assertEquals(second, back.getDrawer().getSessionId());
		assertNull(back.getCountDue());
		assertTrue(countEvents().isEmpty());
	}

	@Test
	@DisplayName("\"Le caissier est absent\": on the holder's own screen the next cashier counts for them, traced; the same"
			+ " from a screen that is not the holder's, said or not")
	void holderAbsent() {
		count("MANDATORY");
		Long session = opened(caisse1);
		taken(take(karim, badge("B-amira", session, null), CAISSE_1));
		refused(409, "DRAWER_COUNT_REQUIRED", take(amira, badge("B-sami", session, amira), CAISSE_1));
		ResponseEntity<?> due = take(amira, absent(badge("B-sami", session, amira)), CAISSE_1);
		refused(409, "DRAWER_COUNT_DUE", due);
		assertEquals("Amira", param(due, "cashier"));
		taken(take(amira, counted(absent(badge("B-sami", session, amira)), 199.0), CAISSE_1));
		assertTrue(log.only("CASHIER_CHANGED").getDetails().contains("Passation faite en l'absence de "));

		refused(409, "DRAWER_COUNT_DUE", take(amira, badge("B-karim", session, sami), CAISSE_1));
		taken(take(amira, counted(badge("B-karim", session, sami), 199.0), CAISSE_1));
		assertEquals(Arrays.asList("OPEN null", "TAKE null", "CHANGE COUNTED 199.0/200.0 sami>amira",
				"CHANGE COUNTED 199.0/200.0 karim>sami"), counts(session));
		assertEquals(Arrays.asList("DRAWER_COUNTED_WITH_DIFFERENCE", "DRAWER_COUNTED_BY_NEXT"), countEvents());
	}

	@Test
	@DisplayName("Login page, a count due: signed in without the drawer, the answer says whose count and where, no amount;"
			+ " the drawer they hold elsewhere stays theirs; the count sent with the same badge gives the drawer; nothing due,"
			+ " one scan as before")
	void badgeSignInCountDue() {
		count("MANDATORY");
		Long first = releasedBy("B-amira");
		com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper();
		BadgeSignedIn answer = signedIn(signIn("B-sami", CAISSE_1));
		assertEquals("sami", answer.getLogin().getUsername());
		assertEquals("sami", JWT.decode(answer.getLogin().getToken()).getSubject());
		assertNull(answer.getDrawer());
		assertNull(held(first));
		assertEquals("{\"sessionId\":" + first + ",\"sessionNumber\":\"" + answer.getCountDue().getSessionNumber()
				+ "\",\"posMachineName\":\"Caisse 1\",\"cashierName\":\"Amira\",\"skippable\":false}",
				json.valueToTree(answer).get("countDue").toString());
		taken(take(sami, counted(badge("B-sami", first, null), 200.0), CAISSE_1));
		assertEquals("TAKE COUNTED 200.0/200.0 sami>amira", counts(first).get(3));

		// sami holds Caisse 1 and takes Caisse 2 from amira, whose count is made: Caisse 1 waits, its count due
		Long second = run(null, r -> r.machines.openSessionOn(caisse2).get().getId());
		taken(take(amira, counted(badge("B-sami", second, amira), 200.0), CAISSE_2));
		assertNotNull(signedIn(signIn("B-karim", CAISSE_1)).getCountDue());
		assertEquals(sami, held(second));
		taken(take(karim, counted(badge("B-karim", first, null), 200.0), CAISSE_1));
		assertEquals(204, leaveCounted(karim, first, 200).getStatusCodeValue());
		BadgeSignedIn oneScan = signedIn(signIn("B-amira", CAISSE_1));
		assertEquals(first, oneScan.getDrawer().getSessionId());
		assertFalse(json.valueToTree(oneScan).has("countDue"));
	}

	@Test
	@DisplayName("Count NEVER: as before step 6. No state, no event, no word of it, and what is sent is not looked at")
	void countNever() {
		for (String choice : new String[] { null, "NEVER" }) {
			store();
			log.rows.clear();
			if (choice != null) {
				count(choice);
			}
			Long first = opened(caisse1);
			Long second = opened(caisse2);
			taken(take(karim, badge("B-amira", first, null), CAISSE_1));
			taken(take(amira, absent(skipped(counted(badge("B-sami", first, amira), -5.0))), CAISSE_1));
			taken(take(karim, badge("B-sami", second, null), CAISSE_2));
			assertEquals(204, leaveCounted(sami, second, "x").getStatusCodeValue());
			assertEquals(Arrays.asList("OPEN null", "TAKE null", "CHANGE null", "LEAVE null"), counts(first));
			assertEquals(Arrays.asList("OPEN null", "TAKE null", "LEAVE null"), counts(second));
			assertTrue(countEvents().isEmpty());
			assertTrue(log.rows.stream().noneMatch(row -> String.valueOf(row.getDetails()).contains("compté")
					|| String.valueOf(row.getDetails()).contains("absence")));
			assertEquals(first, signedIn(signIn("B-amira", CAISSE_1)).getDrawer().getSessionId(), "released: one scan");
		}
	}

	@Test
	@DisplayName("Blind: the answer of a take with a count holds no amount, no difference, no state")
	void countBlind() {
		count("MANDATORY");
		Long session = opened(caisse1);
		taken(take(karim, badge("B-amira", session, null), CAISSE_1));
		cashSold = 123.456;
		DrawerTaken answer = taken(take(amira, counted(badge("B-sami", session, amira), 321.654), CAISSE_1));
		Map<?, ?> sent = new com.fasterxml.jackson.databind.ObjectMapper().convertValue(answer, Map.class);
		assertEquals(new HashSet<>(Arrays.asList("login", "expiresAt", "sessionId", "sessionNumber", "posMachineName",
				"previousCashierName", "releasedPosMachineName")), sent.keySet());
		ResponseEntity<?> left = leaveCounted(sami, session, 1.0);
		assertEquals(204, left.getStatusCodeValue());
		assertNull(left.getBody());
	}

	@Test
	@DisplayName("Closing with a difference: the amounts expected and missing only with \"Voir montants session\"")
	void closingRefusalBlind() {
		Long session = opened(caisse1);
		taken(take(karim, badge("B-amira", session, null), CAISSE_1));
		Map<?, ?> blind = closingRefused(amira);
		assertEquals("CASH_DISCREPANCY", blind.get("error"));
		assertEquals(150.0, blind.get("actualAmount"));
		assertFalse(blind.containsKey("expectedAmount"));
		assertFalse(blind.containsKey("discrepancyAmount"));
		taken(take(amira, badge("B-karim", session, amira), CAISSE_1));
		Map<?, ?> whole = closingRefused(karim); // currentUserHasPermission: karim only
		assertEquals(200.0, whole.get("expectedAmount"));
		assertEquals(50.0, whole.get("discrepancyAmount"));
	}

	/** The closing by who holds the drawer, its cash; {@code right}: to close with a difference. */
	private CashierSession close(Long user, Long session, double cash, boolean right) {
		return run(user, r -> {
			try {
				set(r.service, CashierSessionService.class, "salesHeaderRepository", new JpaRepositoryFactory(r.db)
						.getRepository(com.digithink.zsretail.core.repository.SalesHeaderRepository.class));
				set(r.service, CashierSessionService.class, "tillRightsGuard",
						new com.digithink.zsretail.store.service.TillRightsGuard() {
							@Override
							public boolean closeWithDifference(UserAccount who, CashierSession closing, boolean confirmed,
									String grant) {
								return right;
							}
						});
				com.digithink.zsretail.store.dto.CloseSessionRequestDTO request = new com.digithink.zsretail.store.dto.CloseSessionRequestDTO();
				request.setActualCash(cash);
				return r.service.closeSessionWithCashCount(session, request);
			} catch (RuntimeException e) {
				throw e;
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		});
	}

	private Map<String, Object> warned(Long user, Long session, double cash) {
		Map<String, Object> data = assertThrows(com.digithink.zsretail.store.exception.CashDiscrepancyException.class,
				() -> close(user, session, cash, false)).getErrorData();
		open.forEach(Request::end); // refused: rolled back, its locks given back
		return data;
	}

	private List<String> parts(Long session) {
		return run(null, r -> r.differences.of(Collections.singletonList(r.sessions.findById(session).get()), true).get(session)
				.getParts().stream().map(p -> String.join("+", p.names()) + " " + p.getDifference()).collect(Collectors.toList()));
	}

	/** 200 at the opening, Amira sells 100 and counts 298 for Sami, who sells 50. */
	private Long amiraThenSami() {
		count("MANDATORY");
		cashSold = 0;
		Long session = opened(caisse1);
		taken(take(karim, badge("B-amira", session, null), CAISSE_1));
		cashSold = 100;
		taken(take(amira, counted(badge("B-sami", session, amira), 298.0), CAISSE_1));
		cashSold = 150;
		return session;
	}

	@Test
	@DisplayName("Closing after a count: checked on the closing cashier's own part (-1 of -3), the event's amount too, the"
			+ " session's total in its text; what the session keeps is the whole")
	void closingOwnPart() {
		Long session = amiraThenSami();
		Map<String, Object> warning = warned(sami, session, 347);
		assertEquals(348.0, warning.get("expectedAmount"));
		assertEquals(1.0, (Double) warning.get("discrepancyAmount"), 1e-9);
		CashierSession closed = close(sami, session, 347, true);
		assertEquals(350.0, closed.getRealCash());
		assertEquals(347.0, closed.getPosUserClosureCash());
		assertEquals(Arrays.asList("Amira -2.0", "Sami -1.0"), parts(session));
		EventLogEntry event = log.only("SESSION_CLOSED_WITH_DIFFERENCE");
		assertEquals(-1.0, event.getAmount(), 1e-9);
		assertEquals("348,000", event.getOldValue());
		assertEquals("347,000", event.getNewValue());
		assertEquals("Session clôturée avec un écart depuis le dernier comptage : espèces attendues 348,000, comptées 347,000,"
				+ " écart -1,000 (manquant). Écart total de la session : -3,000.", event.getDetails());
	}

	@Test
	@DisplayName("Closing after a count, the closing cashier exact: no warning, no alert, the session's -2 in the text; the"
			+ " session exact but not their part: warned")
	void closingOwnPartExact() {
		Long session = amiraThenSami();
		CashierSession closed = close(sami, session, 348, false);
		assertEquals(350.0, closed.getRealCash());
		assertEquals(Arrays.asList("Amira -2.0", "Sami 0.0"), parts(session));
		assertTrue(log.all("SESSION_CLOSED_WITH_DIFFERENCE").isEmpty());
		assertEquals("Session clôturée sans écart depuis le dernier comptage : espèces attendues 348,000, comptées 348,000."
				+ " Écart total de la session : -2,000.", log.only("SESSION_CLOSED").getDetails());
		run(null, r -> r.db.createNativeQuery("UPDATE cashier_session SET status = 'TERMINATED'").executeUpdate());
		assertEquals(2.0, (Double) warned(sami, amiraThenSami(), 350).get("discrepancyAmount"), 1e-9);
	}

	@Test
	@DisplayName("Amira skips, Sami counts 346, Karim closes at 445: Amira and Sami share -4, Karim checked on -1; skipped to"
			+ " the closing: checked on the shared part, said so")
	void closingAfterASkip() {
		count("OPTIONAL");
		Long session = opened(caisse1);
		taken(take(karim, badge("B-amira", session, null), CAISSE_1));
		cashSold = 100;
		taken(take(amira, badge("B-sami", session, amira), CAISSE_1));
		cashSold = 150;
		taken(take(sami, counted(badge("B-karim", session, sami), 346.0), CAISSE_1));
		cashSold = 250;
		assertEquals(1.0, (Double) warned(karim, session, 445).get("discrepancyAmount"), 1e-9);
		taken(take(karim, badge("B-amira", session, karim), CAISSE_1));
		close(amira, session, 445, true);
		assertEquals(Arrays.asList("Amira+Sami -4.0", "Karim+Amira -1.0"), parts(session));
		assertTrue(log.only("SESSION_CLOSED_WITH_DIFFERENCE").getDetails()
				.endsWith("écart -1,000 (manquant), partagé entre Karim et Amira. Écart total de la session : -5,000."));
	}

	@Test
	@DisplayName("Closing without any count, the change of cashier on, NEVER or all skipped: checked and said on the whole"
			+ " session, word for word as before")
	void closingWithoutACount() {
		for (String choice : new String[] { "NEVER", "OPTIONAL" }) {
			log.rows.clear();
			count(choice);
			cashSold = 0;
			Long session = opened(caisse1);
			taken(take(karim, badge("B-amira", session, null), CAISSE_1));
			taken(take(amira, badge("B-sami", session, amira), CAISSE_1));
			cashSold = 150;
			Map<String, Object> warning = warned(sami, session, 347);
			assertEquals(350.0, warning.get("expectedAmount"));
			assertEquals(3.0, (Double) warning.get("discrepancyAmount"), 1e-9);
			close(sami, session, 347, true);
			assertEquals("Session clôturée avec un écart : espèces attendues 350,000, comptées 347,000, écart -3,000"
					+ " (manquant).", log.only("SESSION_CLOSED_WITH_DIFFERENCE").getDetails());
			run(null, r -> r.db.createNativeQuery("UPDATE cashier_session SET status = 'TERMINATED'").executeUpdate());
		}
	}

	private static MockHttpServletRequest atCaisse1() {
		MockHttpServletRequest http = new MockHttpServletRequest("POST", "/cashier-session/close");
		http.setRemoteAddr(CAISSE_1);
		return http;
	}

	private Map<?, ?> closingRefused(Long user) {
		Request request = new Request(user);
		try {
			set(request.service, CashierSessionService.class, "salesHeaderRepository", new JpaRepositoryFactory(request.db)
					.getRepository(com.digithink.zsretail.core.repository.SalesHeaderRepository.class));
			set(request.service, CashierSessionService.class, "tillRightsGuard",
					new com.digithink.zsretail.store.service.TillRightsGuard() {
						@Override
						public boolean closeWithDifference(UserAccount who, CashierSession session, boolean confirmed,
								String grant) {
							return false;
						}
					});
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
		Map<String, Object> body = new HashMap<>();
		body.put("actualCash", 150.0);
		ResponseEntity<?> answer = request.api.closeSession(body, atCaisse1());
		request.end();
		assertEquals(400, answer.getStatusCodeValue(), String.valueOf(answer.getBody()));
		return (Map<?, ?>) answer.getBody();
	}

	// ─── C. Who does not hold the drawer ─────────────────────────────

	private static final Object[][] TILL = { { SalesHeaderAPI.class, "processSale" },
			{ SalesHeaderAPI.class, "savePendingSale" }, { SalesHeaderAPI.class, "updatePendingSale" },
			{ SalesHeaderAPI.class, "completePendingSale" }, { SalesHeaderAPI.class, "cancelPendingSale" },
			{ ReturnHeaderAPI.class, "processReturn" }, { CashMovementAPI.class, "record" },
			{ ExchangeAPI.class, "exchange" } };

	private void guarded(Long user, String address, String code) {
		for (Object[] call : TILL) {
			assertEquals(code, run(user, r -> r.guarded((Class<?>) call[0], (String) call[1], address)), call[1] + "");
		}
	}

	@Test
	@DisplayName("A sale, a ticket on hold, a return, an exchange, a cash movement: to the holder on their machine only; the"
			+ " old cashier DRAWER_TAKEN_OVER, nobody DRAWER_WAITING, no session DRAWER_NO_SESSION; the reads are free")
	void sellingGuard() {
		guarded(amira, CAISSE_1, "DRAWER_NO_SESSION");
		Long session = opened(caisse1);
		guarded(amira, CAISSE_1, "DRAWER_WAITING");
		taken(take(karim, badge("B-amira", session, null), CAISSE_1));
		guarded(amira, CAISSE_1, null);
		guarded(amira, CAISSE_2, "OTHER_POS_MACHINE");
		taken(take(amira, badge("B-sami", session, amira), CAISSE_1));
		guarded(amira, CAISSE_1, "DRAWER_TAKEN_OVER");
		guarded(sami, CAISSE_1, null);
		assertNull(run(amira, r -> r.guarded(SalesHeaderAPI.class, "splitPreview", CAISSE_1)));
	}

	@Test
	@DisplayName("The setting off: nothing more is refused than in 3.8.0, a user without a session goes to the endpoint's own"
			+ " answer; the exchange (step 4b) from its session's machine only, like a sale")
	void guardOff() {
		off();
		guarded(amira, CAISSE_1, null);
		Long session = run(amira, r -> {
			try {
				return r.service.openSession(r.user(amira), 200.0, CAISSE_1).getId();
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		});
		assertTrue(lines(session).isEmpty());
		assertEquals("OTHER_POS_MACHINE", run(amira, r -> r.guarded(SalesHeaderAPI.class, "processSale", CAISSE_2)));
		assertEquals("OTHER_POS_MACHINE", run(amira, r -> r.guarded(ExchangeAPI.class, "exchange", CAISSE_2)));
		assertNull(run(amira, r -> r.guarded(ExchangeAPI.class, "exchange", CAISSE_1)));
		MockHttpServletRequest pc = new MockHttpServletRequest();
		pc.setRemoteAddr(CAISSE_1);
		assertEquals(400, run(sami, r -> r.api.closeSession(new HashMap<>(), pc)).getStatusCodeValue(), "as before");
		run(sami, r -> {
			r.holders.requireHolder(r.sessions.findById(session).get(), r.user(sami));
			return null;
		});
	}

	@Test
	@DisplayName("Only the holder closes: the old cashier, anybody while nobody holds it, refused 409"
			+ " before anything; who holds it passes, read from the table and not from the session loaded")
	void closing() {
		Long session = opened(caisse1);
		MockHttpServletRequest pc = new MockHttpServletRequest();
		pc.setRemoteAddr(CAISSE_1);
		refused(409, "DRAWER_WAITING", run(karim, r -> r.api.closeSession(new HashMap<>(), pc)));
		taken(take(karim, badge("B-amira", session, null), CAISSE_1));
		taken(take(amira, badge("B-sami", session, amira), CAISSE_1));
		ResponseEntity<?> old = run(amira, r -> r.api.closeSession(new HashMap<>(), pc));
		refused(409, "DRAWER_TAKEN_OVER", old);
		assertEquals("Sami", param(old, "cashier"));
		assertEquals(SessionStatus.OPENED, run(null, r -> r.sessions.findById(session).get().getStatus()));

		Request stale = new Request(sami);
		CashierSession read = stale.db.get(CashierSession.class, session);
		stale.holders.requireHolder(read, stale.user(sami));
		taken(take(sami, badge("B-amira", session, sami), CAISSE_1));
		assertEquals(sami, read.getCashier().getId(), "the session loaded still says sami");
		assertEquals("DRAWER_TAKEN_OVER", assertThrows(DrawerRuleException.class,
				() -> stale.holders.requireHolder(read, stale.user(sami))).getCode());
	}

	@Test
	@DisplayName("What the screens read: whose drawer it is, whether it is the user's, and whether it is counted")
	void screens() {
		Long session = opened(caisse1);
		MockHttpServletRequest pc = new MockHttpServletRequest();
		pc.setRemoteAddr(CAISSE_1);
		Function<Long, TillPosMachine.Opening> page = user -> run(user,
				r -> ((TillPosMachine) r.api.getCurrentPosMachine(pc).getBody()).getOpening());
		String number = page.apply(amira).getSessionNumber();
		assertEquals(new TillPosMachine.Opening(false, "Caisse 1", session, number, null, null, false, "NEVER"), page.apply(amira));
		taken(take(karim, badge("B-amira", session, null), CAISSE_1));
		assertEquals(new TillPosMachine.Opening(false, "Caisse 1", session, number, amira, "Amira", true, "NEVER"),
				page.apply(amira));
		assertFalse(page.apply(sami).isMine());
		for (String choice : Arrays.asList("OPTIONAL", "MANDATORY", "NEVER")) {
			count(choice);
			assertEquals(choice, page.apply(amira).getCount());
		}
	}

	// ─── E. The badge at the login page (step 4b) ────────────────────

	/** POST /login/badge from this address, nobody signed in. */
	private ResponseEntity<?> signIn(String badge, String address) {
		return run(null, r -> {
			MockHttpServletRequest http = new MockHttpServletRequest("POST", "/login/badge");
			http.setRemoteAddr(address);
			return r.login.signIn(Collections.singletonMap("badgeCode", badge), http);
		});
	}

	private String offered(String address) {
		return run(null, r -> {
			MockHttpServletRequest http = new MockHttpServletRequest("GET", "/login/badge");
			http.setRemoteAddr(address);
			return r.login.offered(http).toString();
		});
	}

	@Test
	@DisplayName("Login page, a cashier's badge, no session open: the fields of a login and its token, a LOGIN_OK"
			+ " naming the badge and the POS machine; a known user who cannot hold this drawer refused, not counted")
	void badgeSignIn() {
		BadgeSignedIn answer = signedIn(signIn(" B-amira ", CAISSE_2));
		assertNull(answer.getDrawer());
		PosAccessAnswer login = answer.getLogin();
		assertEquals("amira", login.getUsername());
		assertEquals("Amira", login.getFullName());
		assertTrue(login.getPermissions().contains("read:cashier-interface"));
		assertEquals("amira", JWT.decode(login.getToken()).getSubject());
		long minutes = (JWT.decode(login.getToken()).getExpiresAt().getTime() - System.currentTimeMillis()) / 60_000;
		assertTrue(minutes >= JwtTokens.DEFAULT_HOURS * 60 - 1 && minutes <= JwtTokens.DEFAULT_HOURS * 60, minutes + " min");
		EventLogEntry event = log.only("LOGIN_OK");
		assertEquals("Connexion de Amira par badge au poste « Caisse 2 ».", event.getDetails());
		assertEquals("amira", event.getUserLogin());

		for (int i = 0; i < 3; i++) {
			refused(403, "DRAWER_ROLE_NOT_CASHIER", signIn("B-nadia", CAISSE_1));
			refused(403, "DRAWER_USER_NOT_ALLOWED", signIn("B-karim", CAISSE_2));
		}
		assertEquals("{offered=true, blocked=false, seconds=0, minutes=0}", offered(CAISSE_1));
		assertEquals(6, log.all("LOGIN_REFUSED").size());
		assertEquals("Connexion par badge refusée au poste « Caisse 2 » : Karim n'est pas parmi les utilisateurs de ce"
				+ " poste.", log.all("LOGIN_REFUSED").get(1).getDetails());
	}

	private static BadgeSignedIn signedIn(ResponseEntity<?> answer) {
		assertEquals(200, answer.getStatusCodeValue(), String.valueOf(answer.getBody()));
		return (BadgeSignedIn) answer.getBody();
	}

	@Test
	@DisplayName("Login page, one scan: the session waits for a cashier, the badge takes its drawer too (one TAKE line, the"
			+ " events of a login then of a drawer taken); the answer keeps the fields of a login at its top")
	void badgeSignInTakesTheDrawer() {
		Long session = opened(caisse1);
		BadgeSignedIn answer = signedIn(signIn("B-amira", CAISSE_1));
		assertEquals(session, answer.getDrawer().getSessionId());
		assertEquals("Caisse 1", answer.getDrawer().getPosMachineName());
		assertNull(answer.getDrawer().getReleasedPosMachineName());
		assertEquals(amira, held(session));
		assertEquals(Arrays.asList("OPEN null>null by Karim", "TAKE null>Amira by Amira"), lines(session));
		assertEquals(Arrays.asList("LOGIN_OK", "DRAWER_TAKEN"), log.codes().stream()
				.filter(code -> code.startsWith("LOGIN") || code.startsWith("DRAWER")).collect(Collectors.toList()));
		Map<?, ?> json = new com.fasterxml.jackson.databind.ObjectMapper().convertValue(answer, Map.class);
		assertEquals("amira", json.get("username"));
		assertTrue(json.containsKey("token") && json.containsKey("permissions") && json.containsKey("isPosRole"));
		assertEquals("Caisse 1", ((Map<?, ?>) json.get("drawer")).get("posMachineName"));

		assertNull(signedIn(signIn("B-amira", CAISSE_1)).getDrawer(), "hers already: nothing more is written");
		assertEquals(2, lines(session).size());
	}

	@Test
	@DisplayName("Login page, one scan: a drawer held by another is never taken, the sign-in is given all the same; who held"
			+ " another POS machine's drawer gives it up, as at \"Prendre la caisse\"")
	void badgeSignInHeldOrElsewhere() {
		Long first = opened(caisse1);
		Long second = opened(caisse2);
		signedIn(signIn("B-amira", CAISSE_1));
		assertNull(signedIn(signIn("B-sami", CAISSE_1)).getDrawer());
		assertEquals(amira, held(first));
		assertEquals(2, lines(first).size());

		assertEquals("Caisse 1", signedIn(signIn("B-amira", CAISSE_2)).getDrawer().getReleasedPosMachineName());
		assertNull(held(first));
		assertEquals(amira, held(second));
		log.only("DRAWER_RELEASED");
	}

	@Test
	@DisplayName("Login page, one scan, two badges at once on one waiting drawer: the second waits, is signed in without it")
	void badgeSignInTwoAtOnce() throws Exception {
		Long session = opened(caisse1);
		Request first = new Request(amira);
		first.holders.take(first.user(amira), first.machine(caisse1), session, null, GivenCount.NONE);
		first.db.flush();
		BadgeSignedIn second = signedIn(waits(() -> signIn("B-sami", CAISSE_1), first::commit));
		assertEquals("sami", second.getLogin().getUsername());
		assertNull(second.getDrawer());
		assertEquals(amira, held(session));
	}

	@Test
	@DisplayName("Login page: five badges refused in a row block this POS machine's badge for five minutes, the right one"
			+ " included, and nothing else (the drawer is still taken there, the other POS machine signs in)")
	void badgeSignInBlocked() {
		Long session = opened(caisse1);
		refused(400, "POS_ACCESS_BADGE_REQUIRED", signIn("  ", CAISSE_1));
		refused(403, "POS_ACCESS_ACCOUNT_INACTIVE", signIn("B-parti", CAISSE_1));
		for (int i = 0; i < 3; i++) {
			refused(403, "POS_ACCESS_BADGE_UNKNOWN", signIn("SECRET-CODE", CAISSE_1));
		}
		ResponseEntity<?> fifth = signIn("SECRET-CODE", CAISSE_1);
		refused(403, "POS_ACCESS_BADGE_UNKNOWN", fifth);
		assertEquals(Boolean.TRUE, param(fifth, "blocked"));
		refused(429, "POS_ACCESS_BLOCKED", signIn("B-amira", CAISSE_1));
		assertEquals("{offered=true, blocked=true, seconds=300, minutes=5}", offered(CAISSE_1));
		assertEquals(Arrays.asList("LOGIN_REFUSED", "LOGIN_REFUSED", "LOGIN_REFUSED", "LOGIN_REFUSED",
				"LOGIN_REFUSED_REPEATED", "LOGIN_REFUSED_REPEATED"),
				log.codes().stream().filter(code -> code.startsWith("LOGIN")).collect(Collectors.toList()));
		assertTrue(log.rows.stream().noneMatch(row -> String.valueOf(row.getDetails()).contains("SECRET")),
				"never a badge's code");

		taken(take(karim, badge("B-amira", session, null), CAISSE_1));
		assertEquals(200, signIn("B-sami", CAISSE_2).getStatusCodeValue());
		now = now.plusSeconds(301);
		assertEquals(200, signIn("B-amira", CAISSE_1).getStatusCodeValue());
	}

	@Test
	@DisplayName("Login page: not offered and refused 409 with the setting off, and from a PC that is no active POS machine")
	void badgeSignInNotOffered() {
		String no = "{offered=false, blocked=false, seconds=0, minutes=0}";
		assertEquals(no, offered("10.0.0.9"));
		refused(409, "DRAWER_NO_POS_MACHINE", signIn("B-amira", "10.0.0.9"));
		run(null, r -> {
			r.machine(caisse2).setActive(false);
			return null;
		});
		refused(409, "DRAWER_NO_POS_MACHINE", signIn("B-amira", CAISSE_2));
		off();
		assertEquals(no, offered(CAISSE_1));
		refused(409, "CASHIER_CHANGE_OFF", signIn("B-amira", CAISSE_1));
		assertTrue(log.codes().stream().noneMatch(code -> code.startsWith("LOGIN")));
	}

	// ─── F. The number of a session ──────────────────────────────────

	@Test
	@DisplayName("Two sessions opened at the same instant, the setting off: one after the other, two numbers; a number"
			+ " already used is passed")
	void numbers() throws Exception {
		off();
		Request first = new Request(amira);
		CashierSession one = first.service.openSession(first.user(amira), 200.0, CAISSE_1);
		first.db.flush();
		String firstNumber = one.getSessionNumber();
		String secondNumber = waits(() -> run(sami, r -> {
			try {
				return r.service.openSession(r.user(sami), 200.0, CAISSE_2).getSessionNumber();
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		}), first::commit);
		assertNotEquals(firstNumber, secondNumber);
		assertTrue(firstNumber.endsWith("001") && secondNumber.endsWith("002"), firstNumber + " " + secondNumber);

		run(null, r -> { // the first one gone: the day's count gives 002 again
			r.db.createQuery("DELETE FROM SessionPosMachine s WHERE s.sessionId = :id").setParameter("id", one.getId())
					.executeUpdate();
			return r.db.createQuery("DELETE FROM CashierSession s WHERE s.id = :id").setParameter("id", one.getId())
					.executeUpdate();
		});
		String third = run(amira, r -> {
			try {
				return r.service.openSession(r.user(amira), 200.0, CAISSE_1).getSessionNumber();
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		});
		assertTrue(third.endsWith("003"), third);
	}

	// ─── A user switched off with an open session (3.13.0) ───────────

	private static OpenSessionOfUser.Held heldBy(Request r, Long userId) {
		GeneralSetupRepository setups = new JpaRepositoryFactory(r.db).getRepository(GeneralSetupRepository.class);
		return new HeldSessionOfUser(r.sessions, r.machines, new CashierChangeSetting(setups, new CashDrawerSetting(setups)))
				.heldBy(r.user(userId));
	}

	@Test
	@DisplayName("3.13.0, the open session of a user to switch off: its number, its opening, its POS machine; with \"passation de caisse\" another"
			+ " cashier takes the drawer of the user switched off, and may close; without it nobody else can; the database refuses to delete them")
	void switchedOffWithAnOpenSession() {
		assertNull(run(null, r -> heldBy(r, amira)));
		Long session = opened(caisse1);
		assertNull(run(null, r -> heldBy(r, amira)), "a drawer that waits is nobody's");
		taken(take(karim, badge("B-amira", session, null), CAISSE_1));
		OpenSessionOfUser.Held held = run(null, r -> heldBy(r, amira));
		CashierSession row = run(null, r -> r.sessions.findById(session).get());
		assertEquals(Arrays.asList(session, row.getSessionNumber(), row.getOpenedAt(), "Caisse 1", true, true), Arrays.asList(
				held.getSessionId(), held.getSessionNumber(), held.getOpenedAt(), held.getPosMachine(), held.isDrawerTakeable(), held.isMachineHeld()));
		assertNull(run(null, r -> heldBy(r, sami)));

		Request delete = new Request(karim);
		delete.db.delete(delete.user(amira));
		assertThrows(javax.persistence.PersistenceException.class, delete.db::flush, "a user who has a session is never deleted");
		delete.end();

		run(karim, r -> {
			r.user(amira).setActive(false);
			return null;
		});
		assertEquals(amira, held(session), "switching the user off touches nothing of the session");
		off();
		held = run(null, r -> heldBy(r, amira));
		assertEquals(Arrays.asList("Caisse 1", false, true), Arrays.asList(held.getPosMachine(), held.isDrawerTakeable(), held.isMachineHeld()));
		MockHttpServletRequest pc = new MockHttpServletRequest("POST", "/cashier-session/close");
		pc.setRemoteAddr(CAISSE_1);
		for (Long other : Arrays.asList(sami, karim)) {
			assertEquals(400, run(other, r -> r.api.closeSession(new HashMap<>(), pc)).getStatusCodeValue(), "nobody else closes it");
		}
		run(sami, r -> assertThrows(DrawerRuleException.class, () -> r.service.openSession(r.user(sami), 200.0, CAISSE_1),
				"nor opens another one on this POS machine"));
		run(null, r -> {
			setting(r.db, AppConfigAPI.CASH_DRAWER_OWNER, "CASHIER");
			return null;
		});
		held = run(null, r -> heldBy(r, amira));
		assertEquals(Arrays.asList("Caisse 1", false, false), Arrays.asList(held.getPosMachine(), held.isDrawerTakeable(), held.isMachineHeld()));

		run(null, r -> {
			setting(r.db, AppConfigAPI.CASH_DRAWER_OWNER, "POS_MACHINE");
			setting(r.db, AppConfigAPI.CASHIER_CHANGE, "WITHOUT_COUNT");
			return null;
		});
		taken(take(sami, badge("B-sami", session, amira), CAISSE_1));
		run(sami, r -> {
			r.holders.requireHolder(r.sessions.findById(session).get(), r.user(sami)); // who may close it now
			return null;
		});
		assertNull(run(null, r -> heldBy(r, amira)));
	}
}
