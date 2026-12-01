package com.digithink.zsretail.core.convention.service;

import java.util.Collection;
import java.util.function.Supplier;

import org.springframework.beans.factory.ObjectProvider;

/**
 * 3.6.0, conventions step 6, part D1: what a head office adds to the conventions' changes. Its stores get each change
 * at their next pull (copies down, domain CONVENTIONS). Implemented by a head office bean only (HoConventionService);
 * on a store there is none, and {@link ConventionService}, {@link ConventionCards} and {@link ConventionCardImport}
 * behave exactly as before. Called inside the transaction of the change, after it is written.
 */
public interface ConventionHeadOfficeHooks {

	/** A convention created, changed, suspended, reactivated or deleted (a deleted code goes to the stores as removed). */
	void conventionChanged(String code);

	/**
	 * Cards created (generated, imported, one by hand), blocked or unblocked, or their holder's name or employee number
	 * changed: one bulk record for all of them, never one per card.
	 */
	void cardsChanged(Collection<String> cardNumbers);

	/** The hooks as the services hold them: looked up at the call, none (null) on a store and in the tests. */
	static Supplier<ConventionHeadOfficeHooks> lookup(ObjectProvider<ConventionHeadOfficeHooks> provider) {
		return provider == null ? () -> null : provider::getIfAvailable;
	}
}
