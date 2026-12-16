package com.digithink.zsretail.core.repository;

import java.util.Optional;

import javax.persistence.LockModeType;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.model.GeneralSetup;

public interface GeneralSetupRepository extends _BaseRepository<GeneralSetup, Long> {

	Optional<GeneralSetup> findByCode(String code);

	/** 3.9.0: the row locked until the transaction ends, so that two actions run one after the other (the store's DrawerLock). */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT g FROM GeneralSetup g WHERE g.id = :id")
	Optional<GeneralSetup> findByIdForUpdate(@Param("id") Long id);
}

