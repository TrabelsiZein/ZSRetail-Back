package com.digithink.zsretail.store.exception;

import java.util.LinkedHashMap;
import java.util.Map;

import com.digithink.zsretail.core.exception.CodedRefusal;
import com.digithink.zsretail.store.service.MemberSaleCheck;

/**
 * 3.10.0, promotions for loyalty members, step B4: a ticket with a member price refused by MemberSaleCheck, nothing
 * written. Always 409, answered {error, code, params} (the front shows serverErrors.&lt;code&gt;). The codes:
 * <ul>
 * <li>MEMBER_SALE_NOT_QUALIFIED (reason: NO_MEMBER, LOYALTY_OFF, MEMBER_GONE, MEMBER_INACTIVE, LEVEL; promotionName,
 * memberName): the ticket carries a promotion for members its member may not have, or it has no member;</li>
 * <li>MEMBER_SALE_PRICE_CHANGED (promotionName, itemId for a line, sent, allowed): the member discount sent is larger
 * than the one the server computes now;</li>
 * <li>MEMBER_SALE_SPLIT: a table bill with a member price is not paid in parts.</li>
 * <li>3.12.0, topic 3, the same two for a progressive promotion, no member needed: PROMOTION_SALE_PRICE_CHANGED
 * (promotionName, itemId, sent, allowed) and PROMOTION_SALE_SPLIT (promotionName).</li>
 * </ul>
 * The till prices the ticket again and the sale goes on without the member price: never a blocked ticket. Not an
 * IllegalArgumentException nor an IllegalStateException: the sale endpoints answer those with the bare message.
 */
public class MemberSaleRefusal extends RuntimeException implements CodedRefusal {

	private static final long serialVersionUID = 1L;

	public static final int STATUS = 409;

	private final String code;
	private final Map<String, Object> params = new LinkedHashMap<>();
	/** What the ticket loses, for the event log; null: no event (no member, a price changed, traced at the save). */
	private transient MemberSaleCheck.Removed removed;

	public MemberSaleRefusal(String code, String message, Object... keysAndValues) {
		super(message);
		this.code = code;
		for (int i = 0; i + 1 < keysAndValues.length; i += 2) {
			if (keysAndValues[i + 1] != null) {
				params.put(String.valueOf(keysAndValues[i]), keysAndValues[i + 1]);
			}
		}
	}

	public MemberSaleRefusal removing(MemberSaleCheck.Removed removed) {
		this.removed = removed;
		return this;
	}

	public MemberSaleCheck.Removed getRemoved() {
		return removed;
	}

	@Override
	public String getCode() {
		return code;
	}

	@Override
	public Map<String, Object> getParams() {
		return params;
	}

	/** The answer's body: {error, code, params}. */
	public Map<String, Object> body() {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("error", getMessage());
		body.put("code", code);
		body.put("params", params);
		return body;
	}
}
