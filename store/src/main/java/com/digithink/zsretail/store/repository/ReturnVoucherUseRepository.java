package com.digithink.zsretail.store.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.digithink.zsretail.store.model.ReturnVoucherUse;

/** 3.7.0, exchange part 3f: the uses of this store's vouchers made in other stores (return_voucher_use). */
public interface ReturnVoucherUseRepository extends JpaRepository<ReturnVoucherUse, Long> {

	boolean existsByReturnVoucherIdAndStoreCodeAndSalesNumber(Long returnVoucherId, String storeCode, String salesNumber);

	List<ReturnVoucherUse> findByReturnVoucherIdOrderByUsedAtAscIdAsc(Long returnVoucherId);
}
