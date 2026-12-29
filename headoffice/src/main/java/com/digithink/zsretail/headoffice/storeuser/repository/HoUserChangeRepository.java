package com.digithink.zsretail.headoffice.storeuser.repository;

import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

import com.digithink.zsretail.headoffice.storeuser.model.HoUserChange;

public interface HoUserChangeRepository extends JpaRepository<HoUserChange, Long>, JpaSpecificationExecutor<HoUserChange> {

	/** The last change first. */
	Page<HoUserChange> findAllByOrderByIdDesc(Pageable page);

	/** Who appears in the history, for its filter (ChangeFilter). */
	@Query("select distinct c.changedBy from HoUserChange c order by c.changedBy")
	List<String> people();
}
