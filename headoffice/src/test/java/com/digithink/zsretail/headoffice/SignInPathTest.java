package com.digithink.zsretail.headoffice;

import java.nio.file.Path;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.digithink.zsretail.core.security.SignInPath;
import com.digithink.zsretail.core.support.WholeContext;

/** 3.12.0, the rights of the API, steps 1 and 2: {@link SignInPath} on a head office without and with an ERP. */
class SignInPathTest {

	@TempDir
	Path folder;

	private void check(String file, String... lines) {
		WholeContext.of(HeadOfficeApplication.class, "headoffice", file, folder, context -> {
			try {
				new SignInPath(context, true, folder).checkAll();
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		}, lines);
	}

	@Test
	@DisplayName("A head office with its own catalogue")
	void own() {
		check("zen-own-headoffice.properties", "ownership.catalogue=LOCAL", "erp.connector=none", "erp.sync.enabled=false",
				"headoffice.stock.enabled=true", "headoffice.supply.source=HEAD_OFFICE", "itemdiscount.enabled=true",
				"paymentmethod.enabled=true");
	}

	@Test
	@DisplayName("A head office with an ERP")
	void erp() {
		check("zen-headoffice.properties", "convention.enabled=true", "itemdiscount.enabled=true", "paymentmethod.enabled=true");
	}
}
