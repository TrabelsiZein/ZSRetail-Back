package com.digithink.zsretail.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.beans.BeanUtils;
import org.springframework.context.annotation.AnnotatedBeanDefinitionReader;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.env.Environment;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.ResourceLoader;
import org.springframework.core.type.AnnotationMetadata;
import org.springframework.core.type.MethodMetadata;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.ProjectSortingGuardTest;
import com.digithink.zsretail.support.ClassRenames;
import com.digithink.zsretail.support.Installations;

/**
 * Code cleanup step 4, proof: the beans the installation questions decide (the classes and @Bean methods that carry an
 * annotation whose condition is a class of config, apart from the two ERP ones), in every file of configs/,
 * the six shapes of task 9.3 and a few head office shapes, compared with the record made on the code before the change
 * (src/test/resources/config/installation-beans.txt). Written so that it runs unchanged before and after: it names no
 * annotation. -Dinstallation.proof.write=true writes the record again (only on the code before the change). Code cleanup
 * step 6: the beans are named as before the moves (support/ClassRenames), so the record stays as it was.
 * <p>
 * 3.6.0, conventions step 5 (H1's prompt): configs/dev/headoffice.properties says convention.enabled=true: its line gained
 * the module's six beans (ConventionAPI, ConventionService, ConventionCards, ConventionCardImport, ConventionEvents,
 * HoConventionReportAPI), 51 as the shape "head office, conventions on"; every other line unchanged. Part B5: every head
 * office line gained HoHistoryConventions (HEAD_OFFICE). Accepted payment methods (ZEN): the head office lines with the
 * module on gained HoConventionPaymentMethodSource (CONVENTION).
 * <p>
 * 3.7.0: configs/happyness-from-scratch removed (its head office and two stores, kept in git's history): the record lost
 * their three lines; every other line unchanged.
 * <p>
 * 3.7.0, ZEN own stores (step Z1): configs/customers/zen-own-store.properties added: its line added (63 beans, a store
 * on the ERP linked to its head office); every other line unchanged.
 * <p>
 * 3.7.0, ZEN own stores (step Z10): configs/customers/zen-own-headoffice.properties added: its line added (the head
 * office of ZEN's own stores, connector zen, supply NONE); every other line unchanged.
 * <p>
 * 3.12.0, itemdiscount.enabled: ItemDiscountAPI decided by it (ITEM_DISCOUNT), on that ZEN head office and in the new shape
 * "head office, discounts per item on"; every other line unchanged.
 * <p>
 * 3.12.0, paymentmethod.enabled: the head office's payment methods (HoPaymentMethods, HoPaymentMethodLists,
 * HoPaymentMethodHistory, HoPaymentMethodListAPI) are decided by it (PAYMENT_METHOD), no longer by HEAD_OFFICE: gone from every
 * head office's line, in the new shape "head office, payment methods on" only. PaymentMethodAPI and AcceptedTicketAPI of core
 * decided too (PAYMENT_METHOD_PAGES): on every store's line, and in that shape. ZEN's two store files no longer say
 * ownership.payment-methods=HEAD_OFFICE: their lines lost the four beans of a store that follows, in the new shape "store, payment
 * methods from the head office" only.
 * <p>
 * 3.12.0, storesettings.enabled: the settings sent to the stores (HoStoreSettings, HoStoreSettingAPI) decided by it
 * (STORE_SETTINGS), in the new shape "head office, settings of the stores on" only; their handler (StoreSettingsDownHandler) on
 * every linked store.
 * <p>
 * 3.12.0, the sellers from the head office: in the two new shapes "head office, sellers of the stores on" (HoSellerLists, HoSellers,
 * HoSellerHistory, HoSellerAPI) and "store, sellers from the head office" (SellerListWriter, SellersDownHandler, SellerStateAPI) only.
 * <p>
 * 3.14.0, storejobs.enabled: the ERP jobs of the stores (HoStoreJobs, HoStoreJobActions, HoStoreJobHistory, HoStoreJobAPI) decided by
 * it (STORE_JOBS), in the new shape "head office, ERP jobs of the stores on" only.
 * <p>
 * 3.14.0, on without a line: paymentmethod.enabled, storesettings.enabled and seller.enabled at a head office. Every head office's line
 * gained their ten beans and core's two APIs of the payment methods (PAYMENT_METHOD_PAGES); ParaFendri's had them all. The three
 * shapes "... on" are now "... off". No store's line changed.
 */
class InstallationBeansProofTest {

	static final Path RECORD = Paths.get("src", "test", "resources", "config", "installation-beans.txt");
	static final List<String> ERP_CONDITIONS = Arrays.asList("OnErpAbilityCondition", "OnErpConnectorCondition");

	/** Every class and @Bean method these questions decide, by name: a lost or new annotation shows here. */
	static final int EXPECTED_DECIDED = 235; // RFID: 3 services, the reader, 3 APIs; tags: 2 services, the check, the API;
	// POS: the sale tags hook, the POS service and its API; item variants (ZEN), step 9: the stores'
	// ERP customers for the invoices read (HoErpInvoiceCustomers); 3.1.1, orders to the head office: the API, the
	// service, the status writer, the draft index (store); the reception and admin APIs, the service, the posting
	// (head office, headoffice.storeorders.post); 3.1.1, ParaFendri on stores and a head office: the catalogue engine's 7
	// beans of core also need the installation HEAD_OFFICE_ERP_CATALOGUE_ONLY; 3.1.1, Items by point de stock retired:
	// HoStockPointItemsService gone (113 to 112); 3.2.0, POS machines on every store: PosMachineService and PosMachineAPI
	// no longer RFID's (112 to 110); 3.3.0, communication module step 2 (Installation.COMMUNICATION): the scheduler and
	// its states (core), the store's source and its two finders (110 to 115), present in the two "communication on"
	// shapes only; step 3: the settings and the test provider (COMMUNICATION), the processor, the sender and the seeding
	// (COMMUNICATION_SENDS_HERE: not on a store whose loyalty is the head office's) (115 to 120); step 4: the Communication
	// page's API and service (core) and the store's ticket search (COMMUNICATION_SENDS_HERE) (120 to 123); step 6, the
	// head office shape: the push service and its link job (store, COMMUNICATION_PUSHED_UP), the receiver, its API, the
	// members directory, the member finder and the store names (head office) (123 to 130); COMMUNICATION_SENDS_HERE now
	// true on a head office with the module on (the processor, the sender, the seeding, the page's API and service there);
	// step 7, the campaigns: their service and their maker (COMMUNICATION_SENDS_HERE) (130 to 132); step 8a: the provider
	// smtp (COMMUNICATION) and the Canaux tab's service (COMMUNICATION_SENDS_HERE) (132 to 134); step 8a part 2: the
	// channels' pause and speed (CommunicationChannelStates, COMMUNICATION_SENDS_HERE) (134 to 135); step 8b: the SMS
	// provider http (COMMUNICATION) (135 to 136); step 8c: the WhatsApp provider meta (COMMUNICATION) and the templates
	// refused by their provider (CommunicationTemplateProblems, COMMUNICATION_SENDS_HERE) (136 to 138); step 8e: the
	// settings and the four providers only where messages are sent (COMMUNICATION to COMMUNICATION_SENDS_HERE: a store
	// whose loyalty is the head office's no longer reads its channel lines), the WARN naming its ignored lines
	// (CommunicationIgnoredLines, COMMUNICATION_PUSHED_UP) (138 to 139); 3.5.0, ticket templates step 5: the store's switch
	// and its handler (TicketTemplatesManaged, TicketTemplateDownHandler, LINKED_TO_HEAD_OFFICE) and the head office's
	// provider (TicketTemplateDownProvider, HEAD_OFFICE) (139 to 142); the copies down puller, its job and DownRecordLog
	// on every linked store (COPIES_FROM_HEAD_OFFICE to LINKED_TO_HEAD_OFFICE); 3.6.0, conventions part B3: the API, the
	// service and the events (Installation.CONVENTION, a store and a head office) (142 to 145); part B4: the cards'
	// service ConventionCards (145 to 146); part B5: the import, ConventionCardImport (146 to 147); step 3, part C1: the
	// till's card check, ConventionTillAPI (a store, Installation.CONVENTION) (147 to 148); step 6, part D1: the head
	// office's provider of the domain CONVENTIONS, HoConventionService (HEAD_OFFICE, the module on or off) (148 to 149);
	// part D2: the store's ConventionDownHandler (PROMOTIONS_FROM_HEAD_OFFICE, the module on or off) (149 to 150);
	// part U2: the store's ConventionEarlyPush (PROMOTIONS_FROM_HEAD_OFFICE) (150 to 151);
	// part N1: the head office's HoConventionUsageService and HeadOfficeConventionAPI (HEAD_OFFICE) (151 to 153);
	// part N2: the store's ConventionNetworkCounts (PROMOTIONS_FROM_HEAD_OFFICE) (153 to 154);
	// part S1: the store's ConventionRequiresOnline (PROMOTIONS_FROM_HEAD_OFFICE) (154 to 155);
	// part R1: the head office's HoConventionOverrunService (HEAD_OFFICE) and HoConventionReportAPI (CONVENTION) (155 to 157);
	// part L1: the store's LoyaltySwitches (LINKED_TO_HEAD_OFFICE) (157 to 158);
	// step 5, part B3: the head office's Relevé, HoConventionStatement (CONVENTION) (158 to 159);
	// step 5, part B5: the head office's history conventions, HoHistoryConventions (HEAD_OFFICE, the module on or off:
	// its choices are empty when off) (159 to 160);
	// accepted payment methods (ZEN): the head office's HoConventionPaymentMethodSource (CONVENTION) (160 to 161);
	// 3.7.0, sellers B3 (Installation.SELLER, seller.enabled=true on a store; no recorded configuration has it on): the
	// Sellers API, its service, the card numbers and the events (161 to 165); B4: the lines' check (SellerLines) (165 to
	// 166); B7: the report per seller (SellerReport) (166 to 167); loyalty members step 2b: the members import and its
	// API (LoyaltyMemberImport, LoyaltyImportAPI, core, HEAD_OFFICE) (167 to 169); exchange step 2, part 2a: the
	// "takes part in the exchanges between stores" switch (ForeignReturns, store, LINKED_TO_HEAD_OFFICE) (169 to 170);
	// part 2b: the head office's two live calls (HoForeignReturnsService, HeadOfficeForeignReturnsAPI, headoffice,
	// HEAD_OFFICE) (170 to 172); part 2c: a ticket of another store given back in an exchange (ForeignReturnService,
	// store, LINKED_TO_HEAD_OFFICE) (172 to 173); part 2d: the selling store protects its own tickets (OwnReturnGuard,
	// store, SALES_TO_HEAD_OFFICE) (173 to 174); step 3, part 3a: the "accepts the vouchers of the other stores" switch
	// (ForeignVouchers, store, LINKED_TO_HEAD_OFFICE) (174 to 175); part 3b: the voucher numbers with the store code
	// (VoucherNumbers, store, LINKED_TO_HEAD_OFFICE) (175 to 176); part 3c: the head office voucher registry, its live
	// calls and their API (HoVoucherRegistry, HoForeignVouchersService, HeadOfficeForeignVouchersAPI, HEAD_OFFICE), the
	// store's early push of a voucher (VoucherEarlyPush, SALES_TO_HEAD_OFFICE) and its one-time snapshot
	// (VoucherSnapshot, LINKED_TO_HEAD_OFFICE) (176 to 181); parts 3d + 3e: the store's holds of the vouchers between
	// stores (NetworkVouchers, LINKED_TO_HEAD_OFFICE) (181 to 182); part 3f: the confirmation of the holds from the
	// ticket copies, the copies down of the uses confirmed elsewhere, the holds never confirmed and their API
	// (HoVoucherUseConfirmer, HoVoucherUsesDownProvider, HoVoucherHolds, HoVoucherHoldsAPI, HEAD_OFFICE), the store's
	// handler of those copies (VoucherUsesDownHandler, LINKED_TO_HEAD_OFFICE) (182 to 187); part 3g: the "Bons du réseau"
	// page's service and API (HoNetworkVouchers, HoNetworkVouchersAPI, HEAD_OFFICE) (187 to 189); 3.12.0, the discounts per
	// item copied down: the store's ItemDiscountDownHandler (PROMOTIONS_FROM_HEAD_OFFICE) (189 to 190);
	// step B4: the head office's ItemDiscountAPI (ITEM_DISCOUNT) (190 to 191);
	// 3.12.0, the payment methods of the head office: the check of their settings on a store that receives them
	// (PaymentMethodSettingsCheck, core, PAYMENT_METHODS_FROM_HEAD_OFFICE) (191 to 192);
	// step B3: the head office's rules and transaction (HoPaymentMethods, HEAD_OFFICE) (192 to 193);
	// step B4: the list for the stores and its API (HoPaymentMethodLists, HoPaymentMethodListAPI, HEAD_OFFICE) (193 to 195);
	// step B5: the store side, the handler, the writer, the state API (PAYMENT_METHODS_FROM_HEAD_OFFICE) (195 to 198);
	// step B7: the head office's history (HoPaymentMethodHistory, HEAD_OFFICE) (198 to 199); paymentmethod.enabled: core's
	// PaymentMethodAPI and AcceptedTicketAPI (PAYMENT_METHOD_PAGES), the four beans of before now PAYMENT_METHOD (199 to 201);
	// 3.12.0, speed: a store's catalogue prepared in the background (HoCataloguePreparations,
	// HEAD_OFFICE_ERP_CATALOGUE_ONLY) (201 to 202); the settings sent to the stores: their service and API
	// (STORE_SETTINGS), the handler of a linked store (202 to 205); the last value received of each one, for the
	// store's page (HeadOfficeSettingsAPI, LINKED_TO_HEAD_OFFICE) (205 to 206);
	// SELLER_MODE not mandatory without an active seller (SellerModeCheck, SELLER) (206 to 207);
	// the sellers from the head office: its list, its rules, its history, its API (HEAD_OFFICE_SELLERS), the store's writer, handler and
	// state API (SELLERS_FROM_HEAD_OFFICE) (207 to 214);
	// 3.13.0, the company information sent to the stores: its service and API (HoCompanyInfos, HoCompanyInfoAPI, COMPANY_INFO), the
	// handler of a linked store and the last values received, for its page (CompanyInfoDownHandler, HeadOfficeCompanyInfoAPI,
	// LINKED_TO_HEAD_OFFICE) (214 to 218)
	// 3.13.0, the users of the stores from the head office: its list, its rules, its history, its API (HEAD_OFFICE_USERS), the store's
	// writer, switch-off, events, handler and state API (USERS_FROM_HEAD_OFFICE) (218 to 227)
	// 3.14.0, the ERP jobs of the stores from the head office: the handler of a linked store (StoreJobsDownHandler,
	// LINKED_TO_HEAD_OFFICE) (227 to 228); its side of them: the link, the actions, the history, the API (STORE_JOBS) (228 to 232);
	// 3.14.0, the Excel files of the lists: the returns, the tickets and the address (HoReturnsExport, HoTicketsExport, HoListExportAPI,
	// HEAD_OFFICE) (232 to 235)

	/** True for an annotation whose condition is an installation question (a class of config, not an ERP one). */
	static boolean isQuestion(Annotation annotation) {
		Conditional conditional = annotation.annotationType().getAnnotation(Conditional.class);
		if (conditional == null) {
			return false;
		}
		for (Class<? extends Condition> condition : conditional.value()) {
			if (condition.getPackage().getName().equals("com.digithink.zsretail.core.config")
					&& !ERP_CONDITIONS.contains(condition.getSimpleName())) {
				return true;
			}
		}
		return false;
	}

	static boolean decided(Annotation[] annotations) {
		return Arrays.stream(annotations).anyMatch(InstallationBeansProofTest::isQuestion);
	}

	/** The classes (by name) and @Bean methods (class#method) the questions decide, sorted. */
	static Map<String, Object> decidedBeans() throws ClassNotFoundException {
		AnnotationTypeFilter components = new AnnotationTypeFilter(Component.class);
		// Every component, whatever its conditions (the scanner would evaluate them on its own environment)
		ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false) {
			@Override
			protected boolean isCandidateComponent(MetadataReader reader) throws IOException {
				return components.match(reader, getMetadataReaderFactory());
			}
		};
		Map<String, Object> beans = new java.util.TreeMap<>();
		for (BeanDefinition candidate : scanner.findCandidateComponents("com.digithink.zsretail")) {
			Class<?> type = Class.forName(candidate.getBeanClassName());
			if (decided(type.getAnnotations())) {
				beans.put(ClassRenames.oldName(type.getName()), type);
			}
			for (Method method : type.getDeclaredMethods()) {
				if (method.isAnnotationPresent(Bean.class) && decided(method.getAnnotations())) {
					beans.put(ClassRenames.oldName(type.getName()) + "#" + method.getName(), method);
				}
			}
		}
		return beans;
	}

	private static boolean registered(MockEnvironment env, Class<?> beanClass) {
		DefaultListableBeanFactory registry = new DefaultListableBeanFactory();
		new AnnotatedBeanDefinitionReader(registry, env).register(beanClass);
		return registry.getBeanNamesForType(beanClass, true, false).length == 1;
	}

	/** A @Bean method: every condition on it, evaluated as Spring evaluates them (all must match). */
	private static boolean registered(MockEnvironment env, Method method) {
		MethodMetadata metadata = AnnotationMetadata.introspect(method.getDeclaringClass()).getAnnotatedMethods(Bean.class.getName()).stream()
				.filter(candidate -> candidate.getMethodName().equals(method.getName())).findFirst().get();
		ConditionContext context = new ConditionContext() {
			@Override
			public BeanDefinitionRegistry getRegistry() {
				return new DefaultListableBeanFactory();
			}

			@Override
			public ConfigurableListableBeanFactory getBeanFactory() {
				return new DefaultListableBeanFactory();
			}

			@Override
			public Environment getEnvironment() {
				return env;
			}

			@Override
			public ResourceLoader getResourceLoader() {
				return new DefaultResourceLoader();
			}

			@Override
			public ClassLoader getClassLoader() {
				return InstallationBeansProofTest.class.getClassLoader();
			}
		};
		for (Annotation annotation : method.getAnnotations()) {
			Conditional conditional = annotation.annotationType().getAnnotation(Conditional.class);
			if (conditional != null) {
				for (Class<? extends Condition> condition : conditional.value()) {
					if (!BeanUtils.instantiateClass(condition).matches(context, metadata)) {
						return false;
					}
				}
			}
		}
		return true;
	}

	private static MockEnvironment headOffice(String... lines) {
		MockEnvironment env = Installations.type("headoffice");
		for (String line : lines) {
			int eq = line.indexOf('=');
			env.setProperty(line.substring(0, eq), line.substring(eq + 1));
		}
		return env;
	}

	/**
	 * A file of configs/ as committed (git show HEAD:configs/...), over its type file and application.properties like
	 * Installations.config: a local change of the file (configs/local is edited on this machine) does not change the
	 * record. The file as it is on disk when git cannot answer. Code cleanup step 8: upgraded (Installations.upgraded), as
	 * Zein will upgrade it.
	 */
	static MockEnvironment committedConfig(String file) {
		java.util.Properties committed = new java.util.Properties();
		try {
			Process git = new ProcessBuilder("git", "show", "HEAD:configs/" + file).start();
			try (java.io.InputStream in = git.getInputStream()) {
				committed.load(new java.io.InputStreamReader(in, StandardCharsets.ISO_8859_1));
			}
			if (git.waitFor() != 0 || committed.isEmpty()) {
				return Installations.config(file);
			}
		} catch (IOException e) {
			return Installations.config(file);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return Installations.config(file);
		}
		return Installations.over(Installations.typeOf(file), Installations.upgraded(committed));
	}

	/** Every configuration of the repository, the six shapes, head office shapes no file has, and a store with RFID. */
	static Map<String, MockEnvironment> configurations() {
		Map<String, MockEnvironment> environments = new LinkedHashMap<>();
		Installations.machineFiles().forEach(file -> environments.put("configs/" + file, Installations.machine(file)));
		Installations.configFiles().forEach(file -> environments.put("configs/" + file, committedConfig(file)));
		Installations.variants().forEach(variant -> environments.put("shape " + variant, Installations.preset(variant)));
		environments.put("head office, stock off", headOffice("headoffice.stock.enabled=false"));
		environments.put("head office, catalogue only from the ERP", headOffice("ownership.catalogue=ERP"));
		environments.put("head office, catalogue only from the ERP, its invoices", headOffice("ownership.catalogue=ERP",
				"erp.connector=happyness", "headoffice.supply.source=ERP"));
		environments.put("head office, catalogue only from the ERP, stock off", headOffice("ownership.catalogue=ERP",
				"headoffice.stock.enabled=false"));
		// RFID step 2: the one shape with the RFID beans, last so that every row before it stays as recorded
		MockEnvironment rfidStore = Installations.type("store");
		rfidStore.setProperty("rfid.enabled", "true");
		environments.put("store, RFID on", rfidStore);
		// 3.3.0, communication module step 2: the shapes with the module's beans, after the others (no file names the
		// switch, so every configuration above has none: the module off has no bean and no thread)
		MockEnvironment communicationStore = Installations.type("store");
		communicationStore.setProperty("communication.enabled", "true");
		environments.put("store, communication on", communicationStore);
		MockEnvironment communicationHeadOffice = headOffice("communication.enabled=true");
		environments.put("head office, communication on", communicationHeadOffice);
		// Step 3: a store whose loyalty is the head office's makes no message (its events wait for the head office)
		MockEnvironment communicationLoyaltyStore = Installations.type("store");
		communicationLoyaltyStore.setProperty("communication.enabled", "true");
		communicationLoyaltyStore.setProperty("ownership.loyalty", "HEAD_OFFICE");
		communicationLoyaltyStore.setProperty("headoffice.url", "http://localhost:888/zsretail/api");
		communicationLoyaltyStore.setProperty("headoffice.api-key", "key");
		environments.put("store, loyalty from the head office, communication on", communicationLoyaltyStore);
		// 3.6.0, conventions part B3: the module's beans only with the switch, a store and a head office alike; a store whose
		// promotions are the head office's has them too (its reads stay, its writes answer 409)
		MockEnvironment conventionStore = Installations.type("store");
		conventionStore.setProperty("convention.enabled", "true");
		environments.put("store, conventions on", conventionStore);
		environments.put("head office, conventions on", headOffice("convention.enabled=true"));
		environments.put("head office, discounts per item on", headOffice("itemdiscount.enabled=true")); // 3.12.0
		environments.put("head office, payment methods off", headOffice("paymentmethod.enabled=false")); // 3.14.0: on without the line
		environments.put("head office, settings of the stores off", headOffice("storesettings.enabled=false"));
		environments.put("head office, sellers of the stores off", headOffice("seller.enabled=false"));
		environments.put("head office, company information of the stores on", headOffice("companyinfo.enabled=true")); // 3.13.0
		environments.put("head office, ERP jobs of the stores on", headOffice("storejobs.enabled=true")); // 3.14.0
		MockEnvironment sellersStore = Installations.type("store");
		sellersStore.setProperty("seller.enabled", "true");
		sellersStore.setProperty("ownership.sellers", "HEAD_OFFICE");
		sellersStore.setProperty("headoffice.url", "http://localhost:888/zsretail/api");
		sellersStore.setProperty("headoffice.api-key", "key");
		environments.put("store, sellers from the head office", sellersStore);
		MockEnvironment paymentMethodsStore = Installations.type("store");
		paymentMethodsStore.setProperty("ownership.payment-methods", "HEAD_OFFICE");
		paymentMethodsStore.setProperty("headoffice.url", "http://localhost:888/zsretail/api");
		paymentMethodsStore.setProperty("headoffice.api-key", "key");
		environments.put("store, payment methods from the head office", paymentMethodsStore);
		MockEnvironment conventionPromotionsStore = Installations.type("store");
		conventionPromotionsStore.setProperty("convention.enabled", "true");
		conventionPromotionsStore.setProperty("ownership.promotions", "HEAD_OFFICE");
		conventionPromotionsStore.setProperty("headoffice.url", "http://localhost:888/zsretail/api");
		conventionPromotionsStore.setProperty("headoffice.api-key", "key");
		environments.put("store, promotions from the head office, conventions on", conventionPromotionsStore);
		return environments;
	}

	/**
	 * Code cleanup step 6.5: whether a bean is in the application of a type (each configuration is checked in its own):
	 * core, erp-api and the connectors are in both, store's classes in the store application, the head office's in the
	 * head office application.
	 */
	static boolean inApplication(Object bean, String type) {
		Class<?> declaring = bean instanceof Method ? ((Method) bean).getDeclaringClass() : (Class<?>) bean;
		String project = ProjectSortingGuardTest.projectOf(declaring.getName().substring("com.digithink.zsretail.".length()));
		switch (project) {
		case "store":
			return "store".equals(type);
		case "headoffice":
			return "headoffice".equals(type);
		default:
			return true;
		}
	}

	/** One line per configuration: its name, then the beans that exist in its application, sorted by name. */
	static List<String> record() throws ClassNotFoundException {
		Map<String, Object> beans = decidedBeans();
		List<String> lines = new ArrayList<>();
		lines.add("decided " + beans.size() + ": " + String.join(" ", beans.keySet()));
		for (Map.Entry<String, MockEnvironment> configuration : configurations().entrySet()) {
			TreeSet<String> present = new TreeSet<>();
			String type = configuration.getValue().getProperty("spring.profiles.active");
			for (Map.Entry<String, Object> bean : beans.entrySet()) {
				if (!inApplication(bean.getValue(), type)) {
					continue;
				}
				boolean exists = bean.getValue() instanceof Class ? registered(configuration.getValue(), (Class<?>) bean.getValue())
						: registered(configuration.getValue(), (Method) bean.getValue());
				if (exists) {
					present.add(bean.getKey());
				}
			}
			lines.add(configuration.getKey() + " | " + present.size() + ": " + String.join(" ", present));
		}
		return lines;
	}

	@Test
	@DisplayName("The beans the installation questions decide, in every configuration, equal the record made before the change")
	void sameBeansAsRecorded() throws Exception {
		List<String> now = record();
		if (Boolean.getBoolean("installation.proof.write")) {
			Files.createDirectories(RECORD.getParent());
			Files.write(RECORD, now, StandardCharsets.UTF_8);
		}
		List<String> recorded = Files.readAllLines(RECORD, StandardCharsets.UTF_8);
		assertEquals(EXPECTED_DECIDED, decidedBeans().size(), now.get(0));
		assertTrue(recorded.size() > 20, "configurations recorded: " + recorded.size());
		for (int i = 0; i < Math.max(now.size(), recorded.size()); i++) {
			assertEquals(i < recorded.size() ? recorded.get(i) : "(none)", i < now.size() ? now.get(i) : "(none)",
					"line " + (i + 1));
		}
	}
}
