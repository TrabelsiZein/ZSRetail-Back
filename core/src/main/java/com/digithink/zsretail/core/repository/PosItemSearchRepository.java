package com.digithink.zsretail.core.repository;

import java.util.ArrayList;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.digithink.zsretail.core.utils.SearchPrefilter;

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

	/**
	 * The query of these words; their patterns added to args, in the order of its parameters. tested: the cheap test before
	 * the LIKE of each word it can follow; false (the name or the code is not a varchar of a checked collation): the LIKE alone.
	 */
	static String sql(List<String> words, List<Object> args, boolean tested) {
		StringBuilder sql = new StringBuilder(SELECT);
		for (String word : words) {
			String filter = tested ? SearchPrefilter.word(word) : null;
			if (filter != null) {
				args.add(filter);
				args.add(filter);
			}
			sql.append(" AND ").append(filter != null ? FILTERED_WORD : WORD);
			String pattern = "%" + escapeLike(word) + "%";
			args.add(pattern);
			args.add(pattern);
		}
		return sql.append(" ORDER BY i.name, i.id").toString();
	}

	/** A typed % _ [ or \ is searched as itself, never as a wildcard (with ESCAPE '\'; the stock report's search too). */
	public static String escapeLike(String word) {
		return word.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_").replace("[", "\\[");
	}
}
