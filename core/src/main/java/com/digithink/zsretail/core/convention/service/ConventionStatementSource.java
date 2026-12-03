package com.digithink.zsretail.core.convention.service;

import java.util.Map;

import com.digithink.zsretail.core.convention.dto.ConventionStatementRowDTO;
import com.digithink.zsretail.core.convention.dto.ConventionStatementTicketDTO;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;

/**
 * 3.6.0, conventions step 5 (docs/modules/conventions.md, "The Relevé"): where a convention's statement is read. A store
 * reads its own tickets (part B1, store.service.ConventionStatement); a head office the ticket and return copies of its
 * stores (part B3, headoffice.service.HoConventionStatement). ConventionAPI answers 404 CONVENTION_STATEMENT_UNAVAILABLE
 * where no source exists.
 * <p>
 * The figures, everywhere: a counted line is a line with a convention amount (the fiscal stamp never); public = its
 * quantity x its unit price TTC; paid = its TTC x the ticket's factor (the ticket discount; points, vouchers and meal
 * tickets are payments); discount = public - paid; each rounded to the millime per ticket and per return; net of the
 * returns, which go back to the period of the sale. Tickets = the limits' uses (convention_use = 1).
 * <p>
 * Part B3: the query (ConventionStatementQuery) carries the view (by card, or by store at a head office), the store kept
 * and the page; the tickets behind a row may be a store's (no card) and are paged at a head office. A store refuses the
 * head office's forms (400 CONVENTION_STATEMENT_HEAD_OFFICE_ONLY).
 */
public interface ConventionStatementSource {

	/**
	 * One row per card (view CARD, sorted by card number; the search in the card number and the holder's name) or per
	 * store (view STORE, a head office: sorted by store code; the search in the store's code and name) that bought in the
	 * period, the store kept if any. {from, to, content, totalElements, totalPages, number, size, totals: {cards,
	 * tickets, publicAmount, paidAmount, discountAmount}} (the totals of every row the filters keep, never of the page).
	 */
	Map<String, Object> statement(Convention convention, ConventionStatementPeriod period, ConventionStatementQuery query);

	/**
	 * The tickets of the period (ConventionStatementTicketDTO, by completed date), each with its returns: one card's
	 * (card set), of the store kept if any (a head office); a store's whole (card null, a head office). {from, to,
	 * cardNumber, holderName, tickets, totals}; at a head office also the store's fields and the page's (totalElements,
	 * totalPages, number, size; the totals over every page).
	 */
	Map<String, Object> tickets(Convention convention, ConventionCard card, Long storeId, ConventionStatementPeriod period,
			int page, int size);

	/**
	 * Part B4, the Excel file: what the export is given, in this order: {@link #begin} once (before any row), every row
	 * of the statement ({@link #row}, the query's view, store and search, in the page's order, no page), then the
	 * tickets behind those rows ({@link #ticket}: by card number then date in the view by card, by store then date in
	 * the view by store); at most the limit of each.
	 */
	interface ExportSink {

		/**
		 * {@code headOffice}: the copies of a network (the store columns, the tickets without figures); {@code
		 * storeFilter}: the store kept ("CODE — Name"), null for every store; {@code totals}: the statement's
		 * (over every row, as the page's); {@code rows}, {@code tickets}: how many the filters give (more than the
		 * limit: the file is cut).
		 */
		void begin(boolean headOffice, String storeFilter, Map<String, Object> totals, long rows, long tickets);

		void row(ConventionStatementRowDTO row);

		/** A ticket with its card number and holder, its returns and its net. */
		void ticket(ConventionStatementTicketDTO ticket);
	}

	/**
	 * Part B4: the statement and its tickets given to the sink (the view, store and search of the query; its page
	 * unused), at most {@code limit} rows and {@code limit} tickets. The same refusals as {@link #statement}.
	 */
	void export(Convention convention, ConventionStatementPeriod period, ConventionStatementQuery query, int limit,
			ExportSink sink);

	/** Part B1's form: by card, every store. */
	default Map<String, Object> statement(Convention convention, ConventionStatementPeriod period, String search,
			int page, int size) {
		return statement(convention, period, ConventionStatementQuery.byCard(search, page, size));
	}

	/** Part B1's form: one card, every store, the first page. */
	default Map<String, Object> tickets(Convention convention, ConventionCard card, ConventionStatementPeriod period) {
		return tickets(convention, card, null, period, 0, ConventionStatementQuery.TICKETS_DEFAULT_SIZE);
	}
}
