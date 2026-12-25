package com.digithink.zsretail.headoffice.storesetting.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.headoffice.storesetting.model.HoStoreSettingReport;

public interface HoStoreSettingReportRepository extends JpaRepository<HoStoreSettingReport, Long> {

	@Query("select r.mark from HoStoreSettingReport r where r.storeId = :storeId")
	java.util.List<String> markOf(@Param("storeId") Long storeId);
}
