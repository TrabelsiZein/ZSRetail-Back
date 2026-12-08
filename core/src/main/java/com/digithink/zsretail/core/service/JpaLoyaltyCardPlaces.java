package com.digithink.zsretail.core.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.persistence.EntityManager;
import javax.persistence.PersistenceContext;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 3.7.0, loyalty members step 2a: LoyaltyCardCheck's places in this installation's database. A few cards (the member
 * form): each column asked for them by equality, in lists of at most {@link #CHUNK} (SQL Server's 2,100 parameters);
 * the unique indexes of the member and convention cards always so. Many cards (an import): the item codes, barcodes
 * and badges read whole once and looked up in memory, as the convention card import does (an "in" list on those
 * columns compared every row with every value). SQL Server compares in any case (the database's case-insensitive
 * collation); the values found are upper-cased here.
 */
@Component
public class JpaLoyaltyCardPlaces implements LoyaltyCardPlaces {

	static final int CHUNK = 1000;
	/** Above this many cards, the item and badge columns are read whole. */
	static final int READ_WHOLE_ABOVE = 50;

	static final String MEMBERS = "select m.cardNumber from LoyaltyMember m where m.cardNumber in :cards";
	static final String CONVENTION_CARDS = "select c.cardNumber from ConventionCard c where c.cardNumber in :cards";
	static final String ITEM_CODES = "select i.itemCode from Item i where i.itemCode in :cards";
	static final String ITEM_OWN_BARCODES = "select i.barcode from Item i where i.barcode in :cards";
	static final String ITEM_BARCODES = "select b.barcode from ItemBarcode b where b.barcode in :cards";
	static final String BADGES = "select u.badgeCode from UserAccount u where u.badgeCode in :cards";
	static final String ALL_ITEM_CODES = "select i.itemCode from Item i where i.itemCode is not null";
	static final String ALL_ITEM_OWN_BARCODES = "select i.barcode from Item i where i.barcode is not null";
	static final String ALL_ITEM_BARCODES = "select b.barcode from ItemBarcode b where b.barcode is not null";
	static final String ALL_BADGES = "select u.badgeCode from UserAccount u where u.badgeCode is not null";

	@PersistenceContext
	private EntityManager em;

	private final ObjectProvider<LoyaltyCardAliases> aliases;

	public JpaLoyaltyCardPlaces(ObjectProvider<LoyaltyCardAliases> aliases) {
		this.aliases = aliases;
	}

	@Override
	public Set<String> held(Place place, Collection<String> cards) {
		if (cards.isEmpty()) {
			return new HashSet<>();
		}
		switch (place) {
			case MEMBER:
				return byList(MEMBERS, cards);
			case ALIAS: {
				LoyaltyCardAliases merged = aliases.getIfAvailable();
				return merged == null ? new HashSet<>() : merged.held(cards);
			}
			case CONVENTION:
				return byList(CONVENTION_CARDS, cards);
			case ITEM_CODE:
				return cards.size() > READ_WHOLE_ABOVE ? whole(cards, ALL_ITEM_CODES) : byList(ITEM_CODES, cards);
			case BARCODE:
				return cards.size() > READ_WHOLE_ABOVE ? whole(cards, ALL_ITEM_OWN_BARCODES, ALL_ITEM_BARCODES)
						: union(byList(ITEM_OWN_BARCODES, cards), byList(ITEM_BARCODES, cards));
			case BADGE:
				return cards.size() > READ_WHOLE_ABOVE ? whole(cards, ALL_BADGES) : byList(BADGES, cards);
			default:
				return new HashSet<>();
		}
	}

	private Set<String> byList(String query, Collection<String> cards) {
		Set<String> held = new HashSet<>();
		List<String> all = new ArrayList<>(cards);
		for (int from = 0; from < all.size(); from += CHUNK) {
			List<String> chunk = all.subList(from, Math.min(all.size(), from + CHUNK));
			for (Object value : em.createQuery(query).setParameter("cards", chunk).getResultList()) {
				add(held, value);
			}
		}
		return held;
	}

	/** The columns read whole, kept for the cards asked. */
	private Set<String> whole(Collection<String> cards, String... queries) {
		Set<String> asked = new HashSet<>();
		cards.forEach(c -> asked.add(c.toUpperCase(Locale.ROOT)));
		Set<String> held = new HashSet<>();
		for (String query : queries) {
			for (Object value : em.createQuery(query).getResultList()) {
				if (value != null && asked.contains(value.toString().trim().toUpperCase(Locale.ROOT))) {
					add(held, value);
				}
			}
		}
		return held;
	}

	private static Set<String> union(Set<String> a, Set<String> b) {
		a.addAll(b);
		return a;
	}

	private static void add(Set<String> held, Object value) {
		if (value != null) {
			held.add(value.toString().trim().toUpperCase(Locale.ROOT));
		}
	}
}
