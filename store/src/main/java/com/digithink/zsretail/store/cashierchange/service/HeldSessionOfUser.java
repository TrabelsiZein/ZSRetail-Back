package com.digithink.zsretail.store.cashierchange.service;

import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.service.OpenSessionOfUser;
import com.digithink.zsretail.store.cashierchange.CashierChangeMode;
import com.digithink.zsretail.store.posmachine.DrawerOwner;
import com.digithink.zsretail.store.posmachine.service.SessionPosMachineService;

/**
 * 3.13.0: the open session of a user, and what becomes of it once they are switched off (docs/modules/sign-in.md, "Switching off
 * a user who has an open session"): the rules of {@link DrawerHolders} (who may take the drawer, who closes) and of
 * {@link SessionPosMachineService} (one open session per POS machine), read here, never written.
 */
@Component
public class HeldSessionOfUser implements OpenSessionOfUser {

	private final CashierSessionRepository sessions;
	private final SessionPosMachineService machines;
	private final CashierChangeSetting change;

	public HeldSessionOfUser(CashierSessionRepository sessions, SessionPosMachineService machines, CashierChangeSetting change) {
		this.sessions = sessions;
		this.machines = machines;
		this.change = change;
	}

	@Override
	@Transactional(readOnly = true)
	public Held heldBy(UserAccount user) {
		if (user == null || user.getId() == null) {
			return null;
		}
		List<CashierSession> held = sessions.findAllHeldBy(user, SessionStatus.OPENED);
		if (held.isEmpty()) {
			return null;
		}
		CashierSession session = held.get(0);
		String machine = machines.nameOf(session.getId());
		return new Held(session.getId(), session.getSessionNumber(), session.getOpenedAt(), machine,
				machine != null && change.mode() != CashierChangeMode.OFF,
				machine != null && machines.drawerOwner() == DrawerOwner.POS_MACHINE);
	}
}
