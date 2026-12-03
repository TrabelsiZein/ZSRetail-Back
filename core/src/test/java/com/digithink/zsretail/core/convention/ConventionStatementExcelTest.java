package com.digithink.zsretail.core.convention;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.convention.dto.ConventionStatementRowDTO;
import com.digithink.zsretail.core.convention.dto.ConventionStatementTicketDTO;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.service.ConventionStatementExcel;
import com.digithink.zsretail.core.convention.service.ConventionStatementPeriod;
import com.digithink.zsretail.core.convention.service.ConventionStatementQuery;
import com.digithink.zsretail.core.utils.ExportLabels.Lang;

/**
 * 3.6.0, conventions step 5, part B4: the Relevé's workbook alone (no database): the 20,000-row cap and its line, a
 * whole file of 20,000 rows and 20,000 tickets (its time and size printed; the file kept in target/convention-excel
 * with an Arabic one, to be opened), the Arabic sheets right to left.
 */
class ConventionStatementExcelTest {

	private static final Path OUT = Paths.get("target", "convention-excel");

	private static Convention convention() {
		Convention c = new Convention();
		c.setCode("SANTE");
		c.setName("Santé");
		return c;
	}

	private static ConventionStatementPeriod year() {
		return ConventionStatementPeriod.of("2026-01-01", "2026-12-31", LocalDate.of(2026, 12, 3));
	}

	private static Map<String, Object> totals(long cards, long uses, String pub, String paid) {
		Map<String, Object> totals = new LinkedHashMap<>();
		totals.put("cards", cards);
		totals.put("tickets", uses);
		totals.put("publicAmount", new BigDecimal(pub));
		totals.put("paidAmount", new BigDecimal(paid));
		totals.put("discountAmount", new BigDecimal(pub).subtract(new BigDecimal(paid)));
		return totals;
	}

	/** {@code rows} cards, each with one ticket of 100.000 / 90.000, as a head office gives them. */
	private static void fill(ConventionStatementExcel excel, int rows, int given) {
		excel.begin(true, null, totals(rows, rows, rows * 100 + ".000", rows * 90 + ".000"), rows, rows);
		for (int i = 0; i < given; i++) {
			ConventionStatementRowDTO row = new ConventionStatementRowDTO();
			row.setCardNumber(String.format("SANTE-%05d", i));
			row.setHolderName("Titulaire " + i);
			row.setTickets(1);
			row.setPublicAmount(new BigDecimal("100.000"));
			row.setPaidAmount(new BigDecimal("90.000"));
			row.setDiscountAmount(new BigDecimal("10.000"));
			excel.row(row);
		}
		for (int i = 0; i < given; i++) {
			ConventionStatementTicketDTO t = new ConventionStatementTicketDTO();
			t.setCardNumber(String.format("SANTE-%05d", i));
			t.setHolderName("Titulaire " + i);
			t.setStoreCode("ST" + (i % 34 + 1));
			t.setStoreName("Magasin " + (i % 34 + 1));
			t.setSalesNumber("ST" + (i % 34 + 1) + "-S-" + i);
			t.setCompletedDate(LocalDateTime.of(2026, 1, 1, 8, 0).plusMinutes(i * 25L));
			t.setCashier("Caissier " + i % 7);
			t.setUse(true);
			t.setPublicAmount(new BigDecimal("100.000"));
			t.setPaidAmount(new BigDecimal("90.000"));
			t.setDiscountAmount(new BigDecimal("10.000"));
			t.setNetPublicAmount(new BigDecimal("100.000"));
			t.setNetPaidAmount(new BigDecimal("90.000"));
			t.setNetDiscountAmount(new BigDecimal("10.000"));
			t.setLimitAmount(new BigDecimal("90.000"));
			excel.ticket(t);
		}
	}

	@Test
	@DisplayName("20,000 rows and 20,000 tickets: the whole file, no cut line, the totals; its time and size")
	void twentyThousand() throws IOException {
		Files.createDirectories(OUT);
		Path path = OUT.resolve("releve-20000.xlsx");
		long start = System.nanoTime();
		try (ConventionStatementExcel excel = new ConventionStatementExcel(convention(), year(),
				ConventionStatementQuery.of("card", null, null, 0, 1), Lang.FR, LocalDateTime.of(2026, 12, 3, 9, 0));
				OutputStream out = Files.newOutputStream(path)) {
			fill(excel, ConventionStatementExcel.LIMIT, ConventionStatementExcel.LIMIT);
			excel.write(out);
		}
		long millis = (System.nanoTime() - start) / 1_000_000;
		System.out.println("B4 measure: 20,000 rows + 20,000 tickets written in " + millis + " ms, " + Files.size(path)
				+ " bytes (" + path.toAbsolutePath() + ")");
		try (XSSFWorkbook file = new XSSFWorkbook(Files.newInputStream(path))) {
			Sheet rows = file.getSheetAt(0);
			assertEquals("Relevé de la convention SANTE — Santé", rows.getRow(0).getCell(0).getStringCellValue());
			assertEquals("Du", rows.getRow(1).getCell(0).getStringCellValue(), "no cut line at the limit itself");
			Row total = rows.getRow(rows.getLastRowNum());
			assertEquals("Total", total.getCell(0).getStringCellValue());
			assertEquals(2_000_000.0, total.getCell(3).getNumericCellValue(), 0.0);
			Sheet tickets = file.getSheetAt(1);
			assertEquals(1_800_000.0, tickets.getRow(tickets.getLastRowNum()).getCell(16).getNumericCellValue(), 0.0);
		}
	}

	@Test
	@DisplayName("Over the limit: the line at the top of each sheet, only the limit's rows, sheet 1's total still every"
			+ " row's, no tickets total; Arabic: right to left, its labels, the numbers and dates as in French")
	void cutAndArabic() throws IOException {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (ConventionStatementExcel excel = new ConventionStatementExcel(convention(), year(),
				ConventionStatementQuery.of("card", null, null, 0, 1), Lang.FR, LocalDateTime.of(2026, 12, 3, 9, 0), 3)) {
			fill(excel, 5, 3);
			excel.write(bytes);
		}
		try (XSSFWorkbook file = new XSSFWorkbook(new ByteArrayInputStream(bytes.toByteArray()))) {
			Sheet rows = file.getSheetAt(0);
			assertEquals("Fichier limité à 3 lignes : les 3 premières sur 5. Resserrez les filtres pour avoir le reste.",
					rows.getRow(1).getCell(0).getStringCellValue());
			Row total = rows.getRow(rows.getLastRowNum());
			assertEquals(500.0, total.getCell(3).getNumericCellValue(), 0.0);
			assertEquals("SANTE-00002", rows.getRow(rows.getLastRowNum() - 2).getCell(0).getStringCellValue());
			Sheet tickets = file.getSheetAt(1);
			assertTrue(tickets.getRow(1).getCell(0).getStringCellValue().startsWith("Fichier limité à 3 lignes"));
			assertEquals("SANTE-00002", tickets.getRow(tickets.getLastRowNum()).getCell(0).getStringCellValue(),
					"no total row under cut tickets");
		}
		Files.createDirectories(OUT);
		Path arabic = OUT.resolve("releve-ar.xlsx");
		try (ConventionStatementExcel excel = new ConventionStatementExcel(convention(), year(),
				ConventionStatementQuery.of("card", null, "SANTE", 0, 1), Lang.AR, LocalDateTime.of(2026, 12, 3, 9, 0));
				OutputStream out = Files.newOutputStream(arabic)) {
			fill(excel, 4, 4);
			excel.write(out);
		}
		try (XSSFWorkbook file = new XSSFWorkbook(Files.newInputStream(arabic))) {
			Sheet rows = file.getSheetAt(0);
			assertEquals("الكشف", rows.getSheetName());
			assertTrue(rows.isRightToLeft());
			assertTrue(file.getSheetAt(1).isRightToLeft());
			assertEquals("من", rows.getRow(1).getCell(0).getStringCellValue());
			assertEquals(CellType.NUMERIC, rows.getRow(1).getCell(1).getCellType(), "the date a date");
			assertEquals("dd/mm/yyyy", rows.getRow(1).getCell(1).getCellStyle().getDataFormatString());
			Row total = rows.getRow(rows.getLastRowNum());
			assertEquals("المجموع", total.getCell(0).getStringCellValue());
			assertEquals("#,##0.000", total.getCell(3).getCellStyle().getDataFormatString());
			assertEquals("من", file.getSheetAt(1).getRow(1).getCell(0).getStringCellValue(), "not cut: no line");
		}
	}

	@Test
	@DisplayName("The store line: in the head office's file (every store or the one chosen), never in a store's (its own"
			+ " sales only)")
	void storeLine() throws IOException {
		for (boolean headOffice : new boolean[] { true, false }) {
			ByteArrayOutputStream bytes = new ByteArrayOutputStream();
			try (ConventionStatementExcel excel = new ConventionStatementExcel(convention(), year(),
					ConventionStatementQuery.of("card", null, null, 0, 1), Lang.FR, LocalDateTime.of(2026, 12, 3, 9, 0))) {
				excel.begin(headOffice, null, totals(0, 0, "0.000", "0.000"), 0, 0);
				excel.write(bytes);
			}
			try (XSSFWorkbook file = new XSSFWorkbook(new ByteArrayInputStream(bytes.toByteArray()))) {
				Sheet rows = file.getSheetAt(0);
				boolean storeLine = false;
				for (Row row : rows) {
					if (row.getCell(0) != null && row.getCell(0).getCellType() == CellType.STRING
							&& "Magasin".equals(row.getCell(0).getStringCellValue())) {
						storeLine = true;
						assertEquals("Tous les magasins", row.getCell(1).getStringCellValue());
					}
				}
				assertEquals(headOffice, storeLine, headOffice ? "head office: the store line" : "store: no store line");
			}
		}
	}
}
