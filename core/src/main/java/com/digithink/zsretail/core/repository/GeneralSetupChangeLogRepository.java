package com.digithink.zsretail.core.repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

import com.digithink.zsretail.core.model.GeneralSetupChangeLog;

public interface GeneralSetupChangeLogRepository extends _BaseRepository<GeneralSetupChangeLog, Long> {

	/** 3.12.0: the changes of these settings since then, the last one first (TaxStampRule). */
	List<GeneralSetupChangeLog> findByCodeInAndCreatedAtGreaterThanEqualOrderByIdDesc(Collection<String> codes, LocalDateTime since);
}
