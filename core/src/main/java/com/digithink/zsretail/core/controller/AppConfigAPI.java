package com.digithink.zsretail.core.controller;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.communication.service.CommunicationSettings;
import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.config.PosPageNumber;
import com.digithink.zsretail.core.dto.AppConfigDTO;
import com.digithink.zsretail.core.dto.CashDenominationDTO;
import com.digithink.zsretail.core.dto.CommunicationConfigDTO;
import com.digithink.zsretail.core.dto.PosManagementConfigDTO;
import com.digithink.zsretail.core.dto.ReturnModesConfigDTO;
import com.digithink.zsretail.core.link.ForeignReturnsSwitch;
import com.digithink.zsretail.core.link.ForeignVouchersSwitch;
import com.digithink.zsretail.core.returns.ReturnSettings;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.model.enumeration.SalesUpstream;
import com.digithink.zsretail.core.model.enumeration.TillActions;
import com.digithink.zsretail.core.posaccess.PosManagementSettings;
import com.digithink.zsretail.core.service.DecimalColumnsCheck;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.service.ItemTreeService;
import com.digithink.zsretail.core.service.LicenseService;
import com.digithink.zsretail.core.service.LoyaltyService;
import com.digithink.zsretail.core.service.NavItemService;
import com.digithink.zsretail.core.service.QuantityPolicy;
import com.digithink.zsretail.core.service.TaxStampRule;

import lombok.RequiredArgsConstructor;

/**
 * Exposes application configuration for the frontend (e.g. with or without an ERP).
 * Used to control UI visibility (ERP menu, sync columns) without changing backend behaviour.
 */
@RestController
@RequestMapping("config")
@RequiredArgsConstructor
public class AppConfigAPI {

	/** 2.2.2: a store setting, display only: amounts with 3 decimals on the POS, payment and return screens. */
	public static final String POS_AMOUNTS_THREE_DECIMALS = "POS_AMOUNTS_3_DECIMALS";

	/**
	 * 3.1.1: a store setting, the POS screen opens with its item catalogue shown ("true") or on the ticket alone (false,
	 * also when the row is absent). A till's own choice (its icon, kept by the browser) wins over it.
	 */
	public static final String POS_CATALOGUE_VISIBLE = "POS_CATALOGUE_VISIBLE";

	/**
	 * 3.13.0: a store setting, the POS shows one tile per article and a popup of its variants ("true"), or one tile per item
	 * (false, also when the row is absent: the POS of before); docs/modules/pos-variants.md.
	 */
	public static final String POS_GROUP_VARIANTS = "POS_GROUP_VARIANTS";

	/**
	 * 3.1.0: a store setting, the ticket the till prints when the cashier closes the session: "Z" (the ticket Z, also
	 * when the row is absent) or "DECLARED" (the amounts declared only, the closing ticket of before).
	 */
	public static final String CASHIER_CLOSING_TICKET = "CASHIER_CLOSING_TICKET";

	/**
	 * 3.2.0, POS machines step 2: a store setting, who the cash drawer belongs to: "CASHIER" (the default, also when the
	 * row is absent: nothing refused) or "POS_MACHINE" (a session per registered POS machine, selling only from it).
	 * Read and checked by the store (CashDrawerSetting, CashDrawerSettingCheck); docs/modules/pos-machines.md.
	 */
	public static final String CASH_DRAWER_OWNER = "CASH_DRAWER_OWNER";

	/**
	 * 3.2.0, the differences, step A (store only, off by default): a session does not open while the previous session of
	 * its drawer is closed and not yet verified (docs/modules/cash-sessions.md).
	 */
	public static final String VERIFY_PREVIOUS_SESSION_BEFORE_OPENING = "VERIFY_PREVIOUS_SESSION_BEFORE_OPENING";

	/**
	 * 3.9.0, "passation de caisse" (store only): may the cashier of an open session change: "OFF" (the default, also when
	 * the row is absent) or "WITHOUT_COUNT" (on). Read and checked by the store (CashierChangeSetting,
	 * CashierChangeSettingCheck); docs/modules/cashier-change.md.
	 */
	public static final String CASHIER_CHANGE = "CASHIER_CHANGE";

	/**
	 * 3.9.0, "passation de caisse" step 6 (store only): does the cashier who gives up the drawer count its cash: "NEVER" (the
	 * default, also when the row is absent), "OPTIONAL" or "MANDATORY". Only while CASHIER_CHANGE is on (the same classes).
	 */
	public static final String CASHIER_CHANGE_COUNT = "CASHIER_CHANGE_COUNT";

	/**
	 * 3.9.0, "passation de caisse" step 3 (store only): the fixed opening amount, empty (the default) or above 0; proposed
	 * to an opening, with CASHIER_CHANGE on, when the last clôture left nothing in the drawer (FixedOpeningAmount).
	 */
	public static final String FIXED_OPENING_AMOUNT = "FIXED_OPENING_AMOUNT";

	/**
	 * 3.9.0 (store only): the button "Ouvrir le tiroir" in the closing and in the clôture, "false" by default; only where the
	 * event log is written (store.draweropening.DrawerOpenButton); docs/modules/drawer-opening.md.
	 */
	public static final String DRAWER_OPEN_BUTTON = "DRAWER_OPEN_BUTTON";

	/**
	 * 3.9.1 (store only): the pending tickets, "true" by default (also when the row is absent); "false": no ticket is put on
	 * hold any more. Checked by the store (store.pendingticket.PendingTickets); docs/modules/pending-tickets.md.
	 */
	public static final String PENDING_TICKETS_ENABLED = "PENDING_TICKETS_ENABLED";

	/**
	 * 3.9.1 (store only): "true": a prélèvement recorded at the till needs a note; "false" by default. Checked by the store
	 * (store.cashmovement.service.WithdrawalRules); docs/modules/cash-sessions.md, "The prélèvement's rules".
	 */
	public static final String WITHDRAWAL_NOTE_REQUIRED = "WITHDRAWAL_NOTE_REQUIRED";

	/**
	 * 3.9.1 (store only): the authorisation number of a prélèvement recorded at the till: "NOT_ASKED" (the default, also when
	 * the row is absent or unknown), "OPTIONAL" or "MANDATORY" (the same class).
	 */
	public static final String WITHDRAWAL_AUTHORISATION_NUMBER = "WITHDRAWAL_AUTHORISATION_NUMBER";

	/** The choices of WITHDRAWAL_AUTHORISATION_NUMBER, as its row keeps them (general_setup.config_options). */
	public static final String WITHDRAWAL_AUTHORISATION_OPTIONS = "NOT_ASKED,OPTIONAL,MANDATORY";

	/**
	 * 3.11.0 (store only): how the cash is counted at the closing, the change of cashier and the final closing: "TOTAL" (the
	 * default, also when the row is absent or unknown) or "NOTES_AND_COINS". Checked by the store
	 * (store.cashcount.service.CashDenominations); docs/modules/cash-count.md.
	 */
	public static final String CASH_COUNT_INPUT = "CASH_COUNT_INPUT";

	/** The choice of CASH_COUNT_INPUT that counts by notes and coins. */
	public static final String CASH_COUNT_BY_DENOMINATION = "NOTES_AND_COINS";

	/** The choices of CASH_COUNT_INPUT, as its row keeps them (general_setup.config_options). */
	public static final String CASH_COUNT_INPUT_OPTIONS = "TOTAL,NOTES_AND_COINS";

	/** The one reading of CASH_COUNT_INPUT: one of its choices, "TOTAL" for anything else. */
	public static String cashCountInput(String value) {
		return value != null && CASH_COUNT_BY_DENOMINATION.equalsIgnoreCase(value.trim()) ? CASH_COUNT_BY_DENOMINATION
				: "TOTAL";
	}

	/** The one reading of WITHDRAWAL_NOTE_REQUIRED: on only for "true". */
	public static boolean withdrawalNoteRequired(String value) {
		return value != null && "true".equalsIgnoreCase(value.trim());
	}

	/** The one reading of WITHDRAWAL_AUTHORISATION_NUMBER: one of its choices, "NOT_ASKED" for anything else. */
	public static String withdrawalAuthorisationNumber(String value) {
		String wanted = value == null ? "" : value.trim().toUpperCase(java.util.Locale.ROOT);
		return "OPTIONAL".equals(wanted) || "MANDATORY".equals(wanted) ? wanted : "NOT_ASKED";
	}

	/**
	 * The one reading of PENDING_TICKETS_ENABLED: off only for "false", and never with table management, whose open tables
	 * are pending tickets.
	 */
	public static boolean pendingTicketsOn(String value, boolean tableManagement) {
		return tableManagement || value == null || !"false".equalsIgnoreCase(value.trim());
	}

	/** CASHIER_CLOSING_TICKET read: "DECLARED" in any case, else "Z"; null on a head office (no till). */
	String cashierClosingTicket() {
		if (applicationModeService.isHeadOffice()) {
			return null;
		}
		return "DECLARED".equalsIgnoreCase(generalSetupService.findValueByCode(CASHIER_CLOSING_TICKET)) ? "DECLARED"
				: "Z";
	}

	private final ApplicationModeService applicationModeService;
	private final LicenseService licenseService;
	private final GeneralSetupService generalSetupService;

	@Value("${pos.pricing.enable-sales-price-group:false}")
	private boolean enableSalesPriceGroup;

	@Value("${app.version:unknown}")
	private String appVersion;

	/**
	 * 3.2.0: table management (restaurants, coffee shops) is an installation's choice, no longer a General setup row:
	 * {@link #TABLE_MANAGEMENT_ENABLED} (absent or anything but true: off) and {@link #TABLE_MANAGEMENT_TABLE_COUNT}
	 * (absent, not a number or not positive: 10). Read through the Environment, so an installation file needs no line.
	 */
	@Autowired
	private Environment environment;

	static final String TABLE_MANAGEMENT_ENABLED = "pos.table-management.enabled";
	static final String TABLE_MANAGEMENT_TABLE_COUNT = "pos.table-management.table-count";
	static final int DEFAULT_TABLE_COUNT = 10;

	public static boolean tableManagementEnabled(Environment environment) {
		String value = environment.getProperty(TABLE_MANAGEMENT_ENABLED);
		return value != null && "true".equalsIgnoreCase(value.trim());
	}

	static int tableManagementTableCount(Environment environment) {
		String value = environment.getProperty(TABLE_MANAGEMENT_TABLE_COUNT);
		try {
			int count = value == null ? DEFAULT_TABLE_COUNT : Integer.parseInt(value.trim());
			return count > 0 ? count : DEFAULT_TABLE_COUNT;
		} catch (NumberFormatException e) {
			return DEFAULT_TABLE_COUNT;
		}
	}

	@Autowired
	private LoyaltyService loyaltyService;

	@Autowired
	private TaxStampRule taxStampRule;

	@Autowired(required = false)
	private DecimalColumnsCheck decimalColumns;

	/** Always there in the applications; absent in the tests that build this API by hand (navItems false). */
	@Autowired(required = false)
	private NavItemService navItemService;

	/** 3.3.0: only with the communication module on (Installation.COMMUNICATION); absent: no channel. */
	@Autowired(required = false)
	private CommunicationSettings communicationSettings;

	/** As navItemService: absent in the hand-built tests (itemCategories, itemSections false). */
	@Autowired(required = false)
	private ItemTreeService itemTreeService;

	/** 3.4.0, event log step 8: the level (the till sends no Step while only Notable and Alert are stored). */
	@Autowired(required = false)
	private com.digithink.zsretail.core.eventlog.service.EventLogSettings eventLogSettings;

	/** 3.7.0, exchange 2a: the store's "takes part in the exchanges between stores" switch; none off a linked store. */
	@Autowired(required = false)
	private ForeignReturnsSwitch foreignReturnsSwitch;

	/** 3.7.0, exchange 3a: the store's "accepts the vouchers of the other stores" switch; none off a linked store. */
	@Autowired(required = false)
	private ForeignVouchersSwitch foreignVouchersSwitch;

	/** 3.9.0, "passation de caisse" step 4b: the badge at the login page; none on a head office. */
	@Autowired(required = false)
	private com.digithink.zsretail.core.security.BadgeSignInSwitch badgeSignInSwitch;

	/** 3.11.0: the store's active notes and coins; none on a head office. */
	@Autowired(required = false)
	private com.digithink.zsretail.core.service.ActiveCashDenominations activeCashDenominations;

	/**
	 * GET /config - returns public app config (standalone, enableSalesPriceGroup, loyaltyEnabled, etc.).
	 * Allowed without authentication so the frontend can load it on app init.
	 */
	@GetMapping
	public ResponseEntity<AppConfigDTO> getConfig() {
		List<CashDenominationDTO> cashDenominations = cashDenominations();
		boolean loyaltyEnabled = loyaltyService.isLoyaltyEnabled();
		String posShowImagesVal = generalSetupService.findValueByCode("POS_SHOW_IMAGES");
		boolean posShowImages = posShowImagesVal == null || !"false".equalsIgnoreCase(posShowImagesVal);
		String posShowStockVal = generalSetupService.findValueByCode("POS_SHOW_STOCK");
		boolean posShowStock = "true".equalsIgnoreCase(posShowStockVal);
		boolean tableManagementEnabled = tableManagementEnabled(environment);
		int tableManagementTableCount = tableManagementTableCount(environment);
		boolean tombolaEnabled = "true".equalsIgnoreCase(generalSetupService.findValueByCode("TOMBOLA_ENABLED"));
		return ResponseEntity.ok(new AppConfigDTO(
				!applicationModeService.hasErp(), // step 9: the field keeps its name and value (no ERP)
				enableSalesPriceGroup,
				loyaltyEnabled,
				licenseService.getStatus().name(),
				licenseService.getDaysUntilExpiry(),
				posShowImages,
				posShowStock,
				tableManagementEnabled,
				tableManagementTableCount,
				appVersion,
				tombolaEnabled,
				applicationModeService.getNodeType().name(),
				ownership(),
				salesUpstreams(),
				applicationModeService.isHeadOfficeLinked(),
				applicationModeService.isCatalogueFromHeadOffice(),
				applicationModeService.isSupplyFromHeadOffice(),
				!applicationModeService.isHeadOfficeWithoutStock(),
				!applicationModeService.isHeadOffice() ? null
						: applicationModeService.isSupplyFromErpSource() ? "ERP"
						: applicationModeService.isSupplyNone() ? "NONE" : "HEAD_OFFICE", // 3.1.1: NONE
				"true".equalsIgnoreCase(generalSetupService.findValueByCode(QuantityPolicy.SETTING))
						&& (decimalColumns == null || decimalColumns.ready()), // 2.2.1: off while a column is still int
				taxStampRule.active(),
				"true".equalsIgnoreCase(generalSetupService.findValueByCode(POS_AMOUNTS_THREE_DECIMALS)),
				applicationModeService.isRfidEnabled(),
				cashierClosingTicket(),
				navItemService != null && navItemService.hasNavItems(),
				itemTreeService != null && itemTreeService.hasCategories(),
				itemTreeService != null && itemTreeService.hasSections(),
				// step B: the till actions registry; a head office has no till
				applicationModeService.isHeadOffice() ? Collections.emptyList() : TillActions.all(),
				applicationModeService.getStoreOrdersPost(), // 3.1.1: ERP, MANUAL or null (a store: always null)
				"true".equalsIgnoreCase(generalSetupService.findValueByCode(POS_CATALOGUE_VISIBLE)), // 3.1.1
				applicationModeService.isHeadOfficeStockPoints(), // 3.1.1: the points de stock pages and filters
				communication(), // 3.3.0, communication step 4
				applicationModeService.isWarrantyEnabled(), // 3.3.0: warranty.enabled
				applicationModeService.isStoreOrdersEnabled(), // 3.3.0: storeorders.enabled
				applicationModeService.isEventLogEnabled(), // 3.4.0: eventlog.enabled
				eventLogTillCodes(), // 3.4.0, event log step 4
				applicationModeService.isConventionEnabled(), // 3.6.0: convention.enabled
				// 3.6.0, ParaFendri step 3: a store whose connector invoices at once (invoice-now, erp-invoice-pdf)
				!applicationModeService.isHeadOffice() && applicationModeService.isWholeTicketExport(),
				applicationModeService.isPosCustomerSelectionEnabled(), // 3.6.0: pos.customer-selection.enabled
				applicationModeService.isTransferReceptionEnabled(), // 3.6.0: transferreception.enabled
				applicationModeService.isLocationStockEnabled(), // 3.6.0: locationstock.enabled
				posManagement(), // 3.6.0: "Gestion" from a POS machine
				applicationModeService.isSellerEnabled(), // 3.7.0: seller.enabled
				sellerMode(), // 3.7.0: SELLER_MODE
				returnModes(), // 3.7.0, exchange part 1a
				foreignReturnsEnabled(), // 3.7.0, exchange part 2a
				foreignVouchersEnabled(), // 3.7.0, exchange part 3a
				badgeSignInEnabled(), // 3.9.0, "passation de caisse"
				drawerOpenButtonEnabled(), // 3.9.0: DRAWER_OPEN_BUTTON
				pendingTicketsEnabled(), // 3.9.1: PENDING_TICKETS_ENABLED
				!applicationModeService.isHeadOffice() && withdrawalNoteRequired(
						generalSetupService.findValueByCode(WITHDRAWAL_NOTE_REQUIRED)), // 3.9.1
				applicationModeService.isHeadOffice() ? null : withdrawalAuthorisationNumber(
						generalSetupService.findValueByCode(WITHDRAWAL_AUTHORISATION_NUMBER)), // 3.9.1
				applicationModeService.isHeadOffice() ? null
						: cashDenominations.isEmpty() ? "TOTAL" : CASH_COUNT_BY_DENOMINATION, // 3.11.0: CASH_COUNT_INPUT
				cashDenominations, // 3.11.0
				applicationModeService.isItemDiscountEnabled(), // 3.12.0: itemdiscount.enabled
				applicationModeService.isPaymentMethodEnabled(), // 3.12.0: paymentmethod.enabled
				applicationModeService.isStoreSettingsEnabled(), // 3.12.0: storesettings.enabled
				applicationModeService.isHeadOfficeSellersEnabled(), // 3.12.0: seller.enabled on a head office
				applicationModeService.isHeadOfficeUsersEnabled(), // 3.13.0: user.enabled
				applicationModeService.isHeadOffice() ? null : Integer.valueOf(PosPageNumber.MINIMUM), // 3.12.0
				applicationModeService.isPromotionNewOffersEnabled(), // 3.12.0: promotion.new-offers.enabled
				"true".equalsIgnoreCase(generalSetupService.findValueByCode(POS_GROUP_VARIANTS)), // 3.13.0
				applicationModeService.isStoreCompanyInfoEnabled(), // 3.13.0: companyinfo.enabled
				applicationModeService.isStoreJobsEnabled() // 3.14.0: storejobs.enabled
		));
	}

	/**
	 * 3.11.0: the active notes and coins while the cash is counted by them; empty otherwise (the till then asks a total, also
	 * if no line were active).
	 */
	List<CashDenominationDTO> cashDenominations() {
		return activeCashDenominations != null && CASH_COUNT_BY_DENOMINATION.equals(
				cashCountInput(generalSetupService.findValueByCode(CASH_COUNT_INPUT)))
						? activeCashDenominations.activeDenominations()
						: Collections.emptyList();
	}

	/** 3.7.0: SELLER_MODE as it applies (OPTIONAL when the row is absent); null when the sellers module is off. */
	String sellerMode() {
		return applicationModeService.isSellerEnabled()
				? com.digithink.zsretail.core.seller.SellerSettings.mode(generalSetupService.findValueByCode(
						com.digithink.zsretail.core.seller.SellerSettings.MODE))
				: null;
	}

	/** 3.7.0, exchange part 2a: the saved switch of a store linked to a head office; false elsewhere (no bean). */
	boolean foreignReturnsEnabled() {
		return foreignReturnsSwitch != null && foreignReturnsSwitch.on();
	}

	/** 3.7.0, exchange part 3a: the saved switch of a store linked to a head office; false elsewhere (no bean). */
	boolean foreignVouchersEnabled() {
		return foreignVouchersSwitch != null && foreignVouchersSwitch.on();
	}

	/** 3.9.0: the badge at the login page, while the change of cashier is on; false elsewhere (no bean). */
	boolean badgeSignInEnabled() {
		return badgeSignInSwitch != null && badgeSignInSwitch.badgeSignIn();
	}

	/** 3.9.0: the button "Ouvrir le tiroir"; false without the event log (a head office never has one). */
	boolean drawerOpenButtonEnabled() {
		return applicationModeService.isEventLogEnabled()
				&& "true".equalsIgnoreCase(generalSetupService.findValueByCode(DRAWER_OPEN_BUTTON));
	}

	/** 3.9.1: whether the till may put a ticket on hold; false on a head office (no till). */
	boolean pendingTicketsEnabled() {
		return !applicationModeService.isHeadOffice() && pendingTicketsOn(
				generalSetupService.findValueByCode(PENDING_TICKETS_ENABLED), tableManagementEnabled(environment));
	}

	/** 3.7.0, exchange part 1a: the store's return modes as they apply now; null on a head office (no till). */
	ReturnModesConfigDTO returnModes() {
		return applicationModeService.isHeadOffice() ? null : ReturnSettings.read(generalSetupService::findValueByCode);
	}

	/** 3.6.0: the three POS_MANAGEMENT_* settings as they apply now; null on a head office (no till). */
	PosManagementConfigDTO posManagement() {
		return applicationModeService.isHeadOffice() ? null
				: PosManagementSettings.read(generalSetupService::findValueByCode);
	}

	/** 3.4.0, event log step 4: the codes the till may send and their importance; none when the module is off. */
	java.util.Map<String, Integer> eventLogTillCodes() {
		java.util.Map<String, Integer> codes = new java.util.TreeMap<>();
		if (applicationModeService.isEventLogEnabled()) {
			for (com.digithink.zsretail.core.eventlog.EventCode code : com.digithink.zsretail.core.eventlog.EventCode.FROM_TILL) {
				// step 8: below the level (the Steps when only Notable and Alert are stored) the till sends nothing
				if (eventLogSettings == null || eventLogSettings.stores(code)) {
					codes.put(code.name(), code.getImportance());
				}
			}
		}
		return codes;
	}

	/** 3.3.0, communication step 4: on or off, sent here or not, the channels switched on (none when off). */
	CommunicationConfigDTO communication() {
		boolean enabled = applicationModeService.isCommunicationEnabled();
		return new CommunicationConfigDTO(enabled, applicationModeService.isCommunicationSentHere(),
				enabled && communicationSettings != null ? communicationSettings.enabledChannels() : Collections.emptyList());
	}

	/** Every DataDomain name to its DataOwner name, in DataDomain order. */
	private Map<String, String> ownership() {
		Map<String, String> ownership = new LinkedHashMap<>();
		for (DataDomain domain : DataDomain.ownershipDomains()) {
			ownership.put(domain.name(), applicationModeService.ownerOf(domain).name());
		}
		return ownership;
	}

	/** SalesUpstream names in enum order; empty when sales go nowhere. */
	private List<String> salesUpstreams() {
		List<String> upstreams = new ArrayList<>();
		for (SalesUpstream upstream : applicationModeService.salesUpstreams()) {
			upstreams.add(upstream.name());
		}
		return upstreams;
	}
}
