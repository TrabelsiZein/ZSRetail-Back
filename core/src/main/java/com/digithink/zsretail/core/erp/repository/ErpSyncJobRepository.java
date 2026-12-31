package com.digithink.zsretail.core.erp.repository;

import java.util.List;
import java.util.Optional;

import javax.persistence.LockModeType;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.digithink.zsretail.core.erp.enumeration.ErpSyncJobType;
import com.digithink.zsretail.core.erp.model.ErpSyncJob;
import com.digithink.zsretail.core.repository._BaseRepository;

@Repository
public interface ErpSyncJobRepository extends _BaseRepository<ErpSyncJob, Long> {

	Optional<ErpSyncJob> findByJobType(ErpSyncJobType jobType);

	/** 3.14.0: the job's row locked until the transaction ends: a run's end and a change wait for each other. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT j FROM ErpSyncJob j WHERE j.id = :id")
	Optional<ErpSyncJob> findByIdForUpdate(@Param("id") Long id);

	List<ErpSyncJob> findByEnabledTrueOrderByJobTypeAsc();

	List<ErpSyncJob> findByJobTypeAndEnabledTrue(ErpSyncJobType jobType);
}
