package com.digithink.zsretail.headoffice.storeuser.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import com.digithink.zsretail.headoffice.storeuser.model.HoUserChange;

public interface HoUserChangeRepository extends JpaRepository<HoUserChange, Long> {

	/** The last change first. */
	Page<HoUserChange> findAllByOrderByIdDesc(Pageable page);
}
