package com.digithink.zsretail.headoffice.storeuser.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.digithink.zsretail.headoffice.storeuser.model.HoUserStore;

public interface HoUserStoreRepository extends JpaRepository<HoUserStore, Long> {

	List<HoUserStore> findByUserId(Long userId);
}
