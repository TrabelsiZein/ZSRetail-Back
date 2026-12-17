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
	 * 3.9.0, "passation de caisse": the drawer of this PC, what its opening page (step 3) and its till screens (step 4a)
	 * show; null (not sent) while the change of cashier is off: the screens are then those of before.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Opening opening;

	public TillPosMachine(String drawerOwner, String address, String posMachineName, boolean blocked) {
		this(drawerOwner, address, posMachineName, blocked, null);
	}

	/** The POS machine of this PC, its open session and who holds its drawer. */
	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Opening {

		/** The user's role holds write:open-machine-session: he may open from here. */
		private boolean allowed;
		/** The active POS machine registered at this address; null when none. */
		private String posMachineName;
		/** Its open session; null without one. */
		private Long sessionId;
		/** The number of its open session; null without one. */
		private String sessionNumber;
		/** Who holds its drawer, sent back by the next taking (holderId); null without a session, or while it waits for a cashier. */
		private Long cashierId;
		private String cashierName;
		/** Step 4a: the user of the request holds it; false on the screen of a cashier who no longer does. */
		private boolean mine;
		/** Step 6: whether who gives up the drawer counts it (CashierChangeCount): "NEVER", "OPTIONAL" or "MANDATORY". */
		private String count;
	}
}
