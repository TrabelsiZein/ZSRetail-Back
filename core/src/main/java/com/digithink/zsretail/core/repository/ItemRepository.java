package com.digithink.zsretail.core.repository;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.ItemSubFamily;
import com.digithink.zsretail.core.model.enumeration.ItemType;
import com.digithink.zsretail.core.model.enumeration.RecordOrigin;

public interface ItemRepository extends _BaseRepository<Item, Long> {

	/** 3.10.0 (ZEN): the division codes the items carry, each once, in order; empty where no item has a division. */
	@Query("SELECT DISTINCT i.divisionCode FROM Item i WHERE i.divisionCode IS NOT NULL AND i.divisionCode <> '' "
			+ "ORDER BY i.divisionCode")
	List<String> findDivisionCodes();

	/**
	 * Atomic increment/decrement of stock. Single DB update to avoid lost updates under concurrency.
	 * Treats NULL stock_quantity as 0.
	 * @param itemId item id
	 * @param delta positive to add, negative to subtract
	 * @return number of rows updated (1 or 0)
	 */
	@Modifying
	@Query(value = "UPDATE item SET stock_quantity = COALESCE(stock_quantity, 0) + CAST(:delta AS DECIMAL(18,3)) WHERE id = :itemId", nativeQuery = true)
	int addToStockQuantity(@Param("itemId") Long itemId, @Param("delta") BigDecimal delta);

	/**
	 * Atomic decrement only if current stock (or 0 if null) is >= quantity. Prevents negative stock.
	 * @param itemId item id
	 * @param quantity positive quantity to subtract
	 * @return number of rows updated (1 if sufficient stock, 0 otherwise)
	 */
	@Modifying
	@Query(value = "UPDATE item SET stock_quantity = COALESCE(stock_quantity, 0) - CAST(:quantity AS DECIMAL(18,3)) WHERE id = :itemId AND COALESCE(stock_quantity, 0) >= CAST(:quantity AS DECIMAL(18,3))", nativeQuery = true)
	int decrementStockQuantityIfSufficient(@Param("itemId") Long itemId, @Param("quantity") BigDecimal quantity);

	/**
	 * Unconditional decrement — allows stock to go negative.
	 * Used when ALLOW_NEGATIVE_STOCK=true in GeneralSetup.
	 * @param itemId item id
	 * @param quantity positive quantity to subtract
	 */
	@Modifying
	@Query(value = "UPDATE item SET stock_quantity = COALESCE(stock_quantity, 0) - CAST(:quantity AS DECIMAL(18,3)) WHERE id = :itemId", nativeQuery = true)
	void decrementStockQuantityUnconditional(@Param("itemId") Long itemId, @Param("quantity") BigDecimal quantity);

	/**
	 * The last costs of an item, by id (informative, the last purchase or invoice): last direct cost = the gross unit
	 * price, last direct net cost = the net unit cost. Never the cost price (the weighted average, {@link #applyEntryCost}),
	 * the selling price nor the stock: a bulk update, because the same transaction changes the stock by native updates
	 * (saving the item entity would put back the stock it was loaded with).
	 */
	@Modifying(flushAutomatically = true)
	@Query("update Item x set x.lastDirectCost = :gross, x.lastDirectNetCost = :net, x.updatedBy = :by where x.id = :id")
	int updateLastCosts(@Param("id") Long id, @Param("gross") Double gross, @Param("net") Double net,
			@Param("by") String by);

	/**
	 * The weighted average cost (CMP, in cost_price) after an entry of qtyIn units at unitCostNet (after the line
	 * discount, before VAT), in one row update, called after the entry's stock increment in the same transaction: the
	 * stock before is the stock now minus qtyIn. Computed in DECIMAL(19,5), rounded to 3 decimals. No CMP yet, or a stock
	 * before at 0 or below: the unit cost. qtyIn 0: unchanged, except a CMP still null, which takes the unit cost.
	 * Returns the number of rows updated (0 when unchanged).
	 */
	String APPLY_ENTRY_COST = "UPDATE item SET cost_price = CASE"
			+ " WHEN cost_price IS NULL OR COALESCE(stock_quantity, 0) - CAST(:qtyIn AS DECIMAL(18,3)) <= 0"
			+ " THEN ROUND(CAST(:unitCost AS DECIMAL(19,5)), 3)"
			+ " ELSE ROUND(((COALESCE(stock_quantity, 0) - CAST(:qtyIn AS DECIMAL(18,3))) * CAST(cost_price AS DECIMAL(19,5))"
			+ " + CAST(:qtyIn AS DECIMAL(18,3)) * CAST(:unitCost AS DECIMAL(19,5))) / COALESCE(stock_quantity, 0), 3) END,"
			+ " updated_by = :by"
			+ " WHERE id = :id AND (CAST(:qtyIn AS DECIMAL(18,3)) > 0 OR cost_price IS NULL)";

	@Modifying(flushAutomatically = true)
	@Query(value = APPLY_ENTRY_COST, nativeQuery = true)
	int applyEntryCost(@Param("id") Long id, @Param("qtyIn") BigDecimal qtyIn, @Param("unitCost") Double unitCostNet,
			@Param("by") String by);

	/**
	 * "Ajuster le CMP": the cost price set by hand, by id, nothing else (a bulk update, as {@link #updateLastCosts}); the
	 * persistence context is cleared after it, so the item read back for the answer carries the new value.
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("update Item x set x.costPrice = :cost, x.updatedBy = :by where x.id = :id")
	int setCostPrice(@Param("id") Long id, @Param("cost") Double cost, @Param("by") String by);

	/**
	 * 3.1.2, the cost history: the item's row locked for the rest of the transaction (an update that changes nothing), so
	 * that the cost read next ({@link #findCostPriceById}) is still the cost when it is changed. Returns 0 for no item.
	 */
	@Modifying(flushAutomatically = true)
	@Query("update Item x set x.costPrice = x.costPrice where x.id = :id")
	int lockForCostChange(@Param("id") Long id);

	/** 3.1.2, the cost history: the item's CMP as stored (not the persistence context's copy); null without one. */
	@Query("select x.costPrice from Item x where x.id = :id")
	Double findCostPriceById(@Param("id") Long id);

	Optional<Item> findByItemCode(String itemCode);

	Optional<Item> findByErpExternalId(String erpExternalId);

	/** 3.1.0 speed: the items of these ERP ids (one packet of the ERP import, at most 1,000 ids). */
	List<Item> findByErpExternalIdIn(Collection<String> erpExternalIds);

	/**
	 * 3.7.0: at least one item has an ERP id other than the given one (called with "": the import writes "" for none);
	 * the catalogue job reads no barcode before. A TOP 1 on ix_item_erp_external_id.
	 */
	boolean existsByErpExternalIdIsNotNullAndErpExternalIdNot(String none);

	List<Item> findByType(ItemType type);

	List<Item> findByStockQuantityLessThan(BigDecimal quantity);

	Optional<Item> findByBarcode(String barcode);

	List<Item> findByItemFamily(ItemFamily itemFamily);

	List<Item> findByItemSubFamily(ItemSubFamily itemSubFamily);

	/** 2.2.2: the items of a family without a sub-family (the till's extra tile). */
	List<Item> findByItemFamilyAndItemSubFamilyIsNull(ItemFamily itemFamily);

	/** 3.1.0 (ZEN): the items without famille and sous-famille that carry this catégorie code (the till's fall-through). */
	List<Item> findByCategoryCodeAndItemFamilyIsNullAndItemSubFamilyIsNull(String categoryCode);

	/** The conditions of {@code ItemService.listedInPos} on the item {@code i}: the items the POS grid lists. */
	String POS_LISTED = "(i.active is null or i.active = true) and (i.showInPos is null or i.showInPos = true)"
			+ " and i.unitPrice > 0";

	/**
	 * The active sub-families holding an item the POS grid lists ({@code ItemService.listedInPos}, the same conditions):
	 * rows {its family's id, its id}. 3.12.0: "is there one" for each sub-family, a seek on ix_item_pos_place; 2.2.2 counted
	 * the items of the whole catalogue (0.45 s of a processor for ZEN's 172,641).
	 */
	String POS_SUB_FAMILIES_WITH_ITEMS = "select sff.id, sf.id from ItemSubFamily sf left join sf.itemFamily sff"
			+ " where (sf.active is null or sf.active = true)"
			+ " and exists (select i.id from Item i where i.itemSubFamily = sf and " + POS_LISTED + ")";

	@Query(POS_SUB_FAMILIES_WITH_ITEMS)
	List<Object[]> findPosSubFamiliesWithItems();

	/** The families holding an item the POS grid lists that has no sub-family: their ids. */
	String POS_FAMILIES_WITH_DIRECT_ITEMS = "select f.id from ItemFamily f where exists (select i.id from Item i"
			+ " where i.itemSubFamily is null and i.itemFamily = f and " + POS_LISTED + ")";

	@Query(POS_FAMILIES_WITH_DIRECT_ITEMS)
	List<Long> findPosFamiliesWithDirectItems();

	/**
	 * The levels of the POS grid that hold an item: rows {sub-family's family id, item's family id, sub-family id}. An item
	 * with a sub-family belongs to the sub-family's family (where the grid shows it); one without, to its own family.
	 */
	default List<Object[]> findPosGridLevels() {
		return posGridLevels(findPosSubFamiliesWithItems(), findPosFamiliesWithDirectItems());
	}

	/** The rows of {@link #findPosGridLevels} from the answers of its two queries. */
	static List<Object[]> posGridLevels(List<Object[]> subFamilies, List<Long> familyIds) {
		List<Object[]> levels = new ArrayList<>();
		for (Object[] row : subFamilies) {
			levels.add(new Object[] { row[0], null, row[1] });
		}
		for (Long familyId : familyIds) {
			levels.add(new Object[] { null, familyId, null });
		}
		return levels;
	}

	/**
	 * 3.1.0 (ZEN), the till's sections: the items the grid lists in an active sub-family that carry a section code,
	 * counted by sub-family and section code: rows {sub-family id, section code, count}. A section holds the items of its
	 * own sub-family that carry its code (PosCatalogueService). 3.12.0: of these sub-families only (at most 1,000 ids), read
	 * in ix_item_pos_place; before, the whole catalogue for the sections of one sub-family.
	 */
	String POS_SECTION_COUNTS = "select sf.id, i.sectionCode, count(i) from Item i join i.itemSubFamily sf"
			+ " where sf.id in :subFamilyIds and " + POS_LISTED + " and (sf.active is null or sf.active = true) and i.sectionCode is not null"
			+ " group by sf.id, i.sectionCode";

	@Query(POS_SECTION_COUNTS)
	List<Object[]> countPosSectionItems(@Param("subFamilyIds") Collection<Long> subFamilyIds);

	/**
	 * 3.1.0 (ZEN), the till's catégories: the items the grid lists with no famille and no sous-famille, counted by their
	 * own catégorie code: rows {catégorie code, count}. They fall through to their catégorie (no famille to open).
	 */
	String POS_CATEGORY_COUNTS = "select i.categoryCode, count(i) from Item i"
			+ " where " + POS_LISTED + " and i.itemFamily is null and i.itemSubFamily is null and i.categoryCode is not null"
			+ " group by i.categoryCode";

	@Query(POS_CATEGORY_COUNTS)
	List<Object[]> countPosCategoryItems();

	/** Head office plan, step 6: the items of these codes. */
	List<Item> findByItemCodeIn(Collection<String> itemCodes);

	/** 3.14.0, the Excel files with the lines: [code, variant description, family, sub-family] of these items. */
	@Query("select i.itemCode, i.variantDescription, f.name, sf.name from Item i left join i.itemFamily f"
			+ " left join i.itemSubFamily sf where i.itemCode in :codes")
	List<Object[]> variantAndFamilies(@Param("codes") Collection<String> itemCodes);

	/** Step 6: every item code (the startup backfill of the catalogue copies). */
	@Query("select i.itemCode from Item i")
	List<String> findAllCodes();

	/**
	 * Head office plan, step 6: the origin of one row (the column is not updatable through a save). Pending changes are
	 * flushed first. Returns the number of rows updated.
	 */
	@Modifying(flushAutomatically = true)
	@Query("update Item x set x.origin = :origin where x.id = :id")
	int setOrigin(@Param("id") Long id, @Param("origin") RecordOrigin origin);

	/** Step 6: the head office items that carry an own price of this store. */
	List<Item> findByOwnPriceTrue();

	/** Step 6: how many head office items carry an own price of this store. */
	long countByOwnPriceTrue();

	/** Step 6: the items whose old single barcode field holds this value (several may). */
	List<Item> findAllByBarcode(String barcode);

	/** Inventory count, at the import: [id, itemCode, type, stockQuantity] of every item, read once. */
	@Query("select i.id, i.itemCode, i.type, i.stockQuantity from Item i")
	List<Object[]> findInventorySnapshot();

	/** Inventory count, at the validation: [id, stockQuantity] of these items (at most 2,000 ids per call). */
	@Query("select i.id, i.stockQuantity from Item i where i.id in :ids")
	List<Object[]> findStockByIds(@Param("ids") Collection<Long> ids);

	/**
	 * Item variants (ZEN), step 11a: at least one item carries a NAV item number (GET /config navItems, the "NAV items"
	 * menu entry). One seek on ix_item_nav_item_no.
	 */
	boolean existsByNavItemNoIsNotNull();

	/**
	 * Promotions for variants, step 3: an item of this installation carries this ERP item number (a promotion received
	 * on it whose variants are not synced yet is only logged). One seek on ix_item_nav_item_no.
	 */
	boolean existsByNavItemNo(String navItemNo);

	/**
	 * Step 11a, page "NAV items": the items counted in a line and in the count of lines. search: lower case with % already
	 * around it (the NAV item number or the item's name), null = not filtered; barcodeItemIds: the items whose barcode
	 * matches the search, their NAV item numbers match too (never empty: {@link #NO_ITEM_IDS} for none); activeOnly: TRUE
	 * = the active variants only, null = every variant.
	 * <p>
	 * 3.1.1 (store orders): the level filters, each null = not filtered: categoryCode (the item's own catégorie, else its
	 * famille's, as the promotions match it), familyId, subFamilyId, sectionCode. The name and the classification are per
	 * NAV item (its variants share them) and a barcode matches through its NAV item number, so a line keeps all its
	 * variants in its count.
	 */
	String NAV_ITEMS_WHERE = " where i.navItemNo is not null"
			+ " and (:search is null or lower(i.navItemNo) like :search or lower(i.name) like :search"
			+ " or i.navItemNo in (select b.navItemNo from Item b where b.id in :barcodeItemIds))"
			+ " and (:activeOnly is null or i.active is null or i.active = true)"
			+ " and (:categoryCode is null or coalesce(i.categoryCode, f.categoryCode) = :categoryCode)"
			+ " and (:familyId is null or f.id = :familyId)"
			+ " and (:subFamilyId is null or sf.id = :subFamilyId)"
			+ " and (:sectionCode is null or i.sectionCode = :sectionCode)";

	/** The item ids of {@link #NAV_ITEMS_WHERE} when no barcode matches (an IN list is never empty). */
	List<Long> NO_ITEM_IDS = Collections.singletonList(-1L);

	String NAV_ITEMS_FROM = " from Item i left join i.itemFamily f left join i.itemSubFamily sf";

	/**
	 * Step 11a: one line per NAV item number: [NAV item number, name, family name, sub-family name, catégorie code,
	 * section code, number of variants, stock of the variants]. The ERP gives the name and the classification per NAV
	 * item, so its variants share them; min keeps one when they differ. 3.1.1: the order is the page's sort
	 * (NavItemService: by number, or by name then number).
	 */
	String NAV_ITEMS = "select i.navItemNo, min(i.name), min(f.name), min(sf.name), min(i.categoryCode),"
			+ " min(i.sectionCode), count(i), sum(i.stockQuantity)" + NAV_ITEMS_FROM + NAV_ITEMS_WHERE
			+ " group by i.navItemNo";

	String NAV_ITEMS_COUNT = "select count(distinct i.navItemNo)" + NAV_ITEMS_FROM + NAV_ITEMS_WHERE;

	@Query(value = NAV_ITEMS, countQuery = NAV_ITEMS_COUNT)
	Page<Object[]> findNavItems(@Param("search") String search, @Param("barcodeItemIds") Collection<Long> barcodeItemIds,
			@Param("activeOnly") Boolean activeOnly, @Param("categoryCode") String categoryCode,
			@Param("familyId") Long familyId, @Param("subFamilyId") Long subFamilyId,
			@Param("sectionCode") String sectionCode, Pageable page);

	/**
	 * 3.1.1 (store orders): the variants of these NAV item numbers (a page's, at most 200), activeOnly as
	 * {@link #NAV_ITEMS_WHERE}, each number's in the order of {@link #NAV_ITEM_VARIANTS}: its first is the line's price
	 * and image.
	 */
	@Query("select i from Item i where i.navItemNo in :navItemNos"
			+ " and (:activeOnly is null or i.active is null or i.active = true)"
			+ " order by i.navItemNo, case when i.sizeSortOrder is null then 1 else 0 end, i.sizeSortOrder, i.colorCode,"
			+ " i.choiceCode, i.itemCode")
	List<Item> findVariantsOfNavItems(@Param("navItemNos") Collection<String> navItemNos,
			@Param("activeOnly") Boolean activeOnly);

	/**
	 * Step 11a: the variants of one NAV item number, by size order (no order last), colour, choice, then item code.
	 * activeOnly as {@link #NAV_ITEMS_WHERE}.
	 */
	String NAV_ITEM_VARIANTS = "select i from Item i where i.navItemNo = :navItemNo"
			+ " and (:activeOnly is null or i.active is null or i.active = true)"
			+ " order by case when i.sizeSortOrder is null then 1 else 0 end, i.sizeSortOrder, i.colorCode,"
			+ " i.choiceCode, i.itemCode";

	@Query(NAV_ITEM_VARIANTS)
	List<Item> findNavItemVariants(@Param("navItemNo") String navItemNo, @Param("activeOnly") Boolean activeOnly);

	/**
	 * Promotions for variants, step 1b: [NAV item number, name] of these numbers (the name of a promotion target on a
	 * NAV item number); every variant counts. A seek on ix_item_nav_item_no on ZEN's French_CI_AS (plan checked).
	 */
	String NAV_ITEM_NAMES = "select i.navItemNo, min(i.name) from Item i where i.navItemNo in :navItemNos"
			+ " group by i.navItemNo";

	@Query(NAV_ITEM_NAMES)
	List<Object[]> findNavItemNames(@Param("navItemNos") Collection<String> navItemNos);

	/** 3.12.0, POST /item/names: rows {id, item code, name} of the items of these codes, active or not. */
	@Query("select i.id, i.itemCode, i.name from Item i where i.itemCode in :itemCodes")
	List<Object[]> findNamesByCode(@Param("itemCodes") Collection<String> itemCodes);

	/** An item a promotion may target (ItemLookupQuery): active, not a pack. */
	String TARGETABLE = "(i.active is null or i.active = true) and (i.type is null or i.type <> 'PACKAGE')";

	/**
	 * 3.10.0, a promotion's items from Excel: [NAV item number, lowest id, name, number] of the targetable variants of
	 * these numbers: the lookup's NAV_ITEM line.
	 */
	@Query("select i.navItemNo, min(i.id), min(i.name), count(i) from Item i where i.navItemNo in :navItemNos and "
			+ TARGETABLE + " group by i.navItemNo")
	List<Object[]> findTargetableNavItems(@Param("navItemNos") Collection<String> navItemNos);

	/** 3.10.0, the same file: [item code, id, item code, name, variant, NAV item number, active, type] of these codes. */
	@Query("select i.itemCode, i.id, i.itemCode, i.name, i.variantDescription, i.navItemNo, i.active, i.type"
			+ " from Item i where i.itemCode in :codes")
	List<Object[]> findTargetRowsByCode(@Param("codes") Collection<String> codes);
}
