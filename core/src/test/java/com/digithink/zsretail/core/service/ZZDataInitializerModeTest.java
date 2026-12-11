package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.erp.model.ErpSyncJob;
import com.digithink.zsretail.core.erp.repository.ErpSyncJobRepository;
import com.digithink.zsretail.core.erp.service.ErpSyncCheckpointService;
import com.digithink.zsretail.core.erp.service.ErpSyncJobTypesUpgrade;
import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.repository.AppReleaseNoteRepository;
import com.digithink.zsretail.core.repository.AppRoleRepository;
import com.digithink.zsretail.core.repository.AppVersionRepository;
import com.digithink.zsretail.core.repository.CustomerRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.ItemBarcodeRepository;
import com.digithink.zsretail.core.repository.ItemFamilyRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.ItemSubFamilyRepository;
import com.digithink.zsretail.core.repository.LocationRepository;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.repository.UserAccountRepository;
import com.digithink.zsretail.core.support.TestModes;

/**
 * Head office plan, task 9.1e: the three startup branches of ZZDataInitializer that read isStandalone() now ask a step 9
 * question. The real init() over recording repositories, on a first start (no customer, no ERP job): without an ERP
 * the passenger customer is created and nothing of the ERP is seeded; with an ERP (a store or a head office) the ERP
 * checkpoints, the ERP-only settings and the ERP jobs are seeded and no passenger customer is created.
 */
class ZZDataInitializerModeTest {

	/** What one init() wrote. */
	private static final class Writes {
		final List<String> settings = new ArrayList<>();
		/** The types of the ERP jobs created. */
		final List<String> jobs = new ArrayList<>();
		int customers;
		int erpJobs;
	}

	/** A repository answering by return type: counts 1 (users, payment methods, versions exist) except where given. */
	@SuppressWarnings("unchecked")
	private static <T> T repository(Class<T> type, long count, Runnable onSave, List<String> settings) {
		return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (proxy, method, args) -> {
			String name = method.getName();
			Class<?> returns = method.getReturnType();
			if (name.equals("count")) {
				return count;
			}
			if (name.startsWith("save")) {
				if (onSave != null) {
					onSave.run();
				}
				if (settings != null && args[0] instanceof GeneralSetup) {
					settings.add(((GeneralSetup) args[0]).getCode());
				}
				if (settings != null && args[0] instanceof ErpSyncJob) {
					settings.add(((ErpSyncJob) args[0]).getJobType().name());
				}
				if (args[0] instanceof Collection && settings != null) {
					for (Object row : (Collection<?>) args[0]) {
						if (row instanceof GeneralSetup) {
							settings.add(((GeneralSetup) row).getCode());
						}
					}
				}
				return args[0];
			}
			if (name.equals("hashCode")) {
				return System.identityHashCode(proxy);
			}
			if (name.equals("equals")) {
				return proxy == args[0];
			}
			if (name.equals("toString")) {
				return type.getSimpleName();
			}
			if (returns == Optional.class) {
				return Optional.empty();
			}
			if (returns == boolean.class) {
				return false;
			}
			if (returns == long.class || returns == int.class) {
				return 0;
			}
			if (List.class.isAssignableFrom(returns) || Iterable.class.isAssignableFrom(returns)) {
				return Collections.emptyList();
			}
			return null;
		});
	}

	private static void set(Object target, String name, Object value) throws Exception {
		Field field = ZZDataInitializer.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}

	/**
	 * 3.1.1: the roles repository with an ADMIN role already saved (a database of before): findByName("ADMIN") gives it,
	 * every other call as {@link #repository}.
	 */
	private static AppRoleRepository rolesWith(AppRole admin) {
		AppRoleRepository others = repository(AppRoleRepository.class, 1, null, null);
		return (AppRoleRepository) Proxy.newProxyInstance(AppRoleRepository.class.getClassLoader(),
				new Class<?>[] { AppRoleRepository.class }, (proxy, method, args) -> {
					if (method.getName().equals("findByName") && "ADMIN".equals(args[0])) {
						return Optional.of(admin);
					}
					return method.invoke(others, args);
				});
	}

	private static Writes init(ApplicationModeService mode) throws Exception {
		return init(mode, null);
	}

	/** admin: an ADMIN role already saved (a database of before), or null (a first start: the role is created). */
	private static Writes init(ApplicationModeService mode, AppRole admin) throws Exception {
		Writes writes = new Writes();
		ZZDataInitializer initializer = new ZZDataInitializer();
		set(initializer, "applicationModeService", mode);
		set(initializer, "userRepository", repository(UserAccountRepository.class, 1, null, null));
		set(initializer, "appRoleRepository",
				admin == null ? repository(AppRoleRepository.class, 1, null, null) : rolesWith(admin));
		set(initializer, "passwordEncoder", new PasswordEncoder() {
			@Override
			public String encode(CharSequence raw) {
				return "encoded";
			}

			@Override
			public boolean matches(CharSequence raw, String encoded) {
				return false;
			}
		});
		set(initializer, "paymentMethodRepository", repository(PaymentMethodRepository.class, 1, null, null));
		set(initializer, "customerRepository", repository(CustomerRepository.class, 0, () -> writes.customers++, null));
		set(initializer, "itemRepository", repository(ItemRepository.class, 1, null, null));
		set(initializer, "itemFamilyRepository", repository(ItemFamilyRepository.class, 1, null, null));
		set(initializer, "itemSubFamilyRepository", repository(ItemSubFamilyRepository.class, 1, null, null));
		set(initializer, "itemBarcodeRepository", repository(ItemBarcodeRepository.class, 1, null, null));
		set(initializer, "locationRepository", repository(LocationRepository.class, 1, null, null));
		set(initializer, "generalSetupRepository", repository(GeneralSetupRepository.class, 1, null, writes.settings));
		set(initializer, "erpSyncJobRepository", repository(ErpSyncJobRepository.class, 0, () -> writes.erpJobs++, writes.jobs));
		set(initializer, "companyInformationService", new CompanyInformationService(null) {
			@Override
			public void ensureExists() {
			}
		});
		set(initializer, "appVersionRepository", repository(AppVersionRepository.class, 1, null, null));
		set(initializer, "appReleaseNoteRepository", repository(AppReleaseNoteRepository.class, 1, null, null));
		set(initializer, "appVersion", "9.9.9-test");
		// Step C (3.1.0): the till schema and the one-time till rights migration have their own tests
		set(initializer, "tillSchemaUpgrade", new TillSchemaUpgrade(null) {
			@Override
			public void run() {
			}

			@Override
			public void assignRolesOfLegacyUsers() {
			}
		});
		set(initializer, "tillRightsMigration", new TillRightsMigration(null, null, null, null) {
			@Override
			public void run() {
			}
		});
		// 3.1.1: the conversion of the four catalogue jobs has its own test (ErpSyncJobTypesUpgradeTest)
		set(initializer, "erpSyncJobTypesUpgrade", new ErpSyncJobTypesUpgrade(null) {
			@Override
			public void run() {
			}
		});
		// 3.2.0: the payment methods' statements have their own test (PaymentMethodsUpgradeTest)
		set(initializer, "paymentMethodsUpgrade", new PaymentMethodsUpgrade(null) {
			@Override
			public void run() {
			}
		});
		Method init = ZZDataInitializer.class.getDeclaredMethod("init");
		init.invoke(initializer);
		return writes;
	}

	private static boolean erpSetting(Writes writes) {
		return writes.settings.stream().anyMatch(code -> code.startsWith("ERP_"))
				|| writes.settings.stream().anyMatch(ErpSyncCheckpointService.getCheckpointDescriptions()::containsKey);
	}

	@Test
	@DisplayName("Without an ERP (a store, a store fed by its head office, a head office): passenger customer created, nothing of the ERP")
	void withoutErp() throws Exception {
		ApplicationModeService fed = TestModes.of(new MockEnvironment()
				.withProperty("headoffice.url", "http://localhost:888/zsretail/api").withProperty("headoffice.api-key", "k")
				.withProperty("ownership.catalogue", "HEAD_OFFICE").withProperty("ownership.supply", "HEAD_OFFICE"));
		ApplicationModeService headOffice = TestModes.of(new MockEnvironment()
				.withProperty("node.type", "HEAD_OFFICE"));
		for (ApplicationModeService mode : new ApplicationModeService[] { TestModes.standalone(), fed, headOffice }) {
			Writes writes = init(mode);
			assertEquals(1, writes.customers, "the passenger customer");
			assertEquals(0, writes.erpJobs, "no ERP job");
			assertFalse(erpSetting(writes), "no ERP setting: " + writes.settings);
		}
	}

	@Test
	@DisplayName("With an ERP (a store, a head office): ERP checkpoints, ERP-only settings and ERP jobs seeded, no passenger customer")
	void withErp() throws Exception {
		ApplicationModeService headOffice = TestModes.of(TestModes.erpOwners(new MockEnvironment()
				.withProperty("node.type", "HEAD_OFFICE")));
		for (ApplicationModeService mode : new ApplicationModeService[] { TestModes.erp(), headOffice }) {
			Writes writes = init(mode);
			assertEquals(0, writes.customers, "no passenger customer");
			assertTrue(writes.erpJobs > 0, "the ERP jobs");
			// 3.1.1: one catalogue job, none of the four it replaced
			assertTrue(writes.jobs.contains("IMPORT_CATALOGUE"), "the catalogue import: " + writes.jobs);
			for (String old : new String[] { "IMPORT_ITEM_FAMILIES", "IMPORT_ITEM_SUBFAMILIES", "IMPORT_ITEMS",
					"IMPORT_ITEM_BARCODES" }) {
				assertFalse(writes.jobs.contains(old), old + ": " + writes.jobs);
			}
			assertTrue(writes.settings.contains("ERP_SYNC_TRACKING_LEVEL"), "an ERP-only setting: " + writes.settings);
			assertTrue(writes.settings.containsAll(ErpSyncCheckpointService.getCheckpointDescriptions().keySet()),
					"the ERP checkpoints: " + writes.settings);
			assertTrue(writes.settings.contains(ErpSyncCheckpointService.ITEMS_REFERENCE),
					"3.7.0, the items' last reference: " + writes.settings);
		}
	}

	@Test
	@DisplayName("Release 2.2: a store (its own ERP, linked to a head office) seeds no 2.2 setting or job; only the head office with the ERP catalogue and ERP supply does")
	void release22OnlyOnTheHeadOffice() throws Exception {
		ApplicationModeService linked = TestModes.of(new MockEnvironment()
				.withProperty("headoffice.url", "http://localhost:888/zsretail/api").withProperty("headoffice.api-key", "k")
				.withProperty("ownership.catalogue", "HEAD_OFFICE").withProperty("ownership.loyalty", "HEAD_OFFICE")
				.withProperty("headoffice.supply.source", "ERP")); // never read on a store
		ApplicationModeService linkedWithErp = TestModes.of(TestModes.erpOwners(new MockEnvironment()
				.withProperty("headoffice.url", "http://localhost:888/zsretail/api").withProperty("headoffice.api-key", "k")));
		for (ApplicationModeService store : new ApplicationModeService[] { TestModes.erp(), linked, linkedWithErp }) {
			Writes writes = init(store);
			assertFalse(writes.settings.contains("ERP_INVOICES_READ_AFTER"), "no invoice setting: " + writes.settings);
			assertFalse(writes.settings.contains("ERP_INVOICES_LAST_READ"), "no invoice setting: " + writes.settings);
			assertFalse(writes.jobs.contains("SYNC_CATALOGUE"), "no catalogue job: " + writes.jobs);
			assertFalse(writes.jobs.contains("IMPORT_SUPPLY_INVOICES"), "no invoice job: " + writes.jobs);
		}

		ApplicationModeService headOffice = TestModes.of(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE")
				.withProperty("ownership.catalogue", "ERP").withProperty("erp.connector", "happyness")
				.withProperty("headoffice.supply.source", "ERP"));
		Writes writes = init(headOffice);
		assertTrue(writes.settings.containsAll(java.util.Arrays.asList("ERP_INVOICES_READ_AFTER", "ERP_INVOICES_LAST_READ")),
				"the invoice settings: " + writes.settings);
		assertTrue(writes.jobs.containsAll(java.util.Arrays.asList("SYNC_CATALOGUE", "IMPORT_SUPPLY_INVOICES")),
				"the head office jobs: " + writes.jobs);
	}

	/** An ADMIN role of a store database created before its file had the head office lines. */
	private static AppRole adminOfBefore() {
		AppRole admin = new AppRole("ADMIN", "Administrateur", false);
		admin.setPermissions(new HashSet<>(java.util.Arrays.asList("read:admin-dashboard", "read:admin-users")));
		return admin;
	}

	@Test
	@DisplayName("3.1.1: the ADMIN role of before gets the Head office pages at the start of a store linked to a head office, not of an unlinked store; nothing removed")
	void headOfficeLinkPagesToppedUp() throws Exception {
		// Gremda's shape: its own ERP, promotions and loyalty from the head office
		ApplicationModeService linked = TestModes.of(TestModes.erpOwners(new MockEnvironment()
				.withProperty("headoffice.url", "http://localhost:888/zsretail/api").withProperty("headoffice.api-key", "k")
				.withProperty("ownership.promotions", "HEAD_OFFICE").withProperty("ownership.loyalty", "HEAD_OFFICE")));
		AppRole admin = adminOfBefore();
		init(linked, admin);
		assertTrue(admin.getPermissions().containsAll(ZZDataInitializer.HEAD_OFFICE_LINK_ADMIN_PERMISSIONS),
				"linked: " + admin.getPermissions());
		assertTrue(admin.getPermissions().containsAll(java.util.Arrays.asList("read:admin-dashboard", "read:admin-users")),
				"nothing removed: " + admin.getPermissions());

		for (ApplicationModeService unlinked : new ApplicationModeService[] { TestModes.erp(), TestModes.standalone() }) {
			AppRole notLinked = adminOfBefore();
			init(unlinked, notLinked);
			assertFalse(notLinked.getPermissions().contains("read:admin-holink-status"),
					"unlinked: " + notLinked.getPermissions());
		}
	}
}
