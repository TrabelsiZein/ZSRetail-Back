package com.digithink.zsretail.core.dto;

import java.util.List;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Public application configuration for the frontend (e.g. with or without an ERP). The three franchise fields
 * (franchiseAdmin, franchiseCustomer, allowLocalItems) left with step 9, task 9.4a: the frontend reads a missing one as false.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AppConfigDTO {

	/**
	 * True when the POS runs without an ERP. False when integrated with ERP.
	 */
	private boolean standalone;

	/**
	 * True when sales price group and sales discount features are enabled (admin views and pricing logic).
	 */
	private boolean enableSalesPriceGroup;

	/**
	 * True when the loyalty (fidélité) program is enabled. Controlled by GeneralSetup LOYALTY_ENABLED.
	 */
	private boolean loyaltyEnabled;

	/**
	 * Current license status: VALID, WARNING, or the reason it blocks (LicenseStatus).
	 * Frontend uses this to show warning banners and block access when needed.
	 */
	private String licenseStatus;

	/**
	 * Number of days until the current license expires.
	 * Negative when license is expired or missing. Used for warning countdown.
	 */
	private long licenseDaysUntilExpiry;

	/**
	 * True when POS should display images for families, subfamilies and items.
	 * Controlled by GeneralSetup POS_SHOW_IMAGES. Set to false to suppress all
	 * image requests when the network or server is slow.
	 */
	private boolean posShowImages;

	/**
	 * True when POS should display stock quantity on item cards.
	 * Controlled by GeneralSetup POS_SHOW_STOCK. Defaults to false.
	 * Only meaningful where stock is tracked locally (no ERP).
	 */
	private boolean posShowStock;

	/**
	 * True when table management mode is enabled in POS.
	 * 3.2.0: the property pos.table-management.enabled (absent: false), no longer a General setup row.
	 */
	private boolean tableManagementEnabled;

	/**
	 * Number of tables shown in the table selection grid.
	 * 3.2.0: the property pos.table-management.table-count (absent, not a number or not positive: 10).
	 */
	private int tableManagementTableCount;

	/**
	 * Application version string (e.g. "1.2.5"), injected from pom.xml at build time.
	 * Displayed in the frontend footer.
	 */
	private String appVersion;

	/**
	 * True when tombola printing is enabled. When true, a small tombola slip
	 * (ticket number + barcode + customer name + phone) is automatically printed
	 * alongside the main receipt for tickets attached to a loyalty member.
	 * Controlled by GeneralSetup TOMBOLA_ENABLED.
	 */
	private boolean tombolaEnabled;

	/**
	 * Installation type (head office design 2.1): "STORE" or "HEAD_OFFICE".
	 * From ApplicationModeService.getNodeType(). Not used by the frontend yet.
	 */
	private String nodeType;

	/**
	 * Owner of every data domain (head office design 2.2), DataDomain name to DataOwner name,
	 * e.g. {"CATALOGUE": "ERP", ...}. Every domain is present, in DataDomain order.
	 * From ApplicationModeService.ownerOf(domain). Not used by the frontend yet.
	 */
	private Map<String, String> ownership;

	/**
	 * Where copies of tickets, returns and session closings go: SalesUpstream names, empty = nowhere.
	 * From ApplicationModeService.salesUpstreams(). Not used by the frontend yet.
	 */
	private List<String> salesUpstreams;

	/**
	 * True on a store that calls a head office (headoffice.url set, task 1.4). The frontend shows the
	 * "Head office link" page only then. From ApplicationModeService.isHeadOfficeLinked().
	 */
	private boolean headOfficeLinked;

	/**
	 * Step 6: true on a store whose catalogue is the head office's (headoffice.url, ownership.catalogue=HEAD_OFFICE):
	 * head office records are consult-only. Since step 9 the same as ownership.CATALOGUE == HEAD_OFFICE (no franchise
	 * profile derives it any more). From ApplicationModeService.isCatalogueFromHeadOffice().
	 */
	private boolean catalogueFromHeadOffice;

	/**
	 * Step 7A: true on a store whose goods come from the head office by BL (headoffice.url, ownership.supply=HEAD_OFFICE):
	 * the BL reception page exists. Since step 9 the same as ownership.SUPPLY == HEAD_OFFICE (no franchise profile
	 * derives it any more). From ApplicationModeService.isSupplyFromHeadOffice().
	 */
	private boolean supplyFromHeadOffice;

	/**
	 * False only on a head office with headoffice.stock.enabled=false (no stock, no purchases); true on every store, which
	 * never reads the key. From ApplicationModeService.isHeadOfficeWithoutStock(), negated.
	 */
	private boolean headOfficeStock;

	/**
	 * Invoices from the ERP: on a head office, HEAD_OFFICE (its own BLs and supply invoices), ERP (the stores' invoices
	 * are read from the ERP) or, 3.1.1, NONE (it supplies no store); null on a store, which never reads
	 * headoffice.supply.source. From ApplicationModeService.isSupplyFromErpSource() and isSupplyNone().
	 */
	private String supplySource;

	/**
	 * 2.2.1: true on a store whose GeneralSetup ALLOW_DECIMAL_QUANTITY is "true": the till accepts a quantity with up to
	 * 3 decimals. From QuantityPolicy.decimalAllowed().
	 */
	private boolean allowDecimalQuantity;

	/**
	 * 2.2.1, step 5: the tax stamp is active (TaxStampRule: ENABLE_TAX_STAMP reads true in any case or 1, and the
	 * TAX_STAMP item exists). The till adds the stamp amount only on this boolean, the rule the sale uses.
	 */
	private boolean taxStampActive;

	/**
	 * 2.2.2: true on a store whose GeneralSetup POS_AMOUNTS_3_DECIMALS is "true": the POS, payment and return screens show
	 * amounts with 3 decimals instead of 2. Display only; false on a head office (the row is never created there).
	 */
	private boolean posAmountsThreeDecimals;

	/**
	 * RFID step 2: true on a store with rfid.enabled=true (the RFID pages and buttons exist); false everywhere else, and
	 * read as false by the frontend when missing.
	 */
	private boolean rfidEnabled;

	/**
	 * 3.1.0: the ticket the till prints when the cashier closes the session, GeneralSetup CASHIER_CLOSING_TICKET: "Z"
	 * (the ticket Z, also when the row is absent) or "DECLARED" (the amounts declared only); null on a head office.
	 */
	private String cashierClosingTicket;

	/**
	 * Item variants (ZEN), step 11a: at least one item carries a NAV item number, so the "NAV items" page exists (menu
	 * entry and route). Read on each call (one index seek); false for a customer whose ERP gives no variant.
	 */
	private boolean navItems;

	/**
	 * Item variants (ZEN), step 11b: the catégorie table has a row, so the "Catégories" page exists (and the famille page
	 * shows each family's catégorie). Read on each call; false for a customer whose ERP gives no tree.
	 */
	private boolean itemCategories;

	/** Step 11b: the section table has a row, so the "Sections" page exists. Read on each call. */
	private boolean itemSections;

	/**
	 * Step B (3.1.0): the till actions a badge authorises, {code, key} each (TillActions.all(), the one registry): the
	 * frontend builds its badge lists, labels and filters from it. Empty on a head office (no till); read as empty by
	 * the frontend when missing (an older backend).
	 */
	private List<TillActionDTO> tillActions;

	/**
	 * 3.1.1 (store orders): on a head office, how it posts its stores' orders, ERP or MANUAL (headoffice.storeorders.post);
	 * null when it takes none, and always on a store. The head office's "Commandes des magasins" page exists only when set.
	 */
	private String storeOrdersPost;

	/**
	 * 3.1.1: the POS screen opens with its item catalogue shown, GeneralSetup POS_CATALOGUE_VISIBLE "true" (any case);
	 * false when off or absent (a head office). A till that chose with its icon keeps its own choice (the browser).
	 */
	private boolean posCatalogueVisible;

	/**
	 * 3.1.1: the head office keeps points de stock: its catalogue only comes from the ERP and the connector in effect has
	 * the ability HEAD_OFFICE_STOCK_POINTS (the Stock points API exists exactly then). The frontend shows the points de
	 * stock pages, the stores' point and the Item cards' point filter on it; always false on a store.
	 */
	private boolean headOfficeStockPoints;
	/**
	 * 3.3.0, communication step 4: the module of this installation, {enabled, sendsHere, channels}: on or off
	 * (communication.enabled), whether the messages are made and sent here (a store whose loyalty is not the head
	 * office's: the Communication page exists) and the channels switched on (communication.&lt;channel&gt;.enabled, e.g.
	 * ["SMS"]; empty when the module is off). Read as off by the frontend when missing (an older backend).
	 */
	private CommunicationConfigDTO communication;

	/**
	 * 3.3.0: true on a store with warranty.enabled=true (the Warranties page and the /warranty API exist); false
	 * everywhere else, a head office included. Read as false by the frontend when missing (an older backend).
	 */
	private boolean warrantyEnabled;

	/**
	 * 3.3.0: true on a store with storeorders.enabled=true (a store whose goods come from its head office): the pages
	 * "Commandes centrale" and the /store-order API exist. False everywhere else; read as false when missing.
	 */
	private boolean storeOrdersEnabled;

	/**
	 * 3.4.0: true on a store with eventlog.enabled=true (the event log is written); false everywhere else, a head office
	 * included. Read as false by the frontend when missing (an older backend).
	 */
	private boolean eventLogEnabled;

	/**
	 * 3.4.0, event log step 4: the codes the till may send (POST /event-log/batch) and their importance (10, 20, 30),
	 * from the server's catalogue: the till's queue, when full, drops the Step events first and never an Alert. Empty
	 * when the module is off.
	 */
	private java.util.Map<String, Integer> eventLogTillCodes;

	/**
	 * 3.6.0, conventions step 1: true with convention.enabled=true, on a store and on a head office alike; false
	 * everywhere else. The frontend hides the module on a store whose promotions are the head office's (until step 6)
	 * and reads a missing field as false (an older backend).
	 */
	private boolean conventionEnabled;

	/**
	 * 3.6.0, ParaFendri step 3: true on a store whose ERP connector posts tickets whole and makes their invoices
	 * (ErpAbility.WHOLE_TICKET_EXPORT: POST /sales-header/{id}/invoice-now and GET .../erp-invoice-pdf answer); false
	 * elsewhere (EMTOP, no ERP, a head office). The ticket window shows "Préparer et facturer dans l'ERP" and the invoice's
	 * PDF on it; a missing field (an older backend) reads as false.
	 */
	private boolean erpInvoiceNow;

	/**
	 * 3.6.0: true on a store with pos.customer-selection.enabled=true, the cashier picks the ticket's customer (the till's
	 * "Clients" button, the payment screen's customer chip); false elsewhere: every sale is the default customer's. A
	 * missing field (an older backend) reads as true on the front: the button stays, as before.
	 */
	private boolean posCustomerSelectionEnabled;

	/**
	 * 3.6.0, Réception transfert: true on a store with transferreception.enabled=true (its supply the ERP's, its
	 * connector receiving transfers): the menu entries and pages "Transferts à recevoir" and "Réceptions de transferts";
	 * false elsewhere. A missing field (an older backend) reads as false.
	 */
	private boolean transferReceptionEnabled;

	/**
	 * 3.6.0: true on a store with locationstock.enabled=true (its connector reads the stock of every location): the till's
	 * cart lines and the Articles card show a Stock button (GET /location-stock/{itemId}); false elsewhere, and a missing
	 * field (an older backend) reads as false: no button.
	 */
	private boolean locationStockEnabled;

	/**
	 * 3.6.0, "Gestion" from a POS machine: the three General setup choices of a store (the button shown to cashiers, the
	 * badge accepted, the minutes before the automatic return); null on a head office (no till). A missing field (an
	 * older backend) reads on the front as the button of before: never for a cashier.
	 */
	private PosManagementConfigDTO posManagement;

	/**
	 * 3.7.0, sellers: true on a store with seller.enabled=true (the seller label of the till, the mark on each cart line,
	 * the Sellers page); false elsewhere, and a missing field (an older backend) reads as false: nothing shown.
	 */
	private boolean sellerEnabled;

	/**
	 * 3.7.0, sellers: the General setup row SELLER_MODE as it applies, OPTIONAL or MANDATORY (no payment until every line
	 * has its seller); null when the module is off.
	 */
	private String sellerMode;

	/**
	 * 3.7.0, exchange part 1a: the return modes of a store (cash refund, voucher, exchange; ReturnSettings); null on a
	 * head office (no till). A missing field (an older backend) reads on the front as before: the Returns button shown.
	 */
	private ReturnModesConfigDTO returnModes;

	/**
	 * 3.7.0, exchange step 2, part 2a: true on a store whose head office row has "Participe aux échanges inter-magasins"
	 * (received with the heartbeat, saved); false elsewhere, and a missing field (an older backend) reads as false.
	 */
	private boolean foreignReturnsEnabled;

	/**
	 * 3.7.0, exchange step 3, part 3a: true on a store whose head office row has "Accepte les bons des autres magasins"
	 * (received with the heartbeat, saved); false elsewhere, and a missing field (an older backend) reads as false.
	 */
	private boolean foreignVouchersEnabled;

	/**
	 * 3.9.0, "passation de caisse": true on a store whose change of cashier is on: the login page asks GET /login/badge
	 * whether this PC takes a badge; false elsewhere, and a missing field (an older backend) reads as false: the login page
	 * of before.
	 */
	private boolean badgeSignInEnabled;

	/**
	 * 3.9.0: true on a store whose switch "Bouton « Ouvrir le tiroir »" is on and whose event log is written: the button in
	 * the popups "Fermer la session" and "Clôturer la session"; false elsewhere, and a missing field (an older backend)
	 * reads as false: no button.
	 */
	private boolean drawerOpenButtonEnabled;

	/**
	 * 3.9.1: false on a store whose switch "Tickets en attente" is off: no ticket is put on hold at the till (those already
	 * on hold stay listed). Always true with table management. A missing field (an older backend) reads as true.
	 */
	private boolean pendingTicketsEnabled;

	/**
	 * 3.9.1: true on a store whose prélèvements at the till need a note ("Motif obligatoire pour un prélèvement"); false
	 * elsewhere, and a missing field (an older backend) reads as false.
	 */
	private boolean withdrawalNoteRequired;

	/**
	 * 3.9.1: the authorisation number of a prélèvement at the till: "NOT_ASKED", "OPTIONAL" or "MANDATORY"; null on a head
	 * office (no till). A missing field (an older backend) reads as "NOT_ASKED": the field is not shown.
	 */
	private String withdrawalAuthorisationNumber;

	/**
	 * 3.11.0: how the till counts the cash (closing, change of cashier, final closing): "TOTAL" or "NOTES_AND_COINS"; null on
	 * a head office (no till). A missing field (an older backend) reads as "TOTAL".
	 */
	private String cashCountInput;

	/**
	 * 3.11.0: the notes and coins to show, in their order, while cashCountInput is "NOTES_AND_COINS"; empty otherwise. Here
	 * because the login page counts too, with nobody signed in.
	 */
	private java.util.List<CashDenominationDTO> cashDenominations;

	/**
	 * 3.12.0: true on a head office with itemdiscount.enabled=true: the discounts per item are managed there (the import, the
	 * column and the filter of the Items page, the card, the history). False elsewhere, always on a store, and a missing
	 * field (an older backend) reads as false: nothing shown.
	 */
	private boolean itemDiscountEnabled;

	/**
	 * 3.12.0: true on a head office without paymentmethod.enabled=false: it manages the payment methods of its stores (the page, the
	 * column of the Stores page). False elsewhere, always on a store (whose own page never depends on it), and a missing field (an
	 * older backend) reads as false: nothing shown.
	 */
	private boolean paymentMethodEnabled;

	/**
	 * 3.12.0: true on a head office without storesettings.enabled=false: it sends settings to its stores (the page "Réglages des
	 * magasins"). False elsewhere, always on a store, and a missing field (an older backend) reads as false: nothing shown.
	 */
	private boolean storeSettingsEnabled;

	/**
	 * 3.12.0: true on a head office without seller.enabled=false: it manages the sellers of its stores (the page "Vendeurs"). False
	 * elsewhere, always on a store (sellerEnabled there; ownership.SELLERS says who decides its sellers), and a missing field (an
	 * older backend) reads as false: nothing shown.
	 */
	private boolean headOfficeSellersEnabled;

	/**
	 * 3.13.0: true on a head office with user.enabled=true: it manages the users and the roles of its stores (the page
	 * "Utilisateurs des magasins"). False elsewhere, always on a store (ownership.USERS says who decides its users), and a missing
	 * field (an older backend) reads as false: nothing shown.
	 */
	private boolean headOfficeUsersEnabled;

	/**
	 * 3.12.0: the lowest number of the POS page this store accepts (PosPageNumber.MINIMUM): a page below it reloads itself once
	 * as it starts, and cannot save a ticket. Null on a head office (no till); a missing field (an older backend): no minimum.
	 */
	private Integer posPageMinimum;

	/**
	 * 3.12.0: true without promotion.new-offers.enabled=false, on a store and on a head office alike: the Promotions page shows the
	 * progressive promotion, the linked offers and the amount per piece. False, and a missing field (an older backend): hidden.
	 */
	private boolean promotionNewOffers;

	/**
	 * 3.13.0: the POS shows one tile per article, GeneralSetup POS_GROUP_VARIANTS "true" (any case). False when off or absent (a
	 * head office), and a missing field (an older backend) reads as false: one tile per item, as before.
	 */
	private boolean posGroupVariants;

	/**
	 * 3.13.0: true on a head office with companyinfo.enabled=true: it sends company information to its stores (the page
	 * "Informations société des magasins"). False elsewhere, always on a store, and a missing field (an older backend) reads as
	 * false: nothing shown.
	 */
	private boolean storeCompanyInfoEnabled;

	/**
	 * 3.14.0: true on a head office with storejobs.enabled=true: it sees and changes the ERP jobs of its stores (the page "Tâches ERP
	 * des magasins"). False elsewhere, always on a store, and a missing field (an older backend) reads as false: nothing shown.
	 */
	private boolean storeJobsEnabled;
}
