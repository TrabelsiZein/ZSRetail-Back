package com.digithink.zsretail.core.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import com.digithink.zsretail.core.communication.service.CommunicationSettings;
import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.dto.AppConfigDTO;
import com.digithink.zsretail.core.dto.CommunicationConfigDTO;
import com.digithink.zsretail.core.dto.PosManagementConfigDTO;
import com.digithink.zsretail.core.model.enumeration.BadgePermission;
import com.digithink.zsretail.core.model.enumeration.LicenseStatus;
import com.digithink.zsretail.core.posaccess.PosManagementSettings;
import com.digithink.zsretail.core.seller.SellerSettings;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.service.LicenseService;
import com.digithink.zsretail.core.service.LoyaltyService;
import com.digithink.zsretail.core.service.ItemTreeService;
import com.digithink.zsretail.core.service.NavItemService;
import com.digithink.zsretail.core.service.TaxStampRule;
import com.digithink.zsretail.core.service.TaxStampRuleTest;
import com.digithink.zsretail.core.support.TestModes;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Head office plan, task 0.5: GET /config keeps its existing fields (names, order, values) and adds
 * nodeType, ownership and salesUpstreams from ApplicationModeService, for each of today's profiles
 * (design table 5.1). Task 1.1 adds the headoffice-dev row. Task 1.5 adds headOfficeLinked, last. Task 9.4a removes the
 * three franchise fields (franchiseAdmin, franchiseCustomer, allowLocalItems) with the franchise profiles; standalone
 * keeps its name and value (step 9: !hasErp()). Plain JUnit with in-memory stubs (no Spring context).
 */
class AppConfigAPITest {

	/** Response keys before task 0.5, in their JSON order. */
	private static final List<String> OLD_KEYS = Arrays.asList("standalone", "enableSalesPriceGroup",
			"loyaltyEnabled", "licenseStatus",
			"licenseDaysUntilExpiry", "posShowImages", "posShowStock", "tableManagementEnabled",
			"tableManagementTableCount", "appVersion", "tombolaEnabled");

	/** Keys added by the head office plan: tasks 0.5 (first three) and 1.5 (headOfficeLinked),
	 * step 6 (catalogueFromHeadOffice), step 7A (supplyFromHeadOffice), headoffice.stock.enabled (headOfficeStock),
	 * invoices from the ERP (supplySource), always last; then 2.2.1 decimal quantities (allowDecimalQuantity) and the tax
	 * stamp rule (taxStampActive); then 2.2.2 amounts with 3 decimals on the POS screens (posAmountsThreeDecimals); then
	 * RFID step 2 (rfidEnabled); then 3.1.0 cashierClosingTicket and the NAV items page of item variants (navItems), then
	 * its Catégories and Sections pages (itemCategories, itemSections); then step B's till actions registry (tillActions);
	 * then 3.1.1 store orders (storeOrdersPost), the POS screen's catalogue shown when it opens (posCatalogueVisible) and
	 * the head office's points de stock (headOfficeStockPoints); then 3.3.0 the communication module (communication) and
	 * the Warranties page (warrantyEnabled), then the store orders switch (storeOrdersEnabled); then 3.4.0 the event log
	 * (eventLogEnabled), and the codes its till may send (eventLogTillCodes); 3.5.0's renderer switch gone
	 * at step 6 (the new printing is the only one); then 3.6.0 the conventions module (conventionEnabled) and ParaFendri's invoice now (erpInvoiceNow), the
	 * till's "Clients" button (posCustomerSelectionEnabled), "Réception transfert" (transferReceptionEnabled), the
	 * stock by location (locationStockEnabled) and "Gestion" from a POS machine (posManagement). */
	private static final List<String> NEW_KEYS = Arrays.asList("nodeType", "ownership", "salesUpstreams",
			"headOfficeLinked", "catalogueFromHeadOffice", "supplyFromHeadOffice", "headOfficeStock", "supplySource",
			"allowDecimalQuantity", "taxStampActive", "posAmountsThreeDecimals", "rfidEnabled", "cashierClosingTicket",
			"navItems", "itemCategories", "itemSections", "tillActions", "storeOrdersPost", "posCatalogueVisible",
			"headOfficeStockPoints", "communication", "warrantyEnabled", "storeOrdersEnabled", "eventLogEnabled",
			"eventLogTillCodes", "conventionEnabled", "erpInvoiceNow", "posCustomerSelectionEnabled",
			"transferReceptionEnabled", "locationStockEnabled", "posManagement",
			"sellerEnabled", "sellerMode", // 3.7.0
			"returnModes", // 3.7.0, exchange part 1a
			"foreignReturnsEnabled", // 3.7.0, exchange part 2a
			"foreignVouchersEnabled", // 3.7.0, exchange part 3a
			"badgeSignInEnabled", // 3.9.0, "passation de caisse"
			"drawerOpenButtonEnabled", // 3.9.0
			"pendingTicketsEnabled", // 3.9.1
			"withdrawalNoteRequired", "withdrawalAuthorisationNumber", // 3.9.1
			"cashCountInput", "cashDenominations", // 3.11.0
			"itemDiscountEnabled", "paymentMethodEnabled", "storeSettingsEnabled", "headOfficeSellersEnabled", "headOfficeUsersEnabled",
			"posPageMinimum", "promotionNewOffers", // 3.12.0
			"posGroupVariants", "storeCompanyInfoEnabled", // 3.13.0
			"storeJobsEnabled"); // 3.14.0

	private static final String L = "LOCAL";
	private static final String HO = "HEAD_OFFICE";
	private static final String ERP = "ERP";

	// Stub values: none equals its default, and neighbouring booleans differ
	private static final String APP_VERSION = "9.9.9-test";
	private static final long LICENSE_DAYS = 9;

	private static Map<String, String> generalSetup() {
		Map<String, String> values = new HashMap<>();
		values.put("POS_SHOW_IMAGES", "false");
		values.put("POS_SHOW_STOCK", "true");
		values.put("TOMBOLA_ENABLED", "true");
		values.put(TaxStampRule.SETTING, "true");
		values.put(AppConfigAPI.POS_AMOUNTS_THREE_DECIMALS, "TRUE");
		values.put(AppConfigAPI.CASHIER_CLOSING_TICKET, "declared");
		values.put(AppConfigAPI.POS_CATALOGUE_VISIBLE, "True");
		values.putAll(SETUP_OVERRIDES);
		return values;
	}

	/** Settings of one test over the stub values (a null value: the row absent); cleared after the test. */
	private static final Map<String, String> SETUP_OVERRIDES = new HashMap<>();

	// Mode of today's presets (with or without an ERP) and pos.pricing.enable-sales-price-group

	/** 3.11.0: the store's active notes and coins; null: no bean (a head office). */
	private static final com.digithink.zsretail.core.service.ActiveCashDenominations[] CASH_DENOMINATIONS = { null };

	private static AppConfigDTO standalone() throws Exception {
		return config(true, true); // application-standalone-dev
	}

	private static AppConfigDTO dynamics() throws Exception {
		return config(false, true); // application-dynamics-dev
	}

	private static AppConfigDTO headOffice() throws Exception {
		// application-headoffice-dev: standalone flags plus node.type
		return config(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE"), true, true);
	}

	private static AppConfigDTO linkedStore() throws Exception {
		// application-standalone-dev with the two headoffice.* lines uncommented (task 1.4)
		return config(new MockEnvironment().withProperty("headoffice.url", "http://localhost:888/zsretail/api")
				.withProperty("headoffice.api-key", "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_abcde"), true, true);
	}

	private static AppConfigDTO config(boolean standalone, boolean enableSalesPriceGroup) throws Exception {
		return config(new MockEnvironment(), standalone, enableSalesPriceGroup);
	}

	private static AppConfigDTO config(MockEnvironment env, boolean standalone, boolean enableSalesPriceGroup)
			throws Exception {
		ApplicationModeService mode = new ApplicationModeService();
		inject(mode, ApplicationModeService.class, "environment", env);
		if (!standalone) {
			TestModes.erpOwners(env); // task 9.3: the ERP owners instead of application.standalone=false
		}
		Method initOwnership = ApplicationModeService.class.getDeclaredMethod("initOwnership");
		initOwnership.setAccessible(true);
		initOwnership.invoke(mode);

		LicenseService license = new LicenseService(null, null, null) {
			@Override
			public LicenseStatus getStatus() {
				return LicenseStatus.WARNING;
			}

			@Override
			public long getDaysUntilExpiry() {
				return LICENSE_DAYS;
			}
		};
		Map<String, String> setup = generalSetup();
		GeneralSetupService generalSetupService = new GeneralSetupService() {
			@Override
			public String findValueByCode(String code) {
				return setup.get(code);
			}
		};
		LoyaltyService loyalty = new LoyaltyService() {
			@Override
			public boolean isLoyaltyEnabled() {
				return true;
			}
		};

		AppConfigAPI api = new AppConfigAPI(mode, license, generalSetupService);
		inject(api, AppConfigAPI.class, "enableSalesPriceGroup", enableSalesPriceGroup);
		inject(api, AppConfigAPI.class, "appVersion", APP_VERSION);
		inject(api, AppConfigAPI.class, "environment", env); // 3.2.0: pos.table-management.*
		inject(api, AppConfigAPI.class, "loyaltyService", loyalty);
		inject(api, AppConfigAPI.class, "taxStampRule", TaxStampRuleTest.rule(setup.get(TaxStampRule.SETTING), true));
		inject(api, AppConfigAPI.class, "navItemService", NAV_ITEM_SERVICE[0]);
		inject(api, AppConfigAPI.class, "itemTreeService", ITEM_TREE_SERVICE[0]);
		inject(api, AppConfigAPI.class, "communicationSettings", COMMUNICATION_SETTINGS[0]); // 3.3.0
		inject(api, AppConfigAPI.class, "activeCashDenominations", CASH_DENOMINATIONS[0]); // 3.11.0
		return api.getConfig().getBody();
	}

	/** The existing fields: mode flags from the profile, the rest from the stubs. */
	private static void assertOldFields(AppConfigDTO c, boolean standalone, boolean enableSalesPriceGroup) {
		assertEquals(standalone, c.isStandalone(), "standalone");
		assertEquals(enableSalesPriceGroup, c.isEnableSalesPriceGroup(), "enableSalesPriceGroup");
		assertTrue(c.isLoyaltyEnabled(), "loyaltyEnabled");
		assertEquals("WARNING", c.getLicenseStatus(), "licenseStatus");
		assertEquals(LICENSE_DAYS, c.getLicenseDaysUntilExpiry(), "licenseDaysUntilExpiry");
		assertFalse(c.isPosShowImages(), "posShowImages");
		assertTrue(c.isPosShowStock(), "posShowStock");
		// 3.2.0: the properties pos.table-management.*; no line in these profiles: off, 10 tables
		assertFalse(c.isTableManagementEnabled(), "tableManagementEnabled");
		assertEquals(10, c.getTableManagementTableCount(), "tableManagementTableCount");
		assertEquals(APP_VERSION, c.getAppVersion(), "appVersion");
		assertTrue(c.isTombolaEnabled(), "tombolaEnabled");
	}

	/** Owners in DataDomain order: catalogue, customers, promotions, loyalty, supply. */
	private static void assertNewFields(AppConfigDTO c, String nodeType, String catalogue, String customers,
			String promotions, String loyalty, String supply, String... upstreams) {
		assertEquals(nodeType, c.getNodeType(), "nodeType");
		Map<String, String> owners = new LinkedHashMap<>();
		owners.put("CATALOGUE", catalogue);
		owners.put("CUSTOMERS", customers);
		owners.put("PAYMENT_METHODS", "LOCAL"); // 3.12.0
		owners.put("PROMOTIONS", promotions);
		owners.put("LOYALTY", loyalty);
		owners.put("SUPPLY", supply);
		owners.put("SELLERS", L); // 3.12.0
		owners.put("USERS", L); // 3.13.0
		assertEquals(owners, c.getOwnership(), "ownership");
		assertEquals(new ArrayList<>(owners.keySet()), new ArrayList<>(c.getOwnership().keySet()),
				"ownership key order");
		assertEquals(Arrays.asList(upstreams), c.getSalesUpstreams(), "salesUpstreams");
	}

	@Test
	@DisplayName("3.2.0: table management from the properties: no line, off and 10 tables; the lines, on and their count;"
			+ " a count missing, not a number or not positive is 10; anything but true is off; a General setup row ignored")
	void tableManagementFromProperties() throws Exception {
		AppConfigDTO none = config(new MockEnvironment(), true, true);
		assertFalse(none.isTableManagementEnabled());
		assertEquals(10, none.getTableManagementTableCount());

		AppConfigDTO on = config(new MockEnvironment().withProperty("pos.table-management.enabled", " TRUE ")
				.withProperty("pos.table-management.table-count", "24"), true, true);
		assertTrue(on.isTableManagementEnabled());
		assertEquals(24, on.getTableManagementTableCount());

		for (String count : new String[] { "abc", "0", "-3", "" }) {
			AppConfigDTO bad = config(new MockEnvironment().withProperty("pos.table-management.enabled", "true")
					.withProperty("pos.table-management.table-count", count), true, true);
			assertEquals(10, bad.getTableManagementTableCount(), "count [" + count + "]");
		}
		assertFalse(config(new MockEnvironment().withProperty("pos.table-management.enabled", "yes"), true, true)
				.isTableManagementEnabled());

		// a General setup row of before is no longer read
		SETUP_OVERRIDES.put("TABLE_MANAGEMENT_ENABLED", "true");
		SETUP_OVERRIDES.put("TABLE_MANAGEMENT_TABLE_COUNT", "7");
		AppConfigDTO rows = config(new MockEnvironment(), true, true);
		assertFalse(rows.isTableManagementEnabled());
		assertEquals(10, rows.getTableManagementTableCount());
	}

	@Test
	@DisplayName("3.11.0: cashCountInput TOTAL by default, an unknown value or no active line; NOTES_AND_COINS with the active"
			+ " list; null and no list on a head office")
	void cashCount() throws Exception {
		List<com.digithink.zsretail.core.dto.CashDenominationDTO> active = Arrays.asList(
				new com.digithink.zsretail.core.dto.CashDenominationDTO("NOTE", new java.math.BigDecimal("50.000")));
		try {
			CASH_DENOMINATIONS[0] = () -> active;
			assertEquals("TOTAL", standalone().getCashCountInput());
			assertTrue(standalone().getCashDenominations().isEmpty());
			SETUP_OVERRIDES.put(AppConfigAPI.CASH_COUNT_INPUT, "coins");
			assertEquals("TOTAL", standalone().getCashCountInput());
			SETUP_OVERRIDES.put(AppConfigAPI.CASH_COUNT_INPUT, " notes_and_coins ");
			assertEquals("NOTES_AND_COINS", standalone().getCashCountInput());
			assertEquals(active, standalone().getCashDenominations());
			CASH_DENOMINATIONS[0] = Collections::emptyList;
			assertEquals("TOTAL", standalone().getCashCountInput());
			CASH_DENOMINATIONS[0] = null;
			assertNull(headOffice().getCashCountInput());
			assertTrue(headOffice().getCashDenominations().isEmpty());
		} finally {
			CASH_DENOMINATIONS[0] = null;
			SETUP_OVERRIDES.clear();
		}
	}

	@Test
	@DisplayName("Standalone: old fields unchanged; store, everything local, sales go nowhere")
	void standaloneProfile() throws Exception {
		AppConfigDTO c = standalone();
		assertOldFields(c, true, true);
		assertNewFields(c, "STORE", L, L, L, L, L);
	}

	@Test
	@DisplayName("Dynamics (ERP): old fields unchanged; store, catalogue/customers/supply from ERP, sales go to ERP")
	void dynamicsProfile() throws Exception {
		AppConfigDTO c = dynamics();
		assertOldFields(c, false, true);
		assertNewFields(c, "STORE", ERP, ERP, L, L, ERP, "ERP");
	}

	@Test
	@DisplayName("Head office (headoffice-dev): old fields unchanged; head office, everything local, sales go nowhere")
	void headOfficeProfile() throws Exception {
		AppConfigDTO c = headOffice();
		assertOldFields(c, true, true);
		assertNewFields(c, "HEAD_OFFICE", L, L, L, L, L);
	}

	@Test
	@DisplayName("3.12.0: a store says the lowest POS page number it accepts, a head office none")
	void posPageMinimum() throws Exception {
		assertEquals(1, standalone().getPosPageMinimum());
		assertEquals(1, linkedStore().getPosPageMinimum());
		assertNull(headOffice().getPosPageMinimum());
	}

	@Test
	@DisplayName("headOfficeLinked: true only on a store with headoffice.url; false on the other profiles and the head office")
	void headOfficeLinked() throws Exception {
		AppConfigDTO linked = linkedStore();
		assertTrue(linked.isHeadOfficeLinked());
		assertOldFields(linked, true, true);
		assertNewFields(linked, "STORE", L, L, L, L, L);
		for (AppConfigDTO c : Arrays.asList(standalone(), dynamics(), headOffice())) {
			assertFalse(c.isHeadOfficeLinked());
		}
		assertFalse(config(new MockEnvironment().withProperty("headoffice.url", " "), true, true)
				.isHeadOfficeLinked(), "a blank URL is no link");
	}

	@Test
	@DisplayName("Step 6: catalogueFromHeadOffice only on a standalone store with headoffice.url and ownership.catalogue=HEAD_OFFICE")
	void catalogueFromHeadOffice() throws Exception {
		MockEnvironment catalogue = new MockEnvironment().withProperty("headoffice.url", "http://localhost:888/zsretail/api")
				.withProperty("headoffice.api-key", "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_abcde")
				.withProperty("ownership.catalogue", "HEAD_OFFICE");
		assertTrue(config(catalogue, true, true).isCatalogueFromHeadOffice());
		for (AppConfigDTO c : Arrays.asList(standalone(), dynamics(), headOffice(), linkedStore())) {
			assertFalse(c.isCatalogueFromHeadOffice());
		}
	}

	@Test
	@DisplayName("Step 7A: supplyFromHeadOffice only on a standalone store with headoffice.url and ownership.supply=HEAD_OFFICE")
	void supplyFromHeadOffice() throws Exception {
		MockEnvironment supply = new MockEnvironment().withProperty("headoffice.url", "http://localhost:888/zsretail/api")
				.withProperty("headoffice.api-key", "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_abcde")
				.withProperty("ownership.catalogue", "HEAD_OFFICE").withProperty("ownership.supply", "HEAD_OFFICE");
		AppConfigDTO on = config(supply, true, true);
		assertTrue(on.isSupplyFromHeadOffice());
		assertEquals(HO, on.getOwnership().get("SUPPLY"));
		for (AppConfigDTO c : Arrays.asList(standalone(), dynamics(), headOffice(), linkedStore())) {
			assertFalse(c.isSupplyFromHeadOffice());
		}
	}

	@Test
	@DisplayName("Invoices from the ERP: supplySource HEAD_OFFICE, ERP or (3.1.1) NONE on a head office, null on a store")
	void supplySource() throws Exception {
		assertEquals(HO, headOffice().getSupplySource());
		MockEnvironment erpSupply = new MockEnvironment().withProperty("node.type", "HEAD_OFFICE")
				.withProperty("ownership.catalogue", "ERP").withProperty("erp.connector", "happyness")
				.withProperty("headoffice.supply.source", "ERP");
		assertEquals("ERP", config(erpSupply, true, true).getSupplySource());
		MockEnvironment none = new MockEnvironment().withProperty("node.type", "HEAD_OFFICE")
				.withProperty("headoffice.stock.enabled", "false").withProperty("headoffice.supply.source", "none");
		assertEquals("NONE", config(none, true, true).getSupplySource());
		for (AppConfigDTO c : Arrays.asList(standalone(), dynamics(), linkedStore())) {
			assertNull(c.getSupplySource());
		}
	}

	@Test
	@DisplayName("JSON: the 11 old keys keep their names and order (the three franchise keys are gone), the new keys come last")
	void jsonKeys() throws Exception {
		ObjectMapper mapper = new ObjectMapper();
		List<String> expected = new ArrayList<>(OLD_KEYS);
		expected.addAll(NEW_KEYS);
		for (AppConfigDTO c : Arrays.asList(standalone(), dynamics(), headOffice(), linkedStore())) {
			JsonNode json = mapper.valueToTree(c);
			List<String> keys = new ArrayList<>();
			json.fieldNames().forEachRemaining(keys::add);
			assertEquals(expected, keys);
		}

		JsonNode erp = mapper.valueToTree(dynamics());
		assertEquals("\"STORE\"", erp.get("nodeType").toString());
		assertEquals("{\"CATALOGUE\":\"ERP\",\"CUSTOMERS\":\"ERP\",\"PAYMENT_METHODS\":\"LOCAL\",\"PROMOTIONS\":\"LOCAL\",\"LOYALTY\":\"LOCAL\",\"SUPPLY\":\"ERP\",\"SELLERS\":\"LOCAL\",\"USERS\":\"LOCAL\"}",
				erp.get("ownership").toString());
		assertEquals("[\"ERP\"]", erp.get("salesUpstreams").toString());
		assertEquals("[]", mapper.valueToTree(standalone()).get("salesUpstreams").toString());
		assertEquals("false", erp.get("headOfficeLinked").toString());
		assertEquals("true", mapper.valueToTree(linkedStore()).get("headOfficeLinked").toString());
		assertEquals("true", erp.get("taxStampActive").toString()); // 2.2.1: ENABLE_TAX_STAMP true and the item
		assertEquals("true", erp.get("posAmountsThreeDecimals").toString()); // 2.2.2: POS_AMOUNTS_3_DECIMALS, any case
		assertFalse(new AppConfigDTO().isPosAmountsThreeDecimals()); // the row absent (a head office): off
		assertEquals("true", erp.get("posCatalogueVisible").toString()); // 3.1.1: POS_CATALOGUE_VISIBLE, any case
		assertFalse(new AppConfigDTO().isPosCatalogueVisible()); // the row absent (a head office): the ticket alone
		assertEquals("false", erp.get("rfidEnabled").toString()); // RFID step 2: no rfid.enabled line
		assertEquals("false", erp.get("warrantyEnabled").toString()); // 3.3.0: no warranty.enabled line
		assertEquals("false", erp.get("storeOrdersEnabled").toString()); // 3.3.0: no storeorders.enabled line
		assertEquals("false", erp.get("eventLogEnabled").toString()); // 3.4.0: no eventlog.enabled line
		assertEquals("{}", erp.get("eventLogTillCodes").toString()); // 3.4.0, step 4: off, no code
		assertEquals("false", erp.get("headOfficeStockPoints").toString()); // 3.1.1: a store (ErpAbilityBeansTest: every shape)
	}

	@Test
	@DisplayName("Step B: tillActions is the registry, the eleven BadgePermission constants (3.2.0: CASH_MOVEMENT; 3.6.0: REMOVE_LINE, EMPTY_CART; 3.9.1: CASH_REFUND, ISSUE_RETURN_VOUCHER; 3.12.0: RETURN_WITH_GIFT) with their till:* keys in order, on every store; empty on a head office")
	void tillActions() throws Exception {
		List<String> codes = Arrays.asList("CONSULT_CUSTOMER_LIST", "MAKE_RETURN", "CASH_REFUND",
				"ISSUE_RETURN_VOUCHER", "RETURN_WITH_GIFT", "APPLY_LINE_DISCOUNT", "APPLY_TOTAL_DISCOUNT", "CLOSE_SESSION_WITH_DISCREPANCY", "CASH_MOVEMENT", "REMOVE_LINE", "EMPTY_CART");
		List<String> keys = Arrays.asList("till:consult-customer-list", "till:make-return", "till:cash-refund",
				"till:issue-return-voucher", "till:return-with-gift", "till:apply-line-discount",
				"till:apply-total-discount", "till:close-session-with-discrepancy", "till:cash-movement",
				"till:remove-line", "till:empty-cart");
		for (AppConfigDTO store : Arrays.asList(standalone(), dynamics(), linkedStore())) {
			List<String> actualCodes = new ArrayList<>();
			List<String> actualKeys = new ArrayList<>();
			List<Boolean> actualChecked = new ArrayList<>();
			store.getTillActions().forEach(a -> {
				actualCodes.add(a.getCode());
				actualKeys.add(a.getKey());
				actualChecked.add(a.isCheckedOnRequest());
			});
			assertEquals(codes, actualCodes, "codes");
			assertEquals(keys, actualKeys, "keys");
			// step D: no request checks the customer list; 3.6.0: nor the two cart rights (the cart is the browser's)
			assertEquals(Arrays.asList(false, true, true, true, true, true, true, true, true, false, false), actualChecked,
					"checkedOnRequest");
			for (BadgePermission action : BadgePermission.values()) {
				assertEquals("till:" + action.name().toLowerCase().replace('_', '-'), action.key(), action.name());
			}
		}
		assertEquals(Arrays.asList(), headOffice().getTillActions(), "a head office has no till");
		assertEquals("{\"code\":\"MAKE_RETURN\",\"key\":\"till:make-return\",\"checkedOnRequest\":true}",
				new ObjectMapper().valueToTree(standalone()).get("tillActions").get(1).toString());
	}

	@Test
	@DisplayName("3.1.0: cashierClosingTicket: DECLARED in any case, Z otherwise and when the row is absent, null on a head office")
	void cashierClosingTicket() throws Exception {
		try {
			assertEquals("DECLARED", dynamics().getCashierClosingTicket()); // the stub: "declared"
			assertEquals("DECLARED", linkedStore().getCashierClosingTicket());
			assertNull(headOffice().getCashierClosingTicket(), "a head office has no till");
			SETUP_OVERRIDES.put(AppConfigAPI.CASHIER_CLOSING_TICKET, null);
			assertEquals("Z", standalone().getCashierClosingTicket(), "the row absent: the ticket Z");
			SETUP_OVERRIDES.put(AppConfigAPI.CASHIER_CLOSING_TICKET, "Z");
			assertEquals("Z", dynamics().getCashierClosingTicket());
			SETUP_OVERRIDES.put(AppConfigAPI.CASHIER_CLOSING_TICKET, "anything");
			assertEquals("Z", dynamics().getCashierClosingTicket());
		} finally {
			SETUP_OVERRIDES.clear();
		}
	}

	@Test
	@DisplayName("Item variants (ZEN), step 11a: navItems is the NAV item service's answer, read on each call; false without it")
	void navItems() throws Exception {
		boolean[] exists = { false };
		NavItemService navItemService = new NavItemService(null, null, null, null, Optional.empty()) {
			@Override
			public boolean hasNavItems() {
				return exists[0];
			}
		};
		assertFalse(dynamics().isNavItems(), "no NAV item service (a hand-built API): false");
		AppConfigDTO before = configWith(navItemService);
		assertFalse(before.isNavItems());
		exists[0] = true; // a catalogue read or a copy down brought the first variant
		assertTrue(configWith(navItemService).isNavItems(), "no cache: the next call sees it");
	}

	/** The store preset without an ERP (standalone()), with this NAV item service. */
	private static AppConfigDTO configWith(NavItemService navItemService) throws Exception {
		NAV_ITEM_SERVICE[0] = navItemService;
		try {
			return standalone();
		} finally {
			NAV_ITEM_SERVICE[0] = null;
		}
	}

	/** The NAV item service config() injects, null = none (navItems false). */
	private static final NavItemService[] NAV_ITEM_SERVICE = { null };

	/** The tree service config() injects, null = none (itemCategories, itemSections false). */
	private static final ItemTreeService[] ITEM_TREE_SERVICE = { null };

	@Test
	@DisplayName("Item variants (ZEN), step 11b: itemCategories and itemSections are the tree service's answers, read on each call")
	void itemTree() throws Exception {
		boolean[] rows = { false, false }; // catégories, sections
		ItemTreeService tree = new ItemTreeService(null, null, null, null) {
			@Override
			public boolean hasCategories() {
				return rows[0];
			}

			@Override
			public boolean hasSections() {
				return rows[1];
			}
		};
		AppConfigDTO none = dynamics();
		assertFalse(none.isItemCategories(), "no tree service (a hand-built API): false");
		assertFalse(none.isItemSections());
		ITEM_TREE_SERVICE[0] = tree;
		try {
			assertFalse(standalone().isItemCategories(), "empty tables (EMTOP, Happyness)");
			rows[0] = true; // the first catalogue read or copy down
			AppConfigDTO categoriesOnly = standalone();
			assertTrue(categoriesOnly.isItemCategories(), "no cache: the next call sees it");
			assertFalse(categoriesOnly.isItemSections(), "each table its own answer");
			rows[1] = true;
			assertTrue(standalone().isItemSections());
		} finally {
			ITEM_TREE_SERVICE[0] = null;
		}
	}

	@Test
	@DisplayName("3.1.1, storeOrdersPost: MANUAL on a head office with the key; null without it and always on a store")
	void storeOrdersPost() throws Exception {
		assertEquals(null, headOffice().getStoreOrdersPost(), "a head office without the key takes no order");
		AppConfigDTO manual = config(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE")
				.withProperty("headoffice.storeorders.post", "manual"), true, true);
		assertEquals("MANUAL", manual.getStoreOrdersPost());
		AppConfigDTO store = config(new MockEnvironment().withProperty("headoffice.storeorders.post", "MANUAL"), true, true);
		assertEquals(null, store.getStoreOrdersPost(), "a store never reads the key");
		assertEquals(null, linkedStore().getStoreOrdersPost());
		// ERP needs a connector with ErpAbility.STORE_ORDERS (zen): network-tests StoreOrdersPostKeyTest
	}

	/** The communication settings config() injects, null = none (the module off: no bean). */
	private static final CommunicationSettings[] COMMUNICATION_SETTINGS = { null };

	@Test
	@DisplayName("3.3.0, communication step 4: off without the line; on a store with loyalty LOCAL, sent here with the"
			+ " channels switched on, and (step 6) on a head office, the owner of the loyalty; on a store whose loyalty is the"
			+ " head office's, not sent here")
	void communication() throws Exception {
		CommunicationConfigDTO off = standalone().getCommunication();
		assertFalse(off.isEnabled());
		assertFalse(off.isSendsHere());
		assertEquals(Collections.emptyList(), off.getChannels());
		MockEnvironment on = new MockEnvironment().withProperty("communication.enabled", "true")
				.withProperty("communication.sms.enabled", "true").withProperty("communication.sms.provider", "test"); // 8e
		COMMUNICATION_SETTINGS[0] = new CommunicationSettings(on, Collections.singletonList("test"));
		try {
			CommunicationConfigDTO store = config(on, true, true).getCommunication();
			assertTrue(store.isEnabled());
			assertTrue(store.isSendsHere());
			assertEquals(Collections.singletonList("SMS"), store.getChannels());
			MockEnvironment headOffice = new MockEnvironment().withProperty("node.type", "HEAD_OFFICE")
					.withProperty("communication.enabled", "true");
			CommunicationConfigDTO ho = config(headOffice, true, true).getCommunication();
			assertTrue(ho.isEnabled());
			assertTrue(ho.isSendsHere()); // step 6: the head office makes and sends its stores' messages
			assertEquals(Collections.singletonList("SMS"), ho.getChannels());
			assertFalse(config(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE"), true, true).getCommunication()
					.isSendsHere());
			MockEnvironment loyaltyUp = new MockEnvironment().withProperty("communication.enabled", "true")
					.withProperty("headoffice.url", "http://localhost:888/zsretail/api")
					.withProperty("headoffice.api-key", "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_abcde")
					.withProperty("ownership.loyalty", "HEAD_OFFICE");
			assertFalse(config(loyaltyUp, true, true).getCommunication().isSendsHere());
		} finally {
			COMMUNICATION_SETTINGS[0] = null;
		}
	}

	@Test
	@DisplayName("3.6.0, ParaFendri step 3: erpInvoiceNow false without a connector posting tickets whole (no ERP, a"
			+ " head office, no connector seen by core); its true is ApplicationModeService.isWholeTicketExport on a store")
	void erpInvoiceNow() throws Exception {
		assertFalse(standalone().isErpInvoiceNow(), "no ERP");
		assertFalse(dynamics().isErpInvoiceNow(), "an ERP store, no connector descriptor in core");
		assertFalse(headOffice().isErpInvoiceNow(), "a head office");
		assertFalse(new AppConfigDTO().isErpInvoiceNow(), "absent: false");
	}

	@Test
	@DisplayName("3.6.0, conventions step 1: conventionEnabled false without the line, blank or wrong; true with"
			+ " convention.enabled=true on a store and on a head office alike")
	void conventionEnabled() throws Exception {
		assertFalse(standalone().isConventionEnabled(), "no line");
		assertFalse(headOffice().isConventionEnabled(), "no line, a head office");
		assertFalse(config(new MockEnvironment().withProperty("convention.enabled", " "), true, true).isConventionEnabled(),
				"blank");
		assertFalse(config(new MockEnvironment().withProperty("convention.enabled", "yes"), true, true).isConventionEnabled(),
				"a wrong value: off, the configuration still answers");
		assertTrue(config(new MockEnvironment().withProperty("convention.enabled", " TRUE "), true, true)
				.isConventionEnabled(), "a store");
		assertTrue(config(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE").withProperty("convention.enabled",
				"true"), true, true).isConventionEnabled(), "a head office");
		assertTrue(config(new MockEnvironment().withProperty("convention.enabled", "true"), false, true)
				.isConventionEnabled(), "a store with an ERP: the switch alone decides");
		assertEquals("false", new ObjectMapper().valueToTree(dynamics()).get("conventionEnabled").toString());
	}

	@Test
	@DisplayName("3.12.0: promotionNewOffers on a store and on a head office alike; 3.14.0: also without promotion.new-offers.enabled, false hides them")
	void promotionNewOffers() throws Exception {
		assertTrue(headOffice().isPromotionNewOffers(), "no line");
		assertEquals("true", new ObjectMapper().valueToTree(dynamics()).get("promotionNewOffers").toString(), "a store, no line");
		assertTrue(config(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE").withProperty("promotion.new-offers.enabled",
				"true"), true, true).isPromotionNewOffers());
		assertTrue(config(new MockEnvironment().withProperty("promotion.new-offers.enabled", "true"), true, true).isPromotionNewOffers());
		for (String off : new String[] { "false", "yes" }) {
			assertFalse(config(new MockEnvironment().withProperty("promotion.new-offers.enabled", off), true, true).isPromotionNewOffers(), off);
		}
	}

	@Test
	@DisplayName("3.12.0: storeSettingsEnabled true only on a head office; 3.14.0: also without storesettings.enabled, false hides them")
	void storeSettingsEnabled() throws Exception {
		assertTrue(headOffice().isStoreSettingsEnabled(), "no line");
		assertFalse(config(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE").withProperty("storesettings.enabled",
				"false"), true, true).isStoreSettingsEnabled());
		assertFalse(config(new MockEnvironment(), true, true).isStoreSettingsEnabled(), "a store, no line");
		assertFalse(config(new MockEnvironment().withProperty("storesettings.enabled", "true"), true, true)
				.isStoreSettingsEnabled(), "a store");
	}

	@Test
	@DisplayName("3.13.0: storeCompanyInfoEnabled true only on a head office with companyinfo.enabled=true")
	void storeCompanyInfoEnabled() throws Exception {
		assertFalse(headOffice().isStoreCompanyInfoEnabled(), "no line");
		assertTrue(config(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE").withProperty("companyinfo.enabled",
				"true"), true, true).isStoreCompanyInfoEnabled());
		assertFalse(config(new MockEnvironment().withProperty("companyinfo.enabled", "true"), true, true)
				.isStoreCompanyInfoEnabled(), "a store");
	}

	@Test
	@DisplayName("3.14.0: storeJobsEnabled true only on a head office with storejobs.enabled=true")
	void storeJobsEnabled() throws Exception {
		assertFalse(headOffice().isStoreJobsEnabled(), "no line");
		assertTrue(config(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE").withProperty("storejobs.enabled", "true"),
				true, true).isStoreJobsEnabled());
		assertFalse(config(new MockEnvironment().withProperty("storejobs.enabled", "true"), true, true).isStoreJobsEnabled(), "a store");
	}

	@Test
	@DisplayName("3.12.0: headOfficeSellersEnabled true only on a head office (3.14.0: also without seller.enabled), sellerEnabled only on a store; a"
			+ " store says who decides its sellers")
	void headOfficeSellersEnabled() throws Exception {
		assertTrue(headOffice().isHeadOfficeSellersEnabled(), "no line");
		assertFalse(headOffice().isSellerEnabled());
		assertFalse(config(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE").withProperty("seller.enabled", "false"), true,
				true).isHeadOfficeSellersEnabled());
		AppConfigDTO alone = config(new MockEnvironment(), true, true);
		assertFalse(alone.isSellerEnabled(), "a store, no line: no sellers at its till");
		assertFalse(alone.isHeadOfficeSellersEnabled());
		AppConfigDTO office = config(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE").withProperty("seller.enabled",
				"true"), true, true);
		assertTrue(office.isHeadOfficeSellersEnabled());
		assertFalse(office.isSellerEnabled());
		AppConfigDTO store = config(new MockEnvironment().withProperty("seller.enabled", "true"), true, true);
		assertFalse(store.isHeadOfficeSellersEnabled());
		assertEquals("LOCAL", String.valueOf(new ObjectMapper().valueToTree(store).get("ownership").get("SELLERS").asText()));
	}

	@Test
	@DisplayName("3.13.0: headOfficeUsersEnabled true only on a head office with user.enabled=true; a store says who decides its users")
	void headOfficeUsersEnabled() throws Exception {
		assertFalse(headOffice().isHeadOfficeUsersEnabled(), "no line");
		assertTrue(config(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE").withProperty("user.enabled", "true"), true,
				true).isHeadOfficeUsersEnabled());
		AppConfigDTO store = config(new MockEnvironment().withProperty("user.enabled", "true"), true, true);
		assertFalse(store.isHeadOfficeUsersEnabled());
		assertEquals("LOCAL", new ObjectMapper().valueToTree(store).get("ownership").get("USERS").asText());
	}

	@Test
	@DisplayName("3.12.0: paymentMethodEnabled true only on a head office; 3.14.0: also without paymentmethod.enabled, false hides them")
	void paymentMethodEnabled() throws Exception {
		assertTrue(headOffice().isPaymentMethodEnabled(), "no line");
		assertFalse(config(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE").withProperty("paymentmethod.enabled", "false"),
				true, true).isPaymentMethodEnabled());
		assertTrue(config(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE").withProperty("paymentmethod.enabled",
				"true"), true, true).isPaymentMethodEnabled());
		assertFalse(config(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE").withProperty("paymentmethod.enabled",
				"yes"), true, true).isPaymentMethodEnabled(), "a wrong value: off, the configuration still answers");
		assertFalse(config(new MockEnvironment().withProperty("paymentmethod.enabled", "true"), true, true)
				.isPaymentMethodEnabled(), "a store");
		assertEquals("false", new ObjectMapper().valueToTree(dynamics()).get("paymentMethodEnabled").toString());
	}

	@Test
	@DisplayName("3.12.0: itemDiscountEnabled true only on a head office with itemdiscount.enabled=true")
	void itemDiscountEnabled() throws Exception {
		assertFalse(headOffice().isItemDiscountEnabled(), "no line");
		assertTrue(config(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE").withProperty("itemdiscount.enabled",
				"true"), true, true).isItemDiscountEnabled());
		assertFalse(config(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE").withProperty("itemdiscount.enabled",
				"yes"), true, true).isItemDiscountEnabled(), "a wrong value: off, the configuration still answers");
		assertFalse(config(new MockEnvironment().withProperty("itemdiscount.enabled", "true"), true, true)
				.isItemDiscountEnabled(), "a store");
		assertEquals("false", new ObjectMapper().valueToTree(dynamics()).get("itemDiscountEnabled").toString());
	}

	@Test
	@DisplayName("3.7.0, sellers: sellerEnabled only with seller.enabled=true on a store (blank, wrong or a head office:"
			+ " off); sellerMode OPTIONAL by default, MANDATORY in any case, null when the module is off")
	void sellers() throws Exception {
		try {
			assertFalse(standalone().isSellerEnabled(), "no line");
			assertNull(standalone().getSellerMode(), "no line: no mode");
			assertFalse(config(new MockEnvironment().withProperty("seller.enabled", " "), true, true).isSellerEnabled());
			assertFalse(config(new MockEnvironment().withProperty("seller.enabled", "yes"), true, true).isSellerEnabled(),
					"a wrong value: off, the configuration still answers");
			assertFalse(config(new MockEnvironment().withProperty("node.type", "HEAD_OFFICE").withProperty("seller.enabled",
					"true"), true, true).isSellerEnabled(), "a head office never sells");
			AppConfigDTO on = config(new MockEnvironment().withProperty("seller.enabled", " True "), true, true);
			assertTrue(on.isSellerEnabled());
			assertEquals(SellerSettings.OPTIONAL, on.getSellerMode(), "the row absent: OPTIONAL");
			SETUP_OVERRIDES.put(SellerSettings.MODE, " mandatory ");
			assertEquals(SellerSettings.MANDATORY, config(new MockEnvironment().withProperty("seller.enabled", "true"), false,
					true).getSellerMode());
			SETUP_OVERRIDES.put(SellerSettings.MODE, "anything");
			assertEquals(SellerSettings.OPTIONAL, config(new MockEnvironment().withProperty("seller.enabled", "true"), true,
					true).getSellerMode());
			assertEquals("false", new ObjectMapper().valueToTree(dynamics()).get("sellerEnabled").toString());
		} finally {
			SETUP_OVERRIDES.clear();
		}
	}

	@Test
	@DisplayName("3.6.0: posCustomerSelectionEnabled false without the line, blank or false, and on a head office; true"
			+ " with pos.customer-selection.enabled=true on a store, with or without an ERP")
	void posCustomerSelectionEnabled() throws Exception {
		String key = "pos.customer-selection.enabled";
		assertFalse(standalone().isPosCustomerSelectionEnabled(), "no line");
		assertFalse(headOffice().isPosCustomerSelectionEnabled(), "a head office");
		assertFalse(config(new MockEnvironment().withProperty(key, " "), true, true).isPosCustomerSelectionEnabled(),
				"blank");
		assertFalse(config(new MockEnvironment().withProperty(key, "false"), true, true).isPosCustomerSelectionEnabled());
		assertTrue(config(new MockEnvironment().withProperty(key, " TRUE "), true, true).isPosCustomerSelectionEnabled(),
				"a store");
		assertTrue(config(new MockEnvironment().withProperty(key, "true"), false, true).isPosCustomerSelectionEnabled(),
				"a store with an ERP (EMTOP)");
		assertEquals("false", new ObjectMapper().valueToTree(dynamics()).get("posCustomerSelectionEnabled").toString());
	}

	@Test
	@DisplayName("3.6.0: transferReceptionEnabled false without the line, blank or false, with or without an ERP and on a"
			+ " head office (true needs a connector that receives transfers: network-tests, TransferReceptionKeyTest)")
	void transferReceptionEnabled() throws Exception {
		String key = "transferreception.enabled";
		assertFalse(standalone().isTransferReceptionEnabled(), "no line");
		assertFalse(dynamics().isTransferReceptionEnabled(), "no line, an ERP");
		assertFalse(headOffice().isTransferReceptionEnabled(), "a head office");
		assertFalse(config(new MockEnvironment().withProperty(key, " "), false, true).isTransferReceptionEnabled(),
				"blank");
		assertFalse(config(new MockEnvironment().withProperty(key, "false"), false, true).isTransferReceptionEnabled());
		assertEquals("false", new ObjectMapper().valueToTree(dynamics()).get("transferReceptionEnabled").toString());
	}

	@Test
	@DisplayName("3.6.0: locationStockEnabled false without the line, blank or false, with or without an ERP and on a"
			+ " head office; true refused here (no connector in core reads it; true with parafendri: network-tests,"
			+ " LocationStockKeyTest)")
	void locationStockEnabled() throws Exception {
		String key = "locationstock.enabled";
		assertFalse(standalone().isLocationStockEnabled(), "no line");
		assertFalse(dynamics().isLocationStockEnabled(), "no line, an ERP");
		assertFalse(headOffice().isLocationStockEnabled(), "a head office");
		assertFalse(config(new MockEnvironment().withProperty(key, " "), false, true).isLocationStockEnabled(), "blank");
		assertFalse(config(new MockEnvironment().withProperty(key, "false"), false, true).isLocationStockEnabled());
		for (String value : Arrays.asList("true", "yes")) {
			Exception refused = org.junit.jupiter.api.Assertions.assertThrows(Exception.class,
					() -> config(new MockEnvironment().withProperty(key, value), false, true));
			Throwable cause = refused.getCause() == null ? refused : refused.getCause();
			assertTrue(cause instanceof IllegalStateException && cause.getMessage().contains(key), value + ": "
					+ cause);
		}
		assertEquals("false", new ObjectMapper().valueToTree(dynamics()).get("locationStockEnabled").toString());
	}

	@Test
	@DisplayName("3.6.0: posManagement gives a store its three POS_MANAGEMENT_* settings (rows absent: not for cashiers,"
			+ " the badge accepted, 5 minutes); null on a head office")
	void posManagement() throws Exception {
		try {
			for (AppConfigDTO store : Arrays.asList(standalone(), dynamics(), linkedStore())) {
				PosManagementConfigDTO settings = store.getPosManagement();
				assertFalse(settings.isForCashiers(), "the row absent: the button of before, never for a cashier");
				assertTrue(settings.isBadge(), "the row absent: the badge accepted");
				assertEquals(5, settings.getIdleMinutes(), "the row absent: 5 minutes");
			}
			assertNull(headOffice().getPosManagement(), "a head office has no till");

			SETUP_OVERRIDES.put(PosManagementSettings.FOR_CASHIERS, "true");
			SETUP_OVERRIDES.put(PosManagementSettings.BADGE, "false");
			SETUP_OVERRIDES.put(PosManagementSettings.IDLE_MINUTES, "12");
			assertEquals(new PosManagementConfigDTO(true, false, 12), standalone().getPosManagement());
			assertEquals("{\"forCashiers\":true,\"badge\":false,\"idleMinutes\":12}",
					new ObjectMapper().valueToTree(standalone()).get("posManagement").toString());
			assertNull(headOffice().getPosManagement(), "a head office: null whatever its rows say");
			assertEquals("null", new ObjectMapper().valueToTree(headOffice()).get("posManagement").toString());

			SETUP_OVERRIDES.put(PosManagementSettings.IDLE_MINUTES, "0");
			assertEquals(5, standalone().getPosManagement().getIdleMinutes(), "a value that is no positive number: 5");
		} finally {
			SETUP_OVERRIDES.clear();
		}
	}

	@Test
	@DisplayName("3.7.0, exchange part 1a: returnModes gives a store its three return modes (rows absent: cash off, voucher"
			+ " on, exchange off, as before); null on a head office")
	void returnModes() throws Exception {
		try {
			for (AppConfigDTO store : Arrays.asList(standalone(), dynamics(), linkedStore())) {
				assertEquals(new com.digithink.zsretail.core.dto.ReturnModesConfigDTO(false, true, false),
						store.getReturnModes(), "the rows absent");
			}
			assertNull(headOffice().getReturnModes(), "a head office has no till");

			SETUP_OVERRIDES.put(com.digithink.zsretail.core.returns.ReturnSettings.CASH_REFUND, "true");
			SETUP_OVERRIDES.put(com.digithink.zsretail.core.returns.ReturnSettings.VOUCHER, "false");
			SETUP_OVERRIDES.put(com.digithink.zsretail.core.returns.ReturnSettings.EXCHANGE, "true");
			assertEquals("{\"cashRefund\":true,\"voucher\":false,\"exchange\":true}",
					new ObjectMapper().valueToTree(standalone()).get("returnModes").toString());
			assertEquals("null", new ObjectMapper().valueToTree(headOffice()).get("returnModes").toString());
		} finally {
			SETUP_OVERRIDES.clear();
		}
	}

	@Test
	@DisplayName("3.7.0, exchange part 2a: foreignReturnsEnabled false without the store's switch bean (every installation"
			+ " of the tests), the bean's value with it")
	void foreignReturnsEnabled() throws Exception {
		for (AppConfigDTO c : Arrays.asList(standalone(), dynamics(), linkedStore(), headOffice())) {
			assertFalse(c.isForeignReturnsEnabled(), "no bean: off");
		}
		assertEquals("false", new ObjectMapper().valueToTree(linkedStore()).get("foreignReturnsEnabled").toString());
		AppConfigAPI api = new AppConfigAPI(null, null, null);
		boolean[] on = { false };
		inject(api, AppConfigAPI.class, "foreignReturnsSwitch",
				(com.digithink.zsretail.core.link.ForeignReturnsSwitch) () -> on[0]);
		assertFalse(api.foreignReturnsEnabled(), "the switch off");
		on[0] = true;
		assertTrue(api.foreignReturnsEnabled(), "the switch on");
	}

	@Test
	@DisplayName("3.7.0, exchange part 3a: foreignVouchersEnabled false without the store's switch bean (every installation"
			+ " of the tests), the bean's value with it, independent of foreignReturnsEnabled")
	void foreignVouchersEnabled() throws Exception {
		for (AppConfigDTO c : Arrays.asList(standalone(), dynamics(), linkedStore(), headOffice())) {
			assertFalse(c.isForeignVouchersEnabled(), "no bean: off");
		}
		assertEquals("false", new ObjectMapper().valueToTree(linkedStore()).get("foreignVouchersEnabled").toString());
		AppConfigAPI api = new AppConfigAPI(null, null, null);
		boolean[] on = { false };
		inject(api, AppConfigAPI.class, "foreignVouchersSwitch",
				(com.digithink.zsretail.core.link.ForeignVouchersSwitch) () -> on[0]);
		assertFalse(api.foreignVouchersEnabled(), "the switch off");
		on[0] = true;
		assertTrue(api.foreignVouchersEnabled(), "the switch on");
		assertFalse(api.foreignReturnsEnabled(), "the exchanges switch is another one");
	}

	@Test
	@DisplayName("3.9.0: badgeSignInEnabled false without the store's bean (every installation of the tests), the bean's"
			+ " value with it")
	void badgeSignInEnabled() throws Exception {
		for (AppConfigDTO c : Arrays.asList(standalone(), dynamics(), linkedStore(), headOffice())) {
			assertFalse(c.isBadgeSignInEnabled(), "no bean: off");
		}
		assertEquals("false", new ObjectMapper().valueToTree(linkedStore()).get("badgeSignInEnabled").toString());
		AppConfigAPI api = new AppConfigAPI(null, null, null);
		boolean[] on = { false };
		inject(api, AppConfigAPI.class, "badgeSignInSwitch",
				(com.digithink.zsretail.core.security.BadgeSignInSwitch) () -> on[0]);
		assertFalse(api.badgeSignInEnabled(), "the switch off");
		on[0] = true;
		assertTrue(api.badgeSignInEnabled(), "the switch on");
	}

	private static void inject(Object target, Class<?> declaringClass, String fieldName, Object value) throws Exception {
		Field field = declaringClass.getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(target, value);
	}

	@Test
	@DisplayName("3.9.1: pendingTicketsEnabled on by default, off only with the row \"false\", on again with table management")
	void pendingTickets() throws Exception {
		MockEnvironment tables = new MockEnvironment().withProperty("pos.table-management.enabled", "true");
		try {
			assertTrue(standalone().isPendingTicketsEnabled(), "no row");
			assertFalse(headOffice().isPendingTicketsEnabled(), "no till");
			for (String on : new String[] { "true", "", "other" }) {
				SETUP_OVERRIDES.put(AppConfigAPI.PENDING_TICKETS_ENABLED, on);
				assertTrue(standalone().isPendingTicketsEnabled(), on);
			}
			SETUP_OVERRIDES.put(AppConfigAPI.PENDING_TICKETS_ENABLED, " False ");
			assertFalse(standalone().isPendingTicketsEnabled());
			assertTrue(config(tables, true, true).isPendingTicketsEnabled(), "a table is a pending ticket");
		} finally {
			SETUP_OVERRIDES.clear();
		}
	}

	@Test
	@DisplayName("3.9.1: a prélèvement's rules: nothing asked by default, nor for an unknown value; none on a head office")
	void withdrawalRules() throws Exception {
		try {
			assertFalse(standalone().isWithdrawalNoteRequired(), "no row");
			assertEquals("NOT_ASKED", standalone().getWithdrawalAuthorisationNumber());
			SETUP_OVERRIDES.put(AppConfigAPI.WITHDRAWAL_NOTE_REQUIRED, " True ");
			for (String value : new String[] { "OPTIONAL", " mandatory ", "NOT_ASKED", "other", "" }) {
				SETUP_OVERRIDES.put(AppConfigAPI.WITHDRAWAL_AUTHORISATION_NUMBER, value);
				String wanted = value.trim().toUpperCase();
				assertEquals("OTHER".equals(wanted) || wanted.isEmpty() ? "NOT_ASKED" : wanted,
						standalone().getWithdrawalAuthorisationNumber(), value);
			}
			assertTrue(standalone().isWithdrawalNoteRequired());
			assertFalse(headOffice().isWithdrawalNoteRequired());
			assertEquals(null, headOffice().getWithdrawalAuthorisationNumber());
		} finally {
			SETUP_OVERRIDES.clear();
		}
	}

	@Test
	@DisplayName("3.9.0: drawerOpenButtonEnabled off by default, on with its row, never without the event log")
	void drawerOpenButton() throws Exception {
		MockEnvironment withLog = new MockEnvironment().withProperty("eventlog.enabled", "true");
		try {
			assertFalse(config(withLog, true, true).isDrawerOpenButtonEnabled(), "no row");
			SETUP_OVERRIDES.put(AppConfigAPI.DRAWER_OPEN_BUTTON, "true");
			assertTrue(config(withLog, true, true).isDrawerOpenButtonEnabled());
			assertFalse(standalone().isDrawerOpenButtonEnabled(), "no event log");
			assertFalse(headOffice().isDrawerOpenButtonEnabled());
		} finally {
			SETUP_OVERRIDES.clear();
		}
	}
}
