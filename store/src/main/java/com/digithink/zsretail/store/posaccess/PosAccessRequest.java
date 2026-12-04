package com.digithink.zsretail.store.posaccess;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 3.6.0, "Gestion" from a POS machine: the body of POST /pos-access. No toString (no @Data): the password and the badge
 * code must never reach a log.
 */
@Getter
@Setter
@NoArgsConstructor
public class PosAccessRequest {

	/** PASSWORD or BADGE. */
	private String mode;

	/** PASSWORD: the login of who enters; blank or absent: the POS machine's own user. */
	private String username;

	/** PASSWORD: the password of who enters. */
	private String password;

	/** BADGE (step B3): the code read on the badge of who enters. */
	private String badgeCode;

	/** A password body. */
	public PosAccessRequest(String mode, String username, String password) {
		this.mode = mode;
		this.username = username;
		this.password = password;
	}

	/** A badge body. */
	public static PosAccessRequest badge(String badgeCode) {
		PosAccessRequest request = new PosAccessRequest();
		request.setMode(PosAccessService.MODE_BADGE);
		request.setBadgeCode(badgeCode);
		return request;
	}
}
