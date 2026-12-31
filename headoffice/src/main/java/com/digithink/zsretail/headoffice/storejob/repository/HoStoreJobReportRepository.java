package com.digithink.zsretail.headoffice.storejob.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.headoffice.storejob.model.HoStoreJobReport;

public interface HoStoreJobReportRepository extends JpaRepository<HoStoreJobReport, Long> {

	@Query("select r.mark from HoStoreJobReport r where r.storeId = :storeId and r.mark is not null")
	List<String> markOf(@Param("storeId") Long storeId);
}
