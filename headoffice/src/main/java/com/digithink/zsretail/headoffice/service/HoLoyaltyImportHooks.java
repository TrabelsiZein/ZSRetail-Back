package com.digithink.zsretail.headoffice.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.link.dto.LoyaltyMemberCopyDTO;
import com.digithink.zsretail.core.loyaltyimport.LoyaltyImportHooks;
import com.digithink.zsretail.core.model.enumeration.DataDomain;

/**
 * 3.7.0, loyalty members step 2b: each chunk of members imported at the head office is one bulk record of the copies
 * down (CopiesDownFeed.recordChanges, every store, the JDBC batch), inside the chunk's transaction: the members reach
 * every store by the normal copies, as a member created on the page does (HoLoyaltyService.recordMember).
 */
@Component
public class HoLoyaltyImportHooks implements LoyaltyImportHooks {

	private final CopiesDownFeed feed;

	public HoLoyaltyImportHooks(CopiesDownFeed feed) {
		this.feed = feed;
	}

	@Override
	public void membersImported(Collection<String> cardNumbers) {
		List<String> codes = new ArrayList<>(cardNumbers.size());
		cardNumbers.forEach(card -> codes.add(LoyaltyMemberCopyDTO.recordCode(card)));
		feed.recordChanges(DataDomain.LOYALTY, codes, StoreTargets.all());
	}
}
