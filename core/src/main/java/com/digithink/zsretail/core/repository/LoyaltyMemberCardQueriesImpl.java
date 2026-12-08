package com.digithink.zsretail.core.repository;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import javax.persistence.EntityManager;
import javax.persistence.PersistenceContext;
import javax.persistence.Query;

import com.digithink.zsretail.core.model.LoyaltyMember;

/**
 * 3.7.0, loyalty members step 2c: {@link LoyaltyMemberCardQueries} in native SQL. Each card is cast to the column's
 * varchar(50) and joined as a table of values: SQL Server seeks the unique index once per card (198,047 members: 4 ms
 * for 100 cards, 25 ms for 1,000, compiled in 22 ms and 272 ms; the same list in an "in" of casts compiled in 789 ms).
 * By lists of {@value #CHUNK} (SQL Server takes 2,100 parameters); each list padded with its last card to the next
 * size of {@link #SIZES}, so a handful of statements are compiled and kept, whatever the lists' lengths.
 */
public class LoyaltyMemberCardQueriesImpl implements LoyaltyMemberCardQueries {

	static final int CHUNK = 1024;
	static final int[] SIZES = { 8, 16, 32, 64, 128, 256, 512, 1024 };

	@PersistenceContext
	private EntityManager em;

	public LoyaltyMemberCardQueriesImpl() {
	}

	@Override
	@SuppressWarnings("unchecked")
	public List<LoyaltyMember> findByCardNumberIn(Collection<String> cardNumbers) {
		Set<String> cards = new LinkedHashSet<>();
		for (String card : cardNumbers) {
			if (card != null) {
				cards.add(card);
			}
		}
		List<String> all = new ArrayList<>(cards);
		List<LoyaltyMember> members = new ArrayList<>();
		for (int from = 0; from < all.size(); from += CHUNK) {
			List<String> chunk = all.subList(from, Math.min(all.size(), from + CHUNK));
			int size = paddedSize(chunk.size());
			Query query = em.createNativeQuery(sql(size), LoyaltyMember.class);
			for (int i = 0; i < size; i++) {
				query.setParameter(i + 1, chunk.get(Math.min(i, chunk.size() - 1)));
			}
			members.addAll(query.getResultList());
		}
		return members;
	}

	/** The smallest size of {@link #SIZES} that holds n cards. */
	static int paddedSize(int n) {
		for (int size : SIZES) {
			if (n <= size) {
				return size;
			}
		}
		throw new IllegalArgumentException("more than " + CHUNK + " cards in one statement: " + n);
	}

	/**
	 * select m.* from loyalty_member m join (values (cast(?1 as varchar(50))), ...) v(card) on m.card_number = v.card;
	 * a card given twice (the padding) joins its member once: the values are made distinct first.
	 */
	static String sql(int size) {
		StringBuilder values = new StringBuilder();
		for (int i = 1; i <= size; i++) {
			if (i > 1) {
				values.append(", ");
			}
			values.append("(cast(?").append(i).append(" as varchar(50)))");
		}
		return "select m.* from loyalty_member m join (select distinct v.card from (values " + values
				+ ") v(card)) c on m.card_number = c.card";
	}
}
