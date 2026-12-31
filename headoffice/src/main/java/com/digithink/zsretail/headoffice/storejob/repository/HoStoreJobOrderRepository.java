package com.digithink.zsretail.headoffice.storejob.repository;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.digithink.zsretail.headoffice.storejob.model.HoStoreJobOrder;

public interface HoStoreJobOrderRepository extends JpaRepository<HoStoreJobOrder, Long> {

	List<HoStoreJobOrder> findByStoreId(Long storeId);

	List<HoStoreJobOrder> findByStoreIdAndCodeIn(Long storeId, Collection<String> codes);
}
