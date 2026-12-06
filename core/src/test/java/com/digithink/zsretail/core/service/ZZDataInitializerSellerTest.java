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
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.enumeration.ConfigType;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.seller.SellerSettings;
import com.digithink.zsretail.core.support.TestModes;

/**
 * 3.7.0, sellers: the General setup row SELLER_MODE (OPTIONAL, a SELECT of OPTIONAL / MANDATORY) is created at the start
 * of a store with seller.enabled=true only: off, or a head office (true there is ignored), no row; a row that exists
 * keeps its value. The private ensureAllGeneralSetupConfigs() over an in-memory table (no Spring context).
 */
class ZZDataInitializerSellerTest {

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

	private static MockEnvironment on() {
		return new MockEnvironment().withProperty("seller.enabled", "true");
	}

	@Test
	@DisplayName("A store with the module on gets SELLER_MODE = OPTIONAL, changeable, its two options")
	void onAStoreWithTheModule() throws Exception {
		for (ApplicationModeService store : Arrays.asList(TestModes.of(on()), TestModes.of(TestModes.erpOwners(on())))) {
			GeneralSetup row = start(store, Collections.emptyMap()).get(SellerSettings.MODE);
			assertEquals(SellerSettings.OPTIONAL, row.getValeur());
			assertEquals(ConfigType.SELECT, row.getConfigType());
			assertEquals("OPTIONAL,MANDATORY", row.getConfigOptions());
			assertFalse(Boolean.TRUE.equals(row.getReadOnly()));
			assertTrue(row.getDescription().length() <= 255);
		}
	}

	@Test
	@DisplayName("Off, a wrong value, or a head office with seller.enabled=true: no row")
	void noRowElsewhere() throws Exception {
		for (ApplicationModeService mode : Arrays.asList(TestModes.standalone(), TestModes.erp(),
				TestModes.of(new MockEnvironment().withProperty("seller.enabled", "yes")),
				TestModes.of(on().withProperty("node.type", "HEAD_OFFICE")))) {
			Set<String> saved = start(mode, Collections.emptyMap()).keySet();
			assertFalse(saved.contains(SellerSettings.MODE), saved.toString());
		}
	}

	@Test
	@DisplayName("A row that exists keeps its value (MANDATORY stays MANDATORY)")
	void anExistingRowIsNotTouched() throws Exception {
		GeneralSetup mandatory = new GeneralSetup();
		mandatory.setCode(SellerSettings.MODE);
		mandatory.setValeur(SellerSettings.MANDATORY);
		Map<String, GeneralSetup> saved = start(TestModes.of(on()), Collections.singletonMap(SellerSettings.MODE, mandatory));
		assertFalse(saved.containsKey(SellerSettings.MODE));
		assertEquals(SellerSettings.MANDATORY, mandatory.getValeur());
	}
}
