package com.digithink.zsretail.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.model.enumeration.DataOwner;

/**
 * 3.6.0, conventions step 6, part D1: CONVENTIONS is a domain of the copies down only (the conventions follow
 * ownership.promotions): no ownership.&lt;x&gt; key, not in the ownership domains (the lines read, the summary, GET
 * /config, the heartbeat's report), its owner LOCAL for the ownership code. It comes before PROMOTIONS: a store pulls
 * its domains in DataDomain order (CopiesDownPuller), so a convention arrives before the promotions reserved to it.
 */
class ConventionsDomainTest {

	@Test
	@DisplayName("No key; the ownership domains are the five of before; its owner LOCAL; a store whose promotions are the head office's pulls as before")
	void notAnOwnershipDomain() {
		assertNull(DataDomain.CONVENTIONS.getPropertyKey());
		assertFalse(DataDomain.CONVENTIONS.isOwnership());
		assertEquals(Arrays.asList(DataDomain.CATALOGUE, DataDomain.CUSTOMERS, DataDomain.PAYMENT_METHODS, // 3.12.0
				DataDomain.PROMOTIONS, DataDomain.LOYALTY,
				DataDomain.SUPPLY, DataDomain.SELLERS, DataDomain.USERS), DataDomain.ownershipDomains());
		MockEnvironment linked = new MockEnvironment().withProperty("headoffice.url", "http://localhost:888/zsretail/api")
				.withProperty("headoffice.api-key", "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_abcde")
				.withProperty("ownership.promotions", "HEAD_OFFICE");
		NodeOwnership ownership = NodeOwnership.resolve(linked);
		assertEquals(DataOwner.LOCAL, ownership.ownerOf(DataDomain.CONVENTIONS));
		assertEquals(DataOwner.HEAD_OFFICE, ownership.ownerOf(DataDomain.PROMOTIONS));
		String summary = InstallationSummary.summary(new MockEnvironment(), ownership);
		assertFalse(summary.toLowerCase(java.util.Locale.ROOT).contains("conventions "), summary);
		assertTrue(summary.contains("promotions HEAD_OFFICE"), summary);
	}

	@Test
	@DisplayName("Before PROMOTIONS in DataDomain order: the conventions are pulled first in each cycle")
	void beforePromotions() {
		assertTrue(DataDomain.CONVENTIONS.compareTo(DataDomain.PROMOTIONS) < 0);
		assertEquals(Arrays.asList(DataDomain.CATALOGUE, DataDomain.CUSTOMERS, DataDomain.PAYMENT_METHODS, DataDomain.CONVENTIONS,
				DataDomain.PROMOTIONS, DataDomain.LOYALTY, DataDomain.SUPPLY, DataDomain.SELLERS, DataDomain.USERS, DataDomain.TICKET_TEMPLATES,
				DataDomain.VOUCHER_USES, DataDomain.STORE_SETTINGS, DataDomain.COMPANY_INFO, DataDomain.STORE_JOBS,
				DataDomain.ITEM_DISCOUNTS), // 3.7.0 exchange 3f, 3.12.0, 3.13.0: copies down only, last
				Arrays.asList(DataDomain.values()));
	}
}
