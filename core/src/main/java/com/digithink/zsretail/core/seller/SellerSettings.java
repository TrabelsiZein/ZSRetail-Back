package com.digithink.zsretail.core.seller;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 3.7.0, sellers ("conseillers de vente", docs/modules/sellers.md): what both applications know of the module. The
 * switch is seller.enabled (a store: NodeOwnership.isSellerSet; a head office, 3.12.0: isHeadOfficeSellersSet); the mode is the store's General setup row
 * {@link #MODE}, seeded by ZZDataInitializer on a store with the module on; the rights of the Sellers page; the card
 * numbers' range {@link #CARD_START}, kept from the convention cards (ConventionNumbers.inSellerRange).
 */
public final class SellerSettings {

	/** The General setup row: OPTIONAL (a line may have no seller) or MANDATORY (no payment until every line has one). */
	public static final String MODE = "SELLER_MODE";
	public static final String OPTIONAL = "OPTIONAL";
	public static final String MANDATORY = "MANDATORY";
	public static final String MODE_OPTIONS = OPTIONAL + "," + MANDATORY;
	// general_setup.description is varchar(255): the full text is the page's help
	public static final String MODE_DESCRIPTION = "Sellers: OPTIONAL = a ticket line may have no seller; MANDATORY = no"
			+ " payment until every line has its seller (holding a ticket stays allowed). Only with seller.enabled=true.";

	/** The Sellers page and the report per seller, the keys SellerAPI checks: given to ADMIN on a store with the module on. */
	public static final String READ = "read:admin-sellers";
	public static final String WRITE = "write:admin-sellers";
	/** B7: the report per seller, its own read right (SellerAPI checks it). */
	public static final String REPORT = "read:admin-report-sellers";
	public static final Set<String> ADMIN_PERMISSIONS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(READ, WRITE,
			REPORT)));

	/** 3.12.0 (ZEN), a head office without seller.enabled=false: the sellers of its stores, read; created, changed, validated. */
	public static final String HEAD_OFFICE_READ = "read:admin-headoffice-sellers";
	public static final String HEAD_OFFICE_WRITE = "write:admin-headoffice-sellers";
	public static final Set<String> HEAD_OFFICE_PERMISSIONS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
			HEAD_OFFICE_READ, HEAD_OFFICE_WRITE)));

	/** Every seller card number the server makes starts with it: VND-000001, VND-000002... */
	public static final String CARD_START = "VND-";

	private SellerSettings() {
	}

	/** The mode as it applies: MANDATORY only for "MANDATORY" (any case, spaces around ignored); the row absent: OPTIONAL. */
	public static String mode(String value) {
		return value != null && MANDATORY.equals(value.trim().toUpperCase(Locale.ROOT)) ? MANDATORY : OPTIONAL;
	}

	/** True for a number in the seller cards' range (an upper-cased number; null is not). */
	public static boolean inCardRange(String number) {
		return number != null && number.startsWith(CARD_START);
	}
}
