package com.digithink.zsretail.core.security;

/**
 * 3.9.0, "passation de caisse" step 4b (docs/modules/cashier-change.md): whether the login page may offer the badge, seen
 * from core (GET /config's badgeSignInEnabled). One bean on a store (store.cashierchange.service.CashierChangeSetting);
 * none on a head office: never.
 */
public interface BadgeSignInSwitch {

	/** True while a cashier may sign in with their badge at a POS machine (POST /login/badge). */
	boolean badgeSignIn();
}
