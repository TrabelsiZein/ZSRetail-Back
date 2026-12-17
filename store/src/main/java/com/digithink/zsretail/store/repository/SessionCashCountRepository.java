package com.digithink.zsretail.store.repository;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.enumeration.CounterType;
import com.digithink.zsretail.core.repository._BaseRepository;
import com.digithink.zsretail.store.model.SessionCashCount;

public interface SessionCashCountRepository extends _BaseRepository<SessionCashCount, Long> {

	List<SessionCashCount> findByCashierSession(CashierSession cashierSession);

	List<SessionCashCount> findByCashierSessionAndCounterType(CashierSession cashierSession, CounterType counterType);

	/** 3.9.0: {session id, who counted, the method's id and type (null: cash without a method), the total} of the rows. */
	@Query("SELECT c.cashierSession.id, c.counterType, m.id, m.type, c.lineTotal FROM SessionCashCount c"
			+ " LEFT JOIN c.paymentMethod m WHERE c.cashierSession.id IN :ids")
	List<Object[]> countRowsOf(@Param("ids") Collection<Long> ids);
}

