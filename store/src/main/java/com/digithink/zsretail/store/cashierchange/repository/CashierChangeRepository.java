package com.digithink.zsretail.store.cashierchange.repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.store.cashierchange.model.CashierChange;
import com.digithink.zsretail.store.cashierchange.model.CashierChangeType;

/**
 * 3.9.0, "passation de caisse": the lines of cashier_change, added and read only. On purpose not a JpaRepository: no
 * delete method exists, and saving a line already written changes nothing (the entity is immutable).
 */
public interface CashierChangeRepository extends Repository<CashierChange, Long> {

	CashierChange save(CashierChange change);

	/** A session's changes, the oldest first. */
	List<CashierChange> findBySessionIdOrderByChangedAtAscIdAsc(Long sessionId);

	/**
	 * {session id, type, when, the old cashier, the new one (null: none), the count's state, counted, expected (null: no
	 * count)} of these sessions' lines, the oldest first.
	 */
	@Query("SELECT c.session.id, c.type, c.changedAt, o, n, c.countState, c.countedCash, c.expectedCash"
			+ " FROM CashierChange c LEFT JOIN c.oldCashier o"
			+ " LEFT JOIN c.newCashier n WHERE c.session.id IN :ids ORDER BY c.changedAt, c.id")
	List<Object[]> linesOf(@Param("ids") Collection<Long> ids);

	/** {session id, who recorded it} of the lines of this type of these sessions. */
	@Query("SELECT c.session.id, u FROM CashierChange c JOIN c.recordedBy u WHERE c.type = :type AND c.session.id IN :ids")
	List<Object[]> recordedBy(@Param("type") CashierChangeType type, @Param("ids") Collection<Long> ids);

	/**
	 * The sessions opened in [from, to] whose line of this type (OPEN) this user recorded and whose drawer he does not
	 * hold (another cashier's or nobody's), on this POS machine when given (null: any), newest first.
	 */
	@Query("SELECT s FROM CashierSession s LEFT JOIN FETCH s.cashier k WHERE s.openedAt >= :from AND s.openedAt <= :to"
			+ " AND (k.id IS NULL OR k.id <> :userId)"
			+ " AND s.id IN (SELECT c.session.id FROM CashierChange c WHERE c.type = :type AND c.recordedBy.id = :userId)"
			+ " AND (:posMachineId IS NULL OR s.id IN (SELECT l.sessionId FROM SessionPosMachine l"
			+ " WHERE l.posMachine.id = :posMachineId))"
			+ " ORDER BY s.openedAt DESC, s.id DESC")
	List<CashierSession> sessionsOpenedForOthers(@Param("type") CashierChangeType type,
			@Param("from") LocalDateTime from, @Param("to") LocalDateTime to, @Param("userId") Long userId,
			@Param("posMachineId") Long posMachineId);
}
