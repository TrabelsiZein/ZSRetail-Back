package com.digithink.zsretail.headoffice.repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.repository._BaseRepository;
import com.digithink.zsretail.headoffice.model.HoTicket;

public interface HoTicketRepository extends _BaseRepository<HoTicket, Long> {

	/** The filters of the tickets list, and of its Excel files (HoTicketsExport): {@link #search}'s parameters. */
	String LIST_FILTERS = "(:storeId = 0L or t.store.id = :storeId)"
			+ " and t.salesDate >= :dateFrom and t.salesDate <= :dateTo and lower(t.salesNumber) like :number"
			+ " and (:status = '' or t.status = :status) and (:sessionNumber = '' or t.sessionNumber = :sessionNumber)";

	/** Before {@link #LIST_FILTERS} when a convention is chosen, never optional ({@link #searchByConvention}). */
	String CONVENTION_FILTER = "t.conventionCode = :conventionCode and ";

	/** A payment p of a ticket t that is an exchange's credit: {@link #exchangeCreditsBySession} says why it is read so. */
	String EXCHANGE_CREDIT = "t.exchangeReturnNumber is not null and p.lineNo = 1"
			+ " and not exists (select r.id from HoReturn r where r.store.id = t.store.id"
			+ " and r.returnNumber = t.exchangeReturnNumber and coalesce(r.totalReturnAmount, 0.0) <= 0.0)";

	Optional<HoTicket> findByStoreIdAndSalesNumber(Long storeId, String salesNumber);

	/**
	 * 3.7.0, exchange 2b: every copy with this number, whatever its store, the store fetched (more than one: the number is
	 * ambiguous, never one picked). On ix_ho_ticket_sales_number.
	 */
	@Query("select t from HoTicket t join fetch t.store where t.salesNumber = :number")
	List<HoTicket> findAllBySalesNumber(@Param("number") String number);

	/**
	 * 3.7.0, exchange 2b: the ticket's row locked until the transaction ends (PESSIMISTIC_WRITE: SQL Server's updlock,
	 * holdlock, rowlock), by its primary key so only this row is locked: two live returns of one ticket count and save one
	 * after the other.
	 */
	@Lock(javax.persistence.LockModeType.PESSIMISTIC_WRITE)
	@Query("select t from HoTicket t where t.id = :id")
	Optional<HoTicket> lockById(@Param("id") Long id);

	/** Task 3.3: tickets of every store whose header discount came from this promotion code. */
	long countByPromotionCode(String promotionCode);

	/** Task 3.3: ticket lines of every store discounted by this promotion code. */
	@Query("select count(l) from HoTicketLine l where l.promotionCode = :code")
	long countLinesByPromotionCode(@Param("code") String code);

	/**
	 * Task 2.5: the tickets list. No parameter is null (SQL Server cannot type a null date): storeId 0 = every store,
	 * number "%" = any, status and sessionNumber "" = any; the dates are always given.
	 */
	@Query("select t from HoTicket t where " + LIST_FILTERS)
	Page<HoTicket> search(@Param("storeId") long storeId, @Param("dateFrom") LocalDateTime dateFrom,
			@Param("dateTo") LocalDateTime dateTo, @Param("number") String number, @Param("status") String status,
			@Param("sessionNumber") String sessionNumber, Pageable page);

	/**
	 * 3.6.0, conventions step 5, B5: the tickets list of one convention (the copies' code), the other filters as
	 * {@link #search}. Its own query, the convention never optional (no {@code :code = ''}), so SQL Server seeks
	 * ix_ho_ticket_convention_history (convention_code, sales_date), filtered on the convention copies: measured at ZEN's
	 * size, a convention without tickets in 3 reads (9.5 million and 10.5 s through the date index), a page 34, the
	 * whole network's count of the largest convention 1,592 (docs/modules/conventions.md, "The convention in the
	 * histories").
	 */
	@Query("select t from HoTicket t where " + CONVENTION_FILTER + LIST_FILTERS)
	Page<HoTicket> searchByConvention(@Param("conventionCode") String conventionCode, @Param("storeId") long storeId,
			@Param("dateFrom") LocalDateTime dateFrom, @Param("dateTo") LocalDateTime dateTo,
			@Param("number") String number, @Param("status") String status,
			@Param("sessionNumber") String sessionNumber, Pageable page);

	/** Task 2.5: [ticket id, number of lines] for these tickets. Never called with an empty collection. */
	@Query("select l.ticket.id, count(l) from HoTicketLine l where l.ticket.id in :ids group by l.ticket.id")
	List<Object[]> countLines(@Param("ids") Collection<Long> ids);

	/** Task 2.5: [ticket id, number of payments] for these tickets. Never called with an empty collection. */
	@Query("select p.ticket.id, count(p) from HoTicketPayment p where p.ticket.id in :ids group by p.ticket.id")
	List<Object[]> countPayments(@Param("ids") Collection<Long> ids);

	/**
	 * Task 2.5: [store id, session number, tickets, total amount] of the tickets with these statuses in these sessions.
	 * The store and number lists are crossed: the caller keeps only its own (store, session) pairs.
	 */
	@Query("select t.store.id, t.sessionNumber, count(t), sum(t.totalAmount) from HoTicket t"
			+ " where t.store.id in :storeIds and t.sessionNumber in :sessionNumbers and t.status in :statuses"
			+ " group by t.store.id, t.sessionNumber")
	List<Object[]> salesBySession(@Param("storeIds") Collection<Long> storeIds,
			@Param("sessionNumbers") Collection<String> sessionNumbers, @Param("statuses") Collection<String> statuses);

	/**
	 * 3.9.0, session details, "Ventes par caissier": [cashier login, cashier name, tickets, total amount] of the tickets
	 * with these statuses of one store's session, by the cashier each ticket's copy carries.
	 */
	@Query("select t.cashierLogin, t.cashierName, count(t), sum(t.totalAmount) from HoTicket t"
			+ " where t.store.id = :storeId and t.sessionNumber = :sessionNumber and t.status in :statuses"
			+ " group by t.cashierLogin, t.cashierName")
	List<Object[]> cashiersOfSession(@Param("storeId") Long storeId, @Param("sessionNumber") String sessionNumber,
			@Param("statuses") Collection<String> statuses);

	/**
	 * 3.12.0: [store id, session number, payment id, amount] of the credits of the exchanges in these sessions, the tickets
	 * salesBySession counts: the credit is in the ticket's total and nobody can count it (the store's ExchangeCredits). The
	 * copies carry no mark of the credit; it is the first payment of an exchange's new ticket (the store adds it before the
	 * customer's payments, the copy keeps the store's order), except when the goods given back were worth nothing: no
	 * credit payment then. So every copy already received is read right, whatever the store's version. The store and number
	 * lists are crossed: the caller keeps only its own (store, session) pairs.
	 */
	@Query("select t.store.id, t.sessionNumber, p.id, p.amount from HoTicketPayment p join p.ticket t"
			+ " where t.store.id in :storeIds and t.sessionNumber in :sessionNumbers and t.status in :statuses"
			+ " and " + EXCHANGE_CREDIT)
	List<Object[]> exchangeCreditsBySession(@Param("storeIds") Collection<Long> storeIds,
			@Param("sessionNumbers") Collection<String> sessionNumbers, @Param("statuses") Collection<String> statuses);

	/**
	 * Session details, payment summary: [ticket id, payment method code, payment method name, amount, payment id] of every
	 * payment of the tickets with these statuses of one store's session (the tickets salesBySession counts). One query.
	 */
	@Query("select p.ticket.id, p.paymentMethodCode, p.paymentMethodName, p.amount, p.id from HoTicketPayment p"
			+ " where p.ticket.store.id = :storeId and p.ticket.sessionNumber = :sessionNumber"
			+ " and p.ticket.status in :statuses")
	List<Object[]> paymentsBySession(@Param("storeId") Long storeId, @Param("sessionNumber") String sessionNumber,
			@Param("statuses") Collection<String> statuses);

	/** Task 2.5: one row [tickets, total amount] of the tickets with these statuses sold in [from, to). */
	@Query("select count(t), sum(t.totalAmount) from HoTicket t"
			+ " where t.salesDate >= :from and t.salesDate < :to and t.status in :statuses")
	List<Object[]> salesBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
			@Param("statuses") Collection<String> statuses);

	/** Task 2.5: the tickets of these stores with these numbers (the returned tickets of a returns page). */
	List<HoTicket> findByStoreIdInAndSalesNumberIn(Collection<Long> storeIds, Collection<String> salesNumbers);

	/** 3.14.0, the Excel file of the returns: [store id, number, date] of the tickets with these numbers, every store (ix_ho_ticket_sales_number). */
	@Query("select t.store.id, t.salesNumber, t.salesDate from HoTicket t where t.salesNumber in :numbers")
	List<Object[]> salesDatesOf(@Param("numbers") Collection<String> salesNumbers);

	long countByStatus(String status);

	/**
	 * 3.6.0, conventions step 6, N1 (HoConventionUsageService): [convention_use, completed_date, convention_amount] of a
	 * card's sold tickets (COMPLETED, REFUNDED) completed in [from, to) in these stores. Native, on the filtered index
	 * ix_ho_ticket_convention_card (card number, convention code, completed date; the rest included): one Index Seek.
	 * The status literals are varchar (the column's type); the codes are nvarchar as the driver sends them. Never called
	 * with no store.
	 */
	@Query(value = "select t.convention_use, t.completed_date, t.convention_amount from ho_ticket t"
			+ " where t.convention_card_number = :card and t.convention_code = :code"
			+ " and t.completed_date >= :from and t.completed_date < :to"
			+ " and t.status in ('COMPLETED', 'REFUNDED') and t.store_id in (:stores)", nativeQuery = true)
	List<Object[]> conventionTickets(@Param("card") String cardNumber, @Param("code") String conventionCode,
			@Param("from") LocalDateTime from, @Param("to") LocalDateTime to, @Param("stores") Collection<Long> storeIds);
}
