package com.digithink.zsretail.core.utils;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 3.14.0, the Excel files of the lists (docs/modules/list-exports.md): the rows of one file at most. Above it no file is
 * made: a file cut without a word would be read as the whole list. The page says how many rows the filters give.
 */
public final class ExportLimit {

	/** Written by the browser in about 10 s; an Excel sheet stops at 1,048,576. */
	public static final int MAX_ROWS = 50_000;

	public static final String TOO_MANY_ROWS = "EXPORT_TOO_MANY_ROWS";

	private ExportLimit() {
	}

	/** Call it with the count, before the rows are read. */
	public static void check(long rows, int max) {
		if (rows > max) {
			throw new TooManyRows(rows, max);
		}
	}

	/** Answered 409 {error, code, params: {total, max}}. */
	public static final class TooManyRows extends RuntimeException {

		private static final long serialVersionUID = 1L;

		private final long total;
		private final int max;

		TooManyRows(long total, int max) {
			super(total + " rows for these filters, " + max + " at most in one file: choose a shorter period or other filters.");
			this.total = total;
			this.max = max;
		}

		public Map<String, Object> body() {
			Map<String, Object> params = new LinkedHashMap<>();
			params.put("total", total);
			params.put("max", max);
			Map<String, Object> body = new LinkedHashMap<>();
			body.put("error", getMessage());
			body.put("code", TOO_MANY_ROWS);
			body.put("params", params);
			return body;
		}
	}
}
