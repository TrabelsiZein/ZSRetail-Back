package com.digithink.zsretail.store.holink.scheduler;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.enumeration.DataDomain;

/**
 * 3.6.0 (screen tests of 2026-12-04): "CONVENTIONS: nothing new" right after a head office change read as "the change
 * did not arrive"; it had arrived with the heartbeat's own pull of the conventions. The job's message says so for that
 * domain; the others are unchanged.
 */
class CopiesDownJobMessageTest {

	@Test
	@DisplayName("Nothing new: the conventions say they also arrive with each heartbeat; every other domain as before")
	void nothingNew() {
		assertEquals("nothing new (conventions also arrive with each heartbeat)",
				CopiesDownJob.nothingNew(DataDomain.CONVENTIONS));
		assertEquals("nothing new (they also arrive with each heartbeat)", CopiesDownJob.nothingNew(DataDomain.ITEM_DISCOUNTS));
		for (DataDomain domain : DataDomain.values()) {
			if (domain != DataDomain.CONVENTIONS && domain != DataDomain.ITEM_DISCOUNTS && domain != DataDomain.STORE_SETTINGS
					&& domain != DataDomain.SELLERS && domain != DataDomain.COMPANY_INFO && domain != DataDomain.USERS
					&& domain != DataDomain.STORE_JOBS) {
				assertEquals("nothing new", CopiesDownJob.nothingNew(domain), domain.name());
			}
		}
	}
}
