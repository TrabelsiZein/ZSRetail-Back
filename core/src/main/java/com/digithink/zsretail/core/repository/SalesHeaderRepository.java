package com.digithink.zsretail.core.repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import javax.persistence.QueryHint;

import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.SynchronizationStatus;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;

public interface SalesHeaderRepository extends _BaseRepository<SalesHeader, Long> {

	Optional<SalesHeader> findBySalesNumber(String salesNumber);

	List<SalesHeader> findByStatus(TransactionStatus status);

	List<SalesHeader> findByCustomer(Customer customer);

	List<SalesHeader> findByCashierSession(CashierSession cashierSession);

	List<SalesHeader> findByCashierSessionAndStatus(CashierSession cashierSession, TransactionStatus status);

	/** 3.1.1: the tickets of a session in these statuses, counted (ix_sales_header_session_status, db/3.1.1). */
	long countByCashierSessionAndStatusIn(CashierSession cashierSession, Collection<TransactionStatus> statuses);

	/**
	 * 3.6.0, conventions step 3 (C4): the parts of a table ticket paid apart (split-and-pay: COMPLETED, notes "Split from
	 * <its number>", in its session), counted on ix_sales_header_session_status.
	 */
	long countByCashierSessionAndStatusAndNotes(CashierSession cashierSession, TransactionStatus status, String notes);

	/** 3.6.0, conventions limits L1: the parts of a split table paid apart (option B: its other tickets). */
	List<SalesHeader> findByCashierSessionAndStatusAndNotes(CashierSession cashierSession, TransactionStatus status,
			String notes);

	/**
	 * 3.6.0, conventions limits L1: a part of this split table (notes "Split from <its number>", in its session) already
	 * holds the card's use (the parts of one split table count as one use).
	 */
	boolean existsByCashierSessionAndNotesAndConventionUse(CashierSession cashierSession, String notes, Boolean conventionUse);

	/**
	 * 3.6.0, conventions limits L1 (ConventionUsage): {id, convention_use, completed date} of a card's tickets with a
	 * convention benefit (convention_use not null), sold (statuses), completed in [from, to): a seek on
	 * ix_sales_header_convention_card (db/3.6.0), which covers it (the id is the clustered key). A card's month: a few
	 * dozen rows; the uses are counted from them, the ids read the lines.
	 */
	@Query("SELECT sh.id, sh.conventionUse, sh.completedDate FROM SalesHeader sh WHERE sh.conventionCardId = :cardId"
			+ " AND sh.conventionUse IS NOT NULL AND sh.status IN :statuses AND sh.completedDate >= :from"
			+ " AND sh.completedDate < :to")
	List<Object[]> conventionTickets(@Param("cardId") Long cardId,
			@Param("statuses") Collection<TransactionStatus> statuses, @Param("from") LocalDateTime from,
			@Param("to") LocalDateTime to);

	/** Regular pending tickets only — excludes table-linked tickets (tableNumber IS NULL). */
	List<SalesHeader> findByCashierSessionAndStatusAndTableNumberIsNull(CashierSession cashierSession, TransactionStatus status);

	/** Table-linked pending tickets only — excludes regular pending tickets (tableNumber IS NOT NULL). */
	List<SalesHeader> findByCashierSessionAndStatusAndTableNumberIsNotNull(CashierSession cashierSession, TransactionStatus status);

	long countBySalesDateGreaterThanEqual(LocalDateTime date);
	
	List<SalesHeader> findBySalesDateBetween(LocalDateTime startDate, LocalDateTime endDate);
	
	List<SalesHeader> findBySalesDateBetweenAndStatus(LocalDateTime startDate, LocalDateTime endDate, TransactionStatus status);
	
	List<SalesHeader> findByStatusAndSynchronizationStatusNot(TransactionStatus status, SynchronizationStatus synchronizationStatus);

	/**
	 * 3.14.0: how many tickets EXPORT_TICKETS would send (ix_sales_header_erp_waiting, db/3.14.0); the condition is the one of the find above.
	 * NOLOCK: a run keeps its rows locked to its end, and the heartbeat must not wait for it; written as text, not as parameters, so that
	 * SQL Server may use a filtered index.
	 */
	@Query(value = "SELECT COUNT(*) FROM sales_header WITH (NOLOCK) WHERE status = 'COMPLETED'"
			+ " AND synchronization_status <> 'TOTALLY_SYNCHED'", nativeQuery = true)
	@QueryHints(@QueryHint(name = "javax.persistence.query.timeout", value = "5000"))
	long countWaitingForErp();

	/**
	 * 3.1.0, day journal: the finished tickets (status not in excluded) whose salesDate is in [from, to), as the sales
	 * reports select them, in time order.
	 */
	@Query("SELECT sh FROM SalesHeader sh WHERE sh.status NOT IN :excluded"
			+ " AND sh.salesDate >= :from AND sh.salesDate < :to ORDER BY sh.salesDate")
	List<SalesHeader> findFinishedBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
			@Param("excluded") List<TransactionStatus> excluded);

	/** 3.1.0, store days: {salesDate, totalAmount} of the finished tickets whose salesDate is in [from, to). */
	@Query("SELECT sh.salesDate, sh.totalAmount FROM SalesHeader sh WHERE sh.status NOT IN :excluded"
			+ " AND sh.salesDate >= :from AND sh.salesDate < :to")
	List<Object[]> findFinishedTimesAndTotals(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
			@Param("excluded") List<TransactionStatus> excluded);

	/** 3.1.0, day journal: the tickets of a status (the cancelled ones) by their salesDate, in [from, to), in time order. */
	List<SalesHeader> findByStatusAndSalesDateGreaterThanEqualAndSalesDateLessThanOrderBySalesDateAsc(
			TransactionStatus status, LocalDateTime from, LocalDateTime to);

	/** 3.1.0, store days: the salesDate of the tickets of a status (the cancelled ones) in [from, to). */
	@Query("SELECT sh.salesDate FROM SalesHeader sh WHERE sh.status = :status AND sh.salesDate >= :from AND sh.salesDate < :to")
	List<LocalDateTime> findSalesDatesByStatusBetween(@Param("status") TransactionStatus status,
			@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

	/**
	 * 3.6.0, conventions step 5, part B1 (store.service.ConventionStatement): the convention's sold tickets with a
	 * benefit (convention_use not null: never a held or cancelled one, never a card without a benefit) completed in
	 * [from, to), one card's when cardId is not 0: {id, card id, use, completed date, discount percentage, discount
	 * amount, sales number, status, the ticket's user (full name, login), its session's cashier (full name, login)}, by
	 * completed date. On ix_sales_header_convention (convention_id, completed_date), db/3.6.0.
	 */
	@Query("SELECT sh.id, sh.conventionCardId, sh.conventionUse, sh.completedDate, sh.discountPercentage,"
			+ " sh.discountAmount, sh.salesNumber, sh.status, u.fullName, u.username, c.fullName, c.username"
			+ " FROM SalesHeader sh LEFT JOIN sh.createdByUser u LEFT JOIN sh.cashierSession s LEFT JOIN s.cashier c"
			+ " WHERE sh.conventionId = :conventionId AND (:cardId = 0L OR sh.conventionCardId = :cardId)"
			+ " AND sh.conventionUse IS NOT NULL AND sh.status IN :statuses"
			+ " AND sh.completedDate >= :from AND sh.completedDate < :to ORDER BY sh.completedDate, sh.id")
	List<Object[]> conventionStatementTickets(@Param("conventionId") Long conventionId, @Param("cardId") long cardId,
			@Param("statuses") Collection<TransactionStatus> statuses, @Param("from") LocalDateTime from,
			@Param("to") LocalDateTime to);
}
