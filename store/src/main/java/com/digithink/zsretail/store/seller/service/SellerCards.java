package com.digithink.zsretail.store.seller.service;

import java.util.List;

import javax.persistence.EntityManager;
import javax.persistence.PersistenceContext;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.seller.SellerCardNumbers;
import com.digithink.zsretail.store.model.NumberCounter;
import com.digithink.zsretail.store.repository.NumberCounterRepository;

/**
 * 3.7.0, sellers (decision 2): the seller cards' numbers, VND-000001, VND-000002... made by the server, never typed.
 * The next number is the last one given plus one (3.12.0: remembered in number_counter, series VND, in the transaction that writes the
 * seller, so a number given once is never given again; from the highest card present the first time), skipping every number the till already reads in its scan field
 * or elsewhere (an item code, an item's barcode or one of its barcodes, a loyalty card, a convention card, a user's
 * badge), so a scan is never two things. The other way, a convention card or prefix never enters the range
 * (ConventionNumbers.inSellerRange); an item imported from the ERP cannot be refused: the till reads VND-... as a seller
 * first, and this skip keeps today's items out.
 */
@Component
@ConditionalOnInstallation(Installation.SELLER)
public class SellerCards {

	@PersistenceContext
	private EntityManager em;

	@Autowired
	private NumberCounterRepository counters;

	private final SellerCardNumbers.Given given = new SellerCardNumbers.Given() {

		@Override
		public void atLeast(long number) {
			if (counters.raise(SellerCardNumbers.SERIES, number) == 0 && !counters.existsByCode(SellerCardNumbers.SERIES)) {
				counters.saveAndFlush(new NumberCounter(SellerCardNumbers.SERIES, "", number));
			}
		}

		@Override
		public long next() {
			counters.increment(SellerCardNumbers.SERIES);
			return ((Number) counters.state(SellerCardNumbers.SERIES).get(0)[1]).longValue();
		}
	};

	/** The next number of the store, never in the head office's part of the range; 409 SELLER_NO_CARD_LEFT past its end. */
	public String next() {
		return SellerCardNumbers.nextOfStore(given, present(), em);
	}

	/** Before a seller's card is replaced by the head office's or the seller is deleted, in the same transaction. */
	public void remember() {
		SellerCardNumbers.rememberOfStore(given, present());
	}

	private List<String> present() {
		return em.createQuery("select s.cardNumber from Seller s", String.class).getResultList();
	}
}
