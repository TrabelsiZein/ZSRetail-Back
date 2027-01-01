package com.digithink.zsretail.core.config;

import java.util.Set;

import javax.annotation.PostConstruct;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.erp.enumeration.ErpSyncJobType;
import com.digithink.zsretail.core.model.enumeration.DataOwner;
import com.digithink.zsretail.core.model.enumeration.NodeType;
import com.digithink.zsretail.core.model.enumeration.SalesUpstream;
import com.digithink.zsretail.erp.api.ErpAbilities;
import com.digithink.zsretail.erp.api.ErpAbility;
import com.digithink.zsretail.erp.api.ErpConnectorDescriptor;
import com.digithink.zsretail.erp.api.ErpConnectors;

/**
 * Exposes the installation type, the owner of each data domain and where the sales go (head office design 2.1, 2.2),
 * resolved once at startup from node.type, ownership.* and sales.upstream, which the type file states and the outside
 * file may override ({@link NodeOwnership#resolve(org.springframework.core.env.PropertyResolver)}; task 9.3: the removed
 * application.standalone stops the startup).
 * All mode-dependent behaviour should use this service. Step 9: every check asks one of its questions; the franchise
 * profiles were removed (task 9.4a) and their keys stop the startup (OldLines).
 */
@Service
public class ApplicationModeService {

	@Autowired
	private Environment environment;

	/** Head office model (design 2.1, 2.2), resolved at startup. Not used by the application yet. */
	private NodeOwnership ownership;

	/** headoffice.url is set (task 1.4), resolved at startup like the head office link beans. */
	private boolean headOfficeLinked;

	/** Step 7A: the supply beans exist (NodeOwnership.isSupplyFromHeadOffice), resolved at startup. */
	private boolean supplyFromHeadOffice;

	/** A head office with headoffice.stock.enabled=false (NodeOwnership.isHeadOfficeWithoutStockSet); false on a store. */
	private boolean headOfficeWithoutStock;

	/** A head office with headoffice.supply.source=ERP (NodeOwnership.isSupplyFromErpSourceSet); false on a store. */
	private boolean supplyFromErpSource;

	/** 3.1.1: a head office with headoffice.supply.source=NONE (NodeOwnership.isSupplyNoneSet); false on a store. */
	private boolean supplyNone;

	/** RFID step 2: a store with rfid.enabled=true (NodeOwnership.isRfidSet); false on a head office. */
	private boolean rfidEnabled;

	/** 3.3.0: a store with warranty.enabled=true (NodeOwnership.isWarrantySet); false on a head office. */
	private boolean warrantyEnabled;

	/** 3.3.0: a store with storeorders.enabled=true, its orders to the head office (NodeOwnership.isStoreOrdersEnabledSet). */
	private boolean storeOrdersEnabled;

	/** 3.4.0: a store with eventlog.enabled=true (NodeOwnership.isEventLogSet); false on a head office. */
	private boolean eventLogEnabled;

	/** 3.6.0: a store with pos.customer-selection.enabled=true (NodeOwnership.isPosCustomerSelectionSet). */
	private boolean posCustomerSelectionEnabled;

	/** 3.6.0: a store with transferreception.enabled=true, "Réception transfert" (NodeOwnership.isTransferReceptionSet). */
	private boolean transferReceptionEnabled;
	/** 3.6.0: a store with locationstock.enabled=true, the stock by location (NodeOwnership.isLocationStockSet). */
	private boolean locationStockEnabled;

	/** 3.1.1: a head office with headoffice.storeorders.post=ERP (NodeOwnership.isStoreOrdersByErpSet); false on a store. */
	private boolean storeOrdersByErp;

	/** 3.1.1: a head office with headoffice.storeorders.post set, MANUAL or ERP (NodeOwnership.isStoreOrdersSet). */
	private boolean storeOrders;

	/** 3.3.0: communication.enabled=true (NodeOwnership.isCommunicationSet). */
	private boolean communicationEnabled;

	/**
	 * 3.3.0, communication step 4: the module on, on a store whose loyalty is not the head office's
	 * (NodeOwnership.isCommunicationSentHere): the messages are made and sent here, the Communication page exists.
	 */
	private boolean communicationSentHere;

	/** 3.6.0: convention.enabled=true (NodeOwnership.isConventionSet), a store and a head office alike. */
	private boolean conventionEnabled;

	/** 3.7.0: a store with seller.enabled=true (NodeOwnership.isSellerSet); false on a head office. */
	private boolean sellerEnabled;

	/** 3.12.0: a head office with itemdiscount.enabled=true (NodeOwnership.isItemDiscountSet); false on a store. */
	private boolean itemDiscountEnabled;

	/** 3.12.0: a head office without paymentmethod.enabled=false (NodeOwnership.isPaymentMethodSet); false on a store. */
	private boolean paymentMethodEnabled;

	/** 3.12.0: a head office without storesettings.enabled=false (NodeOwnership.isStoreSettingsSet); false on a store. */
	private boolean storeSettingsEnabled;

	/** 3.13.0: a head office with companyinfo.enabled=true (NodeOwnership.isCompanyInfoSet); false on a store. */
	private boolean storeCompanyInfoEnabled;

	/** 3.14.0: a head office with storejobs.enabled=true (NodeOwnership.isStoreJobsSet); false on a store. */
	private boolean storeJobsEnabled;

	/** 3.12.0: a head office without seller.enabled=false (NodeOwnership.isHeadOfficeSellersSet); false on a store. */
	private boolean headOfficeSellersEnabled;

	/** 3.13.0: a head office with user.enabled=true (NodeOwnership.isHeadOfficeUsersSet); false on a store. */
	private boolean headOfficeUsersEnabled;

	/** 3.12.0: no promotion.new-offers.enabled=false (NodeOwnership.isPromotionNewOffersSet), a store and a head office alike. */
	private boolean promotionNewOffersEnabled;

	/** Fails the startup when node.type, ownership.* or sales.upstream holds an invalid value. */
	@PostConstruct
	void initOwnership() {
		ownership = NodeOwnership.resolve(environment);
		headOfficeLinked = NodeOwnership.isHeadOfficeLinkSet(environment);
		// Same rule as NodeOwnership.isSupplyFromHeadOffice (accepted only without an ERP, with the catalogue too)
		supplyFromHeadOffice = headOfficeLinked && environment.containsProperty(DataDomain.SUPPLY.getPropertyKey())
				&& ownership.ownerOf(DataDomain.SUPPLY) == DataOwner.HEAD_OFFICE;
		// Read on a head office only: a store never reads headoffice.stock.enabled
		headOfficeWithoutStock = NodeOwnership.isHeadOfficeWithoutStockSet(environment);
		// Invoices from the ERP: read on a head office only, like headoffice.stock.enabled
		supplyFromErpSource = NodeOwnership.isSupplyFromErpSourceSet(environment);
		supplyNone = NodeOwnership.isSupplyNoneSet(environment);
		rfidEnabled = NodeOwnership.isRfidSet(environment);
		warrantyEnabled = NodeOwnership.isWarrantySet(environment);
		eventLogEnabled = NodeOwnership.isEventLogSet(environment);
		posCustomerSelectionEnabled = NodeOwnership.isPosCustomerSelectionSet(environment);
		locationStockEnabled = NodeOwnership.isLocationStockSet(environment); // the connector's ability too
		storeOrdersEnabled = NodeOwnership.isStoreOrdersEnabledSet(environment); // after the ownership: it reads the supply
		transferReceptionEnabled = NodeOwnership.isTransferReceptionSet(environment); // the supply and the connector too
		storeOrdersByErp = NodeOwnership.isStoreOrdersByErpSet(environment);
		storeOrders = NodeOwnership.isStoreOrdersSet(environment);
		communicationEnabled = NodeOwnership.isCommunicationSet(environment);
		communicationSentHere = NodeOwnership.isCommunicationSentHere(environment);
		conventionEnabled = NodeOwnership.isConventionSet(environment);
		sellerEnabled = NodeOwnership.isSellerSet(environment);
		itemDiscountEnabled = NodeOwnership.isItemDiscountSet(environment);
		paymentMethodEnabled = NodeOwnership.isPaymentMethodSet(environment);
		storeSettingsEnabled = NodeOwnership.isStoreSettingsSet(environment);
		storeCompanyInfoEnabled = NodeOwnership.isCompanyInfoSet(environment);
		storeJobsEnabled = NodeOwnership.isStoreJobsSet(environment);
		headOfficeSellersEnabled = NodeOwnership.isHeadOfficeSellersSet(environment);
		headOfficeUsersEnabled = NodeOwnership.isHeadOfficeUsersSet(environment);
		promotionNewOffersEnabled = NodeOwnership.isPromotionNewOffersSet(environment);
	}

	/**
	 * 3.1.1 (store orders): how a head office posts its stores' orders, ERP or MANUAL; null when it takes none
	 * (headoffice.storeorders.post absent) and always on a store. GET /config storeOrdersPost.
	 */
	public String getStoreOrdersPost() {
		return storeOrdersByErp ? "ERP" : storeOrders ? "MANUAL" : null;
	}

	/**
	 * 3.1.1 (store orders): true on a head office with headoffice.storeorders.post=ERP, the job POST_STORE_ORDERS posts the
	 * stores' orders into the ERP. Always false on a store.
	 */
	public boolean isStoreOrdersByErp() {
		return storeOrdersByErp;
	}

	/**
	 * 3.1.1: true when the ERP connector in effect posts a ticket whole (ErpAbility.WHOLE_TICKET_EXPORT); its returns and
	 * sessions are not exported yet, so their jobs are seeded disabled (ZZDataInitializer).
	 */
	public boolean isWholeTicketExport() {
		// The descriptor of the connector in effect (an unknown name is refused at startup; core's tests see none)
		ErpConnectorDescriptor connector = ErpConnectors.descriptor(ErpAbilities.connectorInEffect(environment));
		return connector != null && connector.abilities().contains(ErpAbility.WHOLE_TICKET_EXPORT);
	}

	/**
	 * 3.14.0: true when the ERP connector in effect does nothing for this job (ErpSyncJobType.getNeeds): it is neither shown, here and at the
	 * head office, nor run. Without a connector: false.
	 */
	public boolean ignoresErpJob(ErpSyncJobType job) {
		ErpConnectorDescriptor connector = ErpConnectors.descriptor(ErpAbilities.connectorInEffect(environment));
		return job != null && job.getNeeds() != null && connector != null && !connector.abilities().contains(job.getNeeds());
	}

	/**
	 * 3.6.0, stock in all locations: true on a store with locationstock.enabled=true (its connector reads it): the
	 * Stock buttons and GET /location-stock/{itemId} exist.
	 */
	public boolean isLocationStockEnabled() {
		return locationStockEnabled;
	}

	/** RFID step 2: true on a store with rfid.enabled=true, the RFID beans exist (Installation.RFID). */
	public boolean isRfidEnabled() {
		return rfidEnabled;
	}

	/**
	 * 3.3.0: the answer of a store without warranty.enabled=true (the /warranty endpoints; 3.5.0, the warranty ticket's
	 * template too).
	 */
	public static final String WARRANTY_OFF_MESSAGE = "Warranties are off on this store (warranty.enabled=true turns them on).";

	/** 3.3.0: true on a store with warranty.enabled=true, the Warranties page and the /warranty API exist. */
	public boolean isWarrantyEnabled() {
		return warrantyEnabled;
	}

	/**
	 * 3.3.0: true on a store with storeorders.enabled=true (a store whose goods come from its head office): "Commandes
	 * centrale" and the /store-order API exist.
	 */
	public boolean isStoreOrdersEnabled() {
		return storeOrdersEnabled;
	}

	/**
	 * 3.6.0, Réception transfert: true on a store with transferreception.enabled=true (its supply the ERP's, its
	 * connector receiving transfers): the pages and the /transfer-receptions API exist.
	 */
	public boolean isTransferReceptionEnabled() {
		return transferReceptionEnabled;
	}

	/** 3.4.0: true on a store with eventlog.enabled=true, the event log is written (EventLog). */
	public boolean isEventLogEnabled() {
		return eventLogEnabled;
	}

	/**
	 * 3.6.0: true on a store with pos.customer-selection.enabled=true, the cashier picks the ticket's customer; false: every
	 * sale from the till is the default customer's (SalesHeaderService refuses another, the pricing ignores it).
	 */
	public boolean isPosCustomerSelectionEnabled() {
		return posCustomerSelectionEnabled;
	}

	/** 3.3.0: communication.enabled=true. */
	public boolean isCommunicationEnabled() {
		return communicationEnabled;
	}

	/** 3.3.0, step 4: the module on, on a store whose loyalty is not the head office's (the Communication page exists). */
	public boolean isCommunicationSentHere() {
		return communicationSentHere;
	}

	/** 3.6.0: convention.enabled=true, the conventions module is on (docs/roadmap/conventions.md). */
	public boolean isConventionEnabled() {
		return conventionEnabled;
	}

	/** 3.7.0: seller.enabled=true on a store, the sellers module is on (docs/modules/sellers.md). */
	public boolean isSellerEnabled() {
		return sellerEnabled;
	}

	/**
	 * 3.12.0: itemdiscount.enabled=true on a head office: the discounts per item are managed here (their screens, their API,
	 * their data on the Items page). Never asked by a price: the discounts there are go on applying.
	 */
	public boolean isItemDiscountEnabled() {
		return itemDiscountEnabled;
	}

	/**
	 * 3.12.0: a head office without paymentmethod.enabled=false: it manages the payment methods of its stores (the page, the API, the
	 * list for the stores). Not {@link #isPaymentMethodsOwnedByHeadOffice()}, a store's own question.
	 */
	public boolean isPaymentMethodEnabled() {
		return paymentMethodEnabled;
	}

	/** 3.12.0: a head office without storesettings.enabled=false: it sends settings to its stores (the page, the API, the copies). */
	public boolean isStoreSettingsEnabled() {
		return storeSettingsEnabled;
	}

	/** 3.13.0: companyinfo.enabled=true on a head office: it sends company information to its stores (page, API, copies). */
	public boolean isStoreCompanyInfoEnabled() {
		return storeCompanyInfoEnabled;
	}

	/** 3.14.0: storejobs.enabled=true on a head office: it sees and changes the ERP jobs of its stores (page, API, copies). */
	public boolean isStoreJobsEnabled() {
		return storeJobsEnabled;
	}

	/** 3.12.0: a head office without seller.enabled=false: it manages the sellers of its stores. A store asks {@link #isSellerEnabled}. */
	public boolean isHeadOfficeSellersEnabled() {
		return headOfficeSellersEnabled;
	}

	/** 3.13.0: user.enabled=true on a head office: it manages the users and the roles of its stores (docs/modules/store-users.md). */
	public boolean isHeadOfficeUsersEnabled() {
		return headOfficeUsersEnabled;
	}

	/**
	 * 3.12.0: true unless promotion.new-offers.enabled=false: the progressive promotion, the linked offers and the amount per piece may be
	 * created and changed here (PromotionNewOffers). Never asked by a price, a sale, a return nor a copy received.
	 */
	public boolean isPromotionNewOffersEnabled() {
		return promotionNewOffersEnabled;
	}

	/**
	 * 3.6.0, part B3: the module on and the conventions changed here, a head office or a store that owns its promotions
	 * (decision 2: they follow the promotions). False on a store whose promotions are the head office's: no page, the
	 * writes answer 409, its ADMIN gets no Conventions right.
	 */
	public boolean isConventionManagedHere() {
		return conventionEnabled && !isPromotionsOwnedByHeadOffice();
	}

	/**
	 * Invoices from the ERP: true on a head office with headoffice.supply.source=ERP (catalogue only from the ERP): the
	 * stores' supply documents are the ERP's invoices; the head office makes no BL, supply price or supply invoice.
	 * Always false on a store.
	 */
	/**
	 * 3.1.1: true on a head office with headoffice.supply.source=NONE: it supplies no store (no BL, supply price, supply
	 * invoice or network stock; a store with ownership.supply=HEAD_OFFICE is refused at its heartbeat). Always false on a
	 * store.
	 */
	public boolean isSupplyNone() {
		return supplyNone;
	}

	public boolean isSupplyFromErpSource() {
		return supplyFromErpSource;
	}

	/**
	 * True on a head office with headoffice.stock.enabled=false: no stock, no purchases, its BLs move no stock. Always
	 * false on a store. It adds to the other gates and never replaces one (docs/modules/head-office.md).
	 */
	public boolean isHeadOfficeWithoutStock() {
		return headOfficeWithoutStock;
	}

	/**
	 * Item variants (ZEN), step 11a: this installation keeps its own stock: the supply is not the ERP's and it is not a
	 * head office with headoffice.stock.enabled=false. The rule the item pages already use (frontend: !supplyFromErp &&
	 * headOfficeKeepsStock); no key of its own.
	 */
	public boolean keepsOwnStock() {
		return !isSupplyFromErp() && !headOfficeWithoutStock;
	}

	/** True on a store that calls a head office (headoffice.url set): the "Head office link" page exists. */
	public boolean isHeadOfficeLinked() {
		return headOfficeLinked;
	}

	/** Installation type: node.type, STORE when absent. */
	public NodeType getNodeType() {
		return ownership.getNodeType();
	}

	/** True on a head office (node.type=HEAD_OFFICE): no cashier session, no cashier login. See docs/modules/head-office.md. */
	public boolean isHeadOffice() {
		return ownership.getNodeType() == NodeType.HEAD_OFFICE;
	}

	/** Owner of a data domain: ownership.&lt;domain&gt;, derived from the mode flags when absent. */
	public DataOwner ownerOf(DataDomain domain) {
		return ownership.ownerOf(domain);
	}

	/**
	 * True on a store whose promotions are owned by its head office (ownership.promotions=HEAD_OFFICE, which needs
	 * headoffice.url): promotions are only consulted there, the pull job writes them (step 3).
	 */
	public boolean isPromotionsOwnedByHeadOffice() {
		return ownership.ownerOf(DataDomain.PROMOTIONS) == DataOwner.HEAD_OFFICE;
	}

	/**
	 * True on a store whose catalogue is its head office's (step 6): headoffice.url set, ownership.catalogue=HEAD_OFFICE
	 * (accepted only without an ERP). Same rule as the catalogue beans ({@link NodeOwnership#isCatalogueFromHeadOffice}).
	 */
	public boolean isCatalogueFromHeadOffice() {
		return headOfficeLinked && ownership.ownerOf(DataDomain.CATALOGUE) == DataOwner.HEAD_OFFICE;
	}

	/**
	 * True on a store whose goods come from its head office by BL (step 7A): headoffice.url set, an explicit
	 * ownership.supply=HEAD_OFFICE (accepted only without an ERP). Same rule as the supply beans ({@link NodeOwnership#isSupplyFromHeadOffice}).
	 */
	public boolean isSupplyFromHeadOffice() {
		return supplyFromHeadOffice;
	}

	/**
	 * True on a store whose loyalty is owned by its head office (ownership.loyalty=HEAD_OFFICE, which needs
	 * headoffice.url): one member register for the network; the program is only consulted there (step 4).
	 */
	public boolean isLoyaltyOwnedByHeadOffice() {
		return ownership.ownerOf(DataDomain.LOYALTY) == DataOwner.HEAD_OFFICE;
	}

	/**
	 * 3.12.0 (ZEN): true on a store whose payment methods are decided by its head office (ownership.payment-methods=
	 * HEAD_OFFICE, which needs headoffice.url): they are only consulted there, the copies down write them.
	 */
	public boolean isPaymentMethodsOwnedByHeadOffice() {
		return ownership.ownerOf(DataDomain.PAYMENT_METHODS) == DataOwner.HEAD_OFFICE;
	}

	/** 3.12.0 (ZEN): true on a store whose sellers are its head office's (ownership.sellers=HEAD_OFFICE): only consulted there. */
	public boolean isSellersOwnedByHeadOffice() {
		return ownership.ownerOf(DataDomain.SELLERS) == DataOwner.HEAD_OFFICE;
	}

	/** 3.13.0: true on a store whose users and roles are its head office's (ownership.users=HEAD_OFFICE): those are read only there. */
	public boolean isUsersOwnedByHeadOffice() {
		return ownership.ownerOf(DataDomain.USERS) == DataOwner.HEAD_OFFICE;
	}

	/** Where sales copies go: sales.upstream, derived from the mode flags when absent. Empty = nowhere. */
	public Set<SalesUpstream> salesUpstreams() {
		return ownership.getSalesUpstreams();
	}

	/** Step 9 (task 9.1b): see {@link NodeOwnership#isCatalogueFromErp()}. Same answer as the old isStandalone() check, negated. */
	public boolean isCatalogueFromErp() {
		return ownership.isCatalogueFromErp();
	}

	/** Step 9 (task 9.1b): see {@link NodeOwnership#isCustomersFromErp()}. Same answer as the old isStandalone() check, negated. */
	public boolean isCustomersFromErp() {
		return ownership.isCustomersFromErp();
	}

	/** Step 9 (task 9.1b): see {@link NodeOwnership#isSupplyFromErp()}. Same answer as the old isStandalone() check, negated. */
	public boolean isSupplyFromErp() {
		return ownership.isSupplyFromErp();
	}

	/** Step 9 (task 9.1b): see {@link NodeOwnership#hasErp()}. Same answer as the old isStandalone() check, negated. */
	public boolean hasErp() {
		return ownership.hasErp();
	}

	/**
	 * ERP catalogue, step 1: a head office whose catalogue only comes from the ERP (customers and supply not the ERP's).
	 * Always false on a store. See {@link NodeOwnership#isErpCatalogueOnly()}.
	 */
	public boolean isErpCatalogueOnly() {
		return ownership.isErpCatalogueOnly();
	}

	/**
	 * 3.1.1: a head office that keeps points de stock: its catalogue only comes from the ERP (isErpCatalogueOnly) and the
	 * connector in effect has ErpAbility.HEAD_OFFICE_STOCK_POINTS, the two conditions of the Stock points API. Always
	 * false on a store.
	 */
	public boolean isHeadOfficeStockPoints() {
		if (!isErpCatalogueOnly()) {
			return false;
		}
		// The descriptor of the connector in effect (an unknown name is refused at startup; core's tests see none)
		ErpConnectorDescriptor connector = ErpConnectors.descriptor(ErpAbilities.connectorInEffect(environment));
		return connector != null && connector.abilities().contains(ErpAbility.HEAD_OFFICE_STOCK_POINTS);
	}
}
