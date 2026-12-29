package com.digithink.zsretail.headoffice.storeuser.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.digithink.zsretail.headoffice.storeuser.model.HoUser;

public interface HoUserRepository extends JpaRepository<HoUser, Long> {

	Optional<HoUser> findByLogin(String login);

	Optional<HoUser> findFirstByBadgeCode(String badgeCode);

	List<HoUser> findByActiveTrue();

	long countByRoleId(Long roleId);
}
