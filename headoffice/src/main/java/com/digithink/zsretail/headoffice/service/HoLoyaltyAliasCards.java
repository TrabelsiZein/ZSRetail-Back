package com.digithink.zsretail.headoffice.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.persistence.EntityManager;
import javax.persistence.PersistenceContext;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.service.LoyaltyCardAliases;

/**
 * 3.7.0, loyalty members step 2a: the head office's merged cards (hol alias rows, unique on the card) for the loyalty
 * card check: a store's card merged into the member holding its phone is still read as that member, so a typed or
 * imported card may not take it.
 */
@Component
public class HoLoyaltyAliasCards implements LoyaltyCardAliases {

	static final String ALIASES = "select a.cardNumber from HoLoyaltyAlias a where a.cardNumber in :cards";
	private static final int CHUNK = 1000;

	@PersistenceContext
	private EntityManager em;

	@Override
	public Set<String> held(Collection<String> cards) {
		Set<String> held = new HashSet<>();
		List<String> all = new ArrayList<>(cards);
		for (int from = 0; from < all.size(); from += CHUNK) {
			for (Object value : em.createQuery(ALIASES)
					.setParameter("cards", all.subList(from, Math.min(all.size(), from + CHUNK))).getResultList()) {
				if (value != null) {
					held.add(value.toString().trim().toUpperCase(Locale.ROOT));
				}
			}
		}
		return held;
	}
}
