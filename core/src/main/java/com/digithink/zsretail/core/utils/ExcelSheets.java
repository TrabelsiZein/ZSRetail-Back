package com.digithink.zsretail.core.utils;

import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

import com.digithink.zsretail.core.utils.ExportLabels.Lang;

/**
 * 3.6.0, conventions step 5, part B4: a streaming workbook (SXSSF, 100 rows in memory a sheet, the rest in a temporary
 * file) in a language ({@link ExportLabels}), with the styles and cells of the back end's exports: amounts as numbers
 * to the millime ({@code #,##0.000}), dates and date-times as Excel dates, codes and card numbers as text (Excel keeps
 * their leading zeros and does not turn them into numbers). An Arabic sheet reads right to left. Always
 * {@link #close} it: it deletes the temporary files.
 */
public final class ExcelSheets implements Closeable {

	private final SXSSFWorkbook workbook = new SXSSFWorkbook(100);
	private final Lang lang;
	public final CellStyle bold;
	public final CellStyle italic;
	public final CellStyle amount;
	public final CellStyle boldAmount;
	public final CellStyle textCell;
	public final CellStyle day;
	public final CellStyle time;
	private final CellStyle cut;
	/** A text cell without a style of its own (right-aligned in a right-to-left sheet). */
	private final CellStyle plain;

	public ExcelSheets(Lang lang) {
		this.lang = lang == null ? Lang.FR : lang;
		Font boldFont = workbook.createFont();
		boldFont.setBold(true);
		Font italicFont = workbook.createFont();
		italicFont.setItalic(true);
		Font redBold = workbook.createFont();
		redBold.setBold(true);
		redBold.setColor(IndexedColors.DARK_RED.getIndex());
		bold = workbook.createCellStyle();
		bold.setFont(boldFont);
		italic = workbook.createCellStyle();
		italic.setFont(italicFont);
		short money = workbook.createDataFormat().getFormat("#,##0.000");
		amount = workbook.createCellStyle();
		amount.setDataFormat(money);
		boldAmount = workbook.createCellStyle();
		boldAmount.setDataFormat(money);
		boldAmount.setFont(boldFont);
		textCell = workbook.createCellStyle();
		textCell.setDataFormat(workbook.createDataFormat().getFormat("@"));
		day = workbook.createCellStyle();
		day.setDataFormat(workbook.createDataFormat().getFormat("dd/mm/yyyy"));
		time = workbook.createCellStyle();
		time.setDataFormat(workbook.createDataFormat().getFormat("dd/mm/yyyy hh:mm"));
		cut = workbook.createCellStyle();
		cut.setFont(redBold);
		plain = workbook.createCellStyle();
		if (this.lang.rightToLeft()) {
			// A Latin text (a card number, a store's name) would sit at the left of its cell, the Arabic at the right
			for (CellStyle text : new CellStyle[] { bold, italic, textCell, cut, plain }) {
				text.setAlignment(HorizontalAlignment.RIGHT);
			}
		}
	}

	public Lang getLang() {
		return lang;
	}

	public String label(String key) {
		return ExportLabels.get(lang, key);
	}

	public String format(String key, Object... values) {
		return ExportLabels.format(lang, key, values);
	}

	/** A file name's part: letters, digits, '-' and '_' kept, anything else '_'. */
	public static String safe(String text) {
		return text == null ? "" : text.replaceAll("[^A-Za-z0-9_-]", "_");
	}

	/** A sheet with its column widths (in characters), right to left in Arabic. */
	public Sheet sheet(String name, int[] widths) {
		Sheet sheet = workbook.createSheet(name);
		sheet.setRightToLeft(lang.rightToLeft());
		for (int c = 0; c < widths.length; c++) {
			sheet.setColumnWidth(c, widths[c] * 256);
		}
		return sheet;
	}

	/**
	 * The title row, then, when {@code total} is over {@code limit}, the line that says the file is cut (never cut
	 * silently). The next row.
	 */
	public int title(Sheet sheet, int r, String title, long total, int limit) {
		text(sheet.createRow(r++), 0, title, bold);
		if (total > limit) {
			text(sheet.createRow(r++), 0, format("common.cut", limit, total), cut);
		}
		return r;
	}

	/** A label and its value (a text, a date or a date-time) on one row. The next row. */
	public int pair(Sheet sheet, int r, String label, Object value) {
		Row row = sheet.createRow(r);
		text(row, 0, label, bold);
		if (value instanceof LocalDateTime) {
			dateTime(row, 1, (LocalDateTime) value);
		} else if (value instanceof LocalDate) {
			Cell cell = row.createCell(1);
			cell.setCellValue((LocalDate) value);
			cell.setCellStyle(day);
		} else if (value != null) {
			text(row, 1, value.toString(), null);
		}
		return r + 1;
	}

	/** A header row in bold. The next row. */
	public int header(Sheet sheet, int r, List<String> names) {
		Row row = sheet.createRow(r);
		for (int c = 0; c < names.size(); c++) {
			text(row, c, names.get(c), bold);
		}
		return r + 1;
	}

	public void text(Row row, int column, String value, CellStyle style) {
		if (value == null) {
			return;
		}
		Cell cell = row.createCell(column);
		cell.setCellValue(value);
		cell.setCellStyle(style != null ? style : plain);
	}

	public void count(Row row, int column, long value, CellStyle style) {
		Cell cell = row.createCell(column);
		cell.setCellValue(value);
		if (style != null) {
			cell.setCellStyle(style);
		}
	}

	/** An amount, a number to the millime (null: no cell). */
	public void money(Row row, int column, BigDecimal value, CellStyle style) {
		if (value == null) {
			return;
		}
		Cell cell = row.createCell(column);
		cell.setCellValue(value.setScale(3, RoundingMode.HALF_UP).doubleValue());
		cell.setCellStyle(style);
	}

	public void dateTime(Row row, int column, LocalDateTime value) {
		if (value == null) {
			return;
		}
		Cell cell = row.createCell(column);
		cell.setCellValue(value);
		cell.setCellStyle(time);
	}

	/** The workbook to the stream (the response). */
	public void write(OutputStream out) throws IOException {
		workbook.write(out);
	}

	@Override
	public void close() throws IOException {
		workbook.dispose();
		workbook.close();
	}
}
