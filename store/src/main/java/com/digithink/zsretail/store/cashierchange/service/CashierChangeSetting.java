package com.digithink.zsretail.store.cashierchange.service;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.controller.AppConfigAPI;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.security.BadgeSignInSwitch;
import com.digithink.zsretail.store.cashierchange.CashierChangeCount;
import com.digithink.zsretail.store.cashierchange.CashierChangeMode;
import com.digithink.zsretail.store.posmachine.service.CashDrawerSetting;

/**
 * 3.9.0, "passation de caisse": the General setup choice CASHIER_CHANGE (a store row created by ZZDataInitializer, OFF by
 * default), read at each use: no row, a blank or unknown value is OFF, the behaviour of before.
 */
@Component
public class CashierChangeSetting implements BadgeSignInSwitch {

	private final GeneralSetupRepository setups;
	private final CashDrawerSetting drawer;

	public CashierChangeSetting(GeneralSetupRepository setups, CashDrawerSetting drawer) {
		this.setups = setups;
		this.drawer = drawer;
	}

	/** The choice as it is written. */
	public CashierChangeMode chosen() {
		return CashierChangeMode
				.of(setups.findByCode(AppConfigAPI.CASHIER_CHANGE).map(GeneralSetup::getValeur).orElse(null));
	}

	/**
	 * The choice as it applies: OFF while the drawer belongs to the cashier, whatever is written (General setup never
	 * leaves the two together, CashierChangeSettingCheck; a row changed by hand could).
	 */
	public CashierChangeMode mode() {
		CashierChangeMode chosen = chosen();
		return chosen == CashierChangeMode.OFF || !drawer.toPosMachine() ? CashierChangeMode.OFF : chosen;
	}

	/** Step 6: the count at a change of cashier as it is written (CASHIER_CHANGE_COUNT). */
	public CashierChangeCount chosenCount() {
		return CashierChangeCount
				.of(setups.findByCode(AppConfigAPI.CASHIER_CHANGE_COUNT).map(GeneralSetup::getValeur).orElse(null));
	}

	/** The count as it applies: NEVER while the change of cashier is off, whatever is written. */
	public CashierChangeCount count() {
		return mode() == CashierChangeMode.OFF ? CashierChangeCount.NEVER : chosenCount();
	}

	/** Step 4b: the badge at the login page goes with the change of cashier. */
	@Override
	public boolean badgeSignIn() {
		return mode() != CashierChangeMode.OFF;
	}
}
