package com.digithink.zsretail.core.returns;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.dto.ReturnModesConfigDTO;

/**
 * 3.7.0, exchange part 1a: how the store's return settings are read (a row absent is read as before 3.7.0), and the
 * 3.7.0 script adds the two new rows with the same values and descriptions as the application seeds.
 */
class ReturnSettingsTest {

	@Test
	@DisplayName("No row at all: cash refund off, voucher on, exchange off (a store of before 3.7.0)")
	void absentRowsAsBefore() {
		assertEquals(new ReturnModesConfigDTO(false, true, false), ReturnSettings.read(code -> null));
	}

	@Test
	@DisplayName("The seeded defaults: cash refund on, voucher on, exchange off")
	void seededDefaults() {
		Map<String, String> rows = new HashMap<>();
		rows.put(ReturnSettings.CASH_REFUND, "true");
		rows.put(ReturnSettings.VOUCHER, ReturnSettings.VOUCHER_DEFAULT);
		rows.put(ReturnSettings.EXCHANGE, ReturnSettings.EXCHANGE_DEFAULT);
		assertEquals(new ReturnModesConfigDTO(true, true, false), ReturnSettings.read(rows::get));
	}

	@Test
	@DisplayName("The voucher is off only for \"false\"; the exchange on only for \"true\"")
	void voucherAndExchangeValues() {
		assertFalse(ReturnSettings.voucher("false"));
		assertFalse(ReturnSettings.voucher(" FALSE "));
		assertTrue(ReturnSettings.voucher(""), "an empty value: on, as the row absent");
		assertTrue(ReturnSettings.voucher("true"));
		assertTrue(ReturnSettings.voucher(null));
		assertTrue(ReturnSettings.exchange(" True "));
		assertFalse(ReturnSettings.exchange(""));
		assertFalse(ReturnSettings.exchange("yes"));
		assertFalse(ReturnSettings.exchange(null));
	}

	@Test
	@DisplayName("The cash refund is read as before 3.7.0 (Boolean.parseBoolean)")
	void cashRefundAsBefore() {
		for (String value : new String[] { null, "", "true", "TRUE", "false", " true", "yes" }) {
			assertEquals(Boolean.parseBoolean(value), ReturnSettings.cashRefund(value), String.valueOf(value));
		}
	}

	@Test
	@DisplayName("An empty period (or only spaces, or the row absent) is no limit; a number is a period")
	void emptyPeriod() {
		assertTrue(ReturnSettings.noPeriod(null));
		assertTrue(ReturnSettings.noPeriod(""));
		assertTrue(ReturnSettings.noPeriod("  "));
		assertFalse(ReturnSettings.noPeriod("10"));
		assertFalse(ReturnSettings.noPeriod("0"));
	}

	@Test
	@DisplayName("The descriptions fit general_setup.description (varchar 255)")
	void descriptionsFit() {
		assertTrue(ReturnSettings.VOUCHER_DESCRIPTION.length() <= 255);
		assertTrue(ReturnSettings.EXCHANGE_DESCRIPTION.length() <= 255);
	}

	@Test
	@DisplayName("db/3.7.0/update.sql adds both rows on a store database only, guarded, with the seeded values and texts")
	void script() throws Exception {
		String sql;
		try (InputStream in = ReturnSettingsTest.class.getResourceAsStream("/db/3.7.0/update.sql")) {
			assertNotNull(in);
			sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		int start = sql.indexOf("-- >>> section return-settings");
		int end = sql.indexOf("-- <<< section return-settings");
		assertTrue(start > 0 && end > start, "the section is there");
		String section = sql.substring(start, end).replaceAll("(?m)--.*$", " ").replaceAll("\\s+", " ");
		assertTrue(section.contains("IF OBJECT_ID(N'quick_quantity', N'U') IS NOT NULL"), "a store database only");
		assertTrue(section.contains("IF NOT EXISTS (SELECT 1 FROM general_setup WHERE code = 'RETURN_VOUCHER_ENABLED')"));
		assertTrue(section.contains("IF NOT EXISTS (SELECT 1 FROM general_setup WHERE code = 'EXCHANGE_ENABLED')"));
		assertTrue(section.contains("'RETURN_VOUCHER_ENABLED', 'true', '" + ReturnSettings.VOUCHER_DESCRIPTION + "'"));
		assertTrue(section.contains("'EXCHANGE_ENABLED', 'false', '" + ReturnSettings.EXCHANGE_DESCRIPTION + "'"));
		assertFalse(section.toUpperCase().contains("UPDATE GENERAL_SETUP"), "an existing row keeps its value");
		assertTrue(end < sql.indexOf("-- >>> section release-notes"), "before the release notes");
	}
}
