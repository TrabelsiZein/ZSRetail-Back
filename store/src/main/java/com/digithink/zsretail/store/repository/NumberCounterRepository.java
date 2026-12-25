package com.digithink.zsretail.store.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.store.model.NumberCounter;

/** 3.7.0, exchange part 3b: the store's number series (number_counter), read and written by VoucherNumbers and (3.12.0) SellerCards. */
public interface NumberCounterRepository extends JpaRepository<NumberCounter, Long> {

	/** Adds 1 to a series; the row stays locked until the transaction ends. 0 when it has no row yet. */
	@Modifying(flushAutomatically = true)
	@Query("update NumberCounter c set c.lastValue = c.lastValue + 1 where c.code = :code")
	int increment(@Param("code") String code);

	/** The series' month and last value (as written by this transaction): [counterMonth, lastValue]; empty: no row. */
	@Query("select c.counterMonth, c.lastValue from NumberCounter c where c.code = :code")
	List<Object[]> state(@Param("code") String code);

	/** A new month: the series starts again, its first number 1 (the row already locked by {@link #increment}). */
	@Modifying(flushAutomatically = true)
	@Query("update NumberCounter c set c.lastValue = 1, c.counterMonth = :month where c.code = :code")
	int restart(@Param("code") String code, @Param("month") String month);

	/** The last value is at least this one: it never goes down (the seller cards, SellerCardNumbers). 0 when it was, or has no row. */
	@Modifying(flushAutomatically = true)
	@Query("update NumberCounter c set c.lastValue = :value where c.code = :code and c.lastValue < :value")
	int raise(@Param("code") String code, @Param("value") long value);

	/** Whether the series has its row. */
	boolean existsByCode(String code);
}
