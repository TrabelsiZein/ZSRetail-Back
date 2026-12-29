package com.digithink.zsretail.store.posmachine.repository;

import java.util.List;
import java.util.Optional;

import javax.persistence.LockModeType;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.repository._BaseRepository;
import com.digithink.zsretail.store.posmachine.model.PosMachine;

/** The store's POS machines (RFID step 3; every store since 3.2.0). */
public interface PosMachineRepository extends _BaseRepository<PosMachine, Long> {

	/**
	 * 3.9.0: the machine, its row locked until the transaction ends: two openings on the same machine at the same moment
	 * come one after the other, and the second sees the session of the first.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT m FROM PosMachine m WHERE m.id = :id")
	Optional<PosMachine> findByIdForUpdate(@Param("id") Long id);

	/** The machine of this name, any case. */
	Optional<PosMachine> findFirstByNameIgnoreCase(String name);

	/** The machine at this address (normalised, PosMachineAddresses.normalise). */
	Optional<PosMachine> findFirstByIpAddress(String ipAddress);

	/** 3.13.0: whether a session could open on one, once the drawer belongs to the POS machine. */
	boolean existsByActiveTrue();

	/** The machines that read with this RFID reader. */
	List<PosMachine> findByReader_Id(Long readerId);
}
