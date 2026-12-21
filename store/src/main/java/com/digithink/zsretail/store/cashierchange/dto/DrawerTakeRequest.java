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
	/**
	 * Step 6: the cash counted, by the cashier who holds the drawer from their own screen, else by who takes it in their
	 * place; null: not counted.
	 */
	private Double countedCash;
	/**
	 * 3.11.0: the notes and coins of countedCash, as sent, [{type: NOTE | COIN, value, quantity}]; null: none
	 * (CashCountDetails.check).
	 */
	private Object cashCountDetail;
	/** Who takes the drawer chooses not to do the count due (DRAWER_COUNT_DUE, skippable). */
	private boolean countSkipped;
	/** "Le caissier est absent": the holder is not there, who takes the drawer counts for them. */
	private boolean holderAbsent;
}
