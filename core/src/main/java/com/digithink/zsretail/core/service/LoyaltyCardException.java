package com.digithink.zsretail.core.service;

/**
 * 3.7.0, loyalty members step 2a: a loyalty card number refused (LoyaltyCardRefusal); LoyaltyAPI answers its status
 * with {error, code, params, field: cardNumber}.
 */
public class LoyaltyCardException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	private final transient LoyaltyCardRefusal refusal;

	public LoyaltyCardException(LoyaltyCardRefusal refusal) {
		super(refusal.getMessage());
		this.refusal = refusal;
	}

	public LoyaltyCardRefusal getRefusal() {
		return refusal;
	}
}
