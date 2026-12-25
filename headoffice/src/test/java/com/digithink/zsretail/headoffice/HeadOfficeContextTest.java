package com.digithink.zsretail.headoffice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.service.PaymentMethodHeadOffice;
import com.digithink.zsretail.core.service.PaymentMethodService;
import com.digithink.zsretail.core.support.WholeContext;
import com.digithink.zsretail.headoffice.paymentmethod.HoPaymentMethodListAPI;
import com.digithink.zsretail.headoffice.service.DownDomainProvider;

/** 3.12.0: every bean of the head office application, created together ({@link WholeContext}). */
class HeadOfficeContextTest {

	@TempDir
	Path folder;

	@Test
	@DisplayName("The head office of ZEN's own stores with paymentmethod.enabled=true: every bean is created, the payment methods' too")
	void headOffice() {
		WholeContext.of(HeadOfficeApplication.class, "headoffice", "zen-own-headoffice.properties", folder, context -> {
			assertEquals(1, context.getBeanNamesForType(HoPaymentMethodListAPI.class).length);
			List<String> addresses = paymentMethodAddresses(context);
			assertTrue(addresses.contains("[POST] [/payment-method]"), addresses.toString());
			assertTrue(addresses.contains("[GET] [/admin/headoffice/payment-methods/state]"), addresses.toString());
			assertEquals(1, providers(context));
		}, "paymentmethod.enabled=true");
	}

	@Test
	@DisplayName("Without the line, ZEN's file as it is: every bean is created, no address of the payment methods answers (404), nothing"
			+ " for the stores")
	void hidden() {
		WholeContext.of(HeadOfficeApplication.class, "headoffice", "zen-own-headoffice.properties", folder, context -> {
			assertEquals(Collections.emptyList(), paymentMethodAddresses(context));
			assertEquals(0, providers(context), "the stores' pull of PAYMENT_METHODS finds nothing");
			assertEquals(0, context.getBeanNamesForType(PaymentMethodHeadOffice.class).length);
			assertEquals(1, context.getBeanNamesForType(PaymentMethodService.class).length, "the tables' own service stays");
		});
	}

	private static List<String> paymentMethodAddresses(ConfigurableApplicationContext context) {
		List<String> found = new ArrayList<>();
		context.getBeansOfType(RequestMappingHandlerMapping.class).values().forEach(all -> all.getHandlerMethods().keySet().stream()
				.filter(mapping -> mapping.getPatternsCondition().getPatterns().stream()
						.anyMatch(address -> address.matches("/(admin/headoffice/)?payment-methods?(/.*)?")))
				.forEach(mapping -> found.add(mapping.getMethodsCondition().getMethods() + " "
						+ mapping.getPatternsCondition().getPatterns())));
		return found;
	}

	private static long providers(ConfigurableApplicationContext context) {
		return context.getBeansOfType(DownDomainProvider.class).values().stream()
				.filter(provider -> provider.getDomain() == DataDomain.PAYMENT_METHODS).count();
	}
}
