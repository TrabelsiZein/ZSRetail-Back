package com.digithink.zsretail.erp.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigFileApplicationListener;
import org.springframework.core.env.PropertyResolver;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.mock.env.MockEnvironment;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.config.ErpConnectorEnvironmentPostProcessor;
import com.digithink.zsretail.core.config.InstallationTypeEnvironmentPostProcessor;
import com.digithink.zsretail.core.config.MachineFileEnvironmentPostProcessor;
import com.digithink.zsretail.core.erp.enumeration.ErpSyncJobType;
import com.digithink.zsretail.core.support.TestModes;
import com.digithink.zsretail.support.Installations;
import com.digithink.zsretail.support.Starts;

/**
 * Code cleanup, step 2, part 1: what each connector can do (ErpAbilities), read from the environment whichever way the
 * connector was chosen, and every file of configs/ giving the abilities its old lines gave. Code cleanup step 8:
 * erp.connector is the only line (the old ones are refused, ErpConnectorTest); each file says it.
 */
class ErpAbilitiesTest {

	@TempDir
	Path folder;

	@Test
	@DisplayName("Each connector name: its abilities; an unknown name is refused")
	void byName() {
		assertEquals(EnumSet.noneOf(ErpAbility.class), ErpAbilities.of("none"));
		assertEquals(EnumSet.of(ErpAbility.SALES_PRICES_AND_DISCOUNTS, ErpAbility.DELETION_LOG), ErpAbilities.of("emtop"));
		assertEquals(EnumSet.of(ErpAbility.HEAD_OFFICE_STOCK_POINTS, ErpAbility.SUPPLY_INVOICES),
				ErpAbilities.of("happyness"));
		// Item variants (ZEN), step 8: the points de stock; step 9: its supply invoices; 3.1.1: the stores' orders
		// 3.7.0, step Z1: its own stores, a store on the ERP as ParaFendri's
		assertEquals(EnumSet.of(ErpAbility.HEAD_OFFICE_STOCK_POINTS, ErpAbility.SUPPLY_INVOICES, ErpAbility.STORE_ORDERS,
				ErpAbility.WHOLE_TICKET_EXPORT, ErpAbility.TRANSFER_RECEPTION, ErpAbility.LOCATION_STOCK),
				ErpAbilities.of("zen"));
		assertEquals(Arrays.asList("zen"), ErpAbilities.connectorsWith(ErpAbility.STORE_ORDERS));
		// ParaFendri, step 6: a store connector posting a ticket whole (its lines in the same call); head office catalogue:
		// the points de stock too (its engine beans only on a head office whose catalogue comes from the ERP)
		// 3.6.0, Réception transfert: the transfers shipped to a store, counted and received; the stock of every
		// location, read live (locationstock.enabled)
		assertEquals(EnumSet.of(ErpAbility.WHOLE_TICKET_EXPORT, ErpAbility.HEAD_OFFICE_STOCK_POINTS,
				ErpAbility.TRANSFER_RECEPTION, ErpAbility.LOCATION_STOCK), ErpAbilities.of("parafendri"));
		assertEquals(Arrays.asList("parafendri", "zen"), ErpAbilities.connectorsWith(ErpAbility.WHOLE_TICKET_EXPORT));
		assertEquals(Arrays.asList("parafendri", "zen"), ErpAbilities.connectorsWith(ErpAbility.TRANSFER_RECEPTION));
		assertEquals(Arrays.asList("parafendri", "zen"), ErpAbilities.connectorsWith(ErpAbility.LOCATION_STOCK));
		assertThrows(IllegalArgumentException.class, () -> ErpAbilities.of("sap"));
		assertEquals(Arrays.asList("happyness", "zen"), ErpAbilities.connectorsWith(ErpAbility.SUPPLY_INVOICES));
		assertEquals(Arrays.asList("happyness", "parafendri", "zen"),
				ErpAbilities.connectorsWith(ErpAbility.HEAD_OFFICE_STOCK_POINTS));
	}

	@Test
	@DisplayName("3.14.0: the two ERP jobs only EMTOP's connector does are ignored with every other one; no other job ever is, and nothing is"
			+ " without a connector")
	void ignoredJobs() {
		for (String connector : Arrays.asList("none", "emtop", "happyness", "parafendri", "zen")) {
			ApplicationModeService mode = TestModes.of(TestModes.erpOwners(new MockEnvironment().withProperty("node.type", "STORE")
					.withProperty("erp.connector", connector)));
			Set<ErpSyncJobType> ignored = EnumSet.noneOf(ErpSyncJobType.class);
			for (ErpSyncJobType job : ErpSyncJobType.values()) {
				if (mode.ignoresErpJob(job)) {
					ignored.add(job);
				}
			}
			assertEquals("none".equals(connector) || "emtop".equals(connector) ? EnumSet.noneOf(ErpSyncJobType.class)
					: EnumSet.of(ErpSyncJobType.IMPORT_SALES_PRICES_AND_DISCOUNTS, ErpSyncJobType.SYNC_ERP_DELETIONS), ignored, connector);
		}
	}

	/** A start the way Spring Boot runs it, the outside file holding these lines. */
	private StandardEnvironment start(String... outsideLines) throws IOException {
		Path file = folder.resolve("machine.properties");
		Files.write(file, Arrays.asList(outsideLines));
		Map<String, Object> systemProperties = Collections.singletonMap(MachineFileEnvironmentPostProcessor.MACHINE_FILE_KEY,
				file.toString());
		StandardEnvironment env = Starts.environment(Starts.applicationOf(systemProperties), systemProperties);
		SpringApplication application = new SpringApplication();
		new MachineFileEnvironmentPostProcessor().postProcessEnvironment(env, application);
		new ConfigFileApplicationListener().postProcessEnvironment(env, application);
		new InstallationTypeEnvironmentPostProcessor().postProcessEnvironment(env, application);
		new ErpConnectorEnvironmentPostProcessor().postProcessEnvironment(env, application);
		return env;
	}

	@Test
	@DisplayName("From the environment: erp.connector, trimmed and any case, gives the connector's abilities")
	void fromEnvironment() throws IOException {
		for (String[] lines : Arrays.asList(new String[] { "erp.connector=happyness" },
				new String[] { "erp.connector= HAPPYNESS " })) {
			StandardEnvironment env = start(lines);
			assertEquals("happyness", ErpAbilities.connectorInEffect(env), lines[0]);
			assertTrue(ErpAbilities.hasConnector(env), lines[0]);
			assertTrue(ErpAbilities.has(env, ErpAbility.HEAD_OFFICE_STOCK_POINTS), lines[0]);
			assertTrue(ErpAbilities.has(env, ErpAbility.SUPPLY_INVOICES), lines[0]);
		}
		for (String[] lines : Arrays.asList(new String[] { "erp.connector=Emtop" },
				new String[] { "erp.connector=emtop" })) {
			StandardEnvironment env = start(lines);
			assertEquals("emtop", ErpAbilities.connectorInEffect(env), lines[0]);
			assertTrue(ErpAbilities.hasConnector(env), lines[0]);
			assertFalse(ErpAbilities.has(env, ErpAbility.HEAD_OFFICE_STOCK_POINTS), lines[0]);
			assertFalse(ErpAbilities.has(env, ErpAbility.SUPPLY_INVOICES), lines[0]);
		}
		for (String[] lines : Arrays.asList(new String[] { "erp.connector=none" }, new String[] { "server.port=1" })) {
			StandardEnvironment env = start(lines);
			assertEquals("none", ErpAbilities.connectorInEffect(env), lines[0]);
			assertFalse(ErpAbilities.hasConnector(env), lines[0]);
			for (ErpAbility ability : ErpAbility.values()) {
				assertFalse(ErpAbilities.has(env, ability), lines[0] + " " + ability);
			}
		}
	}

	/** The connector a file's erp.connector line names, none without one. */
	private static String lineOf(PropertyResolver env) {
		String value = env.getProperty("erp.connector");
		return value == null ? "none" : value.trim().toLowerCase();
	}

	@Test
	@DisplayName("Every file of configs/: the abilities its erp.connector line gives")
	void existingFiles() {
		List<String> machines = Installations.machineFiles();
		List<String> configs = Installations.configFiles();
		assertTrue(machines.size() + configs.size() > 10);
		int withPages = 0;
		int withNav = 0;
		int withZen = 0;
		int withParafendri = 0;
		for (int i = 0; i < machines.size() + configs.size(); i++) {
			String name = i < machines.size() ? machines.get(i) : configs.get(i - machines.size());
			MockEnvironment env = i < machines.size() ? Installations.machine(name) : Installations.config(name);
			boolean pages = "happyness".equals(lineOf(env));
			boolean nav = "emtop".equals(lineOf(env));
			// Item variants (ZEN), step 10: the ZEN head office has the points de stock; step 9: the supply invoices too
			boolean zen = "zen".equals(lineOf(env));
			withPages += pages ? 1 : 0;
			withNav += nav ? 1 : 0;
			// ParaFendri: its store has the connector, whose abilities include the points de stock (head office catalogue)
			boolean parafendri = "parafendri".equals(lineOf(env));
			withZen += zen ? 1 : 0;
			withParafendri += parafendri ? 1 : 0;
			assertEquals(pages || zen || parafendri, ErpAbilities.has(env, ErpAbility.HEAD_OFFICE_STOCK_POINTS), name);
			assertEquals(pages || zen, ErpAbilities.has(env, ErpAbility.SUPPLY_INVOICES), name);
			assertEquals(parafendri || zen, ErpAbilities.has(env, ErpAbility.TRANSFER_RECEPTION), name); // 3.7.0: zen too
			assertEquals(nav || pages || zen || parafendri, ErpAbilities.hasConnector(env), name);
		}
		assertEquals(2, withParafendri, "the ParaFendri store and head office (3.7.0) of configs/customers");
		assertEquals(1, withPages, "the Happyness head office of configs/customers");
		assertEquals(4, withNav, "the NAV files of configs/dev and configs/customers");
		assertEquals(3, withZen, "the ZEN head office, own store (3.7.0) and own stores' head office (step Z10) of configs/customers");
	}
}
