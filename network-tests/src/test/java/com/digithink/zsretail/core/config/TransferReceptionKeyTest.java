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
import com.digithink.zsretail.core.repository.AppRoleRepository;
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
 * and ADMIN and RESPONSIBLE get the read and write rights, on a new database and at every start of one of before. Here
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

		for (String connector : new String[] { "emtop", "zen", "happyness", "none" }) {
			MockEnvironment env = on().withProperty("erp.connector", connector);
			IllegalStateException noAbility = assertThrows(IllegalStateException.class,
					() -> NodeOwnership.isTransferReceptionSet(env), connector);
			assertTrue(noAbility.getMessage().startsWith("Invalid combination: transferreception.enabled=true without a"
					+ " connector that receives transfers"), noAbility.getMessage());
			assertTrue(noAbility.getMessage().contains("parafendri"), noAbility.getMessage());
		}
		assertEquals(Collections.singletonList("parafendri"), ErpAbilities.connectorsWith(ErpAbility.TRANSFER_RECEPTION));
		// the same check stops the mode, so the application never starts
		assertThrows(IllegalStateException.class, () -> TestModes.of(on().withProperty("erp.connector", "emtop")));
	}

	@Test
	@DisplayName("The real files: ParaFendri's store is off until the line is added; with it, on; no other file has it")
	void files() {
		MockEnvironment parafendri = Installations.machine("customers/parafendri-store.properties");
		assertFalse(NodeOwnership.isTransferReceptionSet(parafendri), "off: the switch is turned on at the go-live");
		parafendri.setProperty(KEY, "true");
		assertTrue(NodeOwnership.isTransferReceptionSet(parafendri));
		assertFalse(NodeOwnership.isTransferReceptionSet(Installations.type("store")), "the store type file: false");
	}

	@Test
	@DisplayName("On: ADMIN and RESPONSIBLE of a new database have the two rights, the cashier not; off: nobody")
	void rightsOfANewDatabase() throws Exception {
		Map<String, AppRole> roles = seedRoles(on(), Collections.emptyMap(), new ArrayList<>());
		assertTrue(roles.get("ADMIN").getPermissions().containsAll(RIGHTS), "ADMIN");
		assertTrue(roles.get("RESPONSIBLE").getPermissions().containsAll(RIGHTS), "RESPONSIBLE");
		assertTrue(Collections.disjoint(RIGHTS, roles.get("POS_USER").getPermissions()), "POS_USER");

		Map<String, AppRole> off = seedRoles(parafendriStore(), Collections.emptyMap(), new ArrayList<>());
		for (AppRole role : off.values()) {
			assertTrue(Collections.disjoint(RIGHTS, role.getPermissions()), role.getName());
		}
		assertEquals(RIGHTS, new HashSet<>(Arrays.asList(ZZDataInitializer.TRANSFER_RECEPTIONS_READ_PERMISSION,
				ZZDataInitializer.TRANSFER_RECEPTIONS_WRITE_PERMISSION)));
	}

	@Test
	@DisplayName("A database of before, the module turned on: ADMIN and RESPONSIBLE get the two rights at the start, once,"
			+ " nothing else of theirs changed; the cashier untouched; off: nothing saved for them")
	void rightsOfADatabaseOfBefore() throws Exception {
		Map<String, AppRole> existing = existingRoles();
		seedRoles(parafendriStore(), existing, new ArrayList<>()); // the start of before: ADMIN topped up as today
		Set<String> responsibleBefore = new HashSet<>(existing.get("RESPONSIBLE").getPermissions());
		assertTrue(Collections.disjoint(RIGHTS, existing.get("ADMIN").getPermissions()), "off: not given");
		List<String> offAgain = new ArrayList<>();
		seedRoles(parafendriStore(), existing, offAgain);
		assertTrue(offAgain.isEmpty(), "off, saved: " + offAgain);

		Set<String> adminBefore = new HashSet<>(existing.get("ADMIN").getPermissions());
		List<String> saves = new ArrayList<>();
		seedRoles(on(), existing, saves);
		assertEquals(Arrays.asList("ADMIN", "RESPONSIBLE"), saves);
		Set<String> admin = new HashSet<>(adminBefore);
		admin.addAll(RIGHTS);
		assertEquals(admin, existing.get("ADMIN").getPermissions(), "nothing else added or removed");
		Set<String> responsible = new HashSet<>(responsibleBefore);
		responsible.addAll(RIGHTS);
		assertEquals(responsible, existing.get("RESPONSIBLE").getPermissions(), "nothing else added or removed");
		assertEquals(Collections.singleton("read:home"), existing.get("POS_USER").getPermissions());

		List<String> nextStart = new ArrayList<>();
		seedRoles(on(), existing, nextStart);
		assertTrue(nextStart.isEmpty(), "next start, saved: " + nextStart);
	}

	// --- ZZDataInitializer.ensureDefaultRoles() with in-memory stubs (as core's ZZDataInitializerRolesTest) ---

	private static Map<String, AppRole> existingRoles() {
		Map<String, AppRole> existing = new LinkedHashMap<>();
		for (String name : new String[] { "ADMIN", "RESPONSIBLE", "POS_USER" }) {
			AppRole role = new AppRole(name, name, "POS_USER".equals(name));
			role.setPermissions(new HashSet<>(Collections.singleton("read:home")));
			existing.put(name, role);
		}
		return existing;
	}

	private static Map<String, AppRole> seedRoles(MockEnvironment env, Map<String, AppRole> existing, List<String> saves)
			throws Exception {
		Map<String, AppRole> saved = new LinkedHashMap<>();
		AppRoleRepository roles = stub(AppRoleRepository.class, (method, args) -> {
			if ("findByName".equals(method)) {
				return Optional.ofNullable(existing.get(args[0]));
			}
			if ("save".equals(method)) {
				AppRole role = (AppRole) args[0];
				saved.put(role.getName(), role);
				saves.add(role.getName());
				return role;
			}
			return UNHANDLED;
		});
		UserAccountRepository users = stub(UserAccountRepository.class,
				(method, args) -> "findAll".equals(method) ? new ArrayList<>() : UNHANDLED);
		ZZDataInitializer initializer = new ZZDataInitializer();
		inject(initializer, "appRoleRepository", roles);
		inject(initializer, "userRepository", users);
		inject(initializer, "applicationModeService", TestModes.of(env));
		Method ensureDefaultRoles = ZZDataInitializer.class.getDeclaredMethod("ensureDefaultRoles");
		ensureDefaultRoles.setAccessible(true);
		ensureDefaultRoles.invoke(initializer);
		return saved;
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
