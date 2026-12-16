package com.digithink.zsretail.store.cashierchange.dto;

import com.digithink.zsretail.store.posaccess.PosAccessAnswer;

import lombok.Getter;
import lombok.Setter;

/** 3.9.0, "passation de caisse": the answer of POST /cashier-session/drawer/take. No toString: it carries a token. */
@Getter
@Setter
public class DrawerTaken {

	/** Who holds the drawer now: their fields and token as a login answers them; sameUser: they held it already. */
	private PosAccessAnswer login;
	/** When the token stops being accepted (milliseconds since 1970, UTC). */
	private long expiresAt;
	private Long sessionId;
	private String sessionNumber;
	private String posMachineName;
	/** Who held it before; null: nobody, or the same cashier. */
	private String previousCashierName;
	/** The POS machine whose drawer they held and gave up, its session waiting for a cashier; null: none. */
	private String releasedPosMachineName;
}
