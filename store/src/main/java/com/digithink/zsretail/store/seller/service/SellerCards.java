package com.digithink.zsretail.store.seller.service;


import javax.persistence.EntityManager;
import javax.persistence.PersistenceContext;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.seller.SellerCardNumbers;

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

	@PersistenceContext
	private EntityManager em;

	/** The next free number of the store (3.12.0: never in the head office's part of the range, SellerCardNumbers). */
	public String next() {
		return SellerCardNumbers.nextOfStore(em.createQuery("select s.cardNumber from Seller s", String.class).getResultList(), em);
	}
}
