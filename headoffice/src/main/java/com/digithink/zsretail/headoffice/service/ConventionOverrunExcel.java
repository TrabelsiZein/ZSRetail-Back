package com.digithink.zsretail.headoffice.service;

import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.stream.Collectors;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;

import com.digithink.zsretail.core.utils.ExcelSheets;
import com.digithink.zsretail.core.utils.ExportLabels;
import com.digithink.zsretail.core.utils.ExportLabels.Lang;
import com.digithink.zsretail.headoffice.dto.ConventionOverrunDTO;

/**
 * 3.6.0, conventions step 5, part B4 (docs/modules/conventions.md, "The Relevé's Excel file (part B4)"): the overruns'
 * file of a head office for the filters on screen (month, convention, store, card search): R1's rows in the page's
 * order, each with its limit, the counted figure and the overrun (uses as whole numbers, amounts to the millime), each
 * store's share in one text column ("STORE-D 2 / 40.000 ; STORE-E 1 / 12.000": uses / limits' amount). A header block
 * (month, convention, store, search, the export's date and time) and a total row (the count, as the page's
 * totalElements). At most {@link #LIMIT} rows; more: the line under the title says so. Streamed as the Relevé's.
 */
public final class ConventionOverrunExcel implements Closeable {

	public static final int LIMIT = 20000;

	private final ExcelSheets x;
	private final int limit;
	private Sheet sheet;
	private int r;
	private long total;

	public ConventionOverrunExcel(Lang lang) {
		this(lang, LIMIT);
	}

	ConventionOverrunExcel(Lang lang, int limit) {
		this.x = new ExcelSheets(lang);
		this.limit = limit;
	}

	public int getLimit() {
		return limit;
	}

	public static String fileName(YearMonth month, Lang lang) {
		return ExportLabels.get(lang, "overruns.file") + "-" + month + ".xlsx";
	}

	/** The header block; {@code convention}, {@code store}: "CODE — Name", null for all; {@code total}: the rows. */
	void begin(YearMonth month, String convention, String store, String search, LocalDateTime exportedAt, long total) {
		this.total = total;
		sheet = x.sheet(x.label("overruns.sheet"), new int[] { 16, 26, 22, 28, 24, 12, 12, 12, 13, 46 });
		r = x.title(sheet, 0, x.label("overruns.title"), total, limit);
		r = x.pair(sheet, r, x.label("common.month"), String.format("%02d/%d", month.getMonthValue(), month.getYear()));
		r = x.pair(sheet, r, x.label("convention.convention"), convention == null ? x.label("overruns.allConventions")
				: convention);
		r = x.pair(sheet, r, x.label("common.store"), store == null ? x.label("common.allStores") : store);
		r = x.pair(sheet, r, x.label("common.search"), search == null || search.trim().isEmpty() ? x.label("common.none")
				: search.trim());
		r = x.pair(sheet, r, x.label("common.exportedAt"), exportedAt);
		r++;
		r = x.header(sheet, r, Arrays.asList(x.label("convention.code"), x.label("convention.convention"),
				x.label("convention.card"), x.label("convention.holder"), x.label("overruns.limit"),
				x.label("overruns.day"), x.label("overruns.max"), x.label("overruns.actual"), x.label("overruns.over"),
				x.label("overruns.stores")));
	}

	void row(ConventionOverrunDTO o) {
		Row line = sheet.createRow(r++);
		x.text(line, 0, o.getConventionCode(), x.textCell);
		x.text(line, 1, o.getConventionName(), null);
		x.text(line, 2, o.getCardNumber(), x.textCell);
		x.text(line, 3, o.getHolderName(), null);
		boolean amount = HoConventionOverrunService.AMOUNT_PER_MONTH.equals(o.getLimit());
		x.text(line, 4, o.getLimit() == null ? null : x.label("overruns." + o.getLimit()), null);
		if (o.getDay() != null) {
			Cell cell = line.createCell(5);
			cell.setCellValue(LocalDate.parse(o.getDay()));
			cell.setCellStyle(x.day);
		}
		figure(line, 6, o.getMax(), amount);
		figure(line, 7, o.getActual(), amount);
		figure(line, 8, o.getOver(), amount);
		x.text(line, 9, o.getStores().isEmpty() ? null : o.getStores().stream()
				.map(p -> p.getCode() + " " + p.getUses() + " / "
						+ (p.getAmount() == null ? "0.000" : p.getAmount().setScale(3, RoundingMode.HALF_UP).toPlainString()))
				.collect(Collectors.joining(" ; ")), null);
	}

	private void figure(Row line, int column, BigDecimal value, boolean amount) {
		if (value == null) {
			return;
		}
		if (amount) {
			x.money(line, column, value, x.amount);
		} else {
			x.count(line, column, value.longValue(), null);
		}
	}

	/** The total row (the count of overruns, the page's totalElements), then the workbook to the stream. */
	public void write(OutputStream out) throws IOException {
		if (sheet == null) {
			throw new IllegalStateException("begin was never called");
		}
		Row line = sheet.createRow(r + 1);
		x.text(line, 0, x.label("common.total"), x.bold);
		x.count(line, 1, total, x.bold);
		x.write(out);
	}

	@Override
	public void close() throws IOException {
		x.close();
	}
}
