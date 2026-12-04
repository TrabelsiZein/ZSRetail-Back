package com.digithink.zsretail.store.locationstock;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;

import com.digithink.zsretail.core.exception.CodedRefusal;

/**
 * 3.6.0, stock in all locations: a refusal of GET /location-stock/{itemId}, answered {error: the English text, code,
 * params} with its HTTP status (the front shows serverErrors.&lt;code&gt; in the screen's language). The codes:
 * <ul>
 * <li>LOCATION_STOCK_OFF (404): locationstock.enabled is not true on this store;</li>
 * <li>ITEM_NOT_FOUND (404): no item of that id;</li>
 * <li>LOCATION_STOCK_PACK (409): a pack has no stock of its own;</li>
 * <li>LOCATION_STOCK_NO_ITEM_NO (409): the item has no number the ERP knows (no code, no ERP id);</li>
 * <li>LOCATION_STOCK_ERP_UNREACHABLE (503): the ERP not reached or no answer in time;</li>
 * <li>LOCATION_STOCK_ERP_REFUSED (502): the ERP answered with an error ({message}: its text as the connector gives
 * it).</li>
 * </ul>
 */
public class LocationStockException extends RuntimeException implements CodedRefusal {

	private static final long serialVersionUID = 1L;

	public static final String OFF = "LOCATION_STOCK_OFF";
	public static final String ITEM_NOT_FOUND = "ITEM_NOT_FOUND";
	public static final String PACK = "LOCATION_STOCK_PACK";
	public static final String NO_ITEM_NO = "LOCATION_STOCK_NO_ITEM_NO";
	public static final String ERP_UNREACHABLE = "LOCATION_STOCK_ERP_UNREACHABLE";
	public static final String ERP_REFUSED = "LOCATION_STOCK_ERP_REFUSED";

	private final HttpStatus status;
	private final String code;
	private final Map<String, Object> params = new LinkedHashMap<>();

	public LocationStockException(HttpStatus status, String code, String message, Object... keysAndValues) {
		super(message);
		this.status = status;
		this.code = code;
		for (int i = 0; i + 1 < keysAndValues.length; i += 2) {
			params.put(String.valueOf(keysAndValues[i]), keysAndValues[i + 1]);
		}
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
