package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.enumeration.BadgePermission;

/**
 * 3.6.0 (ZEN): the section till-line-rights of db/3.6.0/update.sql (a separate script during the development) gives the
 * two cart rights (BadgePermission.CART) to every role of a store, where missing, and nothing else: the keys it inserts
 * are exactly the registry's, no role is filtered by name, the insert is guarded on a store (a role already holds a
 * till right), on the right being absent and on the pass from 3.5.0 (a second run never gives back a right a store took
 * away).
 */
class TillLineRightsScriptTest {

	@Test
	@DisplayName("3.6.0: the till-line-rights section inserts exactly the keys of BadgePermission.CART, for every role, where"
			+ " missing, on a store only, on the pass from 3.5.0 only")
	void scriptGivesTheCartRights() throws Exception {
		String whole;
		try (InputStream in = TillLineRightsScriptTest.class.getResourceAsStream("/db/3.6.0/update.sql")) {
			assertTrue(in != null, "db/3.6.0/update.sql on the class path");
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		int start = whole.indexOf("-- >>> section till-line-rights");
		int end = whole.indexOf("-- <<< section till-line-rights");
		assertTrue(start >= 0 && end > start, "the section till-line-rights in db/3.6.0/update.sql");
		String script = whole.substring(start, end);
		// the rights only on the pass from 3.5.0: APP_VERSION is set to 3.6.0 after the section
		assertTrue(script.contains("IF EXISTS (SELECT 1 FROM APP_VERSION WHERE version = '3.5.0')"), "the pass from 3.5.0");
		assertTrue(whole.indexOf("UPDATE APP_VERSION SET version = '3.6.0'") > end, "the version set after the section");
		Set<String> inserted = new TreeSet<>();
		Matcher keys = Pattern.compile("\\('(till:[a-z-]+)'\\)").matcher(script);
		while (keys.find()) {
			inserted.add(keys.group(1));
		}
		Set<String> expected = new TreeSet<>();
		BadgePermission.CART.forEach(action -> expected.add(action.key()));
		assertEquals(expected, inserted, "the keys inserted");

		String code = script.replaceAll("(?m)--.*$", "");
		assertTrue(code.contains("INSERT INTO app_role_permission (role_id, permission_key)"), "one insert");
		assertTrue(code.contains("FROM app_role r"), "from every role");
		assertFalse(code.contains("r.name"), "no role filtered by name");
		// a store is a database where a role holds a till right: never the ho_store table, which a store made before the
		// two WARs (2.x) has, empty
		assertTrue(code.contains("EXISTS (SELECT 1 FROM app_role_permission WHERE permission_key LIKE N'till:%')"),
				"a store only");
		assertFalse(code.contains("ho_store"), "not recognised by ho_store");
		assertTrue(code.contains("WHERE NOT EXISTS (SELECT 1 FROM app_role_permission p WHERE p.role_id = r.id"
				+ " AND p.permission_key = k.permission_key)"), "only where missing");
		assertFalse(code.toUpperCase().contains("DELETE"), "nothing removed");
		assertFalse(code.contains("UPDATE APP_VERSION"), "the version left to update.sql");
	}
}
