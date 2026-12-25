package com.digithink.zsretail.core.security;

import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.Id;
import javax.persistence.Table;

import com.fasterxml.jackson.annotation.JsonIgnore;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 3.12.0: the one row of sign_in_key, the key this installation signs its tokens with ({@link SignInKey}). Read by that
 * class only: no controller, no DTO, no toString, and never in general_setup, which a screen and the API show.
 */
@Entity
@Table(name = "sign_in_key")
@Getter(AccessLevel.PACKAGE)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class SignInKeyRow {

	static final long ONLY_ID = 1L;

	/** Always {@link #ONLY_ID}: a database holds one key. */
	@Id
	private Long id;

	/** 32 random bytes in base 64. */
	@JsonIgnore
	@Column(name = "secret", nullable = false, length = 64)
	private String secret;

	/** The installation it was made for (a digest of this machine and this database's name): a copy makes its own. */
	@Column(name = "made_for", nullable = false, length = 64)
	private String madeFor;

	@Column(name = "made_at", nullable = false)
	private LocalDateTime madeAt;
}
