package com.digithink.zsretail.headoffice.itemdiscount;

import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.TODAY;
import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.ZEN;
import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.add;
import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.file;
import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.line;
import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.replace;
import static java.util.Arrays.asList;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.Percent;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountChanges.Written;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountLineDTO.Status;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountPlan.Options;

/** 3.12.0 (ZEN): the discounts per item imported from Excel, or changed one by one, down to the rows and their history. */
class ItemDiscountChangesTest {

	private ItemDiscountBed bed;

	@BeforeEach
	void setUp() {
		bed = new ItemDiscountBed("itemdiscountchanges");
		bed.item("A", null, "100");
		bed.item("B", null, "100");
		bed.item("N~S", "N", "100");
		bed.item("N~M", "N", "100");
		bed.item("N~OLD", "N", "100", 0, false);
		bed.item("V~1", "V", "100");
		bed.item("V~2", "V", "80");
	}

	@AfterEach
	void tearDown() {
		bed.close();
	}

	private static String code(org.junit.jupiter.api.function.Executable call) {
		return assertThrows(ConventionException.class, call).getCode();
	}

	private static ItemDiscountLineDTO only(ItemDiscountPlan plan) {
		assertEquals(1, plan.lines().size());
		return plan.lines().get(0);
	}

	private static List<String> warnings(ItemDiscountLineDTO line) {
		return line.getWarnings().stream().map(ItemDiscountLineDTO.Warning::getCode).collect(Collectors.toList());
	}

	/** The one line's status, its reason when refused. */
	private String result(Options options, Object... values) {
		ItemDiscountLineDTO line = only(bed.preview(options, line(values)));
		return line.getStatus() == Status.REFUSED ? line.getReason() : line.getStatus().name();
	}

	// ─── The reference cases ─────────────────────────────────────────

	@Test
	@DisplayName("20 then a second file: 30 pays 70, a new price of 70 pays 70 (30 %), 0 pays 100; not in the file: ADD 80, REPLACE 100")
	void secondFile() {
		bed.imports(add(), line("A", 20));
		assertEquals("80.000", bed.pays("A"));
		bed.imports(add(), line("A", 30));
		assertEquals("70.000", bed.pays("A"));

		bed.imports(add(), line("A", 20));
		bed.imports(add(), line("A", null, 70));
		assertEquals("70.000", bed.pays("A"));
		assertEquals(asList("A 30 0.."), bed.rows());

		bed.imports(add(), line("A", 20));
		bed.imports(add(), line("A", 0));
		assertEquals("100.000", bed.pays("A"));

		bed.imports(add(), line("A", 20));
		bed.imports(add(), line("B", 10));
		assertEquals("80.000", bed.pays("A"));
		bed.imports(replace(), line("B", 10));
		assertEquals("100.000", bed.pays("A"));
		assertEquals("90.000", bed.pays("B"));
	}

	@Test
	@DisplayName("20 permanent, then 30 from one day to another: 80 the day before, 70 the first and last day, 100 after")
	void fromOneDayToAnother() {
		bed.imports(add(), line("A", 20));
		ItemDiscountLineDTO line = only(bed.preview(add(5, 19), line("A", 30)));
		assertEquals(asList("PERMANENT_LOST"), warnings(line));
		bed.imports(add(5, 19), line("A", 30));
		assertEquals("80.000", bed.pays("A", TODAY.plusDays(4)));
		assertEquals("70.000", bed.pays("A", TODAY.plusDays(5)));
		assertEquals("70.000", bed.pays("A", TODAY.plusDays(19)));
		assertEquals("100.000", bed.pays("A", TODAY.plusDays(20)));
		assertEquals(asList("A 20 0..4", "A 30 5..19"), bed.rows());
	}

	@Test
	@DisplayName("59.900 to a new price of 39.900: 33.38898164 %, 39.900; the price of the item does not change")
	void newPrice() {
		bed.item("P", null, "50.33613445", 19, true); // 59.900 with VAT
		ItemDiscountLineDTO line = only(bed.imports(add(), line("P", null, "39,900")).plan);
		assertEquals("59.900", line.getCurrentPriceMin().toPlainString());
		assertEquals("33.38898164", line.getNewPercentageMin().toPlainString());
		assertEquals("39.900", line.getFinalPriceMin().toPlainString());
		assertEquals("39.900", bed.pays("P"));
		assertEquals(50.33613445, bed.jdbc.queryForObject("select unit_price from item where item_code = 'P'", Double.class));
	}

	@Test
	@DisplayName("A variant at 30, then its ERP number at 20: all at 80; both in the same file, in any order: the variant 70, the others 80")
	void variantAndNumber() {
		bed.imports(add(), line("N~S", 30));
		assertEquals("70.000", bed.pays("N~S"));
		assertEquals("100.000", bed.pays("N~M"));
		bed.imports(add(), line("N", 20));
		assertEquals("80.000", bed.pays("N~S"));
		assertEquals("80.000", bed.pays("N~M"));
		assertEquals(asList("N 20 0.."), bed.rows());

		bed.imports(add(), line("N", 20), line("N~S", 30));
		assertEquals("70.000", bed.pays("N~S"));
		assertEquals("80.000", bed.pays("N~M"));
		assertEquals("80.000", bed.pays("N~OLD"), "an inactive variant too, on the day it is active again");
	}

	@Test
	@DisplayName("Variants at 100 and 80, a new price of 50 on the number: 50 % and 37.5 %, both pay 50; the number's own row stops")
	void newPriceOnDifferentPrices() {
		bed.imports(add(), line("V", 10));
		ItemDiscountLineDTO line = only(bed.preview(add(1, null), line("V", null, 50)));
		assertEquals(Status.CHANGED, line.getStatus());
		assertEquals(asList("V~1 50", "V~2 37.5"), line.getByVariant().stream()
				.map(v -> v.getCode() + " " + v.getPercentage().toPlainString()).collect(Collectors.toList()));
		bed.imports(add(1, null), line("V", null, 50));
		assertEquals("50.000", bed.pays("V~1", TODAY.plusDays(1)));
		assertEquals("50.000", bed.pays("V~2", TODAY.plusDays(1)));
		assertEquals(asList("V 10 0..0", "V~1 50 1..", "V~2 37.5 1.."), bed.rows());
		assertEquals("UNCHANGED", result(add(1, null), "V", null, 50));
	}

	@Test
	@DisplayName("REPLACE, the item is there but its percentage is \"abc\": refused, it keeps its 20")
	void typingErrorInReplace() {
		bed.imports(add(), line("A", 20), line("B", 20));
		Written written = bed.imports(replace(), line("A", "abc"), line("N", 10));
		assertEquals("PERCENTAGE_UNREADABLE", written.plan.lines().get(0).getReason());
		assertEquals("80.000", bed.pays("A"));
		assertEquals("100.000", bed.pays("B"));
	}

	@Test
	@DisplayName("The same file confirmed twice, ADD and REPLACE: the second time everything unchanged, no row and no history written")
	void sameFileTwice() {
		Object[][] lines = { line("A", 20), line("N", null, 50), line("N~S", 30), line("V", null, 40), line("B", 0) };
		for (Options options : asList(add(3, 9), replace(3, 9))) {
			bed.imports(options, lines);
			List<String> rows = bed.rows();
			Integer history = bed.jdbc.queryForObject("select count(*) from ho_item_discount_change", Integer.class);
			Written second = bed.imports(options, lines);
			assertNull(second.changeId);
			assertEquals(5, second.plan.count(Status.UNCHANGED));
			assertEquals(rows, bed.rows());
			assertEquals(history, bed.jdbc.queryForObject("select count(*) from ho_item_discount_change", Integer.class));
		}
	}

	// ─── The file's lines ────────────────────────────────────────────

	@Test
	@DisplayName("A percentage as 20, \"20 %\", \"20,5\", a cell shown 20 %: read; 0.2 alone is doubtful; below 0, 100 or more: refused")
	void percentages() {
		Object[] written = { 20, "20 %", "20%", "20,5", "20.5", new Percent(0.2), "0,5 %", 1, "99,99999999" };
		String[] read = { "20", "20", "20", "20.5", "20.5", "20", "0.5", "1", "99.99999999" };
		for (int i = 0; i < written.length; i++) {
			assertEquals(read[i], only(bed.preview(add(), line("A", written[i]))).getNewPercentageMax().toPlainString(),
					String.valueOf(written[i]));
		}
		assertEquals("PERCENTAGE_DOUBTFUL", result(add(), "A", 0.2));
		assertEquals("PERCENTAGE_DOUBTFUL", result(add(), "A", "0,2"));
		for (Object wrong : asList(-5, 100, "100 %", new Percent(1), 150, "99,999999999", "0,000000001 %")) {
			assertEquals("PERCENTAGE_OUT_OF_RANGE", result(add(), "A", wrong), String.valueOf(wrong));
		}
		assertEquals("PERCENTAGE_UNREADABLE", result(add(), "A", "20-30"));
		assertEquals("NO_VALUE", result(add(), "A"));
	}

	@Test
	@DisplayName("A formula never calculated, percentage or new price, alone or beside a value: no value, the discount stays; calculated:"
			+ " read; its 0, or a 0 typed: removed")
	void formulas() {
		bed.imports(add(), line("A", 20));
		ItemDiscountBed.Formula never = new ItemDiscountBed.Formula(null);
		assertEquals("NO_VALUE", result(add(), "A", never));
		assertEquals("NO_VALUE", result(add(), "A", null, never));
		assertEquals("NO_VALUE", result(add(), "A", 30, never), "one of the two is not known: not guessed");
		assertEquals("NO_VALUE", result(add(), "A", never, 70));
		assertEquals("EMPTY", only(bed.preview(add(), line(never, 30))).getReason());
		assertEquals("30", only(bed.preview(add(), line("A", new ItemDiscountBed.Formula(30.0)))).getNewPercentageMax().toPlainString());
		assertEquals("CHANGED", result(add(), "A", null, new ItemDiscountBed.Formula(70.0)));
		assertEquals("REMOVED", result(add(), "A", new ItemDiscountBed.Formula(0.0)));
		assertEquals("REMOVED", result(add(), "A", 0));
	}

	@Test
	@DisplayName("A new price of 0 or less, equal to or above the current one, on an item without a price: refused, never written")
	void prices() {
		bed.item("FREE", null, null);
		assertEquals("PRICE_NOT_ABOVE_ZERO", result(add(), "A", null, 0));
		assertEquals("PRICE_NOT_ABOVE_ZERO", result(add(), "A", null, -1));
		assertEquals("PRICE_NOT_BELOW", result(add(), "A", null, 100));
		assertEquals("PRICE_NOT_BELOW", result(add(), "A", null, 120));
		assertEquals("PRICE_UNREADABLE", result(add(), "A", null, "dix"));
		assertEquals("NO_PRICE", result(add(), "FREE", null, 10));
		assertEquals("NEW", result(add(), "FREE", 10), "a percentage needs no price");
		// One variant already at that price or below: the whole line, naming it
		ItemDiscountLineDTO line = only(bed.preview(add(), line("V", null, 80)));
		assertEquals("PRICE_NOT_BELOW", line.getReason());
		assertEquals("V~2", line.getParams().get("code"));
	}

	@Test
	@DisplayName("A percentage and a new price: accepted when they agree to 0.01 point (the price is exact), else refused")
	void bothValues() {
		bed.item("P", null, "59.9");
		ItemDiscountLineDTO line = only(bed.preview(add(), line("P", "33,39", "39,9")));
		assertEquals("33.38898164", line.getNewPercentageMax().toPlainString());
		assertEquals("39.900", line.getFinalPriceMax().toPlainString());
		assertEquals("VALUES_DISAGREE", result(add(), "P", 33, "39,9"));
		assertEquals("UNCHANGED", result(add(), "P", 0, "59,9"), "0 and the current price: no discount, as asked");
	}

	@Test
	@DisplayName("An ERP number, an item code, a barcode; an inactive item, a pack, a number unknown or changed by Excel")
	void numbers() {
		bed.barcode("N~S", "6191234567890");
		bed.pack("PACK");
		ItemDiscountPlan plan = bed.preview(add(), line(" N ", 10), line("A", 10), line(6191234567890L, 10), line("N~OLD", 10),
				line("PACK", 10), line("ZZ", 10), line("1,23E+15", 10), line(null, 10), line(1234567890123456L, 10));
		assertEquals(asList("N", "A", "N~S", "N~OLD", "PACK", null, null, null, null),
				plan.lines().stream().map(ItemDiscountLineDTO::getCode).collect(Collectors.toList()));
		assertEquals(asList(null, null, null, "NOT_AVAILABLE", "NOT_AVAILABLE", "NOT_FOUND", "CHANGED_BY_EXCEL", "EMPTY",
				"CHANGED_BY_EXCEL"), plan.lines().stream().map(ItemDiscountLineDTO::getReason).collect(Collectors.toList()));
		assertEquals(asList(2, 3, 4), plan.lines().stream().map(ItemDiscountLineDTO::getRow).limit(3).collect(Collectors.toList()));
		assertEquals(4, plan.unknown());
		assertTrue(plan.lines().get(0).getItemNumber());
		assertEquals(1, plan.lines().get(0).getVariants(), "N~S has its own line");
	}

	@Test
	@DisplayName("The same item twice (its code and its barcode): the same value once, different values all refused")
	void twice() {
		bed.barcode("A", "123");
		ItemDiscountPlan same = bed.preview(add(), line("A", 20), line("123", "20 %"));
		assertEquals(asList(Status.NEW, Status.REPEATED),
				same.lines().stream().map(ItemDiscountLineDTO::getStatus).collect(Collectors.toList()));
		assertEquals(2, same.lines().get(1).getParams().get("firstRow"));
		assertEquals(1, same.changes().size());

		bed.imports(add(), line("A", 15));
		ItemDiscountPlan different = bed.preview(replace(), line("A", 20), line("123", 30), line("B", 5));
		assertEquals("DUPLICATE_DIFFERENT", different.lines().get(0).getReason());
		assertEquals("DUPLICATE_DIFFERENT", different.lines().get(1).getReason());
		assertEquals(asList("B"), different.changes().stream().map(c -> c.code).collect(Collectors.toList()), "A keeps its 15");
		assertEquals("PERCENTAGE_UNREADABLE", bed.preview(add(), line("A", 20), line("A", "x")).lines().get(1).getReason());
	}

	@Test
	@DisplayName("Warnings: 70 or more; 0 on a variant whose number still gives a percentage; in clearance at a point de stock")
	void warningsOfALine() {
		assertEquals(asList("HIGH_PERCENTAGE"), warnings(only(bed.preview(add(), line("A", 70)))));
		assertEquals(asList(), warnings(only(bed.preview(add(), line("A", "69,99")))));
		bed.imports(add(), line("N", 20), line("N~S", 30));
		ItemDiscountLineDTO zero = only(bed.preview(add(), line("N~S", 0)));
		assertEquals(Status.REMOVED, zero.getStatus());
		assertEquals(asList("STILL_DISCOUNTED_BY_NUMBER"), warnings(zero));
		assertEquals("80.000", zero.getFinalPriceMax().toPlainString());
		bed.jdbc.update("insert into ho_stock_point_item (stock_point_id, item_id, name, unit_price, clearance, clearance_price)"
				+ " select 1, id, 'x', 100, 1, 40 from item where item_code = 'B'");
		assertEquals(asList("IN_CLEARANCE"), warnings(only(bed.preview(add(), line("B", 10)))));
	}

	// ─── Dates, planned ones, REPLACE ────────────────────────────────

	@Test
	@DisplayName("The same start date: the row is overwritten; an earlier start: the old one ends the day before")
	void startDates() {
		bed.imports(add(2, null), line("A", 20));
		bed.imports(add(2, 8), line("A", 30));
		assertEquals(asList("A 30 2..8"), bed.rows());
		bed.imports(add(4, null), line("A", 40));
		assertEquals(asList("A 30 2..3", "A 40 4.."), bed.rows());
		bed.imports(add(4, null), line("A", 0));
		assertEquals(asList("A 30 2..3"), bed.rows());
	}

	@Test
	@DisplayName("A percentage planned after D: ADD keeps it (the new one ends the day before it) and says so; REPLACE, or 0, deletes it")
	void planned() {
		bed.imports(add(10, 20), line("A", 50));
		ItemDiscountLineDTO kept = only(bed.preview(add(), line("A", 20)));
		assertEquals(asList("PLANNED_AFTER"), warnings(kept));
		assertEquals(false, kept.getWarnings().get(0).getParams().get("deleted"));
		bed.imports(add(), line("A", 20));
		assertEquals(asList("A 20 0..9", "A 50 10..20"), bed.rows());
		assertEquals("UNCHANGED", result(add(), "A", 20));

		ItemDiscountPlan plan = bed.preview(replace(), line("A", 20));
		assertEquals(1, plan.plannedDeleted());
		assertEquals(true, only(plan).getWarnings().get(0).getParams().get("deleted"));
		bed.imports(replace(), line("A", 20));
		assertEquals(asList("A 20 0.."), bed.rows());

		bed.imports(add(10, 20), line("A", 50));
		bed.imports(add(1, null), line("A", 0));
		assertEquals(asList("A 20 0..0"), bed.rows());
	}

	@Test
	@DisplayName("REPLACE stops every other code from D, its planned ones too, and lists them without a row number")
	void replaceStops() {
		bed.imports(add(), line("A", 20), line("N", 10));
		bed.imports(add(9, null), line("B", 5));
		Written written = bed.imports(replace(3, null), line("V~1", 15));
		assertEquals(3, written.plan.notInFile());
		assertEquals(asList("V~1", "A", "B", "N"),
				written.plan.lines().stream().map(ItemDiscountLineDTO::getCode).collect(Collectors.toList()));
		assertNull(written.plan.lines().get(1).getRow());
		assertEquals(asList("A 20 0..2", "N 10 0..2", "V~1 15 3.."), bed.rows());
		assertEquals(1, written.plan.count(Status.NEW));
		assertEquals(0, written.plan.count(Status.REMOVED), "the counts are the file's lines");
	}

	@Test
	@DisplayName("REPLACE with numbers nobody has: counted, refused until accepted")
	void unknownNumbers() {
		bed.imports(add(), line("A", 20));
		byte[] file = file(line("B", 10), line("TYPO", 10));
		ItemDiscountPlan preview = bed.changes.preview(file, replace());
		assertEquals(1, preview.unknown());
		assertEquals("ITEM_DISCOUNT_UNKNOWN_LINES",
				code(() -> bed.changes.confirm(file, "f.xlsx", replace(), preview.fingerprint(), false, ZEN)));
		assertEquals("80.000", bed.pays("A"));
		bed.changes.confirm(file, "f.xlsx", replace(), preview.fingerprint(), true, ZEN);
		assertEquals("100.000", bed.pays("A"));
		// ADD asks nothing: nobody loses a discount
		bed.imports(add(), line("A", 10), line("TYPO", 10));
	}

	@Test
	@DisplayName("A refused line on a variant with its number's percentage: the number's valid line decides; the number stopped: a row of its own")
	void refusedVariant() {
		bed.imports(add(0, 30), line("N", 20));
		// The number is in the file
		ItemDiscountPlan taken = bed.preview(replace(1, null), line("N", 40), line("N~S", "abc"));
		assertEquals(asList("TAKES_NUMBER_PERCENTAGE"), warnings(taken.lines().get(1)));
		assertEquals(new BigDecimal("40"), taken.lines().get(1).getWarnings().get(0).getParams().get("percentage"));
		assertEquals(asList("N"), taken.changes().stream().map(c -> c.code).collect(Collectors.toList()));
		// It is not: REPLACE stops it
		Written kept = bed.imports(replace(1, null), line("A", 5), line("N~S", "abc"));
		assertEquals(asList("KEEPS_PRESENT_PERCENTAGE"), warnings(kept.plan.lines().get(1)));
		assertEquals(asList("A 5 1..", "N 20 0..0", "N~S 20 1..30"), bed.rows());
		assertEquals("80.000", bed.pays("N~S", TODAY.plusDays(2)));
		assertEquals("100.000", bed.pays("N~M", TODAY.plusDays(2)));
		// Again: the variant has its own row now, it keeps it
		assertNull(bed.imports(replace(1, null), line("A", 5), line("N~S", "abc")).changeId);
	}

	@Test
	@DisplayName("A refused line on a variant with a row of its own: its number's line does not stop it; a refused number keeps its variants")
	void refusedKeepsItsOwnRow() {
		bed.imports(add(), line("N", 20), line("N~S", 30));
		bed.imports(add(), line("N", 25), line("N~S", -3));
		assertEquals("70.000", bed.pays("N~S"));
		assertEquals("75.000", bed.pays("N~M"));
		bed.imports(replace(), line("N", "?"), line("A", 1));
		assertEquals("70.000", bed.pays("N~S"));
		assertEquals("75.000", bed.pays("N~M"));
	}

	@Test
	@DisplayName("An item whose code is its own ERP number: one code, the number's")
	void codeIsTheNumber() {
		bed.item("X", "X", "10");
		bed.item("X~2", "X", "20");
		bed.barcode("X", "777");
		assertTrue(only(bed.preview(add(), line("777", 10))).getItemNumber());
		bed.imports(add(), line("X", 10));
		assertEquals("9.000", bed.pays("X"));
		assertEquals("18.000", bed.pays("X~2"));
		bed.imports(add(), line("X", null, 5));
		assertEquals("5.000", bed.pays("X"));
		assertEquals("5.000", bed.pays("X~2"));
		assertNull(bed.imports(add(), line("X", null, 5)).changeId);
	}

	// ─── The confirmation ────────────────────────────────────────────

	@Test
	@DisplayName("A price or a percentage changed since the preview: refused; nothing valid: refused; the dates: checked")
	void confirmation() {
		byte[] file = file(line("A", null, 70));
		String fingerprint = bed.changes.preview(file, add()).fingerprint();
		bed.price("A", "110");
		assertEquals("ITEM_DISCOUNT_PREVIEW_CHANGED", code(() -> bed.changes.confirm(file, "f", add(), fingerprint, false, ZEN)));
		bed.price("A", "100");
		bed.imports(add(), line("A", 10));
		assertEquals("ITEM_DISCOUNT_PREVIEW_CHANGED", code(() -> bed.changes.confirm(file, "f", add(), fingerprint, false, ZEN)));
		assertEquals("90.000", bed.pays("A"));
		assertEquals("ITEM_DISCOUNT_NOTHING_VALID", code(() -> bed.imports(replace(), line("A", "abc"))));
		assertEquals("ITEM_DISCOUNT_START_PAST", code(() -> ItemDiscountChanges.options(TODAY.minusDays(1), null, null)));
		assertEquals("ITEM_DISCOUNT_END_BEFORE_START",
				code(() -> ItemDiscountChanges.options(TODAY, TODAY.minusDays(1), "REPLACE")));
		assertEquals(TODAY, ItemDiscountChanges.options(null, null, null).start);
		assertEquals("ITEM_DISCOUNT_MODE", code(() -> ItemDiscountChanges.options(null, null, "REPLCE")));
	}

	@Test
	@DisplayName("All or nothing: the history cannot be written, no discount is")
	void allOrNothing() {
		bed.jdbc.execute("alter table ho_item_discount_change_line rename to gone");
		assertThrows(org.springframework.dao.DataAccessException.class, () -> bed.imports(add(), line("A", 20)));
		assertEquals(asList(), bed.rows());
		assertEquals(0, bed.jdbc.queryForObject("select count(*) from ho_item_discount_change", Integer.class));
	}

	@Test
	@DisplayName("Two changes at the same time: the second is refused, the next one passes")
	void oneAtATime() throws Exception {
		CountDownLatch writing = new CountDownLatch(1);
		CountDownLatch go = new CountDownLatch(1);
		java.util.concurrent.locks.ReentrantLock lock = (java.util.concurrent.locks.ReentrantLock) org.springframework.test.util.ReflectionTestUtils
				.getField(bed.changes, "lock");
		Thread other = new Thread(() -> {
			lock.lock();
			writing.countDown();
			try {
				go.await();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			} finally {
				lock.unlock();
			}
		});
		other.start();
		writing.await();
		assertEquals("ITEM_DISCOUNT_BUSY", code(() -> bed.imports(add(), line("A", 20))));
		go.countDown();
		other.join();
		assertNotNull(bed.imports(add(), line("A", 20)).changeId);
	}

	// ─── One item, the history ───────────────────────────────────────

	@Test
	@DisplayName("One item set, changed by a new price, removed: the import's rules; refused with the reason; a dry run writes nothing")
	void oneItem() {
		assertNull(bed.changes.set("N", new BigDecimal("20"), null, add(), true, ZEN).changeId);
		assertEquals(asList(), bed.rows());
		bed.changes.set("N~S", new BigDecimal("30"), null, add(), false, ZEN);
		bed.changes.set("N", new BigDecimal("0.5"), null, add(), false, ZEN);
		assertEquals(asList("N 0.5 0.."), bed.rows());
		bed.changes.set("N", null, new BigDecimal("60"), add(), false, ZEN);
		assertEquals("60.000", bed.pays("N~S"));
		assertEquals("SET", bed.lastChange().get("KIND"));
		bed.changes.set("N", BigDecimal.ZERO, null, add(), false, ZEN);
		assertEquals("REMOVE", bed.lastChange().get("KIND"));
		assertEquals(asList(), bed.rows());
		bed.jdbc.update("insert into item_discount (code, percentage, start_date, origin) values ('N~OLD', 5, ?, 'LOCAL')", TODAY);
		assertEquals("NOT_AVAILABLE", code(() -> bed.changes.set("N~OLD", BigDecimal.TEN, null, add(), false, ZEN)));
		assertEquals(1, bed.changes.set("N~OLD", BigDecimal.ZERO, null, add(), false, ZEN).plan.changes().size(),
				"an inactive item: its discount can still be removed");
		assertEquals("PRICE_NOT_BELOW", code(() -> bed.changes.set("A", null, new BigDecimal("100"), add(), false, ZEN)));
		assertEquals("NOT_FOUND", code(() -> bed.changes.set("ZZ", BigDecimal.TEN, null, add(), false, ZEN)));
		assertEquals("EMPTY", code(() -> bed.changes.set(null, BigDecimal.TEN, null, add(), false, ZEN)));
	}

	@Test
	@DisplayName("The history: who, when, file, dates, mode, counts; one detail per code really changed, before and after; by item")
	void history() {
		bed.imports(add(), line("A", 20), line("B", 10));
		Written written = bed.imports(replace(2, 7), line("A", 30), line("N~S", 15), line("N~OLD", 5), line("V", 0),
				line("V", 0));
		Map<String, Object> change = content(bed.changes.changes(0, 10)).get(0);
		assertEquals("zen", change.get("by"));
		assertEquals("Responsable ZEN", change.get("userName"));
		assertEquals("remises.xlsx", change.get("fileName"));
		assertEquals("REPLACE", change.get("mode"));
		assertEquals(TODAY.plusDays(2).toString(), change.get("startDate"));
		assertEquals(TODAY.plusDays(7).toString(), change.get("endDate"));
		assertEquals(asList(3, 5, 1, 1, 1, 1, 1), asList(change.get("codesChanged"), change.get("linesRead"),
				change.get("linesNew"), change.get("linesChanged"), change.get("linesUnchanged"), change.get("linesRefused"),
				change.get("linesRepeated")));
		assertEquals(1, change.get("stoppedNotInFile"));

		List<Map<String, Object>> lines = content(bed.changes.changeLines(written.changeId, 0, 50));
		assertEquals(asList("A", "N~S", "B"), lines.stream().map(l -> l.get("code")).collect(Collectors.toList()));
		assertEquals(new BigDecimal("20"), lines.get(0).get("oldPercentage"));
		assertNull(lines.get(0).get("oldEndDate"));
		assertEquals(new BigDecimal("30"), lines.get(0).get("newPercentage"));
		assertEquals(TODAY.plusDays(7).toString(), lines.get(0).get("newEndDate"));
		assertEquals("Article N", lines.get(1).get("name"));
		assertNull(lines.get(2).get("newPercentage"));
		assertEquals(1, content(bed.changes.changeLines(written.changeId, 1, 2)).size(), "by page");

		assertEquals(2, bed.changes.changesOf("A", 0, 10).get("totalElements"));
		assertEquals(1, bed.changes.changesOf("N", 0, 10).get("totalElements"), "a number: its variants too");
		assertEquals(0, bed.changes.changesOf("V", 0, 10).get("totalElements"));
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> content(Map<String, Object> page) {
		return (List<Map<String, Object>>) page.get("content");
	}
}
