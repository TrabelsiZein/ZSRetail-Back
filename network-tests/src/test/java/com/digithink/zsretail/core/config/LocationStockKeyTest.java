package com.digithink.zsretail.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import com.digithink.zsretail.core.support.TestModes;
import com.digithink.zsretail.erp.api.ErpAbilities;
import com.digithink.zsretail.erp.api.ErpAbility;
import com.digithink.zsretail.support.Installations;

/**
 * 3.6.0, stock in all locations: the switch locationstock.enabled. Absent, blank or false: off. true: on, only on a
 * store whose connector has ErpAbility.LOCATION_STOCK (parafendri), else the startup stops naming the key; another value
 * stops it too. On: the mode says so (GET /config locationStockEnabled). No right of its own. Here and not in core: the
 * answer needs the connectors' descriptors.
 */
class LocationStockKeyTest {

	private static final String KEY = NodeOwnership.LOCATION_STOCK_KEY;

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
	@DisplayName("Absent, blank or false: off; true (any case, trimmed) on a ParaFendri store: on, the mode says so")
	void values() {
		assertEquals("locationstock.enabled", KEY);
		assertFalse(NodeOwnership.isLocationStockSet(parafendriStore()), "absent");
		assertFalse(NodeOwnership.isLocationStockSet(parafendriStore().withProperty(KEY, " ")), "blank");
		assertFalse(NodeOwnership.isLocationStockSet(parafendriStore().withProperty(KEY, "false")));
		assertTrue(NodeOwnership.isLocationStockSet(parafendriStore().withProperty(KEY, " TRUE ")));
		assertTrue(TestModes.of(on()).isLocationStockEnabled(), "the mode");
		assertFalse(TestModes.of(parafendriStore()).isLocationStockEnabled());
		// off needs nothing: a store without an ERP, or with another connector, starts as before
		assertFalse(TestModes.of(Installations.type("store").withProperty(KEY, "false")).isLocationStockEnabled());
		assertFalse(TestModes.of(parafendriStore().withProperty("erp.connector", "emtop")).isLocationStockEnabled());
		// the ability alone: a ParaFendri store whose supply is its head office's may show it too
		assertTrue(NodeOwnership.isLocationStockSet(on().withProperty("ownership.supply", "LOCAL")));
	}

	@Test
	@DisplayName("Another value, a head office, a connector that does not read it (or none): the startup stops naming the"
			+ " key")
	void refused() {
		IllegalStateException wrong = assertThrows(IllegalStateException.class,
				() -> NodeOwnership.isLocationStockSet(parafendriStore().withProperty(KEY, "yes")));
		assertTrue(wrong.getMessage().startsWith("Invalid value 'yes' for property locationstock.enabled"),
				wrong.getMessage());

		MockEnvironment headOffice = Installations.type("headoffice").withProperty(KEY, "true");
		IllegalStateException ho = assertThrows(IllegalStateException.class,
				() -> NodeOwnership.isLocationStockSet(headOffice));
		assertTrue(ho.getMessage().contains("a head office has no till"), ho.getMessage());
		assertTrue(ho.getMessage().contains(KEY), ho.getMessage());

		for (String connector : new String[] { "emtop", "happyness", "none" }) {
			MockEnvironment env = on().withProperty("erp.connector", connector);
			IllegalStateException noAbility = assertThrows(IllegalStateException.class,
					() -> NodeOwnership.isLocationStockSet(env), connector);
			assertTrue(noAbility.getMessage().startsWith("Invalid combination: locationstock.enabled=true without a"
					+ " connector that reads the stock of every location"), noAbility.getMessage());
			assertTrue(noAbility.getMessage().contains("parafendri"), noAbility.getMessage());
		}
		IllegalStateException noErp = assertThrows(IllegalStateException.class,
				() -> NodeOwnership.isLocationStockSet(Installations.type("store").withProperty(KEY, "true")));
		assertTrue(noErp.getMessage().contains("without a connector"), noErp.getMessage());
		// 3.7.0, step Z1: ZEN own stores too
		assertEquals(Arrays.asList("parafendri", "zen"), ErpAbilities.connectorsWith(ErpAbility.LOCATION_STOCK));
		// the same check stops the mode, so the application never starts
		assertThrows(IllegalStateException.class, () -> TestModes.of(on().withProperty("erp.connector", "emtop")));
	}

	@Test
	@DisplayName("The real files: ParaFendri's store has the line (3.7.0), on; without it, off; the store type file"
			+ " says false")
	void files() {
		MockEnvironment parafendri = Installations.machine("customers/parafendri-store.properties");
		assertTrue(NodeOwnership.isLocationStockSet(parafendri), "on: switched on in the customer file (3.7.0)");
		parafendri.setProperty(KEY, "false");
		assertFalse(NodeOwnership.isLocationStockSet(parafendri));
		assertEquals("false", Installations.type("store").getProperty(KEY), "the store type file");
		assertFalse(NodeOwnership.isLocationStockSet(Installations.type("store")));
	}
}
