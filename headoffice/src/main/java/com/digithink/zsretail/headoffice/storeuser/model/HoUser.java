package com.digithink.zsretail.headoffice.storeuser.model;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.Table;

import org.hibernate.annotations.Nationalized;

import com.digithink.zsretail.core.model._BaseEntity;
import com.digithink.zsretail.core.storeuser.StoreUserRules;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * 3.13.0: a user of the stores, managed at the head office (docs/modules/store-users.md). Their stores: {@link HoUserStore}. Never the
 * head office's own users, which stay in {@code user_account}: nobody here signs in at the head office.
 */
@Entity
@Table(name = "ho_user")
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class HoUser extends _BaseEntity {

	/** Who they are for the stores, whatever their login or name become (StoreUserListDTO.User.key): made once, never shown. */
	@Column(name = "user_key", nullable = false, unique = true, updatable = false, length = StoreUserRules.KEY_LENGTH)
	private String userKey;

	@Nationalized
	@Column(nullable = false, unique = true, length = StoreUserRules.LOGIN_LENGTH)
	private String login;

	@Nationalized
	@Column(nullable = false, length = StoreUserRules.NAME_LENGTH)
	private String name;

	/** ho_role.id. */
	@Column(name = "role_id", nullable = false)
	private Long roleId;

	/** Unique among them when not null (HoStoreUsers, under the lock of the lists). */
	@ToString.Exclude
	@Column(name = "badge_code", length = 50)
	private String badgeCode;

	/** The number of the last decision on the badge; 0: none yet, each store keeps the badge it has for them. */
	@Column(name = "badge_number", nullable = false)
	private int badgeNumber;

	/** The bcrypt hash of the first password; a store that lacks it receives it, nobody else. */
	@ToString.Exclude
	@Column(name = "password_hash", nullable = false, length = 60)
	private String passwordHash;

	/**
	 * The number of the last first password given: when it was, in milliseconds, and never the same twice. A store writes only a
	 * later one than it has: restored from a backup, this head office gives no old password again, and the next it gives is later.
	 */
	@Column(name = "password_number", nullable = false)
	private long passwordNumber;

	/** They choose their own password at their first sign-in in each store. */
	@Column(name = "must_choose", nullable = false)
	private boolean mustChoose = true;

	/**
	 * Switched off "at once": inactive in each store when its list arrives, an open session or not. Empty: at the closing of their
	 * session. Emptied when they are switched on again.
	 */
	@Column(name = "off_now")
	private Boolean offNow;
}
