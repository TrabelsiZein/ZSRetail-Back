package com.digithink.zsretail.store.transfer;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;

import com.digithink.zsretail.core.exception.CodedRefusal;

/**
 * 3.6.0, Réception transfert: a refusal of the /transfer-receptions API, answered {error: the English text, code,
 * params} with its HTTP status (the front shows serverErrors.&lt;code&gt; in the screen's language). The codes:
 * <ul>
 * <li>a scan refused (400): BARCODE_UNKNOWN, ITEM_NOT_ON_TRANSFER, LINE_FULL, UNIT_NOT_SCANNABLE;</li>
 * <li>the reception (409): RECEPTION_ALREADY_OPEN {id}, RECEPTION_NOT_OPEN {status}, TO_VERIFY, NOTHING_COUNTED,
 * TRANSFER_CHANGED, NOTHING_IN_TRANSIT; (404) RECEPTION_NOT_FOUND, LINE_NOT_FOUND, TRANSFER_NOT_FOUND; (400)
 * TRANSFER_NUMBER_REQUIRED;</li>
 * <li>the ERP: ERP_REFUSED (502, its own text), ERP_UNREACHABLE (503, nothing done); ERP_LOCATION_NOT_SET (409, 3.7.0:
 * the store's location, General Setup DEFAULT_LOCATION, not chosen; nothing read);</li>
 * <li>the user: TRANSFER_RECEPTION_FORBIDDEN (403).</li>
 * </ul>
 */
public class TransferReceptionException extends RuntimeException implements CodedRefusal {

	private static final long serialVersionUID = 1L;

	public static final String BARCODE_UNKNOWN = "BARCODE_UNKNOWN";
	public static final String ITEM_NOT_ON_TRANSFER = "ITEM_NOT_ON_TRANSFER";
	public static final String LINE_FULL = "LINE_FULL";
	public static final String UNIT_NOT_SCANNABLE = "UNIT_NOT_SCANNABLE";
	public static final String RECEPTION_ALREADY_OPEN = "RECEPTION_ALREADY_OPEN";
	public static final String RECEPTION_NOT_OPEN = "RECEPTION_NOT_OPEN";
	public static final String TO_VERIFY = "TO_VERIFY";
	public static final String NOTHING_COUNTED = "NOTHING_COUNTED";
	public static final String TRANSFER_CHANGED = "TRANSFER_CHANGED";
	public static final String NOTHING_IN_TRANSIT = "NOTHING_IN_TRANSIT";
	public static final String RECEPTION_NOT_FOUND = "RECEPTION_NOT_FOUND";
	public static final String LINE_NOT_FOUND = "LINE_NOT_FOUND";
	public static final String TRANSFER_NOT_FOUND = "TRANSFER_NOT_FOUND";
	public static final String TRANSFER_NUMBER_REQUIRED = "TRANSFER_NUMBER_REQUIRED";
	public static final String INVALID_FILTER = "INVALID_FILTER";
	public static final String NOT_TO_VERIFY = "NOT_TO_VERIFY";
	public static final String VALIDATION_RUNNING = "VALIDATION_RUNNING";
	public static final String ERP_REFUSED = "ERP_REFUSED";
	public static final String ERP_UNREACHABLE = "ERP_UNREACHABLE";
	public static final String ERP_LOCATION_NOT_SET = "ERP_LOCATION_NOT_SET";
	public static final String FORBIDDEN = "TRANSFER_RECEPTION_FORBIDDEN";
	/** last_error_code only, never a refusal: a verification found nothing received in the ERP (validate again). */
	public static final String NOT_RECEIVED = "NOT_RECEIVED";
	/** last_error_code only: a verification found the ERP's received quantities different from the count. */
	public static final String RECEIVED_DIFFERENTLY = "RECEIVED_DIFFERENTLY";

	private final HttpStatus status;
	private final String code;
	private final Map<String, Object> params = new LinkedHashMap<>();

	public TransferReceptionException(HttpStatus status, String code, String message, Object... keysAndValues) {
		super(message);
		this.status = status;
		this.code = code;
		for (int i = 0; i + 1 < keysAndValues.length; i += 2) {
			params.put(String.valueOf(keysAndValues[i]), keysAndValues[i + 1]);
		}
	}

	/** A scan refused: 400. */
	public static TransferReceptionException scan(String code, String message, Object... keysAndValues) {
		return new TransferReceptionException(HttpStatus.BAD_REQUEST, code, message, keysAndValues);
	}

	/** The reception's state does not allow it: 409. */
	public static TransferReceptionException conflict(String code, String message, Object... keysAndValues) {
		return new TransferReceptionException(HttpStatus.CONFLICT, code, message, keysAndValues);
	}

	public static TransferReceptionException notFound(String code, String message, Object... keysAndValues) {
		return new TransferReceptionException(HttpStatus.NOT_FOUND, code, message, keysAndValues);
	}

	public HttpStatus getStatus() {
		return status;
	}

	@Override
	public String getCode() {
		return code;
	}

	@Override
	public Map<String, Object> getParams() {
		return params;
	}

	/** The body: {error, code, params}. */
	public Map<String, Object> body() {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("error", getMessage());
		body.put("code", code);
		body.put("params", params);
		return body;
	}
}
