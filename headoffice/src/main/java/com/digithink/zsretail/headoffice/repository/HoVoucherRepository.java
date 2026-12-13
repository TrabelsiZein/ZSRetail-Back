package com.digithink.zsretail.headoffice.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.repository._BaseRepository;
import com.digithink.zsretail.headoffice.model.HoVoucher;

/** 3.7.0, exchange part 3c: the head office's voucher registry (ho_voucher). */
public interface HoVoucherRepository extends _BaseRepository<HoVoucher, Long> {

	Optional<HoVoucher> findByStoreIdAndVoucherNumber(Long storeId, String voucherNumber);

	/** Every store's voucher with this number, its store fetched (one query). */
	@Query("select v from HoVoucher v join fetch v.store where v.voucherNumber = :number order by v.id")
	List<HoVoucher> findAllByNumber(@Param("number") String number);

	/** The store's vouchers in this status (the snapshot closes those it does not name). */
	List<HoVoucher> findAllByStoreIdAndStatus(Long storeId, String status);

	/** The voucher's row locked until the transaction ends (a hold counts what is left under it), its store fetched. */
	@Lock(javax.persistence.LockModeType.PESSIMISTIC_WRITE)
	@Query("select v from HoVoucher v where v.id = :id")
	Optional<HoVoucher> lockById(@Param("id") Long id);
}
