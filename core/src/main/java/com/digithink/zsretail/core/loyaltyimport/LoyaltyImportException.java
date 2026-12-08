package com.digithink.zsretail.core.loyaltyimport;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 3.7.0, loyalty members step 2b: an import refused as a whole (the file, the right, another import running...): its
 * HTTP status, its code (the front's serverErrors.&lt;code&gt;; LoyaltyImportTexts in the three languages) and its values.
 */
public class LoyaltyImportException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public static final String EMPTY = "LOYALTY_IMPORT_EMPTY";
	public static final String NOT_XLSX = "LOYALTY_IMPORT_NOT_XLSX";
	public static final String NO_SHEET = "LOYALTY_IMPORT_NO_SHEET";
	public static final String HEADER = "LOYALTY_IMPORT_HEADER";
	public static final String TOO_BIG = "LOYALTY_IMPORT_TOO_BIG";
	public static final String TOO_MANY_ROWS = "LOYALTY_IMPORT_TOO_MANY_ROWS";
	public static final String BUSY = "LOYALTY_IMPORT_BUSY";
	public static final String FUNCTION_REQUIRED = "LOYALTY_IMPORT_FUNCTION_REQUIRED";
	public static final String FUNCTION_UNKNOWN = "LOYALTY_IMPORT_FUNCTION_UNKNOWN";
	public static final String FORBIDDEN = "LOYALTY_IMPORT_FORBIDDEN";
	public static final String RUN_NOT_FOUND = "LOYALTY_IMPORT_RUN_NOT_FOUND";
	public static final String FAILED = "LOYALTY_IMPORT_FAILED";

	private final int status;
	private final String code;
	private final Map<String, Object> params;

	public LoyaltyImportException(int status, String code, Map<String, Object> params) {
		super(LoyaltyImportTexts.text("en", code, params));
		this.status = status;
		this.code = code;
		this.params = params == null ? Collections.emptyMap() : Collections.unmodifiableMap(params);
	}

	private static Map<String, Object> params(Object... keyValues) {
		Map<String, Object> m = new LinkedHashMap<>();
		for (int i = 0; i + 1 < keyValues.length; i += 2) {
			m.put((String) keyValues[i], keyValues[i + 1]);
		}
		return m;
	}

	public static LoyaltyImportException empty() {
		return new LoyaltyImportException(400, EMPTY, null);
	}

	public static LoyaltyImportException notXlsx() {
		return new LoyaltyImportException(400, NOT_XLSX, null);
	}

	public static LoyaltyImportException noSheet() {
		return new LoyaltyImportException(400, NO_SHEET, params("sheet", LoyaltyImportFile.SHEET));
	}

	public static LoyaltyImportException header(int column, String expected, String found) {
		return new LoyaltyImportException(400, HEADER, params("column", column, "expected", expected, "found",
				found == null || found.isEmpty() ? "—" : found));
	}

	public static LoyaltyImportException tooBig() {
		return new LoyaltyImportException(400, TOO_BIG, params("maxMb", LoyaltyImportFile.MAX_BYTES / 1024 / 1024));
	}

	public static LoyaltyImportException tooManyRows() {
		return new LoyaltyImportException(400, TOO_MANY_ROWS, params("max", LoyaltyImportFile.MAX_ROWS));
	}

	public static LoyaltyImportException busy(long runId) {
		return new LoyaltyImportException(409, BUSY, params("run", runId));
	}

	public static LoyaltyImportException functionRequired() {
		return new LoyaltyImportException(400, FUNCTION_REQUIRED, null);
	}

	public static LoyaltyImportException functionUnknown(Long id) {
		return new LoyaltyImportException(400, FUNCTION_UNKNOWN, params("id", id));
	}

	public static LoyaltyImportException forbidden(String permission) {
		return new LoyaltyImportException(403, FORBIDDEN, params("permission", permission));
	}

	public static LoyaltyImportException runNotFound(long id) {
		return new LoyaltyImportException(404, RUN_NOT_FOUND, params("run", id));
	}

	public int getStatus() {
		return status;
	}

	public String getCode() {
		return code;
	}

	public Map<String, Object> getParams() {
		return params;
	}
}
