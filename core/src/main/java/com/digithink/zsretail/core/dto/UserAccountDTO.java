package com.digithink.zsretail.core.dto;

import java.time.LocalDateTime;

import com.digithink.zsretail.core.model.UserAccount;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class UserAccountDTO {

	private Long id;
	private String username;
	private String fullName;
	private String email;
	private Boolean active;

	// Dynamic role assignment
	private Long appRoleId;
	private String appRoleName;
	private String appRoleLabel;

	// Badge-related fields (step C, 3.1.0: the badge is a credential; the till rights are the role's)
	private String badgeCode;
	private LocalDateTime badgeExpirationDate;
	private Boolean badgeRevoked;
	private LocalDateTime badgeRevokedAt;
	private Long badgeRevokedById;
	private String badgeRevokeReason;

	/** 3.12.0: still the password given at the installation (the list of the Users page only). */
	private boolean factoryPassword;

	/** 3.13.0 (docs/modules/store-users.md), read only: one of the head office's users of this store. */
	private boolean headOffice;
	/** Switched off by the head office, inactive once their open session is closed. */
	private boolean switchOffWaiting;
	/** Still the first password they were given: they choose their own at their next sign-in. */
	private boolean passwordToChoose;
	
	public static UserAccountDTO fromEntity(UserAccount user) {
		UserAccountDTO dto = new UserAccountDTO();
		dto.setId(user.getId());
		dto.setUsername(user.getUsername());
		dto.setFullName(user.getFullName());
		dto.setEmail(user.getEmail());
		dto.setActive(user.getActive());

		if (user.getAppRole() != null) {
			dto.setAppRoleId(user.getAppRole().getId());
			dto.setAppRoleName(user.getAppRole().getName());
			dto.setAppRoleLabel(user.getAppRole().getLabel());
		}

		// Badge fields
		dto.setBadgeCode(user.getBadgeCode());
		dto.setBadgeExpirationDate(user.getBadgeExpirationDate());
		dto.setBadgeRevoked(user.getBadgeRevoked());
		dto.setBadgeRevokedAt(user.getBadgeRevokedAt());
		if (user.getBadgeRevokedBy() != null) {
			dto.setBadgeRevokedById(user.getBadgeRevokedBy().getId());
		}
		dto.setBadgeRevokeReason(user.getBadgeRevokeReason());

		dto.setHeadOffice(user.getHeadOfficeKey() != null);
		dto.setSwitchOffWaiting(Boolean.TRUE.equals(user.getSwitchOffWaiting()));
		dto.setPasswordToChoose(Boolean.TRUE.equals(user.getPasswordToChoose()));

		return dto;
	}

}
