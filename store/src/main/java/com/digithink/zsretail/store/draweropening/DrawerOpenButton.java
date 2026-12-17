package com.digithink.zsretail.store.draweropening;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.controller.AppConfigAPI;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.erp.api.GeneralSetupValueCheck;
import com.digithink.zsretail.store.posmachine.DrawerRuleException;

/**
 * 3.9.0: the General setup switch DRAWER_OPEN_BUTTON ("Bouton « Ouvrir le tiroir »", a store row, off by default), read at
 * each use. No opening without its event: the button exists only where the event log is written (eventlog.enabled), so the
 * switch is refused elsewhere and, written all the same, is off. docs/modules/drawer-opening.md.
 */
@Component
public class DrawerOpenButton implements GeneralSetupValueCheck {

	private final GeneralSetupRepository setups;
	private final ApplicationModeService mode;

	public DrawerOpenButton(GeneralSetupRepository setups, ApplicationModeService mode) {
		this.setups = setups;
		this.mode = mode;
	}

	/** The button as GET /config gives it (AppConfigAPI.drawerOpenButtonEnabled, the same rule). */
	public boolean on() {
		return mode.isEventLogEnabled() && isTrue(
				setups.findByCode(AppConfigAPI.DRAWER_OPEN_BUTTON).map(GeneralSetup::getValeur).orElse(null));
	}

	@Override
	public void check(String code, String value) {
		if (AppConfigAPI.DRAWER_OPEN_BUTTON.equals(code) && isTrue(value) && !mode.isEventLogEnabled()) {
			throw new DrawerRuleException("DRAWER_BUTTON_NEEDS_EVENT_LOG", "The button \"Open the drawer\" needs the event log"
					+ " (eventlog.enabled): each opening is recorded before it happens.");
		}
	}

	private static boolean isTrue(String value) {
		return value != null && "true".equalsIgnoreCase(value.trim());
	}
}
