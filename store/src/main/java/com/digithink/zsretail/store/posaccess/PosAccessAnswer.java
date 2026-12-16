package com.digithink.zsretail.store.posaccess;

import java.util.HashSet;
import java.util.Set;

import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.UserAccount;

import lombok.Getter;
import lombok.Setter;

/**
 * 3.6.0, "Gestion" from a POS machine: the answer of POST /pos-access when the access is given. The user's fields are
 * the login's (fullName, token, permissions, appRoleId, appRoleName, appRoleLabel, isPosRole) plus his login, so that
 * the front stores them as it stores a login. No toString: it carries a token.
 */
@Getter
@Setter
public class PosAccessAnswer {

	/**
	 * true: who entered is the POS machine's own user (the "Retour à l'administration" of before: the token is a
	 * login's and replaces his); false: someone else, a visit ({@link #visit} says its terms, the token is the visit's
	 * and is kept beside the POS machine's login, never in its place).
	 */
	private boolean sameUser;

	private String token;
	private String username;
	private String fullName;
	private Set<String> permissions;
	private Long appRoleId;
	private String appRoleName;
	private String appRoleLabel;
	private Boolean isPosRole;

	/** The user's fields, as the login answers them; {@code token} null: none is given. */
	public static PosAccessAnswer of(UserAccount user, String token) {
		PosAccessAnswer answer = new PosAccessAnswer();
		answer.setToken(token);
		answer.setUsername(user.getUsername());
		answer.setFullName(user.getFullName());
		AppRole role = user.getAppRole();
		if (role != null) {
			answer.setPermissions(role.getPermissions() != null ? new HashSet<>(role.getPermissions()) : new HashSet<>());
			answer.setAppRoleId(role.getId());
			answer.setAppRoleName(role.getName());
			answer.setAppRoleLabel(role.getLabel());
			answer.setIsPosRole(role.getIsPosRole());
		} else {
			answer.setPermissions(new HashSet<>());
		}
		return answer;
	}

	/** A visit's terms; null when {@link #sameUser}. */
	private Visit visit;

	@Getter
	@Setter
	public static class Visit {

		/** The login of the POS machine's user, who gets the POS back. */
		private String host;

		/** How the visitor was recognised: PASSWORD. */
		private String via;

		/** When the visit token stops being accepted (milliseconds since 1970, UTC). */
		private long expiresAt;

		/** POS_MANAGEMENT_IDLE_MINUTES as it applies now: the minutes without activity before the automatic return. */
		private int idleMinutes;
	}
}
