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
import com.digithink.zsretail.headoffice.model.HoSession;

public interface HoSessionRepository extends _BaseRepository<HoSession, Long> {

	Optional<HoSession> findByStoreIdAndSessionNumber(Long storeId, String sessionNumber);

	/** The list's filters, shared by the list and its Excel file (3.14.0). */
	String LIST_FILTERS = "(:storeId = 0L or s.store.id = :storeId)"
			+ " and s.openedAt >= :dateFrom and s.openedAt <= :dateTo and lower(s.sessionNumber) like :number"
			+ " and (:status = '' or s.status = :status)";

	/**
	 * Task 2.5: the sessions list, by opening date; parameters as in HoTicketRepository.search (never null), the
	 * number filter on the session number.
	 */
	@Query("select s from HoSession s where " + LIST_FILTERS)
	Page<HoSession> search(@Param("storeId") long storeId, @Param("dateFrom") LocalDateTime dateFrom,
			@Param("dateTo") LocalDateTime dateTo, @Param("number") String number, @Param("status") String status,
			Pageable page);

	// 3.14.0, the Excel file of the list. Its totals are those of HoTicketRepository.salesBySession, exchangeCreditsBySession
	// and HoReturnRepository.returnsBySession, for every session of the filters in one query each: no index starts with the
	// session number, so each of them reads the whole table, and by blocks of sessions it would once per block.

	/** How many sessions the file would have. */
	@Query("select count(s) from HoSession s where " + LIST_FILTERS)
	long countList(@Param("storeId") long storeId, @Param("dateFrom") LocalDateTime dateFrom,
			@Param("dateTo") LocalDateTime dateTo, @Param("number") String number, @Param("status") String status);

	/** [store id, session number, tickets, total amount], as salesBySession. */
	@Query("select t.store.id, t.sessionNumber, count(t), sum(t.totalAmount) from HoTicket t where t.status in :statuses"
			+ " and exists (select s.id from HoSession s where s.store.id = t.store.id and s.sessionNumber = t.sessionNumber and "
			+ LIST_FILTERS + ") group by t.store.id, t.sessionNumber")
	List<Object[]> salesOfList(@Param("storeId") long storeId, @Param("dateFrom") LocalDateTime dateFrom,
			@Param("dateTo") LocalDateTime dateTo, @Param("number") String number, @Param("status") String status,
			@Param("statuses") Collection<String> statuses);

	/** [store id, session number, payment id, amount], as exchangeCreditsBySession. */
	@Query("select t.store.id, t.sessionNumber, p.id, p.amount from HoTicketPayment p join p.ticket t"
			+ " where t.status in :statuses and " + HoTicketRepository.EXCHANGE_CREDIT
			+ " and exists (select s.id from HoSession s where s.store.id = t.store.id and s.sessionNumber = t.sessionNumber and "
			+ LIST_FILTERS + ")")
	List<Object[]> exchangeCreditsOfList(@Param("storeId") long storeId, @Param("dateFrom") LocalDateTime dateFrom,
			@Param("dateTo") LocalDateTime dateTo, @Param("number") String number, @Param("status") String status,
			@Param("statuses") Collection<String> statuses);

	/** [store id, session number, return type, returns, total amount], as returnsBySession. */
	@Query("select r.store.id, r.sessionNumber, r.returnType, count(r), sum(r.totalReturnAmount) from HoReturn r"
			+ " where r.status in :statuses"
			+ " and exists (select s.id from HoSession s where s.store.id = r.store.id and s.sessionNumber = r.sessionNumber and "
			+ LIST_FILTERS + ") group by r.store.id, r.sessionNumber, r.returnType")
	List<Object[]> returnsOfList(@Param("storeId") long storeId, @Param("dateFrom") LocalDateTime dateFrom,
			@Param("dateTo") LocalDateTime dateTo, @Param("number") String number, @Param("status") String status,
			@Param("statuses") Collection<String> statuses);

	/** [session id, face total, net total] of the scanned tickets the stores expected (ConsolidatedSalesService.scannedFaceGap). */
	@Query("select s.id, n.faceTotal, n.netTotal from HoSessionScanned n join n.session s where " + LIST_FILTERS + " order by n.id")
	List<Object[]> scannedOfList(@Param("storeId") long storeId, @Param("dateFrom") LocalDateTime dateFrom,
			@Param("dateTo") LocalDateTime dateTo, @Param("number") String number, @Param("status") String status);

	/** The sessions whose closing or final closing counted one of these methods. Never called with an empty collection. */
	@Query("select distinct s.id from HoSessionCount c join c.session s where c.paymentMethodCode in :codes and " + LIST_FILTERS)
	List<Long> countedWith(@Param("storeId") long storeId, @Param("dateFrom") LocalDateTime dateFrom,
			@Param("dateTo") LocalDateTime dateTo, @Param("number") String number, @Param("status") String status,
			@Param("codes") Collection<String> codes);

	long countByStatus(String status);
}
