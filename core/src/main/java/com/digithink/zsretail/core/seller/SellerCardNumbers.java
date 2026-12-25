package com.digithink.zsretail.core.seller;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.persistence.EntityManager;

/**
 * The numbers of the seller cards, VND- and six digits. A store's own cards start at VND-000001; 3.12.0: the cards a head office
 * makes start at {@link #HEAD_OFFICE_FIRST}, VND-900001, and a store never makes one there. So a card a store printed before never
 * reads as a seller of the head office, and the cards of the head office stay unique in the network.
 */
public final class SellerCardNumbers {

	public static final long HEAD_OFFICE_FIRST = 900_001;

	private static final String PATTERN = SellerSettings.CARD_START + "%";

	private SellerCardNumbers() {
	}

	/** VND- and six digits at least: VND-000001. */
	public static String number(long sequence) {
		return SellerSettings.CARD_START + String.format("%06d", sequence);
	}

	/** The digits after VND-, 0 when not a number of the range. */
	public static long sequence(String card) {
		if (card == null || !card.startsWith(SellerSettings.CARD_START)) {
			return 0;
		}
		String digits = card.substring(SellerSettings.CARD_START.length());
		if (digits.isEmpty() || digits.length() > 18 || !digits.chars().allMatch(Character::isDigit)) {
			return 0;
		}
		return Long.parseLong(digits);
	}

	/** The next free number of a store, after the highest of its own cards; the ones of a head office do not count. */
	public static String nextOfStore(Collection<String> cards, EntityManager em) {
		return next(0, cards.stream().mapToLong(card -> sequence(upper(card))).filter(n -> n < HEAD_OFFICE_FIRST).max().orElse(0),
				cards, em);
	}

	/** The next free number of a head office, after the highest it made. */
	public static String nextOfHeadOffice(Collection<String> cards, EntityManager em) {
		return next(HEAD_OFFICE_FIRST - 1, cards.stream().mapToLong(card -> sequence(upper(card))).max().orElse(0), cards, em);
	}

	private static String next(long before, long highest, Collection<String> cards, EntityManager em) {
		Set<String> taken = readElsewhere(em);
		addUpper(taken, cards);
		long next = Math.max(before, highest) + 1;
		while (taken.contains(number(next))) {
			next++;
		}
		return number(next);
	}

	/** The numbers of the range the till reads as something else (upper-cased). */
	private static Set<String> readElsewhere(EntityManager em) {
		Set<String> taken = new HashSet<>();
		addUpper(taken, strings(em, "select i.itemCode from Item i where upper(i.itemCode) like :p"));
		addUpper(taken, strings(em, "select i.barcode from Item i where upper(i.barcode) like :p"));
		addUpper(taken, strings(em, "select b.barcode from ItemBarcode b where upper(b.barcode) like :p"));
		addUpper(taken, strings(em, "select m.cardNumber from LoyaltyMember m where upper(m.cardNumber) like :p"));
		addUpper(taken, strings(em, "select c.cardNumber from ConventionCard c where upper(c.cardNumber) like :p"));
		addUpper(taken, strings(em, "select u.badgeCode from UserAccount u where upper(u.badgeCode) like :p"));
		return taken;
	}

	private static List<String> strings(EntityManager em, String jpql) {
		return em.createQuery(jpql, String.class).setParameter("p", PATTERN).getResultList();
	}

	private static String upper(String value) {
		return value == null ? null : value.trim().toUpperCase(Locale.ROOT);
	}

	private static void addUpper(Set<String> into, Collection<String> values) {
		for (String v : values) {
			if (v != null) {
				into.add(upper(v));
			}
		}
	}
}
