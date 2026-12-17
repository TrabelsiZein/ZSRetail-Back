package com.digithink.zsretail.store.cashierchange.dto;

import com.digithink.zsretail.store.posaccess.PosAccessAnswer;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 3.9.0, "passation de caisse": the answer of POST /login/badge, the fields of a login and, when the sign-in also took the
 * drawer of this POS machine, {@code drawer}. No toString: it carries a token.
 */
@Getter
@AllArgsConstructor
public class BadgeSignedIn {

	@JsonUnwrapped
	private final PosAccessAnswer login;
	/** The drawer taken by this sign-in; null: none was waiting here, or its count is due. */
	private final Drawer drawer;
	/**
	 * Step 6: the waiting drawer NOT taken, its cash to count first: the page asks the count and sends POST
	 * /cashier-session/drawer/take with the badge it just read. Not sent when no count is due.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private final CountDue countDue;

	@Getter
	@AllArgsConstructor
	public static class CountDue {

		private final Long sessionId;
		private final String sessionNumber;
		private final String posMachineName;
		/** The cashier before, who could not count and carries the difference. */
		private final String cashierName;
		/** They may take the drawer without counting (countSkipped). */
		private final boolean skippable;
	}

	@Getter
	@AllArgsConstructor
	public static class Drawer {

		private final Long sessionId;
		private final String sessionNumber;
		private final String posMachineName;
		/** The POS machine whose drawer they held and gave up, its session waiting for a cashier; null: none. */
		private final String releasedPosMachineName;
	}
}
