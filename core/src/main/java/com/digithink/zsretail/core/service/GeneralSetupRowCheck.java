package com.digithink.zsretail.core.service;

/**
 * 3.12.0 (ZEN): POST and DELETE /general-setup (GeneralSetupAPI) asked whether a row may be created, written over or deleted.
 * One bean at most: a store whose payment methods are the head office's (PaymentMethodSettingsCheck), a head office
 * (HoPaymentMethods). None on another installation: nothing is checked, as before.
 */
public interface GeneralSetupRowCheck {

	/**
	 * {@code id}: the row a DELETE names, or the id a POST carries (it writes over that row); {@code code}: the code a POST
	 * sends, null for a DELETE. Throws an IllegalStateException that is a CodedRefusal: 400 {error, code, params}.
	 */
	void checkRow(Long id, String code);
}
