package com.digithink.zsretail.headoffice.paymentmethod;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import com.digithink.zsretail.core.model.enumeration.DataOwner;
import com.digithink.zsretail.headoffice.model.Store;

/**
 * 3.14.0: the active stores a new code of a payment method concerns, from what their last heartbeat told. A store that never
 * called is in none of them: nothing is known of it.
 */
public final class PaymentMethodStores {

	/** The first version that finds its row by the old codes of the list. */
	static final int[] OLD_CODES_FROM_VERSION = { 3, 14, 0 };

	private PaymentMethodStores() {
	}

	/** It follows the head office and does not know old codes: it creates a second method and switches the first one off. */
	static boolean ignoresOldCodes(Store store) {
		return active(store) && follows(store) && !Store.versionAtLeast(store.getAppVersion(), OLD_CODES_FROM_VERSION);
	}

	/** It manages its own payment methods (one before 3.12.0 too), so it keeps the code it has. */
	public static boolean managesItsOwn(Store store) {
		return active(store) && !follows(store);
	}

	/** The same, and its conventions are the head office's (they come with the promotions): they name the new code there. */
	static boolean managesItsOwnWithConventions(Store store) {
		return managesItsOwn(store) && DataOwner.HEAD_OFFICE.name().equals(store.getOwnerPromotions());
	}

	/** "M1 · Tunis, M2": the stores of this kind, by code; empty: none. */
	static String names(Collection<Store> stores, Predicate<Store> kind) {
		List<Store> found = stores.stream().filter(kind).sorted(Comparator.comparing(Store::getCode)).collect(Collectors.toList());
		return found.stream().map(store -> store.getName() == null || store.getName().trim().isEmpty() ? store.getCode()
				: store.getCode() + " · " + store.getName()).collect(Collectors.joining(", "));
	}

	private static boolean active(Store store) {
		return Boolean.TRUE.equals(store.getActive()) && store.getLastContact() != null;
	}

	private static boolean follows(Store store) {
		return DataOwner.HEAD_OFFICE.name().equals(store.getOwnerPaymentMethods());
	}
}
