package com.digithink.zsretail.core.repository;

import java.util.List;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;

public interface PaymentRepository extends _BaseRepository<Payment, Long> {

	List<Payment> findByStatus(TransactionStatus status);

	List<Payment> findBySalesHeader(SalesHeader salesHeader);

	/** 3.1.0, day journal: the payments of several tickets in one query (never called with an empty list). */
	List<Payment> findBySalesHeaderIn(List<SalesHeader> salesHeaders);

	List<Payment> findByPaymentMethod(PaymentMethod paymentMethod);

	@Query("SELECT p FROM Payment p JOIN p.salesHeader sh WHERE sh.cashierSession = :session AND sh.status NOT IN :excludedStatuses")
	List<Payment> findByCashierSession(@Param("session") CashierSession session, @Param("excludedStatuses") List<TransactionStatus> excludedStatuses);

	/**
	 * 3.7.0, exchange part 3g: the payments of this store's finished tickets made with a voucher (its number as their
	 * reference), oldest first: the voucher's uses here (the return's detail). A pending or cancelled ticket used none.
	 * After the step 3 screen test: the number cast to varchar (SQLServer2012Dialect: varchar(255), the column's type),
	 * so SQL Server seeks the index ix_payment_reference (db/3.7.0) rather than converting the column; the driver sends
	 * text as nvarchar.
	 */
	@Query("SELECT p FROM Payment p JOIN FETCH p.salesHeader sh JOIN p.paymentMethod m"
			+ " WHERE p.paymentReference = cast(:number as string)"
			+ " AND m.type = com.digithink.zsretail.core.model.enumeration.PaymentMethodType.RETURN_VOUCHER"
			+ " AND sh.status IN (com.digithink.zsretail.core.model.enumeration.TransactionStatus.COMPLETED,"
			+ " com.digithink.zsretail.core.model.enumeration.TransactionStatus.REFUNDED)"
			+ " ORDER BY p.paymentDate ASC, p.id ASC")
	List<Payment> findVoucherUses(@Param("number") String number);
}
