package com.digithink.zsretail.core.loyaltyimport;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

/**
 * The tests' import files: a sheet of rows, each value written as its type says (a String a text cell, a Number a
 * number cell, a LocalDate a date cell shown JJ/MM/AAAA, a Boolean a boolean cell, a {@link Formatted} a number shown
 * with its format, null no cell). Streaming (SXSSF): the 200,000-line file too.
 */
final class ImportFiles {

	private ImportFiles() {
	}

	/** A number cell with its own format ("0000000000": the leading zeros shown). */
	static final class Formatted {
		final double value;
		final String format;

		Formatted(double value, String format) {
			this.value = value;
			this.format = format;
		}
	}

	static List<Object> header() {
		return new ArrayList<>(LoyaltyImportFile.HEADER);
	}

	/** A good line: card, nom, prénom, téléphone, email, naissance, adhésion, solde, converti. */
	static List<Object> line(Object card, Object last, Object first, Object phone, Object email, Object birth,
			Object enrolled, Object balance, Object converted) {
		return new ArrayList<>(Arrays.asList(card, last, first, phone, email, birth, enrolled, balance, converted));
	}

	static List<Object> simple(String card, String phone, int balance) {
		return line(card, "Ben Salah", "Amira", phone, "", "", "", String.valueOf(balance), "");
	}

	/** The sheet "Adhérents" with these rows (the header among them, as given). */
	static Path write(Path file, List<List<Object>> rows) throws IOException {
		Map<String, List<List<Object>>> sheets = new java.util.LinkedHashMap<>();
		sheets.put(LoyaltyImportFile.SHEET, rows);
		return write(file, sheets);
	}

	/** Several sheets, in this order. */
	static Path write(Path file, Map<String, List<List<Object>>> sheets) throws IOException {
		try (SXSSFWorkbook book = new SXSSFWorkbook(200); OutputStream out = Files.newOutputStream(file)) {
			Map<String, CellStyle> styles = new HashMap<>();
			for (Map.Entry<String, List<List<Object>>> sheet : sheets.entrySet()) {
				Sheet s = book.createSheet(sheet.getKey());
				int r = 0;
				for (List<Object> values : sheet.getValue()) {
					if (values == null) { // an empty row: skipped by the reader, its number kept
						r++;
						continue;
					}
					Row row = s.createRow(r++);
					for (int c = 0; c < values.size(); c++) {
						set(book, styles, row, c, values.get(c));
					}
				}
			}
			book.write(out);
			book.dispose();
		}
		return file;
	}

	private static void set(Workbook book, Map<String, CellStyle> styles, Row row, int c, Object v) {
		if (v == null) {
			return;
		}
		Cell cell = row.createCell(c);
		if (v instanceof String) {
			cell.setCellValue((String) v);
		} else if (v instanceof Number) {
			cell.setCellValue(((Number) v).doubleValue());
		} else if (v instanceof Boolean) {
			cell.setCellValue((Boolean) v);
		} else if (v instanceof LocalDate) {
			cell.setCellValue((LocalDate) v);
			cell.setCellStyle(style(book, styles, "dd/mm/yyyy"));
		} else if (v instanceof Formatted) {
			cell.setCellValue(((Formatted) v).value);
			cell.setCellStyle(style(book, styles, ((Formatted) v).format));
		} else {
			throw new IllegalArgumentException(v.getClass().getName());
		}
	}

	private static CellStyle style(Workbook book, Map<String, CellStyle> styles, String format) {
		return styles.computeIfAbsent(format, f -> {
			CellStyle style = book.createCellStyle();
			style.setDataFormat(book.createDataFormat().getFormat(f));
			return style;
		});
	}
}
