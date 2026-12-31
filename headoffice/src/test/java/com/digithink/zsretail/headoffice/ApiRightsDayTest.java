package com.digithink.zsretail.headoffice;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.digithink.zsretail.core.security.ApiRightsLog;
import com.digithink.zsretail.core.security.SignInPath;
import com.digithink.zsretail.core.support.WholeContext;

/** 3.12.0, the rights of the API, step 3: the roles of a head office on every address of it that is not a read. */
class ApiRightsDayTest {

	@TempDir
	Path folder;

	@ParameterizedTest(name = "apirights.mode={0}")
	@ValueSource(strings = { "LOG", "REFUSE" })
	@DisplayName("The log and the answers say what the list says, for the administrator and the responsible")
	void everyAddress(String mode) {
		WholeContext.of(HeadOfficeApplication.class, "headoffice", "zen-own-headoffice.properties", folder, context -> {
			try (ApiRightsLog log = new ApiRightsLog(context)) {
				SignInPath path = new SignInPath(context, true, folder);
				for (String login : new String[] { SignInPath.ADMIN, SignInPath.RESPONSIBLE }) {
					String token = path.signIn(login, SignInPath.password(login));
					Set<String> wrong = log.differences(path, login, token, "REFUSE".equals(mode));
					assertTrue(wrong.isEmpty(), login + ": " + String.join("\n", wrong));
				}
			}
		}, "ownership.catalogue=LOCAL", "erp.connector=none", "erp.sync.enabled=false", "headoffice.stock.enabled=true",
				"headoffice.supply.source=HEAD_OFFICE", "itemdiscount.enabled=true", "paymentmethod.enabled=true",
				"storesettings.enabled=true", "storejobs.enabled=true", "seller.enabled=true", "convention.enabled=true", "communication.enabled=true",
				"apirights.mode=" + mode);
	}
}
