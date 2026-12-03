package com.digithink.zsretail.core.convention.service;

import java.util.Map;

import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;

/**
 * 3.6.0, conventions step 5 (docs/modules/conventions.md, "The Relevé"): where a convention's statement is read. A store
 * reads its own tickets (part B1, store.service.ConventionStatement); a head office the ticket and return copies of its
 * stores (part B3). ConventionAPI answers 404 CONVENTION_STATEMENT_UNAVAILABLE where no source exists.
 * <p>
 * The figures, everywhere: a counted line is a line with a convention amount (the fiscal stamp never); public = its
 * quantity x its unit price TTC; paid = its TTC x the ticket's factor (the ticket discount; points, vouchers and meal
 * tickets are payments); discount = public - paid; each rounded to the millime per ticket and per return; net of the
 * returns, which go back to the period of the sale. Tickets = the limits' uses (convention_use = 1).
 */
public interface ConventionStatementSource {

	/**
	 * One row per card that bought in the period (ConventionStatementRowDTO), sorted by card number; {@code search} in
	 * the card number and the holder's name (contained, case ignored). {from, to, content, totalElements, totalPages,
	 * number, size, totals: {cards, tickets, publicAmount, paidAmount, discountAmount}} (the totals of every row the
	 * search keeps).
	 */
	Map<String, Object> statement(Convention convention, ConventionStatementPeriod period, String search, int page,
			int size);

	/**
	 * The tickets of one card in the period (ConventionStatementTicketDTO, by completed date), each with its returns:
	 * {from, to, cardNumber, holderName, tickets, totals}.
	 */
	Map<String, Object> tickets(Convention convention, ConventionCard card, ConventionStatementPeriod period);
}
