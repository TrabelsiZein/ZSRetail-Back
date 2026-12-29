package com.digithink.zsretail.headoffice.storeuser.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.digithink.zsretail.headoffice.storeuser.model.HoRole;

public interface HoRoleRepository extends JpaRepository<HoRole, Long> {

	List<HoRole> findAllByOrderByLabel();
}
