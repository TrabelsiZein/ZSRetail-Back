package com.digithink.zsretail.headoffice.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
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

	/**
	 * 3.7.0, exchange part 3g: the network's vouchers for the "Bons du réseau" page, newest first, their store fetched;
	 * each filter ignored when null ({@code number}: a part of it, any case, given as %PART%).
	 */
	@Query(value = "select v from HoVoucher v join fetch v.store s where (:storeId is null or s.id = :storeId)"
			+ " and (:status is null or v.status = :status) and (:number is null or upper(v.voucherNumber) like :number)"
			+ " order by v.voucherDate desc, v.id desc",
			countQuery = "select count(v) from HoVoucher v where (:storeId is null or v.store.id = :storeId)"
					+ " and (:status is null or v.status = :status) and (:number is null or upper(v.voucherNumber) like :number)")
	Page<HoVoucher> search(@Param("storeId") Long storeId, @Param("status") String status, @Param("number") String number,
			Pageable page);

	/** 3.7.0, part 3g: the vouchers in this status (the page's tiles). */
	long countByStatus(String status);
}
