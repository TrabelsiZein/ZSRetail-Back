package com.digithink.zsretail.core.storeuser;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * 3.13.0: the users and the roles of the stores managed at the head office (docs/modules/store-users.md): its two rights, for the
 * users and the roles together, given to ADMIN on a head office with user.enabled=true.
 */
public final class StoreUserSettings {

	public static final String READ = "read:admin-headoffice-store-users";
	public static final String WRITE = "write:admin-headoffice-store-users";
	public static final Set<String> HEAD_OFFICE_PERMISSIONS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(READ, WRITE)));

	private StoreUserSettings() {
	}
}
