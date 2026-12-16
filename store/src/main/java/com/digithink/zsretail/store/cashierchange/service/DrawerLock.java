package com.digithink.zsretail.store.cashierchange.service;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.controller.AppConfigAPI;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;

/**
 * 3.9.0, "passation de caisse" step 4a: one at a time, for the store: every opening of a session, every taking and every
 * leaving of a drawer. The row CASHIER_CHANGE of general_setup is locked until the transaction ends (its readers do not
 * wait). Taken first, before any session's row: two openings never get the same number, a cashier never holds two
 * drawers, and two takings never wait for each other's session.
 */
@Component
public class DrawerLock {

	private final GeneralSetupRepository setups;

	public DrawerLock(GeneralSetupRepository setups) {
		this.setups = setups;
	}

	/** Called inside the action's transaction. Nothing without the row (a database not at 3.9.0 yet). */
	public void lock() {
		setups.findByCode(AppConfigAPI.CASHIER_CHANGE).ifPresent(row -> setups.findByIdForUpdate(row.getId()));
	}
}
