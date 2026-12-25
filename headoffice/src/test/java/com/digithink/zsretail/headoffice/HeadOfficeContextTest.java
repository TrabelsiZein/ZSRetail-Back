package com.digithink.zsretail.headoffice;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.digithink.zsretail.core.support.WholeContext;
import com.digithink.zsretail.headoffice.paymentmethod.HoPaymentMethodListAPI;

/** 3.12.0: every bean of the head office application, created together ({@link WholeContext}). */
class HeadOfficeContextTest {

	@TempDir
	Path folder;

	@Test
	@DisplayName("The head office of ZEN's own stores: every bean is created, the payment methods' too")
	void headOffice() {
		WholeContext.of(HeadOfficeApplication.class, "headoffice", "zen-own-headoffice.properties", folder,
				context -> assertEquals(1, context.getBeanNamesForType(HoPaymentMethodListAPI.class).length));
	}
}
