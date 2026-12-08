package com.digithink.zsretail.core.loyaltyimport;

import java.io.IOException;
import java.io.OutputStream;
import java.time.format.DateTimeFormatter;

import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

import com.digithink.zsretail.core.loyaltyimport.LoyaltyImportJdbc.Run;

/**
 * 3.7.0, loyalty members step 2b: the report of an import run, an .xlsx in the language asked (fr, en, ar): a summary
 * sheet (the run, its counts) and one row per line refused or warned about (row, level, card, column, reason), streamed
 * from loyalty_import_line (SXSSF: 100 rows in memory).
 */
public final class LoyaltyImportReport {

	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss");

	private LoyaltyImportReport() {
	}

	public static String fileName(Run run) {
		return "import-adherents-" + run.id + (run.dryRun ? "-simulation" : "") + ".xlsx";
	}

	public static void write(Run run, LoyaltyImportJdbc jdbc, String lang, OutputStream out) throws IOException {
		String l = LoyaltyImportTexts.language(lang);
		try (SXSSFWorkbook book = new SXSSFWorkbook(100)) {
			CellStyle bold = book.createCellStyle();
			Font font = book.createFont();
			font.setBold(true);
			bold.setFont(font);

			Sheet summary = book.createSheet(LoyaltyImportTexts.text(l, "REPORT_SUMMARY"));
			if ("ar".equals(l)) {
				summary.setRightToLeft(true);
			}
			int r = 0;
			r = pair(summary, r, bold, LoyaltyImportTexts.text(l, "REPORT_RUN"), String.valueOf(run.id));
			if (run.dryRun) {
				r = pair(summary, r, bold, "", LoyaltyImportTexts.text(l, "REPORT_DRY_RUN"));
			}
			r = pair(summary, r, bold, LoyaltyImportTexts.text(l, "REPORT_FILE"), run.fileName);
			r = pair(summary, r, bold, LoyaltyImportTexts.text(l, "REPORT_BY"), run.userName == null ? run.createdBy
					: run.userName + " (" + run.createdBy + ")");
			r = pair(summary, r, bold, LoyaltyImportTexts.text(l, "REPORT_FUNCTION"), run.memberFunctionName);
			r = pair(summary, r, bold, LoyaltyImportTexts.text(l, "REPORT_STARTED"), run.startedAt == null ? ""
					: run.startedAt.format(TIME));
			r = pair(summary, r, bold, LoyaltyImportTexts.text(l, "REPORT_ENDED"), run.endedAt == null ? ""
					: run.endedAt.format(TIME));
			r = pair(summary, r, bold, LoyaltyImportTexts.text(l, "REPORT_STATUS"), run.status + (run.errorCode == null
					? "" : " — " + LoyaltyImportTexts.text(l, run.errorCode, run.errorParams)));
			r = pair(summary, r, bold, LoyaltyImportTexts.text(l, "REPORT_READ"), String.valueOf(run.linesRead));
			r = pair(summary, r, bold, LoyaltyImportTexts.text(l, run.dryRun ? "REPORT_TO_IMPORT" : "REPORT_IMPORTED"),
					String.valueOf(run.imported));
			r = pair(summary, r, bold, LoyaltyImportTexts.text(l, "REPORT_REFUSED"), String.valueOf(run.refused));
			pair(summary, r, bold, LoyaltyImportTexts.text(l, "REPORT_WARNINGS"), String.valueOf(run.warnings));
			summary.setColumnWidth(0, 30 * 256);
			summary.setColumnWidth(1, 80 * 256);

			Sheet lines = book.createSheet(LoyaltyImportTexts.text(l, "REPORT_SHEET"));
			if ("ar".equals(l)) {
				lines.setRightToLeft(true);
			}
			Row header = lines.createRow(0);
			String[] headings = { "REPORT_ROW", "REPORT_LEVEL", "REPORT_CARD", "REPORT_COLUMN", "REPORT_REASON" };
			for (int i = 0; i < headings.length; i++) {
				header.createCell(i).setCellValue(LoyaltyImportTexts.text(l, headings[i]));
				header.getCell(i).setCellStyle(bold);
			}
			lines.createFreezePane(0, 1);
			int[] next = { 1 };
			jdbc.eachLine(run.id, issue -> {
				Row row = lines.createRow(next[0]++);
				row.createCell(0).setCellValue(issue.row);
				row.createCell(1).setCellValue(LoyaltyImportTexts.text(l, issue.level));
				row.createCell(2).setCellValue(issue.card == null ? "" : issue.card);
				row.createCell(3).setCellValue(issue.column >= 1 && issue.column <= LoyaltyImportFile.COLUMNS
						? LoyaltyImportTexts.column(l, issue.column) : "");
				row.createCell(4).setCellValue(LoyaltyImportTexts.text(l, issue.code, issue.params));
			});
			lines.setColumnWidth(0, 8 * 256);
			lines.setColumnWidth(1, 16 * 256);
			lines.setColumnWidth(2, 24 * 256);
			lines.setColumnWidth(3, 24 * 256);
			lines.setColumnWidth(4, 100 * 256);
			book.write(out);
			book.dispose();
		}
	}

	private static int pair(Sheet sheet, int r, CellStyle bold, String label, String value) {
		Row row = sheet.createRow(r);
		row.createCell(0).setCellValue(label);
		row.getCell(0).setCellStyle(bold);
		row.createCell(1).setCellValue(value == null ? "" : value);
		return r + 1;
	}
}
