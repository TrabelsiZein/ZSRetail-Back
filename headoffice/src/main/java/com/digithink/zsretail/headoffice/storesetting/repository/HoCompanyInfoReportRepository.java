package com.digithink.zsretail.headoffice.storesetting.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.headoffice.storesetting.model.HoCompanyInfoReport;

public interface HoCompanyInfoReportRepository extends JpaRepository<HoCompanyInfoReport, Long> {

	@Query("select r.mark from HoCompanyInfoReport r where r.storeId = :storeId")
	List<String> markOf(@Param("storeId") Long storeId);
}
