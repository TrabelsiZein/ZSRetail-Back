package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 3.6.0: the section ticket-settings-dropped of db/3.6.0/update.sql drops what 3.5.0 kept as source data. A General setup
 * row the change log names is kept (general_setup_change_log.general_setup_id is not null: its foreign key refused the
 * delete of the first version of the section, found on pos_franchise_customer); each column only when there; the A4
 * invoices' footer note never touched; the retired codes the ones GeneralSetupService still hides.
 */
class TicketSettingsDroppedScriptTest {

	@Test
	@DisplayName("3.6.0: the old ticket settings dropped, a row named in the change log kept, every statement guarded")
	void guardedDrop() throws Exception {
		String whole;
		try (InputStream in = TicketSettingsDroppedScriptTest.class.getResourceAsStream("/db/3.6.0/update.sql")) {
			assertTrue(in != null, "db/3.6.0/update.sql on the class path");
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		int start = whole.indexOf("-- >>> section ticket-settings-dropped");
		int end = whole.indexOf("-- <<< section ticket-settings-dropped");
		assertTrue(start >= 0 && end > start, "the section ticket-settings-dropped in db/3.6.0/update.sql");
		String code = whole.substring(start, end).replaceAll("(?m)--.*$", "").replaceAll("\\s+", " ");

		assertTrue(code.contains("AND NOT EXISTS (SELECT 1 FROM general_setup_change_log l WHERE l.general_setup_id = general_setup.id)"),
				"a row the change log names is kept");
		assertTrue(code.contains("IF OBJECT_ID(N'general_setup_change_log', N'U') IS NOT NULL"), "the change log may be absent");
		for (String retired : GeneralSetupService.RETIRED_CODES) {
			assertTrue(code.contains("'" + retired + "'"), retired);
		}
		for (String column : new String[] { "receipt_print_address", "receipt_show_thank_you", "receipt_thank_you_text",
				"receipt_show_software_label", "receipt_footer_text" }) {
			assertTrue(code.contains("IF COL_LENGTH(N'company_information', N'" + column + "') IS NOT NULL BEGIN ALTER TABLE"
					+ " company_information DROP COLUMN " + column + ";"), column + " dropped only when there");
		}
		assertFalse(code.contains("invoice_footer_note"), "the A4 invoices' footer note stays");
	}
}
