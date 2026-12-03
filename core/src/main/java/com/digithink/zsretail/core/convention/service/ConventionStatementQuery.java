package com.digithink.zsretail.core.convention.service;

import java.util.Locale;

import org.springframework.http.HttpStatus;

import com.digithink.zsretail.core.convention.ConventionException;

/**
 * 3.6.0, conventions step 5, part B3 (docs/modules/conventions.md, "The Relevé at the head office (part B3)"): what a
 * statement is asked for besides its convention and period: the view (one row per card, or per store), the store kept
 * (none: every store), the search, the page. A store answers the view by card of its own tickets only: the view by
 * store and a store filter are refused there (400 {@value #HEAD_OFFICE_ONLY}). An unknown view: 400
 * {@value #VIEW_INVALID}.
 */
public final class ConventionStatementQuery {

	public enum View {
		CARD, STORE
	}

	public static final String VIEW_INVALID = "CONVENTION_STATEMENT_VIEW_INVALID";
	public static final String HEAD_OFFICE_ONLY = "CONVENTION_STATEMENT_HEAD_OFFICE_ONLY";

	/** The rows of a page: 20 by default, at most 100. */
	public static final int DEFAULT_SIZE = 20;
	public static final int MAX_SIZE = 100;
	/** The tickets behind a row, paged at the head office: 50 by default, at most 200. */
	public static final int TICKETS_DEFAULT_SIZE = 50;
	public static final int TICKETS_MAX_SIZE = 200;

	private final View view;
	private final Long storeId;
	private final String search;
	private final int page;
	private final int size;

	private ConventionStatementQuery(View view, Long storeId, String search, int page, int size) {
		this.view = view;
		this.storeId = storeId;
		this.search = search == null || search.trim().isEmpty() ? null : search.trim();
		this.page = Math.max(0, page);
		this.size = Math.max(1, Math.min(size, MAX_SIZE));
	}

	/** The query asked: view "card" (the default, also blank) or "store", case ignored. */
	public static ConventionStatementQuery of(String view, Long storeId, String search, int page, int size) {
		View v = View.CARD;
		if (view != null && !view.trim().isEmpty()) {
			try {
				v = View.valueOf(view.trim().toUpperCase(Locale.ROOT));
			} catch (IllegalArgumentException e) {
				throw new ConventionException(HttpStatus.BAD_REQUEST.value(), VIEW_INVALID,
						"view is card or store: " + view, "view", view);
			}
		}
		return new ConventionStatementQuery(v, storeId, search, page, size);
	}

	/** By card, every store (the store's own statement). */
	public static ConventionStatementQuery byCard(String search, int page, int size) {
		return new ConventionStatementQuery(View.CARD, null, search, page, size);
	}

	/** A store's refusal of what only a head office answers (the view by store, a store filter). */
	public static ConventionException headOfficeOnly(String what) {
		return new ConventionException(HttpStatus.BAD_REQUEST.value(), HEAD_OFFICE_ONLY,
				what + ": a head office's statement only", "field", what);
	}

	/** The tickets' page size asked, within 1 and {@value #TICKETS_MAX_SIZE}. */
	public static int ticketsSize(int size) {
		return Math.max(1, Math.min(size, TICKETS_MAX_SIZE));
	}

	public View getView() {
		return view;
	}

	/** The store kept; null: every store. */
	public Long getStoreId() {
		return storeId;
	}

	/** Trimmed; null when blank. */
	public String getSearch() {
		return search;
	}

	public int getPage() {
		return page;
	}

	public int getSize() {
		return size;
	}
}
