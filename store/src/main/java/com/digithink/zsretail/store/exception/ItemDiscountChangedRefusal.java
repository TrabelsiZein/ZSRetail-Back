package com.digithink.zsretail.store.exception;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.digithink.zsretail.core.exception.CodedRefusal;
import com.digithink.zsretail.core.model.SalesHeader;

/**
 * 3.12.0 (ZEN): a ticket whose lines carry more than their item's discount of now (lowered or stopped while the cart was
 * open), or less (raised or started), refused by TillRightsGuard, nothing written, no right asked. 409 {error, code, params}, as {@link MemberSaleRefusal}:
 * the till prices the ticket again. params.lines: one entry per such line, {lineIndex, itemId, itemCode, itemName, sent, now},
 * the last two percentages (sent 0: none; now 0: no discount any more), and raised: true when sent is the lower. Not an IllegalArgumentException nor an IllegalStateException: the
 * sale endpoints answer those with the bare message.
 */
public class ItemDiscountChangedRefusal extends RuntimeException implements CodedRefusal {

	private static final long serialVersionUID = 1L;

	public static final int STATUS = 409;
	public static final String CODE = "ITEM_DISCOUNT_CHANGED";

	private final transient Map<String, Object> params = new LinkedHashMap<>();
	/** The held ticket, for the event of the refusal; null for a new one. */
	private transient SalesHeader ticket;

	public ItemDiscountChangedRefusal(List<Map<String, Object>> lines, SalesHeader ticket) {
		this(lines);
		this.ticket = ticket;
	}

	public ItemDiscountChangedRefusal(List<Map<String, Object>> lines) {
		super("The discount of an item has changed on " + lines.size() + " line(s): the ticket must be priced again.");
		params.put("lines", lines);
	}

	@Override
	public String getCode() {
		return CODE;
	}

	@Override
	public Map<String, Object> getParams() {
		return params;
	}

	public SalesHeader getTicket() {
		return ticket;
	}

	/** The answer's body: {error, code, params}. */
	public Map<String, Object> body() {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("error", getMessage());
		body.put("code", CODE);
		body.put("params", params);
		return body;
	}
}
