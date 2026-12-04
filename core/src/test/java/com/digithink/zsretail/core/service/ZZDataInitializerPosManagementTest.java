package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.enumeration.ConfigType;
import com.digithink.zsretail.core.posaccess.PosManagementSettings;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.support.TestModes;

/**
 * 3.6.0, "Gestion" from a POS machine, B1: the three General setup rows are created at the start of a store (with or
 * without an ERP, linked to a head office or not) with their defaults, never on a head office, and a row that exists is
 * never touched. The private ensureAllGeneralSetupConfigs() over an in-memory table (no Spring context).
 */
class ZZDataInitializerPosManagementTest {

	private static final List<String> CODES = Arrays.asList(PosManagementSettings.FOR_CASHIERS,
			PosManagementSettings.BADGE, PosManagementSettings.IDLE_MINUTES);

	/** The rows the start saved, by code, over the rows already there. */
	private static Map<String, GeneralSetup> start(ApplicationModeService mode, Map<String, GeneralSetup> existing)
			throws Exception {
		Map<String, GeneralSetup> saved = new LinkedHashMap<>();
		GeneralSetupRepository rows = (GeneralSetupRepository) Proxy.newProxyInstance(
				GeneralSetupRepository.class.getClassLoader(), new Class<?>[] { GeneralSetupRepository.class },
				(proxy, method, args) -> {
					switch (method.getName()) {
						case "findByCode":
							return Optional.ofNullable(existing.get(args[0]));
						case "save":
							GeneralSetup row = (GeneralSetup) args[0];
							saved.put(row.getCode(), row);
							return row;
						default:
							throw new UnsupportedOperationException(method.getName());
					}
				});
		ZZDataInitializer initializer = new ZZDataInitializer();
		set(initializer, "applicationModeService", mode);
		set(initializer, "generalSetupRepository", rows);
		Method ensure = ZZDataInitializer.class.getDeclaredMethod("ensureAllGeneralSetupConfigs");
		ensure.setAccessible(true);
		ensure.invoke(initializer);
		return saved;
	}

	private static void set(Object target, String name, Object value) throws Exception {
		Field field = ZZDataInitializer.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}

	private static ApplicationModeService linkedStore() {
		return TestModes.of(new MockEnvironment().withProperty("headoffice.url", "http://localhost:888/zsretail/api")
				.withProperty("headoffice.api-key", "k"));
	}

	@Test
	@DisplayName("Every store gets the three rows at its start: the button not for cashiers, the badge accepted, 5 minutes")
	void aStoreGetsTheThreeRows() throws Exception {
		for (ApplicationModeService store : Arrays.asList(TestModes.standalone(), TestModes.erp(), linkedStore())) {
			Map<String, GeneralSetup> saved = start(store, Collections.emptyMap());
			assertTrue(saved.keySet().containsAll(CODES), "the three rows: " + saved.keySet());

			GeneralSetup forCashiers = saved.get(PosManagementSettings.FOR_CASHIERS);
			assertEquals("false", forCashiers.getValeur());
			assertEquals(ConfigType.BOOLEAN, forCashiers.getConfigType());

			GeneralSetup badge = saved.get(PosManagementSettings.BADGE);
			assertEquals("true", badge.getValeur());
			assertEquals(ConfigType.BOOLEAN, badge.getConfigType());

			GeneralSetup idle = saved.get(PosManagementSettings.IDLE_MINUTES);
			assertEquals("5", idle.getValeur());
			assertEquals(ConfigType.NUMBER, idle.getConfigType());

			for (String code : CODES) {
				GeneralSetup row = saved.get(code);
				assertFalse(Boolean.TRUE.equals(row.getReadOnly()), code + " can be changed on the General setup page");
				assertTrue(Boolean.TRUE.equals(row.getActive()), code + " active");
				assertTrue(row.getDescription() != null && row.getDescription().length() <= 255, code + " description");
			}
		}
	}

	@Test
	@DisplayName("A head office (with or without an ERP) never gets them: it has no till")
	void aHeadOfficeGetsNone() throws Exception {
		ApplicationModeService headOffice = TestModes.of(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE"));
		ApplicationModeService headOfficeWithErp = TestModes.of(TestModes.erpOwners(new MockEnvironment()
				.withProperty("node.type", "HEAD_OFFICE")));
		for (ApplicationModeService mode : Arrays.asList(headOffice, headOfficeWithErp)) {
			Set<String> saved = start(mode, Collections.emptyMap()).keySet();
			for (String code : CODES) {
				assertFalse(saved.contains(code), code + " on a head office: " + saved);
			}
		}
	}

	@Test
	@DisplayName("A row that exists keeps its value: a store that turned the button on is not turned off by a restart")
	void anExistingRowIsNotTouched() throws Exception {
		GeneralSetup on = new GeneralSetup();
		on.setCode(PosManagementSettings.FOR_CASHIERS);
		on.setValeur("true");
		Map<String, GeneralSetup> saved = start(TestModes.standalone(),
				Collections.singletonMap(PosManagementSettings.FOR_CASHIERS, on));
		assertFalse(saved.containsKey(PosManagementSettings.FOR_CASHIERS), "not saved again");
		assertEquals("true", on.getValeur());
		assertTrue(saved.containsKey(PosManagementSettings.BADGE) && saved.containsKey(PosManagementSettings.IDLE_MINUTES),
				"the two missing rows are created");
	}
}
