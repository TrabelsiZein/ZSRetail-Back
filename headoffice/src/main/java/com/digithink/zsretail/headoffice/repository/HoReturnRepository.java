package com.digithink.zsretail.headoffice.repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.repository._BaseRepository;
import com.digithink.zsretail.headoffice.model.HoReturn;

public interface HoReturnRepository extends _BaseRepository<HoReturn, Long> {

	Optional<HoReturn> findByStoreIdAndReturnNumber(Long storeId, String returnNumber);

	/** The filters of the returns list, and of its Excel file; parameters as in HoTicketRepository.search (never null). */
	String LIST_FILTERS = " where (:storeId = 0L or r.store.id = :storeId)"
			+ " and r.returnDate >= :dateFrom and r.returnDate <= :dateTo and lower(r.returnNumber) like :number"
			+ " and (:status = '' or r.status = :status) and (:sessionNumber = '' or r.sessionNumber = :sessionNumber)";

	/** 3.14.0, the Excel file: how many returns it would have. */
	@Query("select count(r) from HoReturn r" + LIST_FILTERS)
	long countList(@Param("storeId") long storeId, @Param("dateFrom") LocalDateTime dateFrom,
			@Param("dateTo") LocalDateTime dateTo, @Param("number") String number, @Param("status") String status,
			@Param("sessionNumber") String sessionNumber);

	/** 3.14.0, the Excel file: its returns as columns (HoReturnsExport.row reads them in this order), newest first as the list. */
	@Query("select r.store.id, r.returnNumber, r.returnDate, r.returnType, r.status, r.totalReturnAmount,"
			+ " r.originalSalesNumber, r.originalStoreCode, r.voucherNumber, r.voucherAmount, r.voucherExpiryDate,"
			+ " r.cashierName, r.cashierLogin, r.sessionNumber, r.exchangeSalesNumber, r.voucherForfeitedAmount, r.notes"
			+ " from HoReturn r" + LIST_FILTERS + " order by r.returnDate desc, r.id desc")
	List<Object[]> listRows(@Param("storeId") long storeId, @Param("dateFrom") LocalDateTime dateFrom,
			@Param("dateTo") LocalDateTime dateTo, @Param("number") String number, @Param("status") String status,
			@Param("sessionNumber") String sessionNumber, Pageable limit);

	/** 3.14.0, the Excel file with the lines: how many rows it would have (a return without lines has one). */
	@Query("select count(r) from HoReturn r left join r.lines l" + LIST_FILTERS)
	long countLineRows(@Param("storeId") long storeId, @Param("dateFrom") LocalDateTime dateFrom,
			@Param("dateTo") LocalDateTime dateTo, @Param("number") String number, @Param("status") String status,
			@Param("sessionNumber") String sessionNumber);

	/** 3.14.0, the Excel file with the lines: its rows as columns (HoReturnsExport.line reads them in this order), as the list. */
	@Query("select r.store.id, r.returnNumber, r.returnDate, r.returnType, r.status, r.originalSalesNumber,"
			+ " r.originalStoreCode, r.cashierName, r.cashierLogin, r.sessionNumber, l.itemCode, l.itemName, l.sellerCode,"
			+ " l.sellerName, l.quantity, l.unitPrice, l.unitPriceIncludingVat, l.lineTotal, l.lineTotalIncludingVat, l.notes"
			+ " from HoReturn r left join r.lines l" + LIST_FILTERS + " order by r.returnDate desc, r.id desc, l.lineNo")
	List<Object[]> lineRows(@Param("storeId") long storeId, @Param("dateFrom") LocalDateTime dateFrom,
			@Param("dateTo") LocalDateTime dateTo, @Param("number") String number, @Param("status") String status,
			@Param("sessionNumber") String sessionNumber, Pageable limit);

	/** Task 2.5: the returns list. */
	@Query("select r from HoReturn r" + LIST_FILTERS)
	Page<HoReturn> search(@Param("storeId") long storeId, @Param("dateFrom") LocalDateTime dateFrom,
			@Param("dateTo") LocalDateTime dateTo, @Param("number") String number, @Param("status") String status,
			@Param("sessionNumber") String sessionNumber, Pageable page);

	/** 3.9.0, session details: [cashier login, cashier name, returns, total amount], as HoTicketRepository.cashiersOfSession. */
	@Query("select r.cashierLogin, r.cashierName, count(r), sum(r.totalReturnAmount) from HoReturn r"
			+ " where r.store.id = :storeId and r.sessionNumber = :sessionNumber and r.status in :statuses"
			+ " group by r.cashierLogin, r.cashierName")
	List<Object[]> cashiersOfSession(@Param("storeId") Long storeId, @Param("sessionNumber") String sessionNumber,
			@Param("statuses") Collection<String> statuses);

	/**
	 * Task 2.5: [store id, session number, return type, returns, total amount] of the returns with these statuses in
	 * these sessions. The store and number lists are crossed: the caller keeps only its own (store, session) pairs.
	 */
	@Query("select r.store.id, r.sessionNumber, r.returnType, count(r), sum(r.totalReturnAmount) from HoReturn r"
			+ " where r.store.id in :storeIds and r.sessionNumber in :sessionNumbers and r.status in :statuses"
			+ " group by r.store.id, r.sessionNumber, r.returnType")
	List<Object[]> returnsBySession(@Param("storeIds") Collection<Long> storeIds,
			@Param("sessionNumbers") Collection<String> sessionNumbers, @Param("statuses") Collection<String> statuses);

	/** Task 2.5: one row [returns, total amount] of the returns with these statuses made in [from, to). */
	@Query("select count(r), sum(r.totalReturnAmount) from HoReturn r"
			+ " where r.returnDate >= :from and r.returnDate < :to and r.status in :statuses")
	List<Object[]> returnsBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
			@Param("statuses") Collection<String> statuses);

	/**
	 * 3.6.0, conventions step 6, N1 (HoConventionUsageService): the convention amount each COMPLETED return of a card
	 * gives back to the month of its original sale (original_completed_date in [from, to)), in these stores. Native, on
	 * the filtered index ix_ho_return_convention_card: one Index Seek. Never called with no store.
	 */
	/**
	 * 3.7.0, exchange 2b: [originalLineNo, itemCode, quantity, store id, return number] of every line of the COMPLETED
	 * returns of one store's ticket: the store's own returns (no original store code) and the other stores' returns of it
	 * (the original store code is the selling store's). On ix_ho_return_original_sales_number.
	 */
	@Query("select l.originalLineNo, l.itemCode, l.quantity, r.store.id, r.returnNumber from HoReturnLine l"
			+ " join l.returnCopy r where r.originalSalesNumber = :number and r.status = 'COMPLETED'"
			+ " and ((r.originalStoreCode is null and r.store.id = :storeId) or r.originalStoreCode = :storeCode)")
	List<Object[]> returnedLines(@Param("number") String salesNumber, @Param("storeId") Long storeId,
			@Param("storeCode") String storeCode);

	/**
	 * 3.7.0, exchange 2e: the loyalty points of the same returns (a ticket's COMPLETED returns, every store): [store id,
	 * return number, points removed, points given back], the points null on a copy that did not carry them.
	 */
	@Query("select r.store.id, r.returnNumber, r.loyaltyPointsReversed, r.loyaltyPointsGivenBack from HoReturn r"
			+ " where r.originalSalesNumber = :number and r.status = 'COMPLETED'"
			+ " and ((r.originalStoreCode is null and r.store.id = :storeId) or r.originalStoreCode = :storeCode)")
	List<Object[]> returnedPoints(@Param("number") String salesNumber, @Param("storeId") Long storeId,
			@Param("storeCode") String storeCode);

	@Query(value = "select r.convention_amount from ho_return r"
			+ " where r.convention_card_number = :card and r.convention_code = :code"
			+ " and r.original_completed_date >= :from and r.original_completed_date < :to"
			+ " and r.status = 'COMPLETED' and r.store_id in (:stores)", nativeQuery = true)
	List<Number> conventionReturns(@Param("card") String cardNumber, @Param("code") String conventionCode,
			@Param("from") LocalDateTime from, @Param("to") LocalDateTime to, @Param("stores") Collection<Long> storeIds);
}
