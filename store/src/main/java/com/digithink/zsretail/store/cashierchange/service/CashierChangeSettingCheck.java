package com.digithink.zsretail.store.cashierchange.service;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.controller.AppConfigAPI;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.erp.api.GeneralSetupValueCheck;
import com.digithink.zsretail.store.cashierchange.CashierChangeCount;
import com.digithink.zsretail.store.cashierchange.CashierChangeMode;
import com.digithink.zsretail.store.posmachine.DrawerOwner;
import com.digithink.zsretail.store.posmachine.DrawerRuleException;
import com.digithink.zsretail.store.posmachine.service.CashDrawerSetting;

/**
 * 3.9.0, "passation de caisse": the rules of the General setup choice CASHIER_CHANGE, and the one it puts on the drawer's
 * owner. Each refusal a DrawerRuleException, answered 400 by General setup with its code:
 * <ul>
 * <li>OFF or WITHOUT_COUNT: CASHIER_CHANGE_INVALID;</li>
 * <li>turned on only while the drawer belongs to the POS machine: CASHIER_CHANGE_NEEDS_POS_MACHINE;</li>
 * <li>not changed, either way, while a session is open: CASHIER_CHANGE_SESSIONS_OPEN;</li>
 * <li>the drawer not given back to the cashier while it is on: CASH_DRAWER_OWNER_CASHIER_CHANGE_ON.</li>
 * </ul>
 * And of CASHIER_CHANGE_COUNT (step 6): NEVER, OPTIONAL or MANDATORY (CASHIER_CHANGE_COUNT_INVALID), not changed while a
 * session is open (CASHIER_CHANGE_COUNT_SESSIONS_OPEN). It may be written while the change of cashier is off, where it
 * does nothing: General setup saves its rows one by one.
 * <p>
 * Saving the value a setting has is never refused.
 */
@Component
public class CashierChangeSettingCheck implements GeneralSetupValueCheck {

	private final CashierChangeSetting setting;
	private final CashDrawerSetting drawer;
	private final CashierSessionRepository sessions;

	public CashierChangeSettingCheck(CashierChangeSetting setting, CashDrawerSetting drawer,
			CashierSessionRepository sessions) {
		this.setting = setting;
		this.drawer = drawer;
		this.sessions = sessions;
	}

	@Override
	public void check(String code, String value) {
		if (AppConfigAPI.CASHIER_CHANGE.equals(code)) {
			checkChoice(value);
		} else if (AppConfigAPI.CASHIER_CHANGE_COUNT.equals(code)) {
			checkCount(value);
		} else if (AppConfigAPI.CASH_DRAWER_OWNER.equals(code)) {
			checkDrawerOwner(value);
		}
	}

	private void checkChoice(String value) {
		CashierChangeMode wanted = CashierChangeMode.parse(value);
		if (wanted == null) {
			String shown = value == null ? "" : value.trim();
			throw new DrawerRuleException("CASHIER_CHANGE_INVALID",
					"'" + shown + "' is not a choice: " + CashierChangeMode.OPTIONS.replace(",", " or ") + ".", "value", shown);
		}
		if (setting.chosen() == wanted) {
			return;
		}
		if (wanted != CashierChangeMode.OFF && !drawer.toPosMachine()) {
			throw new DrawerRuleException("CASHIER_CHANGE_NEEDS_POS_MACHINE", "The change of cashier can be turned on only when"
					+ " the cash drawer belongs to the POS machine: choose it first.");
		}
		long open = sessions.countByStatus(SessionStatus.OPENED);
		if (open > 0) {
			throw new DrawerRuleException("CASHIER_CHANGE_SESSIONS_OPEN", "The change of cashier cannot be turned on or off"
					+ " while a session is open (" + open + " open): close every session first.", "count", open);
		}
	}

	private void checkCount(String value) {
		CashierChangeCount wanted = CashierChangeCount.parse(value);
		if (wanted == null) {
			String shown = value == null ? "" : value.trim();
			throw new DrawerRuleException("CASHIER_CHANGE_COUNT_INVALID", "'" + shown + "' is not a choice: "
					+ CashierChangeCount.OPTIONS.replace(",", ", ") + ".", "value", shown);
		}
		if (setting.chosenCount() == wanted) {
			return;
		}
		long open = sessions.countByStatus(SessionStatus.OPENED);
		if (open > 0) {
			throw new DrawerRuleException("CASHIER_CHANGE_COUNT_SESSIONS_OPEN", "The count at a change of cashier cannot be"
					+ " changed while a session is open (" + open + " open): close every session first.", "count", open);
		}
	}

	/** The other values and the open sessions are CashDrawerSettingCheck's. */
	private void checkDrawerOwner(String value) {
		if (value != null && DrawerOwner.CASHIER.name().equalsIgnoreCase(value.trim()) && drawer.toPosMachine()
				&& setting.chosen() != CashierChangeMode.OFF) {
			throw new DrawerRuleException("CASH_DRAWER_OWNER_CASHIER_CHANGE_ON", "The cash drawer cannot be given back to the"
					+ " cashier while the change of cashier is on: turn it off first.");
		}
	}
}
