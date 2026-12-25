package com.digithink.zsretail.core.repository;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import javax.persistence.EntityManager;
import javax.persistence.Parameter;
import javax.persistence.PersistenceContext;
import javax.persistence.Query;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

import com.digithink.zsretail.core.utils.SearchPrefilter;

import lombok.Data;

/**
 * Fiches items (3.1.0), in core since the store's Articles page (3.1.1): the list of the head office page "Fiches items"
 * and of the store's grouped Articles page, and its filter choices, native SQL built with only the filters set (each
 * optional filter written as ":x IS NULL OR ..." was planned for every row on ZEN's test head office, see 2fe0b34). The
 * head office adds its point de stock filter as an item condition (HoItemCatalogueQuery). One line per NAV item number when the item has one, else one line per item: GROUP BY
 * nav_item_no and, for the items without one, their id, so an item code equal to another item's NAV number stays its
 * own line. Standard SQL (it runs on H2 in ItemCatalogueQueryTest); text parameters cast to varchar (the JDBC driver
 * sends text as nvarchar, the columns are varchar); every selected column has its alias (SQL Server names an aggregate
 * without one "" and Hibernate refuses two empty names).
 * <p>
 * Filters on the items (search, family, sub-family, division, catégorie, section, point de stock, price) keep whole
 * lines: a NAV item shows when one of its variants of the status matches, and every variant of the status is counted.
 * "Has variants" counts the variants of the status (2 or more: yes). The code sort is natural for the codes made of
 * digits only (by their number, first), then the other codes as text.
 */
@Repository
public class ItemCatalogueQuery {

	/** Status Active: the active items only (a null active counts as active, as everywhere). */
	static final String STATUS_OF_I = "(:allStatuses = 1 OR i.active IS NULL OR i.active = 1)";

	static final String SEARCH = "CAST(:search AS VARCHAR(255))";

	/** One line: a NAV item number, else one item. */
	static final String GROUP = " GROUP BY i.nav_item_no, CASE WHEN i.nav_item_no IS NULL THEN i.id END";

	/** An item's own price with VAT (the price of the column and of the price filter). */
	static final String PRICE_OF_I = "(i.unit_price * (1 + COALESCE(i.defaultvat, 0) / 100.0))";

	static final String PRICE_OF_M = "(m.unit_price * (1 + COALESCE(m.defaultvat, 0) / 100.0))";

	/**
	 * The columns of a line, each with its alias, in this order (the service reads them by the index constants below;
	 * ItemCatalogueQueryTest checks the result column names).
	 */
	public static final List<String> LINE_COLUMNS = Collections.unmodifiableList(Arrays.asList("nav_item_no", "item_id",
			"item_code", "item_name", "family_name", "sub_family_name", "category_code", "section_code", "variant_count",
			"any_active", "stock_quantity", "price_min", "price_max"));

	public static final int COL_NAV_ITEM_NO = 0;
	public static final int COL_ITEM_ID = 1;
	public static final int COL_ITEM_CODE = 2;
	public static final int COL_ITEM_NAME = 3;
	public static final int COL_FAMILY_NAME = 4;
	public static final int COL_SUB_FAMILY_NAME = 5;
	public static final int COL_CATEGORY_CODE = 6;
	public static final int COL_SECTION_CODE = 7;
	public static final int COL_VARIANT_COUNT = 8;
	public static final int COL_ANY_ACTIVE = 9;
	public static final int COL_STOCK_QUANTITY = 10;
	public static final int COL_PRICE_MIN = 11;
	public static final int COL_PRICE_MAX = 12;

	/** The alias of the counts. */
	public static final String COUNT_COLUMN = "line_count";

	private static final String FAMILY_JOINS = " LEFT JOIN item_family f ON f.id = i.item_family_id"
			+ " LEFT JOIN item_sub_family sf ON sf.id = i.item_sub_family_id";

	static final String SELECT = "SELECT i.nav_item_no AS nav_item_no, MIN(i.id) AS item_id,"
			+ " MIN(i.item_code) AS item_code, MIN(i.name) AS item_name, MIN(f.name) AS family_name, MIN(sf.name) AS sub_family_name,"
			+ " MIN(i.category_code) AS category_code, MIN(i.section_code) AS section_code, COUNT(*) AS variant_count,"
			+ " MAX(CASE WHEN i.active IS NULL OR i.active = 1 THEN 1 ELSE 0 END) AS any_active,"
			+ " SUM(i.stock_quantity) AS stock_quantity, MIN(" + PRICE_OF_I + ") AS price_min, MAX(" + PRICE_OF_I
			+ ") AS price_max FROM item i" + FAMILY_JOINS;

	/** The search on one item row ({a}: its alias): NAV number, item code, name or legacy barcode, contains. */
	static final String ITEM_MATCHES = "(LOWER({a}.nav_item_no) LIKE " + SEARCH + " OR LOWER({a}.item_code) LIKE " + SEARCH
			+ " OR LOWER({a}.name) LIKE " + SEARCH + " OR LOWER({a}.barcode) LIKE " + SEARCH + ")";

	/** The search on one barcode row (alias b), contains. */
	static final String BARCODE_MATCHES = "LOWER(b.barcode) LIKE " + SEARCH;

	/** The texts of {@link #ITEM_MATCHES} in one, each apart by a character nobody types ({@link SearchPrefilter#sql}). */
	static final String ITEM_TEXTS = "COALESCE(t.nav_item_no, '') + CHAR(1) + COALESCE(t.item_code, '') + CHAR(1)"
			+ " + COALESCE(t.name, '') + CHAR(1) + COALESCE(t.barcode, '')";

	/**
	 * The ids of the items matching the search, one of their barcodes included. A UNION, read once: written as "OR m.id IN
	 * (barcodes)" SQL Server probed item_barcode once per item (on ZEN's test head office 294,025 probes, 2.5 s for a page
	 * and as much for its count; this way two scans, 0.3 s). 3.12.0: filtered, the cheap test of {@link SearchPrefilter}
	 * first (parameter searchWord), the same items in a quarter of the time.
	 */
	static String matchedIds(boolean filtered) {
		String item = ITEM_MATCHES.replace("{a}", "t");
		return "(SELECT t.id FROM item t WHERE "
				+ (filtered ? SearchPrefilter.sql(ITEM_TEXTS, ":searchWord", item) : item)
				+ " UNION SELECT b.item_id FROM item_barcode b WHERE "
				+ (filtered ? SearchPrefilter.sql("b.barcode", ":searchWord", BARCODE_MATCHES) : BARCODE_MATCHES) + ")";
	}

	/** The line's code: its NAV item number, or the item code of its one item. */
	static final String CODE = "COALESCE(i.nav_item_no, MIN(i.item_code))";

	/** The code has 1 to 38 characters (the size of a DECIMAL(38,0)). */
	static final String CODE_SIZE = "(" + CODE + " <> '' AND " + CODE + " NOT LIKE '" + repeat('_', 39) + "%')";

	/**
	 * The code is made of digits only, as the applications ask SQL Server (every version): LIKE '[^0-9]' on a binary
	 * collation. Measured on Happyness's test head office (40,839 lines): the page 0.4 to 1.0 s of CPU, against 1.5 to
	 * 2.7 s with the portable form below under the database's collation.
	 */
	static final String CODE_IS_NUMBER = "(" + CODE_SIZE + " AND " + CODE
			+ " COLLATE Latin1_General_BIN NOT LIKE '%[^0-9]%')";

	/** The same test in SQL that H2 knows (the query tests): the code without its digits is empty. */
	static final String CODE_IS_NUMBER_PORTABLE = "(" + CODE_SIZE + " AND " + withoutDigits(CODE) + " = '')";

	@PersistenceContext
	private EntityManager entityManager;

	/** True only in the H2 tests: the code sort's digits test in portable SQL. */
	public boolean portable;

	/** 3.12.0: whether the search's cheap test may be asked on this database's columns; none in a test built by hand. */
	@Autowired
	SearchPrefilterColumns prefilterColumns;

	/**
	 * True when the search goes through the cheap test of {@link SearchPrefilter} first: on SQL Server, where every text it
	 * reads (the item's four and the barcodes) is a varchar of a checked collation ({@link SearchPrefilterColumns}). False: the
	 * LIKE alone, the same lines.
	 */
	boolean prefilter() {
		return !portable && prefilterColumns != null && prefilterColumns.checked("item", "nav_item_no", "item_code", "name", "barcode")
				&& prefilterColumns.checked("item_barcode", "barcode");
	}

	/** What the list asks for; null (or blank) means no filter. */
	@Data
	public static class Criteria {

		/** Lower case with % around it, or null. */
		private String like;

		private boolean activeOnly = true;

		/**
		 * Status Inactive: only the lines without an active variant (a NAV item whose variants are all inactive, an inactive
		 * item); read with activeOnly false (every variant counted).
		 */
		private boolean inactiveOnly;

		private Long familyId;

		private Long subFamilyId;

		private String divisionCode;

		private String categoryCode;

		private String sectionCode;

		/**
		 * Conditions of an installation on one item row (the head office's point de stock), "{a}" standing for the row's
		 * alias; their parameters in itemParameters.
		 */
		private List<String> itemConditions = new ArrayList<>();

		private Map<String, Object> itemParameters = new LinkedHashMap<>();

		/** ALL (or null), YES (2 variants or more of the status), NO (one). */
		private String variants;

		/** With VAT. */
		private Double priceMin;

		private Double priceMax;

		/**
		 * 3.1.1: an installation's own price of one item row (alias i), with VAT, in place of the item's own price for the
		 * line's price_min / price_max and the price sort (the head office's point de stock: its row's selling price); null
		 * (the default) for the item's own price. Its table, if any, joined by linePriceJoin (its parameters in
		 * itemParameters); used by the lines statement only, never the count.
		 */
		private String linePrice;

		private String linePriceJoin;

		/** code (default), name or family. */
		private String sort;

		private boolean descending;
	}

	/** The statements of a criteria (the count: of the lines only) and their parameters. */
	@Data
	public static class Built {
		private final String lines;
		private final String count;
		private final Map<String, Object> parameters;
	}

	/**
	 * One page of lines ([LINE_COLUMNS]) and the number of lines. 3.12.0, in two steps: which lines, in the order asked, with
	 * their number ({@link #build}); then their columns, for these lines only ({@link #columns}). In one statement SQL Server
	 * worked out every column of every line to keep 20: 5 to 9 s of processor for ZEN's 172,641 items.
	 */
	public Page<Object[]> lines(Criteria criteria, Pageable page) {
		Built built = build(criteria, portable, prefilter());
		Query query = query(built.getLines(), built.getParameters());
		query.setFirstResult((int) page.getOffset());
		query.setMaxResults(page.getPageSize());
		// By the line's smallest item id: the same rows are grouped in both steps
		Map<Long, Object[]> lines = new LinkedHashMap<>();
		List<String> navItemNos = new ArrayList<>();
		List<Long> itemIds = new ArrayList<>();
		Long total = null;
		for (Object row : query.getResultList()) {
			Object[] key = (Object[]) row;
			Long itemId = ((Number) key[1]).longValue();
			lines.put(itemId, null);
			if (key[0] == null) {
				itemIds.add(itemId);
			} else {
				navItemNos.add((String) key[0]);
			}
			total = key.length > 2 ? Long.valueOf(((Number) key[2]).longValue()) : null;
		}
		if (lines.isEmpty() && page.getOffset() == 0) {
			total = 0L;
		} else if (total == null) {
			total = ((Number) query(built.getCount(), built.getParameters()).getSingleResult()).longValue();
		}
		for (Built columns : columns(criteria, navItemNos, itemIds)) {
			for (Object row : query(columns.getLines(), columns.getParameters()).getResultList()) {
				lines.put(((Number) ((Object[]) row)[COL_ITEM_ID]).longValue(), (Object[]) row);
			}
		}
		// A line changed between the two reads (an import running) is left out
		lines.values().removeIf(row -> row == null);
		return new PageImpl<>(new ArrayList<>(lines.values()), page, total);
	}

	/** A native query with the parameters its statement names (one criteria serves several statements). */
	private Query query(String sql, Map<String, Object> parameters) {
		Query query = entityManager.createNativeQuery(sql);
		Set<String> names = query.getParameters().stream().map(Parameter::getName).collect(Collectors.toSet());
		parameters.forEach((name, value) -> {
			if (names.contains(name)) {
				query.setParameter(name, value);
			}
		});
		return query;
	}

	/**
	 * The statements of a criteria (public for the query tests): the lines' keys [nav_item_no, item_id (the smallest)] in the
	 * order asked, and the count. With a search the keys have a third column, line_count, so that the texts are read once (the
	 * count alone then serves a page without a line); without one it would cost more than the count apart (Happyness's 40,839
	 * lines: 0.31 s, 0.16 s for the two).
	 */
	public static Built build(Criteria c) {
		return build(c, false);
	}

	/** The statements of a criteria; portable: the code sort and the search in SQL that H2 knows (the query tests). */
	public static Built build(Criteria c, boolean portable) {
		return build(c, portable, !portable);
	}

	/**
	 * The statements of a criteria; prefilter: the search through the cheap test of {@link SearchPrefilter} first
	 * ({@link #prefilter()}), false: the LIKE alone (H2, or a text column that is not a varchar of a checked collation).
	 */
	public static Built build(Criteria c, boolean portable, boolean prefilter) {
		Map<String, Object> parameters = new LinkedHashMap<>();
		boolean filtered = filtered(c);
		String from = " FROM " + (filtered ? marked(c, parameters, prefilter) : "item") + " i";
		parameters.put("allStatuses", allStatuses(c));
		List<String> groups = lineConditions(c, filtered ? "MAX(i.hit)" : null, "COUNT(*)", "MAX(" + ACTIVE_OF_I + ")");
		String grouped = " WHERE " + STATUS_OF_I + GROUP + (groups.isEmpty() ? "" : " HAVING " + String.join(" AND ", groups));
		String lines = "SELECT i.nav_item_no AS nav_item_no, MIN(i.id) AS item_id"
				+ (c.getLike() == null ? "" : ", COUNT(*) OVER () AS " + COUNT_COLUMN) + from + sortJoins(c) + grouped
				+ " ORDER BY " + order(c, portable);
		String count = "SELECT COUNT(*) AS " + COUNT_COLUMN + " FROM (SELECT i.nav_item_no AS n" + from + grouped + ") g";
		return new Built(lines, count, parameters);
	}

	/**
	 * The families' and sub-families' place in the order of their names, for the family sort: the smallest name of a line is
	 * at its smallest place, and numbers are compared ten times faster than names.
	 */
	private static final String FAMILY_PLACES = " LEFT JOIN (SELECT n.id AS id, DENSE_RANK() OVER (ORDER BY n.name) AS place"
			+ " FROM item_family n WHERE n.name IS NOT NULL) f ON f.id = i.item_family_id"
			+ " LEFT JOIN (SELECT n.id AS id, DENSE_RANK() OVER (ORDER BY n.name) AS place"
			+ " FROM item_sub_family n WHERE n.name IS NOT NULL) sf ON sf.id = i.item_sub_family_id";

	/** What the sort reads beside item: the families' places, or the criteria's own price. */
	private static String sortJoins(Criteria c) {
		String sort = trim(c.getSort());
		if ("family".equalsIgnoreCase(sort)) {
			return FAMILY_PLACES;
		}
		return "price".equalsIgnoreCase(sort) && c.getLinePrice() != null && c.getLinePriceJoin() != null ? c.getLinePriceJoin()
				: "";
	}

	/**
	 * The columns ({@link #LINE_COLUMNS}) of the lines of a page, over their items of the criteria's status: one statement
	 * for the NAV item numbers, one for the single items (each finds its rows by an index; written with an OR it may not).
	 */
	public static List<Built> columns(Criteria c, List<String> navItemNos, List<Long> itemIds) {
		List<Built> statements = new ArrayList<>();
		if (!navItemNos.isEmpty()) {
			Map<String, Object> parameters = columnParameters(c);
			List<String> numbers = new ArrayList<>();
			for (String navItemNo : navItemNos) {
				String name = "nav" + numbers.size();
				numbers.add("CAST(:" + name + " AS VARCHAR(255))");
				parameters.put(name, navItemNo);
			}
			statements.add(new Built(select(c) + " WHERE " + STATUS_OF_I + " AND i.nav_item_no IN (" + String.join(", ", numbers)
					+ ")" + GROUP, null, parameters));
		}
		if (!itemIds.isEmpty()) {
			Map<String, Object> parameters = columnParameters(c);
			parameters.put("itemIds", itemIds);
			statements.add(new Built(select(c) + " WHERE " + STATUS_OF_I + " AND i.id IN (:itemIds)" + GROUP, null, parameters));
		}
		return statements;
	}

	private static Map<String, Object> columnParameters(Criteria c) {
		Map<String, Object> parameters = new LinkedHashMap<>(c.getItemParameters());
		parameters.put("allStatuses", allStatuses(c));
		return parameters;
	}

	private static int allStatuses(Criteria c) {
		return c.isActiveOnly() && !c.isInactiveOnly() ? 0 : 1;
	}

	/** An item row (alias i) is active: a null active counts as active. */
	static final String ACTIVE_OF_I = "CASE WHEN i.active IS NULL OR i.active = 1 THEN 1 ELSE 0 END";

	/** True when the criteria asks something of the items (a search, a filter), beyond their status. */
	private static boolean filtered(Criteria c) {
		return c.getLike() != null || !conditions(c, "m", new LinkedHashMap<>()).isEmpty();
	}

	/**
	 * The items, each with hit: 1 when it matches the search and the filters, else 0; a line is kept, with all its items of the
	 * status, when one of them has a hit. 3.12.0: one reading of the items for every criteria, 0.3 to 0.8 s for ZEN's 172,641;
	 * the two derived tables of before (the matching NAV numbers, the matching single items) read them, and searched their
	 * texts, twice more: up to 2.8 s with a filter beside the search.
	 */
	private static String marked(Criteria c, Map<String, Object> parameters, boolean prefilter) {
		List<String> match = conditions(c, "m", parameters);
		String found = "";
		if (c.getLike() != null) {
			String word = prefilter ? searchWord(c.getLike()) : null;
			parameters.put("search", c.getLike());
			if (word != null) {
				parameters.put("searchWord", word);
			}
			match.add(0, "x.id IS NOT NULL");
			found = " LEFT JOIN " + matchedIds(word != null) + " x ON x.id = m.id";
		}
		return "(SELECT m.*, CASE WHEN " + String.join(" AND ", match) + " THEN 1 ELSE 0 END AS hit FROM item m" + found + ")";
	}

	/** The word of a like for {@link SearchPrefilter}; null when the text typed has a wildcard of LIKE, or it cannot follow it. */
	static String searchWord(String like) {
		String typed = like.substring(1, like.length() - 1);
		return typed.matches("[^%_\\[]+") ? SearchPrefilter.word(typed) : null;
	}

	/**
	 * The conditions on a whole line (one item found, if anything is asked of them: hit; variants YES / NO; status Inactive), on
	 * its number of items of the status and on whether one of them is active, as written by the caller (aggregates of the
	 * lines, window values of the items).
	 */
	static List<String> lineConditions(Criteria c, String hit, String itemCount, String anyActive) {
		List<String> groups = new ArrayList<>();
		if (hit != null) {
			groups.add(hit + " = 1");
		}
		if ("YES".equalsIgnoreCase(trim(c.getVariants()))) {
			groups.add(itemCount + " > 1");
		} else if ("NO".equalsIgnoreCase(trim(c.getVariants()))) {
			groups.add(itemCount + " = 1");
		}
		if (c.isInactiveOnly()) {
			groups.add(anyActive + " = 0");
		}
		return groups;
	}

	/**
	 * 3.1.2, the Excel export of the store's Articles page: the columns of one item row ({@link #items}), in this order
	 * (ItemCatalogueService.exportRows reads them so).
	 */
	public static final List<String> ITEM_COLUMNS = Collections.unmodifiableList(Arrays.asList("item_id", "nav_item_no",
			"item_code", "variant_code", "variant_description", "item_name", "barcode", "family_name", "sub_family_name",
			"category_code", "category_name", "section_code", "section_name", "unit_price", "vat_percent",
			"stock_quantity", "min_stock_level", "cost_price", "max_discount", "active", "origin", "own_price",
			"clearance", "public_price", "type", "unit_of_measure"));

	/**
	 * One item's columns: its barcode the primary one of item_barcode, else the item's own, else its first; the names of
	 * its catégorie and section read by code (a code may repeat in item_section, one per sous-famille).
	 */
	static final String ITEM_SELECT = "SELECT i.id AS item_id, i.nav_item_no AS nav_item_no, i.item_code AS item_code,"
			+ " i.variant_code AS variant_code, i.variant_description AS variant_description, i.name AS item_name,"
			+ " COALESCE((SELECT MIN(b.barcode) FROM item_barcode b WHERE b.item_id = i.id AND b.is_primary = 1),"
			+ " NULLIF(i.barcode, ''), (SELECT MIN(b.barcode) FROM item_barcode b WHERE b.item_id = i.id)) AS barcode,"
			+ " f.name AS family_name, sf.name AS sub_family_name, i.category_code AS category_code,"
			+ " (SELECT MIN(c.name) FROM item_category c WHERE c.code = i.category_code) AS category_name,"
			+ " i.section_code AS section_code,"
			+ " (SELECT MIN(s.name) FROM item_section s WHERE s.code = i.section_code) AS section_name,"
			+ " i.unit_price AS unit_price, i.defaultvat AS vat_percent, i.stock_quantity AS stock_quantity,"
			+ " i.min_stock_level AS min_stock_level, i.cost_price AS cost_price,"
			+ " i.maximum_authorized_discount AS max_discount, " + ACTIVE_OF_I + " AS active, i.origin AS origin,"
			+ " i.own_price AS own_price, i.clearance AS clearance, i.public_price AS public_price, i.type AS type,"
			+ " i.unit_of_measure AS unit_of_measure";

	/** One line of the list: its NAV item number, else its one item. */
	static final String LINE_OF_I = "PARTITION BY i.nav_item_no, CASE WHEN i.nav_item_no IS NULL THEN i.id END";

	/**
	 * 3.1.2, the Excel export of the store's Articles page: the items of the lines the list shows for a criteria (the
	 * variants a line opens on, of the status), one row each ({@link #ITEM_COLUMNS}), in the list's sort (by item: the
	 * stock and the price are the item's own), then by code. The line conditions read window values (the line's items
	 * of the status, one of them active) in a derived table.
	 */
	public static Built items(Criteria c, boolean portable) {
		return items(c, portable, !portable);
	}

	/** {@link #items(Criteria, boolean)}; prefilter: as for {@link #build(Criteria, boolean, boolean)}. */
	public static Built items(Criteria c, boolean portable, boolean prefilter) {
		Map<String, Object> parameters = new LinkedHashMap<>();
		boolean filtered = filtered(c);
		String from = " FROM " + (filtered ? marked(c, parameters, prefilter) : "item") + " i" + FAMILY_JOINS;
		parameters.put("allStatuses", allStatuses(c));
		List<String> groups = lineConditions(c, filtered ? "x.line_hit" : null, "x.line_items", "x.line_active");
		String inner = ITEM_SELECT + ", COUNT(*) OVER (" + LINE_OF_I + ") AS line_items, MAX(" + ACTIVE_OF_I + ") OVER ("
				+ LINE_OF_I + ") AS line_active" + (filtered ? ", MAX(i.hit) OVER (" + LINE_OF_I + ") AS line_hit" : "") + from
				+ " WHERE " + STATUS_OF_I;
		String sql = "SELECT x.* FROM (" + inner + ") x" + (groups.isEmpty() ? "" : " WHERE " + String.join(" AND ", groups))
				+ " ORDER BY " + itemOrder(c, portable);
		return new Built(sql, null, parameters);
	}

	/** The order of the item rows: the list's sort on the item's own values, then the line's code and the item code. */
	static String itemOrder(Criteria c, boolean portable) {
		String dir = c.isDescending() ? " DESC" : " ASC";
		String sort = trim(c.getSort());
		String code = codeOrder("COALESCE(x.nav_item_no, x.item_code)", "x.item_code", " ASC", portable);
		if ("name".equalsIgnoreCase(sort)) {
			return "x.item_name" + dir + ", " + code;
		}
		if ("price".equalsIgnoreCase(sort)) {
			return "CASE WHEN x.unit_price IS NULL THEN 1 ELSE 0 END, x.unit_price * (1 + COALESCE(x.vat_percent, 0) / 100.0)"
					+ dir + ", " + code;
		}
		if ("family".equalsIgnoreCase(sort)) {
			return "CASE WHEN x.family_name IS NULL THEN 1 ELSE 0 END, x.family_name" + dir + ", x.sub_family_name" + dir
					+ ", " + code;
		}
		if ("stock".equalsIgnoreCase(sort)) {
			return "COALESCE(x.stock_quantity, 0)" + dir + ", " + code;
		}
		if ("variants".equalsIgnoreCase(sort)) {
			return "x.line_items" + dir + ", " + code;
		}
		return codeOrder("COALESCE(x.nav_item_no, x.item_code)", "x.item_code", dir, portable);
	}

	/** The item rows of a criteria ({@link #items}), at most limit of them. */
	public List<Object[]> itemRows(Criteria criteria, int limit) {
		Built built = items(criteria, portable, prefilter());
		Query query = query(built.getLines(), built.getParameters());
		query.setMaxResults(limit);
		List<Object[]> answer = new ArrayList<>();
		for (Object row : query.getResultList()) {
			answer.add((Object[]) row);
		}
		return answer;
	}

	/** The lines' SELECT: {@link #SELECT} as it is, or (3.1.1) with the criteria's line price and its join. */
	static String select(Criteria c) {
		if (c.getLinePrice() == null) {
			return SELECT;
		}
		return SELECT.replace(PRICE_OF_I, c.getLinePrice())
				+ (c.getLinePriceJoin() == null ? "" : c.getLinePriceJoin());
	}

	/** The price of one item row (alias i) of the lines: the criteria's line price, else the item's own with VAT. */
	static String linePrice(Criteria c) {
		return c.getLinePrice() == null ? PRICE_OF_I : c.getLinePrice();
	}

	/** The filters on one item row (alias m), their parameters added. */
	static List<String> conditions(Criteria c, String a, Map<String, Object> parameters) {
		List<String> conditions = new ArrayList<>();
		if (c.getFamilyId() != null) {
			conditions.add(a + ".item_family_id = :familyId");
			parameters.put("familyId", c.getFamilyId());
		}
		if (c.getSubFamilyId() != null) {
			conditions.add(a + ".item_sub_family_id = :subFamilyId");
			parameters.put("subFamilyId", c.getSubFamilyId());
		}
		if (!blank(c.getDivisionCode())) {
			conditions.add(a + ".division_code = CAST(:divisionCode AS VARCHAR(255))");
			parameters.put("divisionCode", c.getDivisionCode().trim());
		}
		if (!blank(c.getCategoryCode())) {
			conditions.add(a + ".category_code = CAST(:categoryCode AS VARCHAR(255))");
			parameters.put("categoryCode", c.getCategoryCode().trim());
		}
		if (!blank(c.getSectionCode())) {
			conditions.add(a + ".section_code = CAST(:sectionCode AS VARCHAR(255))");
			parameters.put("sectionCode", c.getSectionCode().trim());
		}
		for (String condition : c.getItemConditions()) {
			conditions.add(condition.replace("{a}", a));
		}
		parameters.putAll(c.getItemParameters());
		String price = "i".equals(a) ? PRICE_OF_I : PRICE_OF_M;
		if (c.getPriceMin() != null) {
			conditions.add(price + " >= :priceMin");
			parameters.put("priceMin", c.getPriceMin());
		}
		if (c.getPriceMax() != null) {
			conditions.add(price + " <= :priceMax");
			parameters.put("priceMax", c.getPriceMax());
		}
		return conditions;
	}

	private static String and(List<String> conditions) {
		return conditions.isEmpty() ? "" : " AND " + String.join(" AND ", conditions);
	}

	/**
	 * The order: code (natural), name, family (lines without a family last), variants (the line's variant_count), stock
	 * (3.1.2, the sum of the line's items, none read as 0) or price
	 * (its price_min, lines without a price last), each then by code.
	 */
	static String order(Criteria c, boolean portable) {
		String dir = c.isDescending() ? " DESC" : " ASC";
		String sort = trim(c.getSort());
		if ("name".equalsIgnoreCase(sort)) {
			return "MIN(i.name)" + dir + ", " + codeOrder(" ASC", portable);
		}
		if ("variants".equalsIgnoreCase(sort)) {
			return "COUNT(*)" + dir + ", " + codeOrder(" ASC", portable);
		}
		if ("price".equalsIgnoreCase(sort)) {
			String price = linePrice(c);
			return "CASE WHEN MIN(" + price + ") IS NULL THEN 1 ELSE 0 END, MIN(" + price + ")" + dir + ", "
					+ codeOrder(" ASC", portable);
		}
		if ("family".equalsIgnoreCase(sort)) {
			return "CASE WHEN MIN(f.place) IS NULL THEN 1 ELSE 0 END, MIN(f.place)" + dir + ", MIN(sf.place)" + dir + ", "
					+ codeOrder(" ASC", portable);
		}
		if ("stock".equalsIgnoreCase(sort)) {
			// 3.1.2, the store's Articles page: the line's stock (its items' sum, no stock read as 0)
			return "SUM(COALESCE(i.stock_quantity, 0))" + dir + ", " + codeOrder(" ASC", portable);
		}
		return codeOrder(dir, portable);
	}

	/** Codes of digits only first, by their number; then the others as text; then the line's smallest id. */
	static String codeOrder(String dir, boolean portable) {
		String number = portable ? CODE_IS_NUMBER_PORTABLE : CODE_IS_NUMBER;
		return "CASE WHEN " + number + " THEN 0 ELSE 1 END" + dir + ", CASE WHEN " + number + " THEN CAST("
				+ CODE + " AS DECIMAL(38,0)) END" + dir + ", " + CODE + dir + ", MIN(i.id)" + dir;
	}

	/**
	 * The same natural order on any code column (Network stock, 3.1.0): the codes of 1 to 38 digits first, by their
	 * number, then the others as text, then id; the same SQL as {@link #codeOrder(String, boolean)} on another column.
	 */
	public static String codeOrder(String code, String id, String dir, boolean portable) {
		String size = "(" + code + " <> '' AND " + code + " NOT LIKE '" + repeat('_', 39) + "%')";
		String number = "(" + size + " AND " + (portable ? withoutDigits(code) + " = ''"
				: code + " COLLATE Latin1_General_BIN NOT LIKE '%[^0-9]%'") + ")";
		return "CASE WHEN " + number + " THEN 0 ELSE 1 END" + dir + ", CASE WHEN " + number + " THEN CAST(" + code
				+ " AS DECIMAL(38,0)) END" + dir + ", " + code + dir + ", " + id + dir;
	}

	/**
	 * The flags of the page, from the data: [has_variants, has_families, has_division, has_category, has_section,
	 * has_barcodes]; one existence check each (ZEN has catégories and divisions but no section). The head office counts
	 * its points de stock apart (HoItemCatalogueQuery). has_variants asks for a second item of the same number, not for
	 * a count per number: it stops at the first.
	 */
	public static final String FLAGS = "SELECT"
			+ " CASE WHEN EXISTS (SELECT 1 FROM item v JOIN item w ON w.nav_item_no = v.nav_item_no"
			+ " AND w.id > v.id) THEN 1 ELSE 0 END AS has_variants,"
			+ " CASE WHEN EXISTS (SELECT 1 FROM item v WHERE v.item_family_id IS NOT NULL) THEN 1 ELSE 0 END AS has_families,"
			+ " CASE WHEN EXISTS (SELECT 1 FROM item v WHERE v.division_code IS NOT NULL) THEN 1 ELSE 0 END AS has_division,"
			+ " CASE WHEN EXISTS (SELECT 1 FROM item v WHERE v.category_code IS NOT NULL) THEN 1 ELSE 0 END AS has_category,"
			+ " CASE WHEN EXISTS (SELECT 1 FROM item v WHERE v.section_code IS NOT NULL) THEN 1 ELSE 0 END AS has_section,"
			+ " CASE WHEN EXISTS (SELECT 1 FROM item_barcode b) THEN 1 ELSE 0 END AS has_barcodes";

	/** The families that have an item: [id, code, name, catégorie code]. */
	public static final String FAMILIES = "SELECT f.id AS id, f.code AS code, f.name AS name,"
			+ " f.category_code AS category_code FROM item_family f"
			+ " WHERE f.id IN (SELECT v.item_family_id FROM item v) ORDER BY f.name, f.code";

	/** The sub-families that have an item: [id, code, name, family id]. */
	public static final String SUB_FAMILIES = "SELECT sf.id AS id, sf.code AS code, sf.name AS name,"
			+ " sf.item_family_id AS family_id FROM item_sub_family sf WHERE sf.id IN (SELECT v.item_sub_family_id FROM item v)"
			+ " ORDER BY sf.name, sf.code";

	/** The division codes of the items (no table): [code]. */
	public static final String DIVISIONS = "SELECT DISTINCT v.division_code AS code FROM item v"
			+ " WHERE v.division_code IS NOT NULL ORDER BY code";

	/** The catégorie codes of the items with their name where the table has the code: [code, name]. */
	public static final String CATEGORIES = "SELECT v.code AS code, MIN(c.name) AS name FROM (SELECT DISTINCT t.category_code"
			+ " AS code FROM item t WHERE t.category_code IS NOT NULL) v LEFT JOIN item_category c ON c.code = v.code"
			+ " GROUP BY v.code ORDER BY v.code";

	/** The section codes of the items with their name and their sub-family's code: [code, name, sub-family code]. */
	public static final String SECTIONS = "SELECT v.code AS code, MIN(s.name) AS name,"
			+ " MIN(s.sub_family_code) AS sub_family_code FROM (SELECT DISTINCT t.section_code AS code FROM item t"
			+ " WHERE t.section_code IS NOT NULL) v LEFT JOIN item_section s ON s.code = v.code"
			+ " GROUP BY v.code ORDER BY v.code";

	/**
	 * 3.1.1 (the store's Articles page): the items of a page's lines that match the search, every status: [item id,
	 * nav_item_no], the items of these NAV item numbers and these single items (ids) found by the same search as the list
	 * (NAV number, item code, name, legacy barcode or a barcode, contains). Empty without a search or without a line.
	 */
	public static Built matched(String like, Collection<String> navItemNos, Collection<Long> itemIds) {
		Map<String, Object> parameters = new LinkedHashMap<>();
		List<String> keys = new ArrayList<>();
		if (navItemNos != null && !navItemNos.isEmpty()) {
			keys.add("m.nav_item_no IN (:navItemNos)");
			parameters.put("navItemNos", new ArrayList<>(navItemNos));
		}
		if (itemIds != null && !itemIds.isEmpty()) {
			keys.add("m.id IN (:itemIds)");
			parameters.put("itemIds", new ArrayList<>(itemIds));
		}
		if (like == null || keys.isEmpty()) {
			return null;
		}
		parameters.put("search", like);
		String sql = "SELECT m.id AS item_id, m.nav_item_no AS nav_item_no FROM item m WHERE (" + String.join(" OR ", keys)
				+ ") AND (" + ITEM_MATCHES.replace("{a}", "m") + " OR EXISTS (SELECT 1 FROM item_barcode b WHERE b.item_id = m.id AND "
				+ BARCODE_MATCHES + ")) ORDER BY m.id";
		return new Built(sql, null, parameters);
	}

	/** The columns of {@link #details}, in this order (read by the index constants below). */
	public static final List<String> DETAIL_COLUMNS = Collections.unmodifiableList(Arrays.asList("item_id",
			"nav_item_no", "origin", "own_price", "head_office_price", "clearance", "public_price", "unit_price",
			"vat_percent", "min_stock_level", "max_discount", "cost_price"));

	public static final int DET_ITEM_ID = 0;
	public static final int DET_NAV_ITEM_NO = 1;
	public static final int DET_ORIGIN = 2;
	public static final int DET_OWN_PRICE = 3;
	public static final int DET_HEAD_OFFICE_PRICE = 4;
	public static final int DET_CLEARANCE = 5;
	public static final int DET_PUBLIC_PRICE = 6;
	public static final int DET_UNIT_PRICE = 7;
	public static final int DET_VAT_PERCENT = 8;
	public static final int DET_MIN_STOCK_LEVEL = 9;
	public static final int DET_MAX_DISCOUNT = 10;
	public static final int DET_COST_PRICE = 11;

	/**
	 * 3.1.2 (the store's Articles page): the fields of a page's items its lines show beyond the grouped columns, every
	 * status: the items of these NAV item numbers and these single items (ids), one row each ({@link #DETAIL_COLUMNS}).
	 * Null without a line.
	 */
	public static Built details(Collection<String> navItemNos, Collection<Long> itemIds) {
		Map<String, Object> parameters = new LinkedHashMap<>();
		List<String> keys = new ArrayList<>();
		if (navItemNos != null && !navItemNos.isEmpty()) {
			keys.add("m.nav_item_no IN (:navItemNos)");
			parameters.put("navItemNos", new ArrayList<>(navItemNos));
		}
		if (itemIds != null && !itemIds.isEmpty()) {
			keys.add("m.id IN (:itemIds)");
			parameters.put("itemIds", new ArrayList<>(itemIds));
		}
		if (keys.isEmpty()) {
			return null;
		}
		String sql = "SELECT m.id AS item_id, m.nav_item_no AS nav_item_no, m.origin AS origin, m.own_price AS own_price,"
				+ " m.head_office_price AS head_office_price, m.clearance AS clearance, m.public_price AS public_price,"
				+ " m.unit_price AS unit_price, m.defaultvat AS vat_percent, m.min_stock_level AS min_stock_level,"
				+ " m.maximum_authorized_discount AS max_discount, m.cost_price AS cost_price FROM item m WHERE "
				+ String.join(" OR ", keys) + " ORDER BY m.id";
		return new Built(sql, null, parameters);
	}

	/** The fields of a page's items ({@link #details}); empty without a line. */
	public List<Object[]> detailRows(Collection<String> navItemNos, Collection<Long> itemIds) {
		Built built = details(navItemNos, itemIds);
		if (built == null) {
			return new ArrayList<>();
		}
		Query query = entityManager.createNativeQuery(built.getLines());
		built.getParameters().forEach(query::setParameter);
		List<Object[]> answer = new ArrayList<>();
		for (Object row : query.getResultList()) {
			answer.add((Object[]) row);
		}
		return answer;
	}

	/** The items of a page's lines that match the search ({@link #matched}): [item id, nav_item_no]. */
	public List<Object[]> matchedItems(String like, Collection<String> navItemNos, Collection<Long> itemIds) {
		Built built = matched(like, navItemNos, itemIds);
		if (built == null) {
			return new ArrayList<>();
		}
		Query query = entityManager.createNativeQuery(built.getLines());
		built.getParameters().forEach(query::setParameter);
		List<Object[]> answer = new ArrayList<>();
		for (Object row : query.getResultList()) {
			answer.add((Object[]) row);
		}
		return answer;
	}

	/** The result of a statement without parameters. */
	@SuppressWarnings("unchecked")
	public List<Object[]> rows(String sql) {
		List<?> rows = entityManager.createNativeQuery(sql).getResultList();
		List<Object[]> answer = new ArrayList<>();
		for (Object row : rows) {
			answer.add(row instanceof Object[] ? (Object[]) row : new Object[] { row });
		}
		return answer;
	}

	private static String withoutDigits(String expression) {
		String text = expression;
		for (char digit = '0'; digit <= '9'; digit++) {
			text = "REPLACE(" + text + ", '" + digit + "', '')";
		}
		return text;
	}

	private static String repeat(char c, int times) {
		StringBuilder text = new StringBuilder();
		for (int i = 0; i < times; i++) {
			text.append(c);
		}
		return text.toString();
	}

	private static boolean blank(String value) {
		return value == null || value.trim().isEmpty();
	}

	private static String trim(String value) {
		return value == null ? null : value.trim();
	}
}
