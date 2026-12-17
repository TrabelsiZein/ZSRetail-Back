package com.digithink.zsretail.store.repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.repository._BaseRepository;
import com.digithink.zsretail.store.model.PaymentChangeLog;

public interface PaymentChangeLogRepository extends _BaseRepository<PaymentChangeLog, Long> {

	List<PaymentChangeLog> findBySalesHeaderOrderByCreatedAtDesc(SalesHeader salesHeader);

	/** 3.1.0: the payment method changes made on a session's tickets after the given time (the ticket Z: after closing). */
	long countBySalesHeaderCashierSessionAndCreatedAtAfter(CashierSession cashierSession, LocalDateTime after);

	/**
	 * 3.9.0, "passation de caisse" (HolderDifferences): {session id, when the ticket was paid, when its method was changed,
	 * the amount, the old method's type, the new one's, the change given before, after} of these sessions' tickets.
	 */
	@Query("SELECT s.cashierSession.id, p.createdAt, l.createdAt, l.amount, o.type, n.type, l.changeAmountOld,"
			+ " l.changeAmountNew FROM PaymentChangeLog l JOIN l.salesHeader s JOIN l.payment p JOIN l.oldPaymentMethod o"
			+ " JOIN l.newPaymentMethod n WHERE s.cashierSession.id IN :ids ORDER BY l.id")
	List<Object[]> methodChangesOf(@Param("ids") Collection<Long> ids);
}
