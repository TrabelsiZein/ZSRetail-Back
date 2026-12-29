package com.digithink.zsretail.core.storeuser;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;

import com.digithink.zsretail.core.controller.AppRoleAPI;

/**
 * 3.13.0: every right a role of a store may hold in this version, whatever the modules that are on: what a head office may tick on
 * the roles of its stores, and what a store takes of a role it receives. A right that is not here comes from a newer head office:
 * the store leaves it out and tells it. A new right of a store goes into AppRoleAPI's list or here ({@code StoreRightsTest}).
 */
public final class StoreRights {

	/** The rights of the modules AppRoleAPI's list does not have. */
	private static final Collection<String> OF_MODULES = Arrays.asList(
			"read:admin-ticket-templates", "write:admin-ticket-templates",
			"read:admin-sellers", "write:admin-sellers", "read:admin-report-sellers",
			"read:admin-holink-status", "read:admin-holink-deliveries",
			"read:admin-transfer-receptions", "write:admin-transfer-receptions",
			"read:admin-conventions", "write:admin-conventions",
			"read:admin-communication", "write:admin-communication", "write:admin-communication-campaigns",
			"write:admin-loyalty-levels-run");

	private static final Set<String> ALL;
	static {
		Set<String> all = new TreeSet<>(AppRoleAPI.getAllPermissions());
		all.addAll(OF_MODULES);
		ALL = Collections.unmodifiableSet(all);
	}

	private StoreRights() {
	}

	public static Set<String> all() {
		return ALL;
	}

	public static boolean knows(String right) {
		return right != null && ALL.contains(right);
	}

	/** The rights of this collection no store of this version has. */
	public static Set<String> unknown(Collection<String> rights) {
		Set<String> unknown = new TreeSet<>(rights);
		unknown.removeAll(ALL);
		return unknown;
	}
}
