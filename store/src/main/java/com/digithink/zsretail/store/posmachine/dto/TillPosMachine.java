package com.digithink.zsretail.store.posmachine.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.2.0, POS machines step 2, part B: GET /cashier-session/current/pos-machine, what the till reads when its screens open
 * (the POS screen, payment, returns): who the drawer belongs to, the address the back end sees for this PC, the POS
 * machine of the user's open session (null without one) and whether this PC is refused selling, holding and returning for
 * it (rule 3: the drawer of the POS machine and another address).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class TillPosMachine {

	/** "CASHIER" or "POS_MACHINE". */
	private String drawerOwner;
	/** The request's address, normalised; null when it cannot be read. */
	private String address;
	/** The POS machine of the user's open session; null without a session or a machine. */
	private String posMachineName;
	/** True when this PC may not sell, hold or return for the open session (the till shows why and greys them). */
	private boolean blocked;

	/**
	 * 3.9.0, "passation de caisse" step 3: what the opening page of this PC shows; null (not sent) while the change of
	 * cashier is off: the page is then the one of before.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Opening opening;

	public TillPosMachine(String drawerOwner, String address, String posMachineName, boolean blocked) {
		this(drawerOwner, address, posMachineName, blocked, null);
	}

	/** The POS machine of this PC and its open session, for a user who has none. */
	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Opening {

		/** The user's role holds write:open-machine-session: he may open from here. */
		private boolean allowed;
		/** The active POS machine registered at this address; null when none. */
		private String posMachineName;
		/** The number of its open session; null without one. */
		private String sessionNumber;
		/** Who holds its drawer; null without a session, or while it waits for a cashier. */
		private String cashierName;
	}
}
