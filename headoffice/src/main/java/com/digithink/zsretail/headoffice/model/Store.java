package com.digithink.zsretail.headoffice.model;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.EnumType;
import javax.persistence.Enumerated;
import javax.persistence.Table;

import org.hibernate.annotations.Nationalized;

import com.digithink.zsretail.core.model._BaseEntity;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.model.enumeration.DataOwner;
import com.digithink.zsretail.headoffice.enumeration.InvoiceRhythm;
import com.digithink.zsretail.headoffice.enumeration.StoreKind;
import com.digithink.zsretail.headoffice.enumeration.SupplyPriceMode;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * A store known to the head office (head office design 4.6). Head office only: the ho_store table also exists in
 * a store database, where it stays empty. {@code active} comes from {@link _BaseEntity}.
 */
@Entity
@Table(name = "ho_store")
// Task 3.6: computed from the owner columns, sent, never read back (a getter-only Map would otherwise be filled)
@JsonIgnoreProperties(value = { "ownership", "salesUpstreams", "foreignVouchersWithoutSalesPush",
		"promotionExtraIgnored" }, allowGetters = true)
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class Store extends _BaseEntity {

	/** Length of the app_version column (the JPA default); a longer version sent by a store is cut. */
	public static final int APP_VERSION_LENGTH = 255;

	/** Length of erp_customer_no, as ho_erp_invoice.customer_no. */
	public static final int ERP_CUSTOMER_NO_LENGTH = 100;

	/** The store's DEFAULT_LOCATION value: trimmed, uppercase, unique. Cannot be changed after creation. */
	@Column(nullable = false, unique = true, length = 50)
	private String code;

	@Column(nullable = false)
	private String name;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private StoreKind kind = StoreKind.OWN;

	/** Last heartbeat of the store (task 1.4), head office clock; null until the first contact. Never written by the client. */
	@JsonProperty(access = JsonProperty.Access.READ_ONLY)
	private LocalDateTime lastContact;

	/** Application version the store sent at its last heartbeat; null until then. Never written by the client. */
	@JsonProperty(access = JsonProperty.Access.READ_ONLY)
	@Column(length = APP_VERSION_LENGTH)
	private String appVersion;

	/** SHA-256 (hex) of the store's API key; the key itself is never stored. Never serialized, never logged. */
	@JsonIgnore
	@ToString.Exclude
	@Column(nullable = false, length = 64)
	private String apiKeyHash;

	// ─── Loyalty rights of the store (step 4) ─────────────────────────────────
	// Set on the Stores page, sent to the store with each heartbeat answer, enforced by the head office. Null in rows
	// made before step 4: read as false. No default here: a PUT without the field must leave it as it is.

	/** The store may change members (edit, deactivate) through the head office. */
	@Column(name = "can_edit_members")
	private Boolean canEditMembers;

	/** The store may adjust points by hand (refused at the store in step 4 whatever the right). */
	@Column(name = "can_adjust_points")
	private Boolean canAdjustPoints;

	/**
	 * Step 5: the store spends points only with a balance refreshed from the head office in the last 2 minutes
	 * (otherwise spending is refused there; earning and the sale still work). False: the store spends against its own
	 * balance, never blocked.
	 */
	@Column(name = "redeem_requires_online")
	private Boolean redeemRequiresOnline;

	/**
	 * Enrol switch (decided 2026-10-04): the store enrols a member only when the head office answers the phone check of
	 * that enrol (otherwise 503 there). False (default): the store enrols offline and the duplicate is merged later.
	 */
	@Column(name = "enrol_requires_online")
	private Boolean enrolRequiresOnline;

	/**
	 * 3.6.0, conventions step 6, part S1 (decision 11): "online only" for the conventions. On: at the store, a convention
	 * with at least one limit gives its price only with a current answer of the head office on the card (N2); without
	 * one, public prices (limit code HEAD_OFFICE_UNREACHABLE), the sale goes through. Off (default, null read as false):
	 * the store counts with what it has (N2). Sent with each heartbeat answer; the store saves it (hol_link_right).
	 */
	@Column(name = "convention_requires_online")
	private Boolean conventionRequiresOnline;

	/**
	 * 3.7.0, exchange step 2, part 2a: the store takes part in the exchanges between stores ("Participe aux échanges
	 * inter-magasins"). On: it accepts the tickets of the other stores taking part (exchange only) and protects its own
	 * (a ticket of its own exchanged elsewhere is marked here). Off (default, null read as false): its tickets are its
	 * own business, as before. Sent with each heartbeat answer; the store saves it (hol_link_right, FOREIGN_RETURNS).
	 */
	@Column(name = "foreign_returns")
	private Boolean foreignReturns;

	/**
	 * 3.7.0, exchange step 3, part 3a: the store takes part in the vouchers between stores ("Accepte les bons des autres
	 * magasins"). On: its new vouchers are numbered with its store code (part 3b); from parts 3c to 3f it accepts the
	 * vouchers of the other stores taking part, the head office checking and holding each use. Off (default, null read as
	 * false): its vouchers are its own business, as before. Independent of foreignReturns. Sent with each heartbeat
	 * answer; the store saves it (hol_link_right, FOREIGN_VOUCHERS).
	 */
	@Column(name = "foreign_vouchers")
	private Boolean foreignVouchers;

	// ─── Catalogue and selling price settings (step 6) ────────────────────────
	// Same rules as the loyalty switches: null read as false; a PUT without the field leaves it as it is.

	/**
	 * Task 6.4: ho_price_list.id of the store's selling price list; null = the base price. Set at creation or with
	 * PUT /admin/headoffice/stores/{id}/selling-price-list (the generic PUT ignores it). Never sent to the store.
	 */
	@Column(name = "selling_price_list_id")
	private Long sellingPriceListId;

	/**
	 * Stock points, step 1: ho_stock_point.id of the store's point de stock (head office whose catalogue comes from the
	 * ERP); null = none, the store receives the catalogue as before. Not set by any endpoint yet (the generic PUT ignores
	 * it). Never sent to the store.
	 */
	@Column(name = "stock_point_id")
	private Long stockPointId;

	/**
	 * Task 6.5: the store may put its own selling price on a head office item and keeps it across the pulls. Sent with
	 * each heartbeat answer.
	 */
	@Column(name = "may_change_prices")
	private Boolean mayChangePrices;

	/**
	 * Task 6.6: the store may purchase from its own suppliers and create its own items (only on a store whose catalogue
	 * is the head office's). Sent with each heartbeat answer.
	 */
	@Column(name = "can_purchase")
	private Boolean canPurchase;

	/**
	 * 3.5.0, ticket templates step 5: "Le headoffice gère les modèles de tickets": the store takes the head office's ticket
	 * templates (copies down, domain TICKET_TEMPLATES) and cannot change them. Null read as false (the store keeps its
	 * own). Sent with each heartbeat answer.
	 */
	@Column(name = "manages_ticket_templates")
	private Boolean managesTicketTemplates;

	// ─── Invoicing of the deliveries (step 7B) ──────────────────────────────
	// Set on the Stores page; never sent to the store. Same PUT rule: a field absent from the body is kept.

	public static final int BILLING_NAME_LENGTH = 200;
	public static final int BILLING_TAX_NUMBER_LENGTH = 50;
	public static final int BILLING_ADDRESS_LENGTH = 500;

	/** The store's received BLs are invoiced (a store of another company). Null read as false. */
	@Column(name = "deliveries_invoiced")
	private Boolean deliveriesInvoiced;

	/** Billing details, copied onto each invoice when it is created. */
	@Column(name = "billing_legal_name", length = BILLING_NAME_LENGTH)
	private String billingLegalName;

	@Column(name = "billing_tax_number", length = BILLING_TAX_NUMBER_LENGTH)
	private String billingTaxNumber;

	@Column(name = "billing_address", length = BILLING_ADDRESS_LENGTH)
	private String billingAddress;

	/** How the supply price is worked out; null = PRICE_LIST. */
	@Enumerated(EnumType.STRING)
	@Column(name = "supply_price_mode", length = 20)
	private SupplyPriceMode supplyPriceMode;

	/**
	 * ho_price_list.id of a list of kind SUPPLY; null = the base supply price. Set at creation or with PUT
	 * /admin/headoffice/stores/{id}/supply-price-list (the generic PUT ignores it).
	 */
	@Column(name = "supply_price_list_id")
	private Long supplyPriceListId;

	/** PERCENT_OFF mode: the percentage taken off the store's selling price, from 0 to 100. */
	@Column(name = "supply_discount_percent")
	private Double supplyDiscountPercent;

	/** When the received BLs are invoiced; null = PER_BL. */
	@Enumerated(EnumType.STRING)
	@Column(name = "invoice_rhythm", length = 20)
	private InvoiceRhythm invoiceRhythm;

	// ─── What the store owns, reported with each heartbeat (task 3.6) ─────────
	// Written only by POST /ho/heartbeat, in the same update as lastContact; null = unknown (no report yet, or a store
	// of an older version). Exposed in JSON as "ownership" and "salesUpstreams" below, never read from the client.

	/** DataOwner name the store reported for CATALOGUE; null when unknown. */
	@JsonIgnore
	@Column(name = "owner_catalogue", length = 20)
	private String ownerCatalogue;

	@JsonIgnore
	@Column(name = "owner_customers", length = 20)
	private String ownerCustomers;

	@JsonIgnore
	@Column(name = "owner_promotions", length = 20)
	private String ownerPromotions;

	@JsonIgnore
	@Column(name = "owner_loyalty", length = 20)
	private String ownerLoyalty;

	@JsonIgnore
	@Column(name = "owner_supply", length = 20)
	private String ownerSupply;

	/**
	 * Invoices from the ERP: the store's customer in the ERP (the invoices' customer field, e.g. Sell_to_Customer_No);
	 * trimmed, unique at any case (filtered unique index ux_ho_store_erp_customer_no); null when none. The ERP's invoices
	 * of that customer go to this store.
	 */
	@Column(name = "erp_customer_no", length = ERP_CUSTOMER_NO_LENGTH)
	private String erpCustomerNo;

	/** Length of web_address. */
	public static final int WEB_ADDRESS_LENGTH = 255;

	/**
	 * 3.10.0: "Adresse du magasin", the http or https address the head office's users open in their browser to reach this
	 * store (the button "Ouvrir le magasin" of the Stores page); null when none (no button). Typed on the Stores page only:
	 * the head office never calls it, the store neither sends nor receives it.
	 */
	@Column(name = "web_address", length = WEB_ADDRESS_LENGTH)
	private String webAddress;

	/** SalesUpstream names reported, comma-separated in enum order; "" = nowhere; null = unknown. */
	@JsonIgnore
	@Column(name = "sales_upstreams", length = 50)
	private String reportedSalesUpstreams;

	/**
	 * 3.10.0: whether the store's loyalty is switched on, as its last heartbeat that said it; null: never said (older than
	 * 3.10.0). With ownerLoyalty and appVersion: whether it receives the promotions for loyalty members.
	 */
	@JsonIgnore
	@Column(name = "loyalty_enabled")
	private Boolean loyaltyEnabled;

	/** 3.12.0: DataOwner name the store reported for PAYMENT_METHODS; null: unknown, or a store before 3.12.0. */
	@JsonIgnore
	@Column(name = "owner_payment_methods", length = 20)
	private String ownerPaymentMethods;

	/** 3.12.0: the version of the payment methods' list the store reported as applied since its start; null: none. */
	@JsonIgnore
	@Column(name = "payment_methods_version", length = 16)
	private String paymentMethodsVersion;

	/** 3.12.0: the version of the list the store refused last, null: none; and why, JSON {reason, details}. */
	@JsonIgnore
	@Column(name = "payment_methods_refused", length = 16)
	private String paymentMethodsRefused;

	public static final int PAYMENT_METHODS_REFUSAL_LENGTH = 1000;

	@JsonIgnore
	@Nationalized
	@Column(name = "payment_methods_refusal", length = PAYMENT_METHODS_REFUSAL_LENGTH)
	private String paymentMethodsRefusal;

	public static final int PAYMENT_METHOD_CODES_LENGTH = 2000;

	/**
	 * 3.12.0, after the review: the codes of the store's fixed payment methods as its heartbeats told them, and the code each
	 * had before it changed (StorePaymentMethodCodes, JSON); null: never told (a store that decides itself, or an older one).
	 */
	@JsonIgnore
	@Nationalized
	@Column(name = "payment_method_codes", length = PAYMENT_METHOD_CODES_LENGTH)
	private String paymentMethodCodes;

	/** 3.12.0: DataOwner name the store reported for SELLERS; null: unknown, or a store before 3.12.0. */
	@JsonIgnore
	@Column(name = "owner_sellers", length = 20)
	private String ownerSellers;

	/** 3.13.0: DataOwner name the store reported for USERS; null: unknown, or a store before 3.13.0. */
	@JsonIgnore
	@Column(name = "owner_users", length = 20)
	private String ownerUsers;

	/** 3.12.0: the last change of the discounts per item the store said it has, 0: none; null: it never said. */
	@JsonIgnore
	@Column(name = "item_discounts_version")
	private Long itemDiscountsVersion;

	/** 3.12.0: when that number last changed, by the head office's clock. */
	@JsonIgnore
	@Column(name = "item_discounts_received_at")
	private LocalDateTime itemDiscountsReceivedAt;

	/**
	 * Task 3.6: DataDomain name to DataOwner name as the store reported it at its last heartbeat, in DataDomain order
	 * (the shape of GET /config "ownership"); null when the store reported nothing (unknown). A domain whose report
	 * could not be read is null. 3.12.0: PAYMENT_METHODS, SELLERS and (3.13.0) USERS only when they are the head office's.
	 */
	@JsonProperty("ownership")
	public Map<String, String> getOwnership() {
		if (ownerCatalogue == null && ownerCustomers == null && ownerPromotions == null && ownerLoyalty == null
				&& ownerSupply == null) {
			return null;
		}
		Map<String, String> ownership = new LinkedHashMap<>();
		ownership.put(DataDomain.CATALOGUE.name(), ownerCatalogue);
		ownership.put(DataDomain.CUSTOMERS.name(), ownerCustomers);
		ownership.put(DataDomain.PROMOTIONS.name(), ownerPromotions);
		ownership.put(DataDomain.LOYALTY.name(), ownerLoyalty);
		ownership.put(DataDomain.SUPPLY.name(), ownerSupply);
		if (DataOwner.HEAD_OFFICE.name().equals(ownerPaymentMethods)) {
			ownership.put(DataDomain.PAYMENT_METHODS.name(), ownerPaymentMethods);
		}
		if (DataOwner.HEAD_OFFICE.name().equals(ownerSellers)) {
			ownership.put(DataDomain.SELLERS.name(), ownerSellers);
		}
		if (DataOwner.HEAD_OFFICE.name().equals(ownerUsers)) {
			ownership.put(DataDomain.USERS.name(), ownerUsers);
		}
		return ownership;
	}

	/** Task 3.6: the SalesUpstream names reported (empty = nowhere); null when unknown. */
	@JsonProperty("salesUpstreams")
	public List<String> getSalesUpstreams() {
		if (reportedSalesUpstreams == null) {
			return null;
		}
		List<String> upstreams = new ArrayList<>();
		for (String part : reportedSalesUpstreams.split(",")) {
			if (!part.isEmpty()) {
				upstreams.add(part);
			}
		}
		return upstreams;
	}

	/**
	 * 3.7.0, exchange step 3, part 3f: the store reported its sales upstreams and the head office is not among them: it
	 * pushes no copies of its sales here (no confirmation of its voucher holds). False when unknown (no report yet, an
	 * older store).
	 */
	@JsonIgnore
	public boolean isWithoutSalesPush() {
		List<String> upstreams = getSalesUpstreams();
		return upstreams != null && !upstreams.contains("HEAD_OFFICE");
	}

	/** 3.11.0 (ZEN): the first version that knows a promotion's extra percentage ("Remise supplémentaire"). */
	static final int[] PROMOTION_EXTRA_FROM_VERSION = { 3, 11, 0 };

	/** 3.11.0: whether a store reporting this version receives the extra of its promotions; unknown (no heartbeat): no. */
	public static boolean knowsPromotionExtra(String version) {
		return versionAtLeast(version, PROMOTION_EXTRA_FROM_VERSION);
	}

	/**
	 * 3.11.0: its promotions are the head office's and its version is too old for their extra percentage: it receives them
	 * without it (the Stores page's warning, and the promotion's: PromotionTargetsDTO.storesWithoutExtra). False while the
	 * store has reported nothing, as for the promotions of 3.10.0.
	 */
	@JsonProperty("promotionExtraIgnored")
	public boolean isPromotionExtraIgnored() {
		return appVersion != null && DataOwner.HEAD_OFFICE.name().equals(ownerPromotions) && !knowsPromotionExtra(appVersion);
	}

	/**
	 * 3.12.0: the first version that knows the new promotions: progressive, an amount per piece, linked
	 * (HoPromotionService.needs312).
	 */
	static final int[] PROMOTION_KINDS_FROM_VERSION = { 3, 12, 0 };

	/** 3.12.0: whether a store reporting this version receives the promotions of these kinds; unknown (no heartbeat): no. */
	public static boolean knowsPromotionKinds(String version) {
		return versionAtLeast(version, PROMOTION_KINDS_FROM_VERSION);
	}

	/**
	 * 3.12.0: its promotions are the head office's and its version is too old for those kinds: it receives none of them before
	 * its upgrade. False while the store has reported nothing, as for the extra percentage.
	 */
	@JsonIgnore
	public boolean isPromotionKindsIgnored() {
		return appVersion != null && DataOwner.HEAD_OFFICE.name().equals(ownerPromotions) && !knowsPromotionKinds(appVersion);
	}

	/** Whether a version a store reports is this one ({ 3, 6, 0 }) or later, part by part as numbers; unknown: no. */
	public static boolean versionAtLeast(String version, int[] first) {
		if (version == null) {
			return false;
		}
		List<Integer> parts = new ArrayList<>();
		for (String part : version.trim().split("[^0-9]+")) {
			if (!part.isEmpty() && parts.size() < first.length) {
				try {
					parts.add(Integer.parseInt(part));
				} catch (NumberFormatException e) {
					return false;
				}
			}
		}
		if (parts.isEmpty()) {
			return false;
		}
		for (int i = 0; i < first.length; i++) {
			int value = i < parts.size() ? parts.get(i) : 0;
			if (value != first[i]) {
				return value > first[i];
			}
		}
		return true;
	}

	/** 3.7.0, part 3f: the vouchers switch on and no sales push (the Stores page's warning, part 3g). */
	@JsonProperty("foreignVouchersWithoutSalesPush")
	public boolean isForeignVouchersWithoutSalesPush() {
		return Boolean.TRUE.equals(foreignVouchers) && isWithoutSalesPush();
	}
}
