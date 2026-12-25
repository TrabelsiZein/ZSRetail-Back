package com.digithink.zsretail.core.security;

import java.time.LocalDateTime;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** Written by these two statements only, never by save(): a second start at the same moment would write over the first key. */
interface SignInKeyRepository extends JpaRepository<SignInKeyRow, Long> {

	/** The first key: refused (DataIntegrityViolationException) when there is one. */
	@Transactional
	@Modifying
	@Query(value = "insert into sign_in_key (id, secret, made_for, made_at) values (1, :secret, :madeFor, :madeAt)", nativeQuery = true)
	int insert(@Param("secret") String secret, @Param("madeFor") String madeFor, @Param("madeAt") LocalDateTime madeAt);

	/** Another key in the place of the one read; 0 when it is no longer that one. */
	@Transactional
	@Modifying
	@Query("update SignInKeyRow r set r.secret = :secret, r.madeFor = :madeFor, r.madeAt = :madeAt where r.id = 1 and r.madeFor = :before")
	int replace(@Param("before") String before, @Param("secret") String secret, @Param("madeFor") String madeFor,
			@Param("madeAt") LocalDateTime madeAt);
}
