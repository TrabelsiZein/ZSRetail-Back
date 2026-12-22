package com.digithink.zsretail.core.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemDiscount;

/**
 * 3.12.0 (ZEN): the discounts per item in force on one day, for one request: read when first asked, all the items announced
 * ({@link #expect}) in one query, each code once. {@link #NONE}: the table is empty, nothing is ever read.
 */
public final class ItemDiscountsOfDay {

	/** The table is empty. */
	public static final ItemDiscountsOfDay NONE = new ItemDiscountsOfDay(null);

	/** SQL Server takes 2,100 parameters at most. */
	private static final int CODES_PER_QUERY = 1000;

	/** The rows in force that day for these codes (ItemDiscountRepository.findInForce); null: the table is empty. */
	private final Function<Collection<String>, List<ItemDiscount>> rows;
	// In any case, as the database compares codes
	private final Set<String> waiting = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
	private final Set<String> read = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
	private final Map<String, ItemDiscount> found = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

	public ItemDiscountsOfDay(Function<Collection<String>, List<ItemDiscount>> rows) {
		this.rows = rows;
	}

	/** The table is empty: no item has a discount. */
	public boolean none() {
		return rows == null;
	}

	/** These items may be asked: read with the first one asked. */
	public void expect(Iterable<Item> items) {
		if (!none()) {
			items.forEach(this::announce);
		}
	}

	private void announce(Item item) {
		for (String code : new String[] { codeOf(item.getItemCode()), codeOf(item.getNavItemNo()) }) {
			if (code != null && !read.contains(code)) {
				waiting.add(code);
			}
		}
	}

	/** The item's discount in force: its own code's, else its ERP item number's; null: none. */
	public ItemDiscount of(Item item) {
		if (none() || item == null) {
			return null;
		}
		String own = codeOf(item.getItemCode());
		String number = codeOf(item.getNavItemNo());
		if (own != null && !read.contains(own) || number != null && !read.contains(number)) {
			announce(item);
			readWaiting();
		}
		ItemDiscount ofItem = own == null ? null : found.get(own);
		return ofItem != null || number == null ? ofItem : found.get(number);
	}

	private void readWaiting() {
		List<String> codes = new ArrayList<>(waiting);
		for (int from = 0; from < codes.size(); from += CODES_PER_QUERY) {
			for (ItemDiscount row : rows.apply(codes.subList(from, Math.min(codes.size(), from + CODES_PER_QUERY)))) {
				found.put(row.getCode().trim(), row);
			}
		}
		read.addAll(codes);
		waiting.clear();
	}

	private static String codeOf(String code) {
		return code == null || code.trim().isEmpty() ? null : code.trim();
	}
}
