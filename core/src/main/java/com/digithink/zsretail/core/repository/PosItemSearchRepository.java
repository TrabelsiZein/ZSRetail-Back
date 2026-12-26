package com.digithink.zsretail.core.repository;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.digithink.zsretail.core.utils.SearchPrefilter;

import lombok.Value;

/**
 * 3.1.0: the till's search over the whole catalogue (the POS screen's search box, whatever level is open). Native SQL
 * because SQL Server alone ignores accents here ({@link #COLLATION}: "creme" finds "CRÈME") and the number of words
 * varies. Each word must appear anywhere in the item's name or code, in any order. The items are those the grid lists
 * ({@code ItemService.listedInPos}, in an active sub-family or none: the conditions of
 * {@link ItemRepository#findPosGridLevels()}). Barcodes are not searched here (a part of a barcode is never typed; a whole one
 * is matched exactly by ItemService through its unique index).
 * <p>
 * 3.12.0, ZEN's 172,641 items: ix_item_pos_name (db/3.12.0) holds what the search reads in the order of its answer, so it
 * stops at the last item asked and never sorts; and a word goes through a cheap test before the collation decides
 * ({@link SearchPrefilter}): the same items found, one processor for 0.25 s at most (a word found nowhere), not 0.95 s.
 * That test only where the name and the code are varchar under a collation it was checked with
 * ({@link SearchPrefilterColumns}); elsewhere (an nvarchar column) the collation alone, as in 3.1.0.
 */
@Repository
public class PosItemSearchRepository {

	/** Case and accent insensitive; the code page of French_CI_AS, so the varchar columns compare as stored. */
	static final String COLLATION = "Latin1_General_CI_AI";

	static final String WORD = "(i.name COLLATE " + COLLATION + " LIKE ? ESCAPE '\\' OR i.item_code COLLATE " + COLLATION
			+ " LIKE ? ESCAPE '\\')";

	/** The same after the cheap test on the name and the code together: the word twice, then its two patterns. */
	static final String FILTERED_WORD = SearchPrefilter.sql("i.name + CHAR(1) + i.item_code", "?", WORD);

	static final String SELECT = "SELECT TOP (?) i.id FROM item i LEFT JOIN item_sub_family sf ON sf.id = i.item_sub_family_id"
			+ " WHERE (i.active IS NULL OR i.active = 1) AND (i.show_in_pos IS NULL OR i.show_in_pos = 1)"
			+ " AND i.unit_price > 0 AND (sf.id IS NULL OR sf.active IS NULL OR sf.active = 1)";

	static final String ITEMS_ORDER = " ORDER BY i.name, i.id";

	/**
	 * 3.13.0, the articles found (POS_GROUP_VARIANTS): rows {one of its variants, the ERP item number}, by name, each number once
	 * per name. Every word in the article's name or number: the names and numbers are grouped first,
	 * alone, in the order of ix_item_pos_article (db/3.13.0), so a word is tested once per article and no more once per variant,
	 * and the read stops at the last article asked. "One of its variants is listed" is asked of the articles found only.
	 * The TOP inside holds the words out of the grouping (SQL Server would test them on each variant).
	 * <p>
	 * Asked alone, never in one statement with {@link #OTHER_ITEMS}: beside this read of the whole index, SQL Server 2019 does
	 * the sort of the other items in batch mode, which asks for 66 MB of memory for one row (it used 1), and a server short of
	 * memory made the search wait seconds for them. Alone, this one sorts nothing and asks for none; the others ask for 1 MB.
	 * No hint: older versions refuse MAX_GRANT_PERCENT.
	 */
	static final String ARTICLES = "SELECT TOP (?) (SELECT MIN(v.id) FROM item v"
			+ " WHERE v.name = g.name AND v.nav_item_no = g.nav_item_no) AS id, g.nav_item_no"
			+ " FROM (SELECT TOP (2147483647) name, nav_item_no FROM item WHERE nav_item_no <> ''"
			+ " GROUP BY name, nav_item_no ORDER BY name, nav_item_no) g WHERE EXISTS (" + SELECT.replace("SELECT TOP (?) i.id", "SELECT 1")
			+ " AND i.name = g.name AND i.nav_item_no = g.nav_item_no)";

	static final String ARTICLES_ORDER = " ORDER BY g.name, g.nav_item_no";

	/** Then the items without an ERP item number, as {@link #SELECT} finds them. */
	static final String OTHER_ITEMS = SELECT + " AND (i.nav_item_no IS NULL OR i.nav_item_no = '')";

	/** The two lists in one, when both found something (a catalogue with and without numbers): the order is the database's. */
	static final String BOTH_ORDER = " ORDER BY i.name, NULLIF(i.nav_item_no, ''), i.id";

	private final JdbcTemplate jdbc;

	/** Whether the cheap test may be asked on the name and the code of this database (varchar, a checked collation). */
	private final SearchPrefilterColumns columns;

	public PosItemSearchRepository(JdbcTemplate jdbc, SearchPrefilterColumns columns) {
		this.jdbc = jdbc;
		this.columns = columns;
	}

	/**
	 * The ids of the items whose name or code holds every word, ordered by name, at most {@code limit}.
	 *
	 * @param words the words typed, none empty (the caller splits and caps them)
	 * @param limit the most ids returned
	 */
	public List<Long> findIds(List<String> words, int limit) {
		List<Object> args = new ArrayList<>();
		args.add(limit);
		String sql = sql(words, args, columns != null && columns.checked("item", "name", "item_code"));
		return jdbc.queryForList(sql, Long.class, args.toArray());
	}

	/** One line of {@link #findArticles}: an article (its ERP item number), or an item without one (its id). */
	@Value
	public static class ArticleHit {
		String navItemNo;
		Long itemId;
	}

	/** 3.13.0: the articles whose name or number holds every word, ordered by name, at most {@code limit} ({@link #ARTICLES}). */
	public List<ArticleHit> findArticles(List<String> words, int limit) {
		List<Object> args = new ArrayList<>();
		args.add(limit);
		StringBuilder sql = new StringBuilder(ARTICLES);
		words(sql, args, words, "g.name", "g.nav_item_no", columns != null && columns.checked("item", "name", "nav_item_no"));
		Map<Long, ArticleHit> hits = new LinkedHashMap<>();
		jdbc.query(sql.append(ARTICLES_ORDER).toString(), (row, n) -> hits.put(row.getLong(1), new ArticleHit(row.getString(2), null)),
				args.toArray());

		args = new ArrayList<>();
		args.add(limit);
		sql = new StringBuilder(OTHER_ITEMS);
		words(sql, args, words, "i.name", "i.item_code", columns != null && columns.checked("item", "name", "item_code"));
		List<Long> others = jdbc.queryForList(sql.append(ITEMS_ORDER).toString(), Long.class, args.toArray());
		boolean both = !hits.isEmpty() && !others.isEmpty();
		others.forEach(id -> hits.put(id, new ArticleHit(null, id)));
		if (!both) {
			return new ArrayList<>(hits.values());
		}
		String ids = String.join(", ", Collections.nCopies(hits.size(), "?"));
		return jdbc.queryForList("SELECT i.id FROM item i WHERE i.id IN (" + ids + ")" + BOTH_ORDER, Long.class, hits.keySet().toArray())
				.stream().limit(limit).map(hits::get).collect(Collectors.toList());
	}

	/**
	 * The query of these words; their patterns added to args, in the order of its parameters. tested: the cheap test before
	 * the LIKE of each word it can follow; false (the name or the code is not a varchar of a checked collation): the LIKE alone.
	 */
	static String sql(List<String> words, List<Object> args, boolean tested) {
		StringBuilder sql = new StringBuilder(SELECT);
		words(sql, args, words, "i.name", "i.item_code", tested);
		return sql.append(ITEMS_ORDER).toString();
	}

	/** One condition per word on these two texts, {@link #FILTERED_WORD} or {@link #WORD} written for them. */
	private static void words(StringBuilder sql, List<Object> args, List<String> words, String name, String code, boolean tested) {
		for (String word : words) {
			String filter = tested ? SearchPrefilter.word(word) : null;
			if (filter != null) {
				args.add(filter);
				args.add(filter);
			}
			sql.append(" AND ").append((filter != null ? FILTERED_WORD : WORD).replace("i.name", name).replace("i.item_code", code));
			String pattern = "%" + escapeLike(word) + "%";
			args.add(pattern);
			args.add(pattern);
		}
	}

	/** A typed % _ [ or \ is searched as itself, never as a wildcard (with ESCAPE '\'; the stock report's search too). */
	public static String escapeLike(String word) {
		return word.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_").replace("[", "\\[");
	}
}
