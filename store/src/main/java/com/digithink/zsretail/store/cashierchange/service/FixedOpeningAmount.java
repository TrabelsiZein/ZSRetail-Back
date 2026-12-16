package com.digithink.zsretail.store.cashierchange.service;

import java.math.BigDecimal;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.controller.AppConfigAPI;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.erp.api.GeneralSetupValueCheck;
import com.digithink.zsretail.store.cashierchange.CashierChangeMode;
import com.digithink.zsretail.store.posmachine.DrawerRuleException;

/**
 * 3.9.0, "passation de caisse" step 3: the General setup amount FIXED_OPENING_AMOUNT (a store row, empty by default),
 * proposed to an opening when the drawer's last clôture left nothing known in it. Only while the change of cashier is on:
 * off, the openings are proposed what they were in 3.8.0. Empty, or an amount above 0 to the millime
 * (FIXED_OPENING_AMOUNT_INVALID).
 */
@Component
public class FixedOpeningAmount implements GeneralSetupValueCheck {

	private final GeneralSetupRepository setups;
	private final CashierChangeSetting cashierChange;

	public FixedOpeningAmount(GeneralSetupRepository setups, CashierChangeSetting cashierChange) {
		this.setups = setups;
		this.cashierChange = cashierChange;
	}

	/** The amount to propose; empty: none set, not readable, or the change of cashier off. */
	public Optional<Double> amount() {
		if (cashierChange.mode() == CashierChangeMode.OFF) {
			return Optional.empty();
		}
		return Optional.ofNullable(parse(setups.findByCode(AppConfigAPI.FIXED_OPENING_AMOUNT).map(GeneralSetup::getValeur)
				.orElse(null))).map(BigDecimal::doubleValue);
	}

	@Override
	public void check(String code, String value) {
		if (AppConfigAPI.FIXED_OPENING_AMOUNT.equals(code) && value != null && !value.trim().isEmpty()
				&& parse(value) == null) {
			throw new DrawerRuleException("FIXED_OPENING_AMOUNT_INVALID", "The fixed opening amount is empty, or an amount"
					+ " above 0 with at most 3 decimals, not '" + value.trim() + "'.", "value", value.trim());
		}
	}

	private static BigDecimal parse(String value) {
		if (value == null || value.trim().isEmpty()) {
			return null;
		}
		try {
			BigDecimal amount = new BigDecimal(value.trim());
			return amount.signum() > 0 && amount.precision() - amount.scale() <= 9
					&& amount.stripTrailingZeros().scale() <= 3 ? amount : null;
		} catch (NumberFormatException e) {
			return null;
		}
	}
}
