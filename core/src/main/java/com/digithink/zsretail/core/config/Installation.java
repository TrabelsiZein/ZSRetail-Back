package com.digithink.zsretail.core.config;

import java.util.function.Predicate;

import org.springframework.core.env.PropertyResolver;

import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.model.enumeration.NodeType;

/**
 * Code cleanup step 4: every yes/no question about the installation that decides whether a part of the application
 * exists, in one place. Each one says in plain words when it is true; its answer comes from NodeOwnership, as the
 * startup resolves the configuration. Used through {@link ConditionalOnInstallation}. The table of the questions and
 * how many classes use each: docs/deployment-modes.md, "Which part exists where".
 */
public enum Installation {

	// ─── Head office ────────────────────────────────────────────

	/** This installation is a head office (node.type=HEAD_OFFICE). */
	HEAD_OFFICE("This installation is a head office.",
			env -> NodeOwnership.nodeTypeOf(env) == NodeType.HEAD_OFFICE),

	/** A head office whose ERP owns the catalogue, the customers and the supply. */
	HEAD_OFFICE_WITH_ERP("A head office whose ERP owns the catalogue, the customers and the supply.",
			NodeOwnership::isHeadOfficeErpSet),

	/** A head office without an ERP, or whose catalogue only comes from the ERP: it owns what it sends its stores. */
	HEAD_OFFICE_WITHOUT_ERP("A head office without an ERP, or whose catalogue only comes from the ERP.",
			NodeOwnership::isHeadOfficeWithoutErpSet),

	/** A head office whose catalogue only comes from the ERP (customers and supply kept at the head office). */
	HEAD_OFFICE_ERP_CATALOGUE_ONLY("A head office whose catalogue only comes from the ERP; it keeps its customers and"
			+ " its supply.", NodeOwnership::isErpCatalogueOnlySet),

	/** A head office that makes the BLs and supply invoices of its stores (headoffice.supply.source HEAD_OFFICE). */
	HEAD_OFFICE_OWN_SUPPLY("A head office without an ERP, or with the catalogue only from the ERP, that makes the BLs"
			+ " and supply invoices of its stores itself.",
			env -> NodeOwnership.isHeadOfficeWithoutErpSet(env) && !NodeOwnership.isSupplyFromErpSourceSet(env)
					&& !NodeOwnership.isSupplyNoneSet(env)),

	/**
	 * 3.1.1: a head office without an ERP, or with the catalogue only from the ERP, that supplies its stores (its own BLs
	 * or the ERP's invoices): headoffice.supply.source is not NONE. The stores' supply confirmations and stock.
	 */
	HEAD_OFFICE_SUPPLIES_STORES("A head office without an ERP, or with the catalogue only from the ERP, that supplies its"
			+ " stores (headoffice.supply.source HEAD_OFFICE or ERP, not NONE).",
			env -> NodeOwnership.isHeadOfficeWithoutErpSet(env) && !NodeOwnership.isSupplyNoneSet(env)),

	/** A head office whose stores' supply documents are the ERP's invoices (headoffice.supply.source=ERP). */
	HEAD_OFFICE_ERP_SUPPLY("A head office with the catalogue only from the ERP whose stores' supply documents are the"
			+ " ERP's invoices.",
			env -> NodeOwnership.isErpCatalogueOnlySet(env) && NodeOwnership.isSupplyFromErpSourceSet(env)),

	/** A head office that keeps no stock and makes no purchases (headoffice.stock.enabled=false). */
	HEAD_OFFICE_WITHOUT_STOCK("A head office that keeps no stock and makes no purchases.",
			NodeOwnership::isHeadOfficeWithoutStockSet),

	/** 3.1.1: a head office that takes its stores' orders (headoffice.storeorders.post MANUAL or ERP). */
	HEAD_OFFICE_STORE_ORDERS("A head office that takes its stores' orders: headoffice.storeorders.post is MANUAL or ERP.",
			NodeOwnership::isStoreOrdersSet),

	/** 3.1.1: a head office whose job posts its stores' orders into the ERP (headoffice.storeorders.post=ERP). */
	HEAD_OFFICE_STORE_ORDERS_ERP("A head office whose job posts its stores' orders into the ERP:"
			+ " headoffice.storeorders.post=ERP.", NodeOwnership::isStoreOrdersByErpSet),

	// ─── Store linked to a head office ──────────────────────────

	/** A store that calls a head office (headoffice.url set). */
	LINKED_TO_HEAD_OFFICE("A store that calls a head office: headoffice.url is set.",
			NodeOwnership::isHeadOfficeLinkSet),

	/** A linked store that copies its sales to the head office (sales.upstream includes HEAD_OFFICE). */
	SALES_TO_HEAD_OFFICE("A linked store that copies its sales to the head office.",
			NodeOwnership::isHeadOfficeSalesPushSet),

	/** A linked store with at least one domain owned by the head office: it pulls the copies down. */
	COPIES_FROM_HEAD_OFFICE("A linked store with at least one domain owned by the head office: it pulls the copies down.",
			NodeOwnership::isHeadOfficePullSet),

	/** A linked store whose catalogue is the head office's (ownership.catalogue=HEAD_OFFICE). */
	CATALOGUE_FROM_HEAD_OFFICE("A linked store whose catalogue and selling prices are the head office's.",
			NodeOwnership::isCatalogueFromHeadOffice),

	/** A linked store whose promotions are the head office's (ownership.promotions=HEAD_OFFICE). */
	PROMOTIONS_FROM_HEAD_OFFICE("A linked store whose promotions are the head office's.",
			env -> NodeOwnership.isOwnedByHeadOffice(env, DataDomain.PROMOTIONS)),

	/** A linked store whose loyalty program and members are the head office's (ownership.loyalty=HEAD_OFFICE). */
	LOYALTY_FROM_HEAD_OFFICE("A linked store whose loyalty program and members are the head office's.",
			env -> NodeOwnership.isOwnedByHeadOffice(env, DataDomain.LOYALTY)),

	/** 3.12.0: a linked store whose payment methods are the head office's (ownership.payment-methods=HEAD_OFFICE). */
	PAYMENT_METHODS_FROM_HEAD_OFFICE("A linked store whose payment methods are the head office's.",
			env -> NodeOwnership.isOwnedByHeadOffice(env, DataDomain.PAYMENT_METHODS)),

	/** 3.12.0: a linked store with the sellers module on whose sellers are the head office's (ownership.sellers=HEAD_OFFICE). */
	SELLERS_FROM_HEAD_OFFICE("A linked store whose sellers are the head office's.",
			env -> NodeOwnership.isOwnedByHeadOffice(env, DataDomain.SELLERS)),

	/** 3.13.0: a linked store whose users and roles are the head office's (ownership.users=HEAD_OFFICE). */
	USERS_FROM_HEAD_OFFICE("A linked store whose users and roles are the head office's.",
			env -> NodeOwnership.isOwnedByHeadOffice(env, DataDomain.USERS)),

	/** A linked store whose goods come from the head office by BL (ownership.supply=HEAD_OFFICE written in its file). */
	SUPPLY_FROM_HEAD_OFFICE("A linked store whose goods come from the head office by BL (ownership.supply=HEAD_OFFICE"
			+ " written in its file).", NodeOwnership::isSupplyFromHeadOffice),

	// ─── Store ──────────────────────────────────────────────────

	/** A store that reads RFID tags (rfid.enabled=true): its readers, its POS machines, the reads (RFID step 2). */
	RFID("A store that reads RFID tags: rfid.enabled=true.", NodeOwnership::isRfidSet),

	/** 3.7.0: a store whose sellers module is on (seller.enabled=true); off when absent, blank, false, wrong or a head office. */
	SELLER("A store whose sellers module is on: seller.enabled=true.", NodeOwnership::isSellerSet),

	// ─── Store and head office ──────────────────────────────────

	/** 3.3.0: the communication module is on (communication.enabled=true); off when absent, blank or false. */
	COMMUNICATION("An installation whose communication module is on: communication.enabled=true.",
			NodeOwnership::isCommunicationSet),

	/**
	 * 3.3.0, step 3: an installation that makes and sends its own messages: the module on, on a store whose loyalty is
	 * not the head office's (a store alone, or loyalty LOCAL). Step 6: also a head office (it sends for its stores).
	 */
	COMMUNICATION_SENDS_HERE("An installation with the communication module on that makes and sends its own messages: a"
			+ " head office, or a store whose loyalty is not the head office's.", NodeOwnership::isCommunicationSentHere),

	/**
	 * 3.3.0, step 6: a store with the communication module on whose loyalty is the head office's: it pushes its events
	 * up (link job COMMUNICATION_PUSH) and makes no message.
	 */
	COMMUNICATION_PUSHED_UP("A store with the communication module on whose loyalty is the head office's: its events go"
			+ " up to the head office.", NodeOwnership::isCommunicationPushedUp),

	/** 3.6.0: the conventions module is on (convention.enabled=true); off when absent, blank, false or wrong. */
	CONVENTION("An installation whose conventions module is on: convention.enabled=true.",
			NodeOwnership::isConventionSet),

	/** 3.12.0: a head office that manages the discounts per item (itemdiscount.enabled=true). */
	ITEM_DISCOUNT("A head office that manages the discounts per item: itemdiscount.enabled=true.",
			NodeOwnership::isItemDiscountSet),

	/** 3.12.0: a head office that manages the payment methods of its stores (paymentmethod.enabled; 3.14.0: on unless "false"). */
	PAYMENT_METHOD("A head office that manages the payment methods of its stores: paymentmethod.enabled, on unless false.",
			NodeOwnership::isPaymentMethodSet),

	/** 3.12.0: a head office that manages the sellers of its stores (seller.enabled there; 3.14.0: on unless "false"). */
	HEAD_OFFICE_SELLERS("A head office that manages the sellers of its stores: seller.enabled, on unless false.",
			NodeOwnership::isHeadOfficeSellersSet),

	/** 3.13.0: a head office that manages the users and the roles of its stores (user.enabled=true). */
	HEAD_OFFICE_USERS("A head office that manages the users and the roles of its stores: user.enabled=true.",
			NodeOwnership::isHeadOfficeUsersSet),

	/** 3.12.0: a head office that sends settings to its stores (storesettings.enabled; 3.14.0: on unless "false"). */
	STORE_SETTINGS("A head office that sends settings to its stores: storesettings.enabled, on unless false.",
			NodeOwnership::isStoreSettingsSet),

	/** 3.13.0: a head office that sends company information to its stores (companyinfo.enabled=true). */
	COMPANY_INFO("A head office that sends company information to its stores: companyinfo.enabled=true.",
			NodeOwnership::isCompanyInfoSet),

	/** 3.14.0: a head office that sees and changes the ERP jobs of its stores (storejobs.enabled=true). */
	STORE_JOBS("A head office that sees and changes the ERP jobs of its stores: storejobs.enabled=true.",
			NodeOwnership::isStoreJobsSet),

	/**
	 * 3.12.0: where the payment methods and their accepted tickets have an API: every store, and a head office that manages them. A
	 * head office with the switch off answers 404, as before 3.12.0.
	 */
	PAYMENT_METHOD_PAGES("A store, or a head office without paymentmethod.enabled=false.",
			env -> !HEAD_OFFICE.isTrue(env) || NodeOwnership.isPaymentMethodSet(env));

	private final String meaning;
	private final Predicate<PropertyResolver> answer;

	Installation(String meaning, Predicate<PropertyResolver> answer) {
		this.meaning = meaning;
		this.answer = answer;
	}

	/** When the question is true, in plain words. */
	public String meaning() {
		return meaning;
	}

	/** The answer for this configuration, as the startup resolves it (NodeOwnership). */
	public boolean isTrue(PropertyResolver env) {
		return answer.test(env);
	}
}
