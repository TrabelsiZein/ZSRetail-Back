package com.digithink.zsretail.core.storesetting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.enumeration.ConfigType;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.service.PaymentMethodService;
import com.digithink.zsretail.core.service.ZZDataInitializer;
import com.digithink.zsretail.core.storesetting.StoreSettingCatalogue.Setting;
import com.digithink.zsretail.core.support.TestModes;

/** 3.12.0 (ZEN): the settings a head office may send, against the rows a store really has. */
class StoreSettingCatalogueTest {

	/** The rows of a new store with the sellers on. */
	private static Map<String, GeneralSetup> storeRows() {
		Map<String, GeneralSetup> rows = new HashMap<>();
		GeneralSetupRepository repository = mock(GeneralSetupRepository.class);
		when(repository.findByCode(anyString())).thenAnswer(call -> Optional.ofNullable(rows.get(call.getArgument(0))));
		when(repository.save(any())).thenAnswer(call -> {
			GeneralSetup row = call.getArgument(0);
			rows.put(row.getCode(), row);
			return row;
		});
		ZZDataInitializer initializer = new ZZDataInitializer();
		ReflectionTestUtils.setField(initializer, "applicationModeService",
				TestModes.of(new MockEnvironment().withProperty("seller.enabled", "true")));
		ReflectionTestUtils.setField(initializer, "generalSetupRepository", repository);
		ReflectionTestUtils.invokeMethod(initializer, "ensureAllGeneralSetupConfigs");
		return rows;
	}

	@Test
	@DisplayName("Every setting is a row of a store, changeable, of the same type and choices, and its first value is accepted")
	void asTheStoreHasThem() {
		Map<String, GeneralSetup> rows = storeRows();
		assertEquals(37, StoreSettingCatalogue.all().size());
		for (Setting setting : StoreSettingCatalogue.all()) {
			GeneralSetup row = rows.get(setting.getCode());
			assertNotNull(row, setting.getCode());
			assertEquals(row.getConfigType(), setting.getType(), setting.getCode());
			assertFalse(Boolean.TRUE.equals(row.getReadOnly()), setting.getCode());
			if (setting.getType() == ConfigType.SELECT) {
				assertEquals(row.getConfigOptions(), String.join(",", setting.getOptions()), setting.getCode());
			}
			assertEquals(row.getValeur() == null ? "" : row.getValeur(),
					StoreSettingCatalogue.checked(setting.getCode(), row.getValeur()), setting.getCode());
		}
	}

	@Test
	@DisplayName("The settings kept at the store are not in the list, nor those that travel with the payment methods")
	void leftOut() {
		List<String> out = Arrays.asList("DEFAULT_LOCATION", "PASSENGER_CUSTOMER", "RESPONSIBILITY_CENTER", "CASH_DRAWER_OWNER",
				"CASHIER_CHANGE", "CASHIER_CHANGE_COUNT", "POS_AMOUNTS_3_DECIMALS");
		out.forEach(code -> assertFalse(StoreSettingCatalogue.find(code).isPresent(), code));
		PaymentMethodService.settingCodes().forEach(code -> assertFalse(StoreSettingCatalogue.find(code).isPresent(), code));
		assertTrue(StoreSettingCatalogue.codes().stream().noneMatch(code -> code.startsWith("ERP_SYNC")));
		assertEquals(StoreSettingRefusal.UNKNOWN_SETTING, refusal("DEFAULT_LOCATION", "S1"));
	}

	@Test
	@DisplayName("A value the setting does not take is refused; the spaces around it are left out")
	void values() {
		String[][] refused = { { "LOYALTY_ENABLED", "yes" }, { "LOYALTY_ENABLED", "" }, { "SELLER_MODE", "NEVER" },
				{ "POS_MANAGEMENT_IDLE_MINUTES", "0" }, { "POS_MANAGEMENT_IDLE_MINUTES", "61" }, { "TILL_GRANT_MAX_MINUTES", "-1" },
				{ "MAX_DAYS_FOR_RETURN", "1.5" }, { "FIXED_OPENING_AMOUNT", "0" }, { "FIXED_OPENING_AMOUNT", "10.1234" },
				{ "FIXED_OPENING_AMOUNT", "10,5" }, { "EVENTLOG_KEEP_STEP_MONTHS", "601" }, { "TAX_STAMP_VALUE_MILLIMES", "" },
				{ "TAX_STAMP_ERP_ITEM_CODE", String.join("", java.util.Collections.nCopies(256, "x")) } };
		for (String[] one : refused) {
			assertEquals(StoreSettingRefusal.INVALID_VALUE, refusal(one[0], one[1]), one[0] + " " + one[1]);
		}
		assertEquals("true", StoreSettingCatalogue.checked("LOYALTY_ENABLED", " true "));
		assertEquals("", StoreSettingCatalogue.checked("MAX_DAYS_FOR_RETURN", null));
		assertEquals("100.500", StoreSettingCatalogue.checked("FIXED_OPENING_AMOUNT", "100.500"));
		assertTrue(StoreSettingCatalogue.same("FIXED_OPENING_AMOUNT", "100.500", "100.5"));
		assertTrue(StoreSettingCatalogue.same("LOYALTY_ENABLED", "true", "TRUE"));
		assertTrue(StoreSettingCatalogue.same("TAX_STAMP_ERP_ITEM_CODE", "", null));
		assertFalse(StoreSettingCatalogue.same("TAX_STAMP_ERP_ITEM_CODE", "a", "A"));
		assertFalse(StoreSettingCatalogue.same("MAX_DAYS_FOR_RETURN", "", "10"));
	}

	private static String refusal(String code, String value) {
		return assertThrows(StoreSettingRefusal.class, () -> StoreSettingCatalogue.checked(code, value)).getCode();
	}
}
