package com.digithink.zsretail.store.cashcount.repository;

import java.util.List;

import org.springframework.data.repository.Repository;

import com.digithink.zsretail.store.cashcount.model.CashCountDetail;

/** 3.11.0: the notes and coins of the counts, added and read only (no delete method, the entity is immutable). */
public interface CashCountDetailRepository extends Repository<CashCountDetail, Long> {

	CashCountDetail save(CashCountDetail line);

	/** A session's lines, every count, in the order they were written. */
	List<CashCountDetail> findBySessionIdOrderByIdAsc(Long sessionId);
}
