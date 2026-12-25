package com.digithink.zsretail.headoffice.repository;

import java.util.List;
import java.util.Optional;

import javax.persistence.LockModeType;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.repository._BaseRepository;
import com.digithink.zsretail.headoffice.model.HoCataloguePreparation;

public interface HoCataloguePreparationRepository extends _BaseRepository<HoCataloguePreparation, Long> {

	/** The store's row, locked until the transaction ends: a block and a change of point never write it together. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select p from HoCataloguePreparation p where p.storeId = :storeId")
	Optional<HoCataloguePreparation> lockByStoreId(@Param("storeId") Long storeId);

	boolean existsByStoreId(Long storeId);

	/** The stores that wait, the first asked first: what the check of every minute reads. */
	@Query("select p.storeId from HoCataloguePreparation p order by p.id")
	List<Long> findStoreIds();
}
