package com.digithink.zsretail.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.time.LocalDate;
import java.util.Locale;

import javax.persistence.Column;

import org.hibernate.dialect.SQLServer2012Dialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 3.10.0: db/3.10.0/update.sql, section loyalty-suspension: the two columns as LoyaltyProgram maps them, each guarded (a
 * second run, or a database already at 3.10.0 without them, is safe), no data.
 */
class LoyaltySuspensionScriptTest {

	@Test
	@DisplayName("Two nullable date columns in Hibernate's form, each added only where it is missing; no data touched")
	void columns() throws Exception {
		String section = section();
		String date = new SQLServer2012Dialect().getTypeName(Types.DATE);
		for (String name : new String[] { "redemptionSuspendedFrom", "redemptionSuspendedTo" }) {
			assertEquals(LocalDate.class, LoyaltyProgram.class.getDeclaredField(name).getType());
			Column mapped = LoyaltyProgram.class.getDeclaredField(name).getAnnotation(Column.class);
			assertTrue(mapped.nullable());
			assertTrue(section.contains("if object_id(n'loyalty_program', n'u') is not null and"
					+ " col_length(n'loyalty_program', n'" + mapped.name() + "') is null alter table loyalty_program add "
					+ mapped.name() + " " + date + ";"), section);
		}
		assertEquals(3, section.split("alter table").length, "two columns, nothing else");
		assertFalse(section.contains("update "), section);
	}

	private static String section() throws Exception {
		try (InputStream in = LoyaltySuspensionScriptTest.class.getResourceAsStream("/db/3.10.0/update.sql")) {
			String whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			int start = whole.indexOf("-- >>> section loyalty-suspension");
			int end = whole.indexOf("-- <<< section loyalty-suspension");
			assertTrue(start > 0 && end > start, "the section");
			return whole.substring(start, end).replaceAll("(?m)^--.*$", " ").replaceAll("\\s+", " ")
					.toLowerCase(Locale.ROOT);
		}
	}
}
