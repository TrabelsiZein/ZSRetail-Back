package com.digithink.zsretail.core.service;

import java.util.List;

import com.digithink.zsretail.core.dto.CashDenominationDTO;

/**
 * 3.11.0, cash counted by notes and coins (docs/modules/cash-count.md): the store's active notes and coins, seen from core
 * (GET /config's cashDenominations). One bean on a store (store.cashcount.service.CashDenominations); none on a head office.
 */
public interface ActiveCashDenominations {

	/** In the order of the list. */
	List<CashDenominationDTO> activeDenominations();
}
