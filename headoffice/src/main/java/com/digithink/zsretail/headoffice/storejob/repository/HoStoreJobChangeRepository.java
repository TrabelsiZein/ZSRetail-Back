package com.digithink.zsretail.headoffice.storejob.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

import com.digithink.zsretail.headoffice.storejob.model.HoStoreJobChange;

public interface HoStoreJobChangeRepository extends JpaRepository<HoStoreJobChange, Long>, JpaSpecificationExecutor<HoStoreJobChange> {

	/** Who appears in the history, for its filter (ChangeFilter). */
	@Query("select distinct c.changedBy from HoStoreJobChange c order by c.changedBy")
	List<String> people();
}
