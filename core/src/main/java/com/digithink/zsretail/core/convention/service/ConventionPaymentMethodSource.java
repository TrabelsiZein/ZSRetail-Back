package com.digithink.zsretail.core.convention.service;

import java.util.Map;

/**
 * 3.6.0 (ZEN): the payment methods a head office knows from its stores, for the convention form's choices (its own
 * payment_method rows are only the seeded ones; a store's own methods, Ticket Restaurant..., are known by the tickets it
 * sent). A bean at a head office only (HoConventionPaymentMethodSource); none at a store, whose own rows are its methods.
 */
public interface ConventionPaymentMethodSource {

	/** Every payment method code found in the stores' ticket copies, with its latest name (null when none), by code. */
	Map<String, String> codesUsedInStores();

	/**
	 * 3.14.0: an active store that called the head office manages its own payment methods, so it still uses the code a method of
	 * the head office had before.
	 */
	boolean storesWithOwnMethods();
}
