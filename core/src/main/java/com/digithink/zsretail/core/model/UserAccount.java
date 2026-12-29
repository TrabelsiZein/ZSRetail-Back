package com.digithink.zsretail.core.model;

import java.time.LocalDateTime;
import java.util.Collection;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.FetchType;
import javax.persistence.JoinColumn;
import javax.persistence.ManyToOne;
import javax.persistence.Transient;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * User account entity with authentication and authorization
 */
@Entity
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class UserAccount extends _BaseEntity implements UserDetails {

	private static final long serialVersionUID = 1L;

	@Column(unique = true, nullable = false)
	private String username;

	/**
	 * The bcrypt hash. Read from JSON, never written: every entity that embeds its user (a cashier session, a ticket, a
	 * return...) carried it to the browser. Never in a toString either.
	 */
	@JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
	@ToString.Exclude
	@Column(nullable = false)
	private String password;

	@Column(nullable = true)
	private String fullName;

	@Column(nullable = true)
	private String email;

	private Boolean active = true;

	@Transient
	private Long company;

	// Step E (3.1.0): the enum Role is retired; the user's role is appRole (an administrator: the system role ADMIN,
	// SystemRoles). The column user_account.role stays in a database of before, made nullable (TillSchemaUpgrade,
	// db/3.1.0/update.sql), unused but by TillRightsMigration's one reading; dropped in the next version.

	@ManyToOne(fetch = FetchType.EAGER)
	@JoinColumn(name = "app_role_id", nullable = true)
	private AppRole appRole;

	// Badge fields
	// Step S (3.1.0): unique when not null, by the filtered index ux_user_account_badge_code (db/3.1.0/update.sql, and
	// UserBadgeCodeIndex at the start of a new database); never unique = true here: Hibernate would create an unfiltered
	// index, which refuses a second user without a badge. Read from JSON, never written: a badge code grants a till right
	// (POST /badge/scan), and every entity that embeds its user carried it to any logged user; never in a toString either.
	// The Users pages read it through UserAccountDTO, behind their permission (UserAccountAPI).
	@JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
	@ToString.Exclude
	@Column(name = "badge_code", nullable = true)
	private String badgeCode;

	// Step C (3.1.0): the till rights are the role's (app_role_permission "till:..."); the column badge_permissions (the
	// user's list of before) stays in the database for one release (a rollback reads it), never read nor written by the
	// application again, except once by TillRightsMigration

	@Column(name = "badge_expiration_date", nullable = true)
	private LocalDateTime badgeExpirationDate;

	@Column(name = "badge_revoked", nullable = false)
	private Boolean badgeRevoked = false;

	@Column(name = "badge_revoked_at", nullable = true)
	private LocalDateTime badgeRevokedAt;

	@ManyToOne
	@JoinColumn(name = "badge_revoked_by_id", nullable = true)
	private UserAccount badgeRevokedBy;

	@Column(name = "badge_revoke_reason", length = 500, nullable = true)
	private String badgeRevokeReason;

	// ─── 3.13.0, a store whose users are the head office's (docs/modules/store-users.md): never in JSON, the Users page reads
	// UserAccountDTO

	/** Which user of the head office this one is (StoreUserListDTO.User.key); null: this installation's own. */
	@JsonIgnore
	@Column(name = "head_office_key", length = 36)
	private String headOfficeKey;

	/**
	 * The number of the last first password of the head office dealt with (when it was given, in milliseconds): applied, or left for
	 * the user's own at the take over. Only a later one is written.
	 */
	@JsonIgnore
	@Column(name = "head_office_password")
	private Long headOfficePassword;

	/** The number of the last decision of the head office on the badge applied here. */
	@JsonIgnore
	@Column(name = "head_office_badge")
	private Integer headOfficeBadge;

	/** The password was given to them: they choose their own at their next sign-in with it (FactoryPasswords.mustChange). */
	@JsonIgnore
	@Column(name = "password_to_choose")
	private Boolean passwordToChoose;

	/** Switched off by the head office while they had an open session: inactive once it is closed, no other one opens. */
	@JsonIgnore
	@Column(name = "switch_off_waiting")
	private Boolean switchOffWaiting;

	@Override
	public Collection<? extends GrantedAuthority> getAuthorities() {
		return null;
	}

	@Override
	public String getPassword() {
		return password;
	}

	@Override
	public String getUsername() {
		return username;
	}

	@Override
	public boolean isAccountNonExpired() {
		return true;
	}

	@Override
	public boolean isAccountNonLocked() {
		return true;
	}

	@Override
	public boolean isCredentialsNonExpired() {
		return true;
	}

	@Override
	public boolean isEnabled() {
		return active;
	}

	public UserAccount(Long id, LocalDateTime createdAt, LocalDateTime updatedAt, String createdBy, String updatedBy,
			String username, String fullName, String email, Boolean active) {
		this.id = id;
		this.createdAt = createdAt;
		this.updatedAt = updatedAt;
		this.createdBy = createdBy;
		this.updatedBy = updatedBy;
		this.username = username;
		this.fullName = fullName;
		this.email = email;
		this.active = active;
	}

}