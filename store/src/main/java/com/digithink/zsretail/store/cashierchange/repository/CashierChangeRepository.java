package com.digithink.zsretail.store.cashierchange.repository;

import java.util.List;

import org.springframework.data.repository.Repository;

import com.digithink.zsretail.store.cashierchange.model.CashierChange;

/**
 * 3.9.0, "passation de caisse": the lines of cashier_change, added and read only. On purpose not a JpaRepository: no
 * delete method exists, and saving a line already written changes nothing (the entity is immutable).
 */
public interface CashierChangeRepository extends Repository<CashierChange, Long> {

	CashierChange save(CashierChange change);

	/** A session's changes, the oldest first. */
	List<CashierChange> findBySessionIdOrderByChangedAtAscIdAsc(Long sessionId);
}
