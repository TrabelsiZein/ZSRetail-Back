package com.digithink.zsretail.store.cashcount;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import javax.persistence.Entity;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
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
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.digithink.zsretail.core.controller.AppConfigAPI;
import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.UserAccountRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.support.InMemoryEventLog;
import com.digithink.zsretail.store.cashcount.model.CashCountDetail;
import com.digithink.zsretail.store.cashcount.model.CashCountStep;
import com.digithink.zsretail.store.cashcount.repository.CashCountDetailRepository;
import com.digithink.zsretail.store.cashcount.repository.CashDenominationRepository;
import com.digithink.zsretail.store.cashcount.service.CashCountDetails;
import com.digithink.zsretail.store.cashcount.service.CashDenominations;
import com.digithink.zsretail.store.cashierchange.controller.DrawerAPI;
import com.digithink.zsretail.store.cashierchange.dto.DrawerTakeRequest;
import com.digithink.zsretail.store.cashierchange.model.CashierChange;
import com.digithink.zsretail.store.cashierchange.model.CashierChangeType;
import com.digithink.zsretail.store.cashierchange.model.CountState;
import com.digithink.zsretail.store.cashierchange.model.DrawerCount;
import com.digithink.zsretail.store.cashierchange.repository.CashierChangeRepository;
import com.digithink.zsretail.store.cashierchange.service.CashierChangeSetting;
import com.digithink.zsretail.store.cashierchange.service.DrawerCounts;
import com.digithink.zsretail.store.cashierchange.service.DrawerEvents;
import com.digithink.zsretail.store.cashierchange.service.DrawerHolders;
import com.digithink.zsretail.store.cashierchange.service.DrawerLock;
import com.digithink.zsretail.store.cashierchange.service.DrawerTaking;
import com.digithink.zsretail.store.cashierchange.service.HolderDifferences;
import com.digithink.zsretail.store.posmachine.model.PosMachine;
import com.digithink.zsretail.store.posmachine.model.SessionPosMachine;
import com.digithink.zsretail.store.posmachine.repository.PosMachineRepository;
import com.digithink.zsretail.store.posmachine.repository.SessionPosMachineRepository;
import com.digithink.zsretail.store.posmachine.service.CashDrawerSetting;
import com.digithink.zsretail.store.posmachine.service.SessionPosMachineService;
import com.digithink.zsretail.store.repository.PaymentChangeLogRepository;
import com.digithink.zsretail.store.repository.SessionCashCountRepository;
import com.digithink.zsretail.store.service.CashierSessionService;

/**
 * 3.11.0, step B3 (docs/modules/cash-count.md): the notes and coins of the count at a change of cashier, through the real
 * POST /cashier-session/drawer/take and /leave and services over H2, each request committed, a refused one too: it must
 * have written nothing. The rules of the passation themselves are DrawerTakingTest's, whose services have no detail at all.
 */
class CashCountChangeTest {

	private static final String CAISSE_1 = "10.0.0.1";
	private static final BCryptPasswordEncoder ENCODER = new BCryptPasswordEncoder(4);
	private static SessionFactory factory;

	private final InMemoryEventLog log = new InMemoryEventLog();
	private Long amira;
	private Long sami;
	private Long till;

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
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:cashcountchange;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
	}

	@AfterAll
	static void closeFactory() {
		factory.close();
	}

	/** Amira holds the drawer of "Caisse 1", opened with 200; the count is mandatory, by notes and coins. */
	@BeforeEach
	void store() {
		try (Session db = factory.openSession()) {
			db.beginTransaction();
			for (String table : new String[] { "cash_count_detail", "cash_denomination", "cashier_change",
					"cashier_session_pos_machine", "cashier_session", "pos_machine", "app_role_permission", "user_account", "app_role",
					"general_setup" }) {
				db.createNativeQuery("DELETE FROM " + table).executeUpdate();
			}
			AppRole role = new AppRole();
			role.setName("POS_USER");
			role.setLabel("Caissier");
			role.setPermissions(new HashSet<>(Collections.singletonList("read:cashier-interface")));
			db.persist(role);
			UserAccount first = user(db, "amira", role);
			amira = first.getId();
			sami = user(db, "sami", role).getId();
			PosMachine machine = new PosMachine();
			machine.setName("Caisse 1");
			machine.setIpAddress(CAISSE_1);
			machine.setActive(true);
			machine.setUsersRestricted(false);
			db.persist(machine);
			CashierSession session = new CashierSession();
			session.setSessionNumber("S1");
			session.setCashier(first);
			session.setOpenedAt(LocalDateTime.now().minusHours(2));
			session.setOpeningCash(200.0);
			session.setStatus(SessionStatus.OPENED);
			db.persist(session);
			till = session.getId();
			SessionPosMachine link = new SessionPosMachine();
			link.setSession(session);
			link.setPosMachine(machine);
			db.persist(link);
			db.persist(CashierChange.take(session, first, first, LocalDateTime.now().minusHours(1), null));
			db.getTransaction().commit();
		}
		setting(AppConfigAPI.CASH_DRAWER_OWNER, "POS_MACHINE");
		setting(AppConfigAPI.CASHIER_CHANGE, "WITHOUT_COUNT");
		setting(AppConfigAPI.CASHIER_CHANGE_COUNT, "MANDATORY");
		setting(AppConfigAPI.CASH_COUNT_INPUT, "NOTES_AND_COINS");
		try (Session db = factory.openSession()) {
			db.beginTransaction();
			JpaRepositoryFactory jpa = new JpaRepositoryFactory(db);
			new CashDenominations(jpa.getRepository(CashDenominationRepository.class),
					jpa.getRepository(GeneralSetupRepository.class)).fillWhenEmpty();
			db.getTransaction().commit();
		}
	}

	private static UserAccount user(Session db, String name, AppRole role) {
		UserAccount user = new UserAccount();
		user.setUsername(name);
		user.setPassword(ENCODER.encode(name + "-pw"));
		user.setFullName(name);
		user.setActive(true);
		user.setBadgeCode("B-" + name);
		user.setAppRole(role);
		db.persist(user);
		return user;
	}

	private static void setting(String code, String value) {
		try (Session db = factory.openSession()) {
			db.beginTransaction();
			GeneralSetup row = db.createQuery("FROM GeneralSetup WHERE code = :code", GeneralSetup.class)
					.setParameter("code", code).uniqueResultOptional().orElseGet(GeneralSetup::new);
			row.setCode(code);
			row.setValeur(value);
			row.setReadOnly(false);
			db.saveOrUpdate(row);
			db.getTransaction().commit();
		}
	}

	private static void set(Object target, Class<?> owner, String name, Object value) throws Exception {
		Field field = owner.getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}

	private interface Call {
		ResponseEntity<?> on(DrawerAPI api);
	}

	/** One request of the application, with this user's token, always committed. */
	private ResponseEntity<?> request(Long userId, Call call) throws Exception {
		try (Session db = factory.openSession()) {
			db.beginTransaction();
			JpaRepositoryFactory jpa = new JpaRepositoryFactory(db);
			CashierSessionRepository sessions = jpa.getRepository(CashierSessionRepository.class);
			CashierChangeRepository changes = jpa.getRepository(CashierChangeRepository.class);
			GeneralSetupRepository setups = jpa.getRepository(GeneralSetupRepository.class);
			CashDrawerSetting drawer = new CashDrawerSetting(setups);
			CashierChangeSetting setting = new CashierChangeSetting(setups, drawer);
			SessionPosMachineService machines = new SessionPosMachineService(jpa.getRepository(PosMachineRepository.class),
					jpa.getRepository(SessionPosMachineRepository.class), sessions, drawer);
			DrawerEvents events = new DrawerEvents(log.eventLog());
			CashierSessionService expected = new CashierSessionService() {
				@Override
				public Double getExpectedCash(Long sessionId) {
					return 200.0;
				}
			};
			DrawerHolders holders = new DrawerHolders(sessions, changes, machines, setting, new DrawerLock(setups), events,
					new DrawerCounts(setting, changes, expected, new HolderDifferences(changes,
							jpa.getRepository(PaymentChangeLogRepository.class),
							jpa.getRepository(SessionCashCountRepository.class))));
			set(holders, DrawerHolders.class, "em", db);
			set(holders, DrawerHolders.class, "cashCountDetails",
					new CashCountDetails(jpa.getRepository(CashCountDetailRepository.class),
							new CashDenominations(jpa.getRepository(CashDenominationRepository.class), setups)));
			Constructor<DrawerTaking> taking = DrawerTaking.class.getConstructor(SessionPosMachineService.class,
					DrawerHolders.class, DrawerEvents.class, UserAccountRepository.class, PasswordEncoder.class,
					com.digithink.zsretail.core.security.JwtTokens.class);
			ResponseEntity<?> answer = call.on(new DrawerAPI(taking.newInstance(machines, holders, events,
					jpa.getRepository(UserAccountRepository.class), ENCODER, com.digithink.zsretail.core.support.Tokens.of()), holders, new CurrentUserProvider() {
						@Override
						public UserAccount getCurrentUser() {
							return db.get(UserAccount.class, userId);
						}
					}));
			db.getTransaction().commit(); // a refusal too: it wrote nothing by itself, not thanks to a roll-back
			return answer;
		}
	}

	private ResponseEntity<?> take(Long screen, DrawerTakeRequest body) throws Exception {
		MockHttpServletRequest http = new MockHttpServletRequest("POST", "/cashier-session/drawer/take");
		http.setRemoteAddr(CAISSE_1);
		return request(screen, api -> api.take(body, http));
	}

	private ResponseEntity<?> leave(Long user, Object counted, Object detail) throws Exception {
		Map<String, Object> body = new HashMap<>();
		body.put("sessionId", till);
		body.put("cartLines", 0);
		body.put("countedCash", counted);
		if (detail != null) {
			body.put("cashCountDetail", detail);
		}
		return request(user, api -> api.leave(body));
	}

	private DrawerTakeRequest badge(String code, Long holder, Double counted, Object detail) {
		DrawerTakeRequest request = new DrawerTakeRequest();
		request.setMode("BADGE");
		request.setBadgeCode(code);
		request.setSessionId(till);
		request.setHolderId(holder);
		request.setCountedCash(counted);
		request.setCashCountDetail(detail);
		return request;
	}

	private static Map<String, Object> line(String type, Object value, Object quantity) {
		Map<String, Object> line = new LinkedHashMap<>();
		line.put("type", type);
		line.put("value", value);
		line.put("quantity", quantity);
		return line;
	}

	/** 198.300: 3 x 50, 2 x 20, 1 x 5 (note), 3 x 1, 3 x 0.100. */
	private static List<Object> detail198300() {
		return Arrays.asList(line("NOTE", 50, 3), line("NOTE", 20, 2), line("NOTE", 5, 1), line("COIN", 1, 3),
				line("COIN", 0.1, 3), line("COIN", 2, 0));
	}

	private static final List<String> KEPT_198300 = Arrays.asList("NOTE 50.000 x3", "NOTE 20.000 x2", "NOTE 5.000 x1",
			"COIN 1.000 x3", "COIN 0.100 x3");

	/** The session's changes: type, state, counted, by > for. */
	private List<String> changes() {
		try (Session db = factory.openSession()) {
			return new JpaRepositoryFactory(db).getRepository(CashierChangeRepository.class)
					.findBySessionIdOrderByChangedAtAscIdAsc(till).stream()
					.map(c -> c.getType() + " " + c.getCountState() + (c.getCountState() != CountState.COUNTED ? ""
							: " " + c.getCountedCash() + " " + c.getCountedBy().getUsername() + ">" + c.getCountedFor().getUsername()))
					.collect(Collectors.toList());
		}
	}

	/** The notes and coins of the last change, every line of them being a CHANGE of this session and this change. */
	private List<String> detailOfLastChange() {
		try (Session db = factory.openSession()) {
			JpaRepositoryFactory jpa = new JpaRepositoryFactory(db);
			List<CashierChange> all = jpa.getRepository(CashierChangeRepository.class)
					.findBySessionIdOrderByChangedAtAscIdAsc(till);
			Long last = all.get(all.size() - 1).getId();
			List<CashCountDetail> details = jpa.getRepository(CashCountDetailRepository.class)
					.findBySessionIdOrderByIdAsc(till);
			assertTrue(details.stream().allMatch(d -> d.getStep() == CashCountStep.CHANGE && d.getCashierChange() != null));
			return details.stream().filter(d -> last.equals(d.getCashierChange().getId()))
					.map(d -> d.getType() + " " + d.getFaceValue() + " x" + d.getQuantity()).collect(Collectors.toList());
		}
	}

	private long details() {
		try (Session db = factory.openSession()) {
			return db.createQuery("SELECT COUNT(d) FROM CashCountDetail d", Long.class).uniqueResult();
		}
	}

	private Long holder() {
		try (Session db = factory.openSession()) {
			UserAccount holder = db.get(CashierSession.class, till).getCashier();
			return holder == null ? null : holder.getId();
		}
	}

	private static void refused(int status, String code, ResponseEntity<?> answer) {
		assertEquals(status, answer.getStatusCodeValue(), String.valueOf(answer.getBody()));
		assertEquals(code, ((Map<?, ?>) answer.getBody()).get("code"));
	}

	private static void done(ResponseEntity<?> answer) {
		assertTrue(answer.getStatusCode().is2xxSuccessful(), String.valueOf(answer.getBody()));
	}

	@Test
	@DisplayName("The holder's count at \"Changer de caissier\" and at \"Quitter la caisse\": its notes and coins kept with its"
			+ " own change, the change and the events as without them")
	void byTheHolder() throws Exception {
		done(take(amira, badge("B-sami", amira, 198.3, detail198300())));
		assertEquals(KEPT_198300, detailOfLastChange());
		done(leave(sami, 198.5, Arrays.asList(line("NOTE", "50", 3), line("NOTE", 20, "2"), line("COIN", 5, 1),
				line("COIN", 1, 3), line("COIN", 0.5, 1))));
		assertEquals(Arrays.asList("NOTE 50.000 x3", "NOTE 20.000 x2", "COIN 5.000 x1", "COIN 1.000 x3", "COIN 0.500 x1"),
				detailOfLastChange());
		assertEquals(10, details());
		assertEquals(Arrays.asList("TAKE null", "CHANGE COUNTED 198.3 amira>amira", "LEAVE COUNTED 198.5 sami>sami"),
				changes());
		assertEquals(-1.7, log.all("DRAWER_COUNTED_WITH_DIFFERENCE").get(0).getAmount(), 1e-9);
		assertEquals(0.2, log.all("DRAWER_COUNTED_WITH_DIFFERENCE").get(1).getAmount(), 1e-9);
	}

	@Test
	@DisplayName("The next cashier's count, the holder absent: asked first (409), then sent again with its notes and coins, kept"
			+ " with the change, the difference on the one before")
	void byTheNextHolderAbsent() throws Exception {
		DrawerTakeRequest body = badge("B-sami", amira, null, null);
		body.setHolderAbsent(true);
		refused(409, "DRAWER_COUNT_DUE", take(amira, body));
		body.setCountedCash(198.3);
		body.setCashCountDetail(detail198300());
		done(take(amira, body));
		assertEquals(Arrays.asList("TAKE null", "CHANGE COUNTED 198.3 sami>amira"), changes());
		assertEquals(KEPT_198300, detailOfLastChange());
	}

	@Test
	@DisplayName("The next cashier's count of a drawer released uncounted (also the count due at the login page's badge): kept"
			+ " with the take")
	void byTheNextAfterARelease() throws Exception {
		try (Session db = factory.openSession()) {
			db.beginTransaction();
			CashierSession session = db.get(CashierSession.class, till);
			db.persist(CashierChange.leave(session, session.getCashier(), session.getCashier(), LocalDateTime.now(),
					DrawerCount.missing()));
			session.setCashier(null);
			db.getTransaction().commit();
		}
		done(take(sami, badge("B-sami", null, 198.3, detail198300())));
		assertEquals(Arrays.asList("TAKE null", "LEAVE MISSING", "TAKE COUNTED 198.3 sami>amira"), changes());
		assertEquals(KEPT_198300, detailOfLastChange());
	}

	@Test
	@DisplayName("A refused badge or password keeps nothing; the same count sent again with the right badge keeps its detail")
	void refusedBadge() throws Exception {
		refused(403, "POS_ACCESS_BADGE_UNKNOWN", take(amira, badge("B-nobody", amira, 198.3, detail198300())));
		DrawerTakeRequest password = badge(null, amira, 198.3, detail198300());
		password.setMode("PASSWORD");
		password.setUsername("sami");
		password.setPassword("no");
		refused(403, "POS_ACCESS_WRONG_CREDENTIALS", take(amira, password));
		refused(409, "DRAWER_CHANGED", take(amira, badge("B-sami", sami, 198.3, detail198300())));
		assertEquals(0, details());
		assertEquals(Collections.singletonList("TAKE null"), changes());
		done(take(amira, badge("B-sami", amira, 198.3, detail198300())));
		assertEquals(KEPT_198300, detailOfLastChange());
	}

	@Test
	@DisplayName("A detail that does not match the amount, to the millime, or cannot be read: 400, nothing written, no event, no"
			+ " expected amount in the answer; the count's own refusals come first")
	void refusedDetail() throws Exception {
		ResponseEntity<?> change = take(amira, badge("B-sami", amira, 198.301, detail198300()));
		refused(400, "CASH_COUNT_DETAIL_TOTAL_DIFFERS", change);
		Map<String, Object> params = new HashMap<>();
		params.put("detail", "198.300");
		params.put("counted", "198.301");
		assertEquals(params, ((Map<?, ?>) change.getBody()).get("params"));
		refused(400, "CASH_COUNT_DETAIL_TOTAL_DIFFERS", leave(amira, 200, detail198300()));
		refused(400, "CASH_COUNT_DETAIL_INVALID", take(amira, badge("B-sami", amira, 3.0, Arrays.asList(line("NOTE", 3, 1)))));
		refused(400, "CASH_COUNT_DETAIL_INVALID", leave(amira, 50, "50"));
		refused(409, "DRAWER_COUNT_INVALID", leave(amira, -1, detail198300()));
		refused(409, "DRAWER_COUNT_REQUIRED", leave(amira, null, detail198300()));
		assertEquals(Collections.singletonList("TAKE null"), changes());
		assertEquals(amira, holder());
		assertEquals(0, details());
		assertTrue(log.codes().isEmpty(), String.valueOf(log.codes()));
	}

	@Test
	@DisplayName("As before: a total counted (the detail not even read), no detail or an empty one; an empty drawer counted")
	void asBefore() throws Exception {
		done(take(amira, badge("B-sami", amira, 198.3, null)));
		done(leave(sami, 0, Collections.singletonList(line("NOTE", 50, 0))));
		setting(AppConfigAPI.CASH_COUNT_INPUT, "TOTAL");
		done(take(sami, badge("B-amira", null, null, null)));
		done(leave(amira, 0, "anything"));
		assertEquals(Arrays.asList("TAKE null", "CHANGE COUNTED 198.3 amira>amira", "LEAVE COUNTED 0.0 sami>sami", "TAKE null",
				"LEAVE COUNTED 0.0 amira>amira"), changes());
		assertEquals(0, details());
	}

	@Test
	@DisplayName("No count kept, the detail is not looked at, even wrong: the count off, skipped, the same cashier back")
	void noCount() throws Exception {
		DrawerTakeRequest same = badge("B-amira", amira, 198.3, "wrong");
		done(take(amira, same)); // amira holds it already
		setting(AppConfigAPI.CASHIER_CHANGE_COUNT, "OPTIONAL");
		done(take(amira, badge("B-sami", amira, null, "wrong")));
		setting(AppConfigAPI.CASHIER_CHANGE_COUNT, "NEVER");
		done(leave(sami, 198.3, "wrong"));
		assertEquals(Arrays.asList("TAKE null", "CHANGE SKIPPED", "LEAVE null"), changes());
		assertNull(holder());
		assertEquals(0, details());
		assertNotNull(log.only("DRAWER_COUNT_SKIPPED"));
		assertEquals(CashierChangeType.TAKE.name(), changes().get(0).split(" ")[0]);
	}
}
