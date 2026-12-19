package com.digithink.zsretail.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import javax.persistence.Column;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 3.10.0: db/3.10.0/update.sql, section loyalty-level-key: the column as LoyaltyProgramLevel maps it, guarded; the levels
 * of before given a key computed from what the head office and its stores both hold, only where there is none (a second
 * run changes nothing). HASHBYTES is SQL Server's: the UPDATE itself is run on a local database, not here.
 */
class LoyaltyLevelKeyScriptTest {

	private static String section() throws Exception {
		try (InputStream in = LoyaltyLevelKeyScriptTest.class.getResourceAsStream("/db/3.10.0/update.sql")) {
			String whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			int start = whole.indexOf("-- >>> section loyalty-level-key");
			int end = whole.indexOf("-- <<< section loyalty-level-key");
			assertTrue(start >= 0 && end > start, "the section loyalty-level-key in db/3.10.0/update.sql");
			return whole.substring(start, end).replaceAll("(?m)--.*$", "").replaceAll("\\s+", " ").trim()
					.toLowerCase(Locale.ROOT);
		}
	}

	@Test
	@DisplayName("The column, guarded, as the entity maps it: varchar(36), nullable")
	void column() throws Exception {
		Column mapped = LoyaltyProgramLevel.class.getDeclaredField("levelKey").getAnnotation(Column.class);
		assertEquals("level_key", mapped.name());
		assertTrue(mapped.nullable());
		assertTrue(section().contains("if object_id(n'loyalty_program_level', n'u') is not null and"
				+ " col_length(n'loyalty_program_level', n'level_key') is null alter table loyalty_program_level add "
				+ mapped.name() + " varchar(" + mapped.length() + ");"), section());
	}

	@Test
	@DisplayName("The levels of before: one UPDATE, only where no key is; from the code, the name and the points, never random")
	void existingLevels() throws Exception {
		String section = section();
		assertEquals(2, section.split("update l set level_key").length, "one UPDATE");
		assertTrue(section.contains("where l.level_key is null;"), section);
		assertTrue(section.contains("concat(p.program_code, n'|', l.name, n'|', l.min_points)"), section);
		assertTrue(!section.contains("newid"), "the same key at the head office and at its stores");
		assertTrue(!section.contains("levels_reclass_requested_at"), "no reclassification asked");
	}
}
