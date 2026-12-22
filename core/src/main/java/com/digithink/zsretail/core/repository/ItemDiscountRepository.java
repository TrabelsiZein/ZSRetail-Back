package com.digithink.zsretail.core.repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.model.ItemDiscount;

/** 3.12.0: the discounts per item. A write outside JPA (a batch, a bulk delete) says so: ItemDiscounts.written(). */
public interface ItemDiscountRepository extends _BaseRepository<ItemDiscount, Long> {

	/** Any row's id, null when the table is empty (one row read, never a count of the table). */
	@Query("SELECT MIN(d.id) FROM ItemDiscount d")
	Long anyId();

	/**
	 * For each code, the row with the latest start date reached on the day, unless its end is passed (the older ones never come
	 * back): at most one per code, by the unique index (code, start_date).
	 */
	@Query("SELECT d FROM ItemDiscount d WHERE d.code IN :codes AND d.startDate = (SELECT MAX(o.startDate) FROM ItemDiscount o "
			+ "WHERE o.code = d.code AND o.startDate <= :day) AND (d.endDate IS NULL OR d.endDate >= :day)")
	List<ItemDiscount> findInForce(@Param("codes") Collection<String> codes, @Param("day") LocalDate day);
}
