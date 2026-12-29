package com.digithink.zsretail.headoffice.storeuser.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.headoffice.storeuser.model.HoUserReport;

public interface HoUserReportRepository extends JpaRepository<HoUserReport, Long> {

	@Query("select r.mark from HoUserReport r where r.storeId = :storeId")
	List<String> markOf(@Param("storeId") Long storeId);
}
