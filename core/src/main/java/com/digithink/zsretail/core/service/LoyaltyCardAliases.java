package com.digithink.zsretail.core.service;

import java.util.Collection;
import java.util.Set;

/**
 * 3.7.0, loyalty members step 2a: the cards merged into another member at a head office (its HoLoyaltyAlias rows), for
 * LoyaltyCardCheck's place ALIAS. Only a head office has one; elsewhere the place holds nothing.
 */
public interface LoyaltyCardAliases {

	/** The values among these cards that are a merged card, upper-cased. */
	Set<String> held(Collection<String> cards);
}
