package com.digithink.zsretail.headoffice.storeuser.model;

import java.util.HashSet;
import java.util.Set;

import javax.persistence.CollectionTable;
import javax.persistence.Column;
import javax.persistence.ElementCollection;
import javax.persistence.Entity;
import javax.persistence.FetchType;
import javax.persistence.JoinColumn;
import javax.persistence.Table;

import org.hibernate.annotations.Nationalized;

import com.digithink.zsretail.core.model._BaseEntity;
import com.digithink.zsretail.core.storeuser.StoreUserRules;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/**
 * 3.13.0: a role of the stores, managed at the head office (docs/modules/store-users.md), sent to every store that follows. Never the
 * head office's own roles, which stay in {@code app_role}.
 */
@Entity
@Table(name = "ho_role")
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class HoRole extends _BaseEntity {

	/** Which role it is for the stores (StoreUserListDTO.Role.key): made once, never shown. */
	@Column(name = "role_key", nullable = false, unique = true, updatable = false, length = StoreUserRules.KEY_LENGTH)
	private String roleKey;

	/** Its technical name (RESPONSIBLE, POS_USER, or one's own): the stores find their role by it, it never changes. */
	@Column(nullable = false, unique = true, updatable = false, length = StoreUserRules.ROLE_NAME_LENGTH)
	private String name;

	@Nationalized
	@Column(nullable = false, length = StoreUserRules.NAME_LENGTH)
	private String label;

	/** Its users open the till at the sign-in. */
	@Column(name = "is_pos_role", nullable = false)
	private Boolean posRole = false;

	/** Rights of a store (StoreRights), "read:admin-users"... */
	@ElementCollection(fetch = FetchType.EAGER)
	@CollectionTable(name = "ho_role_right", joinColumns = @JoinColumn(name = "role_id"))
	@Column(name = "right_key", nullable = false, length = 100)
	private Set<String> rights = new HashSet<>();
}
