package com.digithink.zsretail.headoffice.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.repository._BaseRepository;
import com.digithink.zsretail.headoffice.model.HoVoucherUse;

/** 3.7.0, exchange part 3c: the uses of the registry's vouchers through the head office (ho_voucher_use). */
public interface HoVoucherUseRepository extends _BaseRepository<HoVoucherUse, Long> {

	/** The use of this key: (voucher, using store, sale number). */
	@Query("select u from HoVoucherUse u where u.voucher.id = :voucherId and u.store.id = :storeId"
			+ " and u.salesNumber = :salesNumber")
	Optional<HoVoucherUse> findByKey(@Param("voucherId") Long voucherId, @Param("storeId") Long storeId,
			@Param("salesNumber") String salesNumber);

	/** A using sale's uses of the vouchers with this number (a release names the number, not the issuing store). */
	@Query("select u from HoVoucherUse u join fetch u.voucher v where v.voucherNumber = :number and u.store.id = :storeId"
			+ " and u.salesNumber = :salesNumber order by u.id")
	List<HoVoucherUse> findBySale(@Param("number") String number, @Param("storeId") Long storeId,
			@Param("salesNumber") String salesNumber);

	/** The amount of the voucher's uses in these states (HOLD and CONFIRMED: what counts against its rest). */
	@Query("select coalesce(sum(u.amount), 0) from HoVoucherUse u where u.voucher.id = :voucherId and u.status in :statuses")
	Double sumByStatus(@Param("voucherId") Long voucherId, @Param("statuses") Collection<String> statuses);

	/** 3.7.0, exchange 3d + 3e (decision 2): the voucher's uses in these states by another store than this one. */
	@Query("select count(u) from HoVoucherUse u where u.voucher.id = :voucherId and u.store.id <> :storeId"
			+ " and u.status in :statuses")
	long countByOtherStores(@Param("voucherId") Long voucherId, @Param("storeId") Long storeId,
			@Param("statuses") Collection<String> statuses);
}
