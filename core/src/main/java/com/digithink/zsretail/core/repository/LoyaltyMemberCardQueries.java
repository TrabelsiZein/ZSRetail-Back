package com.digithink.zsretail.core.repository;

import java.util.Collection;
import java.util.List;

import com.digithink.zsretail.core.model.LoyaltyMember;

/**
 * 3.7.0, loyalty members step 2c: the members of a list of cards, written by hand (LoyaltyMemberCardQueriesImpl) in
 * place of Spring Data's derived query. The derived query sent each card as an nvarchar against the varchar column:
 * SQL Server converted every value (GetRangeThroughConvert) and tested each row against the whole list, a cost growing
 * as the square of the list (198,047 members: 144 ms for 100 cards, 1.3 s for 1,000). The head office's copies down
 * answer each page of a store's pull with it (HoLoyaltyService.load).
 */
public interface LoyaltyMemberCardQueries {

	/** The members whose card number is one of these (any case, as the unique index), in no given order. */
	List<LoyaltyMember> findByCardNumberIn(Collection<String> cardNumbers);
}
