package com.digithink.zsretail.headoffice.storeuser.model;

import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.EnumType;
import javax.persistence.Enumerated;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Table;

import org.hibernate.annotations.Nationalized;

import com.digithink.zsretail.core.storeuser.StoreUserRules;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.13.0: one change of the users and the roles of the stores: who, when, what, as HoSellerChange (the event log is a store's). Only
 * added, never changed: the codes and the names are the ones of that day. Never a password nor a badge's code.
 */
@Entity
@Table(name = "ho_user_change")
@Data
@NoArgsConstructor
public class HoUserChange {

	public enum Action {
		/** The list was declared ready for the stores. */
		VALIDATED, CREATED, CHANGED, SWITCHED_ON, SWITCHED_OFF, PASSWORD_GIVEN, DELETED, ROLE_CREATED, ROLE_CHANGED, ROLE_DELETED
	}

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "changed_at", nullable = false)
	private LocalDateTime changedAt;

	@Nationalized
	@Column(name = "changed_by", nullable = false)
	private String changedBy;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private Action action;

	/** The login of the user, or the technical name of the role; null: the validation. */
	@Nationalized
	@Column(name = "code", length = StoreUserRules.LOGIN_LENGTH)
	private String code;

	@Nationalized
	@Column(name = "name", length = StoreUserRules.NAME_LENGTH)
	private String name;

	/**
	 * JSON [{field, old, new}]: login, name, role, stores (their codes, or ALL), badge (GIVEN, or absent), mustChoose, active; label,
	 * posRole, rightsAdded, rightsRemoved. A null is absent.
	 */
	@Nationalized
	@Column(name = "changes", length = Integer.MAX_VALUE)
	private String changes;
}
