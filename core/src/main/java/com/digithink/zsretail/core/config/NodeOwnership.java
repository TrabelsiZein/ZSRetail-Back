package com.digithink.zsretail.core.config;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.core.env.PropertyResolver;

import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.model.enumeration.DataOwner;
import com.digithink.zsretail.core.model.enumeration.NodeType;
import com.digithink.zsretail.core.model.enumeration.SalesUpstream;
import com.digithink.zsretail.erp.api.ErpAbilities;
import com.digithink.zsretail.erp.api.ErpAbility;

/**
 * Installation type, owner of each data domain and sales upstreams (head office design 2.1, 2.2).
 *
 * Each value comes from its optional property when present ({@code node.type}, {@code ownership.<domain>},
 * {@code sales.upstream}); the type file states every one of them (configuration step C1, docs/deployment-modes.md).
 * Absent: the owner is LOCAL, the node type STORE and the sales go nowhere. The property application.standalone was
 * removed (task 9.3): a configuration that still sets it stops the startup with a message naming the types.
 *
 * An explicit value that is unknown, or an owner the domain does not allow, throws {@link IllegalStateException}
 * naming the key, so the application does not start. The franchise profiles were removed (step 9, task 9.4a):
 * since code cleanup step 8 their keys are refused at startup, whatever their value ({@link OldLines}).
 *
 * Head office ({@code node.type=HEAD_OFFICE}, docs/modules/head-office.md): it never sells, so sales go nowhere
 * when {@code sales.upstream} is absent. The startup also fails on a head office with an explicit owner HEAD_OFFICE,
 * or with a non-empty sales.upstream.
 *
 * Head office link (task 1.4): when {@code headoffice.url} is set, the startup fails on a head office, with a blank
 * {@code headoffice.api-key}, or with a {@code headoffice.heartbeat-interval-seconds} below 1. Stores page (task 1.5):
 * on a head office, the startup fails with a {@code headoffice.offline-after-seconds} below 1, or with a
 * {@code headoffice.stock.enabled} other than true or false (never read on a store). Sales copies (tasks 2.1,
 * 2.4): when {@code headoffice.url} is set, the startup fails with a {@code headoffice.sales-push.from-date} that is
 * not a date, a {@code headoffice.sales-push.batch-size} outside 1..1000 or a
 * {@code headoffice.sales-push.interval-seconds} below 1 or (task 2.6) a {@code headoffice.log-retention-days} below 1;
 * on a store, an explicit {@code sales.upstream} that includes
 * HEAD_OFFICE without {@code headoffice.url} fails too.
 * <p>
 * Copies down (step 3): a store with an explicit {@code ownership.promotions=HEAD_OFFICE} without {@code headoffice.url}
 * fails; with the URL set, a {@code headoffice.pull.interval-seconds} below 1 fails. Shared loyalty (step 4): the same
 * for {@code ownership.loyalty=HEAD_OFFICE}, and with the URL set a {@code headoffice.loyalty-push.interval-seconds}
 * below 1 fails. Catalogue (step 6): the same for {@code ownership.catalogue=HEAD_OFFICE}. Supply (step 7A): the same for
 * {@code ownership.supply=HEAD_OFFICE}, which also fails without {@code ownership.catalogue=HEAD_OFFICE} (a BL names head office items by code); with the URL set a
 * {@code headoffice.supply-push.interval-seconds} below 1 fails.
 * <p>
 * The ERP owns all or nothing (step 9, tasks 9.1a and 9.3): the catalogue, the customers and the supply (the domains an
 * ERP can own) are the ERP's together, or none of them is. Any other mix stops the startup (an ERP store, its items
 * from a head office, for example), so "an owner is the ERP" answers every step 9 question (ModeQuestionTruthTableTest).
 * One exception, on a head office only (ERP catalogue, step 1): the catalogue from the ERP with the customers and the
 * supply not the ERP's ({@link #isErpCatalogueOnly()}). Such a head office reads its items from the ERP and keeps
 * everything else of a head office without an ERP (catalogue feed, price lists, BLs, supply prices and invoices).
 * <p>
 * Invoices from the ERP: on such a head office, {@code headoffice.supply.source=ERP} replaces its BLs and invoices by the
 * ERP's invoices ({@link #isSupplyFromErpSourceSet}); the startup fails with another value than HEAD_OFFICE, ERP or NONE,
 * with ERP on any other head office, or with ERP without a connector that reads the ERP's invoices
 * ({@code ErpAbility.SUPPLY_INVOICES}). NONE (3.1.1, {@link #isSupplyNoneSet}): the head office supplies no store (no BL,
 * supply price, supply invoice or network stock); accepted only with {@code headoffice.stock.enabled=false} and without
 * {@code headoffice.storeorders.post}. A store never reads the key.
 * <p>
 * RFID (RFID step 2): {@code rfid.enabled}, true or false (false when absent; 3.5.0: or blank, {@link #moduleSwitch});
 * any other value stops the startup, and true on a head office too ({@link #isRfidSet}).
 * <p>
 * Warranties (3.3.0): {@code warranty.enabled}, the Warranties page of a store, as rfid.enabled: true or false (false
 * when absent or blank); any other value stops the startup, and true on a head office too ({@link #isWarrantySet}).
 * <p>
 * Store orders (3.3.0): {@code storeorders.enabled}, the store's "Commandes centrale", as rfid.enabled: true or false
 * (false when absent or blank, {@link #moduleSwitch}); any other value stops the startup, and true anywhere but a store whose goods come from its head
 * office too ({@link #isStoreOrdersEnabledSet}).
 * <p>
 * Event log (3.4.0): {@code eventlog.enabled}, the store's "Journal des événements", as warranty.enabled: true or false
 * (false when absent or blank); any other value stops the startup, and true on a head office too ({@link #isEventLogSet}).
 * <p>
 * Customer selection (3.6.0): {@code pos.customer-selection.enabled}, the till's "Clients" button, as warranty.enabled:
 * true or false (false when absent or blank); any other value stops the startup, and true on a head office too
 * ({@link #isPosCustomerSelectionSet}).
 * <p>
 * Réception transfert (3.6.0): {@code transferreception.enabled}, the store's reception of the ERP's transfers, as
 * storeorders.enabled: true or false (false when absent or blank); any other value stops the startup, and true anywhere
 * but a store whose supply is the ERP's with a connector that receives transfers (ErpAbility.TRANSFER_RECEPTION)
 * ({@link #isTransferReceptionSet}).
 * <p>
 * Stock in all locations (3.6.0): {@code locationstock.enabled}, an item's stock in every location of the ERP read live
 * (the till and the Articles page), as storeorders.enabled: true or false (false when absent or blank); any other value
 * stops the startup, and true anywhere but a store whose connector reads it (ErpAbility.LOCATION_STOCK)
 * ({@link #isLocationStockSet}).
 * <p>
 * Communication (3.3.0, step 1): {@code communication.enabled}, true or false; absent or blank is false (the module does
 * nothing, as 3.2.0); any other value is one WARN and the module off since step 8e ({@link #isCommunicationSet}). A store
 * and a head office alike.
 * <p>
 * Conventions (3.6.0, step 1): {@code convention.enabled}, as communication.enabled: true or false; absent or blank is
 * false; any other value is one WARN and the module off, never a startup stop ({@link #isConventionSet}). A store and a
 * head office alike.
 * <p>
 * Discounts per item (3.12.0): {@code itemdiscount.enabled}, as convention.enabled but read on a head office only
 * ({@link #isItemDiscountSet}). It hides their management, never their price.
 * <p>
 * Payment methods managed from the head office (3.12.0): {@code paymentmethod.enabled}, a head office only
 * ({@link #isPaymentMethodSet}). 3.14.0: on when absent or blank. Off: nothing of it is shown, answered, announced nor sent.
 * <p>
 * Settings sent to the stores (3.12.0): {@code storesettings.enabled}, the same ({@link #isStoreSettingsSet}).
 * <p>
 * Company information sent to the stores (3.13.0): {@code companyinfo.enabled}, as itemdiscount.enabled: off when absent
 * ({@link #isCompanyInfoSet}).
 * <p>
 * ERP jobs of the stores seen and changed from the head office (3.14.0): {@code storejobs.enabled}, as companyinfo.enabled
 * ({@link #isStoreJobsSet}).
 * <p>
 * Sellers (3.7.0): {@code seller.enabled}, on a store its sellers module, off when absent ({@link #isSellerSet}); on a head office,
 * since 3.12.0, the sellers managed there for its stores, on when absent since 3.14.0 ({@link #isHeadOfficeSellersSet}).
 * <p>
 * 3.13.0: {@code user.enabled}, a head office that manages the users and the roles of its stores ({@link #isHeadOfficeUsersSet}).
 * <p>
 * The new promotion offers (3.12.0): {@code promotion.new-offers.enabled}, a store and a head office alike; 3.14.0: on when absent
 * or blank ({@link #isPromotionNewOffersSet}). It hides their management, never their price.
 */
public final class NodeOwnership {

	static final String NODE_TYPE_KEY = "node.type";
	static final String SALES_UPSTREAM_KEY = "sales.upstream";
	static final String HEADOFFICE_URL_KEY = "headoffice.url";
	static final String HEADOFFICE_API_KEY_KEY = "headoffice.api-key";
	static final String HEARTBEAT_INTERVAL_KEY = "headoffice.heartbeat-interval-seconds";
	static final String OFFLINE_AFTER_KEY = "headoffice.offline-after-seconds";
	static final String SALES_PUSH_FROM_DATE_KEY = "headoffice.sales-push.from-date";
	static final String SALES_PUSH_BATCH_SIZE_KEY = "headoffice.sales-push.batch-size";
	static final String SALES_PUSH_INTERVAL_KEY = "headoffice.sales-push.interval-seconds";
	static final String LOG_RETENTION_KEY = "headoffice.log-retention-days";
	static final String PULL_INTERVAL_KEY = "headoffice.pull.interval-seconds";
	static final String LOYALTY_PUSH_INTERVAL_KEY = "headoffice.loyalty-push.interval-seconds";
	static final String SUPPLY_PUSH_INTERVAL_KEY = "headoffice.supply-push.interval-seconds";
	/** Head office only: it keeps its own stock and makes purchases (true, the default) or not (false). */
	static final String HEADOFFICE_STOCK_KEY = "headoffice.stock.enabled";
	/**
	 * Head office only, invoices from the ERP: where the supply documents of the stores come from, HEAD_OFFICE (its own
	 * BLs and invoices, the default) or ERP (the ERP's invoices, read by a connector with ErpAbility.SUPPLY_INVOICES);
	 * 3.1.1: NONE, the head office supplies no store.
	 */
	static final String SUPPLY_SOURCE_KEY = "headoffice.supply.source";
	/**
	 * Head office only, 3.1.1 (store orders): how the stores' orders reach the ERP, MANUAL (typed) or ERP (the job
	 * POST_STORE_ORDERS, a connector with ErpAbility.STORE_ORDERS); absent, the head office takes no order.
	 */
	public static final String STORE_ORDERS_POST_KEY = "headoffice.storeorders.post";
	/**
	 * RFID step 2: a store that reads RFID tags (true) or not (false, the default, stated in the store type file). Never
	 * true on a head office.
	 */
	static final String RFID_KEY = "rfid.enabled";
	/**
	 * 3.3.0: a store that registers warranties, the Warranties page and the /warranty API (true) or not (false, the
	 * default, stated in the store type file). Never true on a head office.
	 */
	static final String WARRANTY_KEY = "warranty.enabled";
	/**
	 * 3.3.0: a store that orders from its head office, "Commandes centrale" (true) or not (false, the default, stated in
	 * the store type file). True only on a store whose goods come from its head office (isSupplyFromHeadOffice). The head
	 * office's own key is headoffice.storeorders.post.
	 */
	public static final String STORE_ORDERS_ENABLED_KEY = "storeorders.enabled";
	/**
	 * 3.4.0: a store that writes its event log, "Journal des événements" (true) or not (false, the default, stated in the
	 * store type file). Version 1 of the module: never true on a head office (docs/modules/event-log.md).
	 */
	public static final String EVENT_LOG_KEY = "eventlog.enabled";
	/**
	 * 3.6.0: the till's "Clients" button, the cashier picks the ticket's customer (true) or not (false, the default,
	 * stated in the store type file: every sale is the default customer's, PASSENGER_CUSTOMER). Never true on a head
	 * office (docs/modules/customers.md).
	 */
	public static final String POS_CUSTOMER_SELECTION_KEY = "pos.customer-selection.enabled";
	/**
	 * 3.6.0: a store that receives the ERP's transfers, "Réception transfert" (true) or not (false, the default, stated
	 * in the store type file). True only on a store whose supply is the ERP's (ownership.supply=ERP) with a connector that
	 * receives transfers (ErpAbility.TRANSFER_RECEPTION). docs/modules/transfer-reception.md.
	 */
	public static final String TRANSFER_RECEPTION_KEY = "transferreception.enabled";
	/**
	 * 3.6.0: a store that shows an item's stock in every location of the ERP, read live (true), or not (false, the
	 * default, stated in the store type file). True only on a store whose connector reads it (ErpAbility.LOCATION_STOCK).
	 * docs/modules/location-stock.md.
	 */
	public static final String LOCATION_STOCK_KEY = "locationstock.enabled";
	/** 3.3.0: the communication module is on (true) or off (false, absent or blank: the default). */
	public static final String COMMUNICATION_KEY = "communication.enabled";
	/** 3.6.0: the conventions module is on (true) or off (false, absent or blank: the default). */
	public static final String CONVENTION_KEY = "convention.enabled";
	/** 3.12.0: the management of the discounts per item, a head office only (true), or off (false, absent or blank). */
	public static final String ITEM_DISCOUNT_KEY = "itemdiscount.enabled";
	/** 3.12.0: a head office that manages the payment methods of its stores (true; 3.14.0: also absent or blank), or not (false). */
	public static final String PAYMENT_METHOD_KEY = "paymentmethod.enabled";
	/** 3.12.0: a head office that sends settings to its stores (true; 3.14.0: also absent or blank), or not (false). */
	public static final String STORE_SETTINGS_KEY = "storesettings.enabled";
	/** 3.13.0: a head office that sends company information to its stores (true), or not (false, absent or blank). */
	public static final String COMPANY_INFO_KEY = "companyinfo.enabled";
	/** 3.14.0: a head office that sees and changes the ERP jobs of its stores (true), or not (false, absent or blank). */
	public static final String STORE_JOBS_KEY = "storejobs.enabled";
	/** 3.12.0: the new promotion offers may be created and changed here (true; 3.14.0: also absent or blank), or not (false). */
	public static final String PROMOTION_NEW_OFFERS_KEY = "promotion.new-offers.enabled";
	/**
	 * 3.7.0: the sellers module ("conseillers de vente") is on (true) or off (false, absent or blank); 3.12.0, on a head office: it
	 * manages the sellers of its stores (3.14.0: also absent or blank there).
	 */
	public static final String SELLER_KEY = "seller.enabled";
	/** 3.13.0: a head office that manages the users and the roles of its stores (true), or not (false, absent or blank). */
	public static final String USER_KEY = "user.enabled";

	/**
	 * Domains a store receives as copies down from its head office today (step 3: promotions; step 4: loyalty; step 6:
	 * catalogue; step 7A: supply, the BLs; 3.12.0: the payment methods, the sellers; 3.13.0: the users). An explicit owner HEAD_OFFICE for one of
	 * them needs headoffice.url.
	 */
	static final Set<DataDomain> COPIES_DOWN_DOMAINS = Collections.unmodifiableSet(
			EnumSet.of(DataDomain.CATALOGUE, DataDomain.PAYMENT_METHODS, DataDomain.PROMOTIONS, DataDomain.LOYALTY,
					DataDomain.SUPPLY, DataDomain.SELLERS, DataDomain.USERS));

	/** Largest batch a store may send in one request. */
	public static final int SALES_PUSH_MAX_BATCH_SIZE = 1000;

	// Mode flags, read like ApplicationModeService (@Value with a false default)
	/** Removed at task 9.3: refused at startup (checkNoStandaloneProperty). */
	static final String STANDALONE_KEY = "application.standalone";

	/**
	 * The installation types of configuration step C1 (src/main/resources/application-&lt;type&gt;.properties): the active
	 * profile is exactly one of them, store by default.
	 */
	public static final java.util.List<String> TYPES = java.util.Collections
			.unmodifiableList(java.util.Arrays.asList("store", "headoffice"));

	private final NodeType nodeType;
	private final Map<DataDomain, DataOwner> owners;
	private final Set<SalesUpstream> salesUpstreams;

	private NodeOwnership(NodeType nodeType, Map<DataDomain, DataOwner> owners, Set<SalesUpstream> salesUpstreams) {
		this.nodeType = nodeType;
		this.owners = Collections.unmodifiableMap(owners);
		this.salesUpstreams = Collections.unmodifiableSet(salesUpstreams);
	}

	/**
	 * node.type, trimmed and case-insensitive; STORE when absent. Throws on an unknown value. Also used by
	 * {@link Installation#HEAD_OFFICE}, so the head office beans and the startup read the key the same way.
	 */
	public static NodeType nodeTypeOf(PropertyResolver env) {
		return env.containsProperty(NODE_TYPE_KEY)
				? parse(NodeType.class, NODE_TYPE_KEY, env.getProperty(NODE_TYPE_KEY))
				: NodeType.STORE;
	}

	/**
	 * True when headoffice.url is present and not blank: this store calls a head office (task 1.4). Also used by
	 * {@link Installation#LINKED_TO_HEAD_OFFICE}, so the head office link beans and the startup read the key the same way.
	 */
	public static boolean isHeadOfficeLinkSet(PropertyResolver env) {
		String url = env.getProperty(HEADOFFICE_URL_KEY);
		return url != null && !url.trim().isEmpty();
	}

	/**
	 * True when this store pushes copies of its tickets, returns and session closings to the head office (task 2.1,
	 * decision 4): headoffice.url is set and the sales upstreams (sales.upstream, or derived from the mode flags) include
	 * HEAD_OFFICE. The mode flags are read from the environment like {@link ApplicationModeService}. Also used by
	 * {@link Installation#SALES_TO_HEAD_OFFICE}. Throws like the startup on an invalid configuration.
	 */
	public static boolean isHeadOfficeSalesPushSet(PropertyResolver env) {
		if (!isHeadOfficeLinkSet(env)) {
			return false;
		}
		return resolve(env).getSalesUpstreams().contains(SalesUpstream.HEAD_OFFICE);
	}

	/**
	 * True when this store pulls copies down from its head office (step 3): headoffice.url is set and at least one domain
	 * is owned by the head office. Also used by {@link Installation#COPIES_FROM_HEAD_OFFICE}. Throws like the startup on an invalid
	 * configuration.
	 */
	public static boolean isHeadOfficePullSet(PropertyResolver env) {
		if (!isHeadOfficeLinkSet(env)) {
			return false;
		}
		NodeOwnership ownership = resolve(env);
		for (DataDomain domain : DataDomain.ownershipDomains()) {
			if (ownership.ownerOf(domain) == DataOwner.HEAD_OFFICE) {
				return true;
			}
		}
		return false;
	}

	/**
	 * True when headoffice.url is set and the domain is owned by the head office (step 3): the domain's copies down
	 * handler exists. Also used by {@link Installation} (the domains from the head office).
	 */
	public static boolean isOwnedByHeadOffice(PropertyResolver env, DataDomain domain) {
		return isHeadOfficeLinkSet(env) && resolve(env).ownerOf(domain) == DataOwner.HEAD_OFFICE;
	}

	/**
	 * True on a store whose catalogue is the head office's (step 6): headoffice.url set, ownership.catalogue=HEAD_OFFICE
	 * (only accepted without an ERP: with one the startup stops). Also used by
	 * {@link Installation#CATALOGUE_FROM_HEAD_OFFICE}.
	 */
	public static boolean isCatalogueFromHeadOffice(PropertyResolver env) {
		return isOwnedByHeadOffice(env, DataDomain.CATALOGUE);
	}

	/**
	 * True on a store whose goods come from the head office by BL (step 7A): headoffice.url set, an explicit
	 * ownership.supply=HEAD_OFFICE (only accepted without an ERP and with ownership.catalogue=HEAD_OFFICE: otherwise the
	 * startup stops). Also used by {@link Installation#SUPPLY_FROM_HEAD_OFFICE}.
	 */
	public static boolean isSupplyFromHeadOffice(PropertyResolver env) {
		return env.containsProperty(DataDomain.SUPPLY.getPropertyKey()) && isOwnedByHeadOffice(env, DataDomain.SUPPLY);
	}

	/**
	 * True on a head office with an ERP (task 3.4): node.type=HEAD_OFFICE and an owner ERP (type headoffice with the ERP
	 * owners), except a head office whose catalogue only is the ERP's ({@link #isErpCatalogueOnly()}): that one has no ERP
	 * reference location. Also used by {@link Installation#HEAD_OFFICE_WITH_ERP}.
	 */
	public static boolean isHeadOfficeErpSet(PropertyResolver env) {
		if (nodeTypeOf(env) != NodeType.HEAD_OFFICE) {
			return false;
		}
		NodeOwnership ownership = resolve(env);
		return ownership.hasErp() && !ownership.isErpCatalogueOnly();
	}

	/**
	 * True on a head office that sends its catalogue to its stores and supplies them (step 6): node.type=HEAD_OFFICE and
	 * no owner ERP, or the catalogue only from the ERP ({@link #isErpCatalogueOnly()}). It keeps the catalogue feed, the
	 * price lists, the BLs, the supply prices and invoices and the network stock. The name is kept from step 6. Also used
	 * by {@link Installation#HEAD_OFFICE_WITHOUT_ERP}.
	 */
	public static boolean isHeadOfficeWithoutErpSet(PropertyResolver env) {
		if (nodeTypeOf(env) != NodeType.HEAD_OFFICE) {
			return false;
		}
		NodeOwnership ownership = resolve(env);
		return !ownership.hasErp() || ownership.isErpCatalogueOnly();
	}

	/**
	 * Static form of {@link #isErpCatalogueOnly()} for the conditions: a head office whose catalogue only is the ERP's.
	 * False on a store without resolving it. Throws like the startup on an invalid configuration.
	 */
	public static boolean isErpCatalogueOnlySet(PropertyResolver env) {
		return nodeTypeOf(env) == NodeType.HEAD_OFFICE && resolve(env).isErpCatalogueOnly();
	}

	/**
	 * 3.7.0, ZEN own stores (step Z1): a store whose catalogue, customers and supply are the ERP's (a store on the ERP, as
	 * ParaFendri's and EMTOP's). False on a head office without resolving it. Throws like the startup on an invalid
	 * configuration.
	 */
	public static boolean isErpStoreSet(PropertyResolver env) {
		if (nodeTypeOf(env) != NodeType.STORE) {
			return false;
		}
		NodeOwnership ownership = resolve(env);
		return ownership.ownerOf(DataDomain.CATALOGUE) == DataOwner.ERP
				&& ownership.ownerOf(DataDomain.CUSTOMERS) == DataOwner.ERP
				&& ownership.ownerOf(DataDomain.SUPPLY) == DataOwner.ERP;
	}

	/**
	 * True on a head office with headoffice.stock.enabled=false: it keeps no stock and makes no purchases (its BLs move no
	 * stock). The key is read on a head office only: a store never reads it, whatever its value. Also used by
	 * {@link Installation#HEAD_OFFICE_WITHOUT_STOCK}. Throws like the startup on a value other than true or false.
	 */
	public static boolean isHeadOfficeWithoutStockSet(PropertyResolver env) {
		return nodeTypeOf(env) == NodeType.HEAD_OFFICE && !headOfficeStockEnabled(env);
	}

	/**
	 * RFID step 2: true on a store with rfid.enabled=true, it reads RFID tags (its readers, its POS machines). Also used by
	 * {@link Installation#RFID}. Throws like the startup on a value other than true or false, and on true on a head office.
	 */
	public static boolean isRfidSet(PropertyResolver env) {
		if (!rfidEnabled(env)) {
			return false;
		}
		if (nodeTypeOf(env) == NodeType.HEAD_OFFICE) {
			throw new IllegalStateException("Invalid value '" + env.getProperty(RFID_KEY) + "' for property " + RFID_KEY
					+ ": a head office reads no RFID tags (the readers belong to a store). Remove the line.");
		}
		return true;
	}

	/** rfid.enabled, a module switch ({@link #moduleSwitch}: absent or blank false). */
	private static boolean rfidEnabled(PropertyResolver env) {
		return moduleSwitch(env, RFID_KEY, "true (this store reads RFID tags) or false (no RFID)");
	}

	/**
	 * 3.3.0: true on a store with warranty.enabled=true, the Warranties page and the /warranty API exist. Throws like the
	 * startup on a value other than true or false, and on true on a head office (as rfid.enabled).
	 */
	public static boolean isWarrantySet(PropertyResolver env) {
		if (!warrantyEnabled(env)) {
			return false;
		}
		if (nodeTypeOf(env) == NodeType.HEAD_OFFICE) {
			throw new IllegalStateException("Invalid value '" + env.getProperty(WARRANTY_KEY) + "' for property "
					+ WARRANTY_KEY + ": a head office registers no warranties (they belong to a store). Remove the line.");
		}
		return true;
	}

	/**
	 * warranty.enabled, a module switch ({@link #moduleSwitch}): absent or blank false; any other value than true or false
	 * throws {@link IllegalStateException} naming the key.
	 */
	private static boolean warrantyEnabled(PropertyResolver env) {
		return moduleSwitch(env, WARRANTY_KEY, "true (this store registers warranties) or false (no Warranties page)");
	}

	/**
	 * 3.3.0: true on a store with storeorders.enabled=true, its orders to the head office ("Commandes centrale": the
	 * catalogue of the head office, its orders, the /store-order API). Throws like the startup on a value other than true
	 * or false, and on true anywhere but a store whose goods come from its head office (a head office included). Not
	 * called by {@link #resolve} (isSupplyFromHeadOffice resolves): ApplicationModeService checks it at the start.
	 */
	public static boolean isStoreOrdersEnabledSet(PropertyResolver env) {
		if (!moduleSwitch(env, STORE_ORDERS_ENABLED_KEY,
				"true (this store orders from its head office) or false (no Commandes centrale)")) {
			return false;
		}
		if (nodeTypeOf(env) == NodeType.HEAD_OFFICE) {
			throw new IllegalStateException("Invalid value '" + env.getProperty(STORE_ORDERS_ENABLED_KEY)
					+ "' for property " + STORE_ORDERS_ENABLED_KEY + ": a head office orders nothing from a head office (it"
					+ " takes its stores' orders with " + STORE_ORDERS_POST_KEY + "). Remove the line.");
		}
		if (!isSupplyFromHeadOffice(env)) {
			throw new IllegalStateException("Invalid value '" + env.getProperty(STORE_ORDERS_ENABLED_KEY)
					+ "' for property " + STORE_ORDERS_ENABLED_KEY + ": only a store whose goods come from its head office"
					+ " (headoffice.url and ownership.supply=HEAD_OFFICE) orders from it. Remove the line or set false.");
		}
		return true;
	}

	/**
	 * 3.4.0: true on a store with eventlog.enabled=true, the event log is written. Throws like the startup on a value
	 * other than true or false, and on true on a head office (version 1 of the module: the events stay in the store).
	 */
	public static boolean isEventLogSet(PropertyResolver env) {
		if (!moduleSwitch(env, EVENT_LOG_KEY, "true (this store writes its event log) or false (no event log)")) {
			return false;
		}
		if (nodeTypeOf(env) == NodeType.HEAD_OFFICE) {
			throw new IllegalStateException("Invalid value '" + env.getProperty(EVENT_LOG_KEY) + "' for property "
					+ EVENT_LOG_KEY + ": a head office writes no event log yet (the events stay in each store). Remove the"
					+ " line.");
		}
		return true;
	}

	/**
	 * 3.6.0: true on a store with pos.customer-selection.enabled=true, the cashier picks the ticket's customer (the till's
	 * "Clients" button). False: every sale from the till is the default customer's, another customer is refused. Throws
	 * like the startup on a value other than true or false, and on true on a head office (it has no till).
	 */
	public static boolean isPosCustomerSelectionSet(PropertyResolver env) {
		if (!moduleSwitch(env, POS_CUSTOMER_SELECTION_KEY,
				"true (the cashier picks the ticket's customer) or false (every sale is the default customer's)")) {
			return false;
		}
		if (nodeTypeOf(env) == NodeType.HEAD_OFFICE) {
			throw new IllegalStateException("Invalid value '" + env.getProperty(POS_CUSTOMER_SELECTION_KEY)
					+ "' for property " + POS_CUSTOMER_SELECTION_KEY + ": a head office has no till. Remove the line.");
		}
		return true;
	}

	/**
	 * 3.6.0, Réception transfert: true on a store with transferreception.enabled=true, the transfers of the ERP shipped
	 * to it are counted and received here. Throws like the startup on a value other than true or false; on true on a head
	 * office; on true on a store whose supply is not the ERP's; on true with a connector that does not receive transfers
	 * (ErpAbility.TRANSFER_RECEPTION). Not called by {@link #resolve}: ApplicationModeService checks it at the start.
	 */
	public static boolean isTransferReceptionSet(PropertyResolver env) {
		if (!moduleSwitch(env, TRANSFER_RECEPTION_KEY,
				"true (this store receives the ERP's transfers) or false (no Réception transfert)")) {
			return false;
		}
		if (nodeTypeOf(env) == NodeType.HEAD_OFFICE) {
			throw new IllegalStateException("Invalid value '" + env.getProperty(TRANSFER_RECEPTION_KEY) + "' for property "
					+ TRANSFER_RECEPTION_KEY + ": a head office receives no transfers (they are a store's). Remove the line.");
		}
		if (!resolve(env).isSupplyFromErp()) {
			throw new IllegalStateException("Invalid combination: " + TRANSFER_RECEPTION_KEY + "=true on a store whose"
					+ " supply is not the ERP's: only a store with ownership.supply=ERP receives the ERP's transfers."
					+ " Remove the line or set false.");
		}
		if (!ErpAbilities.has(env, ErpAbility.TRANSFER_RECEPTION)) {
			throw new IllegalStateException("Invalid combination: " + TRANSFER_RECEPTION_KEY + "=true without a connector"
					+ " that receives transfers: "
					+ ErpConnectorEnvironmentPostProcessor.howToChoose(
							ErpAbilities.connectorsWith(ErpAbility.TRANSFER_RECEPTION))
					+ ". Choose it, or remove the line or set false.");
		}
		return true;
	}

	/**
	 * 3.6.0, stock in all locations: true on a store with locationstock.enabled=true, an item's stock in every location
	 * of the ERP is read live (GET /location-stock/{itemId}). Throws like the startup on a value other than true or false;
	 * on true on a head office; on true with no connector, or a connector that does not read it
	 * (ErpAbility.LOCATION_STOCK). Not called by {@link #resolve}: ApplicationModeService checks it at the start.
	 */
	public static boolean isLocationStockSet(PropertyResolver env) {
		if (!moduleSwitch(env, LOCATION_STOCK_KEY,
				"true (an item's stock in every location of the ERP) or false (no stock by location)")) {
			return false;
		}
		if (nodeTypeOf(env) == NodeType.HEAD_OFFICE) {
			throw new IllegalStateException("Invalid value '" + env.getProperty(LOCATION_STOCK_KEY) + "' for property "
					+ LOCATION_STOCK_KEY + ": a head office has no till (the stock by location is a store's). Remove the"
					+ " line.");
		}
		if (!ErpAbilities.has(env, ErpAbility.LOCATION_STOCK)) {
			throw new IllegalStateException("Invalid combination: " + LOCATION_STOCK_KEY + "=true without a connector"
					+ " that reads the stock of every location: "
					+ ErpConnectorEnvironmentPostProcessor.howToChoose(ErpAbilities.connectorsWith(ErpAbility.LOCATION_STOCK))
					+ ". Choose it, or remove the line or set false.");
		}
		return true;
	}

	/**
	 * 3.5.0: a store module switch (rfid.enabled, warranty.enabled, eventlog.enabled, storeorders.enabled; 3.6.0
	 * pos.customer-selection.enabled, transferreception.enabled, locationstock.enabled), trimmed and
	 * case-insensitive:
	 * absent or blank (the line with nothing after the =) false; true; false. Any other value throws
	 * {@link IllegalStateException} naming the key and the two meanings (the startup stops).
	 */
	static boolean moduleSwitch(PropertyResolver env, String key, String meanings) {
		String raw = env.getProperty(key);
		if (raw == null || raw.trim().isEmpty()) {
			return false;
		}
		return strictBoolean(env, key, meanings);
	}

	/**
	 * A key read as true or false, trimmed and case-insensitive: false when absent. Any other value (blank included)
	 * throws {@link IllegalStateException} naming the key and the two meanings.
	 */
	private static boolean strictBoolean(PropertyResolver env, String key, String meanings) {
		if (!env.containsProperty(key)) {
			return false;
		}
		String raw = env.getProperty(key);
		String value = raw == null ? "" : raw.trim();
		if ("true".equalsIgnoreCase(value)) {
			return true;
		}
		if ("false".equalsIgnoreCase(value)) {
			return false;
		}
		throw new IllegalStateException("Invalid value '" + raw + "' for property " + key + ": " + meanings);
	}

	/**
	 * 3.3.0, step 1: communication.enabled, trimmed and case-insensitive. Absent or blank: false (the module does
	 * nothing). Step 8e: any value other than true or false is one WARN naming the key and the module off (it threw before:
 * a messaging line never stops a back end).
	 * Also used by {@link Installation#COMMUNICATION}.
	 */
	public static boolean isCommunicationSet(PropertyResolver env) {
		String raw = env.getProperty(COMMUNICATION_KEY);
		String value = raw == null ? "" : raw.trim();
		if (value.isEmpty() || "false".equalsIgnoreCase(value)) {
			return false;
		}
		if ("true".equalsIgnoreCase(value)) {
			return true;
		}
		// Step 8e: a messaging line never stops a back end: another value is the module off, one WARN line
		if (COMMUNICATION_WARNED.add(raw)) {
			org.apache.logging.log4j.LogManager.getLogger(NodeOwnership.class).warn("Communication: {}='{}' is neither true"
					+ " nor false: the communication module is off", COMMUNICATION_KEY, raw);
		}
		return false;
	}

	/** Step 8e: the wrong values of communication.enabled already warned about (read by every bean's condition). */
	private static final Set<String> COMMUNICATION_WARNED = java.util.concurrent.ConcurrentHashMap.newKeySet();

	/**
	 * 3.6.0, conventions step 1 (docs/roadmap/conventions.md): convention.enabled, trimmed and case-insensitive. Absent
	 * or blank: false (the module does nothing). Any value other than true or false is one WARN naming the key and the
	 * module off: never a startup stop. A store and a head office alike. Also used by {@link Installation#CONVENTION}.
	 */
	public static boolean isConventionSet(PropertyResolver env) {
		String raw = env.getProperty(CONVENTION_KEY);
		String value = raw == null ? "" : raw.trim();
		if (value.isEmpty() || "false".equalsIgnoreCase(value)) {
			return false;
		}
		if ("true".equalsIgnoreCase(value)) {
			return true;
		}
		if (CONVENTION_WARNED.add(raw)) {
			org.apache.logging.log4j.LogManager.getLogger(NodeOwnership.class).warn("Conventions: {}='{}' is neither true"
					+ " nor false: the conventions module is off", CONVENTION_KEY, raw);
		}
		return false;
	}

	/**
	 * 3.12.0: promotion.new-offers.enabled, a store and a head office alike, trimmed and case-insensitive. 3.14.0: absent or blank:
	 * true; "false" hides them; any other value is one WARN and they are hidden, never a startup stop. The progressive promotion, the linked offers and the amount per piece may be created and changed here (docs/modules/promotion.md, "The
	 * switch of the new offers"). Read by the save and by GET /config only: never by a price, a sale, a return nor a copy received.
	 */
	public static boolean isPromotionNewOffersSet(PropertyResolver env) {
		String raw = env.getProperty(PROMOTION_NEW_OFFERS_KEY);
		String value = raw == null ? "" : raw.trim();
		if ("false".equalsIgnoreCase(value)) {
			return false;
		}
		if (value.isEmpty() || "true".equalsIgnoreCase(value)) {
			return true;
		}
		if (PROMOTION_NEW_OFFERS_WARNED.add(raw)) {
			org.apache.logging.log4j.LogManager.getLogger(NodeOwnership.class).warn("New promotion offers: {}='{}' is neither true"
					+ " nor false: they are hidden", PROMOTION_NEW_OFFERS_KEY, raw);
		}
		return false;
	}

	/** The wrong values of promotion.new-offers.enabled already warned about (one WARN each). */
	private static final Set<String> PROMOTION_NEW_OFFERS_WARNED = java.util.concurrent.ConcurrentHashMap.newKeySet();

	/** The wrong values of convention.enabled already warned about (one WARN each, whatever reads the key). */
	private static final Set<String> CONVENTION_WARNED = java.util.concurrent.ConcurrentHashMap.newKeySet();

	/**
	 * 3.12.0 (ZEN), the management of the discounts per item at the head office (docs/modules/pricing.md, "The switch
	 * itemdiscount.enabled"): trimmed and case-insensitive. Absent or blank: false. Any value other than true or false is one
	 * WARN naming the key and the management off, never a startup stop. A store never reads it: false there. The price does
	 * not look at it. Also used by {@link Installation#ITEM_DISCOUNT}.
	 */
	public static boolean isItemDiscountSet(PropertyResolver env) {
		if (nodeTypeOf(env) != NodeType.HEAD_OFFICE) {
			return false;
		}
		String raw = env.getProperty(ITEM_DISCOUNT_KEY);
		String value = raw == null ? "" : raw.trim();
		if (value.isEmpty() || "false".equalsIgnoreCase(value)) {
			return false;
		}
		if ("true".equalsIgnoreCase(value)) {
			return true;
		}
		if (ITEM_DISCOUNT_WARNED.add(raw)) {
			org.apache.logging.log4j.LogManager.getLogger(NodeOwnership.class).warn("Discounts per item: {}='{}' is neither"
					+ " true nor false: their management is off", ITEM_DISCOUNT_KEY, raw);
		}
		return false;
	}

	/** The wrong values of itemdiscount.enabled already warned about (one WARN each). */
	private static final Set<String> ITEM_DISCOUNT_WARNED = java.util.concurrent.ConcurrentHashMap.newKeySet();

	/**
	 * 3.12.0 (ZEN), the payment methods managed from the head office (docs/modules/payment-methods-head-office.md, "The switch
	 * paymentmethod.enabled"): trimmed and case-insensitive. Absent or blank: true since 3.14.0. Any value other than true or false is one
	 * WARN naming the key and the management off, never a startup stop. A store never reads it: false there. Also used by
	 * {@link Installation#PAYMENT_METHOD} and {@link Installation#PAYMENT_METHOD_PAGES}.
	 */
	public static boolean isPaymentMethodSet(PropertyResolver env) {
		if (nodeTypeOf(env) != NodeType.HEAD_OFFICE) {
			return false;
		}
		String raw = env.getProperty(PAYMENT_METHOD_KEY);
		String value = raw == null ? "" : raw.trim();
		if ("false".equalsIgnoreCase(value)) {
			return false;
		}
		if (value.isEmpty() || "true".equalsIgnoreCase(value)) {
			return true;
		}
		if (PAYMENT_METHOD_WARNED.add(raw)) {
			org.apache.logging.log4j.LogManager.getLogger(NodeOwnership.class).warn("Payment methods: {}='{}' is neither"
					+ " true nor false: they are not managed from this head office", PAYMENT_METHOD_KEY, raw);
		}
		return false;
	}

	/** The wrong values of paymentmethod.enabled already warned about (one WARN each). */
	private static final Set<String> PAYMENT_METHOD_WARNED = java.util.concurrent.ConcurrentHashMap.newKeySet();

	/**
	 * 3.12.0 (ZEN), the settings sent to the stores (docs/modules/store-settings.md): read as {@link #isPaymentMethodSet}. A store
	 * never reads it: false there. Also used by {@link Installation#STORE_SETTINGS}.
	 */
	public static boolean isStoreSettingsSet(PropertyResolver env) {
		if (nodeTypeOf(env) != NodeType.HEAD_OFFICE) {
			return false;
		}
		String raw = env.getProperty(STORE_SETTINGS_KEY);
		String value = raw == null ? "" : raw.trim();
		if ("false".equalsIgnoreCase(value)) {
			return false;
		}
		if (value.isEmpty() || "true".equalsIgnoreCase(value)) {
			return true;
		}
		if (STORE_SETTINGS_WARNED.add(raw)) {
			org.apache.logging.log4j.LogManager.getLogger(NodeOwnership.class).warn("Settings of the stores: {}='{}' is neither"
					+ " true nor false: this head office sends none", STORE_SETTINGS_KEY, raw);
		}
		return false;
	}

	/** The wrong values of storesettings.enabled already warned about (one WARN each). */
	private static final Set<String> STORE_SETTINGS_WARNED = java.util.concurrent.ConcurrentHashMap.newKeySet();

	/**
	 * 3.13.0, the company information sent to the stores (docs/modules/store-company-info.md): read as
	 * {@link #isItemDiscountSet}, off when absent. A store never reads it: false there. Also used by {@link Installation#COMPANY_INFO}.
	 */
	public static boolean isCompanyInfoSet(PropertyResolver env) {
		if (nodeTypeOf(env) != NodeType.HEAD_OFFICE) {
			return false;
		}
		String raw = env.getProperty(COMPANY_INFO_KEY);
		String value = raw == null ? "" : raw.trim();
		if (value.isEmpty() || "false".equalsIgnoreCase(value)) {
			return false;
		}
		if ("true".equalsIgnoreCase(value)) {
			return true;
		}
		if (COMPANY_INFO_WARNED.add(raw)) {
			org.apache.logging.log4j.LogManager.getLogger(NodeOwnership.class).warn("Company information of the stores: {}='{}'"
					+ " is neither true nor false: this head office sends none", COMPANY_INFO_KEY, raw);
		}
		return false;
	}

	/** The wrong values of companyinfo.enabled already warned about (one WARN each). */
	private static final Set<String> COMPANY_INFO_WARNED = java.util.concurrent.ConcurrentHashMap.newKeySet();

	/**
	 * 3.14.0, the ERP jobs of the stores (docs/modules/store-jobs.md): read as {@link #isItemDiscountSet}, off when absent. A store never
	 * reads it: false there. Also used by {@link Installation#STORE_JOBS}.
	 */
	public static boolean isStoreJobsSet(PropertyResolver env) {
		String raw = env.getProperty(STORE_JOBS_KEY);
		String value = raw == null ? "" : raw.trim();
		if (value.isEmpty() || "false".equalsIgnoreCase(value) || nodeTypeOf(env) != NodeType.HEAD_OFFICE) {
			return false;
		}
		if (!"true".equalsIgnoreCase(value)) {
			if (STORE_JOBS_WARNED.add(raw)) {
				org.apache.logging.log4j.LogManager.getLogger(NodeOwnership.class).warn("ERP jobs of the stores: {}='{}' is neither"
						+ " true nor false: this head office does not follow them", STORE_JOBS_KEY, raw);
			}
			return false;
		}
		return true;
	}

	/** The wrong values of storejobs.enabled already warned about (one WARN each). */
	private static final Set<String> STORE_JOBS_WARNED = java.util.concurrent.ConcurrentHashMap.newKeySet();

	/**
	 * 3.7.0, sellers (docs/modules/sellers.md): seller.enabled, trimmed and case-insensitive. Absent or blank: false on a store (the
	 * module does nothing: it would add the sellers to the till). Any value other than true or false is one WARN naming the key and the module off. Never a startup
	 * stop. False on a head office, which never sells: there the key is {@link #isHeadOfficeSellersSet}'s. Also used by
	 * {@link Installation#SELLER}.
	 */
	public static boolean isSellerSet(PropertyResolver env) {
		return isSellerKeyTrue(env) && nodeTypeOf(env) != NodeType.HEAD_OFFICE;
	}

	/**
	 * 3.12.0 (ZEN): a head office that manages the sellers of its stores (docs/modules/sellers.md, "Sellers from the headoffice"):
	 * seller.enabled there; until 3.11.0 the line did nothing on a head office. 3.14.0: absent or blank is true there. False on a store. Also used by
	 * {@link Installation#HEAD_OFFICE_SELLERS}.
	 */
	public static boolean isHeadOfficeSellersSet(PropertyResolver env) {
		return isSellerKeyTrue(env) && nodeTypeOf(env) == NodeType.HEAD_OFFICE;
	}

	/** The line as written; without one (absent or blank): on at a head office only, a store is never given sellers by itself. */
	private static boolean isSellerKeyTrue(PropertyResolver env) {
		String raw = env.getProperty(SELLER_KEY);
		String value = raw == null ? "" : raw.trim();
		if (value.isEmpty()) {
			return nodeTypeOf(env) == NodeType.HEAD_OFFICE;
		}
		if ("false".equalsIgnoreCase(value)) {
			return false;
		}
		if (!"true".equalsIgnoreCase(value)) {
			if (SELLER_WARNED.add(raw)) {
				org.apache.logging.log4j.LogManager.getLogger(NodeOwnership.class).warn("Sellers: {}='{}' is neither true"
						+ " nor false: the sellers module is off", SELLER_KEY, raw);
			}
			return false;
		}
		return true;
	}

	/**
	 * 3.13.0 (docs/modules/store-users.md): a head office that manages the users and the roles of its stores: user.enabled=true. Absent
	 * or blank: false. Another value: off with one WARN, never a stop. False on a store, where the line does nothing
	 * (ownership.users says who decides there). Also used by {@link Installation#HEAD_OFFICE_USERS}.
	 */
	public static boolean isHeadOfficeUsersSet(PropertyResolver env) {
		String raw = env.getProperty(USER_KEY);
		String value = raw == null ? "" : raw.trim();
		if (value.isEmpty() || "false".equalsIgnoreCase(value) || nodeTypeOf(env) != NodeType.HEAD_OFFICE) {
			return false;
		}
		if (!"true".equalsIgnoreCase(value)) {
			if (USER_WARNED.add(raw)) {
				org.apache.logging.log4j.LogManager.getLogger(NodeOwnership.class).warn("Users of the stores: {}='{}' is neither"
						+ " true nor false: the head office does not manage them", USER_KEY, raw);
			}
			return false;
		}
		return true;
	}

	/** The wrong values of user.enabled already warned about (one WARN each). */
	private static final Set<String> USER_WARNED = java.util.concurrent.ConcurrentHashMap.newKeySet();

	/** The wrong values of seller.enabled already warned about (one WARN each), and an owner without the module. */
	private static final Set<String> SELLER_WARNED = java.util.concurrent.ConcurrentHashMap.newKeySet();
	private static final String OWNER_WITHOUT_MODULE = "\u0000owner";

	/** 3.12.0: ownership.sellers=HEAD_OFFICE on a store without seller.enabled=true: LOCAL, nothing to receive; one WARN. */
	private static DataOwner sellersOwner(PropertyResolver env, DataOwner owner) {
		if (owner != DataOwner.HEAD_OFFICE || isSellerSet(env)) {
			return owner;
		}
		if (SELLER_WARNED.add(OWNER_WITHOUT_MODULE)) {
			org.apache.logging.log4j.LogManager.getLogger(NodeOwnership.class).warn("Sellers: {}=HEAD_OFFICE is ignored without"
					+ " {}=true: this store has no sellers", DataDomain.SELLERS.getPropertyKey(), SELLER_KEY);
		}
		return DataOwner.LOCAL;
	}

	/**
	 * 3.3.0, step 3: the module on, where the loyalty is owned: it makes and sends its own messages. Step 6: a store
	 * alone, a store with loyalty LOCAL and a head office (the owner of its stores' loyalty); false on a store whose
	 * loyalty is the head office's (it pushes its events up, {@link #isCommunicationPushedUp}). Also used by
	 * {@link Installation#COMMUNICATION_SENDS_HERE}.
	 */
	public static boolean isCommunicationSentHere(PropertyResolver env) {
		return isCommunicationSet(env) && !isOwnedByHeadOffice(env, DataDomain.LOYALTY);
	}

	/**
	 * 3.3.0, step 6: the module on, on a store whose loyalty is the head office's: its events go up to the head office
	 * (the link job COMMUNICATION_PUSH), which makes and sends the messages. {@link Installation#COMMUNICATION_PUSHED_UP}.
	 */
	public static boolean isCommunicationPushedUp(PropertyResolver env) {
		return isCommunicationSet(env) && nodeTypeOf(env) != NodeType.HEAD_OFFICE
				&& isOwnedByHeadOffice(env, DataDomain.LOYALTY);
	}

	/**
	 * Invoices from the ERP: true on a head office with headoffice.supply.source=ERP (accepted only on a head office whose
	 * catalogue only comes from the ERP, with a connector that reads the ERP's invoices). The key is read on a head office
	 * only: a store never reads it. Also used by {@link Installation#HEAD_OFFICE_OWN_SUPPLY} and
	 * {@link Installation#HEAD_OFFICE_ERP_SUPPLY}.
	 * Throws like the startup on an invalid configuration.
	 */
	public static boolean isSupplyFromErpSourceSet(PropertyResolver env) {
		return nodeTypeOf(env) == NodeType.HEAD_OFFICE && "ERP".equals(supplySource(env));
	}

	/**
	 * 3.1.1: true on a head office with headoffice.supply.source=NONE: it supplies no store (accepted only with
	 * headoffice.stock.enabled=false and without headoffice.storeorders.post). A store never reads the key. Also used by
	 * {@link Installation#HEAD_OFFICE_OWN_SUPPLY} and {@link Installation#HEAD_OFFICE_SUPPLIES_STORES}. Throws like the
	 * startup on an invalid value.
	 */
	public static boolean isSupplyNoneSet(PropertyResolver env) {
		return nodeTypeOf(env) == NodeType.HEAD_OFFICE && "NONE".equals(supplySource(env));
	}

	/**
	 * headoffice.supply.source, trimmed, upper case: HEAD_OFFICE when absent, ERP or NONE. Any other value (blank
	 * included) throws {@link IllegalStateException} naming the key. Called on a head office only.
	 */
	private static String supplySource(PropertyResolver env) {
		if (!env.containsProperty(SUPPLY_SOURCE_KEY)) {
			return "HEAD_OFFICE";
		}
		String raw = env.getProperty(SUPPLY_SOURCE_KEY);
		String value = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
		if ("HEAD_OFFICE".equals(value) || "ERP".equals(value) || "NONE".equals(value)) {
			return value;
		}
		throw new IllegalStateException("Invalid value '" + raw + "' for property " + SUPPLY_SOURCE_KEY
				+ ": HEAD_OFFICE (the head office makes the BLs and invoices of its stores), ERP (the stores' invoices are"
				+ " read from the ERP) or NONE (the head office supplies no store)");
	}

	/**
	 * 3.1.1 (store orders): true on a head office that takes its stores' orders, headoffice.storeorders.post MANUAL or
	 * ERP; absent, the head office takes none (no bean, /ho/orders answers 404). A store never reads the key. Throws like
	 * the startup on an invalid value.
	 */
	public static boolean isStoreOrdersSet(PropertyResolver env) {
		return nodeTypeOf(env) == NodeType.HEAD_OFFICE && storeOrdersPost(env) != null;
	}

	/** 3.1.1: true on a head office with headoffice.storeorders.post=ERP (the job POST_STORE_ORDERS posts them). */
	public static boolean isStoreOrdersByErpSet(PropertyResolver env) {
		return nodeTypeOf(env) == NodeType.HEAD_OFFICE && "ERP".equals(storeOrdersPost(env));
	}

	/**
	 * headoffice.storeorders.post, trimmed, upper case: MANUAL or ERP; null when absent. Any other value (blank included)
	 * throws {@link IllegalStateException} naming the key. Called on a head office only.
	 */
	private static String storeOrdersPost(PropertyResolver env) {
		if (!env.containsProperty(STORE_ORDERS_POST_KEY)) {
			return null;
		}
		String raw = env.getProperty(STORE_ORDERS_POST_KEY);
		String value = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
		if ("MANUAL".equals(value) || "ERP".equals(value)) {
			return value;
		}
		throw new IllegalStateException("Invalid value '" + raw + "' for property " + STORE_ORDERS_POST_KEY
				+ ": MANUAL (the head office types the ERP's order number of each store order) or ERP (a job posts them"
				+ " into the ERP); remove the line for a head office that takes no store order");
	}

	/** 3.1.1: headoffice.storeorders.post=ERP needs a connector that posts the stores' orders (ErpAbility.STORE_ORDERS). */
	private static void checkStoreOrdersPost(PropertyResolver env) {
		if ("ERP".equals(storeOrdersPost(env)) && !ErpAbilities.has(env, ErpAbility.STORE_ORDERS)) {
			throw new IllegalStateException("Invalid combination: " + STORE_ORDERS_POST_KEY + "=ERP without a connector"
					+ " that posts the stores' orders: "
					+ ErpConnectorEnvironmentPostProcessor.howToChoose(ErpAbilities.connectorsWith(ErpAbility.STORE_ORDERS))
					+ ". Choose it, or set " + STORE_ORDERS_POST_KEY + " to MANUAL.");
		}
	}

	/**
	 * Invoices from the ERP: headoffice.supply.source=ERP needs a head office whose catalogue only comes from the ERP and
	 * a connector that reads the invoices (ErpAbility.SUPPLY_INVOICES).
	 */
	private static void checkSupplySource(PropertyResolver env, Map<DataDomain, DataOwner> owners) {
		String source = supplySource(env);
		if ("NONE".equals(source)) {
			checkSupplyNone(env);
			return;
		}
		if (!"ERP".equals(source)) {
			return;
		}
		if (!isCatalogueOnly(owners)) {
			throw new IllegalStateException("Invalid combination: " + SUPPLY_SOURCE_KEY + "=ERP on a head office whose"
					+ " catalogue does not come from the ERP alone. The invoices are read from the ERP only on a head office"
					+ " with ownership.catalogue=ERP and ownership.customers and ownership.supply not ERP; set "
					+ SUPPLY_SOURCE_KEY + " to HEAD_OFFICE, or remove it.");
		}
		if (!ErpAbilities.has(env, ErpAbility.SUPPLY_INVOICES)) {
			throw new IllegalStateException("Invalid combination: " + SUPPLY_SOURCE_KEY + "=ERP without a connector that"
					+ " reads the ERP's invoices: "
					+ ErpConnectorEnvironmentPostProcessor.howToChoose(ErpAbilities.connectorsWith(ErpAbility.SUPPLY_INVOICES))
					+ ". Choose it, or set " + SUPPLY_SOURCE_KEY + " to HEAD_OFFICE.");
		}
	}

	/**
	 * 3.1.1: headoffice.supply.source=NONE needs a head office that keeps no stock (headoffice.stock.enabled=false) and
	 * takes no store order (headoffice.storeorders.post absent): both belong to a head office that supplies its stores.
	 */
	private static void checkSupplyNone(PropertyResolver env) {
		if (headOfficeStockEnabled(env)) {
			throw new IllegalStateException("Invalid combination: " + SUPPLY_SOURCE_KEY + "=NONE with "
					+ HEADOFFICE_STOCK_KEY + "=true (or absent). A head office that supplies no store keeps no stock and"
					+ " makes no purchases; set " + HEADOFFICE_STOCK_KEY + " to false, or set " + SUPPLY_SOURCE_KEY
					+ " to HEAD_OFFICE.");
		}
		String storeOrders = storeOrdersPost(env);
		if (storeOrders != null) {
			throw new IllegalStateException("Invalid combination: " + SUPPLY_SOURCE_KEY + "=NONE with "
					+ STORE_ORDERS_POST_KEY + "=" + storeOrders + ". A head office that supplies no store takes no store"
					+ " order; remove " + STORE_ORDERS_POST_KEY + ", or set " + SUPPLY_SOURCE_KEY + " to HEAD_OFFICE.");
		}
	}

	/**
	 * headoffice.stock.enabled, trimmed and case-insensitive: true when absent. Any value other than true or false (blank
	 * included) throws {@link IllegalStateException} naming the key. Called on a head office only.
	 */
	private static boolean headOfficeStockEnabled(PropertyResolver env) {
		if (!env.containsProperty(HEADOFFICE_STOCK_KEY)) {
			return true;
		}
		String raw = env.getProperty(HEADOFFICE_STOCK_KEY);
		String value = raw == null ? "" : raw.trim();
		if ("true".equalsIgnoreCase(value)) {
			return true;
		}
		if ("false".equalsIgnoreCase(value)) {
			return false;
		}
		throw new IllegalStateException("Invalid value '" + raw + "' for property " + HEADOFFICE_STOCK_KEY
				+ ": true (the head office keeps its own stock and makes purchases) or false (no stock, no purchases)");
	}

	/**
	 * headoffice.sales-push.from-date (task 2.1): a date as yyyy-MM-dd, trimmed; null when absent or blank (the whole
	 * history is sent). Throws {@link IllegalStateException} naming the key on any other value.
	 */
	public static LocalDate parseSalesPushFromDate(String raw) {
		if (raw == null || raw.trim().isEmpty()) {
			return null;
		}
		try {
			return LocalDate.parse(raw.trim());
		} catch (DateTimeParseException e) {
			throw new IllegalStateException("Invalid value '" + raw + "' for property " + SALES_PUSH_FROM_DATE_KEY
					+ ": a date as yyyy-MM-dd, e.g. 2026-01-01");
		}
	}

	/**
	 * The installation of this environment, as ApplicationModeService resolves it at startup (and every head office
	 * condition). Throws {@link IllegalStateException} naming the key when the configuration cannot start (see the class
	 * comment).
	 */
	public static NodeOwnership resolve(PropertyResolver env) {
		checkNoStandaloneProperty(env);
		NodeType nodeType = nodeTypeOf(env);
		boolean headOffice = nodeType == NodeType.HEAD_OFFICE;
		checkHeadOfficeLink(env, headOffice);
		isRfidSet(env);
		isWarrantySet(env);
		isEventLogSet(env);
		isPosCustomerSelectionSet(env); // 3.6.0
		isCommunicationSet(env);
		isConventionSet(env); // 3.6.0: a wrong value warns here, at the start, never stops it
		isSellerSet(env); // 3.7.0: the same
		isHeadOfficeUsersSet(env); // 3.13.0: the same
		isItemDiscountSet(env); // 3.12.0: a wrong value warns here
		isPaymentMethodSet(env); // 3.12.0: the same
		isStoreSettingsSet(env); // 3.12.0: the same
		isCompanyInfoSet(env); // 3.13.0: the same
		isStoreJobsSet(env); // 3.14.0: the same
		isPromotionNewOffersSet(env); // 3.12.0: the same
		if (headOffice) {
			checkWholeSeconds(env, OFFLINE_AFTER_KEY);
			headOfficeStockEnabled(env);
		}

		// Absent keys: everything LOCAL, sales nowhere (the type file states them all)
		Map<DataDomain, DataOwner> derivedOwners = owners(DataOwner.LOCAL, DataOwner.LOCAL, DataOwner.LOCAL,
				DataOwner.LOCAL, DataOwner.LOCAL);
		Set<SalesUpstream> derivedUpstreams = EnumSet.noneOf(SalesUpstream.class);

		Map<DataDomain, DataOwner> owners = new EnumMap<>(DataDomain.class);
		for (DataDomain domain : DataDomain.ownershipDomains()) {
			String key = domain.getPropertyKey();
			if (env.containsProperty(key) && !isBlankLocal(domain, env.getProperty(key))) {
				String raw = env.getProperty(key);
				DataOwner owner = parse(DataOwner.class, key, raw);
				if (!domain.allows(owner)) {
					throw invalid(key, raw, domain.getAllowedOwners());
				}
				if (headOffice && owner == DataOwner.HEAD_OFFICE) {
					throw new IllegalStateException("Invalid value '" + raw + "' for property " + key + ": on a head office ("
							+ NODE_TYPE_KEY + "=HEAD_OFFICE) the owner cannot be HEAD_OFFICE");
				}
				if (!headOffice && owner == DataOwner.HEAD_OFFICE && COPIES_DOWN_DOMAINS.contains(domain)
						&& !isHeadOfficeLinkSet(env)) {
					throw new IllegalStateException("Missing value for property " + HEADOFFICE_URL_KEY + ": required when "
							+ key + " is HEAD_OFFICE ('" + raw + "'). Set the head office URL and key, or set " + key
							+ " to LOCAL.");
				}
				owners.put(domain, domain == DataDomain.SELLERS ? sellersOwner(env, owner) : owner);
			} else {
				owners.put(domain, derivedOwners.get(domain));
			}
		}

		checkErpOwnsAllOrNothing(owners, headOffice);
		if (headOffice) {
			checkSupplySource(env, owners);
			checkStoreOrdersPost(env);
		}

		String catalogueKey = DataDomain.CATALOGUE.getPropertyKey();
		String supplyKey = DataDomain.SUPPLY.getPropertyKey();
		if (!headOffice && env.containsProperty(supplyKey) && owners.get(DataDomain.SUPPLY) == DataOwner.HEAD_OFFICE) {
			if (owners.get(DataDomain.CATALOGUE) != DataOwner.HEAD_OFFICE) {
				throw new IllegalStateException("Invalid combination: " + supplyKey + "=HEAD_OFFICE without "
						+ catalogueKey + "=HEAD_OFFICE. A BL names head office items by their code: the store's items must"
						+ " come from the head office; set " + catalogueKey + " to HEAD_OFFICE, or remove " + supplyKey
						+ ".");
			}
		}

		Set<SalesUpstream> upstreams = env.containsProperty(SALES_UPSTREAM_KEY)
				? parseUpstreams(env.getProperty(SALES_UPSTREAM_KEY))
				: derivedUpstreams;
		if (headOffice && !upstreams.isEmpty()) {
			throw new IllegalStateException("Invalid value '" + env.getProperty(SALES_UPSTREAM_KEY) + "' for property "
					+ SALES_UPSTREAM_KEY + ": a head office (" + NODE_TYPE_KEY
					+ "=HEAD_OFFICE) never sells; leave it empty or absent");
		}
		if (env.containsProperty(SALES_UPSTREAM_KEY) && upstreams.contains(SalesUpstream.HEAD_OFFICE)
				&& !isHeadOfficeLinkSet(env)) {
			throw new IllegalStateException("Missing value for property " + HEADOFFICE_URL_KEY + ": required when "
					+ SALES_UPSTREAM_KEY + " includes HEAD_OFFICE ('" + env.getProperty(SALES_UPSTREAM_KEY)
					+ "'). Set the head office URL and key, or remove HEAD_OFFICE from " + SALES_UPSTREAM_KEY + ".");
		}

		return new NodeOwnership(nodeType, owners, upstreams);
	}

	/** 3.12.0: a blank line of the payment methods, the sellers or the users is LOCAL, as an absent one; of another domain it stops the start. */
	private static boolean isBlankLocal(DataDomain domain, String raw) {
		return (domain == DataDomain.PAYMENT_METHODS || domain == DataDomain.SELLERS || domain == DataDomain.USERS)
				&& (raw == null || raw.trim().isEmpty());
	}

	public NodeType getNodeType() {
		return nodeType;
	}

	/** The owner of an ownership domain; LOCAL for TICKET_TEMPLATES (no line: the Stores page's switch decides, 3.5.0). */
	public DataOwner ownerOf(DataDomain domain) {
		return domain != null && !domain.isOwnership() ? DataOwner.LOCAL : owners.get(domain);
	}

	/** Unmodifiable; empty means sales go nowhere. */
	public Set<SalesUpstream> getSalesUpstreams() {
		return salesUpstreams;
	}

	/**
	 * Step 9 questions (task 9.1b), which replaced the old standalone checks one group at a time: the items and
	 * families come from the ERP (they cannot be written here).
	 */
	public boolean isCatalogueFromErp() {
		return ownerOf(DataDomain.CATALOGUE) == DataOwner.ERP;
	}

	/** Step 9 question: the customers come from the ERP (they are not created here, POS tickets are not invoiced here). */
	public boolean isCustomersFromErp() {
		return ownerOf(DataDomain.CUSTOMERS) == DataOwner.ERP;
	}

	/** Step 9 question: the stock, purchases, vendors and locations are the ERP's (no stock kept here). */
	public boolean isSupplyFromErp() {
		return ownerOf(DataDomain.SUPPLY) == DataOwner.ERP;
	}

	/**
	 * Step 9 question: this installation works with an ERP (some domain is owned by the ERP). The ERP owns the catalogue,
	 * the customers and the supply together or none of them (checked at startup), so the four questions answer alike for
	 * every configuration that starts ({@code ModeQuestionTruthTableTest}), except on a head office whose catalogue only
	 * is the ERP's ({@link #isErpCatalogueOnly()}): there hasErp and isCatalogueFromErp are true, the two others false.
	 */
	public boolean hasErp() {
		return owners.containsValue(DataOwner.ERP);
	}

	/**
	 * ERP catalogue, step 1: a head office whose catalogue comes from the ERP while its customers and its supply are not
	 * the ERP's (the one partial combination accepted, on a head office only). Always false on a store.
	 */
	public boolean isErpCatalogueOnly() {
		return nodeType == NodeType.HEAD_OFFICE && isCatalogueOnly(owners);
	}

	/** The catalogue is the ERP's, the customers and the supply are not. */
	private static boolean isCatalogueOnly(Map<DataDomain, DataOwner> owners) {
		return owners.get(DataDomain.CATALOGUE) == DataOwner.ERP && owners.get(DataDomain.CUSTOMERS) != DataOwner.ERP
				&& owners.get(DataDomain.SUPPLY) != DataOwner.ERP;
	}

	/**
	 * Task 9.3: application.standalone was removed. A configuration that still sets it (an old profile or outside file)
	 * stops the startup: the type file and the ownership.* keys state who owns what (configuration step C1).
	 */
	private static void checkNoStandaloneProperty(PropertyResolver env) {
		if (env.containsProperty(STANDALONE_KEY)) {
			throw new IllegalStateException("The property " + STANDALONE_KEY + " was removed (head office plan, step 9, task"
					+ " 9.3): the installation type (the application, " + String.join(" or ", TYPES) + ") and the"
					+ " ownership.* keys say who owns what (docs/deployment-modes.md); remove " + STANDALONE_KEY + ".");
		}
	}

	/**
	 * Steps 9.1a and 9.3: the ERP owns the catalogue, the customers and the supply together, or none of them. ERP
	 * catalogue, step 1: on a head office only, the catalogue alone from the ERP is accepted too; every other partial
	 * combination is refused with the same message, on a head office and on a store.
	 */
	private static void checkErpOwnsAllOrNothing(Map<DataDomain, DataOwner> owners, boolean headOffice) {
		if (headOffice && isCatalogueOnly(owners)) {
			return;
		}
		DataDomain erpDomain = null;
		DataDomain otherDomain = null;
		for (DataDomain domain : DataDomain.ownershipDomains()) {
			if (!domain.allows(DataOwner.ERP)) {
				continue;
			}
			if (owners.get(domain) == DataOwner.ERP) {
				erpDomain = erpDomain == null ? domain : erpDomain;
			} else if (otherDomain == null) {
				otherDomain = domain;
			}
		}
		if (erpDomain != null && otherDomain != null) {
			throw new IllegalStateException("Invalid combination: " + erpDomain.getPropertyKey() + "=ERP with "
					+ otherDomain.getPropertyKey() + "=" + owners.get(otherDomain) + ". The ERP owns the catalogue, the"
					+ " customers and the supply together: set all three to ERP or none of them"
					+ " (docs/deployment-modes.md).");
		}
	}

	/** Checked only when headoffice.url is set; otherwise the other headoffice.* keys are ignored. */
	private static void checkHeadOfficeLink(PropertyResolver env, boolean headOffice) {
		if (!isHeadOfficeLinkSet(env)) {
			return;
		}
		if (headOffice) {
			throw new IllegalStateException("Invalid combination: " + NODE_TYPE_KEY + "=HEAD_OFFICE with "
					+ HEADOFFICE_URL_KEY + " set. A head office does not call a head office; remove " + HEADOFFICE_URL_KEY
					+ ".");
		}
		String key = env.getProperty(HEADOFFICE_API_KEY_KEY);
		if (key == null || key.trim().isEmpty()) {
			throw new IllegalStateException("Missing value for property " + HEADOFFICE_API_KEY_KEY + ": required when "
					+ HEADOFFICE_URL_KEY + " is set. Paste the key shown once on the head office Stores page.");
		}
		checkWholeSeconds(env, HEARTBEAT_INTERVAL_KEY);
		parseSalesPushFromDate(env.getProperty(SALES_PUSH_FROM_DATE_KEY));
		checkWholeSeconds(env, SALES_PUSH_INTERVAL_KEY);
		checkBatchSize(env);
		checkWholeDays(env, LOG_RETENTION_KEY);
		checkWholeSeconds(env, PULL_INTERVAL_KEY);
		checkWholeSeconds(env, LOYALTY_PUSH_INTERVAL_KEY);
		checkWholeSeconds(env, SUPPLY_PUSH_INTERVAL_KEY);
	}

	/** When present, a whole number from 1 to {@value #SALES_PUSH_MAX_BATCH_SIZE}. */
	private static void checkBatchSize(PropertyResolver env) {
		if (!env.containsProperty(SALES_PUSH_BATCH_SIZE_KEY)) {
			return;
		}
		String raw = env.getProperty(SALES_PUSH_BATCH_SIZE_KEY);
		long size;
		try {
			size = Long.parseLong(raw == null ? "" : raw.trim());
		} catch (NumberFormatException e) {
			size = 0;
		}
		if (size < 1 || size > SALES_PUSH_MAX_BATCH_SIZE) {
			throw new IllegalStateException("Invalid value '" + raw + "' for property " + SALES_PUSH_BATCH_SIZE_KEY
					+ ": a whole number from 1 to " + SALES_PUSH_MAX_BATCH_SIZE);
		}
	}

	/** When present, the key must hold a whole number of days, at least 1 (task 2.6). */
	private static void checkWholeDays(PropertyResolver env, String key) {
		if (env.containsProperty(key) && wholeNumber(env.getProperty(key)) < 1) {
			throw new IllegalStateException("Invalid value '" + env.getProperty(key) + "' for property " + key
					+ ": a whole number of days, at least 1");
		}
	}

	/** The trimmed value as a whole number; 0 when it is not one. */
	private static long wholeNumber(String raw) {
		try {
			return Long.parseLong(raw == null ? "" : raw.trim());
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	/** When present, the key must hold a whole number of seconds, at least 1. */
	private static void checkWholeSeconds(PropertyResolver env, String key) {
		if (!env.containsProperty(key)) {
			return;
		}
		String raw = env.getProperty(key);
		long seconds;
		try {
			seconds = Long.parseLong(raw == null ? "" : raw.trim());
		} catch (NumberFormatException e) {
			seconds = 0;
		}
		if (seconds < 1) {
			throw new IllegalStateException(
					"Invalid value '" + raw + "' for property " + key + ": a whole number of seconds, at least 1");
		}
	}

	/** Owners of the domains: catalogue, customers, promotions, loyalty, supply; payment methods, sellers and users LOCAL. */
	private static Map<DataDomain, DataOwner> owners(DataOwner catalogue, DataOwner customers, DataOwner promotions,
			DataOwner loyalty, DataOwner supply) {
		Map<DataDomain, DataOwner> map = new EnumMap<>(DataDomain.class);
		map.put(DataDomain.CATALOGUE, catalogue);
		map.put(DataDomain.CUSTOMERS, customers);
		map.put(DataDomain.PAYMENT_METHODS, DataOwner.LOCAL);
		map.put(DataDomain.PROMOTIONS, promotions);
		map.put(DataDomain.LOYALTY, loyalty);
		map.put(DataDomain.SUPPLY, supply);
		map.put(DataDomain.SELLERS, DataOwner.LOCAL);
		map.put(DataDomain.USERS, DataOwner.LOCAL);
		return map;
	}

	/** Empty or blank value: no upstream. Otherwise a comma list. */
	private static Set<SalesUpstream> parseUpstreams(String raw) {
		Set<SalesUpstream> upstreams = EnumSet.noneOf(SalesUpstream.class);
		if (raw == null || raw.trim().isEmpty()) {
			return upstreams;
		}
		for (String part : raw.split(",")) {
			upstreams.add(parse(SalesUpstream.class, SALES_UPSTREAM_KEY, part));
		}
		return upstreams;
	}

	/** Trimmed, case-insensitive enum name. */
	private static <E extends Enum<E>> E parse(Class<E> type, String key, String raw) {
		String value = raw == null ? "" : raw.trim().toUpperCase();
		for (E constant : type.getEnumConstants()) {
			if (constant.name().equals(value)) {
				return constant;
			}
		}
		throw invalid(key, raw, Arrays.asList(type.getEnumConstants()));
	}

	private static IllegalStateException invalid(String key, String raw, Iterable<?> allowed) {
		return new IllegalStateException(
				"Invalid value '" + raw + "' for property " + key + ": allowed values are " + allowed);
	}
}
