package com.digithink.zsretail.core.security;

import java.time.LocalDateTime;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface AdminResetRepository extends JpaRepository<AdminResetRow, String> {

	/** Refused (DataIntegrityViolationException) when the value is there: two starts at the same moment make one reset. */
	@Modifying
	@Query(value = "insert into admin_reset (reset_value, done_at) values (:value, :at)", nativeQuery = true)
	int insert(@Param("value") String value, @Param("at") LocalDateTime at);
}
