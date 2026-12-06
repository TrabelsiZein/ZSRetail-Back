package com.digithink.zsretail.core.repository;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;

public interface SalesLineRepository extends _BaseRepository<SalesLine, Long> {

	List<SalesLine> findBySalesHeader(SalesHeader salesHeader);

	/** 3.1.0, day journal: the lines of several tickets in one query (never called with an empty list). */
	List<SalesLine> findBySalesHeaderIn(List<SalesHeader> salesHeaders);

	List<SalesLine> findByItem(Item item);

	void deleteBySalesHeader(SalesHeader salesHeader);

	/** 3.1.0: the lines of a session's tickets in one query, the tickets of the given statuses left out (ticket X / Z). */
	@Query("SELECT l FROM SalesLine l JOIN l.salesHeader sh WHERE sh.cashierSession = :session AND sh.status NOT IN :excludedStatuses")
	List<SalesLine> findByCashierSession(@Param("session") CashierSession session, @Param("excludedStatuses") List<TransactionStatus> excludedStatuses);

	/**
	 * 3.1.2, the Journal's gains (store days): one row per line of the finished tickets whose salesDate is in [from, to),
	 * the filter of findFinishedBetween: {ticket id, salesDate, totalAmount, item code, item type, line TTC, line HT,
	 * VAT %, quantity, unit cost}. A projection, no entity (a month at a time).
	 */
	@Query("SELECT sh.id, sh.salesDate, sh.totalAmount, i.itemCode, i.type, l.lineTotalIncludingVat, l.lineTotal,"
			+ " l.vatPercent, l.quantity, l.unitCost FROM SalesLine l JOIN l.salesHeader sh JOIN l.item i"
			+ " WHERE sh.status NOT IN :excluded AND sh.salesDate >= :from AND sh.salesDate < :to")
	List<Object[]> findCostLinesOfFinishedBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
			@Param("excluded") List<TransactionStatus> excluded);

	/**
	 * 3.6.0, conventions limits L1 (ConventionUsage): one row per counted line of these tickets (a card's month, read by
	 * SalesHeaderRepository.conventionTickets): {its convention amount, its quantity, the quantity its returns took back
	 * (returns of the returned status, whatever their date: given back to the month of the original sale)}. By the
	 * tickets' ids on ix_sales_line_sales_header (never a scan of the lines), the returns on
	 * ix_return_line_original_sales_line (db/3.6.0).
	 */
	@Query("SELECT l.conventionAmount, l.quantity, (SELECT COALESCE(SUM(rl.quantity), 0) FROM ReturnLine rl"
			+ " WHERE rl.originalSalesLine = l AND rl.returnHeader.status = :returned) FROM SalesLine l"
			+ " WHERE l.salesHeader.id IN :ticketIds AND l.conventionAmount IS NOT NULL")
	List<Object[]> conventionLines(@Param("ticketIds") java.util.Collection<Long> ticketIds,
			@Param("returned") TransactionStatus returned);

	/**
	 * 3.6.0, conventions step 5, part B1 (store.service.ConventionStatement): every line of these tickets (all the goods
	 * give the ticket's factor): {ticket id, line id, item code, quantity, unit price TTC, line TTC, convention amount}.
	 * By the tickets' ids on ix_sales_line_sales_header, at most 1,000 a call.
	 */
	@Query("SELECT l.salesHeader.id, l.id, i.itemCode, l.quantity, l.unitPriceIncludingVat, l.lineTotalIncludingVat,"
			+ " l.conventionAmount FROM SalesLine l LEFT JOIN l.item i WHERE l.salesHeader.id IN :ticketIds")
	List<Object[]> statementLines(@Param("ticketIds") java.util.Collection<Long> ticketIds);

	/** 3.7.0, sellers: the sellers among these that a ticket line names (used: deactivated, never deleted). */
	@Query("select distinct l.sellerId from SalesLine l where l.sellerId in :ids")
	List<Long> usedSellerIds(@Param("ids") java.util.Collection<Long> ids);

	/** 3.7.0, sellers: a ticket line names this seller. */
	boolean existsBySellerId(Long sellerId);
}
