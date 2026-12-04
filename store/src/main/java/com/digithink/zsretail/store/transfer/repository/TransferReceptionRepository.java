package com.digithink.zsretail.store.transfer.repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.repository._BaseRepository;
import com.digithink.zsretail.store.transfer.model.TransferReception;
import com.digithink.zsretail.store.transfer.model.TransferReceptionStatus;

/** 3.6.0, Réception transfert: the receptions of the store (docs/modules/transfer-reception.md). */
public interface TransferReceptionRepository extends _BaseRepository<TransferReception, Long> {

	/** The open reception of a transfer (IN_PROGRESS or TO_VERIFY: at most one, ux_transfer_reception_open). */
	Optional<TransferReception> findFirstByTransferToCodeAndTransferNoAndStatusIn(String transferToCode,
			String transferNo, Collection<TransferReceptionStatus> statuses);

	/** The open receptions of this location (the list of the transfers to receive names them). */
	List<TransferReception> findByTransferToCodeAndStatusIn(String transferToCode,
			Collection<TransferReceptionStatus> statuses);

	/**
	 * The list of the transfers to receive, "Reçu en partie": for each of these transfers, the number of its receptions
	 * in that status at this location ({transferNo, count}; a transfer with none is absent). One query for the whole
	 * list; {@code numbers} is never empty (the caller asks nothing then).
	 */
	@Query("select r.transferNo, count(r) from TransferReception r where r.transferToCode = :location"
			+ " and r.status = :status and r.transferNo in :numbers group by r.transferNo")
	List<Object[]> countByTransfer(@Param("location") String location, @Param("status") TransferReceptionStatus status,
			@Param("numbers") Collection<String> numbers);

	/**
	 * Step B5, the history: the receptions opened from {@code from} (included) to {@code to} (excluded) in these
	 * statuses. No parameter is null (SQL Server cannot type a null date): the service gives every status and wide dates
	 * when not filtered. The page's order is the caller's (newest first: ix_transfer_reception_created).
	 */
	@Query("select r from TransferReception r where r.status in :statuses and r.createdAt >= :from and r.createdAt < :to")
	Page<TransferReception> history(@Param("statuses") Collection<TransferReceptionStatus> statuses,
			@Param("from") LocalDateTime from, @Param("to") LocalDateTime to, Pageable page);

	/**
	 * The reception goes from one status to another only if it is still in the first: one statement, so two users (or a
	 * double click) never both pass. 1 when changed, 0 when it was no longer {@code from}. Run in a transaction.
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("update TransferReception r set r.status = :to, r.updatedAt = :at, r.updatedBy = :user"
			+ " where r.id = :id and r.status = :from")
	int changeStatus(@Param("id") Long id, @Param("from") TransferReceptionStatus from,
			@Param("to") TransferReceptionStatus to, @Param("user") String user, @Param("at") LocalDateTime at);
}
