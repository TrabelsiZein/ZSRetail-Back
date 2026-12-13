package com.digithink.zsretail.headoffice.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import com.digithink.zsretail.headoffice.model.HoTicketLine;

/**
 * 3.7.0, exchange step 2, part 2b (docs/roadmap/exchange.md "Part 2b"): what is already returned of each line of a
 * ticket, computed from the return copies' lines (no table of its own). A return line with its originalLineNo counts on
 * that line (when it is the same item). A return line without it (a copy of before 2b, or of a store not taking part)
 * is matched by its item code: on the ticket's lines of that item in line order, each filled up to its quantity, the
 * rest on the last one. The weak case: a ticket selling one item on two lines at two prices; an old return is counted on
 * the first line first, whatever line it really took back. The totals per item stay right. Pure, no database access.
 */
final class ReturnedQuantities {

	/** One returned line: [originalLineNo, itemCode, quantity, store id, return number] as HoReturnRepository.returnedLines. */
	static final class Row {
		final Integer originalLineNo;
		final String itemCode;
		final BigDecimal quantity;
		final Long storeId;
		final String returnNumber;

		Row(Integer originalLineNo, String itemCode, BigDecimal quantity, Long storeId, String returnNumber) {
			this.originalLineNo = originalLineNo;
			this.itemCode = itemCode;
			this.quantity = quantity == null ? BigDecimal.ZERO : quantity;
			this.storeId = storeId;
			this.returnNumber = returnNumber;
		}

		static Row of(Object[] row) {
			return new Row(row[0] == null ? null : ((Number) row[0]).intValue(), (String) row[1], (BigDecimal) row[2],
					row[3] == null ? null : ((Number) row[3]).longValue(), (String) row[4]);
		}
	}

	private final Map<Integer, HoTicketLine> lines = new TreeMap<>();
	private final Map<Integer, BigDecimal> returned = new TreeMap<>();
	/** 3.7.0, exchange 2d: what each store returned of each line (store id, null for a row without one). */
	private final Map<Integer, Map<Long, BigDecimal>> byStore = new TreeMap<>();

	private ReturnedQuantities(List<HoTicketLine> ticketLines) {
		List<HoTicketLine> sorted = new ArrayList<>(ticketLines);
		sorted.sort(Comparator.comparing(HoTicketLine::getLineNo, Comparator.nullsLast(Comparator.naturalOrder())));
		for (HoTicketLine line : sorted) {
			if (line.getLineNo() != null) {
				lines.put(line.getLineNo(), line);
				returned.put(line.getLineNo(), BigDecimal.ZERO);
			}
		}
	}

	/**
	 * What is returned of each line of the ticket, the rows of one return left out (storeId and returnNumber: the return
	 * being saved again, so sending it twice never counts it twice; null: none left out).
	 */
	static ReturnedQuantities of(List<HoTicketLine> ticketLines, List<Row> rows, Long skipStoreId, String skipReturnNumber) {
		ReturnedQuantities result = new ReturnedQuantities(ticketLines);
		Map<String, Map<Long, BigDecimal>> byItem = new LinkedHashMap<>();
		for (Row row : rows) {
			if (skipReturnNumber != null && skipReturnNumber.equals(row.returnNumber) && Objects.equals(skipStoreId, row.storeId)) {
				continue;
			}
			HoTicketLine line = row.originalLineNo == null ? null : result.lines.get(row.originalLineNo);
			if (line != null && Objects.equals(line.getItemCode(), row.itemCode)) {
				result.add(line.getLineNo(), row.storeId, row.quantity);
			} else if (row.itemCode != null) {
				byItem.computeIfAbsent(row.itemCode, code -> new LinkedHashMap<>()).merge(row.storeId, row.quantity,
						BigDecimal::add);
			}
		}
		byItem.forEach((itemCode, stores) -> stores.forEach((storeId, quantity) -> result.spread(itemCode, storeId, quantity)));
		return result;
	}

	private void add(Integer lineNo, Long storeId, BigDecimal quantity) {
		returned.merge(lineNo, quantity, BigDecimal::add);
		byStore.computeIfAbsent(lineNo, no -> new LinkedHashMap<>()).merge(storeId, quantity, BigDecimal::add);
	}

	/** An item's quantity returned without its line: on its lines in order, each up to what is left, the rest on the last. */
	private void spread(String itemCode, Long storeId, BigDecimal quantity) {
		BigDecimal left = quantity;
		Integer last = null;
		for (HoTicketLine line : lines.values()) {
			if (!itemCode.equals(line.getItemCode())) {
				continue;
			}
			last = line.getLineNo();
			BigDecimal room = remaining(last);
			BigDecimal taken = left.min(room);
			if (taken.signum() > 0) {
				add(last, storeId, taken);
				left = left.subtract(taken);
			}
		}
		if (last != null && left.signum() > 0) {
			add(last, storeId, left);
		}
	}

	/** The ticket's lines, by number. */
	Map<Integer, HoTicketLine> lines() {
		return lines;
	}

	/** Already returned of this line (0 for a line the ticket does not have). */
	BigDecimal returned(Integer lineNo) {
		return returned.getOrDefault(lineNo, BigDecimal.ZERO);
	}

	/** 3.7.0, exchange 2d: what each store returned of this line, by store id (empty when nothing). */
	Map<Long, BigDecimal> byStore(Integer lineNo) {
		return byStore.getOrDefault(lineNo, new LinkedHashMap<>());
	}

	/** The line's quantity less what is returned, never below 0. */
	BigDecimal remaining(Integer lineNo) {
		HoTicketLine line = lines.get(lineNo);
		if (line == null || line.getQuantity() == null) {
			return BigDecimal.ZERO;
		}
		BigDecimal left = line.getQuantity().subtract(returned(lineNo));
		return left.signum() < 0 ? BigDecimal.ZERO : left;
	}
}
