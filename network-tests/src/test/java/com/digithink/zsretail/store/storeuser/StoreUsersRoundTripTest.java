package com.digithink.zsretail.store.storeuser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.lang.reflect.Field;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.client.RestTemplate;

import com.digithink.zsretail.core.eventlog.service.EventLog;
import com.digithink.zsretail.core.eventlog.service.NewEvent;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatAnswerDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.link.dto.StoreUserListDTO;
import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.repository.AppRoleRepository;
import com.digithink.zsretail.core.repository.UserAccountRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.security.FactoryPasswords;
import com.digithink.zsretail.core.service.BadgeService;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.service.OpenSessionOfUser;
import com.digithink.zsretail.core.storeuser.StoreUserRules;
import com.digithink.zsretail.core.support.JpaContext;
import com.digithink.zsretail.headoffice.controller.HeadOfficeHeartbeatAPI;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.service.ChangeFilter;
import com.digithink.zsretail.headoffice.service.CopiesDownFeed;
import com.digithink.zsretail.headoffice.service.StoreService;
import com.digithink.zsretail.headoffice.storeuser.HoStoreUserAPI;
import com.digithink.zsretail.headoffice.storeuser.HoStoreUserHistory;
import com.digithink.zsretail.headoffice.storeuser.HoStoreUserLists;
import com.digithink.zsretail.headoffice.storeuser.HoStoreUsers;
import com.digithink.zsretail.headoffice.storeuser.StoreUsersState;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.dto.HeadOfficeCallResult;
import com.digithink.zsretail.store.holink.dto.PullAnswer;
import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;
import com.digithink.zsretail.store.holink.model.LinkExchange;
import com.digithink.zsretail.store.holink.repository.DownCursorRepository;
import com.digithink.zsretail.store.holink.repository.LinkExchangeRepository;
import com.digithink.zsretail.store.holink.scheduler.HeartbeatJob;
import com.digithink.zsretail.store.holink.service.CopiesDownPuller;
import com.digithink.zsretail.store.holink.service.DownRecordLog;
import com.digithink.zsretail.store.holink.service.HeadOfficeLinkStatus;
import com.digithink.zsretail.store.holink.service.LinkExchangeLog;
import com.digithink.zsretail.store.holink.service.UsersDownHandler;
import com.digithink.zsretail.core.config.ApplicationModeService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * 3.13.0 (docs/modules/store-users.md): the users and the roles from the head office's page to the stores and back. Both sides are
 * real, each on its own H2 database; only the HTTP between them is a mock that calls the head office, and the open session is said by
 * the test. After every test: no password, no hash and no badge code in a log line, an event, the exchange journal, a heartbeat, the
 * history nor an answer kept by the head office. Every badge and password here is invented.
 */
class StoreUsersRoundTripTest {

	private static final PasswordEncoder ENCODER = new BCryptPasswordEncoder(4);

	/** One store: its database, its link. */
	private final class StoreSide {
		private final String code;
		private final AnnotationConfigApplicationContext context;
		private final List<NewEvent> events = new ArrayList<>();
		private final List<LinkExchange> journal = new ArrayList<>();
		private final List<HeadOfficeHeartbeatDTO> told = new ArrayList<>();
		/** Each list received: the logins whose hash came with it. */
		private final List<Set<String>> hashes = new ArrayList<>();
		/** The logins with an open session. */
		private final Set<String> sessions = new HashSet<>();
		private boolean follows = true;
		private String version = "3.13.0";
		private boolean offline;
		private boolean broken;
		private Instant now = Instant.parse("2026-12-29T10:00:00Z");
		private UsersDownHandler handler;
		private HeartbeatJob heartbeat;
		private UserSwitchOff switchOff;

		StoreSide(String code) {
			this.code = code;
			context = STORES.computeIfAbsent(code, StoreUsersRoundTripTest::storeContext);
			empty(context);
			EventLog log = context.getBean(EventLog.class);
			org.mockito.Mockito.reset(log);
			when(log.stores(any())).thenReturn(true);
			doAnswer(call -> events.add(call.getArgument(0))).when(log).write(any());
			com.digithink.zsretail.core.model.GeneralSetup place = new com.digithink.zsretail.core.model.GeneralSetup();
			place.setCode("DEFAULT_LOCATION");
			place.setConfigType(com.digithink.zsretail.core.model.enumeration.ConfigType.STRING);
			place.setValeur(code);
			context.getBean(com.digithink.zsretail.core.repository.GeneralSetupRepository.class).save(place);
			role("ADMIN", "Administrateur", false, "read:admin-users", "write:admin-users");
			role("RESPONSIBLE", "Responsable", false, "read:home", "read:admin-users");
			role("POS_USER", "Caissier", true, "read:cashier-interface");
			own("admin", "Admin", "ADMIN", "Admin-Own-1", null);
			start();
		}

		private void role(String name, String label, boolean pos, String... rights) {
			AppRole role = new AppRole(name, label, pos);
			role.setPermissions(new HashSet<>(Arrays.asList(rights)));
			context.getBean(AppRoleRepository.class).save(role);
		}

		/** A user the store made itself. */
		UserAccount own(String login, String name, String role, String password, String badge) {
			UserAccount user = new UserAccount();
			user.setUsername(login);
			user.setFullName(name);
			user.setPassword(ENCODER.encode(password));
			user.setBadgeCode(badge);
			user.setAppRole(context.getBean(AppRoleRepository.class).findByName(role).get());
			return users().save(user);
		}

		/** The link after a start: nothing remembered but the database. */
		void start() {
			OpenSessionOfUser held = user -> sessions.contains(user.getUsername())
					? new OpenSessionOfUser.Held(1L, "SES-1", LocalDateTime.now(), "Caisse 1", false, false) : null;
			UserListWriter writer = new UserListWriter(users(), context.getBean(AppRoleRepository.class), held) {
				@Override
				public Done apply(StoreUserListDTO list, boolean confirmed) {
					hashes.add(list.getUsers().stream().filter(user -> user.getPasswordHash() != null)
							.map(StoreUserListDTO.User::getLogin).collect(Collectors.toCollection(TreeSet::new)));
					list.getUsers().stream().map(StoreUserListDTO.User::getPasswordHash).filter(java.util.Objects::nonNull)
							.forEach(secrets::add);
					Done done = super.apply(list, confirmed);
					if (broken) { // a message of the database that names a badge
						throw new org.springframework.dao.DataIntegrityViolationException("duplicate key BADGE-SECRET-1");
					}
					return done;
				}
			};
			put(writer, "apiKey", "k"); // the store's key: the head office keeps its SHA-256, the secret of the badges' marks
			StoreUserEvents says = context.getBean(StoreUserEvents.class);
			switchOff = new UserSwitchOff(users(), held, says, () -> now);
			handler = new UsersDownHandler(writer, switchOff, says, context.getBean(DownRecordLog.class),
					context.getBean(PlatformTransactionManager.class));
			LinkExchangeRepository rows = mock(LinkExchangeRepository.class);
			doAnswer(call -> {
				journal.add(call.getArgument(0));
				return call.getArgument(0);
			}).when(rows).save(any());
			LinkExchangeLog exchanges = new LinkExchangeLog(rows, TransactionOperations.withoutTransaction(), 30);
			HeadOfficeClient client = client();
			CopiesDownPuller puller = new CopiesDownPuller(client, Collections.singletonList(handler),
					context.getBean(DownCursorRepository.class), exchanges,
					new TransactionTemplate(context.getBean(PlatformTransactionManager.class)));
			heartbeat = new HeartbeatJob(client, new HeadOfficeLinkStatus(), exchanges, 180);
			provide(heartbeat, "users", handler, UsersDownHandler.class);
			provide(heartbeat, "copiesDown", puller, CopiesDownPuller.class);
		}

		private HeadOfficeClient client() {
			ApplicationModeService mode = new ApplicationModeService();
			org.springframework.mock.env.MockEnvironment file = new org.springframework.mock.env.MockEnvironment()
					.withProperty("node.type", "STORE").withProperty("headoffice.url", "http://ho/api")
					.withProperty("headoffice.api-key", "k");
			if (follows) {
				file.withProperty("ownership.users", "HEAD_OFFICE");
			}
			put(mode, "environment", file);
			org.springframework.test.util.ReflectionTestUtils.invokeMethod(mode, "initOwnership");
			RestTemplate rest = new RestTemplate();
			MockRestServiceServer.bindTo(rest).build().expect(ExpectedCount.manyTimes(), requestTo("http://ho/api/ho/heartbeat"))
					.andRespond(request -> {
						if (offline) {
							throw new java.net.ConnectException("connection refused");
						}
						String sent = ((MockClientHttpRequest) request).getBodyAsString();
						said.add(sent);
						HeadOfficeHeartbeatDTO body = JSON.readValue(sent, HeadOfficeHeartbeatDTO.class);
						told.add(body);
						String answer = JSON.writeValueAsString(heartbeatApi().heartbeat(store(code), body));
						said.add(answer);
						return withSuccess(answer, MediaType.APPLICATION_JSON).createResponse(request);
					});
			HeadOfficeClient real = spy(new HeadOfficeClient(rest, context.getBean(GeneralSetupService.class), "http://ho/api", "k",
					version, mode));
			provide(real, "users", follows ? handler : null, UsersDownHandler.class);
			doAnswer(call -> offline ? PullAnswer.failed(HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "connection refused"))
					: PullAnswer.delivered(office.getBean(CopiesDownFeed.class).pull(store(code), "users", call.getArgument(1),
							call.getArgument(2)))).when(real).pull(eq(DataDomain.USERS), any(), anyInt());
			return real;
		}

		/** Heartbeats until the store does not ask for another at once. */
		void beat() {
			int count = 0;
			com.digithink.zsretail.store.holink.dto.LinkJobRun result;
			do {
				assertTrue(++count < 7, "endless");
				result = heartbeat.run();
				assertEquals("SUCCESS", result.getResult().name(), result.getMessage());
			} while (result.isRunAgainSoon());
		}

		UserAccountRepository users() {
			return context.getBean(UserAccountRepository.class);
		}

		UserAccount user(String login) {
			return users().findByUsername(login).get();
		}

		boolean has(String login) {
			return users().findByUsername(login).isPresent();
		}

		/** "login role active", by login. */
		List<String> people() {
			return users().findAll().stream().map(user -> user.getUsername() + " " + user.getAppRole().getName() + " " + user.getActive())
					.sorted().collect(Collectors.toList());
		}

		boolean opens(String login, String password) {
			return ENCODER.matches(password, user(login).getPassword());
		}

		/** At the login page: another password first. */
		void chooses(String login, String own) {
			UserAccount user = user(login);
			assertEquals(Boolean.TRUE, user.getPasswordToChoose());
			user.setPassword(ENCODER.encode(own));
			user.setPasswordToChoose(null);
			users().save(user);
		}

		Set<String> rights(String role) {
			Set<String> rights = new TreeSet<>();
			new TransactionTemplate(context.getBean(PlatformTransactionManager.class)).executeWithoutResult(
					status -> rights.addAll(context.getBean(AppRoleRepository.class).findByName(role).get().getPermissions()));
			return rights;
		}

		/** What the head office's page says of this store. */
		StoreUsersState shown() {
			return ((List<?>) api().stores().getBody()).stream().map(StoreUsersState.class::cast).filter(one -> one.getCode().equals(code))
					.findFirst().get();
		}

		String state() {
			return shown().getState() + " " + handler.state().get("state");
		}

		String lastEvent() {
			return events.isEmpty() ? null : events.get(events.size() - 1).getDetails();
		}
	}

	private static final ObjectMapper JSON = new ObjectMapper();
	/** The databases stay open from a test to the next one, emptied: opening one takes seconds. */
	private static final Map<String, AnnotationConfigApplicationContext> STORES = new HashMap<>();
	private static AnnotationConfigApplicationContext office;
	private static final CurrentUserProvider users = mock(CurrentUserProvider.class);
	private final List<StoreSide> opened = new ArrayList<>();
	/** user.enabled=true at the head office. */
	private boolean enabled = true;
	/** What must be said nowhere, and everything that was said. */
	private final Set<String> secrets = new LinkedHashSet<>(Arrays.asList("BADGE-SECRET-1"));
	private final List<String> said = new ArrayList<>();
	private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
	private Level level;

	private static AnnotationConfigApplicationContext storeContext(String code) {
		Map<String, Object> file = new HashMap<>();
		file.put("node.type", "STORE");
		file.put("headoffice.url", "http://ho/api");
		file.put("headoffice.api-key", "k");
		file.put("ownership.users", "HEAD_OFFICE");
		return JpaContext.start("users_" + code, "store", file, CurrentUserProvider.class, mock(EventLog.class),
				GeneralSetupService.class, com.digithink.zsretail.core.service.TaxStampRule.class, DownRecordLog.class,
				StoreUserEvents.class);
	}

	private static void empty(AnnotationConfigApplicationContext context) {
		JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
		List<String> statements = new ArrayList<>(Collections.singletonList("SET REFERENTIAL_INTEGRITY FALSE"));
		jdbc.queryForList("select table_name from information_schema.tables where table_schema = 'PUBLIC'", String.class)
				.forEach(table -> statements.add("TRUNCATE TABLE " + table + " RESTART IDENTITY"));
		statements.add("SET REFERENTIAL_INTEGRITY TRUE");
		jdbc.batchUpdate(statements.toArray(new String[0]));
	}

	@BeforeEach
	void setUp() {
		org.mockito.Mockito.reset(users);
		when(users.getCurrentUserName()).thenReturn("zen");
		when(users.currentUserHasPermission(anyString())).thenReturn(true);
		if (office == null) {
			Map<String, Object> file = new HashMap<>();
			file.put("node.type", "HEAD_OFFICE");
			file.put("user.enabled", "true");
			office = JpaContext.start("users_office", "headoffice", file, users, CopiesDownFeed.class, HoStoreUserLists.class,
					HoStoreUsers.class, HoStoreUserHistory.class, HoStoreUserAPI.class, BadgeService.class,
					new FactoryPasswords(false, ENCODER), ENCODER);
		}
		empty(office);
		office.getBean(HoStoreUsers.class).seedRoles();
		Logger root = (Logger) LoggerFactory.getLogger("com.digithink.zsretail");
		level = root.getLevel();
		root.setLevel(Level.DEBUG);
		logs.start();
		root.addAppender(logs);
	}

	@AfterEach
	void nothingSecretIsSaid() {
		Logger root = (Logger) LoggerFactory.getLogger("com.digithink.zsretail");
		root.detachAppender(logs);
		root.setLevel(level);
		logs.list.forEach(line -> {
			said.add(line.getFormattedMessage());
			for (ch.qos.logback.classic.spi.IThrowableProxy why = line.getThrowableProxy(); why != null; why = why.getCause()) {
				said.add(String.valueOf(why.getMessage()));
			}
		});
		for (StoreSide store : opened) {
			store.events.forEach(event -> said.add(org.springframework.test.util.ReflectionTestUtils.getField(event, "details")
					+ " " + event));
			store.journal.forEach(row -> said.add(row.getJob() + " " + row.getError()));
			said.add(String.valueOf(store.handler.state()));
			store.context.getBean(JdbcTemplate.class).queryForList("select payload, reason from hol_down_record")
					.forEach(row -> said.add(String.valueOf(row)));
		}
		JdbcTemplate jdbc = office.getBean(JdbcTemplate.class);
		jdbc.queryForList("select report from ho_user_report", String.class).forEach(said::add);
		jdbc.queryForList("select changes from ho_user_change", String.class).forEach(row -> said.add(String.valueOf(row)));
		jdbc.queryForList("select password_hash from ho_user", String.class).forEach(secrets::add);
		assertFalse(logs.list.isEmpty(), "the log was read");
		for (String text : said) {
			for (String secret : secrets) {
				assertFalse(text.contains(secret), "said: " + text);
			}
		}
	}

	@AfterAll
	static void close() {
		STORES.values().forEach(AnnotationConfigApplicationContext::close);
		STORES.clear();
		office.close();
		office = null;
	}

	private StoreSide open(String code) {
		store(code);
		StoreSide one = new StoreSide(code);
		opened.add(one);
		return one;
	}

	private HoStoreUserAPI api() {
		return office.getBean(HoStoreUserAPI.class);
	}

	private HeadOfficeHeartbeatAPI heartbeatApi() {
		StoreService stores = new StoreService() { // as in the application: a transaction around the contact, none around the heartbeat
			@Override
			public void recordContact(Long id, HeadOfficeHeartbeatDTO heartbeat, LocalDateTime when) {
				new TransactionTemplate(office.getBean(PlatformTransactionManager.class))
						.executeWithoutResult(status -> super.recordContact(id, heartbeat, when));
			}
		};
		put(stores, "storeRepository", office.getBean(StoreRepository.class));
		HeadOfficeHeartbeatAPI api = new HeadOfficeHeartbeatAPI(stores);
		put(api, "copiesDownFeed", office.getBean(CopiesDownFeed.class));
		if (enabled) {
			put(api, "users", office.getBean(HoStoreUserLists.class));
		}
		return api;
	}

	/** Not ReflectionTestUtils: it prints the bean, which a proxy cannot do on JDK 21. */
	private static void put(Object target, String name, Object value) {
		Field field = ReflectionUtils.findField(target.getClass(), name);
		ReflectionUtils.makeAccessible(field);
		ReflectionUtils.setField(field, target, value);
	}

	private static <T> void provide(Object target, String name, T bean, Class<T> type) {
		put(target, name, new StaticListableBeanFactory(bean == null ? Collections.emptyMap() : Collections.singletonMap("one", bean))
				.getBeanProvider(type));
	}

	private Store store(String code) {
		StoreRepository stores = office.getBean(StoreRepository.class);
		return stores.findByCodeIgnoreCase(code).orElseGet(() -> {
			Store store = new Store();
			store.setCode(code);
			store.setName("Store " + code);
			store.setApiKeyHash(StoreUserRules.markSecret("k")); // as StoreService keeps it for the key "k"
			return stores.save(store);
		});
	}

	private long role(String name) {
		return ((List<?>) api().roles().getBody()).stream().map(Map.class::cast).filter(one -> name.equals(one.get("name")))
				.map(one -> ((Number) one.get("id")).longValue()).findFirst().get();
	}

	/** No store named: every store. */
	private HoStoreUsers.Form form(String login, String name, String role, String... stores) {
		HoStoreUsers.Form form = new HoStoreUsers.Form();
		form.login = login;
		form.name = name;
		form.roleId = role(role);
		form.allStores = stores.length == 0;
		form.storeIds = Arrays.stream(stores).map(one -> store(one).getId()).collect(Collectors.toList());
		return form;
	}

	/** On the head office's page, with this first password; their id. */
	private long create(HoStoreUsers.Form form, String password, boolean mustChoose) {
		secrets.add(password);
		if (form.badgeCode != null) {
			secrets.add(form.badgeCode);
		}
		form.password = password;
		form.mustChoose = mustChoose;
		return ((Number) ok(api().create(form)).get("id")).longValue();
	}

	private long create(String login, String name, String role, String... stores) {
		return create(form(login, name, role, stores), "Premier-" + login, true);
	}

	private static HoStoreUsers.Form badge(HoStoreUsers.Form form, String code) {
		form.badgeCode = code;
		return form;
	}

	private void active(long id, boolean active) {
		HoStoreUserAPI.ActiveForm form = new HoStoreUserAPI.ActiveForm();
		form.active = active;
		ok(api().active(id, form));
	}

	/** "Tout de suite". */
	private void offAtOnce(long id) {
		HoStoreUserAPI.ActiveForm form = new HoStoreUserAPI.ActiveForm();
		form.active = false;
		form.now = true;
		ok(api().active(id, form));
	}

	private static long count(StoreSide store, String code) {
		return store.events.stream().filter(event -> code.equals(event.getCode().name())).count();
	}

	private static Map<?, ?> params(ResponseEntity<?> answer) {
		return (Map<?, ?>) ((Map<?, ?>) answer.getBody()).get("params");
	}

	private void newPassword(long id, String password, boolean mustChoose) {
		secrets.add(password);
		HoStoreUsers.Form form = new HoStoreUsers.Form();
		form.password = password;
		form.mustChoose = mustChoose;
		ok(api().password(id, form));
	}

	private HoStoreUsers.RoleForm roleForm(String name, String label, boolean pos, String... rights) {
		HoStoreUsers.RoleForm form = new HoStoreUsers.RoleForm();
		form.name = name;
		form.label = label;
		form.posRole = pos;
		form.rights = new HashSet<>(Arrays.asList(rights));
		form.confirmed = true; // the question of a role that loses rights: rolesThatLoseRights
		return form;
	}

	private void validate() {
		assertEquals(Boolean.TRUE, ok(api().validate()).get("validated"));
	}

	private static Map<?, ?> ok(ResponseEntity<?> answer) {
		assertEquals(200, answer.getStatusCodeValue(), String.valueOf(answer.getBody()));
		return (Map<?, ?>) answer.getBody();
	}

	private static String refusal(ResponseEntity<?> answer) {
		return answer.getStatusCodeValue() + " " + ((Map<?, ?>) answer.getBody()).get("code");
	}

	private static String logins(List<StoreUsersState.Person> people) {
		return people.stream().map(StoreUsersState.Person::getLogin).collect(Collectors.joining(","));
	}

	private static String conflicts(StoreSide store) {
		return store.shown().getConflicts().stream().map(one -> one.getLogin() + " " + one.getReason() + " "
				+ (one.getHolder() != null ? one.getHolder() : one.getStoreName())).collect(Collectors.joining(", "));
	}

	@Test
	@DisplayName("Nothing changes before the validation, which shows what it will do; then every user is in their stores with the first"
			+ " password; the store's own user stays active, to settle; nothing more is asked nor sent after it")
	void validation() {
		StoreSide one = open("S1");
		StoreSide two = open("S2");
		one.own("sami", "Sami Trabelsi", "POS_USER", "Sami-Own-1", null);
		create("amel", "Amel Ben Ali", "POS_USER");
		create("bilel", "Bilel", "RESPONSIBLE", "S2");
		for (StoreSide store : opened) {
			store.beat();
			assertEquals("NOT_VALIDATED HEAD_OFFICE_NOT_READY", store.state());
			assertTrue(store.hashes.isEmpty(), "nothing asked");
		}
		assertEquals(Arrays.asList("admin ADMIN true", "sami POS_USER true"), one.people());
		StoreUsersState preview = one.shown();
		assertEquals("amel | | | sami", logins(preview.getExpected().getCreated()) + " | "
				+ logins(preview.getExpected().getTakenOver()) + "| " + logins(preview.getExpected().getSwitchedOff()) + "| "
				+ logins(preview.getToSettle()));
		assertEquals("amel,bilel", logins(two.shown().getExpected().getCreated()));

		validate();
		assertEquals("WAITING", String.valueOf(one.shown().getState()));
		opened.forEach(StoreSide::beat);
		assertEquals(Arrays.asList("admin ADMIN true", "amel POS_USER true", "sami POS_USER true"), one.people());
		assertEquals(Arrays.asList("admin ADMIN true", "amel POS_USER true", "bilel RESPONSIBLE true"), two.people());
		assertTrue(one.opens("amel", "Premier-amel"));
		assertEquals(Boolean.TRUE, one.user("amel").getPasswordToChoose());
		assertEquals(Collections.singletonList(new TreeSet<>(Arrays.asList("amel"))), one.hashes, "Bilel's is not sent to S1");
		assertEquals(Collections.singletonList(new TreeSet<>(Arrays.asList("amel", "bilel"))), two.hashes);
		assertEquals("sami", logins(one.shown().getToSettle()));
		assertTrue(one.opens("sami", "Sami-Own-1"));
		assertTrue(one.lastEvent().contains("amel (Amel Ben Ali) : créé, rôle Caissier, mot de passe donné, à changer"), one.lastEvent());
		for (StoreSide store : opened) {
			assertEquals("RECEIVED RECEIVED", store.state());
			int events = store.events.size();
			store.beat();
			assertEquals(1, store.hashes.size(), "nothing new: nothing asked");
			assertEquals(events, store.events.size());
			assertNull(store.told.get(store.told.size() - 1).getUsers(), "nothing new: nothing told");
			store.start(); // a restart
			store.beat();
			assertEquals(new TreeSet<>(), store.hashes.get(store.hashes.size() - 1), "asked again after a start, no password with it");
			assertEquals(events, store.events.size());
			assertEquals("RECEIVED RECEIVED", store.state());
		}
	}

	@Test
	@DisplayName("Password: the one chosen stays in its store; a name, a role, a badge or another store never sends the first one again;"
			+ " \"a new first password\" does, everywhere, even with an open session")
	void password() {
		StoreSide one = open("S1");
		StoreSide two = open("S2");
		long amel = create("amel", "Amel", "POS_USER", "S1");
		long shared = create(form("caisse", "Caisse", "POS_USER"), "Partage-77", false);
		validate();
		opened.forEach(StoreSide::beat);
		assertNotEquals(Boolean.TRUE, one.user("caisse").getPasswordToChoose(), "the shared account keeps the one given");
		assertTrue(one.opens("caisse", "Partage-77"));
		one.chooses("amel", "Amel-Own-9");
		one.beat();

		secrets.add("BADGE-AMEL-01");
		ok(api().update(amel, badge(form("amel", "Amel Trabelsi", "RESPONSIBLE", "S1", "S2"), "BADGE-AMEL-01")));
		opened.forEach(StoreSide::beat);
		UserAccount there = one.user("amel");
		assertEquals("Amel Trabelsi RESPONSIBLE BADGE-AMEL-01", there.getFullName() + " " + there.getAppRole().getName() + " "
				+ there.getBadgeCode());
		assertTrue(one.opens("amel", "Amel-Own-9"), "theirs, kept");
		assertNull(there.getPasswordToChoose());
		assertEquals(new TreeSet<>(), one.hashes.get(one.hashes.size() - 1));
		assertTrue(two.opens("amel", "Premier-amel"), "a store new to them: the first one, not the one chosen in S1");
		assertEquals(Boolean.TRUE, two.user("amel").getPasswordToChoose());

		one.sessions.add("amel");
		newPassword(amel, "Nouveau-55", true);
		opened.forEach(StoreSide::beat);
		for (StoreSide store : opened) {
			assertTrue(store.opens("amel", "Nouveau-55"));
			assertEquals(Boolean.TRUE, store.user("amel").getPasswordToChoose());
			assertEquals(new TreeSet<>(Arrays.asList("amel")), store.hashes.get(store.hashes.size() - 1), "only theirs");
			assertEquals("RECEIVED RECEIVED", store.state());
		}
		one.chooses("amel", "Amel-Own-10");
		newPassword(shared, "Partage-78", false);
		opened.forEach(StoreSide::beat);
		assertTrue(one.opens("amel", "Amel-Own-10"), "another user's new password changes nobody else");
		assertTrue(one.opens("caisse", "Partage-78"));
	}

	@Test
	@DisplayName("Same login: the same name is the same person, with their id, password and badge; another name is not applied and shown,"
			+ " retried once the store's own changes; admin is never touched")
	void sameLogin() {
		StoreSide one = open("S1");
		secrets.add("BADGE-AMEL-OWN");
		long amel = one.own("Amel", "amel  BEN ALI", "ADMIN", "Amel-Own-1", "BADGE-AMEL-OWN").getId();
		one.own("sami", "Sami", "POS_USER", "Sami-Own-1", null);
		create("amel", "Amel Ben Ali", "POS_USER");
		create("sami", "Samir", "POS_USER");
		one.beat();
		StoreUsersState preview = one.shown();
		StoreUsersState.Person taken = preview.getExpected().getTakenOver().get(0);
		assertEquals("amel POS_USER ADMIN", taken.getLogin() + " " + taken.getRole() + " " + taken.getStoreRole(),
				"an administrator of the store would lose their role: shown before");
		assertEquals("sami OTHER_NAME Sami", conflicts(one));

		validate();
		one.beat();
		UserAccount now = one.users().findById(amel).get();
		assertEquals("amel Amel Ben Ali POS_USER BADGE-AMEL-OWN", now.getUsername() + " " + now.getFullName() + " "
				+ now.getAppRole().getName() + " " + now.getBadgeCode());
		assertTrue(one.opens("amel", "Amel-Own-1"), "their password stays, none was sent");
		assertNull(now.getPasswordToChoose());
		assertTrue(one.hashes.stream().allMatch(Set::isEmpty));
		assertEquals("Sami null", one.user("sami").getFullName() + " " + one.user("sami").getHeadOfficeKey());
		assertEquals("sami OTHER_NAME Sami", conflicts(one));
		assertEquals("RECEIVED RECEIVED", one.state());
		assertEquals("Admin ADMIN null", one.user("admin").getFullName() + " " + one.user("admin").getAppRole().getName() + " "
				+ one.user("admin").getHeadOfficeKey());

		UserAccount sami = one.user("sami"); // settled in the store: it was him, badly written
		sami.setFullName("Samir");
		one.users().save(sami);
		one.beat();
		assertNotEquals(null, one.user("sami").getHeadOfficeKey());
		assertEquals("", conflicts(one));

		for (String login : new String[] { "admin", " ADMIN " }) {
			HoStoreUsers.Form form = form(login, "Zein", "POS_USER");
			form.password = "Premier-1";
			assertEquals("409 STORE_USER_LOGIN_RESERVED", refusal(api().create(form)));
		}
	}

	@Test
	@DisplayName("Switched off at the head office or taken out of a store: inactive there, never deleted; with an open session, once it"
			+ " is closed, the head office answering or not; meanwhile no other session; back again, the same user")
	void switchedOff() {
		StoreSide one = open("S1");
		StoreSide two = open("S2");
		long amel = create("amel", "Amel", "POS_USER");
		long bilel = create("bilel", "Bilel", "POS_USER");
		create("chiheb", "Chiheb", "POS_USER"); // somebody stays: a list that switches off every user of a store is held (heldList)
		validate();
		opened.forEach(StoreSide::beat);
		long there = one.user("amel").getId();
		one.sessions.add("amel");
		one.chooses("amel", "Amel-Own-1");

		ok(api().update(amel, form("amel", "Amel", "POS_USER", "S2")));
		active(bilel, false);
		opened.forEach(StoreSide::beat);
		List<String> then = Arrays.asList("admin ADMIN true", "amel POS_USER true", "bilel POS_USER false", "chiheb POS_USER true");
		assertEquals(then, one.people());
		assertEquals(then, two.people());
		assertEquals("amel", logins(one.shown().getClosing()));
		assertFalse(one.switchOff.refuses(one.user("amel")), "they finish their session");

		one.offline = true;
		one.sessions.clear();
		assertTrue(one.switchOff.refuses(one.user("amel")), "closed: no other one");
		one.heartbeat.run();
		assertEquals(Boolean.TRUE, one.user("amel").getActive(), "a few seconds more, for the closing's ticket");
		one.now = one.now.plusSeconds(11);
		one.heartbeat.run();
		assertEquals("false null", one.user("amel").getActive() + " " + one.user("amel").getSwitchOffWaiting());
		assertTrue(one.lastEvent().contains("le headoffice l'avait demandé"), one.lastEvent());
		one.offline = false;
		one.beat();
		assertEquals("", logins(one.shown().getClosing()));

		ok(api().update(amel, form("amel", "Amel", "POS_USER")));
		active(bilel, true);
		one.beat();
		assertEquals(there, one.user("amel").getId().longValue());
		assertEquals(Arrays.asList("admin ADMIN true", "amel POS_USER true", "bilel POS_USER true", "chiheb POS_USER true"),
				one.people());
		assertTrue(one.opens("amel", "Amel-Own-1"));

		one.sessions.add("bilel"); // switched off then on again during the session: nothing happens
		active(bilel, false);
		one.beat();
		assertEquals(Boolean.TRUE, one.user("bilel").getSwitchOffWaiting());
		active(bilel, true);
		one.beat();
		assertNull(one.user("bilel").getSwitchOffWaiting());
	}

	@Test
	@DisplayName("A badge somebody else has in the store: refused for that user only, retried once it is free; two users of the head office"
			+ " exchange theirs; a badge decided in the store is kept until the head office gives another one")
	void badges() {
		StoreSide one = open("S1");
		one.own("sami", "Sami", "POS_USER", "Sami-Own-1", "badge-test-01");
		secrets.add("badge-test-01");
		long amel = create(badge(form("amel", "Amel", "POS_USER"), "BADGE-TEST-01"), "Premier-1", true);
		long bilel = create(badge(form("bilel", "Bilel", "POS_USER"), "BADGE-TEST-02"), "Premier-2", true);
		assertEquals("400 BADGE_CODE_TAKEN", refusal(api().update(bilel, badge(form("bilel", "Bilel", "POS_USER"), "badge-test-01"))));
		validate();
		one.beat();
		assertEquals("null BADGE-TEST-02", one.user("amel").getBadgeCode() + " " + one.user("bilel").getBadgeCode());
		assertEquals("amel BADGE_TAKEN sami", conflicts(one));
		assertEquals("RECEIVED RECEIVED", one.state());

		UserAccount sami = one.user("sami");
		sami.setBadgeCode(null);
		one.users().save(sami);
		one.beat();
		assertEquals("BADGE-TEST-01", one.user("amel").getBadgeCode());
		assertEquals("", conflicts(one));

		ok(api().update(amel, badge(form("amel", "Amel", "POS_USER"), "")));
		ok(api().update(bilel, badge(form("bilel", "Bilel", "POS_USER"), "BADGE-TEST-01")));
		ok(api().update(amel, badge(form("amel", "Amel", "POS_USER"), "BADGE-TEST-02")));
		one.beat();
		assertEquals("BADGE-TEST-02 BADGE-TEST-01", one.user("amel").getBadgeCode() + " " + one.user("bilel").getBadgeCode());
		assertEquals("RECEIVED RECEIVED", one.state());
	}

	@Test
	@DisplayName("3.13.1: a short badge, with accents, with spaces: given at the head office, in the store as it is; Arabic letters and 51"
			+ " characters refused")
	void printedBadges() {
		StoreSide one = open("S1");
		String[] codes = { "~7", "\u00E9\u00E0&\u00E9'(-\u00E8_\u00E7", "Amira B\u00E9ji 12" };
		String[] logins = { "amel", "bilel", "chiraz" };
		for (int i = 0; i < codes.length; i++) {
			create(badge(form(logins[i], logins[i], "POS_USER"), "\u00A0" + codes[i] + " "), "Premier-" + i, true);
		}
		HoStoreUsers.Form refused = badge(form("dora", "Dora", "POS_USER"), "\u0634\u0627\u0631\u0629");
		refused.password = "Premier-9";
		assertEquals("400 BADGE_CODE_FORMAT", refusal(api().create(refused)));
		refused.badgeCode = new String(new char[51]).replace('\0', 'A');
		assertEquals("400 BADGE_CODE_FORMAT", refusal(api().create(refused)));
		validate();
		one.beat();
		for (int i = 0; i < codes.length; i++) {
			assertEquals(codes[i], one.user(logins[i]).getBadgeCode());
		}
		assertEquals("", conflicts(one));
	}

	@Test
	@DisplayName("Roles: the rights of the head office replace the store's in every store; ADMIN is never sent; a new role arrives; one"
			+ " deleted at the head office stays, the store's own; a right the store does not know is left out and shown")
	void roles() {
		StoreSide one = open("S1");
		create("amel", "Amel", "POS_USER");
		one.beat();
		Map<String, StoreUsersState.RoleChange> expected = one.shown().getExpected().getRoles().stream()
				.collect(Collectors.toMap(StoreUsersState.RoleChange::getName, change -> change));
		assertEquals(new TreeSet<>(Arrays.asList("POS_USER", "RESPONSIBLE")), new TreeSet<>(expected.keySet()));
		validate();
		ok(api().createRole(roleForm("STOCK", "Magasinier", false, "read:home", "read:admin-users")));
		one.beat();
		assertEquals(new TreeSet<>(Arrays.asList("read:home", "read:admin-users")), one.rights("STOCK"));
		ok(api().updateRole(role("POS_USER"), roleForm("RENAMED", "Vendeur", true, "read:cashier-interface", "read:home")));
		one.beat();
		assertEquals(new TreeSet<>(Arrays.asList("read:cashier-interface", "read:home")), one.rights("POS_USER"));
		assertEquals("Vendeur", one.context.getBean(AppRoleRepository.class).findByName("POS_USER").get().getLabel());
		assertEquals(new TreeSet<>(Arrays.asList("read:admin-users", "write:admin-users")), one.rights("ADMIN"), "never touched");
		assertTrue(one.told.stream().map(HeadOfficeHeartbeatDTO::getUsers).filter(java.util.Objects::nonNull)
				.flatMap(told -> told.getRoles().stream()).noneMatch(row -> "ADMIN".equals(row.getName())), "nor told");

		assertEquals("409 STORE_ROLE_RESERVED", refusal(api().createRole(roleForm("admin", "Admin", false))));
		assertEquals("409 STORE_ROLE_TAKEN", refusal(api().createRole(roleForm("stock", "Autre", false))));
		assertEquals("400 STORE_ROLE_RIGHTS", refusal(api().createRole(roleForm("X", "X", false, "read:unknown"))));
		assertEquals("409 STORE_ROLE_USED", refusal(api().deleteRole(roleUsed("STOCK"))));
		assertEquals("409 STORE_ROLE_KEPT", refusal(api().deleteRole(role("RESPONSIBLE"))));

		// a newer head office: a right of its own in the table
		office.getBean(JdbcTemplate.class).update("insert into ho_role_right (role_id, right_key) values (?, 'read:of-the-future')",
				role("STOCK"));
		ok(api().updateRole(role("RESPONSIBLE"), roleForm(null, "Responsable", false, "read:home")));
		one.beat();
		assertEquals(Collections.singletonList("read:of-the-future"), one.shown().getUnknownRights());
		assertFalse(one.rights("STOCK").contains("read:of-the-future"));
		assertEquals("RECEIVED RECEIVED", one.state());

		long nobody = ((Number) ok(api().createRole(roleForm("TEMP", "Temporaire", false, "read:home"))).get("id")).longValue();
		one.beat();
		ok(api().deleteRole(nobody));
		one.beat();
		assertNull(one.context.getBean(AppRoleRepository.class).findByName("TEMP").get().getHeadOfficeKey());
	}

	@Test
	@DisplayName("Review, finding 1: switched off \"tout de suite\": inactive in the store when the list arrives, their open session stays"
			+ " open and the journal names it; switched off at the closing first, then at once: the same; the history says which")
	void switchedOffAtOnce() {
		StoreSide one = open("S1");
		long amel = create("amel", "Amel", "POS_USER");
		long bilel = create("bilel", "Bilel", "POS_USER");
		create("chiheb", "Chiheb", "POS_USER");
		validate();
		one.beat();
		one.sessions.add("amel");
		one.sessions.add("bilel");

		offAtOnce(amel);
		active(bilel, false);
		one.beat();
		assertEquals(Arrays.asList("admin ADMIN true", "amel POS_USER false", "bilel POS_USER true", "chiheb POS_USER true"),
				one.people());
		assertNull(one.user("amel").getSwitchOffWaiting());
		assertEquals(Boolean.TRUE, one.user("bilel").getSwitchOffWaiting(), "at the closing, as before");
		assertTrue(one.events.stream().anyMatch(event -> "USER_DISABLED".equals(event.getCode().name())
				&& event.getDetails().contains("tout de suite par le headoffice") && event.getDetails().contains("SES-1")),
				"the session that stays open is named: " + one.lastEvent());
		assertEquals("bilel", logins(one.shown().getClosing()));
		assertEquals("RECEIVED RECEIVED", one.state());

		offAtOnce(bilel); // already switched off, their session still open: at once after all
		one.beat();
		assertEquals("false null", one.user("bilel").getActive() + " " + one.user("bilel").getSwitchOffWaiting());
		assertEquals("", logins(one.shown().getClosing()));
		offAtOnce(bilel); // twice: nothing more
		List<String> history = ((List<?>) ok(api().history(0, 50)).get("rows")).stream().map(Map.class::cast)
				.filter(row -> "SWITCHED_OFF".equals(String.valueOf(row.get("action")))).map(row -> row.get("code") + " " + row.get("changes"))
				.collect(Collectors.toList());
		Collections.reverse(history);
		assertEquals(Arrays.asList("amel [{field=when, new=NOW}]", "bilel [{field=when, new=AT_CLOSING}]",
				"bilel [{field=when, new=NOW}]"), history);
		Map<?, ?> row = ((List<?>) api().list().getBody()).stream().map(Map.class::cast).filter(user -> "amel".equals(user.get("login")))
				.findFirst().get();
		assertEquals("false true", row.get("active") + " " + row.get("offNow"));

		active(amel, true); // back: the same user, and "at once" is forgotten
		one.beat();
		assertEquals(Boolean.TRUE, one.user("amel").getActive());
		active(amel, false);
		one.beat();
		assertEquals("true true", one.user("amel").getActive() + " " + one.user("amel").getSwitchOffWaiting(),
				"switched off again without \"at once\": at the closing of their session");
	}

	@Test
	@DisplayName("Review, finding 4: a list that switches off every user of the head office a store has is held there, nothing applied,"
			+ " and shown \"Liste retenue\" at the head office; a later list that keeps one releases it; the store's administrator"
			+ " confirms it, a restart between the two included")
	void heldList() {
		StoreSide one = open("S1");
		StoreSide two = open("S2");
		long amel = create("amel", "Amel", "POS_USER");
		long bilel = create("bilel", "Bilel", "POS_USER");
		validate();
		opened.forEach(StoreSide::beat);
		List<String> both = Arrays.asList("admin ADMIN true", "amel POS_USER true", "bilel POS_USER true");

		ok(api().update(amel, form("amel", "Amel", "POS_USER", "S2"))); // the wrong stores ticked: nobody left for S1
		ok(api().update(bilel, form("bilel", "Bilel", "POS_USER", "S2")));
		one.beat();
		assertEquals(both, one.people());
		assertEquals("HELD HELD", one.state());
		assertEquals("HELD {count=2}", one.shown().getReason() + " " + one.shown().getDetails());
		assertEquals("amel,bilel", logins(one.shown().getExpected().getSwitchedOff()));
		assertEquals("{count=2}", String.valueOf(one.handler.state().get("details")));
		assertTrue(one.lastEvent().contains("Liste du headoffice retenue") && one.lastEvent().contains("les 2 utilisateurs actifs"),
				one.lastEvent());
		one.beat();
		one.start(); // a restart: still held, said once
		one.beat();
		assertEquals(both, one.people());
		assertEquals("HELD HELD", one.state());
		assertEquals(1, count(one, "USERS_HELD"));
		assertEquals("RECEIVED RECEIVED", two.state(), "the other store has its own list");

		ok(api().update(amel, form("amel", "Amel", "POS_USER"))); // corrected: a normal list releases it
		one.beat();
		assertEquals(Arrays.asList("admin ADMIN true", "amel POS_USER true", "bilel POS_USER false"), one.people());
		assertEquals("RECEIVED RECEIVED", one.state());
		assertNull(one.shown().getReason());
		assertFalse(one.handler.confirmHeld("admin"), "nothing is held any more");

		active(amel, false); // S2 has the two of them: both switched off, meant this time
		active(bilel, false);
		two.beat();
		assertEquals(both, two.people());
		assertEquals("HELD HELD", two.state());
		one.beat();
		assertEquals("RECEIVED RECEIVED", one.state(), "S1 had one active user of the head office left: applied as usual");
		assertEquals(Boolean.FALSE, one.user("amel").getActive());

		assertTrue(two.handler.confirmHeld("admin"));
		assertNotEquals("HELD", String.valueOf(two.handler.state().get("state")));
		two.start(); // the confirmation is kept with the tracking row
		two.beat();
		assertEquals(Arrays.asList("admin ADMIN true", "amel POS_USER false", "bilel POS_USER false"), two.people());
		assertEquals("RECEIVED RECEIVED", two.state());
		assertEquals(2, count(two, "USERS_HELD"), "held, then confirmed by the administrator");
		assertFalse(two.handler.confirmHeld("admin"));
	}

	@Test
	@DisplayName("Review, finding 2: an inactive account of the store taken over is active again with the head office's first password,"
			+ " to be changed, and without its old badge; shown \"réactivé\" before the validation")
	void inactiveAccountTakenOver() {
		StoreSide one = open("S1");
		secrets.add("BADGE-OLD-01");
		secrets.add("Ancien-Pass-1");
		UserAccount old = one.own("amel", "Amel", "POS_USER", "Ancien-Pass-1", "BADGE-OLD-01");
		old.setActive(false);
		long id = one.users().save(old).getId();
		create("amel", "Amel", "POS_USER");
		one.beat();
		StoreUsersState.Person shown = one.shown().getExpected().getTakenOver().get(0);
		assertEquals("amel true", shown.getLogin() + " " + shown.getReactivated());

		validate();
		one.beat();
		UserAccount now = one.user("amel");
		assertEquals(id + " true null true", now.getId() + " " + now.getActive() + " " + now.getBadgeCode() + " "
				+ now.getPasswordToChoose());
		assertTrue(one.opens("amel", "Premier-amel"), "the head office's first password");
		assertFalse(one.opens("amel", "Ancien-Pass-1"), "never the one the inactive account had");
		assertTrue(one.hashes.stream().anyMatch(sent -> sent.contains("amel")), "sent as for a new account");
		assertTrue(one.lastEvent().contains("amel (Amel) : repris, réactivé, mot de passe donné, à changer à la première connexion,"
				+ " ancien badge retiré"), one.lastEvent());
		assertEquals("RECEIVED RECEIVED", one.state());
		one.beat();
		assertTrue(one.opens("amel", "Premier-amel"), "once");
	}

	@Test
	@DisplayName("Review, finding 10: a head office restored from a backup does not give an old first password again; the one it gives"
			+ " after is applied; a user whose active column is empty is inactive on both sides")
	void restoredHeadOffice() {
		StoreSide one = open("S1");
		long amel = create("amel", "Amel", "POS_USER");
		long bilel = create("bilel", "Bilel", "POS_USER");
		validate();
		one.beat();
		newPassword(amel, "Nouveau-55", true);
		one.beat();
		one.chooses("amel", "Amel-Own-1");
		JdbcTemplate jdbc = office.getBean(JdbcTemplate.class);
		long given = jdbc.queryForObject("select password_number from ho_user where id = ?", Long.class, amel);
		assertEquals(Long.valueOf(given), one.user("amel").getHeadOfficePassword());
		assertTrue(given > 1_700_000_000_000L, "the number of a first password is its time: " + given);

		// the backup of before "Nouveau-55": the first password of then, and its number
		jdbc.update("update ho_user set password_hash = ?, password_number = ? where id = ?", ENCODER.encode("Premier-amel"),
				given - 86_400_000L, amel);
		one.beat();
		assertTrue(one.opens("amel", "Amel-Own-1"), "the old first password is not given again");
		assertEquals(new TreeSet<>(), one.hashes.get(one.hashes.size() - 1), "nor sent");
		assertEquals("RECEIVED RECEIVED", one.state());

		newPassword(amel, "Apres-Retour-1", true);
		one.beat();
		assertTrue(one.opens("amel", "Apres-Retour-1"), "a new one given after the restore is later than the store's: applied");
		assertEquals(Boolean.TRUE, one.user("amel").getPasswordToChoose());

		jdbc.update("update ho_user set active = null where id = ?", bilel); // by hand: empty is inactive, as at a store's sign-in
		Map<?, ?> row = ((List<?>) api().list().getBody()).stream().map(Map.class::cast).filter(user -> "bilel".equals(user.get("login")))
				.findFirst().get();
		assertEquals(Boolean.FALSE, row.get("active"));
		ok(api().update(amel, form("amel", "Amel Ben Ali", "POS_USER"))); // any change: the lists are told again
		one.beat();
		assertEquals(Boolean.FALSE, one.user("bilel").getActive(), "shown inactive, and not sent");
		one.context.getBean(JdbcTemplate.class).update("update user_account set active = null where username = 'amel'");
		assertTrue(one.handler.report() == null || one.handler.report().getRows().stream()
				.noneMatch(told -> "amel".equals(told.getLogin()) && told.isActive()), "the store tells them inactive: they cannot sign in");
	}

	@Test
	@DisplayName("Review, finding 3: a role without any right is refused; once the list is validated, a role that loses rights asks first,"
			+ " naming the rights, the users and the stores, and the right to the till apart; adding rights asks nothing")
	void rolesThatLoseRights() {
		StoreSide one = open("S1");
		create("amel", "Amel", "POS_USER");
		create("bilel", "Bilel", "POS_USER");
		active(create("chiheb", "Chiheb", "POS_USER"), false);
		long cashier = role("POS_USER");
		assertEquals("400 STORE_ROLE_EMPTY", refusal(api().createRole(roleForm("VIDE", "Vide", false))));
		assertEquals("400 STORE_ROLE_EMPTY", refusal(api().updateRole(cashier, roleForm(null, "Caissier", true))));

		HoStoreUsers.RoleForm less = roleForm(null, "Caissier", true, "read:cashier-interface", "read:home", "till:make-return");
		less.confirmed = null;
		ok(api().updateRole(cashier, less)); // before the validation nothing left the head office: no question
		validate();
		one.beat();
		assertEquals(new TreeSet<>(Arrays.asList("read:cashier-interface", "read:home", "till:make-return")), one.rights("POS_USER"));

		HoStoreUsers.RoleForm noTill = roleForm(null, "Caissier", true, "read:home", "read:admin-users");
		noTill.confirmed = null;
		ResponseEntity<?> asked = api().updateRole(cashier, noTill);
		assertEquals("409 STORE_ROLE_LOSES_RIGHTS", refusal(asked));
		assertEquals("[read:cashier-interface, till:make-return] 2 1 true", params(asked).get("rights") + " " + params(asked).get("users")
				+ " " + params(asked).get("stores") + " " + params(asked).get("till"));
		one.beat();
		assertTrue(one.rights("POS_USER").contains("read:cashier-interface"), "nothing changed without the confirmation");

		HoStoreUsers.RoleForm noDiscount = roleForm(null, "Caissier", true, "read:cashier-interface", "read:home");
		noDiscount.confirmed = null;
		asked = api().updateRole(cashier, noDiscount);
		assertEquals("409 STORE_ROLE_LOSES_RIGHTS [till:make-return] false", refusal(asked) + " " + params(asked).get("rights") + " "
				+ params(asked).get("till"));
		noDiscount.confirmed = true;
		ok(api().updateRole(cashier, noDiscount));
		one.beat();
		assertEquals(new TreeSet<>(Arrays.asList("read:cashier-interface", "read:home")), one.rights("POS_USER"));

		HoStoreUsers.RoleForm more = roleForm(null, "Caissier", true, "read:cashier-interface", "read:home", "till:make-return");
		more.confirmed = null;
		ok(api().updateRole(cashier, more));
	}

	@Test
	@DisplayName("Review, findings 5, 7 and 10: the code of a badge only in the detail of one user, for who may change them; the first"
			+ " password by the rule of a store; an error of the page in the log without its text nor its stack trace")
	void badgeCodePasswordRuleAndErrorLog() {
		secrets.add("BADGE-TEST-07");
		long amel = create(badge(form("amelie", "Amélie", "POS_USER"), "BADGE-TEST-07"), "Premier-1", true);
		String list = String.valueOf(api().list().getBody());
		assertTrue(list.contains("hasBadge=true") && !list.contains("BADGE-TEST-07") && !list.contains("badgeCode"), list);
		assertEquals("BADGE-TEST-07", ok(api().get(amel)).get("badgeCode"));
		String changed = String.valueOf(ok(api().update(amel, form("amelie", "Amélie B.", "POS_USER"))));
		assertFalse(changed.contains("BADGE-TEST-07"), changed);
		assertEquals("BADGE-TEST-07", office.getBean(JdbcTemplate.class).queryForObject("select badge_code from ho_user where id = ?",
				String.class, amel), "a form without the badge leaves it as it is");
		when(users.currentUserHasPermission(anyString())).thenAnswer(call -> "read:admin-headoffice-store-users".equals(call.getArgument(0)));
		Map<?, ?> read = ok(api().get(amel));
		assertEquals("true false", read.get("hasBadge") + " " + read.containsKey("badgeCode"));
		when(users.currentUserHasPermission(anyString())).thenReturn(true);

		HoStoreUsers.Form form = form("bilel", "Bilel", "POS_USER");
		form.password = "abc";
		assertEquals("400 PASSWORD_SHORT", refusal(api().create(form)));
		form.login = "bilel-ben-ali";
		form.password = "Bilel-Ben-Ali";
		assertEquals("400 PASSWORD_IS_LOGIN", refusal(api().create(form)));
		form.password = "abc";
		assertEquals("400 PASSWORD_SHORT", refusal(api().password(amel, form)));
		form.password = "AMELIE";
		assertEquals("400 PASSWORD_IS_LOGIN", refusal(api().password(amel, form)));

		when(users.getCurrentUserName()).thenThrow(new IllegalStateException("could not insert the row BADGE-SECRET-1"));
		form.password = "Premier-2";
		ResponseEntity<?> failed = api().create(form);
		assertEquals("500 {error=Internal error}", failed.getStatusCodeValue() + " " + failed.getBody());
		ILoggingEvent line = logs.list.stream().filter(one -> one.getLevel() == Level.ERROR).reduce((first, second) -> second).get();
		assertNull(line.getThrowableProxy(), "no stack trace: its message may quote a row");
		assertTrue(line.getFormattedMessage().contains("IllegalStateException at "), line.getFormattedMessage());
	}

	private long roleUsed(String role) {
		create("magasin", "Magasin", role);
		return role(role);
	}

	@Test
	@DisplayName("The store without the line: nothing told, nothing changed; the head office without its line: the store is told and keeps"
			+ " its users; offline: the same users, the list comes later")
	void switches() {
		StoreSide one = open("S1");
		create("amel", "Amel", "POS_USER");
		validate();
		one.follows = false;
		one.start();
		HeadOfficeCallResult answer = one.client().heartbeat();
		assertEquals("ONLINE null", answer.getState() + " " + answer.getUsers());
		assertNull(one.told.get(one.told.size() - 1).getUsers());
		assertEquals("NOT_FOLLOWING", String.valueOf(one.shown().getState()));

		one.follows = true;
		one.start();
		enabled = false;
		one.beat();
		assertEquals("HEAD_OFFICE_OFF", String.valueOf(one.handler.state().get("state")));
		assertEquals(Collections.singletonList("admin ADMIN true"), one.people());

		enabled = true;
		one.offline = true;
		one.heartbeat.run();
		assertEquals(Collections.singletonList("admin ADMIN true"), one.people());
		one.offline = false;
		one.beat();
		assertTrue(one.has("amel"));
		one.version = "3.12.0";
		one.start();
		one.client().heartbeat();
		assertEquals("TOO_OLD", String.valueOf(one.shown().getState()));
	}

	@Test
	@DisplayName("The store cannot write: nothing of the list is kept, the error is shown without its text, and the next heartbeat applies"
			+ " it; a list the store cannot read is refused whole, once")
	void errors() throws Exception {
		StoreSide one = open("S1");
		create("amel", "Amel", "POS_USER");
		validate();
		one.broken = true;
		for (int i = 0; i < 3; i++) {
			one.heartbeat.run();
		}
		assertEquals(Collections.singletonList("admin ADMIN true"), one.people());
		assertEquals("ERROR ERROR", one.state());
		assertTrue(String.valueOf(one.shown().getDetails()).contains("DataIntegrityViolationException"), one.shown().getDetails() + "");
		one.broken = false;
		one.beat();
		assertTrue(one.has("amel"));
		assertEquals("RECEIVED RECEIVED", one.state());

		JsonNode unreadable = JSON.readTree("{\"version\":\"v9\",\"roles\":[],\"users\":[{\"key\":\"k\",\"login\":\"x\",\"name\":\"X\","
				+ "\"role\":\"NONE\",\"badge\":\"BADGE-SECRET-1\"}]}");
		int events = one.events.size();
		one.handler.apply(Collections.singletonList(unreadable), Collections.emptyList());
		one.handler.apply(Collections.singletonList(unreadable), Collections.emptyList());
		assertFalse(one.has("x"));
		assertEquals(events + 1, one.events.size());
		assertEquals("USERS_REFUSED", one.events.get(events).getCode().name());
	}

	/** "action code" of the changes of a kind (USER, ROLE) with a text, the last first. */
	private String historyOf(String kind, String text) {
		ChangeFilter filter = new ChangeFilter();
		filter.setKind(kind);
		filter.setText(text);
		Map<?, ?> page = ok(api().history(0, 50, filter));
		assertEquals(Arrays.asList("System", "zen"), page.get("people"), "of the whole history: the two first roles are the start's");
		return ((List<?>) page.get("rows")).stream().map(Map.class::cast).map(row -> row.get("action") + " " + row.get("code"))
				.collect(Collectors.joining(", "));
	}

	@Test
	@DisplayName("The page: its refusals, its rights; the login locked and no deletion after the validation; the history without a secret")
	void page() {
		assertEquals("409 STORE_USER_LIST_EMPTY", refusal(api().validate()));
		HoStoreUsers.Form form = form("amel", "Amel", "POS_USER");
		assertEquals("400 STORE_USER_PASSWORD_REQUIRED", refusal(api().create(form)));
		form.password = "cashier";
		assertEquals("400 PASSWORD_FACTORY", refusal(api().create(form)));
		assertEquals("400 STORE_USER_LETTERS", refusal(api().create(form("أمل", "Amel", "POS_USER"))));
		assertEquals("400 STORE_USER_LOGIN_INVALID", refusal(api().create(form("a mel", "Amel", "POS_USER"))));
		long amel = create("amel", "Amel", "POS_USER");
		form.password = "Premier-1";
		form.login = "AMEL";
		assertEquals("409 STORE_USER_LOGIN_TAKEN", refusal(api().create(form)));
		ok(api().update(amel, form("amel2", "Amel", "POS_USER")));
		long gone = create("zied", "Zied", "POS_USER");
		ok(api().delete(gone));
		validate();
		assertEquals("409 STORE_USER_LOGIN_LOCKED", refusal(api().update(amel, form("amel", "Amel", "POS_USER"))));
		assertEquals("409 STORE_USER_DELETE_LOCKED", refusal(api().delete(amel)));
		newPassword(amel, "Nouveau-1", false);
		assertFalse(String.valueOf(api().list().getBody()).contains("$2a$"), "a hash is never answered");

		List<String> history = ((List<?>) ok(api().history(0, 50)).get("rows")).stream().map(Map.class::cast)
				.map(row -> row.get("action") + " " + row.get("code")).collect(Collectors.toList());
		Collections.reverse(history);
		assertEquals(Arrays.asList("ROLE_CREATED RESPONSIBLE", "ROLE_CREATED POS_USER", "CREATED amel", "CHANGED amel2", "CREATED zied",
				"DELETED zied", "VALIDATED null", "PASSWORD_GIVEN amel2"), history);
		// The filters, by the server: the users or the roles (the validation is neither), a part of the login or of the role's name
		assertEquals("PASSWORD_GIVEN amel2, DELETED zied, CREATED zied, CHANGED amel2, CREATED amel", historyOf("USER", null));
		assertEquals("ROLE_CREATED POS_USER, ROLE_CREATED RESPONSIBLE", historyOf("ROLE", null));
		assertEquals("DELETED zied, CREATED zied", historyOf("USER", "ZIED"));
		assertEquals("ROLE_CREATED POS_USER", historyOf(null, "pos_user"));
		assertEquals("", historyOf("ROLE", "zied"));
		assertEquals("", historyOf("OTHER", null));

		when(users.currentUserHasPermission(anyString())).thenAnswer(call -> "read:admin-headoffice-store-users".equals(call.getArgument(0)));
		assertEquals(200, api().list().getStatusCodeValue());
		assertEquals("403 STORE_USER_FORBIDDEN", refusal(api().create(form)));
		assertEquals("403 STORE_USER_FORBIDDEN", refusal(api().validate()));
		when(users.currentUserHasPermission(anyString())).thenReturn(false);
		assertEquals("403 STORE_USER_FORBIDDEN", refusal(api().list()));
		assertEquals("403 STORE_USER_FORBIDDEN", refusal(api().roles()));
	}
}
