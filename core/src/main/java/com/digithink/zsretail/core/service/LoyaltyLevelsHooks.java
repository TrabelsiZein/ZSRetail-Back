package com.digithink.zsretail.core.service;

import java.util.Collection;

/**
 * 3.8.0, loyalty levels B5: what the installation does with each chunk of members whose level the run of the levels
 * changed, inside the chunk's transaction. The head office (HoLoyaltyLevelsHooks): one bulk record of the copies down,
 * so the members reach every store with their level. A store with its own loyalty: none.
 */
public interface LoyaltyLevelsHooks {

	void levelsChanged(Collection<String> cardNumbers);
}
