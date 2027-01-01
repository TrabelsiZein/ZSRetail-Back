package com.digithink.zsretail.core.service;

import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.http.ResponseEntity;

import com.digithink.zsretail.core.model.PaymentMethod;

/**
 * 3.12.0 (ZEN): what a head office adds to the changes of its payment methods, which its stores receive. Implemented by a
 * head office bean only (HoPaymentMethods); a store has none and its API behaves exactly as before.
 */
public interface PaymentMethodHeadOffice {

	/**
	 * The rules of a head office, on a method as it would be saved; {@code before}: as it is now, null for a new one.
	 * Throws a {@link PaymentMethodService.Refusal}; {@link #CODE_CHANGE_UNCONFIRMED} is answered 409, the others 400.
	 * Called inside {@link #write}: a validation of the list at the same moment is before or after it, never between.
	 */
	void check(PaymentMethod method, PaymentMethod before, boolean codeChangeConfirmed);

	String CODE_CHANGE_UNCONFIRMED = "CODE_CHANGE_UNCONFIRMED";

	/**
	 * The list was validated once: the stores may have the methods without a fixed type, so their behaviour never changes any
	 * more and they are never deleted. Before, no store received anything. 3.14.0: their code may change (the list says the old ones).
	 */
	boolean addedMethodsLocked();

	/**
	 * Why a head office refuses to delete this method, whatever uses it; empty when it does not. Once the list was validated a
	 * method without a fixed type is only switched off (DELETE_LOCKED, answered 409). Called inside {@link #write}.
	 */
	Optional<PaymentMethodService.Refusal> deletionRefusal(PaymentMethod method);

	/**
	 * Runs a write and what follows from it (the conventions that name a changed code, the list for the stores) in one
	 * transaction: everything or nothing. An answer that is not 2xx is given back and nothing is written.
	 */
	ResponseEntity<?> write(Supplier<ResponseEntity<?>> change);
}
