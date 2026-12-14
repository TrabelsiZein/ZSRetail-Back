package com.digithink.zsretail.headoffice.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.link.dto.LoyaltyMemberCopyDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.service.LoyaltyLevelsHooks;

/**
 * 3.8.0, loyalty levels B5: each chunk of members whose level the run of the levels changed at the head office is one
 * bulk record of the copies down (CopiesDownFeed.recordChanges, every store), inside the chunk's transaction, as the
 * members import does (HoLoyaltyImportHooks): the members reach every store with their level by the normal copies.
 */
@Component
public class HoLoyaltyLevelsHooks implements LoyaltyLevelsHooks {

	private final CopiesDownFeed feed;

	public HoLoyaltyLevelsHooks(CopiesDownFeed feed) {
		this.feed = feed;
	}

	@Override
	public void levelsChanged(Collection<String> cardNumbers) {
		List<String> codes = new ArrayList<>(cardNumbers.size());
		cardNumbers.forEach(card -> codes.add(LoyaltyMemberCopyDTO.recordCode(card)));
		feed.recordChanges(DataDomain.LOYALTY, codes, StoreTargets.all());
	}
}
