package com.digithink.zsretail.core.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.enumeration.RecordOrigin;

public interface LoyaltyMemberRepository extends _BaseRepository<LoyaltyMember, Long>, LoyaltyMemberCardQueries {

	Optional<LoyaltyMember> findByCardNumber(String cardNumber);

	// Step 4: findByCardNumberIn (the head office's copies down): since 3.7.0 step 2c in LoyaltyMemberCardQueries

	/**
	 * 3.7.0 (loyalty members step 1): the highest sequence of the cards of a prefix, for the next card number
	 * (LoyaltyCardNumbers.next): among the cards matching the LIKE pattern (escape '!'; any case, as the unique index), those
	 * whose part after the prefix's {@code prefixLength} characters is 1 to 18 digits; null when there is none. Computed by
	 * SQL Server: before, the network numbering read every card of its prefix into the application, and the store's
	 * LYL-000001 cast to an int. The pattern is cast to the column's varchar: sent as nvarchar, the LIKE scanned the unique
	 * index (seek with the cast; plans checked on pos_headoffice). A CASE guards the cast, as before.
	 */
	@Query(value = "SELECT MAX(CASE WHEN LEN(card_number) > :prefixLength AND LEN(card_number) <= :prefixLength + 18"
			+ " AND SUBSTRING(card_number, :prefixLength + 1, 18) NOT LIKE '%[^0-9]%'"
			+ " THEN CAST(SUBSTRING(card_number, :prefixLength + 1, 18) AS BIGINT) END)"
			+ " FROM loyalty_member WHERE card_number LIKE CAST(:pattern AS VARCHAR(100)) ESCAPE '!'", nativeQuery = true)
	Long findMaxCardSequence(@Param("pattern") String pattern, @Param("prefixLength") int prefixLength);

	/**
	 * 3.7.0 (loyalty members step 1): every card number, in creation order: the head office's copies down backfill reads
	 * the codes only (before, every member as an entity, with its customer and function, at each start).
	 */
	@Query("select m.cardNumber from LoyaltyMember m order by m.id")
	List<String> findAllCardNumbers();

	/**
	 * Step 4: active members not from this origin (null counts as LOCAL): on a store whose loyalty is owned by the head
	 * office, the members made before the switch, set inactive at the pull.
	 */
	@Query("select m from LoyaltyMember m where m.active = true and (m.origin is null or m.origin <> :origin)")
	List<LoyaltyMember> findActiveNotFrom(@Param("origin") RecordOrigin origin);

	List<LoyaltyMember> findByCustomer(Customer customer);

	/** A list, not an Optional: members saved before the phone became unique may share a number. */
	List<LoyaltyMember> findByPhone(String phone);

	/**
	 * The POS search (LoyaltyAPI GET /member/search): the card number, the first name, the last name, the phone, and
	 * (3.5.0) the full name in both orders ("Test Tombola", "Tombola Test"), each holding the text, in any case. 3.7.0
	 * (loyalty members step 1): the active members only, in the query (the service filtered them after), oldest first (the
	 * order the rows came in before), as many as the page asks (the service asks one more than it shows, to know the list
	 * is cut). A card number typed whole is found before, by {@link #findByCardNumber}.
	 */
	@Query("SELECT m FROM LoyaltyMember m WHERE m.active = true AND (" +
		   "LOWER(m.cardNumber) LIKE LOWER(CONCAT('%', :query, '%')) OR " +
		   "LOWER(m.firstName) LIKE LOWER(CONCAT('%', :query, '%')) OR " +
		   "LOWER(m.lastName) LIKE LOWER(CONCAT('%', :query, '%')) OR " +
		   "LOWER(CONCAT(m.firstName, ' ', m.lastName)) LIKE LOWER(CONCAT('%', :query, '%')) OR " +
		   "LOWER(CONCAT(m.lastName, ' ', m.firstName)) LIKE LOWER(CONCAT('%', :query, '%')) OR " +
		   "m.phone LIKE CONCAT('%', :query, '%')) ORDER BY m.id")
	List<LoyaltyMember> searchMembers(@Param("query") String query, Pageable page);

	@Query("SELECT m FROM LoyaltyMember m WHERE " +
		   "(:search IS NULL OR :search = '' OR " +
		   "LOWER(m.cardNumber) LIKE LOWER(CONCAT('%', :search, '%')) OR " +
		   "LOWER(m.firstName) LIKE LOWER(CONCAT('%', :search, '%')) OR " +
		   "LOWER(m.lastName) LIKE LOWER(CONCAT('%', :search, '%')) OR " +
		   "m.phone LIKE CONCAT('%', :search, '%'))")
	Page<LoyaltyMember> findAllBySearchTerm(@Param("search") String search, Pageable pageable);

	/** 3.3.0, communication step 5: {@link #findAllBySearchTerm} with the members' consent to receive messages. */
	@Query("SELECT m FROM LoyaltyMember m WHERE m.messageConsent = :consent AND " +
		   "(:search IS NULL OR :search = '' OR " +
		   "LOWER(m.cardNumber) LIKE LOWER(CONCAT('%', :search, '%')) OR " +
		   "LOWER(m.firstName) LIKE LOWER(CONCAT('%', :search, '%')) OR " +
		   "LOWER(m.lastName) LIKE LOWER(CONCAT('%', :search, '%')) OR " +
		   "m.phone LIKE CONCAT('%', :search, '%'))")
	Page<LoyaltyMember> findAllBySearchTermAndConsent(@Param("search") String search, @Param("consent") Boolean consent,
			Pageable pageable);

	/** 3.3.0, communication step 5: the members (active or not) who accept to receive messages. */
	long countByMessageConsentTrue();

	/**
	 * 3.8.0, loyalty member levels F2: the members (active or not) per level, one query on
	 * {@code ix_loyalty_member_level_name}: [level_name (null: none), count].
	 */
	@Query("select m.levelName, count(m) from LoyaltyMember m group by m.levelName")
	List<Object[]> countByLevel();

	/**
	 * 3.3.0, communication step 7: the members a campaign may reach, after {@code afterId}, by id: active, with the
	 * consent to receive messages, not a copy of a head office's register (origin {@code notOrigin}: HEAD_OFFICE; a store
	 * that went back to its own loyalty keeps such cards, never messaged by it). [id, cardNumber, firstName, lastName,
	 * phone, email, loyaltyPoints, createdBy] (no entity: no customer, no function loaded). The campaign's count and its
	 * messages both read this one query (CampaignAudience), the address rule and the one-per-address rule applied the
	 * same way after it.
	 */
	@Query("select m.id, m.cardNumber, m.firstName, m.lastName, m.phone, m.email, m.loyaltyPoints, m.createdBy"
			+ " from LoyaltyMember m where m.active = true and m.messageConsent = true"
			+ " and (m.origin is null or m.origin <> :notOrigin) and m.id > :afterId order by m.id")
	List<Object[]> findCampaignCandidates(@Param("notOrigin") RecordOrigin notOrigin, @Param("afterId") long afterId,
			Pageable page);

	/** Step 7: the active members without the consent (the window's "left out: no consent"), same members as above. */
	@Query("select count(m) from LoyaltyMember m where m.active = true and (m.messageConsent = false"
			+ " or m.messageConsent is null) and (m.origin is null or m.origin <> :notOrigin)")
	long countActiveWithoutConsent(@Param("notOrigin") RecordOrigin notOrigin);
}
