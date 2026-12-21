package com.digithink.zsretail.store.cashcount.repository;

import java.util.List;

import org.springframework.data.repository.Repository;

import com.digithink.zsretail.store.cashcount.model.CashDenomination;

/** 3.11.0: the store's notes and coins. On purpose not a JpaRepository: a line is switched off, never deleted. */
public interface CashDenominationRepository extends Repository<CashDenomination, Long> {

	CashDenomination save(CashDenomination line);

	long count();

	List<CashDenomination> findAllByOrderByDisplayOrderAscIdAsc();
}
