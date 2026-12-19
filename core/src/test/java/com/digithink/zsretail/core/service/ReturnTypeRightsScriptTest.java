package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.TreeSet;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import com.digithink.zsretail.core.model.enumeration.BadgePermission;

/**
 * 3.9.1 (ZEN): the section return-type-rights of db/3.9.1/update.sql gives the two rights of a return's type
 * (BadgePermission.RETURN_TYPES) to every role holding till:make-return, once: its INSERT run on H2, its guard read.
 */
class ReturnTypeRightsScriptTest {

	private static String section() throws Exception {
		try (InputStream in = ReturnTypeRightsScriptTest.class.getResourceAsStream("/db/3.9.1/update.sql")) {
			String whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			int start = whole.indexOf("-- >>> section return-type-rights");
			int end = whole.indexOf("-- <<< section return-type-rights");
			assertTrue(start >= 0 && end > start, "the section return-type-rights in db/3.9.1/update.sql");
			return whole.substring(start, end).replaceAll("(?m)--.*$", "");
		}
	}

	@Test
	@DisplayName("The INSERT: the two rights to each role holding till:make-return, a custom one too, and to no other")
	void everyRoleThatMakesReturns() throws Exception {
		String code = section();
		String insert = code.substring(code.indexOf("INSERT INTO"), code.indexOf(";", code.indexOf("INSERT INTO")));
		JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
				"jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1;MODE=MSSQLServer"));
		jdbc.execute("CREATE TABLE app_role_permission (role_id BIGINT, permission_key VARCHAR(255))");
		for (Object[] row : new Object[][] { { 1, "till:make-return" }, { 1, "read:home" }, { 2, "till:make-return" },
				{ 3, "till:apply-line-discount" }, { 9, "till:make-return" } }) {
			jdbc.update("INSERT INTO app_role_permission VALUES (?, ?)", row);
		}
		assertEquals(6, jdbc.update(insert));
		for (BadgePermission action : BadgePermission.RETURN_TYPES) {
			assertEquals(Arrays.asList(1L, 2L, 9L), jdbc.queryForList(
					"SELECT role_id FROM app_role_permission WHERE permission_key = ? ORDER BY role_id", Long.class, action.key()),
					action.key());
		}
		assertEquals(new TreeSet<>(Arrays.asList("till:cash-refund", "till:issue-return-voucher")),
				new TreeSet<>(jdbc.queryForList("SELECT permission_key FROM app_role_permission WHERE permission_key NOT IN"
						+ " ('till:make-return', 'read:home', 'till:apply-line-discount')", String.class)));
	}

	@Test
	@DisplayName("Once: nothing when a role holds one of them already, so a right taken away is never given back; nothing removed")
	void once() throws Exception {
		String code = section();
		assertTrue(code.contains("ELSE IF EXISTS (SELECT 1 FROM app_role_permission WHERE permission_key IN"
				+ " (N'till:cash-refund', N'till:issue-return-voucher'))"), code);
		assertFalse(code.toUpperCase().contains("DELETE"), "nothing removed");
		assertFalse(code.contains("UPDATE APP_VERSION"), "the version left to the end of update.sql");
	}
}
