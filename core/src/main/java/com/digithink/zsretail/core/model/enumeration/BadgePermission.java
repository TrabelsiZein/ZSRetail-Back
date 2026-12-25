package com.digithink.zsretail.core.model.enumeration;

/**
 * The eleven till actions that need a right (customer list, return, line and total discount, closing a session with a
 * cash difference; 3.2.0, POS machines step 5: a cash movement; 3.6.0: removing a cart line, emptying the cart; 3.9.1:
 * a return refunded in cash, a return given as a voucher; 3.12.0: a return that leaves the gift of a linked offer with the
 * customer). The constant name is what the database stores
 * (badge_scan_log.functionality, till_grant.action) and what the till sends to POST /badge/scan; {@link #key()} is the
 * role permission key (app_role_permission) that holds the right since step C, served to the frontend by GET /config
 * (tillActions).
 */
public enum BadgePermission {
	CONSULT_CUSTOMER_LIST("till:consult-customer-list", false),
	MAKE_RETURN("till:make-return", true),
	/** 3.9.1 (ZEN): a return refunded in cash, on top of MAKE_RETURN (TillRightsGuard.checkReturnType). */
	CASH_REFUND("till:cash-refund", true),
	/**
	 * 3.9.1 (ZEN): a return given as a voucher, on top of MAKE_RETURN; the voucher kept for the rest of an exchange too. An
	 * exchange that gives nothing back needs MAKE_RETURN only.
	 */
	ISSUE_RETURN_VOUCHER("till:issue-return-voucher", true),
	/**
	 * 3.12.0, the linked offers (docs/modules/promotion.md, "Linked offers"): on a ticket that holds the gift of a linked
	 * offer, the return or the exchange of another line while a gift is not returned, on top of MAKE_RETURN
	 * (TillRightsGuard.checkReturnWithGift). ADMIN and RESPONSIBLE hold it, a cashier does not.
	 */
	RETURN_WITH_GIFT("till:return-with-gift", true),
	APPLY_LINE_DISCOUNT("till:apply-line-discount", true),
	APPLY_TOTAL_DISCOUNT("till:apply-total-discount", true),
	CLOSE_SESSION_WITH_DISCREPANCY("till:close-session-with-discrepancy", true),
	/** 3.2.0, POS machines step 5: cash taken out of or put into the drawer (PRELEVEMENT, DEPENSE, APPORT). */
	CASH_MOVEMENT("till:cash-movement", true),
	/**
	 * 3.6.0 (ZEN): a line leaving the till's cart by the cashier's gesture (its bin, or the minus button at a quantity of
	 * 1 or less). The cart is the browser's: no request does it, so the scan or POST /badge/pass is the pass.
	 */
	REMOVE_LINE("till:remove-line", false),
	/**
	 * 3.6.0 (ZEN): the whole cart emptied by the cashier ("Vider le panier", or a held ticket taken back over a cart that
	 * has lines). Not checked on a request, as REMOVE_LINE. One request does it all the same: a pending ticket cancelled
	 * (POST /sales-header/cancel-pending/{id}), its lines going with it. That request checks the right itself
	 * (TillRightsGuard.checkPendingCancel), with the grant of a scan asked "for a request" (POST /badge/scan forRequest).
	 */
	EMPTY_CART("till:empty-cart", false);

	/**
	 * The five actions of step C (3.1.0): given to every role of a new store and moved once from the users' badge cards
	 * (TillRightsMigration). CASH_MOVEMENT (3.2.0) is not one: ADMIN and RESPONSIBLE hold it, a cashier does not.
	 */
	public static final java.util.Set<BadgePermission> STEP_C = java.util.Collections.unmodifiableSet(
			java.util.EnumSet.of(CONSULT_CUSTOMER_LIST, MAKE_RETURN, APPLY_LINE_DISCOUNT, APPLY_TOTAL_DISCOUNT,
					CLOSE_SESSION_WITH_DISCREPANCY));

	/**
	 * 3.6.0 (ZEN): the two cart rights, given to every role: a new store database (ZZDataInitializer), a database of
	 * before (db/3.6.0/update.sql), ADMIN of every store at each start. A store restricts them on the Roles
	 * page (ADMIN gets them back at its next start).
	 */
	public static final java.util.Set<BadgePermission> CART = java.util.Collections.unmodifiableSet(
			java.util.EnumSet.of(REMOVE_LINE, EMPTY_CART));

	/**
	 * 3.9.1 (ZEN): the two rights of a return's type. Who holds MAKE_RETURN gets them: every role of a new store database
	 * (ZZDataInitializer), the roles of a database of before (db/3.9.1/update.sql, once), a role given MAKE_RETURN by
	 * TillRightsMigration. Never given back at a start: a store restricts them on the Roles page.
	 */
	public static final java.util.Set<BadgePermission> RETURN_TYPES = java.util.Collections.unmodifiableSet(
			java.util.EnumSet.of(CASH_REFUND, ISSUE_RETURN_VOUCHER));

	private final String key;
	private final boolean checkedOnRequest;

	BadgePermission(String key, boolean checkedOnRequest) {
		this.key = key;
		this.checkedOnRequest = checkedOnRequest;
	}

	/** The role permission key of this action, "till:" + the action in kebab case. */
	public String key() {
		return key;
	}

	/**
	 * Step D (3.1.0): the server checks the right on the request that does the action (the sale or pending save of a
	 * discount, the return, the close with a difference): a scan gives a grant for that request, and the pass is logged
	 * there. False for the customer list and the two cart rights (3.6.0), which no single request does: their scan, or
	 * POST /badge/pass, is the pass.
	 */
	public boolean checkedOnRequest() {
		return checkedOnRequest;
	}
}
