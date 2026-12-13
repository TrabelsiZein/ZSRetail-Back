package com.digithink.zsretail.headoffice.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.repository._BaseRepository;
import com.digithink.zsretail.headoffice.model.HoDownChange;

public interface HoDownChangeRepository extends _BaseRepository<HoDownChange, Long> {

	Optional<HoDownChange> findByDomainAndRecordCodeAndStoreId(DataDomain domain, String recordCode, Long storeId);

	Optional<HoDownChange> findByDomainAndRecordCodeAndStoreIdIsNull(DataDomain domain, String recordCode);

	/** Stock points, step 3a: the rows of one store for these codes (a bulk recording). */
	List<HoDownChange> findByDomainAndStoreIdAndRecordCodeIn(DataDomain domain, Long storeId,
			java.util.Collection<String> recordCodes);

	/**
	 * The query of {@link #findChanged}, native: the driver sends the domain as nvarchar, the column is varchar; cast, SQL
	 * Server seeks ix_ho_down_change_pull from the cursor and reads the index alone (without the cast it read the whole
	 * table at every page: 552 reads for 43,843 rows, ZEN's test head office). 3.7.0, loyalty members step 2c: the rows
	 * themselves, no "group by", ordered as the index (change_version, store_id, record_code): SQL Server seeks from the
	 * cursor and stops after the page's rows. The "group by code, order by max" of before read and sorted every change
	 * left after the cursor at each page (158,988 rows, 1,348 reads, 205 ms for one page of 100 with 198k members
	 * imported; ordered by number and code without store_id it still sorted them all), a store's whole pull costing the
	 * square of its changes; now 26 reads and 4 ms for 100, 33 reads and 3 ms for 1,000, whatever is left. A code with
	 * two rows (the every-store row and the store's own) may come twice, at each of its numbers: the feed keeps it once
	 * per page; twice across pages, the store applies the same copy again (unchanged). A number belongs to one code, so
	 * a page cut between two rows of one number has delivered that code already.
	 */
	String CHANGED = "select c.record_code, c.change_version from ho_down_change c"
			+ " where c.domain = cast(:domain as varchar(20)) and c.change_version > :after and c.change_version <= :upTo"
			+ " and (c.store_id = :storeId or c.store_id is null)"
			+ " order by c.change_version, c.store_id, c.record_code";

	@Query(value = CHANGED, nativeQuery = true)
	List<Object[]> findChangedOfDomain(@Param("domain") String domain, @Param("storeId") long storeId,
			@Param("after") long after, @Param("upTo") long upTo, Pageable page);

	/**
	 * [code, change number] of the change rows of a domain for this store (its own rows and the every-store rows) after
	 * {@code after} and up to {@code upTo}, oldest change first. The page bounds the number of rows (a code may come twice,
	 * once per row).
	 */
	default List<Object[]> findChanged(DataDomain domain, long storeId, long after, long upTo, Pageable page) {
		return findChangedOfDomain(domain.name(), storeId, after, upTo, page);
	}

	/** Every code of a domain that has a change row (the startup backfill). */
	@Query("select distinct c.recordCode from HoDownChange c where c.domain = :domain")
	List<String> findCodes(@Param("domain") DataDomain domain);

	/** 3.7.0, exchange 3f: the last change number of the domain addressed to this store alone; null when none. */
	@Query("select max(c.changeVersion) from HoDownChange c where c.domain = :domain and c.storeId = :storeId")
	Long findLastVersionForStore(@Param("domain") DataDomain domain, @Param("storeId") Long storeId);
}
