package com.digithink.zsretail.headoffice.storesetting.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.digithink.zsretail.headoffice.storesetting.StoreSettingsState;
import com.digithink.zsretail.headoffice.storesetting.model.HoCompanyInfo;

public interface HoCompanyInfoRepository extends JpaRepository<HoCompanyInfo, Long> {

	Optional<HoCompanyInfo> findByCode(String code);

	/** A field without the image of the logo. */
	interface Row extends StoreSettingsState.Sent {
		LocalDateTime getChangedAt();

		String getChangedBy();
	}

	/** Every field set, its columns read alone: never the image. */
	List<Row> findAllProjectedBy();
}
