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

	/**
	 * 3.6.0 (ZEN): the convention's accepted payment methods' codes (empty: every method), one query on the primary key of
	 * convention_payment_method, without the convention's row (the till's card answer, the sale check).
	 */
	@Query("select m from Convention c join c.acceptedPaymentMethodCodes m where c.id = :id")
	java.util.List<String> findAcceptedPaymentMethodCodes(@Param("id") Long id);

	/** Step 2, part B1: the promotions reserved to this convention (a convention with any cannot be deleted). */
	@Query("select count(p) from Promotion p where p.conventionId = :id")
	long countPromotions(@Param("id") Long id);

	/** 3.12.0: the conventions that accept one of these payment method codes (ConventionPaymentMethods.key: upper case). */
	@Query("select distinct c from Convention c join c.acceptedPaymentMethodCodes m where upper(trim(m)) in :keys")
	java.util.List<Convention> findAccepting(@Param("keys") java.util.Collection<String> keys);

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

	/**
	 * Step 6, part D2 (a store whose promotions are the head office's): its own conventions still active (origin LOCAL or
	 * null), suspended at each pull.
	 */
	@Query("select c from Convention c where c.status = com.digithink.zsretail.core.convention.enumeration.ConventionStatus.ACTIVE"
			+ " and (c.origin is null or c.origin <> com.digithink.zsretail.core.model.enumeration.RecordOrigin.HEAD_OFFICE)")
	java.util.List<Convention> findActiveLocal();

	/**
	 * Step 6, part D2: a convention removed at the head office is deleted here only when no ticket ever used it: its
	 * tickets (the card's convention, or a NO_CARD ticket), the tickets of its cards, the lines priced by its promotions.
	 * Read once per convention removed (rare: the head office deletes only a convention without card or promotion); the
	 * columns have no index of their own, the tickets of a card are on ix_sales_header_convention_card.
	 */
	@Query("select count(h) from SalesHeader h where h.conventionId = :id or h.conventionCardId in"
			+ " (select k.id from ConventionCard k where k.convention.id = :id)")
	long countTickets(@Param("id") Long id);

	@Query("select count(l) from SalesLine l where l.conventionId = :id")
	long countTicketLines(@Param("id") Long id);
}
