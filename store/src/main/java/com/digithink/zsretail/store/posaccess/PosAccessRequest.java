package com.digithink.zsretail.store.posaccess;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 3.6.0, "Gestion" from a POS machine: the body of POST /pos-access. No toString (no @Data): the password must never
 * reach a log.
 */
@Getter
@Setter
@NoArgsConstructor
public class PosAccessRequest {

	/** PASSWORD (the badge comes with step B3). */
	private String mode;

	/** The login of who enters; blank or absent: the POS machine's own user. */
	private String username;

	private String password;

	public PosAccessRequest(String mode, String username, String password) {
		this.mode = mode;
		this.username = username;
		this.password = password;
	}
}
