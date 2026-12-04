package com.digithink.zsretail.core.posaccess;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.dto.PosManagementConfigDTO;

/** 3.6.0, "Gestion" from a POS machine, B1: how the three General setup rows are read. */
class PosManagementSettingsTest {

	private static PosManagementConfigDTO read(String forCashiers, String badge, String idleMinutes) {
		Map<String, String> rows = new HashMap<>();
		rows.put(PosManagementSettings.FOR_CASHIERS, forCashiers);
		rows.put(PosManagementSettings.BADGE, badge);
		rows.put(PosManagementSettings.IDLE_MINUTES, idleMinutes);
		return PosManagementSettings.read(rows::get);
	}

	@Test
	@DisplayName("The rows absent (a database before the first 3.6.0 start): the button not for cashiers, the badge accepted, 5 minutes")
	void absentRowsAreTheDefaults() {
		PosManagementConfigDTO settings = read(null, null, null);
		assertFalse(settings.isForCashiers());
		assertTrue(settings.isBadge());
		assertEquals(5, settings.getIdleMinutes());
	}

	@Test
	@DisplayName("The seeded values read as the rows absent: an existing store changes nothing until someone changes a row")
	void seededValuesAreTheDefaults() {
		assertEquals(read(null, null, null), read(PosManagementSettings.FOR_CASHIERS_DEFAULT,
				PosManagementSettings.BADGE_DEFAULT, String.valueOf(PosManagementSettings.DEFAULT_IDLE_MINUTES)));
	}

	@Test
	@DisplayName("The button for cashiers: only \"true\" (any case, spaces ignored) turns it on")
	void forCashiersOnlyWithTrue() {
		for (String on : Arrays.asList("true", "TRUE", " True ")) {
			assertTrue(read(on, null, null).isForCashiers(), on);
		}
		for (String off : Arrays.asList("false", "", " ", "yes", "1", "oui")) {
			assertFalse(read(off, null, null).isForCashiers(), "'" + off + "'");
		}
	}

	@Test
	@DisplayName("The badge: only \"false\" (any case, spaces ignored) closes it")
	void badgeClosedOnlyWithFalse() {
		for (String off : Arrays.asList("false", "FALSE", " False ")) {
			assertFalse(read(null, off, null).isBadge(), off);
		}
		for (String on : Arrays.asList("true", "", " ", "no", "0")) {
			assertTrue(read(null, on, null).isBadge(), "'" + on + "'");
		}
	}

	@Test
	@DisplayName("The minutes: a positive whole number is kept; zero, a negative, a decimal, a text or a blank is 5")
	void idleMinutes() {
		assertEquals(2, read(null, null, "2").getIdleMinutes());
		assertEquals(15, read(null, null, " 15 ").getIdleMinutes());
		for (String wrong : Arrays.asList("0", "-3", "2.5", "2,5", "five", "", " ")) {
			assertEquals(5, read(null, null, wrong).getIdleMinutes(), "'" + wrong + "'");
		}
	}

	@Test
	@DisplayName("The three descriptions fit general_setup.description (varchar 255)")
	void descriptionsFitTheColumn() {
		for (String description : Arrays.asList(PosManagementSettings.FOR_CASHIERS_DESCRIPTION,
				PosManagementSettings.BADGE_DESCRIPTION, PosManagementSettings.IDLE_MINUTES_DESCRIPTION)) {
			assertTrue(description.length() <= 255, description.length() + ": " + description);
		}
	}
}
