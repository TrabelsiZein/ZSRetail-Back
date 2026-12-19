package com.digithink.zsretail.store.pendingticket;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.controller.AppConfigAPI;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.erp.api.GeneralSetupValueCheck;

/**
 * 3.9.1: the General setup switch PENDING_TICKETS_ENABLED ("Tickets en attente", a store row, on by default), read at each
 * use. Off, no ticket is put on hold nor saved again on hold, whoever asks; a ticket already on hold is still paid or
 * cancelled. Table management keeps each table as a pending ticket: the switch is not turned off there and, off all the
 * same (table management turned on later, in the installation's file), it reads as on. docs/modules/pending-tickets.md.
 */
@Component
public class PendingTickets implements GeneralSetupValueCheck {

	public static final String OFF = "PENDING_TICKETS_OFF";
	public static final String NEEDED_BY_TABLES = "PENDING_TICKETS_NEEDED_BY_TABLES";

	private final GeneralSetupRepository setups;
	private final Environment environment;

	public PendingTickets(GeneralSetupRepository setups, Environment environment) {
		this.setups = setups;
		this.environment = environment;
	}

	/** Whether a ticket may be put on hold, as GET /config gives it (AppConfigAPI.pendingTicketsEnabled, the same rule). */
	public boolean on() {
		return AppConfigAPI.pendingTicketsOn(
				setups.findByCode(AppConfigAPI.PENDING_TICKETS_ENABLED).map(GeneralSetup::getValeur).orElse(null),
				AppConfigAPI.tableManagementEnabled(environment));
	}

	/** Refuses (409 PENDING_TICKETS_OFF) while the switch is off; before anything is written. */
	public void requireOn() {
		if (!on()) {
			throw new PendingTicketsRefusal(OFF, "Pending tickets are turned off in this store: finish the sale or empty the"
					+ " cart.");
		}
	}

	@Override
	public void check(String code, String value) {
		if (AppConfigAPI.PENDING_TICKETS_ENABLED.equals(code) && !AppConfigAPI.pendingTicketsOn(value, false)
				&& AppConfigAPI.tableManagementEnabled(environment)) {
			throw new PendingTicketsRefusal(NEEDED_BY_TABLES, "Pending tickets cannot be turned off while table management is"
					+ " on: each open table is a pending ticket.");
		}
	}
}
