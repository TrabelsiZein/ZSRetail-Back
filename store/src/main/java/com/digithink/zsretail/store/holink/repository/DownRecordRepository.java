package com.digithink.zsretail.store.holink.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.repository._BaseRepository;
import com.digithink.zsretail.store.holink.dto.DownRecordRowDTO;
import com.digithink.zsretail.store.holink.enumeration.DownRecordStatus;
import com.digithink.zsretail.store.holink.model.DownRecord;

public interface DownRecordRepository extends _BaseRepository<DownRecord, Long> {

	/**
	 * 3.6.0 (conventions step 6, D4): the query of {@link #findByDomainAndRecordCode}, native, the domain and the code
	 * cast to the columns' varchar, as HoDownSequenceRepository does: the driver sends text as nvarchar, and a varchar
	 * column compared with an nvarchar value was scanned (store D, 5,014 rows: 36 logical reads; cast, a seek on
	 * uk_hol_down_record: 2). The reads of many codes (rowsOf) and of a domain (toRetry) scan either way at their sizes.
	 */
	String ONE_RECORD = "select r.* from hol_down_record r where r.domain = cast(:domain as varchar(20))"
			+ " and r.record_code = cast(:code as varchar(100))";

	@Query(value = ONE_RECORD, nativeQuery = true)
	Optional<DownRecord> findOneOfDomain(@Param("domain") String domain, @Param("code") String recordCode);

	/** The row of one record (track without the page's rows, remove, find): a seek on uk_hol_down_record. */
	default Optional<DownRecord> findByDomainAndRecordCode(DataDomain domain, String recordCode) {
		return findOneOfDomain(domain.name(), recordCode);
	}

	/** The rows of these codes, one query for a page of copies down (DownRecordLog.rowsOf). */
	List<DownRecord> findByDomainAndRecordCodeIn(DataDomain domain, Collection<String> recordCodes);

	List<DownRecord> findByDomainAndStatusIn(DataDomain domain, Collection<DownRecordStatus> statuses);

	/** The rows to check (DownRecordLog.list): every column but the payload, sorted and paged by the database. */
	String TO_CHECK = "select new com.digithink.zsretail.store.holink.dto.DownRecordRowDTO(r.recordCode, r.recordName, r.status,"
			+ " r.reason, r.info, r.receivedAt, r.statusSince) from DownRecord r"
			+ " where r.domain = :domain and r.status in :statuses order by r.status, r.recordCode";

	String TO_CHECK_COUNT = "select count(r) from DownRecord r where r.domain = :domain and r.status in :statuses";

	/**
	 * A page of a domain's rows of these statuses, by status then code. The status is stored as its name: with only
	 * ERROR and WAITING asked (APPLIED is never listed), ERROR comes first.
	 */
	@Query(value = TO_CHECK, countQuery = TO_CHECK_COUNT)
	Page<DownRecordRowDTO> findToCheck(@Param("domain") DataDomain domain,
			@Param("statuses") Collection<DownRecordStatus> statuses, Pageable page);

	/** [status, count] of a domain's rows. */
	@Query("select r.status, count(r) from DownRecord r where r.domain = :domain group by r.status")
	List<Object[]> countByStatus(@Param("domain") DataDomain domain);
}
