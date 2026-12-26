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
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.controller.AppConfigAPI;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.enumeration.ConfigType;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.support.TestModes;

/**
 * 3.9.0, "passation de caisse": the General setup row CASHIER_CHANGE (OFF, a SELECT of OFF / WITHOUT_COUNT) is created at
 * the start of every store, never on a head office; a row that exists keeps its value. The private
 * ensureAllGeneralSetupConfigs() over an in-memory table (no Spring context).
 */
class ZZDataInitializerCashierChangeTest {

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

	@Test
	@DisplayName("Every store gets CASHIER_CHANGE = OFF, changeable, the two choices offered today")
	void onEveryStore() throws Exception {
		for (ApplicationModeService store : Arrays.asList(TestModes.standalone(), TestModes.erp())) {
			GeneralSetup row = start(store, Collections.emptyMap()).get(AppConfigAPI.CASHIER_CHANGE);
			assertEquals("OFF", row.getValeur());
			assertEquals(ConfigType.SELECT, row.getConfigType());
			assertEquals("OFF,WITHOUT_COUNT", row.getConfigOptions());
			assertFalse(Boolean.TRUE.equals(row.getReadOnly()));
			assertTrue(row.getDescription().length() <= 255);
		}
	}

	@Test
	@DisplayName("Step 6: every store gets CASHIER_CHANGE_COUNT = NEVER, its three choices; a head office none")
	void count() throws Exception {
		GeneralSetup row = start(TestModes.standalone(), Collections.emptyMap()).get(AppConfigAPI.CASHIER_CHANGE_COUNT);
		assertEquals("NEVER", row.getValeur());
		assertEquals(ConfigType.SELECT, row.getConfigType());
		assertEquals("NEVER,OPTIONAL,MANDATORY", row.getConfigOptions());
		assertFalse(Boolean.TRUE.equals(row.getReadOnly()));
		assertTrue(row.getDescription().length() <= 255);
		assertFalse(start(TestModes.of(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE")),
				Collections.emptyMap()).containsKey(AppConfigAPI.CASHIER_CHANGE_COUNT));
	}

	@Test
	@DisplayName("Step 3: every store gets FIXED_OPENING_AMOUNT, empty, a number; a head office none")
	void fixedOpeningAmount() throws Exception {
		GeneralSetup row = start(TestModes.standalone(), Collections.emptyMap()).get(AppConfigAPI.FIXED_OPENING_AMOUNT);
		assertEquals("", row.getValeur());
		assertEquals(ConfigType.NUMBER, row.getConfigType());
		assertTrue(row.getDescription().length() <= 255);
		assertFalse(start(TestModes.of(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE")),
				Collections.emptyMap()).containsKey(AppConfigAPI.FIXED_OPENING_AMOUNT));
	}

	@Test
	@DisplayName("Every store gets DRAWER_OPEN_BUTTON, off, a switch; a head office none")
	void drawerOpenButton() throws Exception {
		GeneralSetup row = start(TestModes.standalone(), Collections.emptyMap()).get(AppConfigAPI.DRAWER_OPEN_BUTTON);
		assertEquals("false", row.getValeur());
		assertEquals(ConfigType.BOOLEAN, row.getConfigType());
		assertTrue(row.getDescription().length() <= 255);
		assertFalse(start(TestModes.of(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE")),
				Collections.emptyMap()).containsKey(AppConfigAPI.DRAWER_OPEN_BUTTON));
	}

	@Test
	@DisplayName("3.9.1: every store gets PENDING_TICKETS_ENABLED, on, a switch; a head office none")
	void pendingTickets() throws Exception {
		GeneralSetup row = start(TestModes.standalone(), Collections.emptyMap()).get(AppConfigAPI.PENDING_TICKETS_ENABLED);
		assertEquals("true", row.getValeur());
		assertEquals(ConfigType.BOOLEAN, row.getConfigType());
		assertTrue(row.getDescription().length() <= 255);
		assertFalse(start(TestModes.of(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE")),
				Collections.emptyMap()).containsKey(AppConfigAPI.PENDING_TICKETS_ENABLED));
	}

	@Test
	@DisplayName("3.13.0: every store gets POS_GROUP_VARIANTS, off, a switch; a head office none")
	void posGroupVariants() throws Exception {
		GeneralSetup row = start(TestModes.standalone(), Collections.emptyMap()).get(AppConfigAPI.POS_GROUP_VARIANTS);
		assertEquals("false", row.getValeur());
		assertEquals(ConfigType.BOOLEAN, row.getConfigType());
		assertTrue(row.getDescription().length() <= 255);
		assertFalse(start(TestModes.of(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE")),
				Collections.emptyMap()).containsKey(AppConfigAPI.POS_GROUP_VARIANTS));
	}

	@Test
	@DisplayName("3.11.0: every store gets CASH_COUNT_INPUT = TOTAL, its two choices; a head office none")
	void cashCountInput() throws Exception {
		GeneralSetup row = start(TestModes.standalone(), Collections.emptyMap()).get(AppConfigAPI.CASH_COUNT_INPUT);
		assertEquals("TOTAL", row.getValeur());
		assertEquals(ConfigType.SELECT, row.getConfigType());
		assertEquals("TOTAL,NOTES_AND_COINS", row.getConfigOptions());
		assertFalse(Boolean.TRUE.equals(row.getReadOnly()));
		assertTrue(row.getDescription().length() <= 255);
		assertFalse(start(TestModes.of(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE")),
				Collections.emptyMap()).containsKey(AppConfigAPI.CASH_COUNT_INPUT));
	}

	@Test
	@DisplayName("3.9.1: every store gets the two rules of a prélèvement, nothing asked; a head office none")
	void withdrawalRules() throws Exception {
		java.util.Map<String, GeneralSetup> rows = start(TestModes.standalone(), Collections.emptyMap());
		GeneralSetup note = rows.get(AppConfigAPI.WITHDRAWAL_NOTE_REQUIRED);
		assertEquals("false", note.getValeur());
		assertEquals(ConfigType.BOOLEAN, note.getConfigType());
		assertTrue(note.getDescription().length() <= 255);
		GeneralSetup number = rows.get(AppConfigAPI.WITHDRAWAL_AUTHORISATION_NUMBER);
		assertEquals("NOT_ASKED", number.getValeur());
		assertEquals(ConfigType.SELECT, number.getConfigType());
		assertTrue(number.getDescription().length() <= 255);
		java.util.Map<String, GeneralSetup> headOffice = start(
				TestModes.of(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE")), Collections.emptyMap());
		assertFalse(headOffice.containsKey(AppConfigAPI.WITHDRAWAL_NOTE_REQUIRED));
		assertFalse(headOffice.containsKey(AppConfigAPI.WITHDRAWAL_AUTHORISATION_NUMBER));
	}

	@Test
	@DisplayName("A head office: no row; a row that exists is not touched")
	void noRowElsewhere() throws Exception {
		ApplicationModeService headOffice = TestModes.of(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE"));
		assertFalse(start(headOffice, Collections.emptyMap()).containsKey(AppConfigAPI.CASHIER_CHANGE));
		GeneralSetup on = new GeneralSetup();
		on.setCode(AppConfigAPI.CASHIER_CHANGE);
		on.setValeur("WITHOUT_COUNT");
		assertFalse(start(TestModes.standalone(), Collections.singletonMap(AppConfigAPI.CASHIER_CHANGE, on))
				.containsKey(AppConfigAPI.CASHIER_CHANGE));
		assertEquals("WITHOUT_COUNT", on.getValeur());
	}
}
