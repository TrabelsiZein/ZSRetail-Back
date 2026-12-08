package com.digithink.zsretail.core.loyaltyimport;

import java.util.Collection;

/**
 * 3.7.0, loyalty members step 2b: what the installation does with each chunk of members imported, inside the chunk's
 * transaction. The head office (HoLoyaltyImportHooks): one bulk record of the copies down, so the members reach every
 * store by the normal copies. A store whose loyalty is its own (a franchise, later): none.
 */
public interface LoyaltyImportHooks {

	void membersImported(Collection<String> cardNumbers);
}
