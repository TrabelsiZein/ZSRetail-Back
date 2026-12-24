package com.digithink.zsretail.core.config;

/**
 * 3.12.0: the number of the POS page, apart from the product's version. The page says its own (ZSRetail-Front
 * src/libs/page-number.js, PAGE_NUMBER) with each sale, hold and update; a page without a number or below {@link #MINIMUM} is
 * refused by the store (PosPageGuard), a higher number passes. GET /config gives the minimum to the page (posPageMinimum).
 * <p>
 * Both numbers are raised by hand, together, only when an older page would give wrong prices or save wrong data
 * (docs/deploy-note.md). A normal correction of the front alone or of the back end alone changes neither and blocks nobody.
 */
public final class PosPageNumber {

	/** 1: 3.12.0, the best price between promotions (a page of 3.11.0 says no number). */
	public static final int MINIMUM = 1;

	public static final String HEADER = "X-Pos-Page-Number";

	private PosPageNumber() {
	}

	/** The number a page said; 0 when it said none, or not a whole number. */
	public static int read(String header) {
		String text = header == null ? "" : header.trim();
		return text.matches("[0-9]{1,9}") ? Integer.parseInt(text) : 0;
	}
}
