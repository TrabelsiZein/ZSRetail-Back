package com.digithink.zsretail.headoffice.seller.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.headoffice.seller.model.HoSellerReport;

public interface HoSellerReportRepository extends JpaRepository<HoSellerReport, Long> {

	@Query("select r.mark from HoSellerReport r where r.storeId = :storeId")
	List<String> markOf(@Param("storeId") Long storeId);
}
