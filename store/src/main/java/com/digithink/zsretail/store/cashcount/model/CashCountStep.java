package com.digithink.zsretail.store.cashcount.model;

/** 3.11.0: when the cash was counted. */
public enum CashCountStep {
	/** At a change of cashier ("passation de caisse"). */
	CHANGE,
	/** By the cashier who closes the session. */
	CLOSING,
	/** By the responsible, at the final closing ("clôture"). */
	FINAL_CLOSING
}
