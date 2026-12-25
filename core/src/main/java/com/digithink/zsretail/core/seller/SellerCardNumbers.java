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
 *
 * <p>A number given once is never given again, whatever happens to its seller (another card, taken over, deleted, back to LOCAL): the
 * plastic card still exists. So the last number given is remembered ({@link Given}), not read from the cards that are left.
 */
public final class SellerCardNumbers {

	public static final long HEAD_OFFICE_FIRST = 900_001;

	private static final String PATTERN = SellerSettings.CARD_START + "%";

	/** The series of the seller cards in the installation's table of last numbers. */
	public static final String SERIES = "VND";

	/** The last number given, a row of the installation's database, written in the transaction that writes the seller. */
	public interface Given {

		/** At least this one: it never goes down. */
		void atLeast(long number);

		/** One more, and that number; the row stays locked until the transaction ends. */
		long next();
	}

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

	/**
	 * Before a card of a store disappears: its number is remembered, also in a database whose cards were made before the numbers were.
	 * The cards of a head office do not count.
	 */
	public static void rememberOfStore(Given given, Collection<String> cards) {
		given.atLeast(cards.stream().mapToLong(card -> sequence(upper(card))).filter(n -> n < HEAD_OFFICE_FIRST).max().orElse(0));
	}

	/** The same at a head office. */
	public static void rememberOfHeadOffice(Given given, Collection<String> cards) {
		given.atLeast(Math.max(HEAD_OFFICE_FIRST - 1, cards.stream().mapToLong(card -> sequence(upper(card))).max().orElse(0)));
	}

	/**
	 * The next number of a store. Never in the head office's part, which would be a future card of somebody else: past the end it is
	 * refused, a number that looks free may have been printed.
	 */
	public static String nextOfStore(Given given, Collection<String> cards, EntityManager em) {
		rememberOfStore(given, cards);
		long next = next(given, cards, em);
		if (next >= HEAD_OFFICE_FIRST) {
			throw SellerRefusal.conflict(SellerRefusal.NO_CARD_LEFT, "No seller card number is left in this store: the last one, "
					+ number(HEAD_OFFICE_FIRST - 1) + ", was given, and a number given once is never given again.", "last",
					number(HEAD_OFFICE_FIRST - 1));
		}
		return number(next);
	}

	/** The next number of a head office. */
	public static String nextOfHeadOffice(Given given, Collection<String> cards, EntityManager em) {
		rememberOfHeadOffice(given, cards);
		return number(next(given, cards, em));
	}

	/** The first number after the last one given that nothing else has. */
	private static long next(Given given, Collection<String> cards, EntityManager em) {
		long next = given.next();
		Set<String> taken = taken(cards, em);
		long free = next;
		while (taken.contains(number(free))) {
			free++;
		}
		if (free > next) {
			given.atLeast(free);
		}
		return free;
	}

	private static Set<String> taken(Collection<String> cards, EntityManager em) {
		Set<String> taken = readElsewhere(em);
		addUpper(taken, cards);
		return taken;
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
