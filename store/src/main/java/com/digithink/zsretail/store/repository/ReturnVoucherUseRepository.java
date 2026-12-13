package com.digithink.zsretail.store.repository;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.store.model.ReturnVoucherUse;

/** 3.7.0, exchange part 3f: the uses of this store's vouchers made in other stores (return_voucher_use). */
public interface ReturnVoucherUseRepository extends JpaRepository<ReturnVoucherUse, Long> {

	boolean existsByReturnVoucherIdAndStoreCodeAndSalesNumber(Long returnVoucherId, String storeCode, String salesNumber);

	List<ReturnVoucherUse> findByReturnVoucherIdOrderByUsedAtAscIdAsc(Long returnVoucherId);

	/**
	 * After the step 3 screen test: per voucher of these, its uses in other stores, [voucher id, count, total amount]
	 * (the Returns list's "used elsewhere" mark); a voucher without any is not in the result.
	 */
	@Query("select u.returnVoucher.id, count(u), sum(u.amount) from ReturnVoucherUse u where u.returnVoucher.id in :ids"
			+ " group by u.returnVoucher.id")
	List<Object[]> sumByVoucherIds(@Param("ids") Collection<Long> ids);
}
