package com.digithink.zsretail.store;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.digithink.zsretail.core.service.PaymentMethodSettingsCheck;
import com.digithink.zsretail.core.support.WholeContext;
import com.digithink.zsretail.store.holink.controller.PaymentMethodStateAPI;
import com.digithink.zsretail.store.holink.service.PaymentMethodListWriter;
import com.digithink.zsretail.store.holink.service.PaymentMethodsDownHandler;
import com.digithink.zsretail.store.holink.service.SellersDownHandler;

/** 3.12.0: every bean of the store application, created together ({@link WholeContext}). */
class StoreContextTest {

	private static final Class<?>[] FOLLOWING = { PaymentMethodStateAPI.class, PaymentMethodListWriter.class,
			PaymentMethodsDownHandler.class, PaymentMethodSettingsCheck.class };

	@TempDir
	Path folder;

	@Test
	@DisplayName("An own store of ZEN given its payment methods from its head office: every bean is created")
	void storeThatFollows() {
		WholeContext.of(StoreApplication.class, "store", "zen-own-store.properties", folder, context -> {
			each(context, 1);
			discountsAreReadOnly(context);
		}, "ownership.payment-methods=HEAD_OFFICE");
	}

	/** 3.12.0: the discounts per item are the head office's: over every address of the store, they are only read. */
	private static void discountsAreReadOnly(ConfigurableApplicationContext context) {
		List<String> found = new ArrayList<>();
		context.getBeansOfType(RequestMappingHandlerMapping.class).values()
				.forEach(all -> all.getHandlerMethods().forEach((mapping, method) -> {
					boolean ofDiscounts = Arrays.stream(method.getMethod().getParameterTypes())
							.anyMatch(type -> type.getSimpleName().startsWith("ItemDiscount"))
							|| method.getBeanType().getSimpleName().startsWith("ItemDiscount")
							|| mapping.getPatternsCondition().getPatterns().stream()
									.anyMatch(address -> address.matches(".*(item-?discount|item-catalogue).*"));
					if (ofDiscounts) {
						found.add(mapping.getMethodsCondition().getMethods() + " " + mapping.getPatternsCondition().getPatterns());
					}
				}));
		Collections.sort(found);
		assertEquals(Arrays.asList("[GET] [/item-catalogue/discounts/{itemId}]", "[GET] [/item-catalogue/export]",
				"[GET] [/item-catalogue/filters]", "[GET] [/item-catalogue]"), found);
	}

	@Test
	@DisplayName("A store that decides itself (ZEN's own store): every bean is created, none of the head office's payment methods")
	void storeThatDecides() {
		WholeContext.of(StoreApplication.class, "store", "zen-own-store.properties", folder, context -> each(context, 0));
	}

	@Test
	@DisplayName("3.13.0: ParaFendri's store file as it is (payment methods and sellers HEAD_OFFICE): every bean is created, theirs too")
	void parafendriFollows() {
		WholeContext.of(StoreApplication.class, "store", "parafendri-store.properties", folder, context -> {
			each(context, 1);
			assertEquals(1, context.getBeanNamesForType(SellersDownHandler.class).length);
		});
	}

	private static void each(ConfigurableApplicationContext context, int expected) {
		for (Class<?> type : FOLLOWING) {
			assertEquals(expected, context.getBeanNamesForType(type).length, type.getSimpleName());
		}
	}
}
