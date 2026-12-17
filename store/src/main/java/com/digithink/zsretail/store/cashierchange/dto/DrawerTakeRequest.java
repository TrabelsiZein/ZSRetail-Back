package com.digithink.zsretail.store.cashierchange.dto;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 3.9.0, "passation de caisse": the body of POST /cashier-session/drawer/take. No toString (no @Data): the password and
 * the badge's code must never reach a log.
 */
@Getter
@Setter
@NoArgsConstructor
public class DrawerTakeRequest {

	/** BADGE or PASSWORD. */
	private String mode;
	/** PASSWORD: the login and the password of who takes the drawer. */
	private String username;
	private String password;
	/** BADGE: the code read on their badge. */
	private String badgeCode;
	/** The open session the screen shows. */
	private Long sessionId;
	/** Who the screen says holds the drawer; null: nobody. */
	private Long holderId;
	/** Step 6: the cash the cashier who holds the drawer counted, from their own screen; null: not counted. */
	private Double countedCash;
}
