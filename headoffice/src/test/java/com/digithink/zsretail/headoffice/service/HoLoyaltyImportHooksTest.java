package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.Arrays;
import java.util.Collection;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.digithink.zsretail.core.link.dto.LoyaltyMemberCopyDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;

/**
 * 3.7.0, loyalty members step 2b: a chunk of members imported at the head office is one bulk record of the copies
 * down, every store, each member under its copy's code (as a member created on the page).
 */
class HoLoyaltyImportHooksTest {

	@Test
	@DisplayName("A chunk imported: one recordChanges of the LOYALTY domain, the members' copy codes, every store")
	@SuppressWarnings("unchecked")
	void chunkIsOneBulkRecord() {
		CopiesDownFeed feed = mock(CopiesDownFeed.class);
		new HoLoyaltyImportHooks(feed).membersImported(Arrays.asList("ZEN0001", "ZEN0002"));
		ArgumentCaptor<Collection<String>> codes = ArgumentCaptor.forClass(Collection.class);
		ArgumentCaptor<StoreTargets> stores = ArgumentCaptor.forClass(StoreTargets.class);
		verify(feed).recordChanges(eq(DataDomain.LOYALTY), codes.capture(), stores.capture());
		assertEquals(Arrays.asList(LoyaltyMemberCopyDTO.recordCode("ZEN0001"), LoyaltyMemberCopyDTO.recordCode("ZEN0002")),
				codes.getValue());
		assertTrue(stores.getValue().isAllStores());
	}
}
