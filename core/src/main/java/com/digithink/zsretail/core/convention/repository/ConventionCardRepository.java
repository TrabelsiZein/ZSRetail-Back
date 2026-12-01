package com.digithink.zsretail.core.convention.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.repository._BaseRepository;

/**
 * 3.6.0, conventions step 1: the cards. The Cards tab's filters are Specifications (ConventionCards). Part B4: the
 * numbers the till already reads elsewhere (decision 6: an item code, an item barcode, a loyalty card number), as LIKE
 * patterns: "PREFIX-%" for a generation (one query per table whatever the count), the number itself for one card (a
 * number holds A-Z, 0-9 and "-" only: no LIKE character), upper-cased on both sides whatever the collation. Those
 * columns are varchar: the driver's nvarchar parameter reads them by a scan anyway (upper() costs nothing more), cheap
 * at a store's size and run once per generation, never at the till. The cards' own numbers are stored upper-cased:
 * their query seeks uk_convention_card_number.
 */
@Repository
public interface ConventionCardRepository extends _BaseRepository<ConventionCard, Long> {

	/** The number as stored (the service trims and upper-cases it first); unique in the whole installation. */
	Optional<ConventionCard> findByCardNumber(String cardNumber);

	/** Step 3, part C1: the held tickets' cards and their conventions in one query, on the primary key. */
	@Query("select c from ConventionCard c join fetch c.convention where c.id in :ids")
	List<ConventionCard> findWithConventionByIdIn(@Param("ids") Collection<Long> ids);

	/**
	 * Step 2, part B2: the card and its convention in one query (the till's price calls: ConventionResolver), on
	 * uk_convention_card_number; the number as stored (trimmed and upper-cased first).
	 */
	@Query("select c from ConventionCard c join fetch c.convention where c.cardNumber = :number")
	Optional<ConventionCard> findWithConventionByCardNumber(@Param("number") String number);

	/** Part B3: the convention has a card, of any status (its card settings are fixed, it cannot be deleted). */
	boolean existsByConventionId(Long conventionId);

	/**
	 * Part B3: [convention id, status, count] for these conventions, one GROUP BY over ix_convention_card_convention
	 * (convention_id, status): the list's active and blocked counts of a page in one query.
	 */
	@Query("select c.convention.id, c.status, count(c) from ConventionCard c where c.convention.id in :ids"
			+ " group by c.convention.id, c.status")
	List<Object[]> countByStatus(@Param("ids") Collection<Long> ids);

	/** Part B4: these cards of this convention (the others are not found). */
	List<ConventionCard> findByConventionIdAndIdIn(Long conventionId, Collection<Long> ids);

	Optional<ConventionCard> findByIdAndConventionId(Long id, Long conventionId);

	/**
	 * 3.6.0, conventions limits L3: the card's row locked until the transaction ends (PESSIMISTIC_WRITE: SQL Server's
	 * updlock, holdlock, rowlock), by its primary key: two saves of one card count and write one after the other.
	 * Taken before the sale writes anything (a header inserted first could deadlock two saves on the filtered index).
	 */
	@org.springframework.data.jpa.repository.Lock(javax.persistence.LockModeType.PESSIMISTIC_WRITE)
	@Query("select c from ConventionCard c where c.id = :id")
	Optional<ConventionCard> lockById(@Param("id") Long id);

	// ─── Part B4: the numbers already used, by LIKE pattern ──────────

	/** The cards of every convention. */
	@Query("select c.cardNumber from ConventionCard c where c.cardNumber like :pattern")
	List<String> cardNumbersLike(@Param("pattern") String pattern);

	@Query("select i.itemCode from Item i where upper(i.itemCode) like :pattern")
	List<String> itemCodesLike(@Param("pattern") String pattern);

	/** The item's own barcode column (read by the till's scan besides item_barcode). */
	@Query("select i.barcode from Item i where upper(i.barcode) like :pattern")
	List<String> itemOwnBarcodesLike(@Param("pattern") String pattern);

	@Query("select b.barcode from ItemBarcode b where upper(b.barcode) like :pattern")
	List<String> itemBarcodesLike(@Param("pattern") String pattern);

	/** The loyalty members (on a store whose loyalty is the head office's, the copies are written here too). */
	@Query("select m.cardNumber from LoyaltyMember m where upper(m.cardNumber) like :pattern")
	List<String> loyaltyCardsLike(@Param("pattern") String pattern);

	// ─── Part B5: an import's numbers, by list (the caller sends at most 1,000 at a time: SQL Server's 2,100) ──

	/** [number, the code of its convention] for the cards with these numbers. */
	@Query("select c.cardNumber, c.convention.code from ConventionCard c where c.cardNumber in :numbers")
	List<Object[]> cardsIn(@Param("numbers") Collection<String> numbers);

	/*
	 * An import's other numbers: each column read once, whole, and looked up in memory (a store's items, barcodes and
	 * loyalty cards are a few thousand values). An "upper(x) in (1,000 values)" on these varchar columns compared every
	 * row with every value: 5,000 lines took 17 s on store B (2026-11-28), 10 s of it in those queries.
	 */

	@Query("select i.itemCode from Item i where i.itemCode is not null")
	List<String> allItemCodes();

	@Query("select i.barcode from Item i where i.barcode is not null")
	List<String> allItemOwnBarcodes();

	@Query("select b.barcode from ItemBarcode b where b.barcode is not null")
	List<String> allItemBarcodes();

	@Query("select m.cardNumber from LoyaltyMember m where m.cardNumber is not null")
	List<String> allLoyaltyCards();

	/** Part B5, the export: stamps the first export of these cards (the ones already stamped keep their date). */
	@org.springframework.data.jpa.repository.Modifying
	@Query("update ConventionCard c set c.exportedAt = :at where c.id in :ids and c.exportedAt is null")
	int stampExported(@Param("ids") Collection<Long> ids, @Param("at") java.time.LocalDateTime at);

	/**
	 * Step 6, part D1, the copies down: [card number, its convention's code, status, holder name, holder employee
	 * number] of these numbers (a page: at most 500, on uk_convention_card_number). Never the phone, never exported_at.
	 */
	@Query("select c.cardNumber, v.code, c.status, c.holderName, c.holderEmployeeNo from ConventionCard c"
			+ " join c.convention v where c.cardNumber in :numbers")
	List<Object[]> copiesOf(@Param("numbers") Collection<String> numbers);

	/**
	 * Step 6, part D2 (a store): the cards of these numbers with their convention, one query for a page of the copies
	 * down (at most 500, on uk_convention_card_number).
	 */
	@Query("select c from ConventionCard c join fetch c.convention where c.cardNumber in :numbers")
	List<ConventionCard> findWithConventionByCardNumberIn(@Param("numbers") Collection<String> numbers);

	/** Step 6, part D1: every card number, in creation order (the copies down's startup backfill). */
	@Query("select c.cardNumber from ConventionCard c order by c.id")
	List<String> allNumbers();
}
