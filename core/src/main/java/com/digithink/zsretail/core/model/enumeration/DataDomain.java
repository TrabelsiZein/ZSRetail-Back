package com.digithink.zsretail.core.model.enumeration;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Kinds of data that have exactly one owner (head office design 2.2), with the property key that
 * sets the owner and the owners allowed for the domain.
 * <p>
 * 3.5.0, ticket templates step 5: {@link #TICKET_TEMPLATES} is a domain of the copies down only: it has no property
 * key (no ownership.&lt;x&gt; line); whether a store takes the head office's templates is a switch of its row on the head
 * office's Stores page ("Le headoffice gère les modèles de tickets"), sent with the heartbeat. The ownership code (reading the
 * lines, the summary, GET /config, the heartbeat's report) loops over {@link #ownershipDomains()} only.
 * <p>
 * 3.6.0, conventions step 6, part D1: {@link #CONVENTIONS} is a domain of the copies down only too: the conventions
 * follow the promotions (ownership.promotions), no line of their own. It comes before PROMOTIONS: a store pulls its
 * domains in this order (CopiesDownPuller), so a convention arrives before the promotions reserved to it. Every column
 * holding a domain stores its name (EnumType.STRING), never its position.
 */
public enum DataDomain {
	CATALOGUE("ownership.catalogue", DataOwner.LOCAL, DataOwner.HEAD_OFFICE, DataOwner.ERP),
	CUSTOMERS("ownership.customers", DataOwner.LOCAL, DataOwner.HEAD_OFFICE, DataOwner.ERP),
	/**
	 * 3.12.0 (ZEN): the payment methods, their accepted tickets and the settings of their cards. Before the conventions: they
	 * name the methods' codes, so a code arrives before the convention that accepts it. A blank line is LOCAL.
	 */
	PAYMENT_METHODS("ownership.payment-methods", DataOwner.LOCAL, DataOwner.HEAD_OFFICE),
	/** 3.6.0, step 6: the conventions and their cards, copied down where the promotions are; no ownership line. */
	CONVENTIONS(null, DataOwner.LOCAL, DataOwner.HEAD_OFFICE),
	PROMOTIONS("ownership.promotions", DataOwner.LOCAL, DataOwner.HEAD_OFFICE),
	LOYALTY("ownership.loyalty", DataOwner.LOCAL, DataOwner.HEAD_OFFICE),
	SUPPLY("ownership.supply", DataOwner.LOCAL, DataOwner.HEAD_OFFICE, DataOwner.ERP),
	/**
	 * 3.12.0 (ZEN): the sellers of the store (docs/modules/sellers.md, "Sellers from the headoffice"). Before the settings of the
	 * stores: the sellers arrive before a seller is made mandatory. A blank line is LOCAL.
	 */
	SELLERS("ownership.sellers", DataOwner.LOCAL, DataOwner.HEAD_OFFICE),
	/** 3.13.0: the users and the roles of the store, together (docs/modules/store-users.md). A blank line is LOCAL. */
	USERS("ownership.users", DataOwner.LOCAL, DataOwner.HEAD_OFFICE),
	/** 3.5.0, step 5: the ticket templates, copied down to the stores whose switch is on; no ownership line. */
	TICKET_TEMPLATES(null, DataOwner.LOCAL, DataOwner.HEAD_OFFICE),
	/**
	 * 3.7.0, exchange step 3, part 3f: the uses of a store's vouchers confirmed in the other stores, copied down to the
	 * issuing store (raising its used and checked amounts); no ownership line. Pulled while the store takes part in the
	 * vouchers between stores, and after its switch is turned off until the head office has nothing waiting for it.
	 */
	VOUCHER_USES(null, DataOwner.LOCAL, DataOwner.HEAD_OFFICE),
	/**
	 * 3.12.0 (ZEN): the settings a head office sends to its stores, copied down to every store once it set one
	 * (storesettings.enabled there); no ownership line: a store may change them again.
	 */
	STORE_SETTINGS(null, DataOwner.LOCAL, DataOwner.HEAD_OFFICE),
	/**
	 * 3.13.0: the company information a head office sends to its stores (companyinfo.enabled there), the same way. Its own domain,
	 * not more settings: a 3.12 store pulls the settings and would refuse, once for all, a code it does not know.
	 */
	COMPANY_INFO(null, DataOwner.LOCAL, DataOwner.HEAD_OFFICE),
	/**
	 * 3.14.0: the changes of a store's ERP jobs made at the head office (storejobs.enabled there), each addressed to its store; no
	 * ownership line: the store may change them again.
	 */
	STORE_JOBS(null, DataOwner.LOCAL, DataOwner.HEAD_OFFICE),
	/**
	 * 3.12.0 (ZEN): the discounts per item, copied down where the promotions are the head office's; no ownership line. Last: an
	 * import of thousands of codes comes after everything else of a cycle.
	 */
	ITEM_DISCOUNTS(null, DataOwner.LOCAL, DataOwner.HEAD_OFFICE);

	/** The domains with an ownership.&lt;x&gt; line, in order. */
	private static final List<DataDomain> OWNERSHIP = Collections.unmodifiableList(
			Arrays.stream(values()).filter(DataDomain::isOwnership).collect(Collectors.toList()));

	private final String propertyKey;
	private final Set<DataOwner> allowedOwners;

	DataDomain(String propertyKey, DataOwner first, DataOwner... rest) {
		this.propertyKey = propertyKey;
		this.allowedOwners = Collections.unmodifiableSet(EnumSet.of(first, rest));
	}

	/** The ownership.&lt;x&gt; key; null for a domain of the copies down only (CONVENTIONS, ITEM_DISCOUNTS...). */
	public String getPropertyKey() {
		return propertyKey;
	}

	/** 3.5.0: whether an ownership.&lt;x&gt; line sets its owner (false: a domain of the copies down only). */
	public boolean isOwnership() {
		return propertyKey != null;
	}

	/** 3.5.0: the domains with an ownership line (not the ones of the copies down only), in order. */
	public static List<DataDomain> ownershipDomains() {
		return OWNERSHIP;
	}

	public Set<DataOwner> getAllowedOwners() {
		return allowedOwners;
	}

	public boolean allows(DataOwner owner) {
		return allowedOwners.contains(owner);
	}
}
