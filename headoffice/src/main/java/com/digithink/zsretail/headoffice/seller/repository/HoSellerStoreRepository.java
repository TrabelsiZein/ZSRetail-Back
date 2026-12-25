package com.digithink.zsretail.headoffice.seller.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.digithink.zsretail.headoffice.seller.model.HoSellerStore;

public interface HoSellerStoreRepository extends JpaRepository<HoSellerStore, Long> {

	List<HoSellerStore> findBySellerId(Long sellerId);
}
