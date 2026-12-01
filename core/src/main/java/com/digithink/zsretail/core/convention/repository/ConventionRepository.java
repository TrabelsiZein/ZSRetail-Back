package com.digithink.zsretail.core.convention.repository;

import java.util.Optional;

import javax.persistence.LockModeType;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.repository._BaseRepository;

/**
 * 3.6.0, conventions step 1: the conventions. The list's filters are Specifications (ConventionService: the state of
 * today, the text).
 */
@Repository
public interface ConventionRepository extends _BaseRepository<Convention, Long> {

	/** The code as stored (the service upper-cases it first). */
	Optional<Convention> findByCode(String code);

	/**
	 * Part B4: the convention read under a row lock held until the transaction ends (SQL Server: updlock, holdlock,
	 * rowlock): two generations of one convention take its counter one after the other.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select c from Convention c where c.id = :id")
	Optional<Convention> lockById(@Param("id") Long id);

	/** Step 2, part B1: the promotions reserved to this convention (a convention with any cannot be deleted). */
	@Query("select count(p) from Promotion p where p.conventionId = :id")
	long countPromotions(@Param("id") Long id);

	/**
	 * Step 2, part B1, the promotion form's choices: the conventions not suspended and not over on this day (in force or
	 * to come), by code. The state of each is worked out by Convention.stateOn, the list's rule.
	 */
	@Query("select c from Convention c where c.status = com.digithink.zsretail.core.convention.enumeration.ConventionStatus.ACTIVE"
			+ " and (c.endDate is null or c.endDate >= :day) order by c.code")
	java.util.List<Convention> findChoosable(@Param("day") java.time.LocalDate day);

	/** Step 2, part B1: the codes of these conventions, [id, code] (the promotions' list and the event log). */
	@Query("select c.id, c.code from Convention c where c.id in :ids")
	java.util.List<Object[]> findCodes(@Param("ids") java.util.Collection<Long> ids);

	/** Step 6, part D1: the conventions of these codes (a page of the copies down: at most 500 codes, on uk_convention_code). */
	java.util.List<Convention> findByCodeIn(java.util.Collection<String> codes);

	/** Step 6, part D1: every code, in creation order (the copies down's startup backfill). */
	@Query("select c.code from Convention c order by c.id")
	java.util.List<String> allCodes();
}
