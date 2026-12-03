package com.digithink.zsretail.store.transfer.repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.repository._BaseRepository;
import com.digithink.zsretail.store.transfer.model.TransferReceptionLine;
import com.digithink.zsretail.store.transfer.model.TransferReceptionStatus;

/**
 * 3.6.0, Réception transfert: the lines of the receptions. A count changes only by the two statements below (a scan:
 * +1, a reset: 0), each one statement that also checks the line's ceiling and that its reception is IN_PROGRESS, so two
 * people scanning at once never count above the quantity in transit, and nothing is counted once the validation took
 * the reception. No other write of qty_counted exists (scan only: no count typed or sent).
 */
public interface TransferReceptionLineRepository extends _BaseRepository<TransferReceptionLine, Long> {

	/** The lines of a reception in the ERP's order (line number, then as copied). */
	List<TransferReceptionLine> findByReception_IdOrderByLineNoAscIdAsc(Long receptionId);

	/** The lines of one local item in a reception, in the ERP's order (a scan fills the first one not full). */
	List<TransferReceptionLine> findByReception_IdAndItemIdOrderByLineNoAscIdAsc(Long receptionId, Long itemId);

	/**
	 * Step B5, the history: per reception of the page, {reception id, lines, total in transit, total counted}, one
	 * query for the page.
	 */
	@Query("select l.reception.id, count(l), sum(l.qtyInTransit), sum(l.qtyCounted) from TransferReceptionLine l"
			+ " where l.reception.id in :receptionIds group by l.reception.id")
	List<Object[]> totals(@Param("receptionIds") java.util.Collection<Long> receptionIds);

	/** One scan: +1 on the line if it stays within its quantity in transit; 1 when counted, 0 when not. */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("update TransferReceptionLine l set l.qtyCounted = l.qtyCounted + 1, l.updatedAt = :at, l.updatedBy = :user"
			+ " where l.id = :lineId and l.reception.id = :receptionId and l.qtyCounted + 1 <= l.qtyInTransit"
			+ " and exists (select r.id from TransferReception r where r.id = :receptionId and r.status = :open)")
	int countOne(@Param("receptionId") Long receptionId, @Param("lineId") Long lineId,
			@Param("open") TransferReceptionStatus open, @Param("user") String user, @Param("at") LocalDateTime at);

	/** A line back to 0; 1 when reset, 0 when the line is not the reception's or the reception is not open. */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("update TransferReceptionLine l set l.qtyCounted = :zero, l.updatedAt = :at, l.updatedBy = :user"
			+ " where l.id = :lineId and l.reception.id = :receptionId"
			+ " and exists (select r.id from TransferReception r where r.id = :receptionId and r.status = :open)")
	int resetCount(@Param("receptionId") Long receptionId, @Param("lineId") Long lineId,
			@Param("open") TransferReceptionStatus open, @Param("zero") BigDecimal zero, @Param("user") String user,
			@Param("at") LocalDateTime at);

	/** Step B4, the validation: a line's quantity in transit as the ERP gives it now (its count kept). */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("update TransferReceptionLine l set l.qtyInTransit = :qty, l.updatedAt = :at, l.updatedBy = :user"
			+ " where l.id = :lineId")
	int setInTransit(@Param("lineId") Long lineId, @Param("qty") BigDecimal qty, @Param("user") String user,
			@Param("at") LocalDateTime at);

	/** Step B4, the validation: the ERP's quantityReceived of a line before the receipt is sent (the verification's). */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("update TransferReceptionLine l set l.bcQtyReceivedBefore = :qty where l.id = :lineId")
	int setReceivedBefore(@Param("lineId") Long lineId, @Param("qty") BigDecimal qty);

	/** Step B4: no receipt sent any more (back to IN_PROGRESS): the snapshots forgotten. */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("update TransferReceptionLine l set l.bcQtyReceivedBefore = null where l.reception.id = :receptionId")
	int clearReceivedBefore(@Param("receptionId") Long receptionId);
}
