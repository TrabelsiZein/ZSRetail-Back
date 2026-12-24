package com.digithink.zsretail.headoffice.itemdiscount;

import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.TODAY;
import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.ZEN;
import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.line;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.link.dto.CopiesDownAnswerDTO;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountChanges.User;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountChanges.Written;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountPlan.Options;
import com.digithink.zsretail.headoffice.model.Store;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 3.12.0 (ZEN): cancellations in any order, whole or one planned code, with days going by in between,
 * against a model kept by the test: accepted or refused as documented, the rows of before exactly, the other codes untouched, the
 * counts, and a store that follows the feed pays what the head office's rows say on every day to come.
 */
class ItemDiscountCancelAnyOrderTest {

	/** The review ran 60 of them: more than 150 cancellations accepted. */
	private static final int HISTORIES = 6;
	private static final User OTHER = new User("sami", "Sami B.");
	private static final String[] ITEMS = { "A", "B", "C", "N~S", "N~M", "V~1", "V~2" };
	private static final Map<String, String> NUMBER_OF = new HashMap<>();
	static {
		NUMBER_OF.put("N~S", "N");
		NUMBER_OF.put("N~M", "N");
		NUMBER_OF.put("V~1", "V");
		NUMBER_OF.put("V~2", "V");
	}
	private static final String[] CODES = { "A", "B", "C", "N", "N~S", "N~M", "V", "V~1", "V~2" };

	private ItemDiscountBed bed;
	/** The days gone by: a date is kept as its day in the test's own time, which the shifts do not move. */
	private long gone;

	private static final class Ch {
		long id;
		long start;
		Map<String, List<String>> before;
		/** [code, line code]. */
		List<String[]> lines = new ArrayList<>();
		Set<String> cancelled = new HashSet<>();
	}

	private long day(java.sql.Date date) {
		return ChronoUnit.DAYS.between(TODAY, date.toLocalDate()) + gone;
	}

	/** Every column of every row but its id, by code. */
	private Map<String, List<String>> whole() {
		Map<String, List<String>> rows = new TreeMap<>();
		bed.jdbc.query("select code, percentage, start_date, end_date, origin, file_name, active, created_at, created_by,"
				+ " updated_at, updated_by from item_discount order by code, start_date", rs -> {
					rows.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(rs.getBigDecimal(2) + "|" + day(rs.getDate(3)) + "|"
							+ (rs.getDate(4) == null ? "" : String.valueOf(day(rs.getDate(4)))) + "|" + rs.getString(5) + "|" + rs.getString(6)
							+ "|" + rs.getObject(7) + "|" + rs.getObject(8) + "|" + rs.getString(9) + "|" + rs.getObject(10) + "|"
							+ rs.getString(11));
				});
		return rows;
	}

	/** [percentage, start, end or null] by code. */
	private Map<String, List<Object[]>> plainRows() {
		Map<String, List<Object[]>> rows = new HashMap<>();
		bed.jdbc.query("select code, percentage, start_date, end_date from item_discount", rs -> {
			rows.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(new Object[] { rs.getBigDecimal(2), day(rs.getDate(3)),
					rs.getDate(4) == null ? null : day(rs.getDate(4)) });
		});
		return rows;
	}

	/** The documented rule: the row of the code with the latest start reached; ended: none. */
	private static BigDecimal own(Map<String, List<Object[]>> rows, String code, long day) {
		Object[] last = null;
		for (Object[] row : rows.getOrDefault(code, Collections.emptyList())) {
			if ((Long) row[1] <= day && (last == null || (Long) row[1] > (Long) last[1])) {
				last = row;
			}
		}
		return last == null || last[2] != null && (Long) last[2] < day ? null : (BigDecimal) last[0];
	}

	private static BigDecimal pays(Map<String, List<Object[]>> rows, String code, long day) {
		BigDecimal its = own(rows, code, day);
		return its != null || !NUMBER_OF.containsKey(code) ? its : own(rows, NUMBER_OF.get(code), day);
	}

	private void daysGoBy(int days) {
		gone += days;
		String d = "dateadd('DAY', -" + days + ", ";
		bed.jdbc.update("update item_discount set start_date = " + d + "start_date), end_date = " + d + "end_date)");
		bed.jdbc.update("update ho_item_discount_change set start_date = " + d + "start_date), end_date = " + d + "end_date)");
		bed.jdbc.update("update ho_item_discount_change_line set new_start_date = " + d + "new_start_date), new_end_date = " + d
				+ "new_end_date), old_start_date = " + d + "old_start_date), old_end_date = " + d + "old_end_date)");
		bed.jdbc.update("update ho_item_discount_change_row set start_date = " + d + "start_date), end_date = " + d + "end_date)");
	}

	// ─── A store that follows the feed ───────────────────────────────

	private static final class Shop {
		String cursor = "";
		final Map<String, List<Object[]>> rows = new HashMap<>();
	}

	private void pull(Shop shop) {
		Store store = new Store();
		store.setId(1L);
		CopiesDownAnswerDTO answer;
		do {
			answer = bed.feed.pull(store, "ITEM_DISCOUNTS", shop.cursor, 3);
			for (JsonNode record : answer.getRecords()) {
				List<Object[]> rows = new ArrayList<>();
				for (JsonNode discount : record.get("discounts")) {
					rows.add(new Object[] { new BigDecimal(discount.get("percentage").asText()),
							ChronoUnit.DAYS.between(TODAY, LocalDate.parse(discount.get("startDate").asText())) + gone,
							discount.hasNonNull("endDate") ? ChronoUnit.DAYS.between(TODAY, LocalDate.parse(discount.get("endDate").asText()))
									+ gone : null });
				}
				shop.rows.put(record.get("code").asText(), rows);
			}
			answer.getRemoved().forEach(shop.rows::remove);
			shop.cursor = answer.getCursor();
		} while (answer.isMore());
	}

	private void samePrices(Shop shop, String when) {
		Map<String, List<Object[]>> office = plainRows();
		for (String item : ITEMS) {
			for (long day = gone; day <= gone + 60; day++) {
				BigDecimal there = pays(shop.rows, item, day);
				BigDecimal here = pays(office, item, day);
				assertTrue(there == null ? here == null : here != null && there.compareTo(here) == 0, when + ": " + item + " on day "
						+ (day - gone) + ": the store " + there + ", the head office " + here);
			}
		}
	}

	// ─── The histories ───────────────────────────────────────────────

	@Test
	@DisplayName("" + HISTORIES + " drawn histories, cancellations in any order, days going by: as documented, and the stores follow")
	void anyOrder() {
		int accepted = 0;
		int refusedSince = 0;
		int fromNumber = 0;
		int planned = 0;
		int shifted = 0;
		for (int history = 0; history < HISTORIES; history++) {
			Random random = new Random(1000 + history);
			gone = 0;
			bed = new ItemDiscountBed("cancelanyorder" + history);
			try {
				bed.item("A", null, "100");
				bed.item("B", null, "100");
				bed.item("C", null, "100");
				bed.item("N~S", "N", "100");
				bed.item("N~M", "N", "100");
				bed.item("V~1", "V", "100");
				bed.item("V~2", "V", "80");
				Shop shop = new Shop();
				Shop late = new Shop();
				List<Ch> changes = new ArrayList<>();
				String where = "history " + history;
				for (int step = 0; step < 34; step++) {
					int what = random.nextInt(10);
					if (what < 4 && changes.size() < 14) {
						Ch made = change(random, where + " step " + step);
						if (made != null) {
							changes.add(made);
						}
					} else if (what == 4) {
						daysGoBy(1 + random.nextInt(6));
						shifted++;
					} else if (!changes.isEmpty()) {
						String result = what < 8 ? cancelWhole(random, changes, where + " step " + step)
								: cancelPlanned(random, changes, where + " step " + step);
						accepted += result.startsWith("OK") ? 1 : 0;
						planned += result.equals("OK planned") ? 1 : 0;
						refusedSince += result.equals("ITEM_DISCOUNT_CHANGED_SINCE") ? 1 : 0;
						fromNumber += result.equals("ITEM_DISCOUNT_FROM_NUMBER") ? 1 : 0;
					}
					pull(shop);
					samePrices(shop, where + " step " + step);
				}
				pull(late);
				samePrices(late, where + ", a store that received nothing until the end");
			} finally {
				bed.close();
			}
		}
		assertTrue(accepted > 20 && planned > 5 && refusedSince > 15 && fromNumber > 0 && shifted > 10, "every case met: accepted "
				+ accepted + ", planned " + planned + ", changed since " + refusedSince + ", from the number " + fromNumber
				+ ", days gone by " + shifted);
	}

	/** A drawn import, or one item set; null: nothing changed. The codes whose rows changed are its lines, no more, no less. */
	private Ch change(Random random, String where) {
		int from = random.nextInt(4) * 5;
		Integer to = random.nextBoolean() ? null : from + random.nextInt(12);
		Map<String, List<String>> before = whole();
		Written written;
		try {
			if (random.nextInt(4) == 0) {
				String code = CODES[random.nextInt(CODES.length)];
				Options options = new Options(TODAY.plusDays(from), to == null ? null : TODAY.plusDays(to), false);
				written = random.nextInt(5) == 0 ? bed.changes.set(code, null, BigDecimal.valueOf(10 + 10 * random.nextInt(6)), options,
						false, ZEN) : bed.changes.set(code, BigDecimal.valueOf(10 * random.nextInt(7)), null, options, false, ZEN);
			} else {
				List<Object[]> lines = new ArrayList<>();
				for (String code : CODES) {
					if (random.nextInt(3) == 0) {
						lines.add(random.nextInt(4) == 0 ? line(code, null, 10 + 10 * random.nextInt(6))
								: random.nextInt(6) == 0 ? line(code, "abc") : line(code, 10 * random.nextInt(7)));
					}
				}
				Options options = new Options(TODAY.plusDays(from), to == null ? null : TODAY.plusDays(to), random.nextInt(4) == 0);
				written = bed.imports(options, lines.toArray(new Object[0][]));
			}
		} catch (ConventionException e) {
			assertEquals(before, whole(), where + ": refused, nothing written");
			return null;
		}
		Map<String, List<String>> after = whole();
		if (written.changeId == null) {
			assertEquals(before, after, where + ": nothing changed");
			return null;
		}
		Ch made = new Ch();
		made.id = written.changeId;
		made.start = from + gone;
		made.before = before;
		bed.jdbc.query("select code, line_code from ho_item_discount_change_line where change_id = ? order by id", rs -> {
			made.lines.add(new String[] { rs.getString(1), rs.getString(2) });
		}, made.id);
		Set<String> differ = new TreeSet<>();
		Set<String> all = new TreeSet<>(before.keySet());
		all.addAll(after.keySet());
		all.stream().filter(code -> !java.util.Objects.equals(before.get(code), after.get(code))).forEach(differ::add);
		Set<String> lines = new TreeSet<>();
		made.lines.forEach(l -> lines.add(l[0]));
		assertEquals(differ, lines, where + ": the codes of the history are the codes whose rows changed");
		return made;
	}

	private static Set<String> left(Ch change, String lineCode) {
		Set<String> codes = new TreeSet<>();
		change.lines.stream().filter(l -> !change.cancelled.contains(l[0]) && (lineCode == null || lineCode.equals(l[1])))
				.forEach(l -> codes.add(l[0]));
		return codes;
	}

	/** A later change, not cancelled for that code, touched one of these codes. */
	private static boolean changedSince(List<Ch> changes, Ch change, Set<String> codes) {
		return changes.stream().anyMatch(later -> later.id > change.id && !Collections.disjoint(left(later, null), codes));
	}

	private String cancelWhole(Random random, List<Ch> changes, String where) {
		Ch change = changes.get(random.nextInt(changes.size()));
		Set<String> codes = left(change, null);
		String expected = codes.isEmpty() ? "ITEM_DISCOUNT_ALREADY_CANCELLED"
				: changedSince(changes, change, codes) ? "ITEM_DISCOUNT_CHANGED_SINCE" : "OK";
		return cancel(change, codes, expected, where + " cancel " + change.id, dryRun -> bed.changes.cancel(change.id, dryRun, OTHER));
	}

	private String cancelPlanned(Random random, List<Ch> changes, String where) {
		// A code and a day: of a row planned, or of a line of the history
		List<Object[]> asked = new ArrayList<>();
		plainRows().forEach((code, rows) -> rows.forEach(row -> asked.add(new Object[] { code, row[1] })));
		changes.forEach(c -> c.lines.forEach(l -> asked.add(new Object[] { l[0], c.start })));
		Object[] one = asked.get(random.nextInt(asked.size()));
		String code = (String) one[0];
		long start = (Long) one[1];
		Ch last = null;
		String lineCode = null;
		String expected;
		if (start <= gone) {
			expected = "ITEM_DISCOUNT_ALREADY_STARTED";
		} else {
			Ch own = null;
			Ch touched = null;
			String touchedLine = null;
			for (Ch change : changes) {
				for (String[] l : change.lines) {
					if (change.start != start || change.cancelled.contains(l[0])) {
						continue;
					}
					if (l[1].equals(code) && (own == null || change.id > own.id)) {
						own = change;
					}
					if (l[0].equals(code) && (touched == null || change.id > touched.id)) {
						touched = change;
						touchedLine = l[1];
					}
				}
			}
			if (own == null || touched != null && touched.id > own.id) {
				last = touched;
				lineCode = touchedLine;
			} else {
				last = own;
				lineCode = code;
			}
			expected = last == null ? "ITEM_DISCOUNT_NOT_PLANNED" : !lineCode.equals(code) ? "ITEM_DISCOUNT_FROM_NUMBER" : null;
		}
		Set<String> codes = last == null ? Collections.emptySet() : left(last, lineCode);
		if (expected == null) {
			expected = changedSince(changes, last, codes) ? "ITEM_DISCOUNT_CHANGED_SINCE" : "OK";
		}
		String result = cancel(last, codes, expected, where + " cancel planned " + code + " day " + (start - gone),
				dryRun -> bed.changes.cancelPlanned(code, TODAY.plusDays(start - gone), dryRun, OTHER));
		return result.equals("OK") ? "OK planned" : result;
	}

	private String cancel(Ch change, Set<String> codes, String expected, String where,
			java.util.function.Function<Boolean, Map<String, Object>> cancellation) {
		Map<String, List<String>> before = whole();
		Map<String, Object> preview;
		try {
			preview = cancellation.apply(true);
		} catch (ConventionException e) {
			assertEquals(expected, e.getCode(), where + " (preview)");
			assertEquals(before, whole(), where);
			try {
				cancellation.apply(false);
				fail(where + ": the preview refused, the cancellation passed");
			} catch (ConventionException again) {
				assertEquals(expected, again.getCode(), where);
			}
			assertEquals(before, whole(), where + ": refused, nothing written");
			return expected;
		}
		assertEquals("OK", expected, where + ": accepted " + preview);
		assertEquals(before, whole(), where + ": the preview writes nothing");
		Map<String, Object> done = cancellation.apply(false);
		for (String key : preview.keySet()) {
			assertEquals(key.equals("changeId") ? null : done.get(key), preview.get(key), where + " " + key);
		}
		Map<String, List<String>> after = whole();
		Map<String, List<String>> wanted = new TreeMap<>(before);
		for (String code : codes) {
			if (change.before.containsKey(code)) {
				wanted.put(code, change.before.get(code));
			} else {
				wanted.remove(code);
			}
		}
		assertEquals(wanted, after, where + ": the codes " + codes + " as before the change, the others untouched");
		change.cancelled.addAll(codes);
		assertEquals(codes.size(), done.get("codesChanged"), where);
		long day = Math.max(gone, change.start);
		Map<String, List<Object[]>> rows = plainRows();
		long back = codes.stream().filter(code -> (Arrays.asList(ITEMS).contains(code) ? pays(rows, code, day) : own(rows, code, day))
				!= null).count();
		assertEquals(codes.size() + " = " + back + " + " + (codes.size() - back), done.get("codesChanged") + " = "
				+ done.get("codesBack") + " + " + done.get("codesNone"), where + " on day " + (day - gone));
		Map<String, Object> marks = bed.jdbc.queryForMap("select codes_changed, codes_cancelled from ho_item_discount_change where"
				+ " id = ?", change.id);
		assertEquals(change.cancelled.size() + " of " + change.lines.size(), marks.get("codes_cancelled") + " of "
				+ marks.get("codes_changed"), where);
		return "OK";
	}
}
