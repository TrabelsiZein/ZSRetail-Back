package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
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

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.repository.AppRoleRepository;
import com.digithink.zsretail.core.repository.UserAccountRepository;
import com.digithink.zsretail.core.support.TestModes;

/**
 * Head office plan, task 1.6: a head office's ADMIN role gets one permission per head office route, on a new
 * database and at each start for an existing role (only the missing ones, nothing removed); task 1.5: a store with
 * headoffice.url gets read:admin-holink-status for ADMIN; the 4 store profiles seed exactly today's roles and never
 * change an existing role. Calls the private ensureDefaultRoles() with in-memory stubs (no Spring context).
 */
class ZZDataInitializerRolesTest {

	/**
	 * The head office routes of ZSRetail-Front src/router/headoffice-routes.js, as read:<meta.resource>. Task 2.5 adds
	 * tickets, sessions and returns before their frontend routes (next frontend session). Invoices from the ERP, step (b),
	 * adds read:admin-headoffice-erp-invoices before its frontend route (step d).
	 */
	private static final Set<String> HEAD_OFFICE_PERMISSIONS = new HashSet<>(java.util.Arrays.asList(
			"read:admin-headoffice-home", "read:admin-headoffice-stores", "read:admin-headoffice-tickets",
			"read:admin-headoffice-sessions", "read:admin-headoffice-returns", "read:admin-headoffice-vouchers",
			"read:admin-headoffice-items",
			"read:admin-headoffice-item-families", "read:admin-headoffice-item-subfamilies",
			"read:admin-headoffice-item-barcodes", "read:admin-headoffice-promotions", "read:admin-headoffice-customers",
			"read:admin-headoffice-loyalty-programs", "read:admin-headoffice-loyalty-members",
			"read:admin-headoffice-loyalty-member-functions", "read:admin-headoffice-loyalty-transactions",
			"read:admin-headoffice-company-information", "read:admin-headoffice-license",
			"read:admin-headoffice-ticket-templates", "read:admin-headoffice-general-setup",
			"read:admin-headoffice-users", "read:admin-headoffice-roles", "read:admin-headoffice-data-import",
			"read:admin-headoffice-erp-jobs", "read:admin-headoffice-erp-communications",
			"read:admin-headoffice-erp-reference-location", "read:admin-headoffice-loyalty-overspends",
			"read:admin-headoffice-price-lists", "read:admin-headoffice-vendors", "read:admin-headoffice-purchases",
			"read:admin-headoffice-purchase-new",
			"read:admin-headoffice-purchase-invoices", "read:admin-headoffice-stock",
			"read:admin-headoffice-stock-movements", "read:admin-headoffice-deliveries",
			"read:admin-headoffice-network-stock", "read:admin-headoffice-supply-prices",
			"read:admin-headoffice-supply-invoices", "read:admin-headoffice-store-balances",
			"read:admin-headoffice-erp-invoices", "read:admin-headoffice-stock-points"));

	// Mode of today's presets: without an ERP (store) or with one (store-erp); task 9.3
	private static final boolean[][] STORE_PROFILES = {
			{ true }, // standalone
			{ false }, // dynamics (ERP)
	};

	/** Roles saved by ensureDefaultRoles(), by name. {@code existing}: roles already in the database. */
	private static Map<String, AppRole> seedRoles(MockEnvironment env, boolean standalone,
			Map<String, AppRole> existing) throws Exception {
		return seedRoles(env, standalone, existing, new ArrayList<>());
	}

	/** Same; {@code saves} receives the name of the role of each save call, in order. */
	private static Map<String, AppRole> seedRoles(MockEnvironment env, boolean standalone,
			Map<String, AppRole> existing, List<String> saves) throws Exception {
		ApplicationModeService mode = new ApplicationModeService();
		inject(mode, ApplicationModeService.class, "environment", env);
		if (!standalone) {
			TestModes.erpOwners(env); // task 9.3: the ERP owners instead of application.standalone=false
		}
		Method initOwnership = ApplicationModeService.class.getDeclaredMethod("initOwnership");
		initOwnership.setAccessible(true);
		initOwnership.invoke(mode);

		Map<String, AppRole> saved = new LinkedHashMap<>();
		AppRoleRepository roles = stub(AppRoleRepository.class, (method, args) -> {
			switch (method) {
				case "findByName": return Optional.ofNullable(existing.get(args[0]));
				case "save":
					AppRole role = (AppRole) args[0];
					saved.put(role.getName(), role);
					saves.add(role.getName());
					return role;
				default: return UNHANDLED;
			}
		});
		UserAccountRepository users = stub(UserAccountRepository.class,
				(method, args) -> "findAll".equals(method) ? new ArrayList<>() : UNHANDLED);

		ZZDataInitializer initializer = new ZZDataInitializer();
		inject(initializer, ZZDataInitializer.class, "appRoleRepository", roles);
		inject(initializer, ZZDataInitializer.class, "userRepository", users);
		inject(initializer, ZZDataInitializer.class, "applicationModeService", mode);
		Method ensureDefaultRoles = ZZDataInitializer.class.getDeclaredMethod("ensureDefaultRoles");
		ensureDefaultRoles.setAccessible(true);
		ensureDefaultRoles.invoke(initializer);
		return saved;
	}

	@SuppressWarnings("unchecked")
	private static Set<String> staticSet(String field) throws Exception {
		Field f = ZZDataInitializer.class.getDeclaredField(field);
		f.setAccessible(true);
		return (Set<String>) f.get(null);
	}

	/** Any head office permission, also the Network menu permission of tasks 1.2 to 1.5 (read:admin-headoffice). */
	private static boolean hasHeadOfficePermission(AppRole role) {
		return role.getPermissions().stream().anyMatch(p -> p.startsWith("read:admin-headoffice"));
	}

	private static final String CASHIER_INTERFACE = "read:cashier-interface";

	/** Inventory count pages: ADMIN of a store that keeps its own stock (not the ERP's supply), never a head office. */
	private static final Set<String> INVENTORY = new HashSet<>(
			java.util.Arrays.asList("read:admin-inventory-counts", "write:admin-inventory-counts"));

	/** Step C (3.1.0): the five till rights of a role (BadgePermission.key()), as the Roles page lists them. */
	private static final Set<String> TILL_RIGHTS = new HashSet<>(java.util.Arrays.asList("till:consult-customer-list",
			"till:make-return", "till:apply-line-discount", "till:apply-total-discount",
			"till:close-session-with-discrepancy"));

	/**
	 * ADMIN of a new store database: today's set plus the till (the frontend's "POS" button) and its five rights (step
	 * C), and the inventory count pages when the stock is kept here ({@code standalone}: the supply is not the ERP's).
	 */
	private static Set<String> storeAdminPermissions(boolean standalone) throws Exception {
		Set<String> expected = new HashSet<>(staticSet("ADMIN_PERMISSIONS"));
		expected.add(CASHIER_INTERFACE);
		expected.addAll(TILL_RIGHTS);
		expected.add(CASH_MOVEMENT); // 3.2.0, POS machines step 5
		expected.add(RETURN_WITH_GIFT); // 3.12.0, the linked offers
		expected.add(OPEN_MACHINE_SESSION); // 3.9.0, "passation de caisse"
		expected.addAll(CART_RIGHTS); // 3.6.0: removing a cart line, emptying the cart
		expected.addAll(RETURN_TYPE_RIGHTS); // 3.9.1: a return in cash, as a voucher
		expected.addAll(POS_MACHINES); // 3.2.0: the POS machines page, every store
		expected.addAll(EVENT_LOG); // 3.4.0, event log step 6: the Journal page, every store
		expected.addAll(TICKET_TEMPLATES); // 3.5.0, ticket templates step 2: the page, every store
		if (standalone) {
			expected.addAll(INVENTORY);
			expected.addAll(COST); // CMP: "Ajuster le CMP", the stock is kept here
		}
		return expected;
	}

	/**
	 * 3.1.1: the head office route of the stores' orders and its write permission (route meta.writePermission), given only
	 * where headoffice.storeorders.post is set: the frontend's head office routes are HEAD_OFFICE_PERMISSIONS plus its read.
	 */
	private static final Set<String> HEAD_OFFICE_STORE_ORDERS = new HashSet<>(
			java.util.Arrays.asList("read:admin-headoffice-store-orders", "write:admin-headoffice-store-orders"));

	@Test
	@DisplayName("3.1.1, head office: the stores' orders (read and write) to ADMIN only with headoffice.storeorders.post, new or existing database")
	void headOfficeStoreOrders() throws Exception {
		assertEquals(HEAD_OFFICE_STORE_ORDERS, staticSet("HEAD_OFFICE_STORE_ORDER_PERMISSIONS"));
		assertTrue(java.util.Collections.disjoint(HEAD_OFFICE_STORE_ORDERS, staticSet("HEAD_OFFICE_ADMIN_PERMISSIONS")),
				"not given to every head office");
		MockEnvironment takesOrders = headOffice().withProperty("headoffice.storeorders.post", "MANUAL");
		Map<String, AppRole> roles = seedRoles(takesOrders, true, Collections.emptyMap(), new ArrayList<>());
		assertTrue(roles.get("ADMIN").getPermissions().containsAll(HEAD_OFFICE_STORE_ORDERS), "new database");
		assertTrue(java.util.Collections.disjoint(HEAD_OFFICE_STORE_ORDERS,
				seedRoles(headOffice(), true, Collections.emptyMap(), new ArrayList<>()).get("ADMIN").getPermissions()),
				"a head office without the key: neither");

		Map<String, AppRole> existing = existingRoles("read:home", "read:admin-headoffice-stores");
		List<String> topUp = new ArrayList<>();
		seedRoles(takesOrders, true, existing, topUp);
		assertTrue(existing.get("ADMIN").getPermissions().containsAll(HEAD_OFFICE_STORE_ORDERS), "existing database, at the start");
		assertEquals(Collections.singletonList("ADMIN"), topUp);
	}

	/** 3.14.0: what a head office gives ADMIN without a line: the payment methods, the settings and the sellers of its stores. */
	private static final Set<String> ON_BY_DEFAULT = new HashSet<>(java.util.Arrays.asList("read:admin-headoffice-payment-methods",
			"write:admin-payment-methods", "read:admin-headoffice-store-settings", "write:admin-headoffice-store-settings",
			"read:admin-headoffice-sellers", "write:admin-headoffice-sellers"));

	private static MockEnvironment headOffice() {
		return new MockEnvironment().withProperty("node.type", "HEAD_OFFICE");
	}

	@Test
	@DisplayName("Head office, new database: ADMIN only (release 2.2: no RESPONSIBLE, no POS_USER), with today's permissions plus one per head office route, saved once")
	void headOfficeAdminGetsHeadOfficePages() throws Exception {
		List<String> saves = new ArrayList<>();
		Map<String, AppRole> roles = seedRoles(headOffice(), true, Collections.emptyMap(), saves);

		assertEquals(HEAD_OFFICE_PERMISSIONS, staticSet("HEAD_OFFICE_ADMIN_PERMISSIONS"), "same list as the frontend routes");
		assertFalse(HEAD_OFFICE_PERMISSIONS.contains("read:admin-headoffice"), "Network menu permission dropped");
		Set<String> expected = new HashSet<>(staticSet("ADMIN_PERMISSIONS"));
		expected.addAll(HEAD_OFFICE_PERMISSIONS);
		expected.addAll(ON_BY_DEFAULT);
		expected.addAll(COST); // a head office that keeps its stock (headoffice.stock.enabled absent: true)
		expected.add("write:admin-ticket-templates"); // 3.5.0, step 5: the save (the page: in HEAD_OFFICE_PERMISSIONS)
		expected.add(ZZDataInitializer.LOYALTY_IMPORT_PERMISSION); // 3.7.0, loyalty members step 2b: the import's API
		expected.add(ZZDataInitializer.VOUCHER_HOLDS_RELEASE_PERMISSION); // 3.7.0, exchange 3f: a hold released by hand
		assertEquals(expected, roles.get("ADMIN").getPermissions());
		assertFalse(roles.get("ADMIN").getPermissions().contains(CASHIER_INTERFACE), "a head office never opens the till");
		assertTrue(java.util.Collections.disjoint(INVENTORY, roles.get("ADMIN").getPermissions()), "no inventory count");
		assertEquals(java.util.Arrays.asList("ADMIN"), saves, "only ADMIN, saved once");
		assertFalse(roles.containsKey("RESPONSIBLE"));
		assertFalse(roles.containsKey("POS_USER"));
		assertFalse(hasHeadOfficePermission(roleWith(staticSet("ADMIN_PERMISSIONS"))), "store set untouched");
	}

	@Test
	@DisplayName("3.12.0: write:admin-item-discounts given to a head office's ADMIN only with itemdiscount.enabled=true, a new"
			+ " database and one of before; turned off again: nothing is taken away")
	void itemDiscounts() throws Exception {
		String right = "write:admin-item-discounts";
		MockEnvironment on = headOffice().withProperty("itemdiscount.enabled", "true");
		assertTrue(seedRoles(on, true, Collections.emptyMap()).get("ADMIN").getPermissions().contains(right));
		assertFalse(seedRoles(headOffice(), true, Collections.emptyMap()).get("ADMIN").getPermissions().contains(right));
		Map<String, AppRole> existing = existingRoles("read:home");
		seedRoles(headOffice(), true, existing);
		assertFalse(existing.get("ADMIN").getPermissions().contains(right));
		seedRoles(on, true, existing);
		assertTrue(existing.get("ADMIN").getPermissions().contains(right));
		assertFalse(existing.get("RESPONSIBLE").getPermissions().contains(right));
		seedRoles(headOffice(), true, existing);
		assertTrue(existing.get("ADMIN").getPermissions().contains(right));
	}

	@Test
	@DisplayName("3.12.0: the two rights of the payment methods given to a head office's ADMIN unless paymentmethod.enabled=false, a"
			+ " new database and one of before; a store's ADMIN keeps its own")
	void paymentMethodsOfTheStores() throws Exception {
		List<String> rights = java.util.Arrays.asList("read:admin-headoffice-payment-methods", "write:admin-payment-methods");
		MockEnvironment on = headOffice(); // 3.14.0: without the line too
		assertTrue(seedRoles(on, true, Collections.emptyMap()).get("ADMIN").getPermissions().containsAll(rights));
		Map<String, AppRole> existing = existingRoles("read:home");
		seedRoles(headOffice().withProperty("paymentmethod.enabled", "false"), true, existing);
		assertTrue(Collections.disjoint(rights, existing.get("ADMIN").getPermissions()));
		seedRoles(on, true, existing);
		assertTrue(existing.get("ADMIN").getPermissions().containsAll(rights));
		Set<String> store = seedRoles(new MockEnvironment(), true, Collections.emptyMap()).get("ADMIN").getPermissions();
		assertTrue(store.contains("write:admin-payment-methods"));
		assertFalse(store.contains("read:admin-headoffice-payment-methods"));
	}

	@Test
	@DisplayName("3.12.0: the two rights of the settings of the stores given to a head office's ADMIN unless"
			+ " storesettings.enabled=false; never on a store")
	void settingsOfTheStores() throws Exception {
		List<String> rights = java.util.Arrays.asList("read:admin-headoffice-store-settings", "write:admin-headoffice-store-settings");
		Map<String, AppRole> existing = existingRoles("read:home");
		seedRoles(headOffice().withProperty("storesettings.enabled", "false"), true, existing);
		assertTrue(Collections.disjoint(rights, existing.get("ADMIN").getPermissions()));
		seedRoles(headOffice(), true, existing); // 3.14.0: without the line too
		assertTrue(existing.get("ADMIN").getPermissions().containsAll(rights));
		assertTrue(Collections.disjoint(rights, seedRoles(new MockEnvironment().withProperty("storesettings.enabled", "true"), true,
				Collections.emptyMap()).get("ADMIN").getPermissions()));
	}

	@Test
	@DisplayName("3.14.0: the two rights of the ERP jobs of the stores given to a head office's ADMIN only with storejobs.enabled=true;"
			+ " never on a store")
	void erpJobsOfTheStores() throws Exception {
		List<String> rights = java.util.Arrays.asList("read:admin-headoffice-store-jobs", "write:admin-headoffice-store-jobs");
		Map<String, AppRole> existing = existingRoles("read:home");
		seedRoles(headOffice(), true, existing);
		assertTrue(Collections.disjoint(rights, existing.get("ADMIN").getPermissions()));
		seedRoles(headOffice().withProperty("storejobs.enabled", "true"), true, existing);
		assertTrue(existing.get("ADMIN").getPermissions().containsAll(rights));
		assertTrue(Collections.disjoint(rights, seedRoles(new MockEnvironment().withProperty("storejobs.enabled", "true"), true,
				Collections.emptyMap()).get("ADMIN").getPermissions()));
	}

	@Test
	@DisplayName("3.13.0: the two rights of the company information of the stores given to a head office's ADMIN only with"
			+ " companyinfo.enabled=true; never on a store")
	void companyInformationOfTheStores() throws Exception {
		List<String> rights = java.util.Arrays.asList("read:admin-headoffice-store-company-info",
				"write:admin-headoffice-store-company-info");
		Map<String, AppRole> existing = existingRoles("read:home");
		seedRoles(headOffice(), true, existing);
		assertTrue(Collections.disjoint(rights, existing.get("ADMIN").getPermissions()));
		seedRoles(headOffice().withProperty("companyinfo.enabled", "true"), true, existing);
		assertTrue(existing.get("ADMIN").getPermissions().containsAll(rights));
		assertTrue(Collections.disjoint(rights, seedRoles(new MockEnvironment().withProperty("companyinfo.enabled", "true"), true,
				Collections.emptyMap()).get("ADMIN").getPermissions()));
	}

	@Test
	@DisplayName("3.12.0: the two rights of the sellers of the stores given to a head office's ADMIN unless seller.enabled=false;"
			+ " never on a store")
	void sellersOfTheStores() throws Exception {
		List<String> rights = java.util.Arrays.asList("read:admin-headoffice-sellers", "write:admin-headoffice-sellers");
		Map<String, AppRole> existing = existingRoles("read:home");
		seedRoles(headOffice().withProperty("seller.enabled", "false"), true, existing);
		assertTrue(Collections.disjoint(rights, existing.get("ADMIN").getPermissions()));
		seedRoles(headOffice(), true, existing); // 3.14.0: without the line too
		assertTrue(existing.get("ADMIN").getPermissions().containsAll(rights));
		assertTrue(Collections.disjoint(rights, seedRoles(new MockEnvironment().withProperty("seller.enabled", "true"), true,
				Collections.emptyMap()).get("ADMIN").getPermissions()));
	}

	@Test
	@DisplayName("3.13.0: the two rights of the users of the stores given to a head office's ADMIN only with user.enabled=true; never on"
			+ " a store")
	void usersOfTheStores() throws Exception {
		java.util.Set<String> rights = com.digithink.zsretail.core.storeuser.StoreUserSettings.HEAD_OFFICE_PERMISSIONS;
		Map<String, AppRole> existing = existingRoles("read:home");
		seedRoles(headOffice(), true, existing);
		assertTrue(Collections.disjoint(rights, existing.get("ADMIN").getPermissions()));
		seedRoles(headOffice().withProperty("user.enabled", "true"), true, existing);
		assertTrue(existing.get("ADMIN").getPermissions().containsAll(rights));
		assertTrue(Collections.disjoint(rights, seedRoles(new MockEnvironment().withProperty("user.enabled", "true"), true,
				Collections.emptyMap()).get("ADMIN").getPermissions()));
	}

	/** The usernames initUsers() saves on a new database of this mode, the roles already seeded by ensureDefaultRoles(). */
	private static List<String> seedUsers(MockEnvironment env, boolean standalone) throws Exception {
		Map<String, AppRole> roles = seedRoles(env, standalone, Collections.emptyMap());
		ApplicationModeService mode = new ApplicationModeService();
		inject(mode, ApplicationModeService.class, "environment", env);
		Method initOwnership = ApplicationModeService.class.getDeclaredMethod("initOwnership");
		initOwnership.setAccessible(true);
		initOwnership.invoke(mode);
		List<String> usernames = new ArrayList<>();
		AppRoleRepository roleRepository = stub(AppRoleRepository.class,
				(method, args) -> "findByName".equals(method) ? Optional.ofNullable(roles.get(args[0])) : UNHANDLED);
		UserAccountRepository users = stub(UserAccountRepository.class, (method, args) -> {
			if ("save".equals(method)) {
				usernames.add(((com.digithink.zsretail.core.model.UserAccount) args[0]).getUsername());
				return args[0];
			}
			return UNHANDLED;
		});
		ZZDataInitializer initializer = new ZZDataInitializer();
		inject(initializer, ZZDataInitializer.class, "appRoleRepository", roleRepository);
		inject(initializer, ZZDataInitializer.class, "userRepository", users);
		inject(initializer, ZZDataInitializer.class, "applicationModeService", mode);
		inject(initializer, ZZDataInitializer.class, "passwordEncoder",
				org.springframework.security.crypto.password.NoOpPasswordEncoder.getInstance());
		Method initUsers = ZZDataInitializer.class.getDeclaredMethod("initUsers");
		initUsers.setAccessible(true);
		initUsers.invoke(initializer);
		return usernames;
	}

	@Test
	@DisplayName("New database: the admin user only, on a head office (2.2) and on a store (3.12.0)")
	void defaultUsers() throws Exception {
		assertEquals(Collections.singletonList("admin"), seedUsers(headOffice(), true));
		for (boolean[] flags : STORE_PROFILES) {
			assertEquals(Collections.singletonList("admin"), seedUsers(new MockEnvironment(), flags[0]));
		}
	}

	private static AppRole roleWith(Set<String> permissions) {
		AppRole role = new AppRole("ROLE", "ROLE", false);
		role.setPermissions(new HashSet<>(permissions));
		return role;
	}

	@Test
	@DisplayName("Stores (standalone and ERP profiles): ADMIN gets today's set plus read:cashier-interface (and the inventory count pages without an ERP), the other roles exactly today's sets, no Network permission")
	void storesSeedAsToday() throws Exception {
		for (boolean[] flags : STORE_PROFILES) {
			Map<String, AppRole> roles = seedRoles(new MockEnvironment(), flags[0],
					Collections.emptyMap());

			assertEquals(storeAdminPermissions(flags[0]), roles.get("ADMIN").getPermissions());
			assertEquals(staticSet("RESPONSIBLE_PERMISSIONS"), roles.get("RESPONSIBLE").getPermissions());
			assertEquals(staticSet("POS_PERMISSIONS"), roles.get("POS_USER").getPermissions());
			for (AppRole role : roles.values()) {
				assertFalse(hasHeadOfficePermission(role), role.getName());
			}
		}
	}

	@Test
	@DisplayName("Step C (3.1.0), new store database: every role holds the five till rights, the cashier's too; a head office"
			+ " none (no till); ADMIN_PERMISSIONS does not carry them (the head office starts from it)")
	void tillRightsOnEveryRoleOfANewStore() throws Exception {
		for (boolean[] flags : STORE_PROFILES) {
			Map<String, AppRole> roles = seedRoles(new MockEnvironment(), flags[0], Collections.emptyMap());
			for (String name : new String[] { "ADMIN", "RESPONSIBLE", "POS_USER" }) {
				assertTrue(roles.get(name).getPermissions().containsAll(TILL_RIGHTS), name);
			}
		}
		assertEquals(TILL_RIGHTS, staticSet("TILL_PERMISSIONS"), "the keys of BadgePermission");
		Map<String, AppRole> headOffice = seedRoles(headOffice(), true, Collections.emptyMap());
		assertTrue(Collections.disjoint(TILL_RIGHTS, headOffice.get("ADMIN").getPermissions()), "head office ADMIN");
		assertTrue(Collections.disjoint(TILL_RIGHTS, staticSet("ADMIN_PERMISSIONS")));
		assertTrue(Collections.disjoint(TILL_RIGHTS, staticSet("HEAD_OFFICE_ADMIN_PERMISSIONS")));
	}

	/** 3.2.0, POS machines step 5: the right to record a cash movement at the till. */
	private static final String CASH_MOVEMENT = "till:cash-movement";

	/** 3.9.0, "passation de caisse" step 3: open the session of a POS machine. */
	private static final String OPEN_MACHINE_SESSION = "write:open-machine-session";

	@Test
	@DisplayName("3.9.0: write:open-machine-session on ADMIN and RESPONSIBLE of a new store, never POS_USER; ADMIN of a store"
			+ " of before at the start, its RESPONSIBLE by the script only; never on a head office")
	void openMachineSessionRight() throws Exception {
		for (boolean[] flags : STORE_PROFILES) {
			Map<String, AppRole> roles = seedRoles(new MockEnvironment(), flags[0], Collections.emptyMap());
			assertTrue(roles.get("ADMIN").getPermissions().contains(OPEN_MACHINE_SESSION));
			assertTrue(roles.get("RESPONSIBLE").getPermissions().contains(OPEN_MACHINE_SESSION));
			assertFalse(roles.get("POS_USER").getPermissions().contains(OPEN_MACHINE_SESSION));
		}
		Map<String, AppRole> before = existingRoles("read:home");
		seedRoles(new MockEnvironment(), false, before, new ArrayList<>());
		assertTrue(before.get("ADMIN").getPermissions().contains(OPEN_MACHINE_SESSION));
		assertFalse(before.get("RESPONSIBLE").getPermissions().contains(OPEN_MACHINE_SESSION));
		Map<String, AppRole> headOffice = seedRoles(headOffice(), true, Collections.emptyMap());
		assertFalse(headOffice.get("ADMIN").getPermissions().contains(OPEN_MACHINE_SESSION));
	}

	@Test
	@DisplayName("3.2.0, step 5: till:cash-movement on ADMIN and RESPONSIBLE of a new store, never POS_USER; ADMIN of a store"
			+ " of before gets it at the start; never on a head office")
	void cashMovementRight() throws Exception {
		assertEquals(Collections.singleton(CASH_MOVEMENT), staticSet("CASH_MOVEMENT_PERMISSIONS"));
		assertFalse(TILL_RIGHTS.contains(CASH_MOVEMENT), "not one of the five of step C");
		for (boolean[] flags : STORE_PROFILES) {
			Map<String, AppRole> roles = seedRoles(new MockEnvironment(), flags[0], Collections.emptyMap());
			assertTrue(roles.get("ADMIN").getPermissions().contains(CASH_MOVEMENT));
			assertTrue(roles.get("RESPONSIBLE").getPermissions().contains(CASH_MOVEMENT));
			assertFalse(roles.get("POS_USER").getPermissions().contains(CASH_MOVEMENT), "a cashier asks a badge");
		}
		Map<String, AppRole> before = existingRoles("read:home");
		seedRoles(new MockEnvironment(), false, before, new ArrayList<>());
		assertTrue(before.get("ADMIN").getPermissions().contains(CASH_MOVEMENT), "ADMIN of before, at the start");
		Map<String, AppRole> headOffice = seedRoles(headOffice(), true, Collections.emptyMap());
		assertFalse(headOffice.get("ADMIN").getPermissions().contains(CASH_MOVEMENT), "head office");
	}

	private static final String RETURN_WITH_GIFT = "till:return-with-gift";

	@Test
	@DisplayName("3.12.0, the linked offers: till:return-with-gift on ADMIN and RESPONSIBLE of a new store, never POS_USER; no role"
			+ " gets it at a start (taken away, it stays away); never on a head office; the script gives it once to the roles of before")
	void returnWithGiftRight() throws Exception {
		assertEquals(Collections.singleton(RETURN_WITH_GIFT), staticSet("GIFT_RETURN_PERMISSIONS"));
		assertFalse(TILL_RIGHTS.contains(RETURN_WITH_GIFT), "not one of the five of step C");
		for (boolean[] flags : STORE_PROFILES) {
			for (MockEnvironment env : new MockEnvironment[] { new MockEnvironment(), // whatever promotion.new-offers.enabled says
					new MockEnvironment().withProperty("promotion.new-offers.enabled", "false"),
					new MockEnvironment().withProperty("promotion.new-offers.enabled", "true") }) {
				Map<String, AppRole> roles = seedRoles(env, flags[0], Collections.emptyMap());
				assertTrue(roles.get("ADMIN").getPermissions().contains(RETURN_WITH_GIFT));
				assertTrue(roles.get("RESPONSIBLE").getPermissions().contains(RETURN_WITH_GIFT));
				assertFalse(roles.get("POS_USER").getPermissions().contains(RETURN_WITH_GIFT), "a cashier asks a badge");
			}
		}
		Map<String, AppRole> before = existingRoles("read:home");
		seedRoles(new MockEnvironment(), false, before, new ArrayList<>());
		assertFalse(before.get("ADMIN").getPermissions().contains(RETURN_WITH_GIFT), "ADMIN of before: the script, once");
		assertFalse(before.get("RESPONSIBLE").getPermissions().contains(RETURN_WITH_GIFT), "RESPONSIBLE of before: the script");
		Map<String, AppRole> headOffice = seedRoles(headOffice(), true, Collections.emptyMap());
		assertFalse(headOffice.get("ADMIN").getPermissions().contains(RETURN_WITH_GIFT), "head office");

		String section = com.digithink.zsretail.core.model.PromotionTargetsScriptTest.section("3.12.0", "return-with-gift-right");
		assertTrue(section.contains("else if exists (select 1 from sys.extended_properties where class = 0 and name ="
				+ " n'zsretail.return-with-gift-right') or exists (select 1 from app_role_permission where permission_key ="
				+ " n'till:return-with-gift')"), section);
		assertTrue(section.contains("insert into app_role_permission (role_id, permission_key) select r.id, n'till:return-with-gift'"
				+ " from app_role r where r.name in (n'admin', n'responsible')"), section);
		assertTrue(section.contains("exec sys.sp_addextendedproperty @name = n'zsretail.return-with-gift-right'"), section);
	}

	/** 3.6.0 (ZEN): removing a cart line, emptying the cart. */
	private static final Set<String> CART_RIGHTS = new HashSet<>(
			java.util.Arrays.asList("till:remove-line", "till:empty-cart"));

	@Test
	@DisplayName("3.6.0: till:remove-line and till:empty-cart on every role of a new store, the cashier's too; ADMIN of a"
			+ " store of before gets them at the start, the other roles of before do not (the script gives them); never"
			+ " on a head office")
	void cartRights() throws Exception {
		assertEquals(CART_RIGHTS, staticSet("CART_PERMISSIONS"), "the keys of BadgePermission.CART");
		assertTrue(Collections.disjoint(CART_RIGHTS, TILL_RIGHTS), "not among the five of step C (no migration)");
		for (boolean[] flags : STORE_PROFILES) {
			Map<String, AppRole> roles = seedRoles(new MockEnvironment(), flags[0], Collections.emptyMap());
			for (String name : new String[] { "ADMIN", "RESPONSIBLE", "POS_USER" }) {
				assertTrue(roles.get(name).getPermissions().containsAll(CART_RIGHTS), name);
			}
		}
		Map<String, AppRole> before = existingRoles("read:home");
		seedRoles(new MockEnvironment(), false, before, new ArrayList<>());
		assertTrue(before.get("ADMIN").getPermissions().containsAll(CART_RIGHTS), "ADMIN of before, at the start");
		for (String name : new String[] { "RESPONSIBLE", "POS_USER" }) {
			assertTrue(Collections.disjoint(CART_RIGHTS, before.get(name).getPermissions()),
					name + " of before: only db/3.6.0/update.sql gives them");
		}
		Map<String, AppRole> headOffice = seedRoles(headOffice(), true, Collections.emptyMap());
		assertTrue(Collections.disjoint(CART_RIGHTS, headOffice.get("ADMIN").getPermissions()), "head office");
		assertTrue(Collections.disjoint(CART_RIGHTS, staticSet("ADMIN_PERMISSIONS")));
		assertTrue(Collections.disjoint(CART_RIGHTS, staticSet("HEAD_OFFICE_ADMIN_PERMISSIONS")));
	}

	/** 3.9.1 (ZEN): a return in cash, a return as a voucher. */
	private static final Set<String> RETURN_TYPE_RIGHTS = new HashSet<>(
			java.util.Arrays.asList("till:cash-refund", "till:issue-return-voucher"));

	@Test
	@DisplayName("3.9.1: till:cash-refund and till:issue-return-voucher on every role of a new store (all hold till:make-return);"
			+ " no role of before gets them at a start, ADMIN neither (the script gives them once); never on a head office")
	void returnTypeRights() throws Exception {
		assertEquals(RETURN_TYPE_RIGHTS, staticSet("RETURN_TYPE_PERMISSIONS"), "the keys of BadgePermission.RETURN_TYPES");
		assertTrue(Collections.disjoint(RETURN_TYPE_RIGHTS, TILL_RIGHTS), "not among the five of step C");
		for (boolean[] flags : STORE_PROFILES) {
			Map<String, AppRole> roles = seedRoles(new MockEnvironment(), flags[0], Collections.emptyMap());
			for (String name : new String[] { "ADMIN", "RESPONSIBLE", "POS_USER" }) {
				assertTrue(roles.get(name).getPermissions().containsAll(RETURN_TYPE_RIGHTS), name);
				assertTrue(roles.get(name).getPermissions().contains("till:make-return"), name);
			}
		}
		Map<String, AppRole> before = existingRoles("read:home");
		seedRoles(new MockEnvironment(), false, before, new ArrayList<>());
		for (String name : new String[] { "ADMIN", "RESPONSIBLE", "POS_USER" }) {
			assertTrue(Collections.disjoint(RETURN_TYPE_RIGHTS, before.get(name).getPermissions()), name + " of before");
		}
		Map<String, AppRole> headOffice = seedRoles(headOffice(), true, Collections.emptyMap());
		assertTrue(Collections.disjoint(RETURN_TYPE_RIGHTS, headOffice.get("ADMIN").getPermissions()), "head office");
	}

	@Test
	@DisplayName("Store linked to a head office (headoffice.url): ADMIN gets today's permissions plus read:admin-holink-status; other roles as today")
	void linkedStoreAdminGetsHeadOfficeLink() throws Exception {
		MockEnvironment linked = new MockEnvironment()
				.withProperty("headoffice.url", "http://localhost:888/zsretail/api")
				.withProperty("headoffice.api-key", "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_abcde");
		for (boolean[] flags : STORE_PROFILES) {
			Map<String, AppRole> roles = seedRoles(linked, flags[0], Collections.emptyMap());

			Set<String> expected = storeAdminPermissions(flags[0]);
			expected.add("read:admin-holink-status");
			assertEquals(expected, roles.get("ADMIN").getPermissions());
			assertEquals(staticSet("RESPONSIBLE_PERMISSIONS"), roles.get("RESPONSIBLE").getPermissions());
			assertEquals(staticSet("POS_PERMISSIONS"), roles.get("POS_USER").getPermissions());
			assertFalse(hasHeadOfficePermission(roles.get("ADMIN")));
		}
		Map<String, AppRole> headOffice = seedRoles(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE"), true, Collections.emptyMap());
		assertFalse(headOffice.get("ADMIN").getPermissions().contains("read:admin-holink-status"));
		assertFalse(staticSet("ADMIN_PERMISSIONS").contains("read:admin-holink-status"), "store set untouched");
	}

	/** The three roles already in the database, ADMIN with {@code adminPermissions}, the others with read:home. */
	private static Map<String, AppRole> existingRoles(String... adminPermissions) {
		Map<String, AppRole> existing = new LinkedHashMap<>();
		for (String name : new String[] { "ADMIN", "RESPONSIBLE", "POS_USER" }) {
			AppRole role = new AppRole(name, name, "POS_USER".equals(name));
			role.setPermissions(new HashSet<>("ADMIN".equals(name) ? java.util.Arrays.asList(adminPermissions)
					: Collections.singleton("read:home")));
			existing.put(name, role);
		}
		return existing;
	}

	@Test
	@DisplayName("Head office with existing roles: ADMIN receives the missing head office permissions once, keeps the others; other roles untouched")
	void headOfficeExistingAdminToppedUp() throws Exception {
		// A head office database created at task 1.2: ADMIN has the Network menu and Stores permissions
		Map<String, AppRole> existing = existingRoles("read:home", "read:admin-headoffice", "read:admin-headoffice-stores");

		List<String> saves = new ArrayList<>();
		seedRoles(headOffice(), true, existing, saves);

		assertEquals(Collections.singletonList("ADMIN"), saves);
		Set<String> expected = new HashSet<>(HEAD_OFFICE_PERMISSIONS);
		expected.addAll(ON_BY_DEFAULT);
		expected.addAll(COST);
		expected.add("write:admin-ticket-templates"); // 3.5.0, step 5
		expected.add("write:admin-loyalty-import"); // 3.7.0, loyalty members step 2b, topped up at the start
		expected.add("write:admin-headoffice-voucher-holds"); // 3.7.0, exchange 3f, topped up at the start
		expected.add("write:admin-loyalty-levels-run"); // 3.8.0, loyalty levels B5, topped up at the start
		expected.add("read:home");
		expected.add("read:admin-headoffice");
		assertEquals(expected, existing.get("ADMIN").getPermissions(), "nothing removed");
		assertEquals(Collections.singleton("read:home"), existing.get("RESPONSIBLE").getPermissions());
		assertEquals(Collections.singleton("read:home"), existing.get("POS_USER").getPermissions());

		// Next start: nothing is missing, nothing is saved
		List<String> nextSaves = new ArrayList<>();
		seedRoles(headOffice(), true, existing, nextSaves);
		assertTrue(nextSaves.isEmpty(), "saved: " + nextSaves);
		assertEquals(expected, existing.get("ADMIN").getPermissions());
	}

	/** The Licence page of a store (the licence upload, also while the licence is blocked). */
	private static final String LICENSE = "read:admin-license";

	/** 3.2.0, step 7: the scanned tickets taken, a page of every store, given to ADMIN at every start. */
	private static final Set<String> SCANNED_TICKETS = Collections.singleton("read:admin-scanned-tickets");

	/** 3.2.0: the POS machines page, every store, given to ADMIN at every start (the key keeps its 3.1.0 name). */
	private static final Set<String> POS_MACHINES = Collections.singleton("read:admin-rfid-pos-machines");
	/** 3.4.0, event log step 6: the Journal page, ADMIN of every store (module on or off), never a head office. */
	private static final Set<String> EVENT_LOG = new HashSet<>(java.util.Arrays.asList("read:admin-event-log",
			"delete:admin-event-log")); // step 8: the cleanup button
	/** 3.5.0, ticket templates step 2: the page "Modèles de tickets" and its save, every store. */
	private static final Set<String> TICKET_TEMPLATES = new HashSet<>(java.util.Arrays.asList("read:admin-ticket-templates",
			"write:admin-ticket-templates"));

	@Test
	@DisplayName("Licence page: ADMIN of a new store has it, and of a new head office the head office one; a store and a head office"
			+ " of before (EMTOP, Happyness) get it at their first start, without anything else changed")
	void licensePageGivenToAdmin() throws Exception {
		assertTrue(staticSet("ADMIN_PERMISSIONS").contains(LICENSE), "new store database");
		assertTrue(staticSet("HEAD_OFFICE_ADMIN_PERMISSIONS").contains("read:admin-headoffice-license"), "new head office database");
		assertFalse(staticSet("RESPONSIBLE_PERMISSIONS").contains(LICENSE), "an admin page");

		// A store of before (ERP profile, as EMTOP): its ADMIN role has company information but no Licence page
		Map<String, AppRole> store = existingRoles("read:home", "read:admin-company-information");
		List<String> saves = new ArrayList<>();
		seedRoles(new MockEnvironment(), false, store, saves);
		assertEquals(Collections.singletonList("ADMIN"), saves);
		Set<String> before = new HashSet<>(java.util.Arrays.asList("read:home", "read:admin-company-information", LICENSE));
		before.addAll(API_CHECKED);
		before.addAll(SET_DEFAULT); // 3.12.0
		before.addAll(SCANNED_TICKETS);
		before.addAll(POS_MACHINES);
		before.addAll(EVENT_LOG); // 3.4.0, event log step 6: the Journal page, every store
		before.addAll(TICKET_TEMPLATES); // 3.5.0, ticket templates step 2: the page, every store
		before.add(CASH_MOVEMENT); // 3.2.0, step 5: given to ADMIN at each start
		before.add(OPEN_MACHINE_SESSION); // 3.9.0, "passation de caisse"
		before.addAll(CART_RIGHTS); // 3.6.0: the cart rights, given to ADMIN at each start
		assertEquals(before, store.get("ADMIN").getPermissions());

		// A head office of before (as Happyness): read:admin-headoffice-license with the other missing head office pages
		Map<String, AppRole> headOffice = existingRoles("read:home", "read:admin-headoffice-company-information");
		seedRoles(headOffice(), false, headOffice, new ArrayList<>());
		assertTrue(headOffice.get("ADMIN").getPermissions().contains("read:admin-headoffice-license"));
	}

	/**
	 * 3.1.2: the keys the API checks on the users and on saving the company information; 3.2.0: on the roles' writes;
	 * 3.7.0: the Data import's preview and import.
	 */
	private static final Set<String> API_CHECKED = new HashSet<>(java.util.Arrays.asList("read:admin-users", "write:admin-users",
			"delete:admin-users", "read:admin-company-information", "write:admin-company-information", "write:admin-roles",
			"delete:admin-roles", "read:prepare-invoice", "read:admin-data-import", "write:admin-data-import",
			"write:admin-loyalty-levels-run", // 3.8.0, loyalty levels B5
			"read:admin-general-setup")); // 3.12.0, the writes of GeneralSetupAPI

	/** 3.12.0: "set as default" of a location, of a customer. */
	private static final Set<String> SET_DEFAULT = new HashSet<>(
			java.util.Arrays.asList("read:admin-locations", "write:admin-customers"));

	@Test
	@DisplayName("3.1.2: the keys the API checks reach the ADMIN of a store of before at its start, once, so no administrator is"
			+ " locked out; other roles untouched; a head office has its own keys")
	void apiCheckedKeysGivenToAdmin() throws Exception {
		assertEquals(API_CHECKED, staticSet("API_CHECKED_ADMIN_PERMISSIONS"));
		assertTrue(staticSet("ADMIN_PERMISSIONS").containsAll(API_CHECKED), "new store database");
		assertTrue(Collections.disjoint(API_CHECKED, staticSet("RESPONSIBLE_PERMISSIONS")), "never the responsible");
		assertTrue(Collections.disjoint(API_CHECKED, staticSet("POS_PERMISSIONS")), "never the cashier");
		assertTrue(staticSet("HEAD_OFFICE_ADMIN_PERMISSIONS").containsAll(java.util.Arrays.asList("read:admin-headoffice-users",
				"read:admin-headoffice-company-information")), "a head office's own keys");

		Map<String, AppRole> before = existingRoles("read:home");
		List<String> saves = new ArrayList<>();
		seedRoles(new MockEnvironment(), false, before, saves);
		assertEquals(Collections.singletonList("ADMIN"), saves);
		assertTrue(before.get("ADMIN").getPermissions().containsAll(API_CHECKED));
		assertEquals(Collections.singleton("read:home"), before.get("RESPONSIBLE").getPermissions());
		assertEquals(Collections.singleton("read:home"), before.get("POS_USER").getPermissions());

		List<String> nextStart = new ArrayList<>();
		seedRoles(new MockEnvironment(), false, before, nextStart);
		assertTrue(nextStart.isEmpty(), "once, saved: " + nextStart);
	}

	/** 3.3.0: the Communication page, ADMIN of a store where the messages are made and sent only. */
	private static final Set<String> COMMUNICATION = new HashSet<>(java.util.Arrays.asList("read:admin-communication",
			"write:admin-communication", "write:admin-communication-campaigns")); // step 8a: the right to launch

	@Test
	@DisplayName("3.3.0, communication step 4: ADMIN of a new store with the module on (loyalty here) has the page; a store"
			+ " of before gets it at its start, once; step 6: ADMIN of a head office with the module on too; module off, loyalty"
			+ " from the head office: nothing")
	void communicationPageGivenToAdmin() throws Exception {
		assertEquals(COMMUNICATION, staticSet("COMMUNICATION_ADMIN_PERMISSIONS"));
		MockEnvironment on = new MockEnvironment().withProperty("communication.enabled", "true");
		for (boolean[] flags : STORE_PROFILES) {
			Map<String, AppRole> roles = seedRoles(on, flags[0], Collections.emptyMap());
			Set<String> expected = storeAdminPermissions(flags[0]);
			expected.addAll(COMMUNICATION);
			assertEquals(expected, roles.get("ADMIN").getPermissions(), "new database, module on");
			assertTrue(Collections.disjoint(COMMUNICATION, roles.get("RESPONSIBLE").getPermissions()));
			assertTrue(Collections.disjoint(COMMUNICATION, roles.get("POS_USER").getPermissions()));
			assertEquals(storeAdminPermissions(flags[0]), seedRoles(new MockEnvironment(), flags[0],
					Collections.emptyMap()).get("ADMIN").getPermissions(), "new database, module off");
		}
		MockEnvironment loyaltyUp = new MockEnvironment().withProperty("communication.enabled", "true")
				.withProperty("ownership.loyalty", "HEAD_OFFICE").withProperty("headoffice.url", "http://ho:888/zsretail/api")
				.withProperty("headoffice.api-key", "k");
		assertTrue(Collections.disjoint(COMMUNICATION, seedRoles(loyaltyUp, false, Collections.emptyMap()).get("ADMIN")
				.getPermissions()), "loyalty from the head office: not sent here");
		Map<String, AppRole> headOffice = seedRoles(headOffice().withProperty("communication.enabled", "true"), false,
				Collections.emptyMap());
		// Step 6: the head office owns the loyalty, it sends: its ADMIN has the page, nobody else
		assertTrue(headOffice.get("ADMIN").getPermissions().containsAll(COMMUNICATION), "head office, module on");
		headOffice.forEach((name, role) -> {
			if (!"ADMIN".equals(name)) {
				assertTrue(Collections.disjoint(COMMUNICATION, role.getPermissions()), "head office " + name);
			}
		});
		assertTrue(Collections.disjoint(COMMUNICATION, seedRoles(headOffice(), false, Collections.emptyMap()).get("ADMIN")
				.getPermissions()), "head office, module off");

		// A store of before, the module turned on: ADMIN gets the page at its start, once
		Map<String, AppRole> existing = existingRoles("read:home", LICENSE);
		List<String> saves = new ArrayList<>();
		seedRoles(on, false, existing, saves);
		assertEquals(Collections.singletonList("ADMIN"), saves);
		assertTrue(existing.get("ADMIN").getPermissions().containsAll(COMMUNICATION));
		List<String> nextStart = new ArrayList<>();
		seedRoles(on, false, existing, nextStart);
		assertTrue(nextStart.isEmpty(), "next start, saved: " + nextStart);
	}

	/** 3.6.0: the Conventions pages, ADMIN where the conventions are managed (a head office, a store owning its promotions). */
	private static final Set<String> CONVENTIONS = new HashSet<>(java.util.Arrays.asList("read:admin-conventions",
			"write:admin-conventions"));

	@Test
	@DisplayName("3.6.0, conventions part B3: ADMIN of a new store or head office with the module on has the two rights (the"
			+ " same keys); a database of before gets them at its start, once; module off, or a store whose promotions are"
			+ " the head office's: nothing; never another role")
	void conventionRightsGivenToAdmin() throws Exception {
		assertEquals(CONVENTIONS, staticSet("CONVENTION_ADMIN_PERMISSIONS"));
		MockEnvironment on = new MockEnvironment().withProperty("convention.enabled", "true");
		for (boolean[] flags : STORE_PROFILES) {
			Map<String, AppRole> roles = seedRoles(on, flags[0], Collections.emptyMap());
			Set<String> expected = storeAdminPermissions(flags[0]);
			expected.addAll(CONVENTIONS);
			assertEquals(expected, roles.get("ADMIN").getPermissions(), "new store, module on");
			assertTrue(Collections.disjoint(CONVENTIONS, roles.get("RESPONSIBLE").getPermissions()));
			assertTrue(Collections.disjoint(CONVENTIONS, roles.get("POS_USER").getPermissions()));
			assertEquals(storeAdminPermissions(flags[0]), seedRoles(new MockEnvironment().withProperty("convention.enabled",
					"yes"), flags[0], Collections.emptyMap()).get("ADMIN").getPermissions(), "a wrong value: off");
		}
		MockEnvironment promotionsUp = new MockEnvironment().withProperty("convention.enabled", "true")
				.withProperty("ownership.promotions", "HEAD_OFFICE").withProperty("headoffice.url", "http://ho:888/zsretail/api")
				.withProperty("headoffice.api-key", "k");
		// 3.6.0, step 6, A1 (decision 17): promotions from the head office, the conventions too: ADMIN reads them only
		Map<String, AppRole> readOnly = seedRoles(promotionsUp, false, Collections.emptyMap());
		assertTrue(readOnly.get("ADMIN").getPermissions().contains("read:admin-conventions"), "the read-only pages");
		assertFalse(readOnly.get("ADMIN").getPermissions().contains("write:admin-conventions"), "never the write key");
		assertTrue(Collections.disjoint(CONVENTIONS, readOnly.get("RESPONSIBLE").getPermissions()));
		assertTrue(Collections.disjoint(CONVENTIONS, readOnly.get("POS_USER").getPermissions()));
		assertTrue(Collections.disjoint(CONVENTIONS, seedRoles(new MockEnvironment()
				.withProperty("ownership.promotions", "HEAD_OFFICE").withProperty("headoffice.url", "http://ho:888/zsretail/api")
				.withProperty("headoffice.api-key", "k"), false, Collections.emptyMap()).get("ADMIN").getPermissions()),
				"promotions from the head office, the module off: nothing");
		Map<String, AppRole> storeOfBefore = existingRoles("read:home", LICENSE);
		seedRoles(promotionsUp, false, storeOfBefore);
		assertTrue(storeOfBefore.get("ADMIN").getPermissions().contains("read:admin-conventions"), "a store of before");
		assertFalse(storeOfBefore.get("ADMIN").getPermissions().contains("write:admin-conventions"));
		assertEquals(Collections.singleton("read:admin-conventions"), staticSet("CONVENTION_READ_PERMISSIONS"));
		Map<String, AppRole> headOffice = seedRoles(headOffice().withProperty("convention.enabled", "true"), false,
				Collections.emptyMap());
		assertTrue(headOffice.get("ADMIN").getPermissions().containsAll(CONVENTIONS), "head office, module on");
		assertTrue(Collections.disjoint(CONVENTIONS, seedRoles(headOffice(), false, Collections.emptyMap()).get("ADMIN")
				.getPermissions()), "head office, module off");

		// A store of before, the module turned on: ADMIN gets them at its start, once
		Map<String, AppRole> existing = existingRoles("read:home", LICENSE);
		List<String> saves = new ArrayList<>();
		seedRoles(on, false, existing, saves);
		assertEquals(Collections.singletonList("ADMIN"), saves);
		assertTrue(existing.get("ADMIN").getPermissions().containsAll(CONVENTIONS));
		assertTrue(Collections.disjoint(CONVENTIONS, existing.get("RESPONSIBLE").getPermissions()));
		List<String> nextStart = new ArrayList<>();
		seedRoles(on, false, existing, nextStart);
		assertTrue(nextStart.isEmpty(), "next start, saved: " + nextStart);
		// A head office of before
		Map<String, AppRole> existingHeadOffice = existingRoles("read:home");
		seedRoles(headOffice().withProperty("convention.enabled", "true"), false, existingHeadOffice);
		assertTrue(existingHeadOffice.get("ADMIN").getPermissions().containsAll(CONVENTIONS));
	}

	@Test
	@DisplayName("3.7.0, sellers: ADMIN of a new store with seller.enabled=true has the Sellers page (read and write) and its report; a"
			+ " store of before gets them at its start, once; off, a wrong value or a head office: nothing; never another role")
	void sellerRightsGivenToAdmin() throws Exception {
		Set<String> sellers = new HashSet<>(java.util.Arrays.asList("read:admin-sellers", "write:admin-sellers",
				"read:admin-report-sellers")); // B7: the report per seller
		assertEquals(sellers, com.digithink.zsretail.core.seller.SellerSettings.ADMIN_PERMISSIONS);
		MockEnvironment on = new MockEnvironment().withProperty("seller.enabled", "true");
		for (boolean[] flags : STORE_PROFILES) {
			Map<String, AppRole> roles = seedRoles(on, flags[0], Collections.emptyMap());
			Set<String> expected = storeAdminPermissions(flags[0]);
			expected.addAll(sellers);
			assertEquals(expected, roles.get("ADMIN").getPermissions(), "new store, module on");
			assertTrue(Collections.disjoint(sellers, roles.get("RESPONSIBLE").getPermissions()));
			assertTrue(Collections.disjoint(sellers, roles.get("POS_USER").getPermissions()));
			assertEquals(storeAdminPermissions(flags[0]), seedRoles(new MockEnvironment().withProperty("seller.enabled",
					"yes"), flags[0], Collections.emptyMap()).get("ADMIN").getPermissions(), "a wrong value: off");
		}
		assertTrue(Collections.disjoint(sellers, seedRoles(headOffice().withProperty("seller.enabled", "true"), false,
				Collections.emptyMap()).get("ADMIN").getPermissions()), "a head office never sells");
		Map<String, AppRole> existing = existingRoles("read:home", LICENSE);
		List<String> saves = new ArrayList<>();
		seedRoles(on, false, existing, saves);
		assertEquals(Collections.singletonList("ADMIN"), saves);
		assertTrue(existing.get("ADMIN").getPermissions().containsAll(sellers), "a store of before, the module turned on");
		List<String> nextStart = new ArrayList<>();
		seedRoles(on, false, existing, nextStart);
		assertTrue(nextStart.isEmpty(), "next start, saved: " + nextStart);
	}

	/** The RFID pages (readers, tags, tag assignment): ADMIN of a store with rfid.enabled=true only. */
	private static final Set<String> RFID = new HashSet<>(
			java.util.Arrays.asList("read:admin-rfid-readers", "read:admin-rfid-tags", "read:admin-rfid-assignment"));

	@Test
	@DisplayName("3.2.0, POS machines: ADMIN of every new store has the page (RFID or not, the key of 3.1.0); a store of"
			+ " before gets it at its start, once; an RFID store's ADMIN that has it is not saved again; never on a head"
			+ " office, never in RESPONSIBLE or POS_USER")
	void posMachinesPageGivenToAdmin() throws Exception {
		assertEquals(POS_MACHINES, staticSet("POS_MACHINES_ADMIN_PERMISSIONS"));
		assertTrue(Collections.disjoint(POS_MACHINES, staticSet("RFID_ADMIN_PERMISSIONS")), "no longer RFID's");
		for (String rfid : new String[] { "false", "true" }) {
			for (boolean[] flags : STORE_PROFILES) {
				Map<String, AppRole> roles = seedRoles(new MockEnvironment().withProperty("rfid.enabled", rfid), flags[0],
						Collections.emptyMap());
				assertTrue(roles.get("ADMIN").getPermissions().containsAll(POS_MACHINES), "new store, RFID " + rfid);
				assertTrue(Collections.disjoint(POS_MACHINES, roles.get("RESPONSIBLE").getPermissions()));
				assertTrue(Collections.disjoint(POS_MACHINES, roles.get("POS_USER").getPermissions()));
			}
		}
		Map<String, AppRole> headOffice = seedRoles(headOffice(), false, Collections.emptyMap());
		assertTrue(Collections.disjoint(POS_MACHINES, headOffice.get("ADMIN").getPermissions()), "new head office");
		Map<String, AppRole> headOfficeBefore = existingRoles("read:home");
		seedRoles(headOffice(), false, headOfficeBefore, new ArrayList<>());
		assertTrue(Collections.disjoint(POS_MACHINES, headOfficeBefore.get("ADMIN").getPermissions()), "head office of before");

		// An RFID store of 3.1.x: its ADMIN already has the key with the other start keys: nothing saved
		Map<String, AppRole> rfidStore = existingRoles("read:home", LICENSE);
		rfidStore.get("ADMIN").getPermissions().addAll(API_CHECKED);
		rfidStore.get("ADMIN").getPermissions().addAll(SET_DEFAULT); // 3.12.0
		rfidStore.get("ADMIN").getPermissions().addAll(SCANNED_TICKETS);
		rfidStore.get("ADMIN").getPermissions().addAll(RFID);
		rfidStore.get("ADMIN").getPermissions().addAll(POS_MACHINES);
		rfidStore.get("ADMIN").getPermissions().addAll(EVENT_LOG); // 3.4.0, event log step 6: the Journal page, every store
		rfidStore.get("ADMIN").getPermissions().addAll(TICKET_TEMPLATES); // 3.5.0, ticket templates step 2: the page, every store
		rfidStore.get("ADMIN").getPermissions().add(CASH_MOVEMENT); // 3.2.0, step 5: given to ADMIN at each start
		rfidStore.get("ADMIN").getPermissions().add(OPEN_MACHINE_SESSION); // 3.9.0, "passation de caisse"
		rfidStore.get("ADMIN").getPermissions().addAll(CART_RIGHTS); // 3.6.0: the cart rights, given to ADMIN at each start
		List<String> saves = new ArrayList<>();
		seedRoles(new MockEnvironment().withProperty("rfid.enabled", "true"), false, rfidStore, saves);
		assertTrue(saves.isEmpty(), "saved: " + saves);
	}

	@Test
	@DisplayName("3.4.0, event log step 6: ADMIN of every new store has the Journal page, the module on or off; a store of"
			+ " before gets it at its start, once; never on a head office, never in RESPONSIBLE or POS_USER")
	void eventLogPageGivenToAdmin() throws Exception {
		assertEquals(EVENT_LOG, staticSet("EVENT_LOG_ADMIN_PERMISSIONS"));
		for (String on : new String[] { "false", "true" }) {
			for (boolean[] flags : STORE_PROFILES) {
				Map<String, AppRole> roles = seedRoles(new MockEnvironment().withProperty("eventlog.enabled", on), flags[0],
						Collections.emptyMap());
				assertTrue(roles.get("ADMIN").getPermissions().containsAll(EVENT_LOG), "new store, event log " + on);
				assertTrue(Collections.disjoint(EVENT_LOG, roles.get("RESPONSIBLE").getPermissions()));
				assertTrue(Collections.disjoint(EVENT_LOG, roles.get("POS_USER").getPermissions()));
			}
		}
		assertTrue(Collections.disjoint(EVENT_LOG, seedRoles(headOffice(), false, Collections.emptyMap()).get("ADMIN")
				.getPermissions()), "new head office");
		Map<String, AppRole> storeBefore = existingRoles("read:home", LICENSE);
		seedRoles(new MockEnvironment(), false, storeBefore, new ArrayList<>());
		assertTrue(storeBefore.get("ADMIN").getPermissions().containsAll(EVENT_LOG), "a store of before, at its start");
		assertTrue(Collections.disjoint(EVENT_LOG, storeBefore.get("RESPONSIBLE").getPermissions()));
	}

	@Test
	@DisplayName("3.5.0, ticket templates step 2: ADMIN of every new store has the page and its save; a store of before gets"
			+ " them at its start, once; step 5: a head office's ADMIN too; never in RESPONSIBLE or POS_USER")
	void ticketTemplatesGivenToAdmin() throws Exception {
		assertEquals(TICKET_TEMPLATES, staticSet("TICKET_TEMPLATE_ADMIN_PERMISSIONS"));
		for (boolean[] flags : STORE_PROFILES) {
			Map<String, AppRole> roles = seedRoles(new MockEnvironment(), flags[0], Collections.emptyMap());
			assertTrue(roles.get("ADMIN").getPermissions().containsAll(TICKET_TEMPLATES), "new store");
			assertTrue(Collections.disjoint(TICKET_TEMPLATES, roles.get("RESPONSIBLE").getPermissions()));
			assertTrue(Collections.disjoint(TICKET_TEMPLATES, roles.get("POS_USER").getPermissions()));
		}
		// step 5: a head office manages the templates of its stores: its ADMIN has the page and its save
		Set<String> headOfficeAdmin = seedRoles(headOffice(), false, Collections.emptyMap()).get("ADMIN").getPermissions();
		assertTrue(headOfficeAdmin.contains("write:admin-ticket-templates")
				&& headOfficeAdmin.contains("read:admin-headoffice-ticket-templates"), "new head office: its page and the save");
		Map<String, AppRole> storeBefore = existingRoles("read:home", LICENSE);
		seedRoles(new MockEnvironment(), false, storeBefore, new ArrayList<>());
		assertTrue(storeBefore.get("ADMIN").getPermissions().containsAll(TICKET_TEMPLATES), "a store of before, at its start");
		assertTrue(Collections.disjoint(TICKET_TEMPLATES, storeBefore.get("RESPONSIBLE").getPermissions()));
	}

	@Test
	@DisplayName("RFID pages: ADMIN of a new store with rfid.enabled=true has them; a store of before gets them at its first start"
			+ " with RFID on, once; with RFID off nothing is added; never in the fixed sets of a role")
	void rfidPagesGivenToAdmin() throws Exception {
		MockEnvironment rfidOn = new MockEnvironment().withProperty("rfid.enabled", "true");
		for (boolean[] flags : STORE_PROFILES) {
			Map<String, AppRole> roles = seedRoles(rfidOn, flags[0], Collections.emptyMap());
			Set<String> expected = storeAdminPermissions(flags[0]);
			expected.addAll(RFID);
			assertEquals(expected, roles.get("ADMIN").getPermissions(), "new database, RFID on");
			assertEquals(staticSet("RESPONSIBLE_PERMISSIONS"), roles.get("RESPONSIBLE").getPermissions());
			assertEquals(staticSet("POS_PERMISSIONS"), roles.get("POS_USER").getPermissions());

			Map<String, AppRole> off = seedRoles(new MockEnvironment().withProperty("rfid.enabled", "false"), flags[0],
					Collections.emptyMap());
			assertEquals(storeAdminPermissions(flags[0]), off.get("ADMIN").getPermissions(), "new database, RFID off");
		}

		// A store of before (as EMTOP: the ERP profile), RFID turned on: ADMIN gets the two pages at its first start
		Map<String, AppRole> existing = existingRoles("read:home", LICENSE);
		List<String> saves = new ArrayList<>();
		seedRoles(new MockEnvironment().withProperty("rfid.enabled", "true"), false, existing, saves);
		assertEquals(Collections.singletonList("ADMIN"), saves);
		Set<String> expected = new HashSet<>(java.util.Arrays.asList("read:home", LICENSE));
		expected.addAll(API_CHECKED);
		expected.addAll(SET_DEFAULT); // 3.12.0
		expected.addAll(SCANNED_TICKETS);
		expected.addAll(POS_MACHINES);
		expected.addAll(EVENT_LOG); // 3.4.0, event log step 6: the Journal page, every store
		expected.addAll(TICKET_TEMPLATES); // 3.5.0, ticket templates step 2: the page, every store
		expected.add(CASH_MOVEMENT); // 3.2.0, step 5: given to ADMIN at each start
		expected.add(OPEN_MACHINE_SESSION); // 3.9.0, "passation de caisse"
		expected.addAll(CART_RIGHTS); // 3.6.0: the cart rights, given to ADMIN at each start
		expected.addAll(RFID);
		assertEquals(expected, existing.get("ADMIN").getPermissions());
		List<String> nextStart = new ArrayList<>();
		seedRoles(new MockEnvironment().withProperty("rfid.enabled", "true"), false, existing, nextStart);
		assertTrue(nextStart.isEmpty(), "next start, saved: " + nextStart);

		// The same store with RFID off: nothing saved
		Map<String, AppRole> offStore = existingRoles("read:home", LICENSE);
		offStore.get("ADMIN").getPermissions().addAll(API_CHECKED);
		offStore.get("ADMIN").getPermissions().addAll(SET_DEFAULT); // 3.12.0
		offStore.get("ADMIN").getPermissions().addAll(SCANNED_TICKETS);
		offStore.get("ADMIN").getPermissions().addAll(POS_MACHINES);
		offStore.get("ADMIN").getPermissions().addAll(EVENT_LOG); // 3.4.0, event log step 6: the Journal page, every store
		offStore.get("ADMIN").getPermissions().addAll(TICKET_TEMPLATES); // 3.5.0, ticket templates step 2: the page, every store
		offStore.get("ADMIN").getPermissions().add(CASH_MOVEMENT); // 3.2.0, step 5: given to ADMIN at each start
		offStore.get("ADMIN").getPermissions().add(OPEN_MACHINE_SESSION); // 3.9.0, "passation de caisse"
		offStore.get("ADMIN").getPermissions().addAll(CART_RIGHTS); // 3.6.0: the cart rights, given to ADMIN at each start
		List<String> offSaves = new ArrayList<>();
		seedRoles(new MockEnvironment(), false, offStore, offSaves);
		assertTrue(offSaves.isEmpty(), "RFID off, saved: " + offSaves);

		for (String set : new String[] { "ADMIN_PERMISSIONS", "RESPONSIBLE_PERMISSIONS", "POS_PERMISSIONS",
				"HEAD_OFFICE_ADMIN_PERMISSIONS" }) {
			assertTrue(java.util.Collections.disjoint(staticSet(set), RFID), set);
		}
	}

	@Test
	@DisplayName("Stores (standalone and ERP profiles, with and without headoffice.url) with existing roles: ADMIN receives the"
			+ " Licence page, without an ERP the inventory count pages and (3.1.1) with headoffice.url the Head office pages,"
			+ " once; nothing else; other roles untouched")
	void storeExistingRolesUntouched() throws Exception {
		MockEnvironment linked = new MockEnvironment()
				.withProperty("headoffice.url", "http://localhost:888/zsretail/api")
				.withProperty("headoffice.api-key", "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_abcde");
		for (boolean linkedStore : new boolean[] { false, true }) {
			for (boolean[] flags : STORE_PROFILES) {
				MockEnvironment env = linkedStore ? linked : new MockEnvironment();
				Map<String, AppRole> existing = existingRoles("read:home");

				List<String> saves = new ArrayList<>();
				seedRoles(env, flags[0], existing, saves);

				Set<String> expected = new HashSet<>(java.util.Arrays.asList("read:home", LICENSE));
				expected.addAll(API_CHECKED);
				expected.addAll(SET_DEFAULT); // 3.12.0
				expected.addAll(SCANNED_TICKETS);
				expected.addAll(POS_MACHINES);
				expected.addAll(EVENT_LOG); // 3.4.0, event log step 6: the Journal page, every store
				expected.addAll(TICKET_TEMPLATES); // 3.5.0, ticket templates step 2: the page, every store
				expected.add(CASH_MOVEMENT); // 3.2.0, step 5: given to ADMIN at each start
				expected.add(OPEN_MACHINE_SESSION); // 3.9.0, "passation de caisse"
				expected.addAll(CART_RIGHTS); // 3.6.0: the cart rights, given to ADMIN at each start
				if (flags[0]) {
					expected.addAll(INVENTORY);
					expected.addAll(COST);
				}
				if (linkedStore) {
					// 3.1.1: the "Head office" pages, for a store linked after its database was created
					expected.addAll(ZZDataInitializer.HEAD_OFFICE_LINK_ADMIN_PERMISSIONS);
				}
				assertEquals(Collections.singletonList("ADMIN"), saves);
				assertEquals(expected, existing.get("ADMIN").getPermissions(), "nothing else added or removed");
				assertEquals(Collections.singleton("read:home"), existing.get("RESPONSIBLE").getPermissions());
				assertEquals(Collections.singleton("read:home"), existing.get("POS_USER").getPermissions());

				List<String> nextStart = new ArrayList<>();
				seedRoles(linkedStore ? linked : new MockEnvironment(), flags[0], existing, nextStart);
				assertTrue(nextStart.isEmpty(), "next start, saved: " + nextStart);
			}
		}
	}

	private static MockEnvironment suppliedStore() {
		return new MockEnvironment().withProperty("headoffice.url", "http://localhost:888/zsretail/api")
				.withProperty("headoffice.api-key", "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_abcde")
				.withProperty("ownership.catalogue", "HEAD_OFFICE").withProperty("ownership.supply", "HEAD_OFFICE");
	}

	@Test
	@DisplayName("Step 7A, store whose goods come from the head office: ADMIN gets the BL reception page and (3.1.1) the"
			+ " orders to the head office on a new database (saved once) and at the next start of an existing database"
			+ " (only those permissions); other roles untouched")
	void suppliedStoreAdminGetsReception() throws Exception {
		List<String> saves = new ArrayList<>();
		Map<String, AppRole> roles = seedRoles(suppliedStore(), true, Collections.emptyMap(), saves);
		Set<String> expected = storeAdminPermissions(true);
		expected.add("read:admin-holink-status");
		expected.add("read:admin-holink-deliveries");
		expected.addAll(STORE_ORDERS);
		assertEquals(expected, roles.get("ADMIN").getPermissions());
		assertEquals(java.util.Arrays.asList("ADMIN", "RESPONSIBLE", "POS_USER"), saves, "each role saved once");
		assertEquals(staticSet("RESPONSIBLE_PERMISSIONS"), roles.get("RESPONSIBLE").getPermissions());

		Map<String, AppRole> existing = existingRoles("read:home", "read:admin-holink-status");
		List<String> topUp = new ArrayList<>();
		seedRoles(suppliedStore(), true, existing, topUp);
		assertEquals(Collections.singletonList("ADMIN"), topUp);
		Set<String> toppedUp = new HashSet<>(java.util.Arrays.asList("read:home", "read:admin-holink-status",
				"read:admin-holink-deliveries", LICENSE));
		toppedUp.addAll(API_CHECKED);
		toppedUp.addAll(SET_DEFAULT); // 3.12.0
		toppedUp.addAll(SCANNED_TICKETS);
		toppedUp.addAll(POS_MACHINES);
		toppedUp.addAll(EVENT_LOG); // 3.4.0, event log step 6: the Journal page, every store
		toppedUp.addAll(TICKET_TEMPLATES); // 3.5.0, ticket templates step 2: the page, every store
		toppedUp.add(CASH_MOVEMENT); // 3.2.0, step 5: given to ADMIN at each start
		toppedUp.add(OPEN_MACHINE_SESSION); // 3.9.0, "passation de caisse"
		toppedUp.addAll(CART_RIGHTS); // 3.6.0: the cart rights, given to ADMIN at each start
		toppedUp.addAll(INVENTORY);
		toppedUp.addAll(COST);
		toppedUp.addAll(STORE_ORDERS);
		assertEquals(toppedUp, existing.get("ADMIN").getPermissions(), "nothing else added or removed");
		assertEquals(Collections.singleton("read:home"), existing.get("RESPONSIBLE").getPermissions());

		List<String> nextStart = new ArrayList<>();
		seedRoles(suppliedStore(), true, existing, nextStart);
		assertTrue(nextStart.isEmpty(), "saved: " + nextStart);
		assertFalse(staticSet("ADMIN_PERMISSIONS").contains("read:admin-holink-deliveries"), "store set untouched");
		assertFalse(staticSet("ADMIN_PERMISSIONS").contains("read:admin-store-orders"), "store set untouched");
	}

	/** 3.1.1: the orders to the head office, only on a store whose goods come from the head office. */
	private static final Set<String> STORE_ORDERS = new HashSet<>(
			java.util.Arrays.asList("read:admin-store-orders", "write:admin-store-orders"));

	/**
	 * CMP: "Ajuster le CMP" and (3.1.2) the line costs of the ticket detail, ADMIN of an installation that keeps its own
	 * stock only.
	 */
	private static final Set<String> COST = new HashSet<>(
			java.util.Arrays.asList("write:admin-item-cost", "read:admin-margins"));

	@Test
	@DisplayName("CMP: write:admin-item-cost and read:admin-margins to ADMIN where the stock is kept here (a store without the ERP's"
			+ " supply, a head office with stock), new database or at the next start, once; never where the ERP keeps it nor on a"
			+ " head office without stock; never to RESPONSIBLE or POS_USER")
	void costRightWhereTheStockIsKept() throws Exception {
		assertEquals(COST, staticSet("COST_ADMIN_PERMISSIONS"));
		MockEnvironment headOfficeWithoutStock = headOffice().withProperty("headoffice.stock.enabled", "false");
		assertTrue(seedRoles(new MockEnvironment(), true, Collections.emptyMap()).get("ADMIN").getPermissions()
				.containsAll(COST), "store, new database");
		assertTrue(seedRoles(suppliedStore(), true, Collections.emptyMap()).get("ADMIN").getPermissions().containsAll(COST),
				"store supplied by its head office");
		assertTrue(seedRoles(headOffice(), true, Collections.emptyMap()).get("ADMIN").getPermissions().containsAll(COST),
				"head office with stock");
		assertTrue(Collections.disjoint(COST,
				seedRoles(new MockEnvironment(), false, Collections.emptyMap()).get("ADMIN").getPermissions()),
				"the ERP keeps the stock");
		assertTrue(Collections.disjoint(COST,
				seedRoles(headOfficeWithoutStock, true, Collections.emptyMap()).get("ADMIN").getPermissions()),
				"head office without stock");
		for (String set : new String[] { "ADMIN_PERMISSIONS", "RESPONSIBLE_PERMISSIONS", "POS_PERMISSIONS",
				"HEAD_OFFICE_ADMIN_PERMISSIONS" }) {
			assertTrue(Collections.disjoint(staticSet(set), COST), set);
		}

		Map<String, AppRole> store = existingRoles("read:home", LICENSE);
		store.get("ADMIN").getPermissions().addAll(INVENTORY);
		List<String> saves = new ArrayList<>();
		seedRoles(new MockEnvironment(), true, store, saves);
		assertEquals(Collections.singletonList("ADMIN"), saves, "a database of before: topped up at its start");
		assertTrue(store.get("ADMIN").getPermissions().containsAll(COST));
		List<String> nextStart = new ArrayList<>();
		seedRoles(new MockEnvironment(), true, store, nextStart);
		assertTrue(nextStart.isEmpty(), "once, saved: " + nextStart);

		Map<String, AppRole> withoutStock = existingRoles("read:home");
		seedRoles(headOfficeWithoutStock, true, withoutStock, new ArrayList<>());
		assertTrue(Collections.disjoint(COST, withoutStock.get("ADMIN").getPermissions()));
	}

	/** 3.2.0: the permissions of the sessions dashboard (SessionDashboard.vue, removed); db/3.2.0 step 12 deletes their rows. */
	private static final Set<String> SESSIONS_DASHBOARD = new HashSet<>(java.util.Arrays.asList("read:admin-sessions",
			"read:responsible-sessions", "write:responsible-sessions"));

	@Test
	@DisplayName("3.2.0: the sessions dashboard's permissions are seeded nowhere and listed nowhere; ADMIN and RESPONSIBLE keep"
			+ " the Sessions page and its verification form")
	void sessionsDashboardPermissionsGone() throws Exception {
		for (String set : new String[] { "ADMIN_PERMISSIONS", "RESPONSIBLE_PERMISSIONS", "POS_PERMISSIONS",
				"HEAD_OFFICE_ADMIN_PERMISSIONS" }) {
			assertTrue(Collections.disjoint(staticSet(set), SESSIONS_DASHBOARD), set);
		}
		assertTrue(Collections.disjoint(com.digithink.zsretail.core.controller.AppRoleAPI.getAllPermissions(),
				SESSIONS_DASHBOARD), "the Roles page's list");
		Map<String, AppRole> roles = seedRoles(new MockEnvironment(), true, Collections.emptyMap());
		for (String role : new String[] { "ADMIN", "RESPONSIBLE" }) {
			assertTrue(roles.get(role).getPermissions().containsAll(
					java.util.Arrays.asList("read:admin-sessions-history", "read:verify-session")), role);
			// 3.2.0: the Journal's own right, seeded with the Sessions' right (db/3.2.0 step 20 for a database of before)
			assertTrue(roles.get(role).getPermissions().contains("read:day-journal"), role);
		}
		assertFalse(roles.get("POS_USER").getPermissions().contains("read:day-journal"), "not the cashier's");
	}

	// --- Stubs ---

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

	private static void inject(Object target, Class<?> declaringClass, String fieldName, Object value) throws Exception {
		Field field = declaringClass.getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(target, value);
	}
}
