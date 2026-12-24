package com.digithink.zsretail.store;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ConfigurableApplicationContext;

import com.digithink.zsretail.core.service.PaymentMethodSettingsCheck;
import com.digithink.zsretail.core.support.WholeContext;
import com.digithink.zsretail.store.holink.controller.PaymentMethodStateAPI;
import com.digithink.zsretail.store.holink.service.PaymentMethodListWriter;
import com.digithink.zsretail.store.holink.service.PaymentMethodsDownHandler;

/** 3.12.0: every bean of the store application, created together ({@link WholeContext}). */
class StoreContextTest {

	private static final Class<?>[] FOLLOWING = { PaymentMethodStateAPI.class, PaymentMethodListWriter.class,
			PaymentMethodsDownHandler.class, PaymentMethodSettingsCheck.class };

	@TempDir
	Path folder;

	@Test
	@DisplayName("An own store of ZEN, its payment methods from its head office: every bean is created")
	void storeThatFollows() {
		WholeContext.of(StoreApplication.class, "store", "zen-own-store.properties", folder, context -> each(context, 1));
	}

	@Test
	@DisplayName("A store that decides itself (ParaFendri): every bean is created, none of the head office's payment methods")
	void storeThatDecides() {
		WholeContext.of(StoreApplication.class, "store", "parafendri-store.properties", folder, context -> each(context, 0));
	}

	private static void each(ConfigurableApplicationContext context, int expected) {
		for (Class<?> type : FOLLOWING) {
			assertEquals(expected, context.getBeanNamesForType(type).length, type.getSimpleName());
		}
	}
}
