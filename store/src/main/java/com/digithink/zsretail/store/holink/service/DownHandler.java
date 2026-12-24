package com.digithink.zsretail.store.holink.service;

import java.util.List;

import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.store.holink.dto.DownApplyResult;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * The store side of one domain on the copies down mechanism (step 3): one bean per domain owned by the head office
 * (promotions in step 3; loyalty, catalogue and shipments later), carrying
 * {@code @ConditionalOnInstallation(<DOMAIN>_FROM_HEAD_OFFICE)}. {@link CopiesDownPuller} gives it each page pulled. A later domain
 * adds one class.
 */
public interface DownHandler {

	DataDomain getDomain();

	/**
	 * 3.5.0, ticket templates step 5: whether the domain is pulled now (the ticket templates: while the head office
	 * manages them). A domain owned by the head office always is (the default).
	 */
	default boolean active() {
		return true;
	}

	/**
	 * 3.6.0, conventions step 6, part D2: the codes asked per page (the head office answers at most 500). 100 by default;
	 * the conventions ask 500: their cards are applied a page at a time, 5,000 cards in one cycle of 10 pages.
	 */
	default int pageSize() {
		return CopiesDownPuller.PAGE_SIZE;
	}

	/**
	 * 3.12.0, payment methods: whether each pull asks for everything, the saved cursor left aside (a list of one record, told
	 * apart by its version); false by default.
	 */
	default boolean fromTheStart() {
		return false;
	}

	/**
	 * Applies one page: saves each record by its business code and handles each removed code (a code the store does not
	 * have is ignored). Each record on its own: one that cannot be applied is counted as waiting or in error and the
	 * others go on. Applying the same page twice changes nothing. Throws only when the store cannot work at all (e.g.
	 * the database is down): the page is then pulled again.
	 */
	DownApplyResult apply(List<JsonNode> records, List<String> removed);

	/**
	 * Sets inactive the active local records of the domain (made at the store before the domain was owned by the head
	 * office; they are kept, not deleted), at every cycle before the pull; returns how many. None by default.
	 */
	default int deactivateLocal() {
		return 0;
	}

	/**
	 * Step 6: run at every cycle before anything else of the domain, also when the head office is unreachable (e.g. the
	 * catalogue gives the head office price back to its own prices when the right is off). Nothing by default; never
	 * throws for the pull: a failure is logged by the handler.
	 */
	default void prepare() {
	}

	/** 3.12.0: whether its records are followed one by one (DownRecordLog); false: not in the link page's counts. */
	default boolean tracked() {
		return true;
	}

	/** Applies again the records received earlier and not applied yet, at every cycle; none by default. */
	default DownApplyResult retry() {
		return DownApplyResult.none();
	}
}
