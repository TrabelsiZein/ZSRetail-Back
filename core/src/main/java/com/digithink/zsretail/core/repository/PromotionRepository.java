package com.digithink.zsretail.core.repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.RecordOrigin;

public interface PromotionRepository extends _BaseRepository<Promotion, Long> {

	Optional<Promotion> findByCode(String code);

	/** Head office plan, task 3.3: the promotions with these codes (copies down). */
	List<Promotion> findByCodeIn(Collection<String> codes);

	/**
	 * Head office plan, task 3.3: the active promotions made at this store (origin null or LOCAL), set inactive by the
	 * pull job when promotions are owned by the head office.
	 */
	@Query("SELECT p FROM Promotion p WHERE p.active = true AND (p.origin IS NULL OR p.origin <> :headOffice)")
	List<Promotion> findActiveNotFrom(@Param("headOffice") RecordOrigin headOffice);

	/** Total number of sales lines + sales headers that reference this promotion. */
	@Query(value =
		"SELECT (SELECT COUNT(*) FROM sales_line WHERE promotion_id = :id) " +
		"     + (SELECT COUNT(*) FROM sales_header WHERE promotion_id = :id)",
		nativeQuery = true)
	long countUsages(@Param("id") Long id);

	/** 3.12.0: the id of any promotion, active or not (the list shows both), for the soldé articles only, or for the others only; null: none. */
	@Query("SELECT MIN(p.id) FROM Promotion p WHERE p.clearanceCondition IN ("
		+ "com.digithink.zsretail.core.model.enumeration.PromotionClearance.CLEARANCE_ONLY, "
		+ "com.digithink.zsretail.core.model.enumeration.PromotionClearance.NOT_CLEARANCE)")
	Long anyWithSoldeCondition();

	/** All active promotions for a given scope that are valid on the given date, ordered by priority DESC */
	@Query("SELECT p FROM Promotion p WHERE p.active = true AND p.scope = :scope "
		+ "AND (p.startDate IS NULL OR p.startDate <= :today) "
		+ "AND (p.endDate   IS NULL OR p.endDate   >= :today) "
		+ "ORDER BY p.priority DESC")
	List<Promotion> findActiveByScope(
		@Param("scope") PromotionScope scope,
		@Param("today") LocalDate today);

	/** Active promotions targeting a specific item, valid today */
	@Query("SELECT p FROM Promotion p WHERE p.active = true AND p.item.id = :itemId "
		+ "AND (p.startDate IS NULL OR p.startDate <= :today) "
		+ "AND (p.endDate   IS NULL OR p.endDate   >= :today) "
		+ "ORDER BY p.priority DESC")
	List<Promotion> findActiveByItemId(
		@Param("itemId") Long itemId,
		@Param("today") LocalDate today);

	/**
	 * Active promotions targeting a specific item family, valid today; 3.10.0: alone, or among several (by its code,
	 * Promotion.targets), here and in the three lookups below.
	 */
	@Query("SELECT p FROM Promotion p WHERE p.active = true "
		+ "AND (p.itemFamily.id = :familyId OR p.id IN (SELECT q.id FROM Promotion q JOIN q.targets t "
		+ "WHERE q.scope = t.level AND t.level = com.digithink.zsretail.core.model.enumeration.PromotionScope.ITEM_FAMILY "
		+ "AND t.code = (SELECT f.code FROM ItemFamily f WHERE f.id = :familyId))) "
		+ "AND (p.startDate IS NULL OR p.startDate <= :today) "
		+ "AND (p.endDate   IS NULL OR p.endDate   >= :today) "
		+ "ORDER BY p.priority DESC")
	List<Promotion> findActiveByItemFamilyId(
		@Param("familyId") Long familyId,
		@Param("today") LocalDate today);

	/** Active promotions targeting a specific item subfamily, valid today */
	@Query("SELECT p FROM Promotion p WHERE p.active = true "
		+ "AND (p.itemSubFamily.id = :subFamilyId OR p.id IN (SELECT q.id FROM Promotion q JOIN q.targets t "
		+ "WHERE q.scope = t.level AND t.level = com.digithink.zsretail.core.model.enumeration.PromotionScope.ITEM_SUBFAMILY "
		+ "AND t.code = (SELECT f.code FROM ItemSubFamily f WHERE f.id = :subFamilyId))) "
		+ "AND (p.startDate IS NULL OR p.startDate <= :today) "
		+ "AND (p.endDate   IS NULL OR p.endDate   >= :today) "
		+ "ORDER BY p.priority DESC")
	List<Promotion> findActiveByItemSubFamilyId(
		@Param("subFamilyId") Long subFamilyId,
		@Param("today") LocalDate today);

	/**
	 * 3.1.0 (ZEN): active SECTION promotions whose section has this code (the item's section code), valid today. The
	 * scope filter keeps a promotion of another scope out even if it ever kept a section.
	 */
	@Query("SELECT p FROM Promotion p LEFT JOIN p.itemSection s WHERE p.active = true "
		+ "AND p.scope = com.digithink.zsretail.core.model.enumeration.PromotionScope.SECTION "
		+ "AND (s.code = :code OR p.id IN (SELECT q.id FROM Promotion q JOIN q.targets t "
		+ "WHERE q.scope = t.level AND t.level = com.digithink.zsretail.core.model.enumeration.PromotionScope.SECTION "
		+ "AND t.code = :code)) "
		+ "AND (p.startDate IS NULL OR p.startDate <= :today) "
		+ "AND (p.endDate   IS NULL OR p.endDate   >= :today) "
		+ "ORDER BY p.priority DESC")
	List<Promotion> findActiveBySectionCode(
		@Param("code") String code,
		@Param("today") LocalDate today);

	/**
	 * 3.1.0 (ZEN): active CATEGORY promotions whose catégorie has this code (the item's catégorie code, else its
	 * family's), valid today. Scope filter as {@link #findActiveBySectionCode}.
	 */
	@Query("SELECT p FROM Promotion p LEFT JOIN p.itemCategory c WHERE p.active = true "
		+ "AND p.scope = com.digithink.zsretail.core.model.enumeration.PromotionScope.CATEGORY "
		+ "AND (c.code = :code OR p.id IN (SELECT q.id FROM Promotion q JOIN q.targets t "
		+ "WHERE q.scope = t.level AND t.level = com.digithink.zsretail.core.model.enumeration.PromotionScope.CATEGORY "
		+ "AND t.code = :code)) "
		+ "AND (p.startDate IS NULL OR p.startDate <= :today) "
		+ "AND (p.endDate   IS NULL OR p.endDate   >= :today) "
		+ "ORDER BY p.priority DESC")
	List<Promotion> findActiveByCategoryCode(
		@Param("code") String code,
		@Param("today") LocalDate today);

	/** 3.10.0 (ZEN): active DIVISION promotions with this division code among their targets, valid today. */
	@Query("SELECT p FROM Promotion p WHERE p.active = true "
		+ "AND p.scope = com.digithink.zsretail.core.model.enumeration.PromotionScope.DIVISION "
		+ "AND p.id IN (SELECT q.id FROM Promotion q JOIN q.targets t WHERE q.scope = t.level AND t.code = :code) "
		+ "AND (p.startDate IS NULL OR p.startDate <= :today) "
		+ "AND (p.endDate   IS NULL OR p.endDate   >= :today) "
		+ "ORDER BY p.priority DESC")
	List<Promotion> findActiveByDivisionCode(
		@Param("code") String code,
		@Param("today") LocalDate today);

	/** 3.10.0: how many targets (promotion_target) name this code at this level, active promotions or not. */
	@Query(value = "SELECT COUNT(*) FROM promotion_target WHERE target_level = :level AND code = :code", nativeQuery = true)
	long countTargets(@Param("level") String level, @Param("code") String code);

	/** 3.10.0: the promotions with this code of this level among their targets, active or not. */
	@Query("SELECT DISTINCT p FROM Promotion p JOIN p.targets t WHERE t.level = :level AND t.code = :code")
	List<Promotion> findByTarget(@Param("level") com.digithink.zsretail.core.model.enumeration.PromotionScope level,
		@Param("code") String code);

	/** 3.10.0: a record of this level has a new code (PromotionTargetCodes); the number of targets changed. */
	@Modifying(flushAutomatically = true)
	@Query(value = "UPDATE promotion_target SET code = :to WHERE target_level = :level AND code = :from", nativeQuery = true)
	int renameTargets(@Param("level") String level, @Param("from") String from, @Param("to") String to);

	/**
	 * Active ITEM_GROUP promotions whose item group contains the given item, valid today.
	 * The scope filter guarantees promotions of other scopes are never returned,
	 * even if stale promotion_group_item rows were ever left behind.
	 */
	@Query("SELECT p FROM Promotion p JOIN p.groupItems gi WHERE p.active = true "
		+ "AND p.scope = com.digithink.zsretail.core.model.enumeration.PromotionScope.ITEM_GROUP "
		+ "AND gi.id = :itemId "
		+ "AND (p.startDate IS NULL OR p.startDate <= :today) "
		+ "AND (p.endDate   IS NULL OR p.endDate   >= :today) "
		+ "ORDER BY p.priority DESC")
	List<Promotion> findActiveByGroupItemId(
		@Param("itemId") Long itemId,
		@Param("today") LocalDate today);

	/**
	 * 3.1.0 (ZEN): active ITEM promotions on this NAV item number (every variant carrying it), valid today. The scope
	 * filter keeps a promotion of another scope out even if it ever kept a NAV item number.
	 */
	@Query("SELECT p FROM Promotion p WHERE p.active = true "
		+ "AND p.scope = com.digithink.zsretail.core.model.enumeration.PromotionScope.ITEM "
		+ "AND p.navItemNo = :navItemNo "
		+ "AND (p.startDate IS NULL OR p.startDate <= :today) "
		+ "AND (p.endDate   IS NULL OR p.endDate   >= :today) "
		+ "ORDER BY p.priority DESC")
	List<Promotion> findActiveByNavItemNo(
		@Param("navItemNo") String navItemNo,
		@Param("today") LocalDate today);

	/** 3.1.0 (ZEN): active ITEM_GROUP promotions whose NAV item numbers hold this one, valid today. */
	@Query("SELECT p FROM Promotion p JOIN p.groupNavItemNos n WHERE p.active = true "
		+ "AND p.scope = com.digithink.zsretail.core.model.enumeration.PromotionScope.ITEM_GROUP "
		+ "AND n = :navItemNo "
		+ "AND (p.startDate IS NULL OR p.startDate <= :today) "
		+ "AND (p.endDate   IS NULL OR p.endDate   >= :today) "
		+ "ORDER BY p.priority DESC")
	List<Promotion> findActiveByGroupNavItemNo(
		@Param("navItemNo") String navItemNo,
		@Param("today") LocalDate today);

	/**
	 * Active cross-product promotions (benefit lands on getItem, or 3.1.0 on any variant of getNavItemNo, instead of
	 * the purchased product), valid today. Evaluated only by the cart pass. 3.12.0: and the linked offers (scope LINKED),
	 * which only the cart pass gives too: the same query, none more for a cart.
	 */
	@Query("SELECT p FROM Promotion p WHERE p.active = true AND (p.getItem IS NOT NULL OR p.getNavItemNo IS NOT NULL "
		+ "OR p.scope = com.digithink.zsretail.core.model.enumeration.PromotionScope.LINKED) "
		+ "AND (p.startDate IS NULL OR p.startDate <= :today) "
		+ "AND (p.endDate   IS NULL OR p.endDate   >= :today) "
		+ "ORDER BY p.priority DESC")
	List<Promotion> findActiveCrossProductPromotions(@Param("today") LocalDate today);

	/**
	 * What the two lists below read with each promotion, in their one query: its targets and its own item, family, sub-family,
	 * catégorie and section, so that the engine matches them to the cart's items without a query more (a promotion comes
	 * once per target: the engine keeps each once).
	 */
	String WITH_ITS_TARGETS = "SELECT p FROM Promotion p LEFT JOIN FETCH p.targets LEFT JOIN FETCH p.item i "
		+ "LEFT JOIN FETCH i.itemFamily LEFT JOIN FETCH i.itemSubFamily LEFT JOIN FETCH p.itemFamily "
		+ "LEFT JOIN FETCH p.itemSubFamily LEFT JOIN FETCH p.itemCategory LEFT JOIN FETCH p.itemSection ";

	/**
	 * 3.6.0, conventions step 2, part B2: the active promotions reserved to a convention, valid today (on
	 * ix_promotion_convention). None: the engine's run 2 is skipped (the ticket priced as without the convention). 3.12.0,
	 * topic 3 (A1): the promotions themselves, where a count was read: run 2 takes them from this list.
	 */
	@Query(WITH_ITS_TARGETS + "WHERE p.active = true AND p.conventionId = :conventionId "
		+ "AND (p.startDate IS NULL OR p.startDate <= :today) "
		+ "AND (p.endDate   IS NULL OR p.endDate   >= :today) "
		+ "ORDER BY p.priority DESC")
	List<Promotion> findActiveReservedTo(@Param("conventionId") Long conventionId, @Param("today") LocalDate today);

	/**
	 * 3.10.0, promotions for loyalty members, B3: the active promotions for members, valid today. None: the engine's member
	 * run is skipped, the member not even read (the ticket priced as without it). 3.12.0, topic 3 (A1): the promotions
	 * themselves, where a count was read: the member run takes them from this list.
	 */
	@Query(WITH_ITS_TARGETS + "WHERE p.active = true AND p.memberOnly = true "
		+ "AND (p.startDate IS NULL OR p.startDate <= :today) "
		+ "AND (p.endDate   IS NULL OR p.endDate   >= :today) "
		+ "ORDER BY p.priority DESC")
	List<Promotion> findActiveForMembers(@Param("today") LocalDate today);

	/** 3.10.0: {promotion id, items of its group, ERP item numbers of its group}, without reading them (the list page). */
	@Query("SELECT p.id, size(p.groupItems), size(p.groupNavItemNos) FROM Promotion p WHERE p.id IN :ids")
	List<Object[]> countGroups(@Param("ids") Collection<Long> ids);
}
