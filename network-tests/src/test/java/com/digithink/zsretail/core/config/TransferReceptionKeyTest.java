package com.digithink.zsretail.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.repository.AppRoleRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.UserAccountRepository;
import com.digithink.zsretail.core.service.ZZDataInitializer;
import com.digithink.zsretail.core.support.TestModes;
import com.digithink.zsretail.erp.api.ErpAbilities;
import com.digithink.zsretail.erp.api.ErpAbility;
import com.digithink.zsretail.support.Installations;

/**
 * 3.6.0, Réception transfert, step B1: the switch transferreception.enabled. Absent, blank or false: off. true: on, only
 * on a store whose supply is the ERP's with a connector that has ErpAbility.TRANSFER_RECEPTION (parafendri), else the
 * startup stops naming the key; another value stops it too. On: the mode says so (GET /config transferReceptionEnabled),
 * and ADMIN and RESPONSIBLE get the read and write rights (ADMIN at every start, RESPONSIBLE once: the marker row). Here
 * and not in core: the answer needs the connectors' descriptors.
 */
class TransferReceptionKeyTest {

	private static final String KEY = NodeOwnership.TRANSFER_RECEPTION_KEY;

	private static final Set<String> RIGHTS = new HashSet<>(
			Arrays.asList("read:admin-transfer-receptions", "write:admin-transfer-receptions"));

	/** A ParaFendri store: the ERP owners of its file (catalogue, customers, supply, sales) and its connector. */
	private static MockEnvironment parafendriStore() {
		MockEnvironment env = Installations.type("store"); // its owners LOCAL: set over them, as the outside file does
		for (String key : new String[] { "ownership.catalogue", "ownership.customers", "ownership.supply",
				"sales.upstream" }) {
			env.setProperty(key, "ERP");
		}
		env.setProperty("erp.connector", "parafendri");
		return env;
	}

	private static MockEnvironment on() {
		return parafendriStore().withProperty(KEY, "true");
	}

	@Test
	@DisplayName("Absent, blank or false: off; true (any case, trimmed) on a ParaFendri store: on, the mode and /config say so")
	void values() {
		assertEquals("transferreception.enabled", KEY);
		assertFalse(NodeOwnership.isTransferReceptionSet(parafendriStore()), "absent");
		assertFalse(NodeOwnership.isTransferReceptionSet(parafendriStore().withProperty(KEY, " ")), "blank");
		assertFalse(NodeOwnership.isTransferReceptionSet(parafendriStore().withProperty(KEY, "false")));
		assertTrue(NodeOwnership.isTransferReceptionSet(parafendriStore().withProperty(KEY, " TRUE ")));
		assertTrue(TestModes.of(on()).isTransferReceptionEnabled(), "the mode");
		assertFalse(TestModes.of(parafendriStore()).isTransferReceptionEnabled());
		// off needs nothing: a store without an ERP, or with another connector, starts as before
		assertFalse(TestModes.of(Installations.type("store").withProperty(KEY, "false")).isTransferReceptionEnabled());
		assertFalse(NodeOwnership.isTransferReceptionSet(parafendriStore().withProperty("erp.connector", "emtop")
				.withProperty(KEY, "false")));
	}

	@Test
	@DisplayName("Another value, a head office, a supply that is not the ERP's, a connector that does not receive transfers:"
			+ " the startup stops naming the key")
	void refused() {
		IllegalStateException wrong = assertThrows(IllegalStateException.class,
				() -> NodeOwnership.isTransferReceptionSet(parafendriStore().withProperty(KEY, "yes")));
		assertTrue(wrong.getMessage().startsWith("Invalid value 'yes' for property transferreception.enabled"),
				wrong.getMessage());

		MockEnvironment headOffice = Installations.type("headoffice").withProperty(KEY, "true");
		IllegalStateException ho = assertThrows(IllegalStateException.class,
				() -> NodeOwnership.isTransferReceptionSet(headOffice));
		assertTrue(ho.getMessage().contains("a head office receives no transfers"), ho.getMessage());
		assertTrue(ho.getMessage().contains(KEY), ho.getMessage());

		// the store type file (every owner LOCAL), and a store whose goods come from its head office
		MockEnvironment local = Installations.type("store").withProperty(KEY, "true");
		MockEnvironment fromHeadOffice = Installations.type("store").withProperty(KEY, "true")
				.withProperty("headoffice.url", "http://ho:888/zsretail/api").withProperty("headoffice.api-key", "k")
				.withProperty("ownership.catalogue", "HEAD_OFFICE").withProperty("ownership.supply", "HEAD_OFFICE");
		for (MockEnvironment env : Arrays.asList(local, fromHeadOffice)) {
			String supply = env.getProperty("ownership.supply");
			IllegalStateException notErp = assertThrows(IllegalStateException.class,
					() -> NodeOwnership.isTransferReceptionSet(env), supply);
			assertTrue(notErp.getMessage().startsWith("Invalid combination: transferreception.enabled=true on a store whose"
					+ " supply is not the ERP's"), notErp.getMessage());
		}

		for (String connector : new String[] { "emtop", "happyness", "none" }) {
			MockEnvironment env = on().withProperty("erp.connector", connector);
			IllegalStateException noAbility = assertThrows(IllegalStateException.class,
					() -> NodeOwnership.isTransferReceptionSet(env), connector);
			assertTrue(noAbility.getMessage().startsWith("Invalid combination: transferreception.enabled=true without a"
					+ " connector that receives transfers"), noAbility.getMessage());
			assertTrue(noAbility.getMessage().contains("parafendri"), noAbility.getMessage());
		}
		// 3.7.0, step Z1: ZEN own stores too
		assertEquals(Arrays.asList("parafendri", "zen"), ErpAbilities.connectorsWith(ErpAbility.TRANSFER_RECEPTION));
		// the same check stops the mode, so the application never starts
		assertThrows(IllegalStateException.class, () -> TestModes.of(on().withProperty("erp.connector", "emtop")));
	}

	@Test
	@DisplayName("The real files: ParaFendri's store says true (3.7.0): on; without the line, off; the store type file: false")
	void files() {
		MockEnvironment parafendri = Installations.machine("customers/parafendri-store.properties");
		assertTrue(NodeOwnership.isTransferReceptionSet(parafendri), "3.7.0: the store file says transferreception.enabled=true");
		parafendri.setProperty(KEY, "false");
		assertFalse(NodeOwnership.isTransferReceptionSet(parafendri), "false: off");
		assertFalse(NodeOwnership.isTransferReceptionSet(Installations.type("store")), "the store type file: false");
	}


	@Test
	@DisplayName("On: ADMIN and RESPONSIBLE of a new database have the two rights, the cashier not, the marker row written;"
			+ " off: nobody, no row")
	void rightsOfANewDatabase() throws Exception {
		Database db = new Database();
		db.start(on(), new ArrayList<>());
		assertTrue(db.roles.get("ADMIN").getPermissions().containsAll(RIGHTS), "ADMIN");
		assertTrue(db.roles.get("RESPONSIBLE").getPermissions().containsAll(RIGHTS), "RESPONSIBLE");
		assertTrue(Collections.disjoint(RIGHTS, db.roles.get("POS_USER").getPermissions()), "POS_USER");
		GeneralSetup marker = db.settings.get(ZZDataInitializer.TRANSFER_RECEPTION_RIGHTS_MARKER);
		assertTrue(marker != null && Boolean.TRUE.equals(marker.getReadOnly()), "the read-only marker row");
		assertEquals("TRANSFER_RECEPTION_RIGHTS_GIVEN", marker.getCode());

		Database off = new Database();
		off.start(parafendriStore(), new ArrayList<>());
		for (AppRole role : off.roles.values()) {
			assertTrue(Collections.disjoint(RIGHTS, role.getPermissions()), role.getName());
		}
		assertTrue(off.settings.isEmpty(), "off: no marker");
		assertEquals(RIGHTS, new HashSet<>(Arrays.asList(ZZDataInitializer.TRANSFER_RECEPTIONS_READ_PERMISSION,
				ZZDataInitializer.TRANSFER_RECEPTIONS_WRITE_PERMISSION)));
	}

	@Test
	@DisplayName("A database of before, the module turned on: ADMIN and RESPONSIBLE get the two rights at that start,"
			+ " nothing else of theirs changed; the cashier untouched; off before: nothing given, no marker")
	void rightsOfADatabaseOfBefore() throws Exception {
		Database db = Database.ofBefore();
		db.start(parafendriStore(), new ArrayList<>()); // the start of before: ADMIN topped up as today
		Set<String> responsibleBefore = new HashSet<>(db.roles.get("RESPONSIBLE").getPermissions());
		assertTrue(Collections.disjoint(RIGHTS, db.roles.get("ADMIN").getPermissions()), "off: not given");
		List<String> offAgain = new ArrayList<>();
		db.start(parafendriStore(), offAgain);
		assertTrue(offAgain.isEmpty(), "off, saved: " + offAgain);
		assertTrue(db.settings.isEmpty(), "off: no marker");

		Set<String> adminBefore = new HashSet<>(db.roles.get("ADMIN").getPermissions());
		List<String> saves = new ArrayList<>();
		db.start(on(), saves);
		assertEquals(Arrays.asList("ADMIN", "RESPONSIBLE"), saves);
		Set<String> admin = new HashSet<>(adminBefore);
		admin.addAll(RIGHTS);
		assertEquals(admin, db.roles.get("ADMIN").getPermissions(), "nothing else added or removed");
		Set<String> responsible = new HashSet<>(responsibleBefore);
		responsible.addAll(RIGHTS);
		assertEquals(responsible, db.roles.get("RESPONSIBLE").getPermissions(), "nothing else added or removed");
		assertEquals(Collections.singleton("read:home"), db.roles.get("POS_USER").getPermissions());
		assertTrue(db.settings.containsKey(ZZDataInitializer.TRANSFER_RECEPTION_RIGHTS_MARKER));

		List<String> nextStart = new ArrayList<>();
		db.start(on(), nextStart);
		assertTrue(nextStart.isEmpty(), "next start, saved: " + nextStart);
	}

	@Test
	@DisplayName("RESPONSIBLE gets them once: removed on the Roles page, they stay removed at the next starts; ADMIN gets"
			+ " them back at every start, as every module; the module off then on again: still not given back")
	void responsibleOnce() throws Exception {
		Database db = Database.ofBefore();
		db.start(on(), new ArrayList<>());
		db.roles.get("RESPONSIBLE").getPermissions().removeAll(RIGHTS); // the admin's choice on the Roles page
		Set<String> responsibleChosen = new HashSet<>(db.roles.get("RESPONSIBLE").getPermissions());

		List<String> saves = new ArrayList<>();
		db.start(on(), saves);
		assertTrue(saves.isEmpty(), "saved: " + saves);
		assertEquals(responsibleChosen, db.roles.get("RESPONSIBLE").getPermissions(), "stays removed");

		db.roles.get("ADMIN").getPermissions().removeAll(RIGHTS);
		List<String> adminSaves = new ArrayList<>();
		db.start(on(), adminSaves);
		assertEquals(Collections.singletonList("ADMIN"), adminSaves, "ADMIN topped up, RESPONSIBLE not");
		assertTrue(db.roles.get("ADMIN").getPermissions().containsAll(RIGHTS));
		assertEquals(responsibleChosen, db.roles.get("RESPONSIBLE").getPermissions());

		db.start(parafendriStore(), new ArrayList<>()); // turned off
		db.start(on(), new ArrayList<>()); // and on again
		assertEquals(responsibleChosen, db.roles.get("RESPONSIBLE").getPermissions(), "the marker stays: not given again");

		// A new database, the module on: RESPONSIBLE has them from its seed, removed later they stay removed too
		Database fresh = new Database();
		fresh.start(on(), new ArrayList<>());
		fresh.roles.get("RESPONSIBLE").getPermissions().removeAll(RIGHTS);
		fresh.start(on(), new ArrayList<>());
		assertTrue(Collections.disjoint(RIGHTS, fresh.roles.get("RESPONSIBLE").getPermissions()), "a new database");
	}

	// --- ZZDataInitializer.ensureDefaultRoles() with in-memory stubs (as core's ZZDataInitializerRolesTest) ---

	/** One database across starts: its roles and its General Setup rows. */
	private static final class Database {
		final Map<String, AppRole> roles = new LinkedHashMap<>();
		final Map<String, GeneralSetup> settings = new LinkedHashMap<>();

		/** The three roles of a store of before, each with read:home. */
		static Database ofBefore() {
			Database db = new Database();
			for (String name : new String[] { "ADMIN", "RESPONSIBLE", "POS_USER" }) {
				AppRole role = new AppRole(name, name, "POS_USER".equals(name));
				role.setPermissions(new HashSet<>(Collections.singleton("read:home")));
				db.roles.put(name, role);
			}
			return db;
		}

		/** A start: ensureDefaultRoles(); {@code saves} receives the name of each role saved, in order. */
		void start(MockEnvironment env, List<String> saves) throws Exception {
			AppRoleRepository roleRepository = stub(AppRoleRepository.class, (method, args) -> {
				if ("findByName".equals(method)) {
					return Optional.ofNullable(roles.get(args[0]));
				}
				if ("save".equals(method)) {
					AppRole role = (AppRole) args[0];
					roles.put(role.getName(), role);
					saves.add(role.getName());
					return role;
				}
				return UNHANDLED;
			});
			GeneralSetupRepository setupRepository = stub(GeneralSetupRepository.class, (method, args) -> {
				if ("findByCode".equals(method)) {
					return Optional.ofNullable(settings.get(args[0]));
				}
				if ("save".equals(method)) {
					GeneralSetup row = (GeneralSetup) args[0];
					settings.put(row.getCode(), row);
					return row;
				}
				return UNHANDLED;
			});
			UserAccountRepository users = stub(UserAccountRepository.class,
					(method, args) -> "findAll".equals(method) ? new ArrayList<>() : UNHANDLED);
			ZZDataInitializer initializer = new ZZDataInitializer();
			inject(initializer, "appRoleRepository", roleRepository);
			inject(initializer, "generalSetupRepository", setupRepository);
			inject(initializer, "userRepository", users);
			inject(initializer, "applicationModeService", TestModes.of(env));
			Method ensureDefaultRoles = ZZDataInitializer.class.getDeclaredMethod("ensureDefaultRoles");
			ensureDefaultRoles.setAccessible(true);
			ensureDefaultRoles.invoke(initializer);
		}
	}

	private interface Handler {
		Object handle(String method, Object[] args);
	}

	private static final Object UNHANDLED = new Object();

	@SuppressWarnings("unchecked")
	private static <T> T stub(Class<T> type, Handler handler) {
		return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (proxy, method, args) -> {
			switch (method.getName()) {
				case "hashCode": return System.identityHashCode(proxy);
				case "equals": return proxy == args[0];
				case "toString": return type.getSimpleName() + "Stub";
				default: break;
			}
			Object result = handler.handle(method.getName(), args == null ? new Object[0] : args);
			if (result == UNHANDLED) {
				throw new UnsupportedOperationException("Unexpected call: " + type.getSimpleName() + "." + method.getName());
			}
			return result;
		});
	}

	private static void inject(Object target, String fieldName, Object value) throws Exception {
		Field field = ZZDataInitializer.class.getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(target, value);
	}
}
