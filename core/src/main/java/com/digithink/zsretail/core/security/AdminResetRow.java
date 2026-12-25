package com.digithink.zsretail.core.security;

import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.Id;
import javax.persistence.Table;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 3.12.0: a value of signin.reset-admin already used ({@link AdminReset}): it never works again. */
@Entity
@Table(name = "admin_reset")
@Getter(AccessLevel.PACKAGE)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class AdminResetRow {

	static final int LONGEST = 64;

	@Id
	@Column(name = "reset_value", length = LONGEST)
	private String resetValue;

	@Column(name = "done_at", nullable = false)
	private LocalDateTime doneAt;
}
