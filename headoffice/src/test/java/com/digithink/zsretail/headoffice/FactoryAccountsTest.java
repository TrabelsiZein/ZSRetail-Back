package com.digithink.zsretail.headoffice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.nio.file.Path;
import java.util.Collections;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.digithink.zsretail.core.security.FactoryAccounts;
import com.digithink.zsretail.core.security.SignInPath;
import com.digithink.zsretail.core.support.WholeContext;

/** 3.12.0, the factory accounts by the real path on a head office, whose empty database always had the administrator alone. */
class FactoryAccountsTest {

	@TempDir
	Path folder;

	@Test
	@DisplayName("Only admin exists; a new password first, then another administrator is created and signs in")
	void emptyDatabase() {
		WholeContext.of(HeadOfficeApplication.class, "headoffice", "zen-headoffice.properties", folder, context -> {
			FactoryAccounts accounts = new FactoryAccounts(context, true, folder);
			String admin = accounts.newInstallation();
			accounts.create(admin, "sami", "ADMIN");
			assertNotNull(accounts.path.signIn("sami", SignInPath.password("sami")));
			assertEquals(Collections.emptyList(), accounts.shown(admin));
			accounts.forgottenByAdmin("Own-Pass-1");
		});
	}
}
