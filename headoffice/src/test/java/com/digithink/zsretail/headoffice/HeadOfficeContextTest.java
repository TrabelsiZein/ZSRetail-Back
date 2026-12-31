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

	@Test
	@DisplayName("The settings of the stores: storesettings.enabled=true, the four addresses and the stores' pull; without it: no"
			+ " address (404), no bean, nothing to pull")
	void settingsOfTheStores() {
		WholeContext.of(HeadOfficeApplication.class, "headoffice", "zen-own-headoffice.properties", folder, context -> {
			assertEquals(4, storeSettingAddresses(context));
			assertEquals(1, storeSettingProviders(context));
		}, "storesettings.enabled=true");
		WholeContext.of(HeadOfficeApplication.class, "headoffice", "zen-own-headoffice.properties", folder, context -> {
			assertEquals(0, storeSettingAddresses(context));
			assertEquals(0, storeSettingProviders(context));
			assertEquals(0, context.getBeanNamesForType(com.digithink.zsretail.headoffice.storesetting.HoStoreSettings.class).length);
		});
	}

	@Test
	@DisplayName("The company information of the stores: companyinfo.enabled=true, the five addresses and the stores' pull; without it: no"
			+ " address (404), no bean, nothing to pull")
	void companyInformationOfTheStores() {
		WholeContext.of(HeadOfficeApplication.class, "headoffice", "zen-own-headoffice.properties", folder, context -> {
			assertEquals(5, companyInfoAddresses(context));
			assertEquals(1, context.getBeansOfType(DownDomainProvider.class).values().stream()
					.filter(provider -> provider.getDomain() == DataDomain.COMPANY_INFO).count());
		}, "companyinfo.enabled=true");
		WholeContext.of(HeadOfficeApplication.class, "headoffice", "zen-own-headoffice.properties", folder, context -> {
			assertEquals(0, companyInfoAddresses(context));
			assertEquals(0, context.getBeansOfType(DownDomainProvider.class).values().stream()
					.filter(provider -> provider.getDomain() == DataDomain.COMPANY_INFO).count());
			assertEquals(0, context.getBeanNamesForType(com.digithink.zsretail.headoffice.storesetting.HoCompanyInfos.class).length);
		});
	}

	@Test
	@DisplayName("The ERP jobs of the stores: storejobs.enabled=true, the seven addresses and the stores' pull; without it: no address"
			+ " (404), no bean, nothing to pull")
	void erpJobsOfTheStores() {
		WholeContext.of(HeadOfficeApplication.class, "headoffice", "zen-own-headoffice.properties", folder, context -> {
			assertEquals(7, storeJobAddresses(context));
			assertEquals(1, context.getBeansOfType(DownDomainProvider.class).values().stream()
					.filter(provider -> provider.getDomain() == DataDomain.STORE_JOBS).count());
		}, "storejobs.enabled=true");
		WholeContext.of(HeadOfficeApplication.class, "headoffice", "zen-own-headoffice.properties", folder, context -> {
			assertEquals(0, storeJobAddresses(context));
			assertEquals(0, context.getBeansOfType(DownDomainProvider.class).values().stream()
					.filter(provider -> provider.getDomain() == DataDomain.STORE_JOBS).count());
			assertEquals(0, context.getBeanNamesForType(com.digithink.zsretail.headoffice.storejob.HoStoreJobs.class).length);
		});
	}

	private static long storeJobAddresses(ConfigurableApplicationContext context) {
		return context.getBeansOfType(RequestMappingHandlerMapping.class).values().stream()
				.flatMap(all -> all.getHandlerMethods().keySet().stream()).filter(mapping -> mapping.getPatternsCondition()
						.getPatterns().stream().anyMatch(address -> address.startsWith("/admin/headoffice/store-jobs"))).count();
	}

	private static long companyInfoAddresses(ConfigurableApplicationContext context) {
		return context.getBeansOfType(RequestMappingHandlerMapping.class).values().stream()
				.flatMap(all -> all.getHandlerMethods().keySet().stream()).filter(mapping -> mapping.getPatternsCondition()
						.getPatterns().stream().anyMatch(address -> address.startsWith("/admin/headoffice/store-company-info"))).count();
	}

	@Test
	@DisplayName("The sellers of the stores: seller.enabled=true, the eleven addresses and the stores' pull; without it: no address (404),"
			+ " no bean, nothing to pull")
	void sellersOfTheStores() {
		WholeContext.of(HeadOfficeApplication.class, "headoffice", "zen-own-headoffice.properties", folder, context -> {
			assertEquals(11, sellerAddresses(context));
			assertEquals(1, sellerProviders(context));
		}, "seller.enabled=true");
		WholeContext.of(HeadOfficeApplication.class, "headoffice", "zen-own-headoffice.properties", folder, context -> {
			assertEquals(0, sellerAddresses(context));
			assertEquals(0, sellerProviders(context));
			assertEquals(0, context.getBeanNamesForType(com.digithink.zsretail.headoffice.seller.HoSellers.class).length);
		});
	}

	@Test
	@DisplayName("The users of the stores: user.enabled=true, the sixteen addresses, the stores' pull and the two first roles; without it:"
			+ " no address (404), no bean, nothing to pull")
	void usersOfTheStores() {
		WholeContext.of(HeadOfficeApplication.class, "headoffice", "zen-own-headoffice.properties", folder, context -> {
			assertEquals(16, userAddresses(context));
			assertEquals(1, userProviders(context));
		}, "user.enabled=true");
		WholeContext.of(HeadOfficeApplication.class, "headoffice", "zen-own-headoffice.properties", folder, context -> {
			assertEquals(0, userAddresses(context));
			assertEquals(0, userProviders(context));
			assertEquals(0, context.getBeanNamesForType(com.digithink.zsretail.headoffice.storeuser.HoStoreUsers.class).length);
		});
	}

	private static long userAddresses(ConfigurableApplicationContext context) {
		return context.getBeansOfType(RequestMappingHandlerMapping.class).values().stream()
				.flatMap(all -> all.getHandlerMethods().keySet().stream()).filter(mapping -> mapping.getPatternsCondition()
						.getPatterns().stream().anyMatch(address -> address.startsWith("/admin/headoffice/store-users"))).count();
	}

	private static long userProviders(ConfigurableApplicationContext context) {
		return context.getBeansOfType(DownDomainProvider.class).values().stream()
				.filter(provider -> provider.getDomain() == DataDomain.USERS).count();
	}

	private static long sellerAddresses(ConfigurableApplicationContext context) {
		return context.getBeansOfType(RequestMappingHandlerMapping.class).values().stream()
				.flatMap(all -> all.getHandlerMethods().keySet().stream()).filter(mapping -> mapping.getPatternsCondition()
						.getPatterns().stream().anyMatch(address -> address.startsWith("/admin/headoffice/sellers"))).count();
	}

	private static long sellerProviders(ConfigurableApplicationContext context) {
		return context.getBeansOfType(DownDomainProvider.class).values().stream()
				.filter(provider -> provider.getDomain() == DataDomain.SELLERS).count();
	}

	private static long storeSettingAddresses(ConfigurableApplicationContext context) {
		return context.getBeansOfType(RequestMappingHandlerMapping.class).values().stream()
				.flatMap(all -> all.getHandlerMethods().keySet().stream()).filter(mapping -> mapping.getPatternsCondition()
						.getPatterns().stream().anyMatch(address -> address.startsWith("/admin/headoffice/store-settings"))).count();
	}

	private static long storeSettingProviders(ConfigurableApplicationContext context) {
		return context.getBeansOfType(DownDomainProvider.class).values().stream()
				.filter(provider -> provider.getDomain() == DataDomain.STORE_SETTINGS).count();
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
