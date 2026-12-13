package com.digithink.zsretail.store.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Repository;

import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository._BaseRepository;

@Repository
public interface ReturnVoucherRepository extends _BaseRepository<ReturnVoucher, Long> {
	
	Optional<ReturnVoucher> findByVoucherNumber(String voucherNumber);
	
	List<ReturnVoucher> findByCustomer(Customer customer);
	
	List<ReturnVoucher> findByStatus(TransactionStatus status);
	
	List<ReturnVoucher> findByStatusAndExpiryDateAfter(TransactionStatus status, LocalDate expiryDate);
	
	List<ReturnVoucher> findByStatusAndExpiryDateBefore(TransactionStatus status, LocalDate expiryDate);

	/** 3.7.0, exchange 3f: the voucher of this number, its row locked until the transaction ends (a use copied down). */
	@org.springframework.data.jpa.repository.Lock(javax.persistence.LockModeType.PESSIMISTIC_WRITE)
	@org.springframework.data.jpa.repository.Query("select v from ReturnVoucher v where v.voucherNumber = :number")
	Optional<ReturnVoucher> lockByVoucherNumber(@org.springframework.data.repository.query.Param("number") String number);
}

