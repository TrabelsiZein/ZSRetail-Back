package com.digithink.zsretail.store.seller.service;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.persistence.EntityManager;
import javax.persistence.PersistenceContext;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.seller.SellerSettings;

/**
 * 3.7.0, sellers (decision 2): the seller cards' numbers, VND-000001, VND-000002... made by the server, never typed.
 * The next number is the highest of the range plus one, skipping every number the till already reads in its scan field
 * or elsewhere (an item code, an item's barcode or one of its barcodes, a loyalty card, a convention card, a user's
 * badge), so a scan is never two things. The other way, a convention card or prefix never enters the range
 * (ConventionNumbers.inSellerRange); an item imported from the ERP cannot be refused: the till reads VND-... as a seller
 * first, and this skip keeps today's items out.
 */
@Component
@ConditionalOnInstallation(Installation.SELLER)
public class SellerCards {

	private static final String PATTERN = SellerSettings.CARD_START + "%";

	@PersistenceContext
	private EntityManager em;

	/** The next free number of the range. */
	public String next() {
		Set<String> taken = new HashSet<>();
		long max = 0;
		for (String card : strings("select s.cardNumber from Seller s where upper(s.cardNumber) like :p")) {
			String upper = upper(card);
			taken.add(upper);
			max = Math.max(max, sequence(upper));
		}
		taken.addAll(readElsewhere());
		long next = max + 1;
		while (taken.contains(number(next))) {
			next++;
		}
		return number(next);
	}

	/** The numbers of the range the till reads as something else (upper-cased). */
	Set<String> readElsewhere() {
		Set<String> taken = new HashSet<>();
		addUpper(taken, strings("select i.itemCode from Item i where upper(i.itemCode) like :p"));
		addUpper(taken, strings("select i.barcode from Item i where upper(i.barcode) like :p"));
		addUpper(taken, strings("select b.barcode from ItemBarcode b where upper(b.barcode) like :p"));
		addUpper(taken, strings("select m.cardNumber from LoyaltyMember m where upper(m.cardNumber) like :p"));
		addUpper(taken, strings("select c.cardNumber from ConventionCard c where upper(c.cardNumber) like :p"));
		addUpper(taken, strings("select u.badgeCode from UserAccount u where upper(u.badgeCode) like :p"));
		return taken;
	}

	/** VND- and six digits at least: VND-000001. */
	static String number(long sequence) {
		return SellerSettings.CARD_START + String.format("%06d", sequence);
	}

	/** The digits after VND-, 0 when not a number of the range. */
	static long sequence(String card) {
		if (card == null || !card.startsWith(SellerSettings.CARD_START)) {
			return 0;
		}
		String digits = card.substring(SellerSettings.CARD_START.length());
		if (digits.isEmpty() || digits.length() > 18 || !digits.chars().allMatch(Character::isDigit)) {
			return 0;
		}
		return Long.parseLong(digits);
	}

	private List<String> strings(String jpql) {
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
