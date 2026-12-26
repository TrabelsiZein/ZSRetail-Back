package com.digithink.zsretail.core.service;

import java.time.LocalDateTime;

import com.digithink.zsretail.core.model.UserAccount;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 3.13.0: the open cashier session a user holds, asked before the user is switched off (UserAccountAPI), a warning and never a
 * block. Only a store has one (store.cashierchange.service.HeldSessionOfUser); a head office has no such bean: nothing is asked there.
 */
public interface OpenSessionOfUser {

	/** The OPENED session whose drawer this user holds; null: none. */
	Held heldBy(UserAccount user);

	@Getter
	@AllArgsConstructor
	final class Held {
		private final Long sessionId;
		private final String sessionNumber;
		private final LocalDateTime openedAt;
		/** The name of its POS machine; null: a session opened on a PC that is not registered. */
		private final String posMachine;
		/** "Passation de caisse" is on: another cashier may take the drawer, then close the session. Else nobody but its user closes it. */
		private final boolean drawerTakeable;
		/** The drawer belongs to the POS machine: no other session opens on it while this one is open. */
		private final boolean machineHeld;
	}
}
