package com.digithink.zsretail.headoffice.itemdiscount;

import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.TODAY;
import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.ZEN;
import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.add;
import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.line;
import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.replace;
import static java.util.Arrays.asList;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.sql.Date;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountChanges.User;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountChanges.Written;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountPlan.Options;

/** 3.12.0 (ZEN): a planned discount, or a whole change of the history, cancelled: the rows of before, exactly, or nothing. */
class ItemDiscountCancelTest {

	private static final User OTHER = new User("sami", "Sami B.");

	private ItemDiscountBed bed;

	@BeforeEach
	void setUp() {
		bed = new ItemDiscountBed("itemdiscountcancel");
		bed.item("A", null, "100");
		bed.item("B", null, "100");
		bed.item("C", null, "100");
		bed.item("N~S", "N", "100");
		bed.item("N~M", "N", "100");
		bed.item("V~1", "V", "100");
		bed.item("V~2", "V", "80");
	}

	@AfterEach
	void tearDown() {
		bed.close();
	}

	/** Every column of every row but its id: what must come back. */
	private List<String> whole() {
		return bed.jdbc.query("select code, percentage, start_date, end_date, origin, file_name, active, created_at, created_by,"
				+ " updated_at, updated_by from item_discount order by code, start_date", (rs, i) -> {
					StringBuilder row = new StringBuilder();
					for (int c = 1; c <= 11; c++) {
						row.append(rs.getObject(c)).append('|');
					}
					return row.toString();
				});
	}

	private static ConventionException refused(org.junit.jupiter.api.function.Executable call) {
		return assertThrows(ConventionException.class, call);
	}

	/** Cancelled, its preview first: the same answer, and its counts are what the prices read afterwards. */
	private Map<String, Object> cancel(Written change) {
		return checked(dryRun -> bed.changes.cancel(change.changeId, dryRun, OTHER));
	}

	private Map<String, Object> cancelPlanned(String code, int day) {
		return checked(dryRun -> bed.changes.cancelPlanned(code, TODAY.plusDays(day), dryRun, OTHER));
	}

	private Map<String, Object> checked(java.util.function.Function<Boolean, Map<String, Object>> cancellation) {
		Map<String, Object> dryRun = cancellation.apply(true);
		Map<String, Object> done = cancellation.apply(false);
		for (String key : dryRun.keySet()) {
			assertEquals(key.equals("changeId") ? null : done.get(key), dryRun.get(key), key);
		}
		java.time.LocalDate start = (java.time.LocalDate) done.get("startDate");
		java.time.LocalDate day = start.isBefore(TODAY) ? TODAY : start;
		int back = 0;
		int none = 0;
		for (String code : bed.jdbc.queryForList("select code from ho_item_discount_change_line where change_id = ?", String.class,
				done.get("changeId"))) {
			boolean number = asList("N", "V").contains(code);
			boolean again = !number ? bed.percentage(code, day) != null : bed.jdbc.queryForObject("select count(*) from item_discount d"
					+ " where code = ? and start_date <= ? and (end_date is null or end_date >= ?)", Integer.class, code,
					Date.valueOf(day), Date.valueOf(day)) > 0;
			back += again ? 1 : 0;
			none += again ? 0 : 1;
		}
		assertEquals(done.get("codesChanged") + " = " + back + " + " + none, counts(done));
		return done;
	}

	private static String counts(Map<String, Object> answer) {
		return answer.get("codesChanged") + " = " + answer.get("codesBack") + " + " + answer.get("codesNone");
	}

	private Written set(String code, int percentage, Options options) {
		return bed.changes.set(code, BigDecimal.valueOf(percentage), null, options, false, ZEN);
	}

	@SuppressWarnings("unchecked")
	private List<Map<String, Object>> history() {
		return (List<Map<String, Object>>) bed.changes.changes(0, 50).get("content");
	}

	private static String kept(Map<String, Object> answer) {
		return ((List<?>) answer.get("lines")).stream().map(l -> (Map<?, ?>) l)
				.map(l -> l.get("code") + " " + l.get("variantsKept"))
				.collect(java.util.stream.Collectors.joining(", ", answer.get("variantsKept") + ": ", ""));
	}

	// ─── A planned discount ──────────────────────────────────────────

	@Test
	@DisplayName("Of an item number: how many variants keep a discount of their own, in force or planned; the ones it gives back are not counted")
	void variantsKept() {
		set("N~S", 40, add(9, null));
		set("N", 30, add(9, null)); // stops the variant's own planned one
		assertEquals("0: N 0, N~S null", kept(bed.changes.cancelPlanned("N", TODAY.plusDays(9), true, OTHER)), "the variant gets its own back");
		set("N~M", 50, add(12, null));
		assertEquals("1: N 1, N~S null", kept(bed.changes.cancelPlanned("N", TODAY.plusDays(9), true, OTHER)));
		cancelPlanned("N", 9);
		assertEquals(asList("N~M 50 12..", "N~S 40 9.."), bed.rows(), "both have theirs");

		// A new price: a line per variant, none for the number
		bed.changes.set("V", null, new BigDecimal("50"), add(9, null), false, ZEN);
		bed.item("V~3", "V", "100");
		set("V~3", 20, add(12, null));
		assertEquals("1: V~1 null, V~2 null", kept(bed.changes.cancelPlanned("V", TODAY.plusDays(9), true, OTHER)));

		// A whole change: a variant's own that reaches the day counts, one ended before does not, one of the same change neither
		bed.item("W~1", "W", "100");
		bed.item("W~2", "W", "100");
		bed.item("W~3", "W", "100");
		bed.imports(add(20, null), line("A", 30), line("W", 30), line("W~3", 35));
		set("W~1", 20, add());
		set("W~2", 20, add(0, 3));
		assertEquals("null: A null, W~3 null, W 1", kept(bed.changes.cancel(bed.jdbc.queryForObject("select max(id) from ho_item_discount_change"
				+ " where kind = 'IMPORT'", Long.class), true, OTHER)));
	}

	@Test
	@DisplayName("The history: a change by hand names its item, once, a number with the variants it stopped too; an import does not")
	void itemNamed() {
		bed.imports(add(), line("A", 20));
		set("N~S", 40, add());
		set("N", 30, add()); // two codes changed, one line
		set("A", 0, add());
		cancel(set("B", 10, add(3, null)));
		assertEquals(asList("CANCEL B", "SET B", "REMOVE A", "SET N", "SET N~S", "IMPORT null"),
				history().stream().map(c -> c.get("kind") + " " + c.get("code")).collect(java.util.stream.Collectors.toList()));
		assertEquals(2, history().get(3).get("codesChanged"));
	}

	@Test
	@DisplayName("20 permanent, 30 planned: cancelled, the 20 has no end again, with its own file, date and user")
	void planned() {
		bed.imports(add(), line("A", 20));
		List<String> before = whole();
		set("A", 30, add(9, null));
		assertEquals(asList("A 20 0..8", "A 30 9.."), bed.rows());

		Map<String, Object> dryRun = bed.changes.cancelPlanned("A", TODAY.plusDays(9), true, OTHER);
		assertNull(dryRun.get("changeId"));
		assertEquals("1 = 1 + 0", counts(dryRun));
		assertEquals("[{code=A, oldPercentage=30, oldStartDate=" + TODAY.plusDays(9) + ", oldEndDate=null, newPercentage=20,"
				+ " newStartDate=" + TODAY + ", newEndDate=null, itemNumber=false, name=Article A, variant=null}]",
				dryRun.get("lines").toString());
		assertEquals(2, bed.rows().size(), "nothing written");

		assertNotNull(cancelPlanned("A", 9).get("changeId"));
		assertEquals(before, whole());
		assertEquals("80.000", bed.pays("A", TODAY.plusDays(400)));
		assertEquals("ITEM_DISCOUNT_NOT_PLANNED", refused(() -> cancelPlanned("A", 9)).getCode());
	}

	@Test
	@DisplayName("Planned on the ERP number: the own rows of the variants its line stopped come back too; other codes of the file stay")
	void plannedOnANumber() {
		bed.imports(add(), line("N", 10), line("N~S", 40), line("A", 5));
		List<String> before = whole();
		bed.imports(add(9, 20), line("N", 30), line("A", 50));
		assertEquals(asList("A 5 0..8", "A 50 9..20", "N 10 0..8", "N 30 9..20", "N~S 40 0..8"), bed.rows());
		ConventionException fromNumber = refused(() -> cancelPlanned("N~S", 9));
		assertEquals("ITEM_DISCOUNT_FROM_NUMBER", fromNumber.getCode());
		assertEquals("N", fromNumber.getParams().get("number"));

		assertEquals(2, cancelPlanned("N", 9).get("codesChanged"));
		assertEquals(asList("A 5 0..8", "A 50 9..20", "N 10 0..", "N~S 40 0.."), bed.rows());
		assertEquals("60.000", bed.pays("N~S", TODAY.plusDays(9)));
		assertEquals("90.000", bed.pays("N~M", TODAY.plusDays(30)));
		cancelPlanned("A", 9);
		assertEquals(before, whole());
	}

	@Test
	@DisplayName("A new price planned on variants of different prices: one code per variant, cancelled together by the number")
	void plannedPrice() {
		bed.imports(add(), line("V", 10));
		List<String> before = whole();
		bed.changes.set("V", null, BigDecimal.valueOf(50), add(3, null), false, ZEN);
		assertEquals(asList("V 10 0..2", "V~1 50 3..", "V~2 37.5 3.."), bed.rows());
		assertEquals("ITEM_DISCOUNT_FROM_NUMBER", refused(() -> cancelPlanned("V~2", 3)).getCode());
		cancelPlanned("V", 3);
		assertEquals(before, whole());
	}

	@Test
	@DisplayName("30 then 35 planned for the same day: cancelled once the 30 is back, twice the state before both; started: refused")
	void plannedTwice() {
		bed.imports(add(), line("A", 20));
		List<String> before = whole();
		set("A", 30, add(9, null));
		List<String> thirty = whole();
		set("A", 35, add(9, null));
		cancelPlanned("A", 9);
		assertEquals(thirty, whole());
		cancelPlanned("A", 9);
		assertEquals(before, whole());
		assertEquals("ITEM_DISCOUNT_ALREADY_STARTED", refused(() -> cancelPlanned("A", 0)).getCode());
	}

	@Test
	@DisplayName("Another percentage planned after it since: refused, the later one first")
	void plannedThenAnotherAfter() {
		bed.imports(add(), line("A", 20));
		List<String> before = whole();
		set("A", 30, add(9, null));
		set("A", 40, add(30, null));
		assertEquals("ITEM_DISCOUNT_CHANGED_SINCE", refused(() -> cancelPlanned("A", 9)).getCode());
		cancelPlanned("A", 30);
		cancelPlanned("A", 9);
		assertEquals(before, whole());
	}

	// ─── A whole change ──────────────────────────────────────────────

	@Test
	@DisplayName("A REPLACE cancelled: every code as before, the planned ones it deleted, the ones it stopped, the overwritten ones")
	void replaceCancelled() {
		bed.imports(add(), line("A", 20), line("B", 15), line("N~S", 40));
		bed.imports(add(5, 9), line("A", 25), line("C", 12));
		bed.imports(add(20, null), line("A", 28));
		List<String> before = whole();
		Written replace = bed.imports(replace(), line("A", 50), line("N", 30));
		assertEquals(asList("A 50 0..", "N 30 0.."), bed.rows());

		Map<String, Object> dryRun = bed.changes.cancel(replace.changeId, true, OTHER);
		assertEquals(5, dryRun.get("codesChanged"));
		assertEquals(3, dryRun.get("plannedRestored"), "A twice, C once");
		cancel(replace);
		assertEquals(before, whole());
	}

	@Test
	@DisplayName("A change started days ago: cancelled all the same; a removal: the discount is back")
	void startedAndRemoval() {
		bed.imports(add(), line("A", 20));
		Written second = bed.imports(add(4, null), line("A", 30));
		// four days and more go by
		bed.jdbc.update("update item_discount set start_date = dateadd('DAY', -9, start_date), end_date = dateadd('DAY', -9, end_date)");
		bed.jdbc.update("update ho_item_discount_change set start_date = dateadd('DAY', -9, start_date)");
		bed.jdbc.update("update ho_item_discount_change_line set new_start_date = dateadd('DAY', -9, new_start_date)");
		bed.jdbc.update("update ho_item_discount_change_row set start_date = dateadd('DAY', -9, start_date)");
		assertEquals(asList("A 20 -9..-6", "A 30 -5.."), bed.rows());
		cancel(second);
		assertEquals(asList("A 20 -9.."), bed.rows());
		assertEquals("80.000", bed.pays("A"));

		List<String> before = whole();
		Written removal = set("A", 0, add());
		assertEquals("100.000", bed.pays("A"));
		cancel(removal);
		assertEquals(before, whole());
	}

	@Test
	@DisplayName("What comes back: a percentage before it, its number's for a variant; nothing: none before, or ended since; far more"
			+ " than the 200 lines shown")
	void whatComesBack() {
		bed.imports(add(0, 6), line("A", 20), line("V", 10));
		bed.imports(add(), line("B", 15));
		Written change = bed.imports(add(3, null), line("A", 50), line("B", 50), line("C", 50), line("V~1", 50));
		assertEquals("4 = 3 + 1", counts(bed.changes.cancel(change.changeId, true, OTHER)));
		// ten days go by: the 20 of A and the 10 of V would have ended four days ago
		bed.jdbc.update("update item_discount set start_date = dateadd('DAY', -10, start_date), end_date = dateadd('DAY', -10, end_date)");
		bed.jdbc.update("update ho_item_discount_change set start_date = dateadd('DAY', -10, start_date)");
		bed.jdbc.update("update ho_item_discount_change_line set new_start_date = dateadd('DAY', -10, new_start_date)");
		bed.jdbc.update("update ho_item_discount_change_row set start_date = dateadd('DAY', -10, start_date), end_date ="
				+ " dateadd('DAY', -10, end_date)");
		assertEquals("4 = 1 + 3", counts(cancel(change)), "B alone");

		Object[][] lines = new Object[250][];
		for (int i = 0; i < 250; i++) {
			bed.item("M" + i, null, "100");
			lines[i] = line("M" + i, 30);
		}
		Written many = bed.imports(add(), lines);
		Map<String, Object> all = bed.changes.cancel(many.changeId, true, OTHER);
		assertEquals("250 = 0 + 250", counts(all));
		assertEquals(200, ((List<?>) all.get("lines")).size());
	}

	@Test
	@DisplayName("One code changed again since: refused naming it, nothing cancelled at all; that one cancelled first: accepted")
	void changedSince() {
		Written first = bed.imports(add(), line("A", 20), line("B", 15));
		Written second = set("B", 40, add());
		List<String> now = whole();
		ConventionException refused = refused(() -> cancel(first));
		assertEquals(409, refused.getStatus());
		assertEquals("ITEM_DISCOUNT_CHANGED_SINCE", refused.getCode());
		assertEquals(1, refused.getParams().get("count"));
		assertEquals(asList("B"), refused.getParams().get("codes"));
		assertEquals("ITEM_DISCOUNT_CHANGED_SINCE", refused(() -> bed.changes.cancel(first.changeId, true, OTHER)).getCode(),
				"the preview says it too");
		assertEquals(now, whole());
		cancel(second);
		cancel(first);
		assertTrue(bed.rows().isEmpty());
	}

	@Test
	@DisplayName("A row that is not the one the change left (a script): refused; a change of other codes since does not matter")
	void changedByAScript() {
		Written first = bed.imports(add(), line("A", 20));
		Written second = bed.imports(add(9, null), line("A", 30));
		set("B", 40, add());
		bed.jdbc.update("update item_discount set percentage = 21 where percentage = 20");
		assertEquals("ITEM_DISCOUNT_CHANGED_SINCE", refused(() -> cancel(second)).getCode());
		bed.jdbc.update("update item_discount set percentage = 20 where percentage = 21");
		bed.jdbc.update("update item_discount set end_date = ? where percentage = 30", Date.valueOf(TODAY.plusDays(50)));
		assertEquals("ITEM_DISCOUNT_CHANGED_SINCE", refused(() -> cancel(second)).getCode());
		bed.jdbc.update("update item_discount set end_date = null where percentage = 30");
		cancel(second);
		cancel(first);
		assertEquals(asList("B 40 0.."), bed.rows());
	}

	@Test
	@DisplayName("The history: a row CANCEL with who and when, the change marked, in part then whole; the stores told; not twice, not a CANCEL")
	void historyAndStores() {
		Written change = bed.imports(add(9, null), line("A", 20), line("N", 30));
		assertEquals(true, history().get(0).get("cancellable"));
		Long told = bed.feed.lastVersion(DataDomain.ITEM_DISCOUNTS);
		long one = (Long) cancelPlanned("A", 9).get("changeId");
		assertTrue(bed.feed.lastVersion(DataDomain.ITEM_DISCOUNTS) > told);
		Map<String, Object> cancel = history().get(0);
		assertEquals("CANCEL sami Sami B. remises.xlsx 1 " + change.changeId + " false", cancel.get("kind") + " " + cancel.get("by")
				+ " " + cancel.get("userName") + " " + cancel.get("fileName") + " " + cancel.get("codesChanged") + " "
				+ cancel.get("cancelsId") + " " + cancel.get("cancellable"));
		Map<String, Object> marked = history().get(1);
		assertEquals("1 of 2 false true Sami B.", marked.get("codesCancelled") + " of " + marked.get("codesChanged") + " "
				+ marked.get("cancelled") + " " + marked.get("cancellable") + " " + marked.get("cancelledByName"));

		assertEquals(1, cancel(change).get("codesChanged"), "the other one only");
		marked = history().get(2);
		assertEquals("2 true false", marked.get("codesCancelled") + " " + marked.get("cancelled") + " " + marked.get("cancellable"));
		assertNotNull(marked.get("cancelledAt"));
		assertTrue(bed.rows().isEmpty());
		List<?> lines = (List<?>) bed.changes.changeLines(change.changeId, 0, 10).get("content");
		assertEquals(one, ((Map<?, ?>) lines.get(0)).get("cancelledByChangeId"));
		assertEquals("ITEM_DISCOUNT_ALREADY_CANCELLED", refused(() -> cancel(change)).getCode());
		assertEquals("ITEM_DISCOUNT_NOT_CANCELLABLE", refused(() -> bed.changes.cancel(one, false, OTHER)).getCode());
		assertEquals(404, refused(() -> bed.changes.cancel(999, false, OTHER)).getStatus());
		assertEquals(2, bed.changes.changesOf("A", 0, 10).get("totalElements"), "the import and its cancellation");
	}

	@Test
	@DisplayName("A change of a database of before (nothing kept): shown, not cancellable")
	void writtenBefore() {
		Written change = bed.imports(add(), line("A", 20));
		bed.jdbc.update("update ho_item_discount_change set codes_cancelled = null");
		assertEquals(false, history().get(0).get("cancellable"));
		assertEquals("ITEM_DISCOUNT_NOT_CANCELLABLE", refused(() -> cancel(change)).getCode());
	}

	@Test
	@DisplayName("All or nothing: the rows kept cannot be read, nothing is cancelled")
	void allOrNothing() {
		Written change = bed.imports(add(), line("A", 20));
		List<String> before = whole();
		bed.jdbc.execute("alter table ho_item_discount_change_row rename to gone");
		assertThrows(RuntimeException.class, () -> cancel(change));
		bed.jdbc.execute("alter table gone rename to ho_item_discount_change_row");
		assertEquals(before, whole());
		assertFalse((Boolean) history().get(0).get("cancelled"));
		cancel(change);
		assertTrue(bed.rows().isEmpty());
	}

	@Test
	@DisplayName("20 drawn histories of 12 changes: cancelled one after the other from the last, each gives the rows of before exactly")
	void drawn() {
		Random random = new Random(12);
		int cancelled = 0;
		int plannedBack = 0;
		String[] codes = { "A", "B", "N", "N~S", "N~M", "V", "V~1", "V~2" };
		for (int history = 0; history < 20; history++) {
			List<List<String>> states = new ArrayList<>();
			List<Written> changes = new ArrayList<>();
			for (int i = 0; i < 12; i++) {
				int from = random.nextInt(4) * 5;
				Integer to = random.nextBoolean() ? null : from + random.nextInt(12);
				List<Object[]> lines = new ArrayList<>();
				for (String code : codes) {
					if (random.nextInt(3) == 0) {
						lines.add(random.nextInt(4) == 0 ? line(code, null, 10 + 10 * random.nextInt(6))
								: random.nextInt(6) == 0 ? line(code, "abc") : line(code, 10 * random.nextInt(7)));
					}
				}
				List<String> before = whole();
				Written written;
				try {
					written = bed.imports(random.nextInt(4) == 0 ? replace(from, to) : add(from, to), lines.toArray(new Object[0][]));
				} catch (ConventionException e) { // no line, or none valid
					continue;
				}
				if (written.changeId != null) {
					states.add(before);
					changes.add(written);
				}
			}
			for (int i = changes.size() - 1; i >= 0; i--) {
				plannedBack += (Integer) cancel(changes.get(i)).get("plannedRestored");
				assertEquals(states.get(i), whole(), "history " + history + ", change " + i);
				cancelled++;
			}
		}
		assertTrue(cancelled > 150 && plannedBack > 50, cancelled + " changes, " + plannedBack + " planned rows");
	}
}
