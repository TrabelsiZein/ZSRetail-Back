package com.digithink.zsretail.headoffice.storesetting.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.digithink.zsretail.headoffice.storesetting.model.HoStoreSetting;

public interface HoStoreSettingRepository extends JpaRepository<HoStoreSetting, Long> {

	java.util.Optional<HoStoreSetting> findByCode(String code);
}
