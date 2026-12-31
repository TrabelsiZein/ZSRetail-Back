package com.digithink.zsretail.core.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import javax.persistence.LockModeType;

import javax.persistence.QueryHint;

import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.model.enumeration.SynchronizationStatus;

public interface CashierSessionRepository extends _BaseRepository<CashierSession, Long> {

	Optional<CashierSession> findBySessionNumber(String sessionNumber);

	/**
	 * Load a session with a pessimistic write lock. Used to serialize all
	 * PaymentHeader/PaymentLine mutations for the session (post-sale async creation
	 * vs. admin payment-method change vs. concurrent edits).
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT s FROM CashierSession s WHERE s.id = :id")
	Optional<CashierSession> findByIdForUpdate(@Param("id") Long id);

	/** Written out (3.9.0): the derived query reads a null user as "without a cashier". */
	@Query("SELECT s FROM CashierSession s WHERE s.cashier = :cashier")
	List<CashierSession> findByCashier(@Param("cashier") UserAccount cashier);

	List<CashierSession> findByStatus(SessionStatus status);

	/** Inventory count: how many sessions are open now (a warning on the screen, it blocks nothing). */
	long countByStatus(SessionStatus status);

	/**
	 * A user's session of this status, the one he holds. Written out (3.9.0): the derived query turns a null user into
	 * "cashier IS NULL" and would give him a drawer that waits for a cashier.
	 */
	@Query("SELECT s FROM CashierSession s WHERE s.cashier = :cashier AND s.status = :status")
	Optional<CashierSession> findByCashierAndStatus(@Param("cashier") UserAccount cashier,
			@Param("status") SessionStatus status);

	/** 3.9.0, "passation de caisse": every session of this status the user holds (one at most; none refused if more). */
	@Query("SELECT s FROM CashierSession s WHERE s.cashier = :cashier AND s.status = :status ORDER BY s.id")
	List<CashierSession> findAllHeldBy(@Param("cashier") UserAccount cashier, @Param("status") SessionStatus status);

	/**
	 * 3.9.0: who holds a session's drawer, read from the table itself: the session already loaded in the request may keep
	 * the cashier of before. Empty: nobody.
	 */
	@Query("SELECT k FROM CashierSession s JOIN s.cashier k WHERE s.id = :id")
	Optional<UserAccount> findHolder(@Param("id") Long id);

	/** 3.9.0: this number is a session's already. */
	boolean existsBySessionNumber(String sessionNumber);

	List<CashierSession> findByVerifiedBy(UserAccount user);
	
	long countByOpenedAtGreaterThanEqual(LocalDateTime date);

	/** 3.1.0, store ticket Z: the sessions of the given statuses closed in [from, to), oldest opening first. */
	List<CashierSession> findByStatusInAndClosedAtGreaterThanEqualAndClosedAtLessThanOrderByOpenedAtAsc(
			List<SessionStatus> statuses, LocalDateTime from, LocalDateTime to);

	/** 3.1.0, store days: the sessions of a status (the open ones) opened in [from, to). */
	List<CashierSession> findByStatusAndOpenedAtGreaterThanEqualAndOpenedAtLessThan(SessionStatus status,
			LocalDateTime from, LocalDateTime to);

	/**
	 * 3.1.0, store ticket X: (the sessions of the given statuses closed in [from, to)) or (the sessions of the given
	 * status), oldest opening first ("And" binds before "Or" in a derived query).
	 */
	List<CashierSession> findByStatusInAndClosedAtGreaterThanEqualAndClosedAtLessThanOrStatusOrderByOpenedAtAsc(
			List<SessionStatus> statuses, LocalDateTime from, LocalDateTime to, SessionStatus status);

	// Query methods for synchronization
	// Find sessions that are CLOSED or TERMINATED and not totally synched
	List<CashierSession> findByStatusInAndSynchronizationStatusNot(
			java.util.List<SessionStatus> statuses, SynchronizationStatus synchronizationStatus);

	/**
	 * 3.14.0: how many sessions EXPORT_SESSIONS would send; the condition is the one of the find above.
	 * NOLOCK: a run keeps its rows locked to its end, and the heartbeat must not wait for it; written as text, not as parameters, so that
	 * SQL Server may use a filtered index.
	 */
	@Query(value = "SELECT COUNT(*) FROM cashier_session WITH (NOLOCK) WHERE status = 'TERMINATED'"
			+ " AND synchronization_status <> 'TOTALLY_SYNCHED'", nativeQuery = true)
	@QueryHints(@QueryHint(name = "javax.persistence.query.timeout", value = "5000"))
	long countWaitingForErp();
}

